// SPDX-License-Identifier: AGPL-3.0-or-later
// Bilibili Web API request shapes and playurl selection adapted from AliveSmusic's BilibiliApi.kt:
// https://github.com/1989930042-pixel/AliveSmusic
package com.milu.music.providers.bilibili

import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProvider
import com.milu.music.providers.MusicProviderCapabilities
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.ProviderHomeSection
import com.milu.music.providers.ProviderPage
import com.milu.music.providers.ProviderPlaylist
import com.milu.music.providers.playback.normalizeProviderImageUrl
import com.milu.music.providers.playback.providerPlaylist
import com.milu.music.providers.ProviderTrackLayout
import com.milu.music.providers.buildLrc
import com.milu.music.providers.playback.ProviderHttp
import com.milu.music.providers.playback.providerTrack
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
        home = true,
        charts = true,
        lyrics = true,
        account = true,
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

    /** Music-partition video search (`search_type=video&tids=3`) for the 歌曲 category tab. */
    suspend fun searchMusicVideos(keyword: String, offset: Int, limit: Int): ProviderPage<MusicTrack> = withContext(Dispatchers.IO) {
        val q = keyword.trim()
        if (q.isEmpty()) return@withContext ProviderPage(emptyList())
        val safeLimit = limit.coerceIn(1, 50)
        val page = offset.coerceAtLeast(0) / safeLimit + 1
        val params = signed(
            mapOf(
                "search_type" to "video",
                "keyword" to q,
                "tids" to "3",
                "page" to page.toString(),
                "page_size" to safeLimit.toString(),
                "platform" to "pc",
                "web_location" to "1430654",
            ),
        )
        val data = requireOk(getJson("$API_BASE/x/web-interface/wbi/search/type", params), "bili_music_search")
        val rows = data.optJSONArray("result") ?: JSONArray()
        val tracks = ArrayList<MusicTrack>(rows.length())
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val bvid = row.optString("bvid")
            if (!bvid.startsWith("BV")) continue
            val title = cleanBilibiliText(row.optString("title"))
            if (title.isBlank()) continue
            val durationText = row.optString("duration")
            val parts = durationText.split(":")
            val durationMs = if (parts.size in 2..3 && parts.all { p -> p.toLongOrNull() != null }) {
                parts.fold(0L) { acc, p -> acc * 60L + p.toLong() } * 1000L
            } else row.optLong("duration", 0L) * 1000L
            tracks += providerTrack(
                contentUri = BilibiliRef(BilibiliVideoId(bvid), 1).stableKey,
                title = title,
                artist = row.optString("author").ifBlank { null },
                album = row.optString("typename").ifBlank { null },
                durationMs = durationMs,
                artworkUrl = normalizeProviderImageUrl(row.optString("pic")),
                artworkHeaders = ARTWORK_HEADERS,
            )
        }
        val numPages = data.optInt("numPages", page)
        val hasMore = if (numPages > 0) page < numPages else rows.length() >= safeLimit
        ProviderPage(tracks, if (hasMore) offset.coerceAtLeast(0) + safeLimit else null)
    }

    /** UP主 search (`search_type=bili_user`, WBI signed). */
    suspend fun searchUploaders(keyword: String, offset: Int, limit: Int): ProviderPage<com.milu.music.providers.ProviderArtist> =
        withContext(Dispatchers.IO) {
            val q = keyword.trim()
            if (q.isEmpty()) return@withContext ProviderPage(emptyList())
            val safeLimit = limit.coerceIn(1, 50)
            val page = offset.coerceAtLeast(0) / safeLimit + 1
            val params = signed(
                mapOf(
                    "search_type" to "bili_user",
                    "keyword" to q,
                    "page" to page.toString(),
                    "page_size" to safeLimit.toString(),
                    "platform" to "pc",
                    "web_location" to "1430654",
                ),
            )
            val data = requireOk(getJson("$API_BASE/x/web-interface/wbi/search/type", params), "bili_user_search")
            val rows = data.optJSONArray("result") ?: JSONArray()
            val items = ArrayList<com.milu.music.providers.ProviderArtist>(rows.length())
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val mid = row.optLong("mid", 0L)
                val uname = cleanBilibiliText(row.optString("uname"))
                if (mid <= 0L || uname.isBlank()) continue
                val fans = row.optLong("fans", 0L)
                val videos = row.optInt("videos", 0)
                items += com.milu.music.providers.ProviderArtist(
                    provider = MusicProviderId.BILIBILI,
                    stableId = mid.toString(),
                    name = uname,
                    avatarUrl = normalizeProviderImageUrl(row.optString("upic")),
                    description = "粉丝 $fans · $videos 个视频",
                )
            }
            val numPages = data.optInt("numPages", page)
            val hasMore = if (numPages > 0) page < numPages else rows.length() >= safeLimit
            ProviderPage(items, if (hasMore) offset.coerceAtLeast(0) + safeLimit else null)
        }

    /** Videos uploaded by a specific UP主 (`x/space/wbi/arc/search`). */
    suspend fun uploaderVideos(midValue: String, offset: Int, limit: Int): ProviderPage<MusicTrack> = withContext(Dispatchers.IO) {
        val mid = midValue.toLongOrNull() ?: return@withContext ProviderPage(emptyList())
        val safeLimit = limit.coerceIn(1, 50)
        val pn = offset.coerceAtLeast(0) / safeLimit + 1
        val params = signed(
            mapOf(
                "mid" to mid.toString(),
                "ps" to safeLimit.toString(),
                "pn" to pn.toString(),
                "tid" to "0",
                "platform" to "web",
                "web_location" to "1550101",
                "order" to "pubdate",
            ),
        )
        val json = getJson("$API_BASE/x/space/wbi/arc/search", params)
        if (json.optInt("code", -1) != 0) return@withContext ProviderPage(emptyList())
        val data = json.optJSONObject("data") ?: return@withContext ProviderPage(emptyList())
        val rows = data.optJSONObject("list")?.optJSONArray("vlist") ?: JSONArray()
        val tracks = ArrayList<MusicTrack>(rows.length())
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val bvid = row.optString("bvid")
            if (!bvid.startsWith("BV")) continue
            val title = cleanBilibiliText(row.optString("title"))
            if (title.isBlank()) continue
            val lengthText = row.optString("length")
            val segs = lengthText.split(":")
            val durationMs = if (segs.size in 2..3 && segs.all { s -> s.toLongOrNull() != null }) {
                segs.fold(0L) { acc, s -> acc * 60L + s.toLong() } * 1000L
            } else 0L
            tracks += providerTrack(
                contentUri = BilibiliRef(BilibiliVideoId(bvid), 1).stableKey,
                title = title,
                artist = row.optString("author").ifBlank { null },
                album = null,
                durationMs = durationMs,
                artworkUrl = normalizeProviderImageUrl(row.optString("pic")),
                artworkHeaders = ARTWORK_HEADERS,
            )
        }
        val count = data.optInt("count", offset + tracks.size)
        val next = offset.coerceAtLeast(0) + tracks.size
        ProviderPage(tracks, if (tracks.isNotEmpty() && next < count) next else null)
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
    // Home / discover feeds (ported from AliveSmusic BilibiliApi popular/ranking/precious)
    // ---------------------------------------------------------------------

    @Volatile
    private var cachedHomeSections: List<ProviderHomeSection>? = null

    @Volatile
    private var cachedHomeAt: Long = 0L

    override suspend fun home(): List<ProviderHomeSection> {
        val now = nowMs()
        cachedHomeSections?.takeIf { now - cachedHomeAt < 60_000L }?.let { return it }
        val pageAndFavs = kotlinx.coroutines.coroutineScope {
            val pageDeferred = kotlinx.coroutines.async { popularTracks(1) }
            val favsDeferred = if (com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.BILIBILI) != null) {
                kotlinx.coroutines.async { runCatching { playlists(0, 20).items }.getOrDefault(emptyList()) }
            } else null
            pageDeferred.await() to favsDeferred?.await().orEmpty()
        }
        val page = pageAndFavs.first
        val favs = pageAndFavs.second
        if (page.tracks.isEmpty()) return emptyList()
        val sections = ArrayList<ProviderHomeSection>()
        if (favs.isNotEmpty()) {
            sections += ProviderHomeSection.Playlists("user_playlists", "我的收藏夹", "B站账号收藏夹", favs)
        }
        sections += ProviderHomeSection.Tracks(
            stableId = "popular",
                title = "热门推荐",
                subtitle = "按分区筛选热门视频",
                tracks = page.tracks,
                layout = ProviderTrackLayout.VIDEO_GRID,
                nextOffset = if (page.hasMore) POPULAR_PAGE_SIZE else null,
        )
        cachedHomeSections = sections
        cachedHomeAt = now
        return sections
    }

    override suspend fun resolvePlaylist(stableId: String, offset: Int, limit: Int): ProviderPage<MusicTrack> {
        if (!stableId.startsWith("fav:")) return ProviderPage(emptyList())
        val mediaId = stableId.removePrefix("fav:").toLongOrNull() ?: return ProviderPage(emptyList())
        val size = limit.coerceIn(1, 40)
        val pageNum = offset.coerceAtLeast(0) / size + 1
        return try {
            val data = requireOk(
                getJson(
                    "$API_BASE/x/v3/fav/resource/list",
                    mapOf("media_id" to mediaId.toString(), "pn" to pageNum.toString(), "ps" to size.toString()),
                ),
                "bili_fav_list",
            )
            val rows = data.optJSONArray("medias") ?: return ProviderPage(emptyList())
            val tracks = (0 until rows.length()).mapNotNull { i ->
                val row = rows.optJSONObject(i) ?: return@mapNotNull null
                val bvid = row.optString("bvid").takeIf { it.startsWith("BV") } ?: return@mapNotNull null
                val videoId = BilibiliVideoId.parse(bvid) ?: return@mapNotNull null
                providerTrack(
                    contentUri = BilibiliRef(videoId, 1).stableKey,
                    title = cleanBilibiliText(row.optString("title")).ifBlank { bvid },
                    artist = row.optJSONObject("upper")?.optString("name")?.ifBlank { null },
                    album = null,
                    durationMs = (row.optLong("duration", 0L) * 1000L).coerceAtLeast(0L),
                    artworkUrl = normalizeProviderImageUrl(row.optString("cover")),
                    artworkHeaders = ARTWORK_HEADERS,
                )
            }
            ProviderPage(tracks, if (data.optBoolean("has_more", false) && tracks.isNotEmpty()) offset + size else null)
        } catch (e: IOException) {
            throw e
        }
    }

    override suspend fun playlists(offset: Int, limit: Int): ProviderPage<ProviderPlaylist> {
        val account = com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.BILIBILI)
            ?: return ProviderPage(emptyList())
        val mid = account.userId.toLongOrNull() ?: return ProviderPage(emptyList())
        val json = getJson("$API_BASE/x/v3/fav/folder/created/list-all", mapOf("up_mid" to mid.toString()))
        if (json.optInt("code", -1) != 0) return ProviderPage(emptyList())
        val rows = json.optJSONObject("data")?.optJSONArray("list") ?: return ProviderPage(emptyList())
        val playlists = (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val id = row.optLong("id", 0L).takeIf { it > 0L } ?: return@mapNotNull null
            providerPlaylist(
                provider = MusicProviderId.BILIBILI,
                stableId = "fav:$id",
                title = row.optString("title").ifBlank { "收藏夹" },
                artworkUrl = normalizeProviderImageUrl(row.optString("cover")),
                trackCount = row.optInt("media_count", 0).takeIf { it > 0 },
                subtitle = "我的收藏夹",
                artworkHeaders = ARTWORK_HEADERS,
            )
        }
        return ProviderPage(playlists, null)
    }

    override suspend fun homePage(offset: Int, limit: Int): ProviderPage<MusicTrack> {
        val start = offset.coerceAtLeast(0)
        val page = popularTracks(start / POPULAR_PAGE_SIZE + 1)
        return ProviderPage(page.tracks, if (page.hasMore) start + POPULAR_PAGE_SIZE else null)
    }

    override suspend fun discover(): List<ProviderHomeSection> {
        val (ranking, precious) = kotlinx.coroutines.coroutineScope {
            val r = kotlinx.coroutines.async { runCatching { rankingTracks() }.getOrNull().orEmpty() }
            val p = kotlinx.coroutines.async { runCatching { preciousTracks() }.getOrNull().orEmpty() }
            r.await() to p.await()
        }
        return buildList {
            if (ranking.isNotEmpty()) {
                add(
                    ProviderHomeSection.Tracks(
                        stableId = "ranking",
                        title = "全站排行榜",
                        subtitle = "bilibili 全站视频排行",
                        tracks = ranking.take(POPULAR_PAGE_SIZE),
                        layout = ProviderTrackLayout.VIDEO_GRID,
                    ),
                )
            }
            if (precious.isNotEmpty()) {
                add(
                    ProviderHomeSection.Tracks(
                        stableId = "precious",
                        title = "入站必刷",
                        subtitle = "百大入站必刷视频",
                        tracks = precious.take(POPULAR_PAGE_SIZE),
                        layout = ProviderTrackLayout.VIDEO_GRID,
                    ),
                )
            }
        }
    }

    override suspend fun parts(track: MusicTrack): List<MusicTrack> {
        val ref = BilibiliRef.fromStableKey(track.contentUri) ?: return emptyList()
        val video = runCatching { videoDetail(ref.videoId) }.getOrNull() ?: return emptyList()
        if (video.parts.size <= 1) return emptyList()
        val baseTitle = video.title.ifBlank { ref.videoId.value }
        val artwork = bilibiliCoverUrl(video.coverUrl.orEmpty())
        return video.parts.map { part ->
            val parsed = parseBilibiliPartLabel(part.title, part.page, baseTitle, video.uploader)
            providerTrack(
                contentUri = BilibiliRef(ref.videoId, part.page).stableKey,
                title = parsed.first,
                artist = parsed.second,
                album = baseTitle,
                durationMs = part.durationSeconds * 1000L,
                artworkUrl = artwork,
                artworkHeaders = ARTWORK_HEADERS,
            )
        }
    }

    // ---------------------------------------------------------------------
    // Lyrics: Bilibili CC subtitles, ported from AliveSmusic BilibiliApi.fetchLyrics.
    // Anonymous player/v2 usually returns an empty subtitle list; LyricsRepository then falls
    // back to matching the video title against the lyric catalogues.
    // ---------------------------------------------------------------------

    override suspend fun lyrics(contentUri: String): String? = withContext(Dispatchers.IO) {
        val ref = BilibiliRef.fromStableKey(contentUri) ?: return@withContext null
        val video = runCatching { videoDetail(ref.videoId) }.getOrNull() ?: return@withContext null
        val part = video.parts.firstOrNull { it.page == ref.page }
            ?: video.parts.firstOrNull()
            ?: return@withContext null
        val subtitles = runCatching { playerSubtitles(video.bvid, part.cid) }.getOrNull().orEmpty()
        pickSubtitleLrc(subtitles)
    }

    private data class BilibiliSubtitle(
        val lan: String,
        val lanDoc: String,
        val url: String,
        val isAi: Boolean,
    ) {
        val isChinese: Boolean
            get() = lan.contains("zh", ignoreCase = true) || lanDoc.contains("中文") ||
                lanDoc.contains("简体") || lanDoc.contains("繁体") || lanDoc.contains("國語") ||
                lanDoc.contains("粤語")
    }

    private fun playerSubtitles(bvid: String, cid: Long): List<BilibiliSubtitle> {
        var json = getJson("$API_BASE/x/player/wbi/v2", signed(mapOf("bvid" to bvid, "cid" to cid.toString())))
        if (json.optInt("code", -1) != 0) {
            json = getJson("$API_BASE/x/player/v2", mapOf("bvid" to bvid, "cid" to cid.toString()))
        }
        if (json.optInt("code", -1) != 0) return emptyList()
        val array = json.optJSONObject("data")?.optJSONObject("subtitle")?.optJSONArray("subtitles")
            ?: return emptyList()
        val result = ArrayList<BilibiliSubtitle>(array.length())
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            val rawUrl = row.optString("subtitle_url")
            if (rawUrl.isBlank()) continue
            result += BilibiliSubtitle(
                lan = row.optString("lan"),
                lanDoc = row.optString("lan_doc"),
                url = normalizeHttpUrl(if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl),
                isAi = row.optInt("type", 0) == 1,
            )
        }
        return result
    }

    private fun pickSubtitleLrc(subtitles: List<BilibiliSubtitle>): String? {
        if (subtitles.isEmpty()) return null
        val sorted = subtitles.filter { it.url.isNotBlank() }.sortedWith(
            compareBy<BilibiliSubtitle>(
                { if (it.isChinese) 0 else 1 },
                { if (it.isAi) 1 else 0 },
                {
                    when (it.lan.lowercase(Locale.US)) {
                        "zh-hans", "zh-cn", "ai-zh" -> 0
                        else -> if (it.lan.contains("zh", ignoreCase = true)) 1 else 2
                    }
                },
                { it.lan },
            ),
        )
        for (subtitle in sorted.take(4)) {
            val json = runCatching { ProviderHttp.getJson(subtitle.url, headers = apiHeaders(effectiveCookie())) }.getOrNull()
                ?: continue
            val lrc = parseBilibiliSubtitleLrc(json)
            if (lrc != null) return lrc
        }
        return null
    }

    private data class BilibiliPopularPage(val tracks: List<MusicTrack>, val hasMore: Boolean)

    private fun popularTracks(page: Int): BilibiliPopularPage {
        val data = requireOk(
            getJson(
                "$API_BASE/x/web-interface/popular",
                mapOf("pn" to page.coerceAtLeast(1).toString(), "ps" to POPULAR_PAGE_SIZE.toString()),
            ),
            "bili_popular",
        )
        val items = parseBilibiliVideoTracks(data)
        val noMore = data.optBoolean("no_more", false)
        return BilibiliPopularPage(items, hasMore = !noMore && items.size >= POPULAR_PAGE_SIZE)
    }

    /** 全站排行榜（rid=0 / type=all），需带匿名 buvid3/buvid4 指纹，否则容易返回 -352。 */
    private fun rankingTracks(): List<MusicTrack> {
        val data = requireOk(
            getJson("$API_BASE/x/web-interface/ranking/v2", mapOf("rid" to "0", "type" to "all")),
            "bili_ranking",
        )
        return parseBilibiliVideoTracks(data)
    }

    /** 入站必刷（popular/precious），公开接口，一次返回完整榜单。 */
    private fun preciousTracks(): List<MusicTrack> {
        val data = requireOk(
            getJson("$API_BASE/x/web-interface/popular/precious", mapOf("page_size" to "100", "page" to "1")),
            "bili_precious",
        )
        return parseBilibiliVideoTracks(data)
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
        ProviderHttp.getJson(url, params, apiHeaders(effectiveCookie()))

    private fun requireOk(json: JSONObject, what: String): JSONObject {
        val code = json.optInt("code", -1)
        if (code != 0) {
            val message = json.optString("message").ifBlank { json.optString("msg") }.ifBlank { "BILIBILI_ERROR_$code" }
            throw IOException("$what: $message ($code)")
        }
        return json.optJSONObject("data") ?: JSONObject()
    }

    private fun effectiveCookie(): String {
        val userCookie = com.milu.music.providers.account.ProviderAccounts.cookie(MusicProviderId.BILIBILI)
        return if (userCookie.isNotBlank()) mergeBiliCookie(ensureBuvidCookie(), userCookie) else ensureBuvidCookie()
    }

    internal fun mergeBiliCookie(anon: String, user: String): String {
        val pairs = LinkedHashMap<String, String>()
        (anon + ";" + user).split(';').forEach { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) return@forEach
            val k = part.substring(0, idx).trim()
            val v = part.substring(idx + 1).trim()
            if (k.isNotEmpty() && v.isNotEmpty()) pairs[k] = v
        }
        return pairs.entries.joinToString("; ") { (k, v) -> "$k=$v" }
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
        return synchronized(this) {
            val fresh = nowMs()
            if (buvidCookie.isNotBlank() && fresh - buvidFetchedAt < BUVID_TTL_MS) return@synchronized buvidCookie
            fetchBuvidCookieLocked(fresh)
        }
    }

    private fun fetchBuvidCookieLocked(now: Long): String {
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
        const val POPULAR_PAGE_SIZE = 20
        val ARTWORK_HEADERS = mapOf(
            "User-Agent" to ProviderHttp.USER_AGENT,
            "Referer" to REFERER,
        )
    }
}

