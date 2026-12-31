// SPDX-License-Identifier: AGPL-3.0-or-later
// Kuwo search and antiserver request shapes adapted from AliveSmusic's ExtraMusicApi.kt:
// https://github.com/1989930042-pixel/AliveSmusic
package com.milu.music.providers.kuwo

import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProvider
import com.milu.music.providers.MusicProviderCapabilities
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.ProviderPage
import com.milu.music.providers.playback.LenientJson
import com.milu.music.providers.playback.ProviderHttp
import com.milu.music.providers.playback.ProviderMediaRef
import com.milu.music.providers.playback.providerTrack
import java.io.IOException
import org.json.JSONArray

/**
 * Kuwo web client: legacy `search.kuwo.cn/r.s` search and `antiserver.kuwo.cn` URL conversion.
 * Tracks without a convertible stream are reported as unavailable.
 */
class KuwoWebClient : MusicProvider {
    override val id: MusicProviderId = MusicProviderId.KUWO
    override val displayName: String = "酷我音乐"
    override val capabilities: MusicProviderCapabilities = MusicProviderCapabilities(
        search = true,
        pastedLinks = true,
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
        val tracks = ArrayList<MusicTrack>(rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val ref = KuwoTrackRef.parse(row.optString("MUSICRID")) ?: continue
            val title = ProviderHttp.htmlDecode(row.optString("SONGNAME")).trim()
            if (title.isBlank()) continue
            val seconds = row.optString("DURATION").toLongOrNull()?.takeIf { it in 1..86400 } ?: 0L
            val artwork = listOf("web_albumpic_short", "hts_MVPIC", "PICPATH")
                .firstNotNullOfOrNull { key -> row.optString(key).takeIf { it.isNotBlank() } }
            tracks += providerTrack(
                contentUri = ProviderMediaRef.Kuwo(ref).uri,
                title = title,
                artist = ProviderHttp.htmlDecode(row.optString("ARTIST")).trim().ifBlank { null },
                album = ProviderHttp.htmlDecode(row.optString("ALBUM")).trim().ifBlank { null },
                durationMs = seconds * 1000L,
                artworkUrl = artwork,
                artworkHeaders = ARTWORK_HEADERS,
            )
        }
        val total = json.optString("TOTAL").toIntOrNull() ?: json.optInt("TOTAL", 0)
        val hasMore = rows.length() >= safeLimit && (total <= 0 || page * safeLimit < total)
        return ProviderPage(tracks, if (hasMore) offset.coerceAtLeast(0) + safeLimit else null)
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

    private companion object {
        const val SEARCH_BASE = "https://search.kuwo.cn"
        const val ANTI_BASE = "https://antiserver.kuwo.cn"
        val ARTWORK_HEADERS = mapOf("User-Agent" to ProviderHttp.USER_AGENT, "Referer" to "https://www.kuwo.cn/")
    }
}
