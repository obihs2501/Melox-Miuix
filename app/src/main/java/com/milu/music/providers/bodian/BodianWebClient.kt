// SPDX-License-Identifier: AGPL-3.0-or-later
// Bodian API request shapes adapted from AliveSmusic's ExtraMusicApi.kt:
// https://github.com/1989930042-pixel/AliveSmusic
package com.milu.music.providers.bodian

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
import com.milu.music.providers.pickOriginalTitle
import com.milu.music.providers.playback.ProviderHttp
import com.milu.music.providers.playback.ProviderMediaRef
import com.milu.music.providers.playback.normalizeProviderImageUrl
import com.milu.music.providers.playback.parseProviderMediaUri
import com.milu.music.providers.playback.providerPlaylist
import com.milu.music.providers.playback.providerTrack
import java.io.IOException
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bodian (bd-api.kuwo.cn) web client: anonymous search, home modules, charts/playlists and
 * `play/music/v2/audioUrl` resolution. Paid tracks return a non-200 business code and are
 * reported as unavailable.
 */
class BodianWebClient(
    private val deviceId: String = UUID.randomUUID().toString().replace("-", ""),
) : MusicProvider {
    override val id: MusicProviderId = MusicProviderId.BODIAN
    override val displayName: String = "波点音乐"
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
        val start = offset.coerceAtLeast(0)
        val page = start / safeLimit
        val json = call(
            "search/music/list",
            mapOf(
                "keyword" to q,
                "pn" to page.toString(),
                "rn" to safeLimit.toString(),
                "correct" to "1",
            ),
        )
        val data = json.optJSONObject("data") ?: return ProviderPage(emptyList())
        val rows = data.optJSONArray("resultList") ?: JSONArray()
        val tracks = rows.objects().mapNotNull(::parseBodianTrack)
        val total = data.optInt("total", 0)
        val hasMore = rows.length() >= safeLimit && (total <= 0 || start + safeLimit < total)
        return ProviderPage(tracks, if (hasMore) start + safeLimit else null)
    }

    override suspend fun home(): List<ProviderHomeSection> {
        val sections = ArrayList<ProviderHomeSection>()
        for (module in listOf(1, 12)) {
            val data = runCatching { fetchData("service/home/module", mapOf("moduleId" to module.toString())) }
                .getOrNull() ?: continue
            val rows = data.optJSONArray("songList") ?: continue
            for (index in 0 until minOf(rows.length(), 10)) {
                val row = rows.optJSONObject(index) ?: continue
                val title = row.optString("title").trim()
                if (title.isBlank() || title == "null") continue
                if (module == 12 && title == "潮趣日推") continue
                val cards = row.optJSONArray("songs") ?: continue
                val tracks = cards.objects().mapNotNull(::parseBodianTrack).distinctBy { it.contentUri }
                if (tracks.isNotEmpty()) {
                    sections += ProviderHomeSection.Tracks("module:$module:$title", title, "波点音乐推荐", tracks)
                }
            }
        }
        val playlists = bodianShelves("chart") + bodianShelves("plaza")
        if (playlists.isNotEmpty()) {
            sections += ProviderHomeSection.Playlists("bodian_catalog", "榜单与精选歌单", "波点榜单与编辑精选", playlists)
        }
        return sections
    }

    override suspend fun discover(): List<ProviderHomeSection> {
        val charts = bodianShelves("chart")
        val plaza = bodianShelves("plaza")
        return buildList {
            if (charts.isNotEmpty()) {
                add(ProviderHomeSection.Playlists("bodian_charts", "波点榜单", "波点音乐排行榜", charts))
            }
            if (plaza.isNotEmpty()) {
                add(ProviderHomeSection.Playlists("bodian_plaza", "精选歌单", "波点编辑精选歌单", plaza))
            }
        }
    }

    override suspend fun resolvePlaylist(stableId: String, offset: Int, limit: Int): ProviderPage<MusicTrack> {
        val size = limit.coerceIn(1, 100)
        val start = offset.coerceAtLeast(0)
        return when {
            stableId.startsWith("chart:") -> {
                val id = stableId.removePrefix("chart:")
                if (!BODIAN_ID.matches(id)) ProviderPage(emptyList()) else bodianChartPage(id, start, size)
            }
            stableId.startsWith("pl:") -> {
                val id = stableId.removePrefix("pl:")
                if (!BODIAN_ID.matches(id)) ProviderPage(emptyList()) else bodianPlaylistPage(id, start, size)
            }
            else -> ProviderPage(emptyList())
        }
    }

    override suspend fun parseSharedLink(input: String): MusicTrack? {
        val ref = BodianLinkParser.parse(input) ?: return null
        return providerTrack(
            contentUri = ProviderMediaRef.Bodian(ref).uri,
            title = ref.id,
            artist = null,
            album = null,
            durationMs = 0L,
        )
    }

    /** Resolves an audio URL for the track or throws [IOException]. */
    @Throws(IOException::class)
    fun resolveAudio(musicId: String): String {
        val tiers = listOf("128" to "128kmp3", "320" to "320kmp3", "flac" to "2000kflac")
        for ((format, br) in tiers) {
            val json = runCatching {
                call(
                    "play/music/v2/audioUrl",
                    mapOf(
                        "devId" to deviceId,
                        "musicId" to musicId,
                        "format" to format,
                        "br" to br,
                        "freeSign" to "",
                    ),
                )
            }.getOrNull() ?: continue
            val data = json.optJSONObject("data") ?: continue
            val returnedId = data.optString("musicId").ifBlank { data.optString("music_id") }
            if (returnedId.isNotBlank() && returnedId != musicId) continue
            val candidates = listOfNotNull(data, data.optJSONObject("audio"), data.optJSONObject("audioInfo"))
            for (item in candidates) {
                for (key in listOf("audioHttpsUrl", "audioUrl", "audio_https_url", "audio_url", "backupAudioUrl")) {
                    val raw = item.optString(key).trim()
                    if (raw.isEmpty()) continue
                    val link = when {
                        raw.startsWith("https://") -> raw
                        raw.startsWith("http://") -> "https://${raw.drop(7)}"
                        raw.startsWith("//") -> "https:$raw"
                        else -> continue
                    }
                    return link
                }
            }
        }
        throw IOException("BODIAN_UNAVAILABLE")
    }

    private fun bodianShelves(kind: String): List<ProviderPlaylist> {
        val prefix = if (kind == "chart") "chart:" else "pl:"
        val rows: List<JSONObject> = if (kind == "chart") {
            val data = runCatching { fetchData("service/home/bangNew", emptyMap()) }.getOrNull()
            val groups = data?.optJSONArray("bangList") ?: data?.optJSONArray("list") ?: data
            val collected = ArrayList<JSONObject>()
            if (groups is JSONArray) {
                groups.objects().forEach { group ->
                    val inner = group.optJSONArray("bangList")
                    if (inner != null) collected += inner.objects() else collected += group
                }
            }
            collected
        } else {
            val data = runCatching { fetchData("service/category/playlist", mapOf("pn" to "1", "rn" to "24")) }
                .getOrNull()
            val array = data?.optJSONArray("playLists") ?: data?.optJSONArray("playlists")
            array.objects()
        }
        return rows.mapNotNull { row ->
            val id = row.firstString("id").takeIf { BODIAN_ID.matches(it) && it.any { c -> c != '0' } }
                ?: return@mapNotNull null
            providerPlaylist(
                provider = MusicProviderId.BODIAN,
                stableId = "$prefix$id",
                title = row.firstString("name").ifBlank { if (kind == "chart") "波点榜单" else "波点歌单" },
                artworkUrl = normalizeProviderImageUrl(row.firstString("pic", "cover", "img")),
                trackCount = row.firstString("musicCount", "musicnum").toIntOrNull() ?: 0,
                subtitle = if (kind == "chart") "波点榜单" else "波点歌单",
                artworkHeaders = ARTWORK_HEADERS,
            )
        }.distinctBy { it.stableId }
    }

    private fun bodianPlaylistPage(id: String, offset: Int, size: Int): ProviderPage<MusicTrack> {
        val data = fetchData(
            "service/playlist/$id/musicList",
            mapOf("pn" to (1 + offset / size).toString(), "rn" to size.toString(), "source" to "4"),
        )
        val rows = data.optJSONArray("musicList") ?: data.optJSONArray("songList") ?: data.optJSONArray("songs")
            ?: data.optJSONArray("list") ?: data.optJSONObject("musicList")?.optJSONArray("list")
            ?: return ProviderPage(emptyList())
        return bodianTrackPage(data, rows, offset, size)
    }

    private fun bodianChartPage(id: String, offset: Int, size: Int): ProviderPage<MusicTrack> {
        val data = fetchData(
            "service/bang/$id/musics",
            mapOf("pn" to (1 + offset / size).toString(), "rn" to size.toString()),
        )
        val rows = data.optJSONArray("musics") ?: data.optJSONArray("musicList")
            ?: return ProviderPage(emptyList())
        return bodianTrackPage(data, rows, offset, size)
    }

    private fun bodianTrackPage(data: JSONObject, rows: JSONArray, offset: Int, size: Int): ProviderPage<MusicTrack> {
        val songs = rows.objects().mapNotNull(::parseBodianTrack).distinctBy { it.contentUri }
        if (rows.length() > 0 && songs.isEmpty()) throw IOException("BD_TRACK_FORMAT")
        val total = data.optInt("total", 0).takeIf { it > 0 }
        val next = offset + size
        val more = when {
            songs.isEmpty() -> false
            total != null -> next < total
            data.optInt("pages", 0) > 0 -> offset / size + 1 < data.optInt("pages")
            else -> rows.length() >= size
        }
        return ProviderPage(songs, if (more) next else null)
    }

    /** Bodian lyrics via `mlyric.kuwo.cn/mobi.s?f=bodian`, ported from AliveSmusic ExtraMusicApi.bodianLyrics. */
    override suspend fun lyrics(contentUri: String): String? = withContext(Dispatchers.IO) {
        val ref = parseProviderMediaUri(contentUri) as? ProviderMediaRef.Bodian ?: return@withContext null
        val query = "type=lyric&req=2&lrcx=0&rid=${ref.id.id}&songname=&artist=&corp=kuwo&fromchannel=bodian"
        val encoded = Base64.getEncoder().encodeToString(query.toByteArray(Charsets.UTF_8))
        val json = runCatching {
            ProviderHttp.getJson(
                "https://mlyric.kuwo.cn/mobi.s",
                mapOf("f" to "bodian", "q" to encoded),
                mapOf("User-Agent" to "Mozilla/5.0"),
            )
        }.getOrNull() ?: return@withContext null
        val content = json.optJSONObject("data")?.optString("content").orEmpty()
        decodeBase64Text(content)?.takeIf { it.contains('[') }
    }

    private fun fetchData(path: String, params: Map<String, String>): JSONObject =
        call(path, params).optJSONObject("data") ?: JSONObject()

    private fun call(path: String, params: Map<String, String>): JSONObject {
        val session = com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.BODIAN)
        val query = if (session != null && session.userId.isNotBlank() && session.token.isNotBlank()) {
            params + ("uid" to session.userId) + ("token" to session.token)
        } else params
        val headers = buildMap<String, String> {
            put("User-Agent", "Dart/3.3 (dart:io)")
            put("plat", "win")
            put("channel", "W1")
            put("ver", "1.1.7")
            put("svrver", "13")
            put("api-ver", "application/json")
            put("brand", "Windows")
            put("net", "wifi")
            put("devid", deviceId)
            put("qimei36", deviceId)
            if (session != null && session.userId.isNotBlank() && session.token.isNotBlank()) {
                put("uid", session.userId)
                put("token", session.token)
            }
        }
        val json = ProviderHttp.getJson(
            ProviderHttp.buildUrl("$API_BASE/$path", query),
            headers = headers,
        )
        val code = json.optInt("code", 200)
        if (code != 200) throw IOException("BODIAN_$code")
        return json
    }

    private companion object {
        const val API_BASE = "https://bd-api.kuwo.cn/api"
        val ARTWORK_HEADERS = mapOf("User-Agent" to ProviderHttp.USER_AGENT)
    }
}

