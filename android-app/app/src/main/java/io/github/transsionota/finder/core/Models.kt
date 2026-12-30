package io.github.transsionota.finder.core

data class RegionPreset(
    val region: String,
    val product: String,
    val lastKnownTitle: String = "",
    val lastKnownSize: String = "",
)

data class TranssionPreset(
    val brand: String,
    val marketName: String,
    val device: String,
    val model: String,
    val code: String,
    val sdkDefault: Int,
    val timestampDefault: Long = 1672531200L,
    val regions: List<RegionPreset>,
) {
    val id: String get() = "$brand|$code"
}

data class DeviceProfile(
    val brand: String,
    val manufacturer: String = brand,
    val model: String,
    val device: String,
    val product: String,
    val sdkVersion: Int = 34,
    val timestamp: Long = 1672531200L,
    val fingerprint: String = "",
    val buildId: String = "",
    val carrier: String = "",
    val radio: String = "",
    val bootloader: String = "",
    val googleServices: Int = 243333044,
    val locale: String = "en_US",
    val timezone: String = "Asia/Kolkata",
    val isCustom: Boolean = false,
) {
    val effectiveFingerprint: String
        get() {
            if (fingerprint.isNotBlank()) return fingerprint.trim()
            val rel = when {
                sdkVersion >= 36 -> "16"
                sdkVersion == 35 -> "15"
                sdkVersion == 34 -> "14"
                sdkVersion == 33 -> "13"
                sdkVersion == 32 -> "12"
                else -> "14"
            }
            return "$brand/$product/$device:$rel/UP1A.231005.007/240101V1:user/release-keys"
        }
}

data class OtaCandidate(
    val source: String,
    val url: String,
)

data class OtaChainHop(
    val hop: Int,
    val isIncremental: Boolean,
    val title: String,
    val size: String,
    val url: String,
    val postBuild: String = "",
    val postTimestamp: Long = 0L,
    val postSdkLevel: Int = 0,
    val postOsVersion: String = "",
    val securityPatch: String = "",
    val preBuild: String = "",
)

data class CheckinResult(
    val httpStatus: Int,
    val statsOk: Boolean,
    val timeMsec: Long,
    val digest: String,
    val androidId: Long,
    val securityToken: Long,
    val requestBytes: Int,
    val responseBytes: Int,
    val settings: Map<String, String>,
    val otaCandidates: List<OtaCandidate>,
    val updateTitle: String,
    val updateSize: String,
    val updateDescription: String,
    val updateUrl: String,
    val isFullHint: Boolean,
    val endpoint: String = CheckinClient.CHECKIN_URL,
) {
    val hasUpdate: Boolean get() = updateUrl.isNotBlank() || otaCandidates.isNotEmpty()
    val primaryUrl: String get() = updateUrl.ifBlank { otaCandidates.firstOrNull()?.url.orEmpty() }
}

data class Extent(
    val startBlock: Long,
    val numBlocks: Long,
)

data class InstallOperation(
    val opType: Int,
    val dataOffset: Long,
    val dataLength: Long,
    val srcExtents: List<Extent>,
    val srcLength: Long,
    val dstExtents: List<Extent>,
    val dstLength: Long,
    val dataSha256: ByteArray,
    val srcSha256: ByteArray,
)

data class PartitionManifest(
    val name: String,
    val newSize: Long,
    val newSha256: String,
    val oldSize: Long,
    val oldSha256: String,
    val operations: List<InstallOperation>,
) {
    val opCounts: Map<String, Int>
        get() {
            val counts = linkedMapOf<String, Int>()
            for (op in operations) {
                val label = PayloadExtractor.opName(op.opType)
                counts[label] = (counts[label] ?: 0) + 1
            }
            return counts
        }

    val extractableStandalone: Boolean
        get() = operations.all { it.opType in PayloadExtractor.STANDALONE_OPS }

    val extractableWithOld: Boolean
        get() = operations.all { it.opType in PayloadExtractor.CHAIN_OPS }

    val totalDownloadBytes: Long
        get() = operations.filter { it.opType !in setOf(6, 7) }.sumOf { it.dataLength }

    val isCriticalRootPartition: Boolean
        get() = name in CRITICAL_PARTITIONS

    companion object {
        val CRITICAL_PARTITIONS = setOf(
            "boot", "init_boot", "vendor_boot", "vbmeta",
            "vbmeta_system", "vbmeta_vendor", "dtbo", "recovery"
        )
    }
}

data class PayloadManifest(
    val version: Long,
    val minorVersion: Long,
    val blockSize: Int,
    val maxTimestamp: Long,
    val dataOffset: Long,
    val archiveSize: Long,
    val bytesFetchedForManifest: Long,
    val sourceKind: String,
    val partitions: List<PartitionManifest>,
) {
    val isIncremental: Boolean
        get() = minorVersion != 0L || partitions.any { !it.extractableStandalone }

    val otaTypeLabel: String
        get() = if (isIncremental) "INCREMENTAL" else "FULL"
}

data class ExtractedPartitionResult(
    val name: String,
    val size: Long,
    val sha256: String,
    val expectedSha256: String,
    val verifiedAgainstManifest: Boolean,
    val savedLocation: String,
)

data class ExtractProgress(
    val active: Boolean = false,
    val partitionName: String = "",
    val partitionIndex: Int = 0,
    val partitionCount: Int = 0,
    val opIndex: Int = 0,
    val opCount: Int = 0,
    val bytesDownloaded: Long = 0,
    val totalBytesEstimate: Long = 0,
    val statusText: String = "",
)

data class CatalogPartitionEntry(
    val name: String,
    val sha256: String,
    val size: Long,
    val downloadUrl: String,
)

data class CatalogMatch(
    val key: String,
    val found: Boolean,
    val brand: String = "",
    val model: String = "",
    val device: String = "",
    val buildId: String = "",
    val otaType: String = "",
    val otaUrl: String = "",
    val partitions: Map<String, CatalogPartitionEntry> = emptyMap(),
    val statusMessage: String = "",
)

data class VerifyFileResult(
    val fileName: String,
    val size: Long,
    val sha256: String,
    val matchedPartition: String? = null,
    val matchesExpected: Boolean? = null,
)

data class DebugLogEntry(
    val timestamp: String,
    val tag: String,
    val message: String,
    val isError: Boolean = false,
)
