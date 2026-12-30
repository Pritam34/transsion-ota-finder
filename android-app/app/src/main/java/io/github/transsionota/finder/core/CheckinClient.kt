package io.github.transsionota.finder.core

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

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
