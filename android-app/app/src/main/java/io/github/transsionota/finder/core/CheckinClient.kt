package io.github.transsionota.finder.core

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Direct Google Android Check-in Protobuf client.
 * Matches verified AOSP field numbers from ota_finder/checkin.py.
 */
object CheckinClient {

    const val CHECKIN_URL = "https://android.clients.google.com/checkin"
    const val DEFAULT_DIGEST = "1-929a0dca0eee55513280171a8585da7dcd3700f8"
    private const val USER_AGENT = "Android-Checkin/2.0"

    val OTA_URL_REGEX = Regex(
        """https?://[^\s"'<>]*(?:ota-api|googleapis\.com|shalltry\.com|transsion\.com)[^\s"'<>]*""",
        RegexOption.IGNORE_CASE,
    )

    fun buildRequest(profile: DeviceProfile): ByteArray {
        val buildOut = ByteArrayOutputStream()
        ProtoWire.writeStringField(buildOut, 1, profile.effectiveFingerprint)
        ProtoWire.writeStringField(buildOut, 2, profile.product)
        ProtoWire.writeStringField(buildOut, 3, profile.carrier)
        ProtoWire.writeStringField(buildOut, 4, profile.radio)
        ProtoWire.writeStringField(buildOut, 5, profile.bootloader)
        ProtoWire.writeStringField(buildOut, 6, "android-google")
        // Use older default timestamp (2023-01-01) so synthetic profiles always receive latest OTA
        val ts = if (profile.timestamp > 0L) profile.timestamp else 1672531200L
        ProtoWire.writeVarintField(buildOut, 7, ts)
        ProtoWire.writeVarintField(buildOut, 8, profile.googleServices.toLong())
        ProtoWire.writeStringField(buildOut, 9, profile.device)
        ProtoWire.writeVarintField(buildOut, 10, profile.sdkVersion.toLong())
        ProtoWire.writeStringField(buildOut, 11, profile.model)
        ProtoWire.writeStringField(buildOut, 12, profile.manufacturer.ifBlank { profile.brand })
        ProtoWire.writeStringField(buildOut, 13, profile.product)
        ProtoWire.writeBoolField(buildOut, 14, false)

        val checkinOut = ByteArrayOutputStream()
        ProtoWire.writeMessageField(checkinOut, 1, buildOut.toByteArray())
        ProtoWire.writeVarintField(checkinOut, 2, 0L, omitZero = false)
        ProtoWire.writeVarintField(checkinOut, 9, 0L)

        val reqOut = ByteArrayOutputStream()
        ProtoWire.writeVarintField(reqOut, 2, 0L, omitZero = false)
        ProtoWire.writeStringField(reqOut, 3, DEFAULT_DIGEST)
        ProtoWire.writeMessageField(reqOut, 4, checkinOut.toByteArray())
        ProtoWire.writeStringField(reqOut, 6, profile.locale)
        ProtoWire.writeStringField(reqOut, 12, profile.timezone)
        ProtoWire.writeFixed64Field(reqOut, 13, 0L, omitZero = false)
        ProtoWire.writeVarintField(reqOut, 14, 3L)
        ProtoWire.writeVarintField(reqOut, 20, 0L)
        ProtoWire.writeVarintField(reqOut, 22, 0L)
        return reqOut.toByteArray()
    }

