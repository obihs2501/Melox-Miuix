// SPDX-License-Identifier: AGPL-3.0-or-later
// Kugou web search and mobile playInfo request shapes adapted from AliveSmusic's KugouApi.kt and
// AuraPlayer's KugouSource.kt:
// https://github.com/1989930042-pixel/AliveSmusic, https://github.com/ColdP/AuraPlayer
package com.milu.music.providers.kugou

import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProvider
import com.milu.music.providers.MusicProviderCapabilities
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.ProviderPage
import com.milu.music.providers.playback.ProviderHttp
import com.milu.music.providers.playback.ProviderMediaRef
import com.milu.music.providers.playback.normalizeProviderImageUrl
import com.milu.music.providers.playback.providerTrack
import java.io.IOException
import java.util.Locale
import org.json.JSONArray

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

    private companion object {
        const val SEARCH_BASE = "https://songsearch.kugou.com"
        const val PLAY_BASE = "https://m.kugou.com"
        val HASH = Regex("[A-Fa-f0-9]{8,64}")
        val ARTWORK_HEADERS = mapOf("User-Agent" to ProviderHttp.USER_AGENT, "Referer" to "https://www.kugou.com/")
    }
}
