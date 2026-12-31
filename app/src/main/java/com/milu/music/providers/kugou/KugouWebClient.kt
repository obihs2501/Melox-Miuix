// SPDX-License-Identifier: AGPL-3.0-or-later
// Kugou web search and mobile playInfo request shapes adapted from AliveSmusic's KugouApi.kt and
// AuraPlayer's KugouSource.kt:
// https://github.com/1989930042-pixel/AliveSmusic, https://github.com/ColdP/AuraPlayer
package com.milu.music.providers.kugou

import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProvider
import com.milu.music.providers.MusicProviderCapabilities
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.ProviderHomeSection
import com.milu.music.providers.ProviderPage
import com.milu.music.providers.ProviderPlaylist
import com.milu.music.providers.decodeBase64Text
import com.milu.music.providers.firstString
import com.milu.music.providers.objects
import com.milu.music.providers.playback.ProviderHttp
import com.milu.music.providers.playback.ProviderMediaRef
import com.milu.music.providers.playback.ProviderTrackRegistry
import com.milu.music.providers.playback.normalizeProviderImageUrl
import com.milu.music.providers.playback.parseProviderMediaUri
import com.milu.music.providers.playback.providerPlaylist
import com.milu.music.providers.playback.providerTrack
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Kugou web client: `songsearch.kugou.com` search and the anonymous mobile `playInfo` resolver.
 * Paid or region-restricted tracks return an empty URL and are reported as unavailable.
 */
class KugouWebClient : MusicProvider {
    override val id: MusicProviderId = MusicProviderId.KUGOU
    override val displayName: String = "酷狗概念版"
    override val capabilities: MusicProviderCapabilities = MusicProviderCapabilities(
        search = true,
        pastedLinks = true,
        home = true,
        charts = true,
        playlists = true,
        lyrics = true,
        account = true,
    )

    override suspend fun search(query: String, offset: Int, limit: Int): ProviderPage<MusicTrack> {
        val page = runCatching { KugouLiteRuntime.client.search(query, offset, limit) }.getOrNull()
        if (page != null && page.items.isNotEmpty()) return page
        return webSearchFallback(query, offset, limit)
    }

    private suspend fun webSearchFallback(query: String, offset: Int, limit: Int): ProviderPage<MusicTrack> {
        val q = query.trim()
        if (q.isEmpty()) return ProviderPage(emptyList())
        val safeLimit = limit.coerceIn(1, 50)
        val page = offset.coerceAtLeast(0) / safeLimit + 1
        val json = ProviderHttp.getJson(
            "$SEARCH_BASE/song_search_v2",
            mapOf(
                "keyword" to q,
                "page" to page.toString(),
                "pagesize" to safeLimit.toString(),
                "platform" to "WebFilter",
                "userid" to "-1",
                "clientver" to "2000",
                "iscorrection" to "1",
                "privilege_filter" to "0",
                "filter" to "10",
            ),
            headers = mapOf(
                "User-Agent" to ProviderHttp.USER_AGENT,
                "Referer" to "https://www.kugou.com/",
            ),
        )
        val data = json.optJSONObject("data") ?: return ProviderPage(emptyList())
        val rows = data.optJSONArray("lists") ?: JSONArray()
        val tracks = ArrayList<MusicTrack>(rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val hash = row.optString("FileHash").takeIf { HASH.matches(it) } ?: continue
            val title = ProviderHttp.htmlDecode(row.optString("SongName")).ifBlank { continue }
            val durationSeconds = row.optLong("Duration", 0L).coerceAtLeast(0L)
            recordKugouTrackMeta(
                hash,
                kugouIdText(row, "AlbumID"),
                kugouIdText(row, "MixSongID"),
                durationSeconds * 1000L,
            )
            val artwork = normalizeProviderImageUrl(row.optString("Image").replace("{size}", "400"))
            tracks += providerTrack(
                contentUri = ProviderMediaRef.Kugou(KugouTrackId(hash.lowercase(Locale.ROOT))).uri,
                title = title,
                artist = ProviderHttp.htmlDecode(row.optString("SingerName")).ifBlank { null },
                album = ProviderHttp.htmlDecode(row.optString("AlbumName")).ifBlank { null },
                durationMs = durationSeconds * 1000L,
                artworkUrl = artwork,
                artworkHeaders = ARTWORK_HEADERS,
            )
        }
        val total = data.optInt("total", 0)
        val hasMore = rows.length() >= safeLimit && (total <= 0 || offset.coerceAtLeast(0) + safeLimit < total)
        return ProviderPage(tracks, if (hasMore) offset.coerceAtLeast(0) + safeLimit else null)
    }