    /**
     * Follow Full T-Card -> Incremental Hop 1 -> Hop 2 -> ...
     * Uses parallel fresh android_id=0 probes per delta hop to catch small staged rollouts.
     */
    fun resolveOtaChain(
        baseProfile: DeviceProfile,
        existingChain: List<OtaChainHop> = emptyList(),
        maxHops: Int = 6,
        probesPerHop: Int = 24,
        workers: Int = 6,
        timeoutMs: Int = 18000,
        onLog: (String, String, Boolean) -> Unit = { _, _, _ -> },
        onHopFound: (OtaChainHop) -> Unit = {},
        onLiveStatus: (stageIndex: Int, subtitle: String, realFraction: Float?) -> Unit = { _, _, _ -> },
    ): List<OtaChainHop> {
        val chain = existingChain.toMutableList()
        val seenUrls = chain.mapTo(linkedSetOf()) { it.url }

        var curProfile = if (chain.isEmpty()) {
            baseProfile
        } else {
            val last = chain.last()
            if (last.postBuild.isBlank() || last.postTimestamp <= 0L) return chain
            baseProfile.copy(
                fingerprint = last.postBuild,
                timestamp = last.postTimestamp,
                sdkVersion = if (last.postSdkLevel > 0) last.postSdkLevel else baseProfile.sdkVersion,
            )
        }

        val startHop = chain.size
        val pool = Executors.newFixedThreadPool(workers.coerceIn(1, 8))
        try {
            for (hop in startHop until (startHop + maxHops)) {
                val hit: CheckinResult? = if (hop == 0) {
                    onLiveStatus(2, "Querying Google Check-in (${curProfile.product})…", null)
                    val res = sendCheckin(curProfile, timeoutMs = timeoutMs, onLog = onLog)
                    if (res.hasUpdate) res else null
                } else {
                    onLiveStatus(
                        2,
                        "Checking delta hop $hop (0/$probesPerHop staged probes)…",
                        0f,
                    )
                    onLog(
                        "CHAIN",
                        "Hop $hop: probing ${curProfile.product} up to $probesPerHop× (staged rollout check)…",
                        false,
                    )
                    val foundRef = AtomicReference<CheckinResult?>(null)
                    val doneCount = AtomicInteger(0)
                    val cancelled = AtomicBoolean(false)
                    var remaining = probesPerHop
                    while (remaining > 0 && foundRef.get() == null) {
                        val batch = minOf(workers, remaining)
                        remaining -= batch
                        val futures = (0 until batch).map {
                            pool.submit {
                                if (cancelled.get()) return@submit
                                try {
                                    val r = sendCheckin(
                                        curProfile,
                                        timeoutMs = timeoutMs,
                                        onLog = { _, _, _ -> }, // avoid spamming 24x logs per hop
                                    )
                                    val n = doneCount.incrementAndGet()
                                    onLiveStatus(
                                        2,
                                        "Checking delta hop $hop ($n/$probesPerHop probes)…",
                                        (n.toFloat() / probesPerHop.toFloat()).coerceIn(0f, 1f),
                                    )
                                    if (r.hasUpdate && foundRef.compareAndSet(null, r)) {
                                        cancelled.set(true)
                                    }
                                } catch (_: Exception) {
                                    val n = doneCount.incrementAndGet()
                                    onLiveStatus(
                                        2,
                                        "Checking delta hop $hop ($n/$probesPerHop probes)…",
                                        (n.toFloat() / probesPerHop.toFloat()).coerceIn(0f, 1f),
                                    )
                                }
                            }
                        }
                        futures.forEach { runCatching { it.get() } }
                    }
                    foundRef.get()?.also { r ->
                        onLog("CHAIN", "Hop $hop HIT on probe ${doneCount.get()}: ${r.updateTitle} (${r.updateSize})", false)
                    } ?: run {
                        onLog("CHAIN", "Hop $hop: no newer build after ${doneCount.get()} probes", false)
                        null
                    }
                }

                if (hit == null) break
                val url = hit.primaryUrl
                if (url.isBlank() || !seenUrls.add(url)) break

                onLiveStatus(3, "Reading hop $hop metadata…", null)
                val meta = runCatching { PayloadExtractor.readZipMetadata(url, timeoutMs = timeoutMs) }.getOrDefault(emptyMap())
                val postBuild = meta["post-build"].orEmpty()
                val postTs = meta["post-timestamp"]?.toLongOrNull() ?: 0L
                val postSdk = meta["post-sdk-level"]?.toIntOrNull() ?: curProfile.sdkVersion
                val preBuild = meta["pre-build"].orEmpty()
                val isDelta = preBuild.isNotBlank() || (hop > 0 && !hit.updateTitle.contains("Tcard", ignoreCase = true))

                val hopEntry = OtaChainHop(
                    hop = hop,
                    isIncremental = isDelta,
                    title = hit.updateTitle,
                    size = hit.updateSize,
                    url = url,
                    postBuild = postBuild,
                    postTimestamp = postTs,
                    postSdkLevel = postSdk,
                    postOsVersion = meta["post-osversion"].orEmpty(),
                    securityPatch = meta["post-security-patch-level"].orEmpty(),
                    preBuild = preBuild,
                )
                chain.add(hopEntry)
                onHopFound(hopEntry)

                if (postBuild.isBlank() || postTs <= 0L) break
                curProfile = baseProfile.copy(
                    fingerprint = postBuild,
                    timestamp = postTs,
                    sdkVersion = postSdk,
                )
            }
        } finally {
            pool.shutdownNow()
        }
        return chain
    }

