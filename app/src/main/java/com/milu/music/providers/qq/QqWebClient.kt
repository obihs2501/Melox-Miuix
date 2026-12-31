// SPDX-License-Identifier: AGPL-3.0-or-later
// QQ Music web API request shapes adapted from AliveSmusic's OfficialQqClient.kt / QqMusicApi.kt:
// https://github.com/1989930042-pixel/AliveSmusic
package com.milu.music.providers.qq

import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProvider
import com.milu.music.providers.MusicProviderCapabilities
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.ProviderPage
import com.milu.music.providers.playback.ProviderHttp
import com.milu.music.providers.playback.ProviderMediaRef
import com.milu.music.providers.playback.providerTrack
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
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
    )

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
                "uin" to "0",
                "g_tk" to "5381",
                "g_tk_new_20200303" to "5381",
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

    override suspend fun parseSharedLink(input: String): MusicTrack? {
        val trackId = QqLinkParser.track(input) ?: return null
        val info = runCatching { fetchFileInfo(trackId.mid) }.getOrNull()
        val track = info?.trackInfo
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
        val candidates = buildList {
            if (hasSize(file, "size_128mp3", "size_128")) add("M500$mediaMid.mp3")
            if (hasSize(file, "size_96aac", "size_48aac")) add("C400$mediaMid.m4a")
            if (hasSize(file, "size_320mp3", "size_320")) add("M800$mediaMid.mp3")
            if (hasSize(file, "size_192ogg")) add("O600$mediaMid.ogg")
            if (hasSize(file, "size_flac")) add("F000$mediaMid.flac")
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
                            put("uin", "0")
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

    private fun yqqHeaders(): Map<String, String> = mapOf(
        "User-Agent" to ProviderHttp.USER_AGENT,
        "Referer" to "https://y.qq.com/",
        "Origin" to "https://y.qq.com",
    )

    private companion object {
        const val U_ORIGIN = "https://u.y.qq.com"
        const val C_ORIGIN = "https://c.y.qq.com"
        const val DEFAULT_SIP = "https://isure.stream.qqmusic.qq.com/"
        const val FILE_INFO_TTL_MS = 30 * 60 * 1000L
        val MID = Regex("[A-Za-z0-9_-]{1,128}")
        val ARTWORK_HEADERS = mapOf("User-Agent" to ProviderHttp.USER_AGENT, "Referer" to "https://y.qq.com/")
    }
}
