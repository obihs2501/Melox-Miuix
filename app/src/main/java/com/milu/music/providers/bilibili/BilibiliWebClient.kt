// SPDX-License-Identifier: AGPL-3.0-or-later
// Bilibili Web API request shapes and playurl selection adapted from AliveSmusic's BilibiliApi.kt:
// https://github.com/1989930042-pixel/AliveSmusic
package com.milu.music.providers.bilibili

import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProvider
import com.milu.music.providers.MusicProviderCapabilities
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.ProviderPage
import com.milu.music.providers.playback.ProviderHttp
import com.milu.music.providers.playback.providerTrack
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bilibili UGC web API client: WBI-signed search, video detail and DASH audio playurl.
 * Anonymous (buvid3) requests only; signed CDN URLs are returned to the media pipeline, never stored.
 */
class BilibiliWebClient(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) : BilibiliMetadataTransport, MusicProvider {
    override val id: MusicProviderId = MusicProviderId.BILIBILI
    override val displayName: String = "哔哩哔哩"
    override val capabilities: MusicProviderCapabilities = MusicProviderCapabilities(
        search = true,
        pastedLinks = true,
    )

    @Volatile private var mixinKeyCache: String = ""
    @Volatile private var mixinKeyDay: String = ""
    @Volatile private var mixinKeyFailAt: Long = 0L
    @Volatile private var buvidCookie: String = ""
    @Volatile private var buvidFetchedAt: Long = 0L
    private val detailCache = ConcurrentHashMap<String, Pair<Long, BilibiliMetadataVideo>>()

    override suspend fun search(query: String, offset: Int, limit: Int): ProviderPage<MusicTrack> {
        val safeLimit = limit.coerceIn(1, 50)
        val page = offset.coerceAtLeast(0) / safeLimit + 1
        val result = BilibiliProviderClient(this).search(query, page, safeLimit)
        val tracks = result.items.map { video ->
            providerTrack(
                contentUri = BilibiliRef(video.id, 1).stableKey,
                title = video.title,
                artist = video.uploader,
                album = null,
                durationMs = video.durationMs,
                artworkUrl = video.coverUrl,
                artworkHeaders = ARTWORK_HEADERS,
            )
        }
        return ProviderPage(tracks, if (result.hasMore) offset.coerceAtLeast(0) + safeLimit else null)
    }

    override suspend fun parseSharedLink(input: String): MusicTrack? {
        val ref = (BilibiliLinkParser.parse(input) as? BilibiliRef) ?: return null
        val video = runCatching { videoDetail(ref.videoId) }.getOrNull()
        return providerTrack(
            contentUri = ref.stableKey,
            title = video?.title?.takeIf { it.isNotBlank() } ?: ref.videoId.value,
            artist = video?.uploader,
            album = null,
            durationMs = video?.let { meta -> (meta.durationSeconds ?: 0L) * 1000L } ?: 0L,
            artworkUrl = video?.coverUrl,
            artworkHeaders = ARTWORK_HEADERS,
        )
    }

    // ---------------------------------------------------------------------
    // BilibiliMetadataTransport
    // ---------------------------------------------------------------------