    fun sendCheckin(
        profile: DeviceProfile,
        timeoutMs: Int = 25000,
        onLog: (String, String, Boolean) -> Unit = { _, _, _ -> },
    ): CheckinResult {
        val payload = buildRequest(profile)
        onLog(
            "CHECKIN",
            "POST $CHECKIN_URL (${payload.size} B) brand=${profile.brand} model=${profile.model} " +
                "device=${profile.device} product=${profile.product} sdk=${profile.sdkVersion} ts=${profile.timestamp}",
            false,
        )

        val conn = (URL(CHECKIN_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/x-protobuf")
            setRequestProperty("Accept", "application/x-protobuf")
            setRequestProperty("User-Agent", USER_AGENT)
            setFixedLengthStreamingMode(payload.size)
        }

        val httpStatus: Int
        val rawResp: ByteArray
        try {
            conn.outputStream.use { it.write(payload) }
            httpStatus = conn.responseCode
            val stream = if (httpStatus in 200..299) conn.inputStream else conn.errorStream
            rawResp = stream?.use { it.readBytes() } ?: ByteArray(0)
            if (httpStatus !in 200..299) {
                throw IllegalStateException("Google Check-in returned HTTP $httpStatus (${rawResp.size} B)")
            }
        } finally {
            conn.disconnect()
        }

        val result = decodeResponse(rawResp, httpStatus, payload.size)
        onLog(
            "CHECKIN",
            "HTTP $httpStatus stats_ok=${result.statsOk} resp=${result.responseBytes} B " +
                "settings=${result.settings.size} otaCandidates=${result.otaCandidates.size}",
            false,
        )
        if (result.updateTitle.isNotBlank() || result.primaryUrl.isNotBlank()) {
            onLog(
                "CHECKIN",
                "FOUND title=${result.updateTitle} size=${result.updateSize} url=${result.primaryUrl}",
                false,
            )
        } else {
            onLog("CHECKIN", "No OTA URL returned for ${profile.product} (try another region or SDK/timestamp)", false)
        }
        return result
    }

    private fun decodeResponse(raw: ByteArray, httpStatus: Int, requestBytes: Int): CheckinResult {
        val top = ProtoWire.decodeMessage(raw)
        val statsOk = ProtoWire.getVarint(top, 1, 0L) != 0L
        val timeMsec = ProtoWire.getVarint(top, 3, 0L)
        val digest = ProtoWire.getString(top, 4, "")
        val androidId = ProtoWire.getFixed64(top, 7, 0L)
        val securityToken = ProtoWire.getFixed64(top, 8, 0L)

        val settings = linkedMapOf<String, String>()
        for (entry in ProtoWire.getAllBytes(top, 5)) {
            val kv = ProtoWire.decodeMessage(entry)
            val name = ProtoWire.getString(kv, 1, "")
            val value = ProtoWire.getString(kv, 2, "")
            if (name.isNotEmpty()) {
                settings[name] = value
            }
        }

        val seenUrls = linkedSetOf<String>()
        val candidates = mutableListOf<OtaCandidate>()

        for ((k, v) in settings) {
            val lowerKey = k.lowercase()
            if (lowerKey.contains("update") || lowerKey.contains("ota") || v.contains("ota-api/package")) {
                for (m in OTA_URL_REGEX.findAll(v)) {
                    val url = m.value.trimEnd('.', ',', ';', ')')
                    if (seenUrls.add(url)) {
                        candidates.add(OtaCandidate("setting:$k", url))
                    }
                }
            }
        }

        // Also scan raw intent blobs (field 2) for OTA URLs
        val printableRegex = Regex("""[\x20-\x7e]{8,}""")
        for (intentBlob in ProtoWire.getAllBytes(top, 2)) {
            val txt = String(intentBlob, Charsets.UTF_8)
            for (chunk in printableRegex.findAll(txt)) {
                for (m in OTA_URL_REGEX.findAll(chunk.value)) {
                    val url = m.value.trimEnd('.', ',', ';', ')')
                    if (seenUrls.add(url)) {
                        candidates.add(OtaCandidate("intent", url))
                    }
                }
            }
        }

        val updateTitle = settings["update_title"].orEmpty()
        val updateSize = settings["update_size"].orEmpty()
        val updateDesc = settings["update_description"].orEmpty()
        val updateUrl = settings["update_url"].orEmpty().ifBlank {
            candidates.firstOrNull { it.url.contains("ota-api/package") }?.url.orEmpty()
        }
        val isFullHint = updateTitle.contains("Tcard", ignoreCase = true) ||
            updateTitle.contains("full", ignoreCase = true)

        return CheckinResult(
            httpStatus = httpStatus,
            statsOk = statsOk,
            timeMsec = timeMsec,
            digest = digest,
            androidId = androidId,
            securityToken = securityToken,
            requestBytes = requestBytes,
            responseBytes = raw.size,
            settings = settings,
            otaCandidates = candidates,
            updateTitle = updateTitle,
            updateSize = updateSize,
            updateDescription = updateDesc,
            updateUrl = updateUrl,
            isFullHint = isFullHint,
        )
    }
}