    override suspend fun parseSharedLink(input: String): MusicTrack? {
        val trackId = KugouLinkParser.track(input) ?: return null
        return providerTrack(
            contentUri = ProviderMediaRef.Kugou(trackId).uri,
            title = trackId.hash,
            artist = null,
            album = null,
            durationMs = 0L,
        )
    }

    /**
     * Resolves the playable URL for a track hash or throws [IOException].
     * Signed-in Kugou Concept membership is used first, then the guest playInfo endpoint.
     */
    @Throws(IOException::class)
    fun resolveAudio(hash: String): String {
        return KugouLiteRuntime.client.resolveAudio(hash)
    }

    private fun kugouAccountCookieHeader(): Map<String, String> {
        val cookie = com.milu.music.providers.account.ProviderAccounts.cookie(MusicProviderId.KUGOU)
        return if (cookie.isNotBlank()) mapOf("Cookie" to cookie) else emptyMap()
    }

    /**
     * Resolves streams with a signed-in Kugou Concept session via GET gateway.kugou.com/v5/url,
     * following AuraPlayer's KugouDirectApi parameter and signature contract.
     */
    private fun resolveAccountAudio(
        hash: String,
        userId: String,
        token: String,
        albumId: String,
        mixSongId: String,
        expectedDurationMs: Long,
    ): String? {
        val mid = com.milu.music.providers.account.ProviderAccounts.prefsForDevices()
            .getString("kugou.device_mid", null).orEmpty()
        if (mid.length != 32) return null
        for (quality in listOf("flac", "320", "128")) {
            val time = (System.currentTimeMillis() / 1000L).toString()
            val params = sortedMapOf(
                "appid" to KUGOU_APP_ID,
                "clientver" to "11430",
                "clienttime" to time,
                "mid" to mid,
                "dfid" to "-",
                "uuid" to "-",
                "userid" to userId,
                "token" to token,
                "album_id" to albumId.filter(Char::isDigit).ifBlank { "0" },
                "album_audio_id" to mixSongId.filter(Char::isDigit).ifBlank { "0" },
                "area_code" to "1",
                "hash" to hash,
                "quality" to quality,
                "behavior" to "play",
                "pid" to "411",
                "cmd" to "26",
                "pidversion" to "3001",
                "IsFreePart" to "0",
                "ppage_id" to "356753938,823673182,967485191",
                "cdnBackup" to "1",
                "module" to "",
                "ssa_flag" to "is_fromtrack",
                "version" to "11430",
                "page_id" to "967177915",
                "key" to ProviderHttp.md5Hex(hash + KUGOU_TRACK_KEY + KUGOU_APP_ID + mid + userId),
            )
            val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
            val signature = ProviderHttp.md5Hex(
                salt + params.entries.joinToString("") { "${it.key}=${it.value}" } + salt,
            )
            val signedParams = params + ("signature" to signature)
            val url = ProviderHttp.buildUrl("https://gateway.kugou.com/v5/url", signedParams)
            val json = runCatching {
                ProviderHttp.parseJson(
                    ProviderHttp.getText(
                        url,
                        mapOf(
                            "Accept" to "application/json",
                            "User-Agent" to KUGOU_PLAYER_UA,
                            "mid" to mid,
                            "clienttime" to time,
                            "dfid" to "-",
                            "kg-rc" to "1",
                            "kg-thash" to "5d816a0",
                            "kg-rec" to "1",
                            "x-router" to "trackercdn.kugou.com",
                            "Cookie" to "userid=$userId; token=$token",
                        ),
                    ),
                )
            }.getOrNull() ?: continue
            if (json.optInt("status", 0) != 1) continue
            val data = json.optJSONObject("data")
                ?: json.optJSONArray("data")?.optJSONObject(0)
                ?: json
            val freePartRaw = data.opt("is_free_part")
            val isFreePart = when (freePartRaw) {
                is Boolean -> freePartRaw
                is Number -> freePartRaw.toInt() == 1
                is String -> freePartRaw == "1" || freePartRaw.equals("true", ignoreCase = true)
                else -> false
            }
            if (isFreePart) continue
            if (data.optString("fail_process").contains("buy", ignoreCase = true)) continue
            val timeLengthSec = data.optLong("timeLength", 0L)
            if (expectedDurationMs > 0L && timeLengthSec > 0L &&
                timeLengthSec * 1000L < expectedDurationMs * 3L / 4L
            ) {
                continue
            }
            val urlArray = data.optJSONArray("url")
            val backupArray = data.optJSONArray("backupUrl")
            val candidates = listOf(
                urlArray?.optString(0).orEmpty(),
                data.optString("url"),
                data.optString("play_url"),
                backupArray?.optString(0).orEmpty(),
            )
            val address = candidates.firstNotNullOfOrNull { normalizeKugouStreamUrl(it) }
            if (address != null) return address
        }
        return null
    }