    override fun searchVideos(keyword: String, page: Int, pageSize: Int): BilibiliMetadataPage {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 50)
        val params = signed(
            mapOf(
                "search_type" to "video",
                "keyword" to keyword,
                "page" to safePage.toString(),
                "page_size" to safeSize.toString(),
                "platform" to "pc",
                "web_location" to "1430654",
            ),
        )
        var json = getJson("$API_BASE/x/web-interface/wbi/search/type", params)
        if (json.optInt("code", -1) != 0) {
            json = getJson(
                "$API_BASE/x/web-interface/search/type",
                mapOf(
                    "search_type" to "video",
                    "keyword" to keyword,
                    "page" to safePage.toString(),
                    "page_size" to safeSize.toString(),
                ),
            )
        }
        val data = requireOk(json, "bili_search")
        val array = data.optJSONArray("result") ?: JSONArray()
        val items = ArrayList<BilibiliMetadataVideo>(array.length())
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            val bvid = row.optString("bvid")
            if (!bvid.startsWith("BV")) continue
            val type = row.optString("type")
            if (type.isNotBlank() && type != "video") continue
            val title = cleanBilibiliText(row.optString("title"))
            if (title.isBlank()) continue
            items += BilibiliMetadataVideo(
                bvid = bvid,
                title = title,
                aid = row.optLong("aid", 0L).takeIf { it > 0L },
                uploader = row.optString("author"),
                uploaderId = row.optLong("mid", 0L).takeIf { it > 0L },
                coverUrl = row.optString("pic"),
                durationText = row.optString("duration"),
                description = cleanBilibiliText(row.optString("description")).takeUnless { it == "-" }.orEmpty(),
            )
        }
        return BilibiliMetadataPage(
            items = items,
            totalPages = data.optInt("numPages", 0).takeIf { it > 0 },
            totalResults = data.optInt("numResults", 0).takeIf { it > 0 },
        )
    }

    override fun videoDetail(videoId: BilibiliVideoId): BilibiliMetadataVideo {
        val key = videoId.value
        val now = nowMs()
        detailCache[key]?.takeIf { now - it.first < DETAIL_TTL_MS }?.let { return it.second }
        val params = if (key.startsWith("av")) {
            mapOf("aid" to key.removePrefix("av"))
        } else {
            mapOf("bvid" to key)
        }
        val data = requireOk(getJson("$API_BASE/x/web-interface/view", params), "bili_view")
        val owner = data.optJSONObject("owner") ?: JSONObject()
        val pages = ArrayList<BilibiliMetadataPart>()
        data.optJSONArray("pages")?.let { array ->
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                val cid = row.optLong("cid", 0L)
                if (cid <= 0L) continue
                val page = row.optInt("page", pages.size + 1).coerceAtLeast(1)
                pages += BilibiliMetadataPart(
                    cid = cid,
                    page = page,
                    title = cleanBilibiliText(row.optString("part")).ifBlank { "P$page" },
                    durationSeconds = row.optLong("duration", 0L).coerceAtLeast(0L),
                )
            }
        }
        val meta = BilibiliMetadataVideo(
            bvid = data.optString("bvid").ifBlank { key },
            title = cleanBilibiliText(data.optString("title")).ifBlank { key },
            aid = data.optLong("aid", 0L).takeIf { it > 0L },
            cid = data.optLong("cid", 0L).takeIf { it > 0L },
            uploader = owner.optString("name"),
            uploaderId = owner.optLong("mid", 0L).takeIf { it > 0L },
            coverUrl = data.optString("pic"),
            durationSeconds = data.optLong("duration", 0L).takeIf { it > 0L },
            description = cleanBilibiliText(data.optString("desc")).takeUnless { it == "-" }.orEmpty(),
            parts = pages,
        )
        detailCache[key] = now to meta
        if (detailCache.size > 64) detailCache.clear()
        return meta
    }

    // ---------------------------------------------------------------------
    // Playback resolution
    // ---------------------------------------------------------------------

    /** Resolves the audio-only stream for [ref]; throws [IOException] when unavailable. */
    @Throws(IOException::class)
    fun resolveAudio(ref: BilibiliRef): ResolvedBilibiliAudio {
        val video = BilibiliProviderClient(this).detail(ref)
        val part = video.parts.firstOrNull { it.page == ref.page }
            ?: video.parts.firstOrNull()
            ?: throw IOException("BILIBILI_PART_NOT_FOUND")
        val url = playAudioUrl(video.id.value, part.cid)
        return ResolvedBilibiliAudio(url, part.cid, part.durationMs)
    }

    private fun playAudioUrl(bvid: String, cid: Long): String {
        val dmImgStr = Base64.getEncoder().encodeToString(ByteArray(16) { 0x41 })
        val dmCoverStr = Base64.getEncoder().encodeToString(ByteArray(32) { 0x42 })
        val params = signed(
            mapOf(
                "bvid" to bvid,
                "cid" to cid.toString(),
                "qn" to "127",
                "fnval" to "4048",
                "fourk" to "1",
                "fnver" to "0",
                "try_look" to "1",
                "gaia_source" to "pre-load",
                "web_location" to "1315873",
                "platform" to "pc",
                "voice_balance" to "0",
                "dm_img_list" to "[]",
                "dm_img_str" to dmImgStr,
                "dm_cover_img_str" to dmCoverStr,
                "dm_img_inter" to "{\"ds\":[],\"wh\":[0,0,0],\"of\":[0,0,0]}",
            ),
        )
        var json = getJson("$API_BASE/x/player/wbi/playurl", params)
        if (json.optInt("code", -1) != 0) {
            val fallback = getJson(
                "$API_BASE/x/player/playurl",
                params.filterKeys { it != "w_rid" && it != "wts" },
            )
            if (fallback.optInt("code", -1) == 0) json = fallback
        }
        val data = requireOk(json, "bili_playurl")
        return parseAudioUrl(data)
    }

    private fun parseAudioUrl(data: JSONObject): String {
        val dash = data.optJSONObject("dash")
        if (dash != null) {
            val candidates = ArrayList<Pair<String, JSONObject>>()
            dash.optJSONArray("audio")?.let { array ->
                for (index in 0 until array.length()) {
                    array.optJSONObject(index)?.let(::streamPair)?.let { candidates += it }
                }
            }
            val aac = candidates.filter { it.second.optString("codecs").startsWith("mp4a", ignoreCase = true) }
            val chosen = aac.maxByOrNull { it.second.optLong("bandwidth", 0L) }
                ?: dash.optJSONObject("flac")?.optJSONObject("audio")?.let(::streamPair)
                ?: candidates.maxByOrNull { it.second.optLong("bandwidth", 0L) }
                ?: dash.optJSONObject("dolby")?.optJSONArray("audio")?.let { array ->
                    (0 until array.length()).asSequence()
                        .mapNotNull { array.optJSONObject(it)?.let(::streamPair) }
                        .firstOrNull()
                }
            if (chosen != null) return chosen.first
        }
        val firstDurl = data.optJSONArray("durl")?.optJSONObject(0)
        val durlUrl = firstDurl?.let { streamPair(it)?.first }.orEmpty()
        if (durlUrl.isNotBlank()) return durlUrl
        throw IOException("BILIBILI_NO_STREAM")
    }

    private fun streamPair(row: JSONObject): Pair<String, JSONObject>? {
        val direct = listOf("baseUrl", "base_url", "url")
            .firstNotNullOfOrNull { key -> row.optString(key).takeIf { it.isNotBlank() } }
            ?.let(::normalizeHttpUrl)
        if (!direct.isNullOrBlank()) return direct to row
        val backups = row.optJSONArray("backupUrl") ?: row.optJSONArray("backup_url")
        if (backups != null) {
            for (index in 0 until backups.length()) {
                val url = normalizeHttpUrl(backups.optString(index))
                if (url.isNotBlank()) return url to row
            }
        }
        return null
    }

    // ---------------------------------------------------------------------
    // HTTP helpers
    // ---------------------------------------------------------------------

    private fun getJson(url: String, params: Map<String, String>): JSONObject =
        ProviderHttp.getJson(url, params, apiHeaders(ensureBuvidCookie()))

    private fun requireOk(json: JSONObject, what: String): JSONObject {
        val code = json.optInt("code", -1)
        if (code != 0) {
            val message = json.optString("message").ifBlank { json.optString("msg") }.ifBlank { "BILIBILI_ERROR_$code" }
            throw IOException("$what: $message ($code)")
        }
        return json.optJSONObject("data") ?: JSONObject()
    }

    private fun apiHeaders(cookie: String): Map<String, String> = buildMap {
        put("User-Agent", ProviderHttp.USER_AGENT)
        put("Referer", REFERER)
        put("Origin", ORIGIN)
        put("Accept-Language", ACCEPT_LANGUAGE)
        if (cookie.isNotBlank()) put("Cookie", cookie)
    }

    private fun ensureBuvidCookie(): String {
        val now = nowMs()
        if (buvidCookie.isNotBlank() && now - buvidFetchedAt < BUVID_TTL_MS) return buvidCookie
        val cookie = runCatching {
            val json = ProviderHttp.getJson("$API_BASE/x/frontend/finger/spi", headers = apiHeaders(""))
            val data = json.optJSONObject("data") ?: return@runCatching ""
            val b3 = data.optString("b_3")
            val b4 = data.optString("b_4")
            if (b3.isBlank()) return@runCatching ""
            buildString {
                append("buvid3=").append(b3)
                if (b4.isNotBlank()) append("; buvid4=").append(b4)
                append("; b_nut=").append((now / 1000L).toString())
            }
        }.getOrDefault("")
        if (cookie.isNotBlank()) {
            buvidCookie = cookie
            buvidFetchedAt = now
        }
        return buvidCookie
    }

    private fun wbiMixinKey(): String {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs()))
        val cached = mixinKeyCache
        if (cached.isNotEmpty() && day == mixinKeyDay) return cached
        val now = nowMs()
        if (now - mixinKeyFailAt in 0 until 60_000L) return ""
        val key = runCatching {
            val json = getJson("$API_BASE/x/web-interface/nav", emptyMap())
            val wbi = json.optJSONObject("data")?.optJSONObject("wbi_img") ?: JSONObject()
            BilibiliWbi.mixinKey(wbi.optString("img_url"), wbi.optString("sub_url"))
        }.getOrDefault("")
        if (key.length == 32) {
            mixinKeyCache = key
            mixinKeyDay = day
            mixinKeyFailAt = 0L
            return key
        }
        mixinKeyFailAt = now
        return ""
    }

    private fun signed(params: Map<String, String>): Map<String, String> =
        BilibiliWbi.sign(params, wbiMixinKey(), nowMs() / 1000L)

    private companion object {
        const val API_BASE = "https://api.bilibili.com"
        const val REFERER = "https://www.bilibili.com/"
        const val ORIGIN = "https://www.bilibili.com"
        const val ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8"
        const val DETAIL_TTL_MS = 5 * 60 * 1000L
        const val BUVID_TTL_MS = 6 * 60 * 60 * 1000L
        val ARTWORK_HEADERS = mapOf(
            "User-Agent" to ProviderHttp.USER_AGENT,
            "Referer" to REFERER,
        )
    }
}

data class ResolvedBilibiliAudio(val url: String, val cid: Long, val durationMs: Long)

private fun normalizeHttpUrl(raw: String): String {
    val trimmed = raw.trim()
    return when {
        trimmed.isEmpty() -> ""
        trimmed.startsWith("//") -> "https:$trimmed"
        trimmed.startsWith("http://") -> "https://" + trimmed.removePrefix("http://")
        else -> trimmed
    }
}

private val BILI_HTML_TAG = Regex("<[^>]*>")
private val BILI_ZERO_WIDTH = Regex("[\u200B\u200C\u200D\uFEFF]")

private fun cleanBilibiliText(raw: String): String =
    ProviderHttp.htmlDecode(BILI_HTML_TAG.replace(raw, "")).replace(BILI_ZERO_WIDTH, "").trim()
