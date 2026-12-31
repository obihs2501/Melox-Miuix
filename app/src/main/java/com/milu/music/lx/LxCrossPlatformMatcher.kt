package com.milu.music.lx

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal data class LxTrackQuery(
    val trackId: Long,
    val title: String,
    val artists: List<String>,
    val album: String,
    val durationMs: Long,
)

internal data class LxPlatformTrack(
    val source: String,
    val songmid: String,
    val songId: String = songmid,
    val strMediaMid: String = "",
    val albumMid: String = "",
    val name: String,
    val singer: String,
    val albumName: String,
    val albumId: String = "",
    val durationSeconds: Long,
    val qualities: List<String> = emptyList(),
)

/**
 * Matches a NetEase track against Kuwo (`kw`) and QQ Music (`tx`) catalogs using the same
 * cross-platform matching strategy as Q-music (`findMusic`), so LX source scripts whose `wy`
 * upstream is down or blocked can still resolve the exact same recording via `kw` or `tx`.
 */
internal class LxCrossPlatformMatcher {
    private data class CacheKey(val trackId: Long, val source: String)
    private data class CacheEntry(val track: LxPlatformTrack?, val expiresAtMs: Long)

    private val cache = ConcurrentHashMap<CacheKey, CacheEntry>()

    suspend fun findMatches(
        query: LxTrackQuery,
        platforms: List<String> = SUPPORTED_PLATFORMS,
    ): Map<String, LxPlatformTrack> {
        val title = query.title.trim()
        val artists = query.artists.map { it.trim() }.filter { it.isNotEmpty() }
        if (title.isEmpty() || artists.isEmpty()) return emptyMap()
        val requested = platforms.filter { it in SUPPORTED_PLATFORMS }.distinct()
        if (requested.isEmpty()) return emptyMap()

        val now = System.currentTimeMillis()
        val result = LinkedHashMap<String, LxPlatformTrack>()
        val missing = ArrayList<String>()
        for (platform in requested) {
            val cached = cache[CacheKey(query.trackId, platform)]
            if (cached != null && cached.expiresAtMs > now) {
                cached.track?.let { result[platform] = it }
            } else {
                missing.add(platform)
            }
        }
        if (missing.isEmpty()) return result

        val fetched = coroutineScope {
            missing.map { platform ->
                async(Dispatchers.IO) {
                    val matched = withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                        searchPlatform(platform, query)
                    }
                    platform to matched
                }
            }.awaitAll()
        }
        if (cache.size >= CACHE_LIMIT) cache.clear()
        val fetchedAt = System.currentTimeMillis()
        for ((platform, matched) in fetched) {
            val ttl = if (matched != null) POSITIVE_CACHE_MS else NEGATIVE_CACHE_MS
            cache[CacheKey(query.trackId, platform)] = CacheEntry(matched, fetchedAt + ttl)
            if (matched != null) result[platform] = matched
        }
        return result
    }

    private fun searchPlatform(platform: String, query: LxTrackQuery): LxPlatformTrack? {
        val searchText = buildSearchKeyword(query)
        val candidates = when (platform) {
            SOURCE_KW -> fetchKuwoCandidates(searchText)
            SOURCE_TX -> fetchQqCandidates(searchText)
            else -> emptyList()
        }
        return pickBestMatch(query, candidates)
    }

    private fun buildSearchKeyword(query: LxTrackQuery): String {
        val primaryArtist = query.artists.firstOrNull().orEmpty().trim()
        return listOf(query.title.trim(), primaryArtist).filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun fetchKuwoCandidates(keyword: String): List<LxPlatformTrack> {
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val url = "https://search.kuwo.cn/r.s?client=kt&all=$encoded&pn=0&rn=15&uid=794762570" +
            "&ver=kwplayer_ar_9.2.2.1&vipver=1&show_copyright_off=1&newver=1&ft=music" +
            "&cluster=0&strategy=2012&encoding=utf8&rformat=json&vermerge=1&mobi=1&issubtitle=1"
        val body = httpGet(url, mapOf("Referer" to "https://www.kuwo.cn/")) ?: return emptyList()
        return parseKuwoSearchResponse(body)
    }

    private fun fetchQqCandidates(keyword: String): List<LxPlatformTrack> {
        val payload = JSONObject()
            .put(
                "comm",
                JSONObject()
                    .put("ct", "19")
                    .put("cv", "1859")
                    .put("uin", "0"),
            )
            .put(
                "req",
                JSONObject()
                    .put("method", "DoSearchForQQMusicDesktop")
                    .put("module", "music.search.SearchCgiService")
                    .put(
                        "param",
                        JSONObject()
                            .put("grp", 1)
                            .put("num_per_page", 15)
                            .put("page_num", 1)
                            .put("query", keyword)
                            .put("search_type", 0),
                    ),
            )
            .toString()
        val body = httpPostJson(
            "https://u.y.qq.com/cgi-bin/musicu.fcg",
            payload,
            mapOf("Referer" to "https://y.qq.com/"),
        ) ?: return emptyList()
        return parseQqSearchResponse(body)
    }

    private fun httpGet(rawUrl: String, extraHeaders: Map<String, String>): String? {
        val conn = runCatching { URL(rawUrl).openConnection() as HttpURLConnection }.getOrNull() ?: return null
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", LxSourceEngine.DEFAULT_USER_AGENT)
            conn.setRequestProperty("Accept", "*/*")
            conn.setRequestProperty("Accept-Encoding", "gzip, deflate")
            extraHeaders.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (conn.responseCode !in 200..299) return null
            readBodyText(conn)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun httpPostJson(rawUrl: String, jsonBody: String, extraHeaders: Map<String, String>): String? {
        val conn = runCatching { URL(rawUrl).openConnection() as HttpURLConnection }.getOrNull() ?: return null
        return try {
            val bytes = jsonBody.toByteArray(Charsets.UTF_8)
            conn.requestMethod = "POST"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.useCaches = false
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.setRequestProperty("User-Agent", LxSourceEngine.DEFAULT_USER_AGENT)
            conn.setRequestProperty("Accept", "application/json, */*")
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept-Encoding", "gzip, deflate")
            extraHeaders.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(bytes) }
            if (conn.responseCode !in 200..299) return null
            readBodyText(conn)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun readBodyText(conn: HttpURLConnection): String {
        val encoding = conn.contentEncoding.orEmpty().lowercase()
        val raw = conn.inputStream ?: return ""
        val stream: InputStream = when {
            "gzip" in encoding -> GZIPInputStream(raw)
            "deflate" in encoding -> InflaterInputStream(raw)
            else -> raw
        }
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > MAX_SEARCH_BYTES) break
                out.write(buf, 0, read)
            }
            out.toByteArray().toString(Charsets.UTF_8)
        }
    }

    companion object {
        const val SOURCE_KW = "kw"
        const val SOURCE_TX = "tx"
        val SUPPORTED_PLATFORMS = listOf(SOURCE_KW, SOURCE_TX)

        private const val CACHE_LIMIT = 256
        private const val POSITIVE_CACHE_MS = 30 * 60 * 1000L
        private const val NEGATIVE_CACHE_MS = 2 * 60 * 1000L
        private const val SEARCH_TIMEOUT_MS = 5_000L
        private const val CONNECT_TIMEOUT_MS = 4_000
        private const val READ_TIMEOUT_MS = 4_500
        private const val MAX_SEARCH_BYTES = 1024 * 1024

        private val KUWO_MINFO_REGEX = Regex("""bitrate:(\d+)""")
        private val BRACKET_CONTENT_REGEX = Regex("""[\(（\[【][^\)）\]】]*[\)）\]】]""")
        private val NON_ALNUM_REGEX = Regex("""[\s'".,，、&·\-_~`!?！？:：;；/|\\<>《》「」『』\(\)（）\[\]【】]+""")
        private val ARTIST_SPLIT_REGEX = Regex("""\s*(?:、|&|;|；|/|,|，|\||\\)\s*""")
        private val VERSION_MARKERS = listOf(
            "伴奏", "纯音乐", "instrumental", "live", "现场", "dj", "remix",
            "cover", "翻唱", "片段", "铃声", "钢琴", "吉他", "合集", "串烧",
            "karaoke", "ktv", "消音", "变调", "加快", "慢放", "童声", "合唱",
            "女声", "男声", "女生版", "男生版", "治愈", "弹唱", "尤克里里",
            "指弹", "古筝", "琵琶", "二胡", "八音盒", "助眠", "车载", "慢摇",
            "降速", "加速", "变速", "升调", "降调", "0.8", "0.9x", "1.1x", "1.2x", "1.5x",
            "清唱", "阿卡贝拉", "和声", "demo", "试听", "节选", "演唱会", "独奏", "ai版",
        )

        internal fun hasUnwantedVersionMarker(targetTitle: String, candidateTitle: String): Boolean {
            val targetLower = decodeHtmlEntities(targetTitle).lowercase()
            val candidateLower = decodeHtmlEntities(candidateTitle).lowercase()
            if (VERSION_MARKERS.any { marker -> marker in candidateLower && marker !in targetLower }) {
                return true
            }
            // Also catch parenthesised version qualifiers (e.g. "(童声版)" / "(DJ版)") by raw tag tokens.
            val tagRegex = Regex("""[\(（\[【]([^\)）\]】]{1,24})[\)）\]】]""")
            val targetTags = tagRegex.findAll(targetLower).map { it.groupValues[1] }.toSet()
            val candidateTags = tagRegex.findAll(candidateLower).map { it.groupValues[1] }.toList()
            return candidateTags.any { tag ->
                tag !in targetTags && VERSION_TAG_KEYWORDS.any { keyword -> keyword in tag }
            }
        }

        private val VERSION_TAG_KEYWORDS = listOf(
            "版", "cover", "live", "dj", "remix", "翻唱", "伴奏", "钢琴", "吉他", "童声", "合唱", "女声", "男声",
        )

        internal fun decodeHtmlEntities(raw: String): String {
            if (raw.isEmpty()) return ""
            return raw
                .replace("\\u0026", "&")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&apos;", "'")
                .replace("&#39;", "'")
                .replace("&quot;", "\"")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .trim()
        }

        internal fun normalizeKey(raw: String): String =
            NON_ALNUM_REGEX.replace(decodeHtmlEntities(raw).lowercase(), "")

        internal fun baseTitleKey(raw: String): String {
            val cleaned = BRACKET_CONTENT_REGEX.replace(decodeHtmlEntities(raw), " ")
            return normalizeKey(cleaned)
        }

        internal fun splitArtists(raw: String): List<String> =
            decodeHtmlEntities(raw)
                .split(ARTIST_SPLIT_REGEX)
                .map { normalizeKey(it) }
                .filter { it.isNotEmpty() }
                .distinct()

        internal fun parseKuwoSearchResponse(raw: String): List<LxPlatformTrack> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            val root = runCatching { JSONObject(trimmed) }.getOrElse {
                // Kuwo legacy endpoint sometimes returns single-quoted pseudo-JSON.
                runCatching { JSONObject(trimmed.replace('\'', '"')) }.getOrNull()
            } ?: return emptyList()
            val list = root.optJSONArray("abslist") ?: return emptyList()
            val out = ArrayList<LxPlatformTrack>(list.length())
            for (index in 0 until list.length()) {
                val item = list.optJSONObject(index) ?: continue
                val rid = item.optString("MUSICRID").removePrefix("MUSIC_").trim()
                if (rid.isEmpty()) continue
                val name = decodeHtmlEntities(item.optString("SONGNAME").ifBlank { item.optString("NAME") })
                if (name.isEmpty()) continue
                val artist = decodeHtmlEntities(item.optString("ARTIST")).replace("&", " / ")
                val album = decodeHtmlEntities(item.optString("ALBUM"))
                val albumId = decodeHtmlEntities(item.optString("ALBUMID"))
                val duration = item.optString("DURATION").toLongOrNull() ?: item.optLong("DURATION", 0L)
                val minfo = item.optString("N_MINFO")
                val qualities = buildList {
                    val bitrates = KUWO_MINFO_REGEX.findAll(minfo).map { it.groupValues[1] }.toSet()
                    if ("128" in bitrates) add("128k")
                    if ("320" in bitrates) add("320k")
                    if ("2000" in bitrates) add("flac")
                    if ("4000" in bitrates) add("flac24bit")
                }
                out.add(
                    LxPlatformTrack(
                        source = SOURCE_KW,
                        songmid = rid,
                        songId = rid,
                        name = name,
                        singer = artist,
                        albumName = album,
                        albumId = albumId,
                        durationSeconds = duration.coerceAtLeast(0L),
                        qualities = qualities,
                    ),
                )
            }
            return out
        }

        internal fun parseQqSearchResponse(raw: String): List<LxPlatformTrack> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return emptyList()
            val list = root.optJSONObject("req")
                ?.optJSONObject("data")
                ?.optJSONObject("body")
                ?.optJSONObject("song")
                ?.optJSONArray("list")
                ?: return emptyList()
            val out = ArrayList<LxPlatformTrack>(list.length())
            for (index in 0 until list.length()) {
                val item = list.optJSONObject(index) ?: continue
                val mid = item.optString("mid").trim()
                if (mid.isEmpty()) continue
                val songId = item.optString("id").ifBlank { mid }
                val name = decodeHtmlEntities(item.optString("name").ifBlank { item.optString("title") })
                if (name.isEmpty()) continue
                val singersArr = item.optJSONArray("singer")
                val singers = buildList {
                    if (singersArr != null) {
                        for (i in 0 until singersArr.length()) {
                            val sName = decodeHtmlEntities(singersArr.optJSONObject(i)?.optString("name").orEmpty())
                            if (sName.isNotEmpty()) add(sName)
                        }
                    }
                }.joinToString(" / ")
                val albumObj = item.optJSONObject("album")
                val albumName = decodeHtmlEntities(albumObj?.optString("name").orEmpty())
                val albumMid = albumObj?.optString("mid").orEmpty()
                val fileObj = item.optJSONObject("file")
                val mediaMid = fileObj?.optString("media_mid").orEmpty().ifBlank { mid }
                val qualities = buildList {
                    if (fileObj != null) {
                        if (fileObj.optLong("size_128mp3") > 0L) add("128k")
                        if (fileObj.optLong("size_320mp3") > 0L) add("320k")
                        if (fileObj.optLong("size_flac") > 0L) add("flac")
                        if (fileObj.optLong("size_hires") > 0L) add("flac24bit")
                    }
                }
                val duration = item.optLong("interval", 0L).coerceAtLeast(0L)
                out.add(
                    LxPlatformTrack(
                        source = SOURCE_TX,
                        songmid = mid,
                        songId = songId,
                        strMediaMid = mediaMid,
                        albumMid = albumMid,
                        name = name,
                        singer = singers,
                        albumName = albumName,
                        albumId = albumMid,
                        durationSeconds = duration,
                        qualities = qualities,
                    ),
                )
            }
            return out
        }

        internal fun pickBestMatch(
            query: LxTrackQuery,
            candidates: List<LxPlatformTrack>,
        ): LxPlatformTrack? {
            if (candidates.isEmpty()) return null
            val targetTitle = normalizeKey(query.title)
            val targetBaseTitle = baseTitleKey(query.title)
            if (targetTitle.isEmpty()) return null
            val targetTitleLower = decodeHtmlEntities(query.title).lowercase()
            val targetArtists = query.artists.flatMap { splitArtists(it) }.distinct()
            if (targetArtists.isEmpty()) return null
            val targetAlbum = normalizeKey(query.album)
            val targetDurationSec = query.durationMs / 1000L

            var best: LxPlatformTrack? = null
            var bestScore = Int.MIN_VALUE

            for (cand in candidates) {
                val candTitleLower = decodeHtmlEntities(cand.name).lowercase()
                val unwantedVariant = hasUnwantedVersionMarker(query.title, cand.name)
                if (unwantedVariant) continue

                if (targetDurationSec > 0L && cand.durationSeconds > 0L) {
                    if (abs(targetDurationSec - cand.durationSeconds) > 5L) continue
                }

                val candTitle = normalizeKey(cand.name)
                val candBaseTitle = baseTitleKey(cand.name)
                if (candTitle.isEmpty()) continue

                val candArtists = splitArtists(cand.singer)
                if (candArtists.isEmpty()) continue
                val artistExact = candArtists.toSet() == targetArtists.toSet()
                val artistOverlap = targetArtists.any { ta ->
                    candArtists.any { ca -> ca == ta || ca.contains(ta) || ta.contains(ca) }
                }
                if (!artistOverlap) continue

                val titleExact = candTitle == targetTitle
                val baseTitleExact = targetBaseTitle.isNotEmpty() && candBaseTitle == targetBaseTitle
                val titleContains = candTitle.contains(targetTitle) || targetTitle.contains(candTitle)

                val candAlbum = normalizeKey(cand.albumName)
                val albumMatch = targetAlbum.isNotEmpty() && candAlbum.isNotEmpty() &&
                    (candAlbum == targetAlbum || candAlbum.contains(targetAlbum) || targetAlbum.contains(candAlbum))
                if (!titleExact && !baseTitleExact && !(titleContains && artistExact && albumMatch)) continue

                // If only loose substring title matched, require exact artist or album confirmation.
                if (!titleExact && !baseTitleExact && !artistExact && !albumMatch) continue

                var score = 0
                score += when {
                    titleExact -> 100
                    baseTitleExact -> 65
                    else -> 30
                }
                score += if (artistExact) 80 else 50
                if (albumMatch) score += 35
                if (targetDurationSec > 0L && cand.durationSeconds > 0L) {
                    val diff = abs(targetDurationSec - cand.durationSeconds)
                    score += when {
                        diff <= 1L -> 40
                        diff <= 3L -> 25
                        else -> 10
                    }
                }
                if (score > bestScore) {
                    bestScore = score
                    best = cand
                }
            }
            return best
        }

        internal fun buildPlatformMusicInfoJson(track: LxPlatformTrack): String {
            val qualities = track.qualities.ifEmpty { DEFAULT_QUALITIES }
            val types = JSONArray()
            val typesMap = JSONObject()
            for (quality in qualities) {
                types.put(JSONObject().put("type", quality).put("size", JSONObject.NULL))
                typesMap.put(quality, JSONObject().put("size", JSONObject.NULL))
            }
            val safeSec = track.durationSeconds.coerceAtLeast(0L)
            val interval = "%02d:%02d".format(safeSec / 60L, safeSec % 60L)
            val info = JSONObject()
                .put("songmid", track.songmid)
                .put("songId", track.songId)
                .put("id", track.songId)
                .put("name", track.name)
                .put("title", track.name)
                .put("singer", track.singer)
                .put("artist", track.singer)
                .put("albumName", track.albumName)
                .put("album", track.albumName)
                .put("albumId", track.albumId)
                .put("interval", interval)
                .put("duration", safeSec)
                .put("img", "")
                .put("source", track.source)
                .put("types", types)
                .put("_types", typesMap)
                .put("typeUrl", JSONObject())
            if (track.source == SOURCE_KW) {
                info.put("rid", track.songmid)
            } else if (track.source == SOURCE_TX) {
                info.put("strMediaMid", track.strMediaMid.ifBlank { track.songmid })
                info.put("albumMid", track.albumMid)
            }
            return info.toString()
        }

        private val DEFAULT_QUALITIES = listOf("128k", "320k", "flac", "flac24bit")
    }
}