    // ---------------------------------------------------------------------
    // Home / discover feeds (ported from AuraPlayer KugouSource home/collectionPage)
    // ---------------------------------------------------------------------

    override suspend fun home(): List<ProviderHomeSection> {
        val front = runCatching { kugouGet("$MOBILE_BASE/?json=true") }.getOrNull() ?: return emptyList()
        val daily = parseKugouTracks(front.optJSONArray("data"))
        val playlists = kugouSpecialPlaylists(front)
        val ranks = kugouRanks(front)
        val sections = ArrayList<ProviderHomeSection>()
        if (com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.KUGOU) != null) {
            val own = runCatching { playlists(0, 20).items }.getOrDefault(emptyList())
            if (own.isNotEmpty()) sections += ProviderHomeSection.Playlists("user_playlists", "我的歌单", "酷狗账号歌单", own)
        }
        val singles = daily.ifEmpty {
            ranks.firstOrNull()?.let { rank ->
                runCatching { rankSongs(rank.id, 0, 20).items }.getOrNull().orEmpty()
            }.orEmpty()
        }
        if (singles.isNotEmpty()) {
            sections += ProviderHomeSection.Tracks("kugou_singles", "推荐单曲", "酷狗每日推荐", singles.take(20))
        }
        if (playlists.isNotEmpty()) {
            sections += ProviderHomeSection.Playlists("kugou_playlists", "推荐歌单", "酷狗精选歌单", playlists.take(12))
        }
        val chartPlaylists = ranks.take(4).map { it.toPlaylist() }
        if (chartPlaylists.isNotEmpty()) {
            sections += ProviderHomeSection.Playlists("kugou_charts", "排行榜", "酷狗音乐排行榜", chartPlaylists)
        }
        return sections
    }

    override suspend fun discover(): List<ProviderHomeSection> {
        val front = runCatching { kugouGet("$MOBILE_BASE/?json=true") }.getOrNull() ?: return emptyList()
        val sections = ArrayList<ProviderHomeSection>()
        val ranks = kugouRanks(front)
        if (ranks.isNotEmpty()) {
            sections += ProviderHomeSection.Playlists(
                stableId = "kugou_ranks",
                title = "排行榜",
                subtitle = "酷狗音乐排行榜",
                playlists = ranks.map { it.toPlaylist() },
            )
        }
        val playlists = kugouSpecialPlaylists(front)
        if (playlists.isNotEmpty()) {
            sections += ProviderHomeSection.Playlists("kugou_playlists", "推荐歌单", "酷狗精选歌单", playlists)
        }
        return sections
    }

    override suspend fun resolvePlaylist(stableId: String, offset: Int, limit: Int): ProviderPage<MusicTrack> {
        val size = limit.coerceIn(1, 100)
        val start = offset.coerceAtLeast(0)
        return when {
            stableId.startsWith("chart:") ->
                stableId.removePrefix("chart:").toLongOrNull()?.let { rankSongs(it, start, size) }
                    ?: ProviderPage(emptyList())
            stableId.startsWith("special:") ->
                stableId.removePrefix("special:").toLongOrNull()?.let { specialSongs(it, start, size) }
                    ?: ProviderPage(emptyList())
            stableId.startsWith("user_list:") ->
                accountPlaylistSongs(stableId.removePrefix("user_list:").toLongOrNull() ?: return ProviderPage(emptyList()), start, size)
            else -> ProviderPage(emptyList())
        }
    }

    /**
     * Kugou lyrics by the recording's hash, then by name and duration as a fallback.
     * Endpoints ported from AliveSmusic WebLyrics.java (`lyrics.kugou.com` search + download).
     */
    /** Playlist (special) keyword search via `complexsearch.kugou.com/v1/search/special`. */
    suspend fun searchPlaylists(query: String, offset: Int, limit: Int): ProviderPage<ProviderPlaylist> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext ProviderPage(emptyList())
            val safeLimit = limit.coerceIn(1, 50)
            val page = offset.coerceAtLeast(0) / safeLimit + 1
            val data = kugouComplexSearch("special", q, page, safeLimit)
            val lists = data?.optJSONArray("lists") ?: JSONArray()
            val items = ArrayList<ProviderPlaylist>(lists.length())
            for (i in 0 until lists.length()) {
                val row = lists.optJSONObject(i) ?: continue
                val id = row.optLong("specialid", 0L).takeIf { it > 0L } ?: continue
                val title = row.firstString("specialname", "name")
                if (title.isBlank()) continue
                items += providerPlaylist(
                    provider = MusicProviderId.KUGOU,
                    stableId = "special:$id",
                    title = title,
                    artworkUrl = normalizeProviderImageUrl(row.optString("img").replace("{size}", "400")),
                    trackCount = row.optInt("song_count", 0).takeIf { it > 0 },
                    subtitle = row.optString("nickname").ifBlank { null },
                    artworkHeaders = ARTWORK_HEADERS,
                )
            }
            val total = data?.optInt("total", 0) ?: 0
            val next = offset.coerceAtLeast(0) + safeLimit
            ProviderPage(items, if (items.isNotEmpty() && (total <= 0 || next < total)) next else null)
        }

    /** Singer keyword search via `complexsearch.kugou.com/v1/search/author`. */
    suspend fun searchSingers(query: String, offset: Int, limit: Int): ProviderPage<com.milu.music.providers.ProviderArtist> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext ProviderPage(emptyList())
            val safeLimit = limit.coerceIn(1, 50)
            val page = offset.coerceAtLeast(0) / safeLimit + 1
            val data = kugouComplexSearch("author", q, page, safeLimit)
            val lists = data?.optJSONArray("lists") ?: JSONArray()
            val items = ArrayList<com.milu.music.providers.ProviderArtist>(lists.length())
            for (i in 0 until lists.length()) {
                val row = lists.optJSONObject(i) ?: continue
                val id = row.optLong("AuthorId", 0L).takeIf { it > 0L } ?: continue
                val name = row.firstString("AuthorName", "author_name")
                if (name.isBlank()) continue
                items += com.milu.music.providers.ProviderArtist(
                    provider = MusicProviderId.KUGOU,
                    stableId = id.toString(),
                    name = name,
                    avatarUrl = normalizeProviderImageUrl(row.optString("Avatar").replace("{size}", "240")),
                    description = row.optInt("AudioCount", 0).takeIf { it > 0 }?.let { "$it 首歌曲" },
                )
            }
            val total = data?.optInt("total", 0) ?: 0
            val next = offset.coerceAtLeast(0) + safeLimit
            ProviderPage(items, if (items.isNotEmpty() && (total <= 0 || next < total)) next else null)
        }

    /** Songs by singer id (`/api/v3/singer/song`), used when drilling into a Kugou singer result. */
    suspend fun singerSongs(singerId: String, offset: Int, limit: Int): ProviderPage<MusicTrack> = withContext(Dispatchers.IO) {
        val id = singerId.toLongOrNull() ?: return@withContext ProviderPage(emptyList())
        val safeLimit = limit.coerceIn(1, 100)
        val page = offset.coerceAtLeast(0) / safeLimit + 1
        val json = runCatching {
            kugouGet("https://mobileservice.kugou.com/api/v3/singer/song?singerid=$id&version=9108&plat=0&page=$page&pagesize=$safeLimit")
        }.getOrNull() ?: return@withContext ProviderPage(emptyList())
        val data = json.optJSONObject("data") ?: return@withContext ProviderPage(emptyList())
        val rows = data.optJSONArray("info") ?: JSONArray()
        val tracks = ArrayList<MusicTrack>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val normalized = JSONObject(row.toString()).apply {
                put("songname", optString("songname").ifBlank { optString("filename").substringAfter(" - ") })
            }
            parseKugouTracks(JSONArray().put(normalized)).firstOrNull()?.let { tracks += it }
        }
        val total = data.optInt("total", 0)
        val next = offset.coerceAtLeast(0) + rows.length()
        ProviderPage(tracks.distinctBy { it.contentUri }, if (tracks.isNotEmpty() && (total <= 0 || next < total)) next else null)
    }

    private fun kugouComplexSearch(type: String, keyword: String, page: Int, pageSize: Int): JSONObject? {
        val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        val p = linkedMapOf(
            "dfid" to "-",
            "mid" to "0123456789abcdef0123456789abcdef",
            "uuid" to "-",
            "appid" to "3116",
            "clientver" to "12039",
            "clienttime" to (System.currentTimeMillis() / 1000L).toString(),
            "albumhide" to "0",
            "iscorrection" to "1",
            "nocollect" to "0",
            "keyword" to keyword,
            "page" to page.toString(),
            "pagesize" to pageSize.toString(),
            "platform" to "AndroidFilter",
        )
        val raw = p.keys.sorted().joinToString("") { "$it=${p[it].orEmpty()}" }
        p["signature"] = ProviderHttp.md5Hex(salt + raw + salt)
        val json = ProviderHttp.getJson(
            ProviderHttp.buildUrl("https://complexsearch.kugou.com/v1/search/$type", p),
            headers = mapOf(
                "User-Agent" to "Android3116-AppStore",
                "x-router" to "complexsearch.kugou.com",
            ) + kugouAccountCookieHeader(),
        )
        val data = json.optJSONObject("data") ?: return null
        if (json.optInt("errcode", 0) != 0 && data.optJSONArray("lists") == null) return null
        return data
    }

    override suspend fun lyrics(contentUri: String): String? = withContext(Dispatchers.IO) {
        val ref = parseProviderMediaUri(contentUri) as? ProviderMediaRef.Kugou ?: return@withContext null
        val byHash = runCatching {
            kugouLyricSearch(mapOf("ver" to "1", "man" to "yes", "client" to "pc", "hash" to ref.id.hash))
        }.getOrNull()
        downloadKugouLyric(byHash)?.let { return@withContext it }
        val meta = ProviderTrackRegistry.find(contentUri) ?: return@withContext null
        if (meta.title.isBlank() || meta.durationMs <= 0L) return@withContext null
        val keyword = buildString {
            append(meta.title)
            meta.artists.firstOrNull()?.takeIf { it.isNotBlank() }?.let { append(' ').append(it) }
        }
        val byName = runCatching {
            kugouLyricSearch(
                mapOf(
                    "ver" to "1",
                    "man" to "yes",
                    "client" to "pc",
                    "duration" to meta.durationMs.toString(),
                    "keyword" to keyword,
                ),
            )
        }.getOrNull()
        downloadKugouLyric(byName)
    }

    private fun kugouLyricSearch(params: Map<String, String>): JSONObject =
        ProviderHttp.getJson("$LYRIC_BASE/search", params, LYRIC_HEADERS)

    private fun downloadKugouLyric(json: JSONObject?): String? {
        val candidates = json?.optJSONArray("candidates") ?: return null
        for (index in 0 until minOf(candidates.length(), 3)) {
            val candidate = candidates.optJSONObject(index) ?: continue
            val id = candidate.optLong("id", 0L)
            val accessKey = candidate.optString("accesskey").trim()
            if (id <= 0L || accessKey.isBlank()) continue
            val file = runCatching {
                ProviderHttp.getJson(
                    "$LYRIC_BASE/download",
                    mapOf(
                        "fmt" to "lrc",
                        "charset" to "utf8",
                        "client" to "pc",
                        "ver" to "1",
                        "id" to id.toString(),
                        "accesskey" to accessKey,
                    ),
                    LYRIC_HEADERS,
                )
            }.getOrNull() ?: continue
            val text = decodeBase64Text(file.optString("content")) ?: continue
            if (text.contains('[')) return text
        }
        return null
    }

    override suspend fun playlists(offset: Int, limit: Int): ProviderPage<ProviderPlaylist> {
        val session = com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.KUGOU)
            ?: return ProviderPage(emptyList())
        if (session.userId.isBlank() || session.token.isBlank()) return ProviderPage(emptyList())
        val mid = com.milu.music.providers.account.ProviderAccounts.prefsForDevices()
            .getString("kugou.device_mid", null).orEmpty().ifBlank { session.userId }
        val time = (System.currentTimeMillis() / 1000L).toString()
        val body = JSONObject()
            .put("userid", session.userId).put("token", session.token)
            .put("total_ver", 979).put("type", 2).put("page", offset.coerceAtLeast(0) / limit.coerceAtLeast(1) + 1)
            .put("pagesize", limit.coerceIn(1, 50))
        val params = sortedMapOf(
            "appid" to "3116", "clientver" to "11440", "clienttime" to time,
            "mid" to mid, "dfid" to "-", "uuid" to "-", "plat" to "1",
            "userid" to session.userId, "token" to session.token,
        )
        val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        params["signature"] = ProviderHttp.md5Hex(
            salt + params.entries.joinToString("") { "${it.key}=${it.value}" } + body.toString() + salt,
        )
        val json = ProviderHttp.postJson(
            ProviderHttp.buildUrl("https://gateway.kugou.com/v7/get_all_list", params),
            body,
            mapOf(
                "User-Agent" to ProviderHttp.USER_AGENT, "mid" to mid, "clienttime" to time,
                "x-router" to "cloudlist.service.kugou.com", "Cookie" to "userid=${session.userId}; token=${session.token}",
            ),
        )
        val rows = json.optJSONObject("data")?.optJSONArray("info") ?: return ProviderPage(emptyList())
        val playlists = (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val listId = row.optLong("listid", row.optLong("specialid", 0L)).takeIf { it > 0L } ?: return@mapNotNull null
            val name = row.firstString("listname", "specialname", "name").ifBlank { "酷狗歌单" }
            providerPlaylist(
                provider = MusicProviderId.KUGOU,
                stableId = "user_list:$listId",
                title = name,
                artworkUrl = normalizeProviderImageUrl(row.optString("imgurl").replace("{size}", "400")),
                trackCount = row.optInt("count", 0).takeIf { it > 0 },
                subtitle = "我的歌单",
                artworkHeaders = KUGOU_FEED_ARTWORK_HEADERS,
            )
        }
        return ProviderPage(playlists, null)
    }

    private fun accountPlaylistSongs(listId: Long, start: Int, size: Int): ProviderPage<MusicTrack> {
        val session = com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.KUGOU)
            ?: return ProviderPage(emptyList())
        val body = JSONObject()
            .put("listid", listId).put("userid", session.userId).put("token", session.token)
            .put("area_code", 1).put("show_relate_goods", 0).put("pagesize", size)
            .put("allplatform", 1).put("show_cover", 1).put("type", 0).put("page", start / size + 1)
        val time = (System.currentTimeMillis() / 1000L).toString()
        val mid = com.milu.music.providers.account.ProviderAccounts.prefsForDevices()
            .getString("kugou.device_mid", null).orEmpty().ifBlank { session.userId }
        val params = sortedMapOf(
            "appid" to "3116", "clientver" to "11440", "clienttime" to time,
            "mid" to mid, "dfid" to "-", "uuid" to "-", "plat" to "1",
            "userid" to session.userId, "token" to session.token,
        )
        val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        params["signature"] = ProviderHttp.md5Hex(
            salt + params.entries.joinToString("") { "${it.key}=${it.value}" } + body.toString() + salt,
        )
        val json = ProviderHttp.postJson(
            ProviderHttp.buildUrl("https://gateway.kugou.com/v4/get_list_all_file", params),
            body,
            mapOf(
                "User-Agent" to ProviderHttp.USER_AGENT, "mid" to mid, "clienttime" to time,
                "x-router" to "cloudlist.service.kugou.com", "Cookie" to "userid=${session.userId}; token=${session.token}",
            ),
        )
        val rows = json.optJSONObject("data")?.optJSONArray("info") ?: JSONArray()
        val tracks = parseKugouTracks(rows)
        return ProviderPage(tracks, if (rows.length() >= size) start + size else null)
    }

    private fun kugouGet(url: String): JSONObject {
        val json = ProviderHttp.getJson(
            url,
            headers = mapOf(
                "User-Agent" to ProviderHttp.USER_AGENT,
                "Referer" to "https://www.kugou.com/",
                "Accept" to "application/json, text/plain, */*",
            ) + kugouAccountCookieHeader(),
        )
        if (json.optInt("status", 1) != 1) throw IOException("KUGOU_UNAVAILABLE")
        return json
    }

    private fun catalogPage(path: String, number: Int, size: Int): JSONObject =
        kugouGet("$CATALOG_BASE/$path&page=$number&pagesize=$size&version=9108&plat=0")
            .optJSONObject("data") ?: throw IOException("INVALID_RESPONSE")

    private fun rankSongs(rankId: Long, offset: Int, size: Int): ProviderPage<MusicTrack> =
        collectionSongs("rank/song?rankid=$rankId", offset, size)

    private fun specialSongs(specialId: Long, offset: Int, size: Int): ProviderPage<MusicTrack> =
        collectionSongs("special/song?specialid=$specialId", offset, size)

    private fun collectionSongs(path: String, offset: Int, size: Int): ProviderPage<MusicTrack> {
        val data = catalogPage(path, offset / size + 1, size)
        val rows = data.optJSONArray("info") ?: return ProviderPage(emptyList())
        val tracks = parseKugouTracks(rows)
        val total = data.optInt("total", -1).takeIf { it >= 0 }
        val next = offset + size
        val hasMore = rows.length() >= size && (total == null || next < total)
        return ProviderPage(tracks, if (hasMore) next else null)
    }

    private data class KugouRank(val id: Long, val name: String, val cover: String?, val subtitle: String) {
        fun toPlaylist(): ProviderPlaylist = providerPlaylist(
            provider = MusicProviderId.KUGOU,
            stableId = "chart:$id",
            title = name,
            artworkUrl = cover,
            subtitle = subtitle.ifBlank { "酷狗排行榜" },
            artworkHeaders = KUGOU_FEED_ARTWORK_HEADERS,
        )
    }

    private fun kugouRanks(front: JSONObject): List<KugouRank> =
        front.optJSONObject("rank")?.optJSONArray("list").objects()
            .filter { it.optLong("rankid") > 0L }
            .distinctBy { it.optLong("rankid") }
            .map { row ->
                KugouRank(
                    id = row.optLong("rankid"),
                    name = row.firstString("rankname", "name", "title").ifBlank { "酷狗排行榜" },
                    cover = normalizeProviderImageUrl(
                        row.firstString("imgurl", "banner7url", "bannerurl", "img_9", "banner_9").replace("{size}", "400"),
                    ),
                    subtitle = row.firstString("update_frequency", "update_tips", "update"),
                )
            }

    private fun kugouSpecialPlaylists(front: JSONObject): List<ProviderPlaylist> =
        front.optJSONObject("special")?.optJSONObject("list")?.optJSONArray("info").objects().mapNotNull { row ->
            val id = row.optLong("specialid").takeIf { it > 0L } ?: return@mapNotNull null
            val name = row.firstString("specialname").ifBlank { return@mapNotNull null }
            val cover = normalizeProviderImageUrl(
                row.firstString("imgurl", "sizable_cover", "img", "pic").replace("{size}", "400"),
            )
            providerPlaylist(
                provider = MusicProviderId.KUGOU,
                stableId = "special:$id",
                title = name,
                artworkUrl = cover,
                subtitle = row.firstString("username", "selected_reason"),
                artworkHeaders = KUGOU_FEED_ARTWORK_HEADERS,
            )
        }.distinctBy { it.stableId }

    companion object {
        const val SEARCH_BASE = "https://songsearch.kugou.com"
        const val PLAY_BASE = "https://m.kugou.com"
        const val MOBILE_BASE = "https://m.kugou.com"
        const val CATALOG_BASE = "https://mobileservice.kugou.com/api/v3"
        const val LYRIC_BASE = "https://lyrics.kugou.com"
        const val KUGOU_APP_ID = "3116"
        const val KUGOU_CLIENT_VER = "11440"
        const val KUGOU_TRACK_KEY = "185672dd44712f60bb1736df5a377e82"
        const val KUGOU_PLAYER_UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/114.0.0.0 Mobile Safari/537.36"
        private val KUGOU_HTTPS_CDN_HOSTS = setOf("sharefs.kugou.com", "fs.android.kugou.com")
        private val albumMetaByHash = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
        private val durationMsByHash = java.util.concurrent.ConcurrentHashMap<String, Long>()

        internal fun recordKugouTrackMeta(hash: String, albumId: String, mixSongId: String, durationMs: Long) {
     KugouLiteRuntime.client.recordMeta(hash, albumId, mixSongId, durationMs)
            rememberKugouAlbumMeta(hash, albumId, mixSongId)
            if (durationMs > 0L) durationMsByHash[hash.lowercase(Locale.ROOT)] = durationMs
        }

        private fun rememberKugouAlbumMeta(hash: String, albumId: String, mixSongId: String) {
            val cleanAlbum = albumId.filter(Char::isDigit)
            val cleanMix = mixSongId.filter(Char::isDigit)
            if (cleanAlbum.isEmpty() && cleanMix.isEmpty()) return
            if (albumMetaByHash.size > 1024) albumMetaByHash.clear()
            albumMetaByHash[hash.lowercase(Locale.ROOT)] = cleanAlbum to cleanMix
        }

        fun kugouAlbumMetaFor(hash: String): Pair<String, String>? =
            albumMetaByHash[hash.lowercase(Locale.ROOT)]

        fun kugouDurationFor(hash: String): Long =
            durationMsByHash[hash.lowercase(Locale.ROOT)] ?: 0L

        /** Kugou CDN links (`fs.youthandroid2...`) only serve plain HTTP; keep server scheme except sharefs. */
        internal fun normalizeKugouStreamUrl(raw: String?): String? {
            val value = raw?.trim().orEmpty()
            if (!value.startsWith("http", ignoreCase = true)) return null
            val host = runCatching { java.net.URI(value).host?.lowercase(Locale.ROOT) }.getOrNull()
            return if (value.startsWith("http://", ignoreCase = true) && host in KUGOU_HTTPS_CDN_HOSTS) {
                "https://${value.drop(7)}"
            } else {
                value
            }
        }

        val HASH = Regex("[A-Fa-f0-9]{8,64}")
        val ARTWORK_HEADERS = mapOf("User-Agent" to ProviderHttp.USER_AGENT, "Referer" to "https://www.kugou.com/")
        val LYRIC_HEADERS = mapOf("User-Agent" to ProviderHttp.USER_AGENT, "Referer" to "https://www.kugou.com/")
    }
}