data class ResolvedBilibiliAudio(val url: String, val cid: Long, val durationMs: Long)

private val BILI_FEED_ARTWORK_HEADERS = mapOf(
    "User-Agent" to ProviderHttp.USER_AGENT,
    "Referer" to "https://www.bilibili.com/",
)

/** 封面列表统一压到 960x540 webp，避免整张 1080P 原图进列表。 */
private fun bilibiliCoverUrl(raw: String, width: Int = 960): String {
    val normalized = normalizeHttpUrl(raw)
    if (normalized.isEmpty()) return ""
    if (!normalized.contains("hdslb.com") || normalized.contains("@")) return normalized
    val height = (width * 9 / 16).coerceAtLeast(1)
    return "$normalized@${width}w_${height}h_1c.webp"
}

/** 热门 / 排行榜 / 入站必刷共用同一套视频条目结构（owner + stat 等字段一致）。 */
internal fun parseBilibiliVideoTracks(data: JSONObject): List<MusicTrack> {
    val array = data.optJSONArray("list") ?: return emptyList()
    val tracks = ArrayList<MusicTrack>(array.length())
    for (index in 0 until array.length()) {
        val row = array.optJSONObject(index) ?: continue
        val bvid = row.optString("bvid")
        if (!bvid.startsWith("BV")) continue
        val videoId = BilibiliVideoId.parse(bvid) ?: continue
        val title = cleanBilibiliText(row.optString("title"))
        if (title.isBlank()) continue
        val owner = row.optJSONObject("owner") ?: JSONObject()
        tracks += providerTrack(
            contentUri = BilibiliRef(videoId, 1).stableKey,
            title = title,
            artist = owner.optString("name").trim().ifBlank { "未知UP主" },
            album = null,
            durationMs = (row.optLong("duration", 0L) * 1000L).coerceAtLeast(0L),
            artworkUrl = bilibiliCoverUrl(row.optString("pic")),
            artworkHeaders = BILI_FEED_ARTWORK_HEADERS,
            category = row.optString("tname").ifBlank { row.optString("typename") },
        )
    }
    return tracks
}

