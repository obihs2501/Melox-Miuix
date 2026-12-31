// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import com.milu.music.model.MusicTrack
import java.util.concurrent.ConcurrentHashMap

data class ProviderArtworkRef(val url: String, val headers: Map<String, String>)

/**
 * Session-scoped map from provider media URIs to their cover URL. Queue snapshots keep only the
 * stable media URI, so artwork for restored tracks falls back to the placeholder until re-fetched.
 */
object ProviderArtworkRegistry {
    private const val MAX_ENTRIES = 2_000
    private val entries = ConcurrentHashMap<String, ProviderArtworkRef>()

    fun register(contentUri: String, url: String?, headers: Map<String, String> = emptyMap()) {
        val normalized = normalizeProviderImageUrl(url) ?: return
        if (entries.size >= MAX_ENTRIES) entries.clear()
        entries[contentUri] = ProviderArtworkRef(normalized, headers)
    }

    fun find(contentUri: String): ProviderArtworkRef? = entries[contentUri]
}

internal fun normalizeProviderImageUrl(raw: String?): String? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        text.startsWith("//") -> "https:$text"
        text.startsWith("http://", ignoreCase = true) -> "https://${text.drop(7)}"
        text.startsWith("https://", ignoreCase = true) -> text
        else -> null
    }
}

internal fun providerTrack(
    contentUri: String,
    title: String,
    artist: String?,
    album: String?,
    durationMs: Long,
    artworkUrl: String? = null,
    artworkHeaders: Map<String, String> = emptyMap(),
): MusicTrack {
    val cleanTitle = title.trim().ifEmpty { contentUri }
    ProviderArtworkRegistry.register(contentUri, artworkUrl, artworkHeaders)
    ProviderTrackRegistry.register(contentUri, cleanTitle, artist, album, durationMs)
    return MusicTrack(
        id = providerMediaStableId(contentUri),
        title = cleanTitle,
        artist = artist?.trim()?.takeIf { it.isNotEmpty() },
        album = album?.trim()?.takeIf { it.isNotEmpty() },
        durationMs = durationMs.coerceAtLeast(0L),
        dateAddedEpochSeconds = 0L,
        dateModifiedEpochSeconds = 0L,
        fileName = null,
        fileSizeBytes = 0L,
        contentUri = contentUri,
        titleSectionKey = "#",
        titleSortKey = cleanTitle.lowercase(),
        audioPropertiesScanned = true,
    )
}
