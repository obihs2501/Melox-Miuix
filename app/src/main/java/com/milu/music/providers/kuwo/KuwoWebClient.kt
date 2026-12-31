// SPDX-License-Identifier: AGPL-3.0-or-later
// Kuwo search, chart, playlist and antiserver request shapes adapted from AliveSmusic's ExtraMusicApi.kt:
// https://github.com/1989930042-pixel/AliveSmusic
package com.milu.music.providers.kuwo

import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProvider
import com.milu.music.providers.MusicProviderCapabilities
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.ProviderHomeSection
import com.milu.music.providers.ProviderPage
import com.milu.music.providers.ProviderPlaylist
import com.milu.music.providers.buildLrc
import com.milu.music.providers.firstString
import com.milu.music.providers.objects
import com.milu.music.providers.pickOriginalTitle
import com.milu.music.providers.playback.LenientJson
import com.milu.music.providers.playback.ProviderHttp
import com.milu.music.providers.playback.ProviderMediaRef
import com.milu.music.providers.playback.normalizeProviderImageUrl
import com.milu.music.providers.playback.parseProviderMediaUri
import com.milu.music.providers.playback.providerPlaylist
import com.milu.music.providers.playback.providerTrack
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Kuwo web client: legacy `search.kuwo.cn/r.s` search, charts (`kbangserver.kuwo.cn`),
 * editorial/hot playlists (`wapi.kuwo.cn`) and `antiserver.kuwo.cn` URL conversion.
 * Tracks without a convertible stream are reported as unavailable.
 */
