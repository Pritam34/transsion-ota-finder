package io.github.transsionota.finder.core

import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.brotli.dec.BrotliInputStream
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin BSDF2 (AOSP bsdiff v2) and legacy BSDIFF40 patcher.
 * Supports stream compression types:
 *  - 0: uncompressed
 *  - 1: bzip2 (Apache Commons Compress)
 *  - 2: brotli (org.brotli:dec, pure Java ~98 KB)
 */
object BsdiffPatcher {

    private fun offtin(buf: ByteArray, offset: Int): Long {
        val raw = ByteBuffer.wrap(buf, offset, 8).order(ByteOrder.LITTLE_ENDIAN).long
        val mag = raw and 0x7FFFFFFFFFFFFFFFL
        return if ((raw ushr 63) != 0L) -mag else mag
    }

    private fun decodeStream(compType: Int, data: ByteArray): ByteArray = when (compType) {
        0 -> data
        1 -> BZip2CompressorInputStream(ByteArrayInputStream(data), true).use { it.readBytes() }
        2 -> BrotliInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
        else -> throw IllegalStateException("Unsupported BSDF2 stream compression type: $compType")
    }

    fun apply(oldData: ByteArray, patch: ByteArray): ByteArray {
        require(patch.size >= 32) { "BSDF patch too short (${patch.size} B)" }

        val ctrlComp: Int
        val diffComp: Int
        val extraComp: Int
        val isBsdf2 = patch[0] == 'B'.code.toByte() &&
            patch[1] == 'S'.code.toByte() &&
            patch[2] == 'D'.code.toByte() &&
            patch[3] == 'F'.code.toByte() &&
            patch[4] == '2'.code.toByte()
        val isLegacy = String(patch, 0, 8, Charsets.US_ASCII) == "BSDIFF40"

        when {
            isBsdf2 -> {
                ctrlComp = patch[5].toInt() and 0xFF
                diffComp = patch[6].toInt() and 0xFF
                extraComp = patch[7].toInt() and 0xFF
            }
            isLegacy -> {
                ctrlComp = 1
                diffComp = 1
                extraComp = 1
            }
            else -> throw IllegalStateException("Unsupported bsdiff header magic")
        }

        val ctrlLen = offtin(patch, 8)
        val diffLen = offtin(patch, 16)
        val newSize = offtin(patch, 24)
        require(ctrlLen >= 0L && diffLen >= 0L && newSize >= 0L) {
            "Invalid BSDF header lengths: ctrl=$ctrlLen diff=$diffLen new=$newSize"
        }
        val ctrlStart = 32
        val diffStart = ctrlStart + ctrlLen.toInt()
        val extraStart = diffStart + diffLen.toInt()
        require(extraStart <= patch.size) { "Truncated BSDF patch before extra stream" }

        val ctrl = decodeStream(ctrlComp, patch.copyOfRange(ctrlStart, diffStart))
        val diff = decodeStream(diffComp, patch.copyOfRange(diffStart, extraStart))
        val extra = decodeStream(extraComp, patch.copyOfRange(extraStart, patch.size))

        val out = ByteArray(newSize.toInt())
        var oldPos = 0L
        var newPos = 0
        var ctrlPos = 0
        var diffPos = 0
        var extraPos = 0
        val newLen = out.size
        val oldLen = oldData.size.toLong()

        while (newPos < newLen) {
            require(ctrlPos + 24 <= ctrl.size) { "Corrupt BSDF control stream (EOF)" }
            val addLenL = offtin(ctrl, ctrlPos)
            val copyLenL = offtin(ctrl, ctrlPos + 8)
            val seekLen = offtin(ctrl, ctrlPos + 16)
            ctrlPos += 24

            require(addLenL >= 0L && copyLenL >= 0L) { "Negative BSDF control lengths" }
            val addLen = addLenL.toInt()
            val copyLen = copyLenL.toInt()
            require(newPos + addLen <= newLen && diffPos + addLen <= diff.size) {
                "Corrupt BSDF diff bounds"
            }

            if (addLen > 0) {
                for (i in 0 until addLen) {
                    val op = oldPos + i
                    val ov = if (op in 0 until oldLen) oldData[op.toInt()].toInt() else 0
                    out[newPos + i] = ((diff[diffPos + i].toInt() + ov) and 0xFF).toByte()
                }
                newPos += addLen
                oldPos += addLen
                diffPos += addLen
            }

            require(newPos + copyLen <= newLen && extraPos + copyLen <= extra.size) {
                "Corrupt BSDF extra bounds"
            }
            if (copyLen > 0) {
                System.arraycopy(extra, extraPos, out, newPos, copyLen)
                newPos += copyLen
                extraPos += copyLen
            }

            oldPos += seekLen
        }
        return out
    }
}