private val KUGOU_FEED_ARTWORK_HEADERS = mapOf(
    "User-Agent" to ProviderHttp.USER_AGENT,
    "Referer" to "https://www.kugou.com/",
)
private val KUGOU_FEED_HASH = Regex("[A-Fa-f0-9]{32}")

private fun kugouIdText(obj: JSONObject, key: String): String {
    val value = obj.opt(key)
    if (value == null || value == JSONObject.NULL) return ""
    return value.toString().trim().takeIf { it.isNotEmpty() && it != "null" && it != "0" }.orEmpty()
}

/** Parses `m.kugou.com/?json=true` data rows and mobile catalog `info` rows (AuraPlayer KugouSource.tracks). */
internal fun parseKugouTracks(items: JSONArray?): List<MusicTrack> {
    if (items == null) return emptyList()
    val tracks = ArrayList<MusicTrack>()
    for (index in 0 until items.length()) {
        val row = items.optJSONObject(index) ?: continue
        val meta = row.optJSONObject("audio_info") ?: row.optJSONObject("audio") ?: row
        val hash = meta.firstString("hash", "audio_hash", "filehash", "FileHash")
            .ifBlank { row.firstString("hash", "filehash") }
            .lowercase(Locale.ROOT)
            .takeIf(KUGOU_FEED_HASH::matches) ?: continue
        val name = row.firstString("filename", "file_name", "name", "FileName")
            .ifBlank { meta.firstString("filename", "file_name") }
        val title = row.firstString("songname", "song_name", "SongName").ifBlank { name.substringAfter(" - ") }
        if (title.isBlank()) continue
        val artist = row.firstString("singername", "singer_name", "SingerName")
            .ifBlank { name.substringBefore(" - ", "") }
        val picture = row.firstString("album_sizable_cover")
            .ifBlank { row.optJSONObject("trans_param")?.firstString("union_cover").orEmpty() }
        val duration = row.optLong("duration", meta.optLong("duration", 0L))
        val durationMs = row.optLong("timelen", meta.optLong("timelen", 0L)).takeIf { it > 0L }
            ?: duration.coerceAtLeast(0L) * 1000L
        val album = row.firstString("album_name", "albumname")
        val albumId = kugouIdText(row, "album_id").ifBlank { kugouIdText(meta, "album_id") }
        val mixSongId = kugouIdText(row, "mixsongid").ifBlank { kugouIdText(meta, "mixsongid") }
            .ifBlank { kugouIdText(row, "album_audio_id") }
        KugouWebClient.recordKugouTrackMeta(hash, albumId, mixSongId, durationMs)
        tracks += providerTrack(
            contentUri = ProviderMediaRef.Kugou(KugouTrackId(hash)).uri,
            title = title,
            artist = artist.ifBlank { null },
            album = album.ifBlank { null },
            durationMs = durationMs,
            artworkUrl = normalizeProviderImageUrl(picture.replace("{size}", "400")),
            artworkHeaders = KUGOU_FEED_ARTWORK_HEADERS,
        )
    }
    return tracks.distinctBy { it.contentUri }
}