class KuwoWebClient : MusicProvider {
    override val id: MusicProviderId = MusicProviderId.KUWO
    override val displayName: String = "酷我音乐"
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
        val q = query.trim()
        if (q.isEmpty()) return ProviderPage(emptyList())
        val safeLimit = limit.coerceIn(1, 50)
        val page = offset.coerceAtLeast(0) / safeLimit + 1
        val text = ProviderHttp.getText(
            ProviderHttp.buildUrl(
                "$SEARCH_BASE/r.s",
                mapOf(
                    "all" to q,
                    "ft" to "music",
                    "itemset" to "web_2013",
                    "client" to "kt",
                    "pn" to page.toString(),
                    "rn" to safeLimit.toString(),
                    "rformat" to "json",
                    "encoding" to "utf8",
                ),
            ),
            headers = mapOf(
                "User-Agent" to ProviderHttp.USER_AGENT,
                "Referer" to "https://www.kuwo.cn/",
            ),
        )
        val json = LenientJson.parseObject(text)
        val rows = json.optJSONArray("abslist") ?: JSONArray()
        val tracks = rows.objects().mapNotNull(::parseKuwoTrack)
        val total = json.optString("TOTAL").toIntOrNull() ?: json.optInt("TOTAL", 0)
        val hasMore = rows.length() >= safeLimit && (total <= 0 || page * safeLimit < total)
        return ProviderPage(tracks, if (hasMore) offset.coerceAtLeast(0) + safeLimit else null)
    }

    /** Playlist keyword search (`search.kuwo.cn/r.s?ft=playlist`). */
    suspend fun searchPlaylists(query: String, offset: Int, limit: Int): ProviderPage<com.milu.music.providers.ProviderPlaylist> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext ProviderPage(emptyList())
            val safeLimit = limit.coerceIn(1, 50)
            val page = offset.coerceAtLeast(0) / safeLimit + 1
            val json = kuwoSearchJson(q, "playlist", page, safeLimit) ?: return@withContext ProviderPage(emptyList())
            val rows = json.optJSONArray("abslist") ?: JSONArray()
            val items = ArrayList<com.milu.music.providers.ProviderPlaylist>()
            rows.objects().forEach { row ->
                val id = row.firstString("playlistid", "DC_TARGETID").trim()
                val name = ProviderHttp.htmlDecode(row.firstString("name"))
                if (id.isBlank() || name.isBlank()) return@forEach
                items += com.milu.music.providers.playback.providerPlaylist(
                    provider = MusicProviderId.KUWO,
                    stableId = "kuwo_pl:$id",
                    title = name,
                    artworkUrl = normalizeKuwoImage(row.firstString("pic", "hts_pic", "img")),
                    trackCount = row.firstString("songnum").toIntOrNull(),
                    subtitle = row.optString("nickname").ifBlank { null },
                    artworkHeaders = KUWO_ARTWORK_HEADERS,
                )
            }
            val total = json.optString("TOTAL").toIntOrNull() ?: 0
            val next = offset.coerceAtLeast(0) + safeLimit
            ProviderPage(items.distinctBy { it.stableId }, if (items.isNotEmpty() && (total <= 0 || next < total)) next else null)
        }

    /** Singer keyword search (`search.kuwo.cn/r.s?ft=artist`). */
    suspend fun searchSingers(query: String, offset: Int, limit: Int): ProviderPage<com.milu.music.providers.ProviderArtist> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext ProviderPage(emptyList())
            val safeLimit = limit.coerceIn(1, 50)
            val page = offset.coerceAtLeast(0) / safeLimit + 1
            val json = kuwoSearchJson(q, "artist", page, safeLimit) ?: return@withContext ProviderPage(emptyList())
            val rows = json.optJSONArray("abslist") ?: JSONArray()
            val items = ArrayList<com.milu.music.providers.ProviderArtist>()
            rows.objects().forEach { row ->
                val id = row.firstString("ARTISTID", "DC_TARGETID").trim()
                val name = ProviderHttp.htmlDecode(row.firstString("ARTIST", "name"))
                if (id.isBlank() || name.isBlank()) return@forEach
                val pic = normalizeKuwoImage(row.firstString("hts_PICPATH", "PICPATH", "artistpic").ifBlank { "" })
                items += com.milu.music.providers.ProviderArtist(
                    provider = MusicProviderId.KUWO,
                    stableId = id,
                    name = name,
                    avatarUrl = pic.takeIf { it.isNotBlank() },
                    description = row.firstString("SONGNUM").toIntOrNull()?.let { "$it 首歌曲" },
                )
            }
            val total = json.optString("TOTAL").toIntOrNull() ?: 0
            val next = offset.coerceAtLeast(0) + safeLimit
            ProviderPage(items.distinctBy { it.stableId }, if (items.isNotEmpty() && (total <= 0 || next < total)) next else null)
        }

    private fun kuwoSearchJson(q: String, ft: String, page: Int, rn: Int): JSONObject? {
        val url = ProviderHttp.buildUrl(
            "$SEARCH_BASE/r.s",
            mapOf(
                "all" to q, "ft" to ft, "itemset" to "web_2013", "client" to "kt",
                "pn" to page.toString(), "rn" to rn.toString(), "rformat" to "json", "encoding" to "utf8",
            ),
        )
        val text = ProviderHttp.getText(url, headers = mapOf("User-Agent" to ProviderHttp.USER_AGENT, "Referer" to "https://www.kuwo.cn/"))
        return runCatching { LenientJson.parseObject(text) }.getOrNull()
    }

    private fun kuwoArtistTracks(artistId: String, offset: Int, size: Int): ProviderPage<MusicTrack> {
        val url = "https://wapi.kuwo.cn/api/www/artist/artistMusic?artistid=$artistId&pn=${offset / size + 1}&rn=$size&httpsStatus=1"
        val json = runCatching { LenientJson.parseObject(kuwoText(url)) }.getOrNull() ?: return ProviderPage(emptyList())
        val data = json.optJSONObject("data") ?: return ProviderPage(emptyList())
        val rows = data.optJSONArray("list") ?: return ProviderPage(emptyList())
        val tracks = ArrayList<MusicTrack>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            // artistMusic rows use `rid` (numeric) + `name`/`artist`/`duration` (seconds).
            val normalized = JSONObject(row.toString())
            val rawRid = row.optString("musicId").ifBlank { row.optString("rid") }.removePrefix("MUSIC_")
            normalized.put("MUSICRID", "MUSIC_$rawRid")
            parseKuwoTrack(normalized)?.let { tracks += it }
        }
        val total = data.optInt("total", 0)
        val next = offset + rows.length()
        return ProviderPage(tracks.distinctBy { it.contentUri }, if (tracks.isNotEmpty() && (total <= 0 || next < total)) next else null)
    }

    override suspend fun home(): List<ProviderHomeSection> {
        val songSections = KUWO_CHARTS.take(3).mapNotNull { (id, title) ->
            runCatching {
                val page = kuwoChartPage(id, 0, HOME_CHART_SIZE)
                if (page.items.isEmpty()) null
                else ProviderHomeSection.Tracks("chart:$id", title, "酷我榜单", page.items)
            }.getOrNull()
        }
        val shelves = kuwoEditorialLists().ifEmpty { kuwoHotShelves() }
        return buildList {
            addAll(songSections)
            if (shelves.isNotEmpty()) {
                add(ProviderHomeSection.Playlists("kuwo_editorial", "每日推荐歌单", "酷我编辑精选", shelves))
            }
        }
    }

    override suspend fun discover(): List<ProviderHomeSection> {
        val charts = KUWO_CHARTS.map { (id, title) ->
            providerPlaylist(
                provider = MusicProviderId.KUWO,
                stableId = "chart:$id",
                title = title,
                trackCount = HOME_CHART_SIZE,
                subtitle = "酷我榜单",
                artworkHeaders = ARTWORK_HEADERS,
            )
        }
        val shelves = (kuwoEditorialLists() + kuwoHotShelves()).distinctBy { it.stableId }
        return buildList {
            add(ProviderHomeSection.Playlists("kuwo_charts", "排行榜", "酷我热歌、新歌与飙升榜", charts))
            if (shelves.isNotEmpty()) {
                add(ProviderHomeSection.Playlists("kuwo_shelves", "推荐歌单", "酷我编辑精选与热门分类", shelves))
            }
        }
    }

    override suspend fun resolvePlaylist(stableId: String, offset: Int, limit: Int): ProviderPage<MusicTrack> {
        val size = limit.coerceIn(1, 100)
        val start = offset.coerceAtLeast(0)
        return when {
            stableId.startsWith("chart:") -> {
                val id = stableId.removePrefix("chart:")
                if (KUWO_CHARTS.none { it.first == id }) ProviderPage(emptyList()) else kuwoChartPage(id, start, size)
            }
            stableId.startsWith("kuwo_user:") -> {
                val id = stableId.removePrefix("kuwo_user:")
                kuwoUserPlaylistTracks(id, start, size)
            }
            stableId.startsWith("kuwo_pl:") -> {
                val id = stableId.removePrefix("kuwo_pl:")
                if (!RID.matches(id)) ProviderPage(emptyList()) else kuwoEditorialPage(id, start, size)
            }
            stableId.startsWith("artist:") ->
                kuwoArtistTracks(stableId.removePrefix("artist:"), start, size)
            stableId.startsWith("pl:") -> {
                val id = stableId.removePrefix("pl:")
                if (!RID.matches(id)) ProviderPage(emptyList()) else kuwoEditorialPage(id, start, size)
            }
            else -> ProviderPage(emptyList())
        }
    }

    private val kuwoPlaylistSigs = java.util.concurrent.ConcurrentHashMap<String, String>()

    override suspend fun playlists(offset: Int, limit: Int): ProviderPage<ProviderPlaylist> {
        val session = com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.KUWO)
            ?: return ProviderPage(emptyList())
        val uid = session.userId
        val sid = session.cookie.substringAfter("sid=", "").substringBefore(';')
        if (uid.isBlank() || sid.isBlank()) return ProviderPage(emptyList())
        val url = kuwoCloudUrl(uid, sid, "pl3_getuserlists")
        val json = parseLenientKuwoJson(
            ProviderHttp.getText(url, headers = mapOf("User-Agent" to "kwmusic/9.6.0.0")),
        ) ?: return ProviderPage(emptyList())
        val rows = json.optJSONObject("data")?.optJSONArray("plist") ?: json.optJSONArray("plist")
            ?: return ProviderPage(emptyList())
        val list = (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val id = row.optString("id").ifBlank { row.optString("pid") }.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            kuwoPlaylistSigs[id] = row.optString("sig").ifBlank { row.optString("sign") }
            val title = listOf("title", "name", "dissname", "specialname")
                .firstNotNullOfOrNull { row.optString(it).takeIf { s -> s.isNotBlank() } } ?: "酷我歌单"
            providerPlaylist(
                provider = MusicProviderId.KUWO,
                stableId = "kuwo_user:$id",
                title = title,
                artworkUrl = normalizeProviderImageUrl(listOf("pic", "img", "cover").map { row.optString(it) }.firstOrNull { it.isNotBlank() }.orEmpty()),
                trackCount = row.optString("musicnum").toIntOrNull(),
                subtitle = if (row.optString("type").equals("MYFAVORITE", true)) "我喜欢" else "酷我歌单",
                artworkHeaders = ARTWORK_HEADERS,
            )
        }
        return ProviderPage(list, null)
    }

    private suspend fun kuwoUserPlaylistTracks(id: String, start: Int, size: Int): ProviderPage<MusicTrack> {
        val session = com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.KUWO)
            ?: return ProviderPage(emptyList())
        val uid = session.userId
        val sid = session.cookie.substringAfter("sid=", "").substringBefore(';')
        if (uid.isBlank() || sid.isBlank() || !RID.matches(id)) return ProviderPage(emptyList())
        val sig = kuwoPlaylistSigs[id] ?: run { runCatching { playlists(0, 50) }; kuwoPlaylistSigs[id].orEmpty() }
        val url = kuwoCloudUrl(uid, sid, "pl3_getlist&pid=$id&sig=$sig&pn=")
        val json = parseLenientKuwoJson(
            ProviderHttp.getText(url, headers = mapOf("User-Agent" to "kwmusic/9.6.0.0")),
        ) ?: return ProviderPage(emptyList())
        val rows = json.optJSONObject("info")?.optJSONArray("musiclist")
            ?: json.optJSONObject("data")?.optJSONObject("info")?.optJSONArray("musiclist")
            ?: json.optJSONObject("data")?.optJSONArray("musiclist")
            ?: json.optJSONArray("musiclist") ?: JSONArray()
        val tracks = (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val rid = (row.optString("id").ifBlank { row.optString("musicrid") }).removePrefix("MUSIC_")
                .takeIf { RID.matches(it) } ?: return@mapNotNull null
            providerTrack(
                contentUri = ProviderMediaRef.Kuwo(KuwoTrackRef(rid)).uri,
                title = row.optString("name").ifBlank { row.optString("title") }.ifBlank { rid },
                artist = row.optString("artist").ifBlank { null },
                album = row.optString("album").ifBlank { null },
                durationMs = row.optLong("duration", 0L) * 1000L,
                artworkUrl = null,
                artworkHeaders = ARTWORK_HEADERS,
            )
        }
        return ProviderPage(tracks.distinctBy { it.contentUri }, if (tracks.size >= size) start + size else null)
    }

    private fun parseLenientKuwoJson(text: String): JSONObject? =
        runCatching { LenientJson.parseObject(text.trim()) }.getOrNull()
            ?: runCatching { JSONObject(text.trim().replace('\'', '"')) }.getOrNull()

    private fun kuwoCloudUrl(uid: String, sid: String, op: String): String {
        val devid = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        return "https://nplserver.kuwo.cn/pl.svc?op=$op&encode=utf-8&plat=pc&corp=kuwo" +
            "&uid=${ProviderHttp.encode(uid)}&sid=${ProviderHttp.encode(sid)}&devid=$devid" +
            "&prod=${ProviderHttp.encode("MUSIC_9.6.0.0_UG1")}&ttime=${System.currentTimeMillis()}&source=%20"
    }

    override suspend fun parseSharedLink(input: String): MusicTrack? {
        val ref = KuwoLinkParser.parse(input) ?: return null
        return providerTrack(
            contentUri = ProviderMediaRef.Kuwo(ref).uri,
            title = ref.id,
            artist = null,
            album = null,
            durationMs = 0L,
        )
    }

    /** Converts a Kuwo rid into a playable URL or throws [IOException]. */
    @Throws(IOException::class)
    fun resolveAudio(rid: String): String {
        val text = ProviderHttp.getText(
            ProviderHttp.buildUrl(
                "$ANTI_BASE/anti.s",
                mapOf(
                    "type" to "convert_url",
                    "rid" to "MUSIC_$rid",
                    "format" to "mp3",
                    "response" to "url",
                ),
            ),
            headers = mapOf(
                "User-Agent" to ProviderHttp.USER_AGENT,
                "Referer" to "https://www.kuwo.cn/",
            ),
        ).trim()
        if (!text.startsWith("http://") && !text.startsWith("https://")) throw IOException("KUWO_UNAVAILABLE")
        return if (text.startsWith("http://")) "https://${text.drop(7)}" else text
    }

    /** Kuwo lyrics via the web open API (`lrclist`), adapted from AliveSmusic ExtraMusicApi.kuwoLyrics. */
    override suspend fun lyrics(contentUri: String): String? = withContext(Dispatchers.IO) {
        val ref = parseProviderMediaUri(contentUri) as? ProviderMediaRef.Kuwo ?: return@withContext null
        val text = runCatching {
            ProviderHttp.getText(
                "https://www.kuwo.cn/openapi/v1/www/lyric/getlyric?musicId=${ref.id.id}&httpsStatus=1",
                headers = mapOf("User-Agent" to "Mozilla/5.0", "Referer" to "https://www.kuwo.cn/"),
            )
        }.getOrNull() ?: return@withContext null
        val rows = runCatching { JSONObject(text) }.getOrNull()
            ?.optJSONObject("data")?.optJSONArray("lrclist") ?: return@withContext null
        val lines = ArrayList<Pair<Long, String>>(rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val time = row.optString("time").toDoubleOrNull() ?: row.optDouble("time", -1.0)
            val lyric = row.optString("lineLyric").trim()
            if (time >= 0.0 && time.isFinite() && lyric.isNotEmpty()) {
                lines += (time * 1000.0).toLong().coerceAtLeast(0L) to lyric
            }
        }
        buildLrc(lines)
    }

    private fun kuwoText(url: String): String {
        val session = com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.KUWO)
        return ProviderHttp.getText(
            url,
            headers = mapOf("User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64)") +
                if (session != null && session.cookie.isNotBlank()) mapOf("Cookie" to session.cookie) else emptyMap(),
        )
    }

    private fun kuwoChartPage(id: String, offset: Int, size: Int): ProviderPage<MusicTrack> {
        val url = "https://kbangserver.kuwo.cn/ksong.s?from=pc&fmt=json&pn=${offset / size}&rn=$size&type=bang&data=content&id=$id"
        val json = runCatching { LenientJson.parseObject(kuwoText(url)) }.getOrNull() ?: return ProviderPage(emptyList())
        val rows = json.optJSONArray("musiclist") ?: json.optJSONArray("musicList")
            ?: return ProviderPage(emptyList())
        val tracks = rows.objects().mapNotNull(::parseKuwoTrack).distinctBy { it.contentUri }
        val total = json.optInt("num", json.optInt("total", 0)).takeIf { it > 0 }
        val next = offset + size
        val hasMore = tracks.isNotEmpty() && (total?.let { next < it } ?: (rows.length() >= size))
        return ProviderPage(tracks, if (hasMore) next else null)
    }

    private fun kuwoEditorialPage(id: String, offset: Int, size: Int): ProviderPage<MusicTrack> {
        val url = "https://wapi.kuwo.cn/api/www/playlist/playListInfo?pid=$id&pn=${offset / size + 1}&rn=$size"
        val json = runCatching { LenientJson.parseObject(kuwoText(url)) }.getOrNull() ?: return ProviderPage(emptyList())
        val data = json.optJSONObject("data") ?: return ProviderPage(emptyList())
        val rows = data.optJSONArray("musiclist") ?: data.optJSONArray("musicList")
            ?: return ProviderPage(emptyList())
        val tracks = rows.objects().mapNotNull(::parseKuwoTrack).distinctBy { it.contentUri }
        val total = data.optInt("total", data.optInt("songnum", 0)).takeIf { it > 0 }
        val next = offset + size
        val hasMore = tracks.isNotEmpty() && (total?.let { next < it } ?: (rows.length() >= size))
        return ProviderPage(tracks, if (hasMore) next else null)
    }

    private fun kuwoEditorialLists(): List<ProviderPlaylist> = runCatching {
        val json = LenientJson.parseObject(
            kuwoText("https://wapi.kuwo.cn/api/www/rcm/index/playlist?id=rec&pn=1&rn=18&httpsStatus=1"),
        )
        val rows = json.optJSONObject("data")?.optJSONArray("list") ?: return emptyList()
        kuwoDecodeShelves(rows)
    }.getOrDefault(emptyList())

    private fun kuwoHotShelves(): List<ProviderPlaylist> = runCatching {
        val json = LenientJson.parseObject(
            kuwoText("https://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList?pn=0&rn=18&order=hot"),
        )
        val rows = json.optJSONObject("data")?.optJSONArray("data") ?: return emptyList()
        kuwoDecodeShelves(rows)
    }.getOrDefault(emptyList())

    private fun kuwoDecodeShelves(rows: JSONArray): List<ProviderPlaylist> = rows.objects().mapNotNull { row ->
        val pid = row.firstString("id").takeIf { RID.matches(it) && it.any { c -> c != '0' } }
            ?: return@mapNotNull null
        val title = row.firstString("name").ifBlank { "酷我歌单" }
        val count = listOf("total", "songnum", "musicnum", "count")
            .firstNotNullOfOrNull { key -> row.optInt(key, 0).takeIf { it > 0 } } ?: 0
        val artwork = normalizeKuwoImage(
            listOf("img500", "img", "img300", "pic").firstNotNullOfOrNull { key ->
                row.optString(key).takeIf { it.isNotBlank() }
            }.orEmpty(),
        )
        providerPlaylist(
            provider = MusicProviderId.KUWO,
            stableId = "pl:$pid",
            title = title,
            artworkUrl = artwork,
            trackCount = count,
            subtitle = "酷我歌单",
            artworkHeaders = ARTWORK_HEADERS,
        )
    }.distinctBy { it.stableId }

    private companion object {
        const val SEARCH_BASE = "https://search.kuwo.cn"
        const val ANTI_BASE = "https://antiserver.kuwo.cn"
        const val HOME_CHART_SIZE = 30
        val ARTWORK_HEADERS = mapOf("User-Agent" to ProviderHttp.USER_AGENT, "Referer" to "https://www.kuwo.cn/")
    }
}

