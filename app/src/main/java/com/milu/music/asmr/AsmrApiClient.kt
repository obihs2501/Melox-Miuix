package com.milu.music.asmr

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class AsmrWorkOrder(val apiValue: String) {
    CREATE_DATE("create_date"),
    RELEASE("release"),
    DL_COUNT("dl_count"),
    RATING("rate_average_2dp"),
    RANDOM("random"),
}

internal data class AsmrRemoteTag(
    val id: Long,
    val name: String,
    val zhName: String,
    val enName: String,
    val count: Int,
)

internal class AsmrApiClient(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String?,
) {
    @Volatile
    private var cachedTags: List<AsmrRemoteTag>? = null

    suspend fun fetchTags(): List<AsmrRemoteTag> {
        cachedTags?.let { return it }
        val loaded = runCatching {
            val (_, body) = getWithFallback("/api/tags/")
            val arr = JSONArray(body)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optLong("id", -1L)
                    val name = o.optString("name").trim()
                    if (id <= 0L || name.isEmpty()) continue
                    val i18n = o.optJSONObject("i18n")
                    val zh = i18n?.optJSONObject("zh-cn")?.optString("name")?.trim().orEmpty()
                    val en = i18n?.optJSONObject("en-us")?.optString("name")?.trim().orEmpty()
                    val count = o.optInt("count", 0).coerceAtLeast(0)
                    add(AsmrRemoteTag(id, name, zh, en, count))
                }
            }
        }.getOrDefault(emptyList())
        if (loaded.isNotEmpty()) cachedTags = loaded
        return loaded
    }

    suspend fun resolveTagQuery(aliases: List<String>, fallbackKeyword: String): String {
        val tags = fetchTags()
        if (tags.isNotEmpty()) {
            val exact = aliases.firstNotNullOfOrNull { alias ->
                tags.filter {
                    it.zhName.equals(alias, ignoreCase = true) ||
                        it.name.equals(alias, ignoreCase = true) ||
                        it.enName.equals(alias, ignoreCase = true)
                }.maxByOrNull { it.count }
            }
            if (exact != null) return "\$tag:${exact.name}\$"
            val partial = aliases.firstNotNullOfOrNull { alias ->
                tags.filter {
                    it.zhName.contains(alias, ignoreCase = true) ||
                        it.name.contains(alias, ignoreCase = true)
                }.maxByOrNull { it.count }
            }
            if (partial != null) return "\$tag:${partial.name}\$"
        }
        return fallbackKeyword
    }
    private fun normalizedBase(raw: String): String =
        raw.trim().removeSuffix("/").ifBlank { DEFAULT_MIRROR }

    private fun candidateBases(): List<String> {
        val preferred = normalizedBase(baseUrlProvider())
        return (listOf(preferred) + BUILTIN_MIRRORS).distinct()
    }

    suspend fun fetchWorks(
        order: AsmrWorkOrder = AsmrWorkOrder.CREATE_DATE,
        page: Int = 1,
        pageSize: Int = 20,
        subtitleOnly: Boolean = false,
        seed: Int? = null,
    ): AsmrWorkPage {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 60)
        val query = buildString {
            append("/api/works?order=").append(order.apiValue)
            append("&sort=desc&page=").append(safePage)
            append("&pageSize=").append(safeSize)
            append("&subtitle=").append(if (subtitleOnly) "1" else "0")
            if (order == AsmrWorkOrder.RANDOM && seed != null) {
                append("&seed=").append(seed)
            }
        }
        val (base, body) = getWithFallback(query)
        return parseWorkPage(JSONObject(body), base, safePage, safeSize)
    }

    suspend fun searchWorks(
        keyword: String,
        order: AsmrWorkOrder = AsmrWorkOrder.DL_COUNT,
        page: Int = 1,
        pageSize: Int = 20,
        subtitleOnly: Boolean = false,
    ): AsmrWorkPage {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            return fetchWorks(order = order, page = page, pageSize = pageSize, subtitleOnly = subtitleOnly)
        }
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 60)
        val encoded = URLEncoder.encode(trimmed, "UTF-8").replace("+", "%20")
        val path = "/api/search/$encoded?order=${order.apiValue}&sort=desc" +
            "&page=$safePage&pageSize=$safeSize&subtitle=${if (subtitleOnly) "1" else "0"}"
        val (base, body) = getWithFallback(path)
        return parseWorkPage(JSONObject(body), base, safePage, safeSize)
    }

    suspend fun fetchWorkInfo(workId: Long): AsmrWork? {
        if (workId <= 0L) return null
        val direct = runCatching {
            val (base, body) = getWithFallback("/api/workInfo/$workId")
            parseWork(JSONObject(body), base)
        }.getOrNull()
        if (direct != null) return direct
        val rj = if (workId >= 1_000_000L) "RJ%08d".format(workId) else "RJ%06d".format(workId)
        return runCatching {
            searchWorks(rj, page = 1, pageSize = 5).works.firstOrNull { it.id == workId }
        }.getOrNull()
    }

    suspend fun fetchTracks(workId: Long): List<AsmrTrackNode> {
        if (workId <= 0L) return emptyList()
        val (base, body) = getWithFallback("/api/tracks/$workId?v=2")
        val array = JSONArray(body)
        return parseTrackNodes(array, base, "")
    }

    suspend fun fetchSubtitleText(url: String): String? = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext null
        try {
            val bytes = httpGetBytes(url, includeAuth = false, timeoutMs = 12_000)
            decodeSubtitleBytes(bytes)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Log.w(TAG, "Failed to fetch ASMR subtitle: ${error.message}")
            null
        }
    }

    suspend fun downloadFileBytes(url: String, maxBytes: Int = 25 * 1024 * 1024): ByteArray =
        withContext(Dispatchers.IO) {
            httpGetBytes(url, includeAuth = true, timeoutMs = 20_000, maxBytes = maxBytes)
        }

    suspend fun login(username: String, password: String): AsmrAccount = withContext(Dispatchers.IO) {
        val base = normalizedBase(baseUrlProvider())
        val payload = JSONObject()
            .put("name", username.trim())
            .put("password", password)
            .toString()
        val reply = httpPostJson("$base/api/auth/me", payload)
        val root = JSONObject(reply)
        val token = root.optString("token").trim()
        if (token.isEmpty()) {
            val errorMsg = root.optString("error").ifBlank { "登录失败" }
            throw IOException(errorMsg)
        }
        val resolvedName = root.optJSONObject("user")?.optString("name")?.ifBlank { username.trim() }
            ?: username.trim()
        AsmrAccount(username = resolvedName, token = token)
    }

    suspend fun pingMirror(baseUrl: String): Long? = withContext(Dispatchers.IO) {
        val clean = normalizedBase(baseUrl)
        val started = System.nanoTime()
        try {
            httpGetBytes("$clean/api/works?page=1&pageSize=1&order=create_date", includeAuth = false, timeoutMs = 6_000)
            ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun getWithFallback(path: String): Pair<String, String> = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        val bases = candidateBases()
        for (base in bases) {
            try {
                val bytes = httpGetBytes("$base$path", includeAuth = true, timeoutMs = 12_000)
                return@withContext base to bytes.toString(Charsets.UTF_8)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                lastError = error
                Log.w(TAG, "ASMR mirror $base failed for $path: ${error.message}")
            }
        }
        throw (lastError ?: IOException("ASMR 服务暂不可用"))
    }

    private fun httpGetBytes(
        rawUrl: String,
        includeAuth: Boolean,
        timeoutMs: Int,
        maxBytes: Int = MAX_RESPONSE_BYTES,
    ): ByteArray {
        val conn = URL(rawUrl).openConnection() as HttpURLConnection
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = minOf(timeoutMs, 8_000)
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = true
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/json, text/plain, */*")
            conn.setRequestProperty("Accept-Encoding", "gzip, deflate")
            conn.setRequestProperty("Referer", "https://asmr.one/")
            if (includeAuth) {
                tokenProvider()?.takeIf { it.isNotBlank() }?.let { token ->
                    conn.setRequestProperty("Authorization", "Bearer $token")
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }
            readBody(conn, maxBytes)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun httpPostJson(rawUrl: String, jsonBody: String): String {
        val conn = URL(rawUrl).openConnection() as HttpURLConnection
        return try {
            val bytes = jsonBody.toByteArray(Charsets.UTF_8)
            conn.requestMethod = "POST"
            conn.connectTimeout = 8_000
            conn.readTimeout = 12_000
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept-Encoding", "gzip, deflate")
            conn.setRequestProperty("Referer", "https://asmr.one/")
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val raw = readBody(conn)
            val text = raw.toString(Charsets.UTF_8)
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).optString("error") }.getOrNull().orEmpty()
                throw IOException(msg.ifBlank { "HTTP $code" })
            }
            text
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun readBody(conn: HttpURLConnection, maxBytes: Int = MAX_RESPONSE_BYTES): ByteArray {
        val encoding = conn.contentEncoding.orEmpty().lowercase()
        val rawStream = if (conn.responseCode >= 400) conn.errorStream else conn.inputStream
        if (rawStream == null) return ByteArray(0)
        val input: InputStream = when {
            "gzip" in encoding -> GZIPInputStream(rawStream)
            "deflate" in encoding -> InflaterInputStream(rawStream)
            else -> rawStream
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

    private fun parseWorkPage(root: JSONObject, baseUrl: String, page: Int, pageSize: Int): AsmrWorkPage {
        val arr = root.optJSONArray("works") ?: JSONArray()
        val works = buildList(arr.length()) {
            for (index in 0 until arr.length()) {
                arr.optJSONObject(index)?.let { obj -> parseWork(obj, baseUrl)?.let(::add) }
            }
        }
        val total = root.optJSONObject("pagination")?.optInt("totalCount", works.size) ?: works.size
        return AsmrWorkPage(works = works, totalCount = total, page = page, pageSize = pageSize)
    }

    internal fun parseWork(obj: JSONObject, baseUrl: String): AsmrWork? {
        val id = obj.optLong("id", -1L)
        if (id <= 0L) return null
        val title = obj.optString("title").trim().ifBlank { "RJ$id" }
        val circleName = obj.optJSONObject("circle")?.optString("name")?.trim()
            ?: obj.optString("name").trim()
        val vasArr = obj.optJSONArray("vas")
        val vas = buildList {
            if (vasArr != null) {
                for (i in 0 until vasArr.length()) {
                    val name = vasArr.optJSONObject(i)?.optString("name")?.trim().orEmpty()
                    if (name.isNotEmpty()) add(name)
                }
            }
        }
        val tagsArr = obj.optJSONArray("tags")
        val tags = buildList {
            if (tagsArr != null) {
                for (i in 0 until tagsArr.length()) {
                    val t = tagsArr.optJSONObject(i) ?: continue
                    val tid = t.optLong("id", -1L)
                    val zhName = t.optJSONObject("i18n")
                        ?.optJSONObject("zh-cn")
                        ?.optString("name")
                        ?.trim()
                        .orEmpty()
                    val tname = zhName.ifBlank { t.optString("name").trim() }
                    if (tname.isNotEmpty()) add(AsmrTag(tid, tname))
                }
            }
        }
        val rawCover = obj.optString("mainCoverUrl")
            .ifBlank { obj.optString("samCoverUrl") }
            .ifBlank { obj.optString("thumbnailCoverUrl") }
            .ifBlank { "$baseUrl/api/cover/$id.jpg?type=main" }
        val coverUrl = if (rawCover.startsWith("http://") || rawCover.startsWith("https://")) {
            rawCover
        } else {
            "$baseUrl/${rawCover.removePrefix("/")}"
        }
        val hasSubtitle = obj.optBoolean("has_subtitle", false) ||
            obj.optInt("has_subtitle", 0) != 0
        val duration = obj.optLong("duration", 0L).coerceAtLeast(0L)
        val release = obj.optString("release").trim()
        val rating = obj.optDouble("rate_average_2dp", 0.0).takeIf { !it.isNaN() } ?: 0.0
        val dlCount = obj.optInt("dl_count", 0).coerceAtLeast(0)
        return AsmrWork(
            id = id,
            title = title,
            circleName = circleName,
            vas = vas,
            tags = tags,
            coverUrl = coverUrl,
            hasSubtitle = hasSubtitle,
            durationSeconds = duration,
            release = release,
            rating = rating,
            dlCount = dlCount,
        )
    }

    internal fun parseTrackNodes(array: JSONArray, baseUrl: String, folderPath: String): List<AsmrTrackNode> {
        val out = ArrayList<AsmrTrackNode>(array.length())
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: continue
            val type = obj.optString("type").lowercase()
            val title = obj.optString("title").trim()
            when (type) {
                "folder" -> {
                    val childrenArr = obj.optJSONArray("children") ?: JSONArray()
                    val nextPath = if (folderPath.isEmpty()) title else "$folderPath/$title"
                    val children = parseTrackNodes(childrenArr, baseUrl, nextPath)
                    if (children.isNotEmpty()) {
                        out.add(AsmrTrackNode.Folder(title = title.ifBlank { "文件夹" }, children = children))
                    }
                }
                "audio" -> {
                    val hash = obj.optString("hash").trim()
                    val stream = resolveMediaUrl(obj, baseUrl, hash)
                    if (hash.isNotEmpty() && stream.isNotEmpty()) {
                        val duration = obj.optDouble("duration", 0.0).toLong().coerceAtLeast(0L)
                        out.add(AsmrTrackNode.Audio(title, hash, stream, duration, folderPath))
                    }
                }
                "text" -> {
                    val hash = obj.optString("hash").trim()
                    val stream = resolveMediaUrl(obj, baseUrl, hash)
                    if (hash.isNotEmpty() && stream.isNotEmpty()) {
                        out.add(AsmrTrackNode.Text(title, hash, stream, folderPath))
                    }
                }
                "image" -> {
                    val hash = obj.optString("hash").trim()
                    val stream = resolveMediaUrl(obj, baseUrl, hash)
                    if (hash.isNotEmpty() && stream.isNotEmpty()) {
                        out.add(AsmrTrackNode.Image(title, hash, stream, folderPath))
                    }
                }
                else -> {
                    val hash = obj.optString("hash").trim()
                    val stream = resolveMediaUrl(obj, baseUrl, hash)
                    val ext = title.substringAfterLast('.', "").lowercase()
                    if (hash.isNotEmpty() && stream.isNotEmpty() && ext in setOf("pdf", "txt", "md")) {
                        out.add(AsmrTrackNode.OtherFile(title, hash, stream, folderPath))
                    }
                }
            }
        }
        return out
    }

    private fun resolveMediaUrl(obj: JSONObject, baseUrl: String, hash: String): String {
        val direct = obj.optString("mediaStreamUrl").ifBlank { obj.optString("mediaDownloadUrl") }.trim()
        if (direct.startsWith("http://") || direct.startsWith("https://")) return direct
        if (direct.isNotEmpty()) return "$baseUrl/${direct.removePrefix("/")}"
        if (hash.isEmpty()) return ""
        return "$baseUrl/api/media/stream/$hash"
    }

    private fun decodeSubtitleBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        val candidates = listOf("UTF-8", "GB18030", "Shift_JIS", "UTF-16")
        for (name in candidates) {
            val charset = runCatching { Charset.forName(name) }.getOrNull() ?: continue
            val decoded = runCatching {
                charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString()
            }.getOrNull()
            if (decoded != null) return decoded
        }
        return String(bytes, Charsets.UTF_8)
    }

    companion object {
        private const val TAG = "AsmrApi"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024

        const val DEFAULT_MIRROR = "https://api.asmr-200.com"
        val BUILTIN_MIRRORS = listOf(
            "https://api.asmr-200.com",
            "https://api.asmr-100.com",
            "https://api.asmr-300.com",
            "https://api.asmr.one",
        )
    }
}
