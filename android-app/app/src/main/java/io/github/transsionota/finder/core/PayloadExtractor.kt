package io.github.transsionota.finder.core

import com.github.luben.zstd.ZstdInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.XZInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.util.zip.ZipEntry

/**
 * Pure-Kotlin HTTP Range + ZIP64 + CrAU v2 payload.bin inspector & verified extractor.
 *
 * Strictly verifies:
 *  - Every operation's blob SHA-256 (when data_sha256_hash is present)
 *  - Final image byte length against new_partition_info.size
 *  - Final image SHA-256 against new_partition_info.hash
 * Deletes temp .part file immediately on any error or checksum mismatch.
 */
object PayloadExtractor {

    val STANDALONE_OPS = setOf(0, 1, 6, 7, 8, 14)
    val DIFF_OPS = setOf(3, 5, 10) // BSDIFF, SOURCE_BSDIFF, BROTLI_BSDIFF
    val CHAIN_OPS = STANDALONE_OPS + setOf(4) + DIFF_OPS

    fun opName(opType: Int): String = when (opType) {
        0 -> "REPLACE"
        1 -> "REPLACE_BZ"
        2 -> "MOVE"
        3 -> "BSDIFF"
        4 -> "SOURCE_COPY"
        5 -> "SOURCE_BSDIFF"
        6 -> "ZERO"
        7 -> "DISCARD"
        8 -> "REPLACE_XZ"
        9 -> "PUFFDIFF"
        10 -> "BROTLI_BSDIFF"
        11 -> "ZUCCHINI"
        12 -> "LZ4DIFF_BSDIFF"
        13 -> "LZ4DIFF_PUFFDIFF"
        14 -> "REPLACE_ZSTD"
        else -> "OP_$opType"
    }

    class HttpRangeReader(initialUrl: String, private val timeoutMs: Int = 60000) {
        var resolvedUrl: String = initialUrl
            private set
        var totalSize: Long = 0L
            private set
        var bytesDownloaded: Long = 0L
            private set