private val RID = Regex("[0-9]{1,20}")

private val KUWO_CHARTS = listOf(
    "16" to "酷我热歌榜",
    "17" to "酷我新歌榜",
    "93" to "酷我飙升榜",
    "158" to "短视频热歌榜",
)

/** Maps a Kuwo search, chart or playlist row to a stable track (AliveSmusic `kuwoSong`). */
internal fun parseKuwoTrack(row: JSONObject): MusicTrack? {
    val rid = row.firstString("MUSICRID", "rid").removePrefix("MUSIC_")
        .takeIf { RID.matches(it) && it.any { c -> c != '0' } } ?: return null
    val title = ProviderHttp.htmlDecode(pickOriginalTitle(row)).trim()
    if (title.isBlank()) return null
    val seconds = row.firstString("DURATION", "duration", "song_duration").toLongOrNull() ?: 0L
    val cover = listOf("web_albumpic_short", "album_pic", "albumpic", "albumpic_short", "pic")
        .firstNotNullOfOrNull { key -> normalizeKuwoImage(row.optString(key)).takeIf { it.isNotBlank() } }
        ?: "https://artistpicserver.kuwo.cn/pic.web?corp=kuwo&type=rid_pic&pictype=500&size=500&rid=$rid"
    return providerTrack(
        contentUri = ProviderMediaRef.Kuwo(KuwoTrackRef(rid)).uri,
        title = title,
        artist = ProviderHttp.htmlDecode(row.firstString("ARTIST", "artist")).trim().ifBlank { null },
        album = ProviderHttp.htmlDecode(row.firstString("ALBUM", "album")).trim().ifBlank { null },
        durationMs = if (seconds in 1..86400) seconds * 1000L else 0L,
        artworkUrl = cover,
        artworkHeaders = KUWO_ARTWORK_HEADERS,
    )
}

private val KUWO_ARTWORK_HEADERS = mapOf(
    "User-Agent" to ProviderHttp.USER_AGENT,
    "Referer" to "https://www.kuwo.cn/",
)

/** AliveSmusic `normalizeImage`: expands `{size}`, relative cover paths and kwcdn hosts. */
internal fun normalizeKuwoImage(raw: String): String {
    val value = raw.trim().replace("{size}", "500")
    if (value.isBlank()) return ""
    val absolute = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://") -> "https://" + value.removePrefix("http://")
        value.startsWith("https://") -> value
        value.matches(Regex("[A-Za-z0-9_./-]{4,200}")) ->
            "https://img1.kuwo.cn/star/albumcover/500/" + value.replaceFirst(Regex("^(?:120|150|240|300|500|700)/"), "")
        else -> return ""
    }
    return if (absolute.contains("img1.kwcdn.kuwo.cn")) absolute.replace("img1.kwcdn.kuwo.cn", "img1.kuwo.cn") else absolute
}