/** Converts a Bilibili CC subtitle JSON (`{"body":[{"from":..,"to":..,"content":".."}]}`) into LRC. */
internal fun parseBilibiliSubtitleLrc(json: JSONObject): String? {
    val body = json.optJSONArray("body") ?: return null
    val lines = ArrayList<Pair<Long, String>>(body.length())
    for (index in 0 until body.length()) {
        val row = body.optJSONObject(index) ?: continue
        val content = row.optString("content").trim()
        if (content.isEmpty()) continue
        val from = row.optDouble("from", -1.0)
        if (from.isNaN() || from < 0.0) continue
        lines += (from * 1000.0).toLong().coerceAtLeast(0L) to content
    }
    return buildLrc(lines)
}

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

/** Parses Bilibili compilation page labels like `001. 夜曲-周杰伦` into (song title, artist). */
internal fun parseBilibiliPartLabel(
    rawPartTitle: String,
    page: Int,
    baseTitle: String,
    uploader: String,
): Pair<String, String?> {
    val decoded = ProviderHttp.htmlDecode(rawPartTitle)
        .replace(Regex("""<[^>]+>"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim()
    val fallbackArtist = uploader.ifBlank { null }
    var body = decoded
        .replace(Regex("""^[PpＰ第]\s*\d{1,4}\s*[页Pp]?\s*[:：.、\-–—]*\s*"""), "")
        .replace(Regex("""^\d{1,4}\s*[.、．:：]\s*"""), "")
        .replace(Regex("""^\d{1,3}\s+(?!\d|年)"""), "")
        .trim()
    if (body.isEmpty() || body == baseTitle.trim()) {
        return Pair(baseTitle, fallbackArtist)
    }

    fun isNoise(tag: String): Boolean {
        val lower = tag.lowercase()
        return TAG_NOISE_WORDS.any { it in tag || it in lower }
    }

    // Peel trailing square-bracket production tags such as [无损] / 【官方MV】.
    while (true) {
        val m = Regex("""^(.*?)\s*[\[【]([^\]】]{1,24})[\]】]\s*$""").find(body) ?: break
        val head = m.groupValues[1].trim()
        val tag = m.groupValues[2].trim()
        if (head.isNotBlank() && isNoise(tag)) body = head else break
    }

    var artist: String? = null
    // Peel trailing parenthesised tags: noise tags get dropped, a plausible artist name is used.
    while (true) {
        val m = Regex("""^(.*?)\s*[\(（]([^\)）]{1,24})[\)）]\s*$""").find(body) ?: break
        val head = m.groupValues[1].trim()
        val tag = m.groupValues[2].trim()
        if (head.isBlank()) break
        if (isNoise(tag)) {
            body = head
            continue
        }
        if (artist == null && tag.length <= 16) {
            body = head
            artist = tag
        }
        break
    }

    if (artist == null) {
        val dashMatch = Regex("""^(.+?)\s*[-–—]\s*(.+)$""").find(body)
        if (dashMatch != null) {
            val left = dashMatch.groupValues[1].trim()
            val right = dashMatch.groupValues[2].trim()
            when {
                right.isNotEmpty() && right.length <= 20 && !isNoise(right) -> {
                    body = left
                    artist = right
                }
                left.isNotEmpty() && left.length <= 20 && baseTitle.contains(left) && !isNoise(left) -> {
                    body = right
                    artist = left
                }
            }
        }
    }
    if (body.isBlank()) body = "P$page"
    val resolvedArtist = artist?.takeIf { it.isNotBlank() } ?: fallbackArtist
    return Pair(body, resolvedArtist)
}

private val TAG_NOISE_WORDS = listOf(
    "无损", "音质", "完整", "纯享", "live", "Live", "现场", "官方", "MV", "mv", "高清", "4K", "歌词", "字幕", "版", "重制",
)
