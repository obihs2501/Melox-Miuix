// SPDX-License-Identifier: AGPL-3.0-or-later
// QQ Music web API request shapes adapted from AliveSmusic's OfficialQqClient.kt / QqMusicApi.kt:
// https://github.com/1989930042-pixel/AliveSmusic
package com.milu.music.providers.qq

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
import com.milu.music.providers.playback.parseProviderMediaUri
import com.milu.music.providers.playback.providerPlaylist
import com.milu.music.providers.playback.providerTrack
import com.milu.music.providers.stripTranslatedTitleSuffix
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * QQ Music web client: anonymous catalog search (`client_search_cp`) and vkey resolution for
 * free tracks. VIP-only tracks return an empty purl and are reported as unavailable.
 */
class QqWebClient(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) : MusicProvider {
    override val id: MusicProviderId = MusicProviderId.QQ
    override val displayName: String = "QQ音乐"
    override val capabilities: MusicProviderCapabilities = MusicProviderCapabilities(
        search = true,
        pastedLinks = true,
        home = true,
        charts = true,
        playlists = true,
        lyrics = true,
        account = true,
    )

    private val catalogIds = ConcurrentHashMap<String, Pair<String, String>>()

    private data class TrackFileInfo(
        val mediaMid: String,
        val file: JSONObject,
        val track: JSONObject? = null,
    )

    /** Track identity and media ids used to build the musicInfo passed to LX `tx` source scripts. */
    data class QqLxTrack(
        val mediaMid: String,
        val albumMid: String,
        val name: String,
        val singer: String,
        val album: String,
        val durationSeconds: Long,
    )

    private val fileInfoCache = ConcurrentHashMap<String, Pair<Long, TrackFileInfo>>()

    override suspend fun search(query: String, offset: Int, limit: Int): ProviderPage<MusicTrack> {
        val q = query.trim()
        if (q.isEmpty()) return ProviderPage(emptyList())
        val safeLimit = limit.coerceIn(1, 50)
        val page = offset.coerceAtLeast(0) / safeLimit + 1
        val json = ProviderHttp.getJson(
            "$C_ORIGIN/soso/fcgi-bin/client_search_cp",
            mapOf(
                "format" to "json",
                "w" to q,
                "p" to page.toString(),
                "n" to safeLimit.toString(),
                "t" to "0",
                "cr" to "1",
                "uin" to qqUinParam(),
                "g_tk" to qqGtkParam().toString(),
                "g_tk_new_20200303" to qqGtkParam().toString(),
            ),
            headers = yqqHeaders(),
        )
        val song = json.optJSONObject("data")?.optJSONObject("song") ?: return ProviderPage(emptyList())
        val rows = song.optJSONArray("list") ?: JSONArray()
        val tracks = ArrayList<MusicTrack>(rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val mid = row.optString("songmid").ifBlank { row.optString("mid") }
            if (!MID.matches(mid)) continue
            val title = ProviderHttp.htmlDecode(row.optString("songname").ifBlank { row.optString("title") }).trim()
            if (title.isBlank()) continue
            val artist = singers(row).joinToString(" / ").ifBlank { null }
            val album = row.optString("albumname").ifBlank { null }
            val albumMid = row.optString("albummid")
            val artwork = albumMid.takeIf { it.isNotBlank() }
                ?.let { "https://y.qq.com/music/photo_new/T002R500x500M000$it.jpg" }
            val durationMs = row.optLong("interval", 0L).coerceAtLeast(0L) * 1000L
            val uri = ProviderMediaRef.Qq(QqTrackId(mid)).uri
            val mediaMid = row.optString("media_mid").ifBlank { row.optString("strMediaMid") }
            if (mediaMid.isNotBlank()) {
                rememberFileInfo(mid, TrackFileInfo(mediaMid, fileSizesFromSearchRow(row)))
            }
            rememberCatalogIds(mid, albumMid, row.optJSONArray("singer"))
            tracks += providerTrack(
                contentUri = uri,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                artworkUrl = artwork,
                artworkHeaders = ARTWORK_HEADERS,
            )
        }
        val total = song.optInt("totalnum", 0)
        val hasMore = rows.length() >= safeLimit && (total <= 0 || offset.coerceAtLeast(0) + safeLimit < total)
        return ProviderPage(tracks, if (hasMore) offset.coerceAtLeast(0) + safeLimit else null)
    }

    /** Song search restricted to one singer MID (used by the unified singer category tab). */
    suspend fun searchBySingerMid(singerMid: String, query: String, offset: Int, limit: Int): ProviderPage<MusicTrack> =
        singerTracks(singerMid, offset.coerceAtLeast(0), limit.coerceIn(1, 50))