        init {
            val headConn = (URL(initialUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                instanceFollowRedirects = true
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
            }
            var resolvedViaHead = false
            try {
                val code = headConn.responseCode
                val contentLen = headConn.getHeaderFieldLong("Content-Length", -1L)
                val acceptRanges = headConn.getHeaderField("Accept-Ranges").orEmpty().lowercase()
                if (code in 200..399 && contentLen > 0L && acceptRanges != "none") {
                    resolvedUrl = headConn.url.toString()
                    totalSize = contentLen
                    resolvedViaHead = true
                }
            } finally {
                headConn.disconnect()
            }

            if (!resolvedViaHead) {
                val probeConn = (URL(initialUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    setRequestProperty("Range", "bytes=0-0")
                }
                try {
                    val code = probeConn.responseCode
                    val contentRange = probeConn.getHeaderField("Content-Range").orEmpty()
                    if (code != 206 || !contentRange.contains("/")) {
                        throw IllegalStateException("Remote server does not support HTTP Range (HTTP $code)")
                    }
                    resolvedUrl = probeConn.url.toString()
                    totalSize = contentRange.substringAfterLast("/").trim().toLong()
                    probeConn.inputStream.use { bytesDownloaded += it.readBytes().size.toLong() }
                } finally {
                    probeConn.disconnect()
                }
            }
        }

        fun readAt(
            offset: Long,
            length: Int,
            onChunk: (bytesSoFar: Long, totalBytes: Long) -> Unit = { _, _ -> },
        ): ByteArray {
            if (length == 0) return ByteArray(0)
            require(offset >= 0L && offset + length.toLong() <= totalSize) {
                "HTTP Range out of bounds: offset=$offset len=$length size=$totalSize"
            }
            val end = offset + length.toLong() - 1L
            var lastErr: Exception? = null
            for (attempt in 1..3) {
                val conn = (URL(resolvedUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    setRequestProperty("Range", "bytes=$offset-$end")
                }
                try {
                    val code = conn.responseCode
                    if (code != 206) {
                        throw IllegalStateException("Expected HTTP 206 for Range $offset-$end, got HTTP $code")
                    }
                    val buf = ByteArray(length)
                    var pos = 0
                    conn.inputStream.use { inp ->
                        while (pos < length) {
                            val chunkLen = minOf(16384, length - pos)
                            val n = inp.read(buf, pos, chunkLen)
                            if (n <= 0) break
                            pos += n
                            onChunk(pos.toLong(), length.toLong())
                        }
                    }
                    if (pos != length) {
                        throw IllegalStateException("Short HTTP Range read: expected $length, got $pos")
                    }
                    bytesDownloaded += length.toLong()
                    return buf
                } catch (e: Exception) {
                    lastErr = e
                    if (attempt < 3) {
                        Thread.sleep(400L * attempt)
                    }
                } finally {
                    conn.disconnect()
                }
            }
            throw lastErr ?: IllegalStateException("HTTP Range read failed at $offset")
        }
    }

    private fun u16le(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32le(b: ByteArray, off: Int): Long =
        ByteBuffer.wrap(b, off, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL

    private fun u64le(b: ByteArray, off: Int): Long =
        ByteBuffer.wrap(b, off, 8).order(ByteOrder.LITTLE_ENDIAN).long

    private fun u64be(b: ByteArray, off: Int): Long =
        ByteBuffer.wrap(b, off, 8).order(ByteOrder.BIG_ENDIAN).long

    private fun u32be(b: ByteArray, off: Int): Long =
        ByteBuffer.wrap(b, off, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL

    private fun lastIndexOfSig(data: ByteArray, sig: ByteArray): Int {
        outer@ for (i in data.size - sig.size downTo 0) {
            for (j in sig.indices) {
                if (data[i + j] != sig[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun findZipEntryInfo(
        reader: HttpRangeReader,
        targetName: String,
        requireStored: Boolean = true,
    ): Triple<Long, Long, Int> {
        val tailLen = minOf(reader.totalSize, (65536 + 22).toLong()).toInt()
        val tail = reader.readAt(reader.totalSize - tailLen.toLong(), tailLen)
        val eocdSig = byteArrayOf(0x50, 0x4B, 0x05, 0x06)
        val eocdRel = lastIndexOfSig(tail, eocdSig)
        require(eocdRel >= 0 && eocdRel + 22 <= tail.size) { "ZIP End-of-Central-Directory not found" }

        var totalEntries = u16le(tail, eocdRel + 10).toLong()
        var cdSize = u32le(tail, eocdRel + 12)
        var cdOffset = u32le(tail, eocdRel + 16)

        if (cdOffset == 0xFFFFFFFFL || cdSize == 0xFFFFFFFFL || totalEntries == 0xFFFFL) {
            val locRel = eocdRel - 20
            require(
                locRel >= 0 &&
                    tail[locRel] == 0x50.toByte() &&
                    tail[locRel + 1] == 0x4B.toByte() &&
                    tail[locRel + 2] == 0x06.toByte() &&
                    tail[locRel + 3] == 0x07.toByte(),
            ) { "ZIP64 locator not found for large archive" }
            val z64Offset = u64le(tail, locRel + 8)
            val z64 = reader.readAt(z64Offset, 56)
            require(
                z64[0] == 0x50.toByte() && z64[1] == 0x4B.toByte() &&
                    z64[2] == 0x06.toByte() && z64[3] == 0x06.toByte(),
            ) { "Invalid ZIP64 EOCD signature" }
            totalEntries = u64le(z64, 32)
            cdSize = u64le(z64, 40)
            cdOffset = u64le(z64, 48)
        }

        val cd = reader.readAt(cdOffset, cdSize.toInt())
        var pos = 0
        for (i in 0 until totalEntries) {
            require(
                pos + 46 <= cd.size &&
                    cd[pos] == 0x50.toByte() && cd[pos + 1] == 0x4B.toByte() &&
                    cd[pos + 2] == 0x01.toByte() && cd[pos + 3] == 0x02.toByte(),
            ) { "Invalid Central Directory entry at $pos" }

            val compMethod = u16le(cd, pos + 10)
            var compSize = u32le(cd, pos + 20)
            var uncompSize = u32le(cd, pos + 24)
            val fnLen = u16le(cd, pos + 28)
            val exLen = u16le(cd, pos + 30)
            val cmLen = u16le(cd, pos + 32)
            var localOff = u32le(cd, pos + 42)

            val name = String(cd, pos + 46, fnLen, Charsets.UTF_8)
            val extraStart = pos + 46 + fnLen
            val extraEnd = extraStart + exLen
            pos = extraEnd + cmLen

            if (name != targetName) continue
            if (requireStored) {
                require(compMethod == ZipEntry.STORED) {
                    "$targetName uses compression method $compMethod; expected ZIP_STORED (0)"
                }
            }

            if (uncompSize == 0xFFFFFFFFL || compSize == 0xFFFFFFFFL || localOff == 0xFFFFFFFFL) {
                var ep = extraStart
                while (ep + 4 <= extraEnd) {
                    val tag = u16le(cd, ep)
                    val sz = u16le(cd, ep + 2)
                    ep += 4
                    if (tag == 0x0001) {
                        var cp = ep
                        if (uncompSize == 0xFFFFFFFFL && cp + 8 <= ep + sz) {
                            uncompSize = u64le(cd, cp); cp += 8
                        }
                        if (compSize == 0xFFFFFFFFL && cp + 8 <= ep + sz) {
                            compSize = u64le(cd, cp); cp += 8
                        }
                        if (localOff == 0xFFFFFFFFL && cp + 8 <= ep + sz) {
                            localOff = u64le(cd, cp)
                        }
                        break
                    }
                    ep += sz
                }
            }

            val lfh = reader.readAt(localOff, 30)
            require(
                lfh[0] == 0x50.toByte() && lfh[1] == 0x4B.toByte() &&
                    lfh[2] == 0x03.toByte() && lfh[3] == 0x04.toByte(),
            ) { "Invalid Local File Header for $targetName" }
            val lfhFnLen = u16le(lfh, 26)
            val lfhExLen = u16le(lfh, 28)
            return Triple(localOff + 30L + lfhFnLen + lfhExLen, if (compMethod == ZipEntry.STORED) uncompSize else compSize, compMethod)
        }
        throw IllegalStateException("'$targetName' not found inside OTA archive")
    }

    private fun findPayloadEntry(reader: HttpRangeReader, targetName: String = "payload.bin"): Pair<Long, Long> {
        val (off, sz, _) = findZipEntryInfo(reader, targetName, requireStored = true)
        return off to sz
    }

    fun readZipMetadata(url: String, timeoutMs: Int = 20000): Map<String, String> {
        val reader = HttpRangeReader(url, timeoutMs = timeoutMs)
        val (off, sz, method) = findZipEntryInfo(reader, "META-INF/com/android/metadata", requireStored = false)
        val raw = reader.readAt(off, sz.toInt())
        val textBytes = when (method) {
            ZipEntry.STORED -> raw
            ZipEntry.DEFLATED -> InflaterInputStream(ByteArrayInputStream(raw), Inflater(true)).use { it.readBytes() }
            else -> throw IllegalStateException("Unsupported metadata compression: $method")
        }
        val map = linkedMapOf<String, String>()
        for (line in String(textBytes, Charsets.UTF_8).lineSequence()) {
            val eq = line.indexOf('=')
            if (eq > 0) {
                map[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
            }
        }
        return map
    }

    private fun parseExtent(raw: ByteArray): Extent {
        val f = ProtoWire.decodeMessage(raw)
        return Extent(
            startBlock = ProtoWire.getVarint(f, 1, 0L),
            numBlocks = ProtoWire.getVarint(f, 2, 0L),
        )
    }

    private fun parsePartInfo(raw: ByteArray): Pair<Long, String> {
        if (raw.isEmpty()) return 0L to ""
        val f = ProtoWire.decodeMessage(raw)
        val size = ProtoWire.getVarint(f, 1, 0L)
        val hash = ProtoWire.getBytes(f, 2).toHexLower()
        return size to hash
    }

    data class OpenedPayload(
        val reader: HttpRangeReader,
        val payloadBaseOffset: Long,
        val payloadSize: Long,
        val manifest: PayloadManifest,
    )

    fun inspectRemote(
        url: String,
        onLog: (String, String, Boolean) -> Unit = { _, _, _ -> },
        onLiveStatus: (stageIndex: Int, subtitle: String, realFraction: Float?) -> Unit = { _, _, _ -> },
    ): OpenedPayload {
        onLiveStatus(0, "Connecting to remote OTA server…", null)
        onLog("PAYLOAD", "Opening HTTP Range reader for $url", false)
        val reader = HttpRangeReader(url)
        onLiveStatus(1, "Archive size: ${formatBytes(reader.totalSize)} · locating payload.bin…", null)
        val isBin = url.substringBefore('?').lowercase().endsWith(".bin")
        val (baseOffset, payloadSize, srcKind) = if (isBin) {
            Triple(0L, reader.totalSize, "remote-bin")
        } else {
            onLog("PAYLOAD", "Reading ZIP64 EOCD & Central Directory…", false)
            val (off, sz) = findPayloadEntry(reader, "payload.bin")
            onLog("PAYLOAD", "Found payload.bin (${formatBytes(sz)}) at byte $off", false)
            Triple(off, sz, "remote-zip")
        }

        onLiveStatus(2, "Reading CrAU v2 header…", 0f)
        val hdr = reader.readAt(baseOffset, 24)
        require(
            hdr[0] == 'C'.code.toByte() && hdr[1] == 'r'.code.toByte() &&
                hdr[2] == 'A'.code.toByte() && hdr[3] == 'U'.code.toByte(),
        ) { "Invalid payload.bin magic (expected CrAU)" }

        val version = u64be(hdr, 4)
        val manifestLen = u64be(hdr, 12)
        val sigLen = u32be(hdr, 20)
        require(version == 2L) { "Unsupported payload version $version (expected 2)" }

        onLog("PAYLOAD", "Downloading manifest (${formatBytes(manifestLen)})…", false)
        val manifestBytes = reader.readAt(baseOffset + 24L, manifestLen.toInt()) { done, total ->
            val frac = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
            onLiveStatus(2, "Downloading manifest: ${formatBytes(done)} / ${formatBytes(total)}", frac)
        }
        onLiveStatus(3, "Parsing DeltaArchiveManifest…", 1f)
        val dataOffset = 24L + manifestLen + sigLen

        val mf = ProtoWire.decodeMessage(manifestBytes)
        val blockSize = ProtoWire.getVarint(mf, 3, 4096L).toInt()
        val minorVersion = ProtoWire.getVarint(mf, 12, 0L)
        val maxTimestamp = ProtoWire.getVarint(mf, 14, 0L)

        val partitions = mutableListOf<PartitionManifest>()
        for (pRaw in ProtoWire.getAllBytes(mf, 13)) {
            val pf = ProtoWire.decodeMessage(pRaw)
            val name = ProtoWire.getString(pf, 1, "")
            val (newSize, newHash) = parsePartInfo(ProtoWire.getBytes(pf, 7))
            val (oldSize, oldHash) = parsePartInfo(ProtoWire.getBytes(pf, 10))
            val ops = mutableListOf<InstallOperation>()
            for (opRaw in ProtoWire.getAllBytes(pf, 8)) {
                val of = ProtoWire.decodeMessage(opRaw)
                ops.add(
                    InstallOperation(
                        opType = ProtoWire.getVarint(of, 1, 0L).toInt(),
                        dataOffset = ProtoWire.getVarint(of, 2, 0L),
                        dataLength = ProtoWire.getVarint(of, 3, 0L),
                        srcExtents = ProtoWire.getAllBytes(of, 4).map { parseExtent(it) },
                        srcLength = ProtoWire.getVarint(of, 5, 0L),
                        dstExtents = ProtoWire.getAllBytes(of, 6).map { parseExtent(it) },
                        dstLength = ProtoWire.getVarint(of, 7, 0L),
                        dataSha256 = ProtoWire.getBytes(of, 8),
                        srcSha256 = ProtoWire.getBytes(of, 9),
                    ),
                )
            }
            partitions.add(
                PartitionManifest(
                    name = name,
                    newSize = newSize,
                    newSha256 = newHash,
                    oldSize = oldSize,
                    oldSha256 = oldHash,
                    operations = ops,
                ),
            )
        }

        val manifest = PayloadManifest(
            version = version,
            minorVersion = minorVersion,
            blockSize = blockSize,
            maxTimestamp = maxTimestamp,
            dataOffset = dataOffset,
            archiveSize = reader.totalSize,
            bytesFetchedForManifest = reader.bytesDownloaded,
            sourceKind = srcKind,
            partitions = partitions,
        )
        onLog(
            "PAYLOAD",
            "Parsed ${manifest.otaTypeLabel} payload (minor=$minorVersion, parts=${partitions.size}, " +
                "archive=${formatBytes(reader.totalSize)}, fetched=${formatBytes(reader.bytesDownloaded)})",
            false,
        )
        return OpenedPayload(reader, baseOffset, payloadSize, manifest)
    }

    private fun decompressBlob(opType: Int, blob: ByteArray): ByteArray = when (opType) {
        0 -> blob
        1 -> BZip2CompressorInputStream(ByteArrayInputStream(blob), true).use { it.readBytes() }
        8 -> XZInputStream(ByteArrayInputStream(blob)).use { it.readBytes() }
        14 -> ZstdInputStream(ByteArrayInputStream(blob)).use { it.readBytes() }
        else -> throw IllegalStateException("Unsupported incremental op: ${opName(opType)}")
    }

    private fun readSrcExtents(oldRaf: RandomAccessFile, extents: List<Extent>, blockSize: Long): ByteArray {
        var total = 0L
        for (ext in extents) total += ext.numBlocks * blockSize
        val buf = ByteArray(total.toInt())
        var pos = 0
        for (ext in extents) {
            val len = (ext.numBlocks * blockSize).toInt()
            oldRaf.seek(ext.startBlock * blockSize)
            oldRaf.readFully(buf, pos, len)
            pos += len
        }
        return buf
    }

    private fun writeDstExtents(
        raf: RandomAccessFile,
        raw: ByteArray,
        extents: List<Extent>,
        blockSize: Long,
        zeros: ByteArray,
    ) {
        var srcPos = 0
        for (ext in extents) {
            val chunkLen = (ext.numBlocks * blockSize).toInt()
            raf.seek(ext.startBlock * blockSize)
            val avail = (raw.size - srcPos).coerceAtLeast(0)
            val writeLen = minOf(avail, chunkLen)
            if (writeLen > 0) {
                raf.write(raw, srcPos, writeLen)
                srcPos += writeLen
            }
            var pad = chunkLen - writeLen
            while (pad > 0) {
                val z = minOf(pad, zeros.size)
                raf.write(zeros, 0, z)
                pad -= z
            }
        }
    }

    fun extractPartitionToTemp(
        opened: OpenedPayload,
        partition: PartitionManifest,
        tempDir: File,
        partitionIndex: Int,
        partitionCount: Int,
        onProgress: (ExtractProgress) -> Unit,
        onLog: (String, String, Boolean) -> Unit,
        isCancelled: () -> Boolean,
        oldFile: File? = null,
        stageLabel: String = "",
    ): File {
        if (!partition.extractableStandalone) {
            require(oldFile != null && oldFile.isFile && partition.extractableWithOld) {
                "Partition '${partition.name}' uses incremental ops ${partition.opCounts}. " +
                    "Select the full chain to auto-patch from Base T-Card."
            }
            if (partition.oldSha256.isNotBlank()) {
                val (_, oldHash) = oldFile.inputStream().use { StorageHelper.sha256OfStream(it) }
                require(oldHash.equals(partition.oldSha256, ignoreCase = true)) {
                    "Base image SHA-256 mismatch for ${partition.name}: expected ${partition.oldSha256}, got $oldHash"
                }
            }
        }

        if (!tempDir.exists()) tempDir.mkdirs()
        val suffix = if (stageLabel.isNotBlank()) "_${stageLabel.replace(Regex("[^a-zA-Z0-9]"), "")}" else ""
        val partFile = File(tempDir, "${partition.name}${suffix}.img.part")
        if (partFile.exists()) partFile.delete()

        val blockSize = opened.manifest.blockSize.toLong()
        val totalDownloadEst = partition.totalDownloadBytes.coerceAtLeast(1L)
        var bytesDone = 0L
        val prefix = if (stageLabel.isNotBlank()) "[$stageLabel] " else ""
        val oldRaf = if (oldFile != null && partition.operations.any { it.opType == 4 || it.opType in DIFF_OPS }) {
            RandomAccessFile(oldFile, "r")
        } else null

        try {
            RandomAccessFile(partFile, "rw").use { raf ->
                val zeros = ByteArray(minOf(blockSize, 65536L).toInt())
                for ((idx, op) in partition.operations.withIndex()) {
                    if (isCancelled()) throw IllegalStateException("Extraction cancelled by user")

                    onProgress(
                        ExtractProgress(
                            active = true,
                            partitionName = partition.name,
                            partitionIndex = partitionIndex,
                            partitionCount = partitionCount,
                            opIndex = idx + 1,
                            opCount = partition.operations.size,
                            bytesDownloaded = bytesDone,
                            totalBytesEstimate = totalDownloadEst,
                            statusText = "${prefix}${partition.name}.img (${idx + 1}/${partition.operations.size}) — ${opName(op.opType)}",
                        ),
                    )

                    when (op.opType) {
                        6, 7 -> { // ZERO / DISCARD
                            for (ext in op.dstExtents) {
                                raf.seek(ext.startBlock * blockSize)
                                var remaining = ext.numBlocks * blockSize
                                while (remaining > 0L) {
                                    val chunk = minOf(remaining, zeros.size.toLong()).toInt()
                                    raf.write(zeros, 0, chunk)
                                    remaining -= chunk.toLong()
                                }
                            }
                        }
                        4 -> { // SOURCE_COPY
                            val srcBytes = readSrcExtents(oldRaf!!, op.srcExtents, blockSize)
                            if (op.srcSha256.isNotEmpty()) {
                                val gotSrc = MessageDigest.getInstance("SHA-256").digest(srcBytes)
                                if (!gotSrc.contentEquals(op.srcSha256)) {
                                    throw IllegalStateException("SOURCE_COPY src_sha256 mismatch in ${partition.name} op #${idx + 1}")
                                }
                            }
                            writeDstExtents(raf, srcBytes, op.dstExtents, blockSize, zeros)
                        }
                        in DIFF_OPS -> { // BSDIFF, SOURCE_BSDIFF, BROTLI_BSDIFF
                            val srcBytes = readSrcExtents(oldRaf!!, op.srcExtents, blockSize)
                            if (op.srcSha256.isNotEmpty()) {
                                val gotSrc = MessageDigest.getInstance("SHA-256").digest(srcBytes)
                                if (!gotSrc.contentEquals(op.srcSha256)) {
                                    throw IllegalStateException("${opName(op.opType)} src_sha256 mismatch in ${partition.name} op #${idx + 1}")
                                }
                            }
                            val absOffset = opened.payloadBaseOffset + opened.manifest.dataOffset + op.dataOffset
                            val blob = opened.reader.readAt(absOffset, op.dataLength.toInt())
                            bytesDone += op.dataLength
                            if (op.dataSha256.isNotEmpty()) {
                                val got = MessageDigest.getInstance("SHA-256").digest(blob)
                                if (!got.contentEquals(op.dataSha256)) {
                                    throw IllegalStateException("Blob SHA-256 mismatch in ${partition.name} op #${idx + 1} (${opName(op.opType)})")
                                }
                            }
                            val patched = BsdiffPatcher.apply(srcBytes, blob)
                            writeDstExtents(raf, patched, op.dstExtents, blockSize, zeros)
                        }
                        else -> {
                            val absOffset = opened.payloadBaseOffset + opened.manifest.dataOffset + op.dataOffset
                            val blob = opened.reader.readAt(absOffset, op.dataLength.toInt())
                            bytesDone += op.dataLength
                            if (op.dataSha256.isNotEmpty()) {
                                val got = MessageDigest.getInstance("SHA-256").digest(blob)
                                if (!got.contentEquals(op.dataSha256)) {
                                    throw IllegalStateException(
                                        "Blob SHA-256 mismatch in ${partition.name} op #${idx + 1} (${opName(op.opType)})",
                                    )
                                }
                            }
                            val raw = decompressBlob(op.opType, blob)
                            writeDstExtents(raf, raw, op.dstExtents, blockSize, zeros)
                        }
                    }
                }

                if (partition.newSize > 0L) {
                    raf.setLength(partition.newSize)
                }
            }

            val actualSize = partFile.length()
            if (partition.newSize > 0L && actualSize != partition.newSize) {
                throw IllegalStateException(
                    "Size mismatch for ${partition.name}.img: expected ${partition.newSize}, got $actualSize",
                )
            }

            onProgress(
                ExtractProgress(
                    active = true,
                    partitionName = partition.name,
                    partitionIndex = partitionIndex,
                    partitionCount = partitionCount,
                    opIndex = partition.operations.size,
                    opCount = partition.operations.size,
                    bytesDownloaded = bytesDone,
                    totalBytesEstimate = totalDownloadEst,
                    statusText = "${prefix}Verifying SHA-256 of ${partition.name}.img…",
                ),
            )

            val (_, actualHash) = partFile.inputStream().use { StorageHelper.sha256OfStream(it) }
            if (partition.newSha256.isNotBlank() && !actualHash.equals(partition.newSha256, ignoreCase = true)) {
                throw IllegalStateException(
                    "SHA-256 FAILED for ${partition.name}.img!\nexpected=${partition.newSha256}\ngot=$actualHash",
                )
            }

            onLog(
                "VERIFY",
                "${prefix}PASS ${partition.name}.img (${formatBytes(actualSize)}) sha256=${actualHash.take(16)}…",
                false,
            )
            return partFile
        } catch (e: Exception) {
            if (partFile.exists()) partFile.delete()
            onLog("VERIFY", "${prefix}ABORT ${partition.name}.img: ${e.message} (temp file deleted)", true)
            throw e
        } finally {
            runCatching { oldRaf?.close() }
        }
    }

    /**
     * Chain-extract a partition across [Base FULL, Delta 1, Delta 2, ...],
     * verifying SHA-256 at every single hop and deleting intermediate files immediately.
     */
    fun extractChainedPartitionToTemp(
        chainPayloads: List<OpenedPayload>,
        partitionName: String,
        tempDir: File,
        partitionIndex: Int,
        partitionCount: Int,
        onProgress: (ExtractProgress) -> Unit,
        onLog: (String, String, Boolean) -> Unit,
        isCancelled: () -> Boolean,
    ): File {
        require(chainPayloads.isNotEmpty()) { "Empty OTA chain" }
        val latestOpened = chainPayloads.last()
        val latestPart = latestOpened.manifest.partitions.firstOrNull { it.name == partitionName }
            ?: throw IllegalStateException("Partition '$partitionName' missing in latest hop")
        if (latestPart.extractableStandalone || chainPayloads.size == 1) {
            return extractPartitionToTemp(
                opened = latestOpened,
                partition = latestPart,
                tempDir = tempDir,
                partitionIndex = partitionIndex,
                partitionCount = partitionCount,
                onProgress = onProgress,
                onLog = onLog,
                isCancelled = isCancelled,
            )
        }

        var prevFile: File? = null
        try {
            for ((hopIdx, opened) in chainPayloads.withIndex()) {
                val part = opened.manifest.partitions.firstOrNull { it.name == partitionName }
                    ?: throw IllegalStateException("Partition '$partitionName' missing at hop $hopIdx")
                val label = if (hopIdx == 0) "Base" else "Hop$hopIdx"
                val nextFile = extractPartitionToTemp(
                    opened = opened,
                    partition = part,
                    tempDir = tempDir,
                    partitionIndex = partitionIndex,
                    partitionCount = partitionCount,
                    onProgress = onProgress,
                    onLog = onLog,
                    isCancelled = isCancelled,
                    oldFile = prevFile,
                    stageLabel = label,
                )
                prevFile?.delete()
                prevFile = nextFile
            }
            return prevFile!!
        } catch (e: Exception) {
            prevFile?.delete()
            throw e
        }
    }
}