private val BODIAN_ID = Regex("[0-9]{1,20}")
private val BODIAN_ARTWORK_HEADERS = mapOf("User-Agent" to ProviderHttp.USER_AGENT)

/** Maps a Bodian search, module, chart or playlist row to a stable track (AliveSmusic `bodianSong`). */
internal fun parseBodianTrack(row: JSONObject): MusicTrack? {
    val id = row.firstString("musicId", "music_id", "rid", "id")
        .takeIf { BODIAN_ID.matches(it) && (it.toLongOrNull() ?: 0L) > 0L } ?: return null
    val ref = BodianTrackRef.parse(id) ?: return null
    val title = ProviderHttp.htmlDecode(pickOriginalTitle(row)).trim()
    if (title.isBlank()) return null
    val artist = row.firstString("artist").ifBlank {
        row.optJSONArray("artists").objects().mapNotNull { item ->
            item.optString("name").trim().takeIf { it.isNotEmpty() }
        }.joinToString(" / ")
    }
    val cover = listOf("albumPic", "albumPic120", "pic", "cover", "albumPic500")
        .firstNotNullOfOrNull { key -> normalizeProviderImageUrl(row.optString(key)) }
    val rawDuration = row.optDouble("duration", 0.0)
    val durationMs = row.optLong("durationMs", 0L).takeIf { it > 0L } ?: when {
        rawDuration <= 0.0 || !rawDuration.isFinite() -> 0L
        rawDuration < 10000.0 -> (rawDuration * 1000).toLong()
        else -> rawDuration.toLong()
    }
    return providerTrack(
        contentUri = ProviderMediaRef.Bodian(ref).uri,
        title = title,
        artist = artist.trim().ifBlank { null },
        album = row.firstString("album", "albumName").ifBlank { null },
        durationMs = durationMs,
        artworkUrl = cover,
        artworkHeaders = BODIAN_ARTWORK_HEADERS,
    )
}
