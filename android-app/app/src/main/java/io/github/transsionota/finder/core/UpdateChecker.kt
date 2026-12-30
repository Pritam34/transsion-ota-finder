package io.github.transsionota.finder.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

sealed class AppUpdateState {
    data object Idle : AppUpdateState()
    data object Checking : AppUpdateState()
    data class UpToDate(val current: String) : AppUpdateState()
    data class Available(
        val tag: String,
        val title: String,
        val notes: String,
        val htmlUrl: String,
        val apkUrl: String? = null,
        val apkName: String? = null,
        val apkSizeBytes: Long = 0L,
    ) : AppUpdateState()
    data class Error(val message: String) : AppUpdateState()
}

sealed class AppDownloadState {
    data object Idle : AppDownloadState()
    data class Downloading(val bytesRead: Long, val totalBytes: Long) : AppDownloadState()
    data class Ready(val apkFile: File) : AppDownloadState()
    data class Error(val message: String) : AppDownloadState()
}

/**
 * Built-in GitHub Release updater ported from ArundharaMods Integrity Detector.
 * Strictly HTTPS, verifies archive validity and matching package name before launch.
 */
object UpdateChecker {
    const val DEFAULT_REPO = "Pritam34/transsion-ota-finder"
    const val TELEGRAM_URL = "https://t.me/arundhara"
    const val UPI_ID = "arundhara@upi"

    fun repoWebUrl(repo: String = DEFAULT_REPO): String = "https://github.com/$repo"

    fun currentVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
    }.getOrDefault("1.0.0")

    fun checkLatest(context: Context, repo: String = DEFAULT_REPO): AppUpdateState {
        val current = currentVersion(context)
        var lastErr: Throwable? = null
        repeat(2) { attempt ->
            val outcome = runCatching {
                val conn = (URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 9000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "TranssionOTA/$current")
                }
                val code = conn.responseCode
                val result = when (code) {
                    200 -> {
                        val body = conn.inputStream.bufferedReader().readText()
                        val json = JSONObject(body)
                        val tag = json.optString("tag_name").trim()
                        val name = json.optString("name").ifBlank { tag }
                        val notes = json.optString("body").ifBlank { "A new release is available on GitHub." }.take(700)
                        val htmlUrl = json.optString("html_url").ifBlank { "${repoWebUrl(repo)}/releases/latest" }

                        var apkUrl: String? = null
                        var apkName: String? = null
                        var apkSize = 0L
                        val assets = json.optJSONArray("assets")
                        if (assets != null) {
                            for (i in 0 until assets.length()) {
                                val a = assets.optJSONObject(i) ?: continue
                                val n = a.optString("name")
                                val dl = a.optString("browser_download_url")
                                if (n.endsWith(".apk", ignoreCase = true) && dl.startsWith("https://", ignoreCase = true)) {
                                    // Prefer non-debug release APK when multiple exist
                                    val isDebug = n.contains("debug", ignoreCase = true)
                                    val curIsDebug = apkName?.contains("debug", ignoreCase = true) == true
                                    if (apkUrl == null || (curIsDebug && !isDebug)) {
                                        apkUrl = dl
                                        apkName = n
                                        apkSize = a.optLong("size", 0L)
                                    }
                                }
                            }
                        }

                        if (isNewerVersion(tag, current)) {
                            AppUpdateState.Available(tag, name, notes, htmlUrl, apkUrl, apkName, apkSize)
                        } else {
                            AppUpdateState.UpToDate(current)
                        }
                    }
                    404 -> AppUpdateState.Error("No published release found")
                    else -> AppUpdateState.Error("GitHub returned HTTP $code")
                }
                conn.disconnect()
                result
            }
            if (outcome.isSuccess) {
                val res = outcome.getOrThrow()
                if (res !is AppUpdateState.Error || attempt == 1) return res
            } else {
                lastErr = outcome.exceptionOrNull()
                if (attempt == 0) runCatching { Thread.sleep(600) }
            }
        }
        return AppUpdateState.Error(lastErr?.message?.take(60) ?: "Offline")
    }

    fun downloadApk(
        context: Context,
        apkUrl: String,
        expectedBytes: Long,
        isCancelled: () -> Boolean,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit,
    ): Result<File> = runCatching {
        require(apkUrl.startsWith("https://", ignoreCase = true)) { "Only HTTPS APK downloads are allowed." }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { runCatching { it.delete() } }
        val tmp = File(dir, "transsion-ota-update.apk.part")
        val target = File(dir, "transsion-ota-update.apk")

        var urlStr = apkUrl
        var conn: HttpURLConnection? = null
        var hops = 0
        while (hops < 5) {
            val c = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 20000
                setRequestProperty("User-Agent", "TranssionOTA/${currentVersion(context)}")
            }
            val code = c.responseCode
            if (code in 301..308) {
                val loc = c.getHeaderField("Location").orEmpty()
                c.disconnect()
                require(loc.startsWith("https://", ignoreCase = true)) { "Redirect left HTTPS." }
                urlStr = loc
                hops++
            } else {
                conn = c
                break
            }
        }
        val activeConn = conn ?: error("Too many redirects while downloading APK.")
        try {
            val code = activeConn.responseCode
            check(code in 200..299) { "Download failed (HTTP $code)." }
            val total = activeConn.contentLengthLong.takeIf { it > 0L } ?: expectedBytes
            var readTotal = 0L
            var lastEmit = 0L
            activeConn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        if (isCancelled()) error("Download cancelled.")
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readTotal += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 80L || (total > 0L && readTotal >= total)) {
                            lastEmit = now
                            onProgress(readTotal, total)
                        }
                    }
                }
            }
            check(readTotal > 512 * 1024L) { "Downloaded APK is unexpectedly small ($readTotal bytes)." }
            if (expectedBytes > 0L && readTotal != expectedBytes) {
                error("Download incomplete ($readTotal / $expectedBytes bytes).")
            }
        } finally {
            activeConn.disconnect()
        }

        @Suppress("DEPRECATION")
        val archive = context.packageManager.getPackageArchiveInfo(tmp.absolutePath, PackageManager.GET_META_DATA)
            ?: error("Downloaded file is not a valid Android APK.")
        check(archive.packageName == context.packageName) {
            "APK package mismatch (${archive.packageName})."
        }

        if (target.exists()) target.delete()
        check(tmp.renameTo(target)) { "Could not finalize downloaded APK." }
        target
    }.onFailure {
        runCatching { File(context.cacheDir, "updates/transsion-ota-update.apk.part").delete() }
    }

    fun canInstallPackages(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else true

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }
    }

    fun installApk(context: Context, apkFile: File): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun isNewerVersion(remoteRaw: String, localRaw: String): Boolean {
        val r = remoteRaw.trim().removePrefix("v").removePrefix("V").split('.', '-', '+').mapNotNull { it.toIntOrNull() }
        val l = localRaw.trim().removePrefix("v").removePrefix("V").split('.', '-', '+').mapNotNull { it.toIntOrNull() }
        val len = maxOf(r.size, l.size)
        for (i in 0 until len) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }
}
