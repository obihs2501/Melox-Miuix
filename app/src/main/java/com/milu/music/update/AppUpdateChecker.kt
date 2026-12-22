package com.milu.music.update

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val notes: String,
    val releasePageUrl: String,
    val apkDownloadUrl: String?,
) {
    val preferredDownloadUrl: String
        get() = apkDownloadUrl ?: releasePageUrl

    val mirroredDownloadUrl: String?
        get() = apkDownloadUrl?.takeIf { it.startsWith("https://github.com/") }
            ?.let { "https://gh-proxy.org/$it" }
}

internal sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: AppReleaseInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class Failed(val reason: String) : UpdateCheckResult
}

internal object AppUpdateChecker {
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/obihs2501/Melox-Miuix/releases/latest"
    private const val RELEASES_PAGE_URL =
        "https://github.com/obihs2501/Melox-Miuix/releases/latest"
    private const val USER_AGENT = "MiluMiuix-Updater/1.0"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_BYTES = 512 * 1024

    suspend fun checkLatest(currentVersion: String): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val body = fetchLatestReleaseJson()
            val release = parseReleaseJson(body)
                ?: return@withContext UpdateCheckResult.Failed("未找到有效发布信息")
            if (isRemoteVersionNewer(currentVersion, release.versionName)) {
                UpdateCheckResult.UpdateAvailable(release)
            } else {
                UpdateCheckResult.UpToDate(normalizeVersion(currentVersion))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            UpdateCheckResult.Failed(error.message ?: error.javaClass.simpleName)
        }
    }

    private fun fetchLatestReleaseJson(): String {
        val conn = URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > MAX_BYTES) throw IOException("Response too large")
                    out.write(buf, 0, read)
                }
                out.toByteArray().toString(Charsets.UTF_8)
            }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    internal fun parseReleaseJson(raw: String): AppReleaseInfo? {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val tag = root.optString("tag_name").trim()
        if (tag.isEmpty()) return null
        val version = normalizeVersion(tag)
        val title = root.optString("name").trim().ifBlank { tag }
        val notes = root.optString("body").trim()
        val htmlUrl = root.optString("html_url").trim().ifBlank { RELEASES_PAGE_URL }
        val assets = root.optJSONArray("assets")
        var apkUrl: String? = null
        if (assets != null) {
            for (index in 0 until assets.length()) {
                val item = assets.optJSONObject(index) ?: continue
                val name = item.optString("name")
                val url = item.optString("browser_download_url").trim()
                if (url.isBlank()) continue
                if (name.endsWith("arm64-v8a-release.apk", ignoreCase = true)) {
                    apkUrl = url
                    break
                }
                if (apkUrl == null && name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = url
                }
            }
        }
        return AppReleaseInfo(
            tagName = tag,
            versionName = version,
            title = title,
            notes = notes,
            releasePageUrl = htmlUrl,
            apkDownloadUrl = apkUrl,
        )
    }

    internal fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    internal fun isRemoteVersionNewer(currentVersion: String, remoteVersion: String): Boolean {
        val cur = parseVersionParts(currentVersion)
        val rem = parseVersionParts(remoteVersion)
        val maxLen = maxOf(cur.numbers.size, rem.numbers.size)
        for (i in 0 until maxLen) {
            val c = cur.numbers.getOrElse(i) { 0 }
            val r = rem.numbers.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        if (cur.preRelease != rem.preRelease) {
            if (cur.preRelease != null && rem.preRelease == null) return true
            if (cur.preRelease == null && rem.preRelease != null) return false
            return (rem.preRelease ?: "") > (cur.preRelease ?: "")
        }
        return false
    }

    private data class VersionParts(val numbers: List<Int>, val preRelease: String?)

    private fun parseVersionParts(raw: String): VersionParts {
        val clean = normalizeVersion(raw)
        val dash = clean.indexOf('-')
        val core = if (dash >= 0) clean.substring(0, dash) else clean
        val pre = if (dash >= 0) clean.substring(dash + 1).ifBlank { null } else null
        val nums = core.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        return VersionParts(nums, pre)
    }
}
