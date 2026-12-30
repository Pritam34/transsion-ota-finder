package io.github.transsionota.finder.core

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * GitHub-ready catalog/models.json client for cache-first lookup & deduplication.
 */
object CatalogClient {

    fun makeKey(brand: String, model: String, device: String, buildId: String): String =
        listOf(
            brand.trim().lowercase(),
            model.trim().lowercase(),
            device.trim().lowercase(),
            buildId.trim(),
        ).joinToString("|")

    fun lookup(
        catalogUrl: String,
        brand: String,
        model: String,
        device: String,
        buildId: String,
        timeoutMs: Int = 15000,
        onLog: (String, String, Boolean) -> Unit = { _, _, _ -> },
    ): CatalogMatch {
        val cleanUrl = catalogUrl.trim()
        val key = makeKey(brand, model, device, buildId)
        if (cleanUrl.isBlank()) {
            return CatalogMatch(
                key = key,
                found = false,
                statusMessage = "GitHub Catalog URL not configured (optional)",
            )
        }

        onLog("CATALOG", "GET $cleanUrl (key=$key)", false)
        val conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("Accept", "application/json")
        }
        val body: String
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Catalog HTTP $code")
            }
            body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }

        val root = JSONObject(body)
        val entries = root.optJSONObject("entries") ?: return CatalogMatch(
            key = key,
            found = false,
            statusMessage = "Catalog empty (0 cached builds)",
        )

        val matchedObj = entries.optJSONObject(key)
        if (matchedObj == null) {
            onLog("CATALOG", "MISS ($key not in ${entries.length()} entries)", false)
            return CatalogMatch(
                key = key,
                found = false,
                statusMessage = "Not cached yet (${entries.length()} builds indexed)",
            )
        }

        val partsObj = matchedObj.optJSONObject("partitions")
        val partitions = linkedMapOf<String, CatalogPartitionEntry>()
        if (partsObj != null) {
            val keys = partsObj.keys()
            while (keys.hasNext()) {
                val pName = keys.next()
                val pObj = partsObj.optJSONObject(pName) ?: continue
                partitions[pName] = CatalogPartitionEntry(
                    name = pName,
                    sha256 = pObj.optString("sha256"),
                    size = pObj.optLong("size", 0L),
                    downloadUrl = pObj.optString("download_url").ifBlank { pObj.optString("url") },
                )
            }
        }

        onLog("CATALOG", "HIT ($key) with ${partitions.size} verified image(s)", false)
        return CatalogMatch(
            key = key,
            found = true,
            brand = matchedObj.optString("brand", brand),
            model = matchedObj.optString("model", model),
            device = matchedObj.optString("device", device),
            buildId = matchedObj.optString("build_id", buildId),
            otaType = matchedObj.optString("ota_type"),
            otaUrl = matchedObj.optString("ota_url"),
            partitions = partitions,
            statusMessage = "Cached on GitHub (${partitions.size} verified images)",
        )
    }

    fun findAllForDevice(
        catalogUrl: String,
        brand: String,
        model: String,
        device: String,
        timeoutMs: Int = 15000,
        onLog: (String, String, Boolean) -> Unit = { _, _, _ -> },
    ): List<CatalogMatch> {
        val cleanUrl = catalogUrl.trim()
        if (cleanUrl.isBlank()) return emptyList()
        val conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("Accept", "application/json")
        }
        val body = try {
            val code = conn.responseCode
            if (code !in 200..299) return emptyList()
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
        val root = JSONObject(body)
        val entries = root.optJSONObject("entries") ?: return emptyList()
        val prefix = listOf(
            brand.trim().lowercase(),
            model.trim().lowercase(),
            device.trim().lowercase(),
        ).joinToString("|") + "|"

        val out = mutableListOf<CatalogMatch>()
        val keys = entries.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (!k.startsWith(prefix)) continue
            val obj = entries.optJSONObject(k) ?: continue
            val partsObj = obj.optJSONObject("partitions")
            val partitions = linkedMapOf<String, CatalogPartitionEntry>()
            if (partsObj != null) {
                val pKeys = partsObj.keys()
                while (pKeys.hasNext()) {
                    val pName = pKeys.next()
                    val pObj = partsObj.optJSONObject(pName) ?: continue
                    partitions[pName] = CatalogPartitionEntry(
                        name = pName,
                        sha256 = pObj.optString("sha256"),
                        size = pObj.optLong("size", 0L),
                        downloadUrl = pObj.optString("download_url").ifBlank { pObj.optString("url") },
                    )
                }
            }
            out.add(
                CatalogMatch(
                    key = k,
                    found = true,
                    brand = obj.optString("brand", brand),
                    model = obj.optString("model", model),
                    device = obj.optString("device", device),
                    buildId = obj.optString("build_id"),
                    otaType = obj.optString("ota_type"),
                    otaUrl = obj.optString("ota_url"),
                    partitions = partitions,
                ),
            )
        }
        onLog("CATALOG", "Archive scan for $prefix returned ${out.size} build(s)", false)
        return out.sortedByDescending { it.buildId }
    }

    fun buildSubmissionJson(
        profile: DeviceProfile,
        buildId: String,
        otaType: String,
        otaUrl: String,
        extracted: List<ExtractedPartitionResult>,
    ): String {
        val parts = JSONObject()
        for (p in extracted) {
            parts.put(
                p.name,
                JSONObject()
                    .put("size", p.size)
                    .put("sha256", p.sha256)
                    .put("verified_against_manifest", p.verifiedAgainstManifest),
            )
        }
        return JSONObject()
            .put("key", makeKey(profile.brand, profile.model, profile.device, buildId))
            .put("brand", profile.brand)
            .put("model", profile.model)
            .put("device", profile.device)
            .put("product", profile.product)
            .put("build_id", buildId)
            .put("ota_type", otaType)
            .put("ota_url", otaUrl)
            .put("partitions", parts)
            .toString(2)
    }
}
