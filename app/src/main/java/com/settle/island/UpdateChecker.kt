package com.settle.island

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Scans GitHub Releases & main branch commits for self-updates and installs APK assets. */
object UpdateChecker {
    private const val OWNER = "DeltabsoluteZero"
    private const val REPO = "SettleIsland-Pre-release"
    const val REPO_URL = "https://github.com/$OWNER/$REPO"
    const val ACTIONS_URL = "https://github.com/$OWNER/$REPO/actions"

    data class UpdateResult(
        val hasUpdate: Boolean,
        val latestVersion: String,
        val currentVersion: String,
        val notes: String,
        val apkDownloadUrl: String?,
        val htmlUrl: String,
        val latestSha: String
    )

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 9000
            readTimeout = 9000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "SettleIsland-Android")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw Exception("HTTP $code")
            body
        } finally {
            conn.disconnect()
        }
    }

    fun scan(ctx: Context): UpdateResult {
        val sp = Prefs.sp(ctx)
        val pkgInfo = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        val appVer = pkgInfo.versionName ?: "1.0"
        val savedSha = sp.getString("installed_sha", "") ?: ""

        // 1. Check latest commit on main
        var latestSha = ""
        var commitMsg = ""
        var commitUrl = REPO_URL
        try {
            val cJson = JSONObject(httpGet("https://api.github.com/repos/$OWNER/$REPO/commits/main"))
            latestSha = cJson.optString("sha", "").take(7)
            commitMsg = cJson.optJSONObject("commit")?.optString("message", "")?.lines()?.firstOrNull() ?: ""
            commitUrl = cJson.optString("html_url", REPO_URL)
        } catch (_: Exception) {}

        // 2. Check releases (latest or first pre-release)
        var releaseTag = ""
        var releaseNotes = ""
        var apkUrl: String? = null
        var releaseHtml = REPO_URL
        try {
            val relArr = JSONArray(httpGet("https://api.github.com/repos/$OWNER/$REPO/releases"))
            if (relArr.length() > 0) {
                val rel = relArr.getJSONObject(0)
                releaseTag = rel.optString("tag_name", "")
                releaseNotes = rel.optString("body", "").ifBlank { rel.optString("name", "") }
                releaseHtml = rel.optString("html_url", REPO_URL)
                val assets = rel.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = a.optString("browser_download_url", null)
                            break
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        val latestDisplay = when {
            releaseTag.isNotEmpty() && latestSha.isNotEmpty() -> "$releaseTag ($latestSha)"
            releaseTag.isNotEmpty() -> releaseTag
            latestSha.isNotEmpty() -> "main@$latestSha"
            else -> appVer
        }

        val currentDisplay = if (savedSha.isNotEmpty()) "$appVer ($savedSha)" else appVer

        val hasUpdate = when {
            releaseTag.isNotEmpty() && isNewerVersion(releaseTag, appVer) -> true
            latestSha.isNotEmpty() && savedSha.isNotEmpty() && latestSha != savedSha -> true
            else -> false
        }

        val notes = buildString {
            if (releaseNotes.isNotBlank()) append(releaseNotes.trim())
            if (commitMsg.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append("Latest commit: $commitMsg")
            }
            if (isEmpty()) append("Connected to $OWNER/$REPO")
        }

        return UpdateResult(
            hasUpdate = hasUpdate,
            latestVersion = latestDisplay,
            currentVersion = currentDisplay,
            notes = notes,
            apkDownloadUrl = apkUrl,
            htmlUrl = if (apkUrl != null) releaseHtml else if (releaseTag.isNotEmpty()) releaseHtml else ACTIONS_URL,
            latestSha = latestSha
        )
    }

    private fun isNewerVersion(remote: String, current: String): Boolean {
        val rParts = remote.trimStart('v', 'V').split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val cParts = current.trimStart('v', 'V').split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val len = maxOf(rParts.size, cParts.size)
        for (i in 0 until len) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    fun markInstalled(ctx: Context, sha: String) {
        if (sha.isNotEmpty()) {
            Prefs.sp(ctx).edit().putString("installed_sha", sha).apply()
        }
    }

    fun downloadAndInstallApk(ctx: Context, urlStr: String, onProgress: (Int) -> Unit) {
        val otaDir = File(ctx.cacheDir, "ota").apply { mkdirs() }
        otaDir.listFiles()?.forEach { it.delete() }
        val outFile = File(otaDir, "SettleIsland-update.apk")

        var currentUrl = urlStr
        var conn: HttpURLConnection? = null
        for (redirect in 0 until 6) {
            val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("User-Agent", "SettleIsland-Android")
            }
            val code = c.responseCode
            if (code in 301..308) {
                val loc = c.getHeaderField("Location")
                if (loc == null) { c.disconnect(); break }
                currentUrl = URL(URL(currentUrl), loc).toString()
                c.disconnect()
            } else {
                conn = c
                break
            }
        }

        val activeConn = conn ?: throw IllegalStateException("Redirect loop")
        try {
            if (activeConn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${activeConn.responseCode}")
            }
            val total = activeConn.contentLengthLong.coerceAtLeast(1L)
            activeConn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    var readTotal = 0L
                    var n: Int
                    while (input.read(buf).also { n = it } != -1) {
                        output.write(buf, 0, n)
                        readTotal += n
                        onProgress(((readTotal * 100L) / total).toInt().coerceIn(0, 100))
                    }
                }
            }
        } finally {
            activeConn.disconnect()
        }

        val uri: Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", outFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(installIntent)
    }
}