    /** Album search (`client_search_cp` `t=8`, category key `album`) verified against QQ web API. */
    suspend fun searchAlbums(query: String, offset: Int, limit: Int): ProviderPage<com.milu.music.providers.ProviderPlaylist> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext ProviderPage(emptyList())
            val safeLimit = limit.coerceIn(1, 50)
            val page = offset.coerceAtLeast(0) / safeLimit + 1
            val json = ProviderHttp.getJson(
                "$C_ORIGIN/soso/fcgi-bin/client_search_cp",
                mapOf(
                    "format" to "json", "w" to q, "p" to page.toString(), "n" to safeLimit.toString(),
                    "t" to "8", "cr" to "1", "uin" to qqUinParam(),
                    "g_tk" to qqGtkParam().toString(), "g_tk_new_20200303" to qqGtkParam().toString(),
                ),
                headers = yqqHeaders(),
            )
            val album = json.optJSONObject("data")?.optJSONObject("album") ?: return@withContext ProviderPage(emptyList())
            val rows = album.optJSONArray("list") ?: JSONArray()
            val items = ArrayList<com.milu.music.providers.ProviderPlaylist>(rows.length())
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val mid = row.optString("albumMID").ifBlank { row.optString("albumMid") }
                if (mid.isBlank()) continue
                val title = ProviderHttp.htmlDecode(row.optString("albumName").ifBlank { row.optString("albumname") })
                val singer = ProviderHttp.htmlDecode(row.optString("singerName").ifBlank { row.optString("singername") })
                val pic = "https://y.qq.com/music/photo_new/T002R500x500M000$mid.jpg"
                items += providerPlaylist(
                    provider = MusicProviderId.QQ,
                    stableId = "qq_album:$mid",
                    title = title.ifBlank { mid },
                    artworkUrl = pic,
                    subtitle = singer.ifBlank { null },
                    artworkHeaders = ARTWORK_HEADERS,
                )
            }
            val total = album.optInt("totalnum", 0)
            val next = offset.coerceAtLeast(0) + safeLimit
            ProviderPage(items, if (items.isNotEmpty() && (total <= 0 || next < total)) next else null)
        }

    /** Singer search (`client_search_cp` `t=9`, category key `singer`). */
    suspend fun searchSingers(query: String, offset: Int, limit: Int): ProviderPage<com.milu.music.providers.ProviderArtist> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext ProviderPage(emptyList())
            val safeLimit = limit.coerceIn(1, 50)
            val page = offset.coerceAtLeast(0) / safeLimit + 1
            val json = ProviderHttp.getJson(
                "$C_ORIGIN/soso/fcgi-bin/client_search_cp",
                mapOf(
                    "format" to "json", "w" to q, "p" to page.toString(), "n" to safeLimit.toString(),
                    "t" to "9", "cr" to "1", "uin" to qqUinParam(),
                    "g_tk" to qqGtkParam().toString(), "g_tk_new_20200303" to qqGtkParam().toString(),
                ),
                headers = yqqHeaders(),
            )
            val singer = json.optJSONObject("data")?.optJSONObject("singer") ?: return@withContext ProviderPage(emptyList())
            val rows = singer.optJSONArray("list") ?: JSONArray()
            val items = ArrayList<com.milu.music.providers.ProviderArtist>(rows.length())
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val mid = row.optString("singerMID").ifBlank { row.optString("singerMid") }
                if (mid.isBlank()) continue
                val name = ProviderHttp.htmlDecode(row.optString("singerName").ifBlank { row.optString("singername") })
                if (name.isBlank()) continue
                items += com.milu.music.providers.ProviderArtist(
                    provider = MusicProviderId.QQ,
                    stableId = mid,
                    name = name,
                    avatarUrl = "https://y.qq.com/music/photo_new/T001R300x300M000$mid.jpg",
                    description = "${row.optInt("songNum", 0)} 首歌曲",
                )
            }
            val total = singer.optInt("totalnum", 0)
            val next = offset.coerceAtLeast(0) + safeLimit
            ProviderPage(items, if (items.isNotEmpty() && (total <= 0 || next < total)) next else null)
        }

    override suspend fun parseSharedLink(input: String): MusicTrack? {
        val trackId = QqLinkParser.track(input) ?: return null
        val info = runCatching { fetchFileInfo(trackId.mid) }.getOrNull()
        val track = info?.track
        val title = track?.optString("name").orEmpty().ifBlank { track?.optString("title").orEmpty() }
            .ifBlank { trackId.mid }
        val artist = track?.optJSONArray("singer")?.let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.optString("name") }
                .filter { it.isNotBlank() }.joinToString(" / ")
        }
        val albumMid = track?.optJSONObject("album")?.optString("mid").orEmpty()
        return providerTrack(
            contentUri = ProviderMediaRef.Qq(trackId).uri,
            title = title,
            artist = artist?.ifBlank { null },
            album = track?.optJSONObject("album")?.optString("name")?.ifBlank { null },
            durationMs = (track?.optLong("interval", 0L) ?: 0L).coerceAtLeast(0L) * 1000L,
            artworkUrl = albumMid.takeIf { it.isNotBlank() }
                ?.let { "https://y.qq.com/music/photo_new/T002R500x500M000$it.jpg" },
            artworkHeaders = ARTWORK_HEADERS,
        )
    }

    // ---------------------------------------------------------------------
    // Playback resolution
    // ---------------------------------------------------------------------

    /** Returns a playable stream URL for the track or throws [IOException] when unavailable. */
    @Throws(IOException::class)
    fun resolveAudio(mid: String): String {
        val info = fileInfoCache[mid]?.second ?: runCatching { fetchFileInfo(mid) }.getOrNull()
        val mediaMid = info?.mediaMid?.takeIf { it.isNotBlank() } ?: mid
        val file = info?.file
        val loggedIn = com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.QQ) != null
        val candidates = buildList {
            if (loggedIn) {
                if (hasSize(file, "size_flac")) add("F000$mediaMid.flac")
                if (hasSize(file, "size_320mp3", "size_320")) add("M800$mediaMid.mp3")
                if (hasSize(file, "size_192ogg")) add("O600$mediaMid.ogg")
                if (hasSize(file, "size_128mp3", "size_128")) add("M500$mediaMid.mp3")
                if (hasSize(file, "size_96aac", "size_48aac")) add("C400$mediaMid.m4a")
            } else {
                if (hasSize(file, "size_128mp3", "size_128")) add("M500$mediaMid.mp3")
                if (hasSize(file, "size_96aac", "size_48aac")) add("C400$mediaMid.m4a")
                if (hasSize(file, "size_320mp3", "size_320")) add("M800$mediaMid.mp3")
                if (hasSize(file, "size_192ogg")) add("O600$mediaMid.ogg")
                if (hasSize(file, "size_flac")) add("F000$mediaMid.flac")
            }
            if (isEmpty()) add("M500$mediaMid.mp3")
        }.distinct()
        for (filename in candidates) {
            val resolved = requestPurl(mid, filename) ?: continue
            val sip = resolved.second.firstOrNull { it.isNotBlank() } ?: DEFAULT_SIP
            return sip.trimEnd('/') + "/" + resolved.first.trimStart('/')
        }
        throw IOException("QQ_UNAVAILABLE")
    }

    private fun requestPurl(mid: String, filename: String): Pair<String, List<String>>? {
        val payload = JSONObject().apply {
            put(
                "comm",
                JSONObject().apply {
                    put("ct", 24)
                    put("cv", 0)
                    put("format", "json")
                },
            )
            put(
                "req_0",
                JSONObject().apply {
                    put("module", "vkey.GetVkeyServer")
                    put("method", "CgiGetVkey")
                    put(
                        "param",
                        JSONObject().apply {
                            put("guid", "10000")
                            put("songmid", JSONArray().put(mid))
                            put("songtype", JSONArray().put(0))
                            put("filename", JSONArray().put(filename))
                            put("uin", qqUinParam())
                            put("loginflag", 1)
                            put("platform", "20")
                        },
                    )
                },
            )
        }
        val response = runCatching {
            ProviderHttp.postJson("$U_ORIGIN/cgi-bin/musicu.fcg", payload, yqqHeaders())
        }.getOrNull() ?: return null
        val data = response.optJSONObject("req_0")?.optJSONObject("data") ?: return null
        val sip = data.optJSONArray("sip")?.let { array ->
            (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
        }.orEmpty()
        val purl = data.optJSONArray("midurlinfo")?.optJSONObject(0)?.optString("purl").orEmpty()
        return if (purl.isBlank()) null else purl to sip
    }

    /**
     * Returns the QQ track ids needed by LX `tx` scripts. Fetches song detail on demand and
     * returns null when the detail endpoint is unavailable (callers fall back to search metadata).
     */
    fun lxTrack(mid: String): QqLxTrack? {
        val info = runCatching { fetchFileInfo(mid) }.getOrNull() ?: return null
        val track = info.track ?: return null
        val name = track.optString("name").ifBlank { track.optString("title") }
        val singer = track.optJSONArray("singer")?.let { array ->
            (0 until array.length())
                .mapNotNull { array.optJSONObject(it)?.optString("name")?.trim()?.takeIf(String::isNotEmpty) }
                .joinToString(" / ")
        }.orEmpty()
        val album = track.optJSONObject("album")
        return QqLxTrack(
            mediaMid = info.mediaMid,
            albumMid = album?.optString("mid").orEmpty(),
            name = name,
            singer = singer,
            album = album?.optString("name").orEmpty(),
            durationSeconds = track.optLong("interval", 0L).coerceAtLeast(0L),
        )
    }

    private fun fetchFileInfo(mid: String): TrackFileInfo? {
        val now = nowMs()
        fileInfoCache[mid]?.takeIf { now - it.first < FILE_INFO_TTL_MS }?.let { return it.second }
        val payload = JSONObject().apply {
            put(
                "comm",
                JSONObject().apply {
                    put("ct", 24)
                    put("cv", 0)
                    put("format", "json")
                },
            )
            put(
                "songinfo",
                JSONObject().apply {
                    put("module", "music.pf_song_detail_svr")
                    put("method", "get_song_detail_yqq")
                    put(
                        "param",
                        JSONObject().apply {
                            put("song_mid", mid)
                            put("song_type", 0)
                        },
                    )
                },
            )
        }
        val response = ProviderHttp.postJson("$U_ORIGIN/cgi-bin/musicu.fcg", payload, yqqHeaders())
        val track = response.optJSONObject("songinfo")?.optJSONObject("data")?.optJSONObject("track_info")
            ?: return fileInfoCache[mid]?.second
        val file = track.optJSONObject("file") ?: JSONObject()
        val mediaMid = file.optString("media_mid").ifBlank { track.optString("mid").ifBlank { mid } }
        val info = TrackFileInfo(mediaMid, file, track)
        fileInfoCache[mid] = nowMs() to info
        return info
    }

    // ---------------------------------------------------------------------
    // Home / discover feeds (ported from AliveSmusic QqMusicApi / OfficialQqClient)
    // ---------------------------------------------------------------------

    override suspend fun home(): List<ProviderHomeSection> {
        val sections = ArrayList<ProviderHomeSection>()
        if (com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.QQ) != null) {
            val own = runCatching { playlists(0, 20).items }.getOrDefault(emptyList())
            if (own.isNotEmpty()) sections += ProviderHomeSection.Playlists("user_playlists", "我的歌单", "QQ音乐收藏歌单", own)
        }
        runCatching { newSongs() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { tracks ->
            sections += ProviderHomeSection.Tracks("qq_new_songs", "新歌推荐", "QQ音乐新歌首发", tracks)
        }
        runCatching { mostCollectedSongs() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { tracks ->
            sections += ProviderHomeSection.Tracks("qq_million", "百万收藏", "QQ音乐百万收藏热歌", tracks)
        }
        runCatching { recommendedPlaylists() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { playlists ->
            sections += ProviderHomeSection.Playlists("qq_recommend", "推荐歌单", "QQ音乐编辑精选", playlists.take(12))
        }
        runCatching { chartGroups() }.getOrNull()?.firstOrNull()?.let { group ->
            val charts = group.charts.take(4).map { it.playlist }
            if (charts.isNotEmpty()) {
                sections += ProviderHomeSection.Playlists("qq_charts", "排行榜", "巅峰榜 · ${group.name}", charts)
            }
        }
        return sections
    }

    override suspend fun discover(): List<ProviderHomeSection> {
        val sections = ArrayList<ProviderHomeSection>()
        runCatching { chartGroups() }.getOrNull().orEmpty().forEach { group ->
            if (group.charts.isNotEmpty()) {
                sections += ProviderHomeSection.Playlists(
                    stableId = "qq_charts_${group.name}",
                    title = group.name.ifBlank { "排行榜" },
                    subtitle = "QQ音乐排行榜",
                    playlists = group.charts.map { it.playlist },
                )
            }
        }
        runCatching { recommendedPlaylists() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { playlists ->
            sections += ProviderHomeSection.Playlists("qq_recommend", "推荐歌单", "QQ音乐编辑精选", playlists)
        }
        return sections
    }

    override suspend fun playlists(offset: Int, limit: Int): ProviderPage<ProviderPlaylist> {
        val uin = qqUinParam()
        if (uin == "0") return ProviderPage(emptyList())
        val list = ArrayList<ProviderPlaylist>()
        runCatching {
            val json = ProviderHttp.getJson(
                "$C_ORIGIN/rsc/fcgi-bin/fcg_user_created_diss",
                mapOf(
                    "hostuin" to uin, "sin" to offset.coerceAtLeast(0).toString(), "size" to limit.coerceIn(1, 200).toString(),
                    "g_tk" to qqGtkParam().toString(), "format" to "json", "inCharset" to "utf8",
                    "outCharset" to "utf-8", "notice" to "0", "platform" to "yqq.json", "needNewCode" to "0",
                ),
                yqqHeaders(),
            )
            val rows = json.optJSONObject("data")?.optJSONArray("disslist") ?: JSONArray()
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val tid = row.optLong("tid", row.optLong("dissid", 0L)).takeIf { it > 0L } ?: continue
                val cover = row.optString("diss_cover").ifBlank { row.optString("imgurl") }.replace("http://", "https://")
                list += providerPlaylist(
                    provider = MusicProviderId.QQ,
                    stableId = "diss:$tid",
                    title = row.optString("diss_name").ifBlank { row.optString("dissname") }.ifBlank { "QQ歌单" },
                    artworkUrl = cover.ifBlank { null },
                    trackCount = row.optInt("song_cnt", row.optInt("songnum", 0)).takeIf { it > 0 },
                    subtitle = "QQ音乐歌单",
                    artworkHeaders = ARTWORK_HEADERS,
                )
            }
        }
        return ProviderPage(list.distinctBy { it.stableId }, null)
    }

    override suspend fun resolvePlaylist(stableId: String, offset: Int, limit: Int): ProviderPage<MusicTrack> {
        val size = limit.coerceIn(1, 100)
        val start = offset.coerceAtLeast(0)
        return when {
            stableId.startsWith("diss:") ->
                stableId.removePrefix("diss:").toLongOrNull()?.let { playlistSongs(it, start, size) }
                    ?: ProviderPage(emptyList())
            stableId.startsWith("qq_album:") ->
                albumTracks(stableId.removePrefix("qq_album:"), start, size)
            stableId.startsWith("chart:") -> {
                val parts = stableId.removePrefix("chart:").split(":", limit = 2)
                val topId = parts.getOrNull(0)?.toLongOrNull()
                val period = parts.getOrNull(1).orEmpty()
                if (topId != null && period.isNotBlank()) chartSongs(topId, period, start, size) else ProviderPage(emptyList())
            }
            else -> ProviderPage(emptyList())
        }
    }

    /**
     * QQ lyrics by song MID (`GetPlayLyricInfo` with `crypt=0`, which returns plain base64 LRC).
     * Request shape adapted from AliveSmusic QqLyrics.java.
     */
    override suspend fun lyrics(contentUri: String): String? = withContext(Dispatchers.IO) {
        val ref = parseProviderMediaUri(contentUri) as? ProviderMediaRef.Qq ?: return@withContext null
        val payload = JSONObject().apply {
            put(
                "comm",
                JSONObject().apply {
                    put("ct", 11)
                    put("cv", 1003006)
                    put("v", 1003006)
                    put("os_ver", "15")
                    put("phonetype", "24122RKC7C")
                    put("tmeAppID", "qqmusiclight")
                    put("nettype", "NETWORK_WIFI")
                },
            )
            put(
                "req_0",
                JSONObject().apply {
                    put("method", "GetPlayLyricInfo")
                    put("module", "music.musichallSong.PlayLyricInfo")
                    put(
                        "param",
                        JSONObject().apply {
                            put("songMID", ref.id.mid)
                            put("songID", 0)
                            put("songName", "")
                            put("albumName", "")
                            put("singerName", "")
                            put("crypt", 0)
                            put("qrc", 0)
                            put("trans", 0)
                            put("roma", 0)
                            put("cv", 2111)
                            put("ct", 19)
                            put("lrc_t", 0)
                            put("qrc_t", 0)
                            put("roma_t", 0)
                            put("trans_t", 0)
                            put("type", 0)
                            put("interval", 0)
                        },
                    )
                },
            )
        }
        val json = runCatching {
            ProviderHttp.postJson("$U_ORIGIN/cgi-bin/musicu.fcg", payload, lyricHeaders)
        }.getOrNull() ?: return@withContext null
        val data = json.optJSONObject("req_0")?.optJSONObject("data") ?: return@withContext null
        decodeBase64Text(data.optString("lyric"))?.takeIf { it.contains('[') }
    }

    private fun musicu(block: JSONObject): JSONObject {
        val payload = JSONObject().apply {
            put(
                "comm",
                JSONObject().apply {
                    put("ct", 24)
                    put("cv", 0)
                    put("format", "json")
                    put("uin", qqUinParam())
                    put("g_tk", 5381)
                    put("g_tk_new_20200303", 5381)
                },
            )
            put("req_0", block)
        }
        val json = ProviderHttp.postJson("$U_ORIGIN/cgi-bin/musicu.fcg", payload, yqqHeaders())
        val code = json.optInt("code", 0)
        if (code != 0) throw IOException("QQ_API_$code")
        val result = json.optJSONObject("req_0") ?: throw IOException("INVALID_RESPONSE")
        val resultCode = result.optInt("code", 0)
        if (resultCode != 0) throw IOException("QQ_API_$resultCode")
        return result.optJSONObject("data") ?: JSONObject()
    }

    private fun catalogRequest(module: String, method: String, params: JSONObject = JSONObject()): JSONObject =
        musicu(JSONObject().put("module", module).put("method", method).put("param", params))

    private fun chartGroups(): List<QqChartGroup> {
        val data = catalogRequest("musicToplist.ToplistInfoServer", "GetAll")
        return parseQqChartGroups(data)
    }

    private fun chartSongs(topId: Long, period: String, offset: Int, size: Int): ProviderPage<MusicTrack> {
        val data = catalogRequest(
            "musicToplist.ToplistInfoServer",
            "GetDetail",
            JSONObject().apply {
                put("topId", topId)
                put("period", period)
                put("offset", offset)
                put("num", size)
            },
        )
        val rows = data.optJSONArray("songInfoList") ?: data.optJSONArray("list")
            ?: throw IOException("INVALID_RESPONSE")
        val total = data.optJSONObject("data")?.optInt("totalNum") ?: data.optInt("total")
        return trackPage(rows, offset, size, total)
    }

    private fun newSongs(): List<MusicTrack> {
        val data = catalogRequest("newsong.NewSongServer", "get_new_song_info", JSONObject().put("type", 5))
        val rows = data.optJSONArray("songlist") ?: data.optJSONArray("list")
            ?: throw IOException("INVALID_RESPONSE")
        return parseSongs(rows).distinctBy { it.contentUri }
    }

    private fun mostCollectedSongs(): List<MusicTrack> {
        val result = catalogRequest(
            "music.playlist.PlaylistSquare",
            "GetRecommendFeed",
            JSONObject().apply {
                put("From", 0)
                put("Size", 100)
            },
        )
        val best = result.optJSONArray("List").objects()
            .mapNotNull { it.optJSONObject("Playlist")?.optJSONObject("basic") }
            .filter { it.optLong("tid") > 0L && it.optLong("fav_cnt") > 0L && it.optString("title").isNotBlank() }
            .maxByOrNull { it.optLong("fav_cnt") }
            ?: return emptyList()
        return runCatching { playlistSongs(best.optLong("tid"), 0, 30).items }.getOrDefault(emptyList())
    }

    private fun recommendedPlaylists(): List<ProviderPlaylist> {
        val json = ProviderHttp.getJson(
            "$C_ORIGIN/splcloud/fcgi-bin/fcg_get_diss_by_tag.fcg",
            mapOf(
                "picmid" to "1",
                "rnd" to nowMs().toString(),
                "g_tk" to "5381",
                "loginUin" to "0",
                "hostUin" to "0",
                "format" to "json",
                "inCharset" to "utf8",
                "outCharset" to "utf-8",
                "notice" to "0",
                "platform" to "yqq.json",
                "needNewCode" to "0",
                "categoryId" to "10000000",
                "sortId" to "5",
                "sin" to "0",
                "ein" to "29",
            ),
            yqqHeaders(),
        )
        return parseQqRecommendedPlaylists(json)
    }

    private fun playlistSongs(id: Long, offset: Int, limit: Int): ProviderPage<MusicTrack> {
        val size = limit.coerceIn(1, 100)
        val modern = runCatching {
            catalogRequest(
                "music.srfDissInfo.aiDissInfo",
                "uniform_get_Dissinfo",
                JSONObject().apply {
                    put("disstid", id)
                    put("login_uin", 0)
                    put("tag", 1)
                    put("userinfo", 1)
                    put("song_begin", offset)
                    put("song_num", size)
                },
            )
        }.getOrNull()?.takeIf { data ->
            val rows = data.optJSONArray("songlist")
            data.optInt("code") == 0 && rows != null && (offset > 0 || rows.length() > 0)
        }
        val data = modern ?: run {
            val json = ProviderHttp.getJson(
                "$C_ORIGIN/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg",
                mapOf(
                    "type" to "1",
                    "json" to "1",
                    "utf8" to "1",
                    "onlysong" to "0",
                    "new_format" to "1",
                    "disstid" to id.toString(),
                    "song_begin" to offset.toString(),
                    "song_num" to size.toString(),
                    "format" to "json",
                    "inCharset" to "utf8",
                    "outCharset" to "utf-8",
                    "platform" to "yqq.json",
                    "needNewCode" to "0",
                ),
                yqqHeaders(),
            )
            val code = json.optInt("code")
            if (code != 0) throw IOException("QQ_API_$code")
            json.optJSONArray("cdlist")?.optJSONObject(0) ?: throw IOException("INVALID_RESPONSE")
        }
        val rows = data.optJSONArray("songlist") ?: throw IOException("INVALID_RESPONSE")
        val directoryCount = data.optJSONObject("dirinfo")?.optInt("songnum", -1) ?: data.optInt("songnum", -1)
        val total = data.optInt("total_song_num", directoryCount).takeIf { it >= 0 }
        val nextOffset = offset + rows.length()
        val hasMore = rows.length() > 0 && (data.optInt("hasmore") == 1 || (total != null && nextOffset < total))
        return ProviderPage(parseSongs(rows).distinctBy { it.contentUri }, if (hasMore) nextOffset else null)
    }

    private fun trackPage(rows: JSONArray, offset: Int, size: Int, total: Int): ProviderPage<MusicTrack> {
        val next = offset + rows.length()
        val hasMore = rows.length() > 0 && if (total > 0) next < total else rows.length() >= size
        return ProviderPage(parseSongs(rows), if (hasMore) next else null)
    }

    private fun parseSongs(array: JSONArray): List<MusicTrack> = array.objects().mapNotNull { raw ->
        val o = raw.optJSONObject("songInfo") ?: raw.optJSONObject("musicData") ?: raw
        val mid = o.optString("songmid").ifBlank { o.optString("mid") }
        if (!MID.matches(mid)) return@mapNotNull null
        val title = stripTranslatedTitleSuffix(
            listOf("songorig", "name", "title", "songname")
                .firstNotNullOfOrNull { key -> o.optString(key).takeIf { it.isNotBlank() } }.orEmpty(),
        ).let(ProviderHttp::htmlDecode).trim()
        if (title.isBlank()) return@mapNotNull null
        val singers = o.optJSONArray("singer").objects().mapNotNull { singer ->
            singer.optString("name").trim().takeIf { it.isNotEmpty() }
        }
        val albumInfo = o.optJSONObject("album")
        val albumMid = o.optString("albummid").ifBlank { albumInfo?.optString("mid").orEmpty() }
        val album = o.optString("albumname").ifBlank { albumInfo?.optString("name").orEmpty() }
            .let(ProviderHttp::htmlDecode).trim().ifBlank { null }
        val seconds = o.optLong("interval", 0L).coerceAtLeast(0L)
        val artwork = albumMid.takeIf { it.isNotBlank() }
            ?.let { "https://y.qq.com/music/photo_new/T002R500x500M000$it.jpg" }
        val mediaMid = o.optString("media_mid").ifBlank { o.optString("strMediaMid") }
            .ifBlank { o.optJSONObject("file")?.optString("media_mid").orEmpty() }
        if (mediaMid.isNotBlank()) {
            val file = o.optJSONObject("file") ?: fileSizesFromSearchRow(o)
            rememberFileInfo(mid, TrackFileInfo(mediaMid, file))
        }
        rememberCatalogIds(mid, albumMid, o.optJSONArray("singer"))
        providerTrack(
            contentUri = ProviderMediaRef.Qq(QqTrackId(mid)).uri,
            title = title,
            artist = singers.joinToString(" / ").ifBlank { null },
            album = album,
            durationMs = seconds * 1000L,
            artworkUrl = artwork,
            artworkHeaders = ARTWORK_HEADERS,
        )
    }

    /** Returns (albumMid, singerMid, albumName) recorded for a track mid when available. */
    fun catalogIdsFor(mid: String): Pair<String, String>? = catalogIds[mid]?.let { it.first to it.second }

    private fun rememberCatalogIds(mid: String, albumMid: String, singers: JSONArray?) {
        if (catalogIds.size > 2000) catalogIds.clear()
        val singerMid = (0 until (singers?.length() ?: 0))
            .asSequence()
            .mapNotNull { singers?.optJSONObject(it) }
            .map { it.optString("mid").trim() }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
        catalogIds[mid] = Pair(albumMid.trim(), singerMid)
    }

    suspend fun albumInfo(albumMid: String): Triple<String, String, String>? = withContext(Dispatchers.IO) {
        if (albumMid.isBlank()) return@withContext null
        runCatching {
            val data = catalogRequest(
                "music.musichallAlbum.AlbumInfoServer", "GetAlbumDetail",
                JSONObject().put("albumMId", albumMid),
            )
            val basic = data.optJSONObject("basicInfo") ?: return@runCatching null
            val name = basic.optString("albumName").ifBlank { basic.optString("name") }.let(ProviderHttp::htmlDecode)
            val pmid = basic.optString("pmid").ifBlank { albumMid }
            val singer = data.optJSONArray("singer")?.optJSONObject(0)?.optString("name").orEmpty()
            Triple(name, pmid, singer)
        }.getOrNull()
    }

    suspend fun albumTracks(albumMid: String, offset: Int = 0, limit: Int = 50): ProviderPage<MusicTrack> = withContext(Dispatchers.IO) {
        if (albumMid.isBlank()) return@withContext ProviderPage(emptyList())
        runCatching {
            val data = catalogRequest(
                "music.musichallAlbum.AlbumSongList", "GetAlbumSongList",
                JSONObject().put("albumMid", albumMid).put("begin", offset.coerceAtLeast(0))
                    .put("num", limit.coerceIn(1, 100)).put("order", 2),
            )
            val rows = data.optJSONArray("songList") ?: JSONArray()
            val items = parseSongs(rows)
            val total = data.optInt("totalNum", items.size + offset)
            val next = offset + items.size
            ProviderPage(items, if (items.isNotEmpty() && next < total) next else null)
        }.getOrDefault(ProviderPage(emptyList()))
    }

    suspend fun singerName(singerMid: String): String = withContext(Dispatchers.IO) {
        runCatching {
            val data = catalogRequest(
                "music.web_singer_info_svr", "get_singer_detail_info",
                JSONObject().put("singermid", singerMid).put("sort", 5).put("sin", 0).put("num", 1),
            )
            data.optJSONObject("singer_info")?.optString("name").orEmpty()
        }.getOrDefault("")
    }

    suspend fun singerTracks(singerMid: String, offset: Int = 0, limit: Int = 50): ProviderPage<MusicTrack> = withContext(Dispatchers.IO) {
        if (singerMid.isBlank()) return@withContext ProviderPage(emptyList())
        runCatching {
            val data = catalogRequest(
                "music.web_singer_info_svr", "get_singer_detail_info",
                JSONObject().put("singermid", singerMid).put("sort", 5)
                    .put("sin", offset.coerceAtLeast(0)).put("num", limit.coerceIn(1, 100)),
            )
            val rows = data.optJSONArray("songlist") ?: JSONArray()
            val items = parseSongs(rows)
            val total = data.optInt("total_song", offset + items.size)
            val next = offset + items.size
            ProviderPage(items, if (items.isNotEmpty() && next < total) next else null)
        }.getOrDefault(ProviderPage(emptyList()))
    }

    private fun rememberFileInfo(mid: String, info: TrackFileInfo) {
        fileInfoCache[mid] = nowMs() to info
    }

    private fun fileSizesFromSearchRow(row: JSONObject): JSONObject = JSONObject().apply {
        row.optLong("size128", 0L).takeIf { it > 0L }?.let { put("size_128mp3", it) }
        row.optLong("size320", 0L).takeIf { it > 0L }?.let { put("size_320mp3", it) }
        row.optLong("sizeflac", 0L).takeIf { it > 0L }?.let { put("size_flac", it) }
        row.optLong("sizeogg", 0L).takeIf { it > 0L }?.let { put("size_192ogg", it) }
    }

    private fun hasSize(file: JSONObject?, vararg keys: String): Boolean {
        if (file == null || keys.none { file.has(it) }) return true
        return keys.any { file.optLong(it, 0L) > 0L }
    }

    private fun singers(row: JSONObject): List<String> {
        val array = row.optJSONArray("singer") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    private fun qqSessionMap(): Map<String, String> =
        com.milu.music.providers.account.ProviderLogin.qqSessionCookies(
            com.milu.music.providers.account.ProviderAccounts.cookie(MusicProviderId.QQ),
        )

    private fun qqUinParam(): String =
        com.milu.music.providers.account.ProviderLogin.qqUin(qqSessionMap()).ifBlank { "0" }

    private fun qqGtkParam(): Long {
        val m = qqSessionMap()
        val key = listOf("qqmusic_key", "qm_keyst", "skey").firstNotNullOfOrNull { m[it]?.takeIf { v -> v.isNotBlank() } }.orEmpty()
        var h = 5381L
        for (ch in key) h += (h shl 5) + ch.code
        return h and 0x7fffffffL
    }

    private val lyricHeaders: Map<String, String>
        get() = yqqHeaders() + ("User-Agent" to "okhttp/3.14.9")

    private fun yqqHeaders(): Map<String, String> = buildMap {
        put("User-Agent", ProviderHttp.USER_AGENT)
        put("Referer", "https://y.qq.com/")
        put("Origin", "https://y.qq.com")
        val cookie = com.milu.music.providers.account.ProviderAccounts.cookie(MusicProviderId.QQ)
        if (cookie.isNotBlank()) put("Cookie", cookie)
    }

    private companion object {
        const val U_ORIGIN = "https://u.y.qq.com"
        const val C_ORIGIN = "https://c.y.qq.com"
        const val DEFAULT_SIP = "https://isure.stream.qqmusic.qq.com/"
        const val FILE_INFO_TTL_MS = 30 * 60 * 1000L
        val MID = Regex("[A-Za-z0-9_-]{1,128}")
        val ARTWORK_HEADERS = mapOf("User-Agent" to ProviderHttp.USER_AGENT, "Referer" to "https://y.qq.com/")
        
    }
}

/** QQ chart group (巅峰榜 / 地区榜 / 特色榜 / 全球榜) with its playable charts. */
internal data class QqChart(
    val playlist: ProviderPlaylist,
    val period: String,
    val updateTips: String,
    val previews: List<Pair<String, String>>,
)

internal data class QqChartGroup(val name: String, val charts: List<QqChart>)

private val QQ_FEED_ARTWORK_HEADERS = mapOf(
    "User-Agent" to ProviderHttp.USER_AGENT,
    "Referer" to "https://y.qq.com/",
)

private fun qqHttpsUrl(raw: String): String {
    val trimmed = raw.trim()
    return if (trimmed.startsWith("http://")) "https://" + trimmed.removePrefix("http://") else trimmed
}

/** Parses `musicToplist.ToplistInfoServer/GetAll` data into grouped charts. */
internal fun parseQqChartGroups(data: JSONObject): List<QqChartGroup> {
    val groups = data.optJSONArray("group") ?: data.optJSONArray("data") ?: return emptyList()
    return groups.objects().mapNotNull { group ->
        val charts = (group.optJSONArray("toplist") ?: group.optJSONArray("list")).objects().mapNotNull { chart ->
            val id = chart.optLong("topId", chart.optLong("value"))
            val name = chart.optString("title", chart.optString("label"))
            val period = chart.optString("period")
            if (id <= 0L || name.isBlank() || period.isBlank()) return@mapNotNull null
            val artwork = chart.firstString("headPicUrl", "picUrl").let(::qqHttpsUrl)
            val previews = chart.optJSONArray("song").objects().take(3).mapNotNull { track ->
                val title = track.optString("title")
                title.takeIf { it.isNotBlank() }?.let { it to track.optString("singerName") }
            }
            val updateTips = chart.firstString("updateTips")
            QqChart(
                playlist = providerPlaylist(
                    provider = MusicProviderId.QQ,
                    stableId = "chart:$id:$period",
                    title = name,
                    artworkUrl = artwork,
                    trackCount = chart.optInt("totalNum", 0),
                    subtitle = updateTips,
                    artworkHeaders = QQ_FEED_ARTWORK_HEADERS,
                ),
                period = period,
                updateTips = updateTips,
                previews = previews,
            )
        }.distinctBy { it.playlist.stableId }
        if (charts.isEmpty()) null else QqChartGroup(group.optString("groupName", group.optString("title")), charts)
    }
}

/** Parses `fcg_get_diss_by_tag.fcg` recommended playlists. */
internal fun parseQqRecommendedPlaylists(json: JSONObject): List<ProviderPlaylist> {
    if (json.optInt("code", 0) != 0) return emptyList()
    val list = json.optJSONObject("data")?.optJSONArray("list") ?: return emptyList()
    return list.objects().mapNotNull { o ->
        val id = o.optLong("dissid", o.optLong("tid"))
        val name = o.firstString("dissname", "diss_name")
        if (id <= 0L || name.isBlank()) return@mapNotNull null
        providerPlaylist(
            provider = MusicProviderId.QQ,
            stableId = "diss:$id",
            title = name,
            artworkUrl = o.firstString("imgurl", "diss_cover").let(::qqHttpsUrl),
            trackCount = o.optInt("songnum", o.optInt("song_cnt", 0)),
            subtitle = "QQ音乐歌单",
            artworkHeaders = QQ_FEED_ARTWORK_HEADERS,
        )
    }.distinctBy { it.stableId }
}
