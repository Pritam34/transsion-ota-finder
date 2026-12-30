package io.github.transsionota.finder.core

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest

/**
 * Handles scoped Downloads/TranssionOTAFinder/<folder>/ output and SAF SHA-256 verification.
 */
object StorageHelper {

    fun sanitizeFolderName(raw: String): String =
        raw.replace(Regex("""[^A-Za-z0-9._-]+"""), "_").trim('_').ifBlank { "ota_images" }

    fun saveFileToDownloads(
        context: Context,
        subFolder: String,
        fileName: String,
        mimeType: String,
        sourceFile: File,
    ): String {
        val safeFolder = sanitizeFolderName(subFolder)
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/TranssionOTAFinder/$safeFolder"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Failed to create MediaStore entry for $fileName")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { inp -> inp.copyTo(out, 256 * 1024) }
                } ?: throw IllegalStateException("Failed to open output stream for $fileName")
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            return "$relativePath/$fileName"
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "TranssionOTAFinder/$safeFolder",
            )
            if (!dir.exists() && !dir.mkdirs()) {
                throw IllegalStateException("Could not create ${dir.absolutePath}")
            }
            val target = File(dir, fileName)
            sourceFile.copyTo(target, overwrite = true)
            return target.absolutePath
        }
    }

    fun sha256OfStream(input: InputStream): Pair<Long, String> {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(256 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
            total += n
        }
        return total to md.digest().toHexLower()
    }

    fun verifySafUri(
        context: Context,
        uri: Uri,
        manifest: PayloadManifest?,
    ): VerifyFileResult {
        val resolver = context.contentResolver
        var displayName = uri.lastPathSegment ?: "selected.img"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) displayName = c.getString(idx) ?: displayName
            }
        }
        val (size, hash) = resolver.openInputStream(uri)?.use { sha256OfStream(it) }
            ?: throw IllegalStateException("Cannot open selected file")

        var matchedPart: String? = null
        var matchesExpected: Boolean? = null
        if (manifest != null) {
            val byHash = manifest.partitions.firstOrNull { it.newSha256.equals(hash, ignoreCase = true) }
            if (byHash != null) {
                matchedPart = byHash.name
                matchesExpected = true
            } else {
                val baseName = displayName.substringBeforeLast('.')
                val byName = manifest.partitions.firstOrNull { it.name.equals(baseName, ignoreCase = true) }
                if (byName != null && byName.newSha256.isNotBlank()) {
                    matchedPart = byName.name
                    matchesExpected = false
                }
            }
        }

        return VerifyFileResult(
            fileName = displayName,
            size = size,
            sha256 = hash,
            matchedPartition = matchedPart,
            matchesExpected = matchesExpected,
        )
    }
}

fun ByteArray.toHexLower(): String {
    val chars = CharArray(size * 2)
    val hex = "0123456789abcdef"
    for (i in indices) {
        val v = this[i].toInt() and 0xFF
        chars[i * 2] = hex[v ushr 4]
        chars[i * 2 + 1] = hex[v and 0x0F]
    }
    return String(chars)
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format("%.2f GB", bytes / gb)
        bytes >= mb -> String.format("%.1f MB", bytes / mb)
        bytes >= kb -> String.format("%.1f KB", bytes / kb)
        else -> "$bytes B"
    }
}
