// SPDX-License-Identifier: AGPL-3.0-or-later
// Bodian API request shapes adapted from AliveSmusic's ExtraMusicApi.kt:
// https://github.com/1989930042-pixel/AliveSmusic
package com.milu.music.providers.bodian

import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProvider
import com.milu.music.providers.MusicProviderCapabilities
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.ProviderPage
import com.milu.music.providers.playback.ProviderHttp
import com.milu.music.providers.playback.ProviderMediaRef
import com.milu.music.providers.playback.providerTrack
import java.io.IOException
import java.util.UUID
import org.json.JSONArray

/**
 * Bodian (bd-api.kuwo.cn) web client: anonymous search and `play/music/v2/audioUrl` resolution.
 * Paid tracks return a non-200 business code and are reported as unavailable.
 */
class BodianWebClient(
    private val deviceId: String = UUID.randomUUID().toString().replace("-", ""),
) : MusicProvider {
    override val id: MusicProviderId = MusicProviderId.BODIAN
    override val displayName: String = "波点音乐"
    override val capabilities: MusicProviderCapabilities = MusicProviderCapabilities(
        search = true,
        pastedLinks = true,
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
        val tracks = ArrayList<MusicTrack>(rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val id = listOf("id", "musicId", "music_id", "rid")
                .firstNotNullOfOrNull { key -> row.optString(key).takeIf { it.isNotBlank() } }
                ?: continue
            val ref = BodianTrackRef.parse(id) ?: continue
            val title = listOf("originalName", "original_name", "name", "songName", "title")
                .firstNotNullOfOrNull { key -> row.optString(key).takeIf { it.isNotBlank() } }
                ?.let(ProviderHttp::htmlDecode)?.trim()
                ?: continue
            val artist = row.optString("artist").ifBlank { artists(row) }
            val seconds = row.optString("duration").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 && it < 86400 }
            val durationMs = when {
                row.optLong("durationMs", 0L) > 0L -> row.optLong("durationMs")
                seconds != null -> (seconds * 1000).toLong()
                else -> 0L
            }
            val artwork = listOf("albumPic", "albumPic120", "pic", "cover", "albumPic500")
                .firstNotNullOfOrNull { key -> row.optString(key).takeIf { it.isNotBlank() } }
            tracks += providerTrack(
                contentUri = ProviderMediaRef.Bodian(ref).uri,
                title = title,
                artist = artist.trim().ifBlank { null },
                album = row.optString("album").ifBlank { row.optString("albumName") }.trim().ifBlank { null },
                durationMs = durationMs,
                artworkUrl = artwork,
                artworkHeaders = ARTWORK_HEADERS,
            )
        }
        val total = data.optInt("total", 0)
        val hasMore = rows.length() >= safeLimit && (total <= 0 || start + safeLimit < total)
        return ProviderPage(tracks, if (hasMore) start + safeLimit else null)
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

    private fun call(path: String, params: Map<String, String>): org.json.JSONObject {
        val json = ProviderHttp.getJson(
            ProviderHttp.buildUrl("$API_BASE/$path", params),
            headers = mapOf(
                "User-Agent" to "Dart/3.3 (dart:io)",
                "plat" to "win",
                "channel" to "W1",
                "ver" to "1.1.7",
                "svrver" to "13",
                "api-ver" to "application/json",
                "brand" to "Windows",
                "net" to "wifi",
                "devid" to deviceId,
                "qimei36" to deviceId,
            ),
        )
        val code = json.optInt("code", 200)
        if (code != 200) throw IOException("BODIAN_$code")
        return json
    }

    private fun artists(row: org.json.JSONObject): String {
        val array = row.optJSONArray("artists") ?: return ""
        return (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
        }.joinToString(" / ")
    }

    private companion object {
        const val API_BASE = "https://bd-api.kuwo.cn/api"
        val ARTWORK_HEADERS = mapOf("User-Agent" to ProviderHttp.USER_AGENT)
    }
}
