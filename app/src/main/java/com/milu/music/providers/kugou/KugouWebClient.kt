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
    override val displayName: String = "酷狗音乐"
    override val capabilities: MusicProviderCapabilities = MusicProviderCapabilities(
        search = true,
        pastedLinks = true,
        home = true,
        charts = true,
        playlists = true,
        lyrics = true,
    )

    override suspend fun search(query: String, offset: Int, limit: Int): ProviderPage<MusicTrack> {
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
            val title = ProviderHttp.htmlDecode(row.optString("SongName")).trim()
            if (title.isBlank()) continue
            val durationSeconds = row.optLong("Duration", 0L).coerceAtLeast(0L)
            val artwork = normalizeProviderImageUrl(row.optString("Image").replace("{size}", "400"))
            tracks += providerTrack(
                contentUri = ProviderMediaRef.Kugou(KugouTrackId(hash.lowercase(Locale.ROOT))).uri,
                title = title,
                artist = ProviderHttp.htmlDecode(row.optString("SingerName")).trim().ifBlank { null },
                album = ProviderHttp.htmlDecode(row.optString("AlbumName")).trim().ifBlank { null },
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

    /** Resolves the playable URL for a track hash or throws [IOException]. */
    @Throws(IOException::class)
    fun resolveAudio(hash: String): String {
        val normalized = hash.lowercase(Locale.ROOT)
        val json = ProviderHttp.getJson(
            "$PLAY_BASE/app/i/getSongInfo.php",
            mapOf("cmd" to "playInfo", "hash" to normalized),
            headers = mapOf(
                "User-Agent" to ProviderHttp.USER_AGENT,
                "Referer" to "https://www.kugou.com/",
            ),
        )
        val url = json.optString("url").trim()
        if (url.isEmpty() || json.optInt("status", 0) != 1) throw IOException("KUGOU_UNAVAILABLE")
        return if (url.startsWith("http://", ignoreCase = true)) "https://${url.drop(7)}" else url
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
            else -> ProviderPage(emptyList())
        }
    }

    /**
     * Kugou lyrics by the recording's hash, then by name and duration as a fallback.
     * Endpoints ported from AliveSmusic WebLyrics.java (`lyrics.kugou.com` search + download).
     */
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

    private fun kugouGet(url: String): JSONObject {
        val json = ProviderHttp.getJson(
            url,
            headers = mapOf(
                "User-Agent" to ProviderHttp.USER_AGENT,
                "Referer" to "https://www.kugou.com/",
                "Accept" to "application/json, text/plain, */*",
            ),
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

    private companion object {
        const val SEARCH_BASE = "https://songsearch.kugou.com"
        const val PLAY_BASE = "https://m.kugou.com"
        const val MOBILE_BASE = "https://m.kugou.com"
        const val CATALOG_BASE = "https://mobileservice.kugou.com/api/v3"
        const val LYRIC_BASE = "https://lyrics.kugou.com"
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
