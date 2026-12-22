package com.milu.music.asmr

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal class AlistNotFoundException(
    val missingPath: String,
    val parentPath: String,
    message: String = "目录不存在或已移动",
) : IOException(message)

internal data class AlistListPage(
    val path: String,
    val entries: List<AlistEntry>,
    val total: Int,
    val page: Int,
    val perPage: Int,
) {
    val hasMore: Boolean
        get() = page * perPage < total && entries.isNotEmpty()
}

/**
 * Standard AList v3 client for `asmr.gay` (`one.asmr.gay` / `www.asmrgay.com`) and any
 * user-configured AList audio server.
 */
internal class AlistApiClient(
    private val baseUrlProvider: () -> String,
) {
    private val dirCache = ConcurrentHashMap<String, AlistListPage>()

    fun cachedDir(path: String): AlistListPage? = dirCache[normalizePath(path)]

    fun clearDirCache() {
        dirCache.clear()
    }
    private fun normalizedBase(raw: String): String =
        raw.trim().removeSuffix("/").ifBlank { DEFAULT_MIRROR }

    private fun candidateBases(): List<String> {
        val preferred = normalizedBase(baseUrlProvider())
        return (listOf(preferred) + BUILTIN_MIRRORS).distinct()
    }

    fun directDownloadUrl(path: String, sign: String = "", baseUrl: String = normalizedBase(baseUrlProvider())): String {
        val normalized = normalizePath(path)
        val encodedSegments = normalized.split('/').joinToString("/") { segment ->
            if (segment.isEmpty()) "" else URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }
        return buildString {
            append(baseUrl.removeSuffix("/"))
            append("/d")
            append(encodedSegments)
            if (sign.isNotBlank()) {
                append("?sign=").append(URLEncoder.encode(sign, "UTF-8"))
            }
        }
    }

    suspend fun listDir(
        path: String,
        page: Int = 1,
        perPage: Int = 100,
        forceRefresh: Boolean = false,
    ): AlistListPage {
        val safePath = normalizePath(path)
        val safePage = page.coerceAtLeast(1)
        val safePerPage = perPage.coerceIn(1, 200)
        if (!forceRefresh && safePage == 1) {
            dirCache[safePath]?.let { return it }
        }
        val payload = JSONObject()
            .put("path", safePath)
            .put("password", "")
            .put("page", safePage)
            .put("per_page", safePerPage)
            .put("refresh", false)
            .toString()
        val (_, body) = postJsonWithFallback("/api/fs/list", payload)
        val root = JSONObject(body)
        val code = root.optInt("code", 0)
        if (code != 200) {
            val msg = root.optString("message").ifBlank { "HTTP $code" }
            if (safePath != "/" && isNotFoundMessage(msg)) {
                val recovered = recoverMovedDir(safePath, safePage, safePerPage)
                if (recovered != null) return recovered
                throw AlistNotFoundException(
                    missingPath = safePath,
                    parentPath = parentPathOf(safePath),
                    message = "该目录在站点中已移动或失效",
                )
            }
            throw IOException(msg)
        }
        val data = root.optJSONObject("data") ?: JSONObject()
        val arr = data.optJSONArray("content") ?: JSONArray()
        val entries = parseEntries(arr, parentPath = safePath)
        val total = data.optInt("total", entries.size)
        val result = AlistListPage(
            path = safePath,
            entries = entries,
            total = total,
            page = safePage,
            perPage = safePerPage,
        )
        if (safePage == 1) {
            if (dirCache.size > MAX_DIR_CACHE_ENTRIES) dirCache.clear()
            dirCache[safePath] = result
        }
        return result
    }

    private suspend fun recoverMovedDir(
        missingPath: String,
        page: Int,
        perPage: Int,
    ): AlistListPage? {
        val parent = parentPathOf(missingPath)
        val targetName = missingPath.substringAfterLast('/')
        if (targetName.isBlank()) return null
        val parentPage = runCatching { listDir(parent, page = 1, perPage = 200) }.getOrNull() ?: return null
        val targetNorm = normalizeFuzzyDirName(targetName)
        val targetRj = extractRjWorkId(targetName)
        val matched = parentPage.entries.firstOrNull { entry ->
            entry.isDir && (
                normalizeFuzzyDirName(entry.name) == targetNorm ||
                    (targetRj != null && extractRjWorkId(entry.name) == targetRj)
                )
        } ?: return null
        if (matched.path == missingPath) return null
        return runCatching { listDir(matched.path, page = page, perPage = perPage) }.getOrNull()
    }

    private fun isNotFoundMessage(msg: String): Boolean {
        val lower = msg.lowercase()
        return "not found" in lower || "no such" in lower || "不存在" in lower
    }

    private fun normalizeFuzzyDirName(name: String): String =
        Normalizer.normalize(name, Normalizer.Form.NFKC)
            .replace("...", "…")
            .replace("⋯", "…")
            .replace(Regex("\\s+"), "")
            .lowercase()

    suspend fun search(
        keywords: String,
        parent: String = "/",
        page: Int = 1,
        perPage: Int = 40,
    ): AlistListPage {
        val trimmed = keywords.trim()
        if (trimmed.isEmpty()) return listDir(parent, page, perPage)
        val safePage = page.coerceAtLeast(1)
        val safePerPage = perPage.coerceIn(1, 100)
        val payload = JSONObject()
            .put("parent", normalizePath(parent))
            .put("keywords", trimmed)
            .put("scope", 0)
            .put("page", safePage)
            .put("per_page", safePerPage)
            .put("password", "")
            .toString()
        val (_, body) = postJsonWithFallback("/api/fs/search", payload)
        val root = JSONObject(body)
        if (root.optInt("code", 0) != 200) {
            throw IOException(root.optString("message").ifBlank { "搜索失败" })
        }
        val data = root.optJSONObject("data") ?: JSONObject()
        val arr = data.optJSONArray("content") ?: JSONArray()
        val entries = parseEntries(arr, parentPath = null)
        val total = data.optInt("total", entries.size)
        return AlistListPage(
            path = normalizePath(parent),
            entries = entries,
            total = total,
            page = safePage,
            perPage = safePerPage,
        )
    }

    /** Resolves a direct streamable URL for an AList file path, falling back to `/d/...`. */
    suspend fun resolveRawUrl(path: String, sign: String = ""): String = withContext(Dispatchers.IO) {
        val safePath = normalizePath(path)
        val payload = JSONObject()
            .put("path", safePath)
            .put("password", "")
            .toString()
        for (base in candidateBases()) {
            try {
                val raw = httpPostJson("$base/api/fs/get", payload)
                val root = JSONObject(raw)
                if (root.optInt("code", 0) == 200) {
                    val data = root.optJSONObject("data")
                    val rawUrl = data?.optString("raw_url")?.trim().orEmpty()
                    if (rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true)) {
                        return@withContext rawUrl
                    }
                    val resolvedSign = data?.optString("sign")?.trim().orEmpty().ifBlank { sign }
                    return@withContext directDownloadUrl(safePath, resolvedSign, base)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Log.w(TAG, "AList get failed on $base for $safePath: ${error.message}")
            }
        }
        directDownloadUrl(safePath, sign)
    }

    suspend fun fetchSubtitleText(path: String, sign: String = ""): String? = withContext(Dispatchers.IO) {
        try {
            val url = resolveRawUrl(path, sign)
            val bytes = httpGetBytes(url)
            decodeSmartTextBytes(bytes, hintName = path.substringAfterLast('/'))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Log.w(TAG, "Failed to fetch AList subtitle $path: ${error.message}")
            null
        }
    }

    suspend fun downloadFileBytes(path: String, sign: String = "", maxBytes: Int = 25 * 1024 * 1024): ByteArray =
        withContext(Dispatchers.IO) {
            val url = resolveRawUrl(path, sign)
            httpGetBytes(url, maxBytes)
        }

    internal fun parseEntries(array: JSONArray, parentPath: String?): List<AlistEntry> {
        val out = ArrayList<AlistEntry>(array.length())
        for (index in 0 until array.length()) {
            val o = array.optJSONObject(index) ?: continue
            val name = o.optString("name").trim()
            val parent = parentPath ?: o.optString("parent", "/")
            if (name.isEmpty() || shouldIgnoreFile(name, parent)) continue
            val isDir = o.optBoolean("is_dir", false)
            val fullPath = joinPath(parent, name)
            out.add(
                AlistEntry(
                    name = name,
                    path = fullPath,
                    isDir = isDir,
                    sizeBytes = o.optLong("size", 0L).coerceAtLeast(0L),
                    modified = o.optString("modified").trim(),
                    sign = o.optString("sign").trim(),
                    thumb = o.optString("thumb").trim(),
                ),
            )
        }
        return out
    }

    private suspend fun postJsonWithFallback(endpoint: String, jsonBody: String): Pair<String, String> =
        withContext(Dispatchers.IO) {
            var lastError: Throwable? = null
            for (base in candidateBases()) {
                try {
                    val reply = httpPostJson("$base$endpoint", jsonBody)
                    return@withContext base to reply
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    lastError = error
                    Log.w(TAG, "AList mirror $base failed for $endpoint: ${error.message}")
                }
            }
            throw (lastError ?: IOException("ASMR.gay 线路暂不可用"))
        }

    private fun httpPostJson(rawUrl: String, jsonBody: String): String {
        val conn = URL(rawUrl).openConnection() as HttpURLConnection
        return try {
            val bytes = jsonBody.toByteArray(Charsets.UTF_8)
            conn.requestMethod = "POST"
            conn.connectTimeout = 8_000
            conn.readTimeout = 12_000
            conn.useCaches = false
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept-Encoding", "gzip, deflate")
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val body = readBody(conn).toString(Charsets.UTF_8)
            if (code !in 200..299) throw IOException("HTTP $code")
            body
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun httpGetBytes(rawUrl: String, maxBytes: Int = MAX_RESPONSE_BYTES): ByteArray {
        val conn = URL(rawUrl).openConnection() as HttpURLConnection
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 8_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = true
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "*/*")
            conn.setRequestProperty("Accept-Encoding", "gzip, deflate")
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            readBody(conn, maxBytes)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun readBody(conn: HttpURLConnection, maxBytes: Int = MAX_RESPONSE_BYTES): ByteArray {
        val encoding = conn.contentEncoding.orEmpty().lowercase()
        val raw = if (conn.responseCode >= 400) conn.errorStream else conn.inputStream
        if (raw == null) return ByteArray(0)
        val input: InputStream = when {
            "gzip" in encoding -> GZIPInputStream(raw)
            "deflate" in encoding -> InflaterInputStream(raw)
            else -> raw
        }
        return input.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(buf)
                if (read < 0) break
                total += read
                if (total > maxBytes) throw IOException("Response too large")
                out.write(buf, 0, read)
            }
            out.toByteArray()
        }
    }

    companion object {
        private const val TAG = "AlistApi"
        private const val MAX_DIR_CACHE_ENTRIES = 80
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024

        const val DEFAULT_MIRROR = "https://one.asmr.gay"
        val BUILTIN_MIRRORS = listOf(
            "https://one.asmr.gay",
            "https://www.asmrgay.com",
            "https://asmrgay.net",
        )

        val QUICK_PATHS = listOf(
            "全部目录" to "/",
            "中文音声" to "/asmr/中文音声",
            "音声汉化" to "/asmr/音声汉化",
            "橙澄子汉化组" to "/asmr/橙澄子汉化组",
            "风花雪月汉化组" to "/asmr/风花雪月汉化组",
            "清软喵" to "/asmr/清软喵",
        )

        internal fun shouldIgnoreFile(name: String, parentPath: String = "/"): Boolean {
            if (name.startsWith("._") || name.equals(".DS_Store", ignoreCase = true)) return true
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext in setOf("url", "lnk", "nfo", "torrent", "db", "ini")) return true
            val normalizedParent = normalizePath(parentPath)
            val isSiteRoot = normalizedParent == "/" || normalizedParent in SITE_TOP_DIRS
            if (isSiteRoot && ext in setOf("md", "txt")) return true
            val lower = name.lowercase()
            if (lower in SITE_NOTICE_NAMES) return true
            return false
        }

        private val SITE_TOP_DIRS = setOf("/asmr", "/asmr2", "/asmr3", "/asmr4", "/asmr5", "/asmr6")
        private val SITE_NOTICE_NAMES = setOf(
            "donate.md", "主页.md", "常见问题.md", "更新内容.md", "z历史更新内容.md", "readme1~6.md",
        )

        internal fun normalizePath(path: String): String {
            val trimmed = path.trim()
            if (trimmed.isEmpty() || trimmed == "/") return "/"
            val withLeading = if (trimmed.startsWith('/')) trimmed else "/$trimmed"
            return withLeading.replace(Regex("/{2,}"), "/").removeSuffix("/").ifEmpty { "/" }
        }

        internal fun joinPath(parent: String, name: String): String {
            val base = normalizePath(parent)
            val cleanName = name.trimStart('/')
            return if (base == "/") "/$cleanName" else "$base/$cleanName"
        }

        internal fun parentPathOf(path: String): String {
            val normalized = normalizePath(path)
            if (normalized == "/") return "/"
            val idx = normalized.lastIndexOf('/')
            return if (idx <= 0) "/" else normalized.substring(0, idx)
        }
    }
}
