// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.ProviderPlaylist
import java.util.concurrent.ConcurrentHashMap

data class ProviderArtworkRef(val url: String, val headers: Map<String, String>)

/** Session key of a provider playlist cover stored in [ProviderArtworkRegistry]. */
fun providerPlaylistArtworkKey(provider: MusicProviderId, stableId: String): String =
    "provider-playlist:${provider.wireName}:$stableId"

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
    category: String? = null,
): MusicTrack {
    val cleanTitle = title.trim().ifEmpty { contentUri }
    ProviderArtworkRegistry.register(contentUri, artworkUrl, artworkHeaders)
    ProviderTrackRegistry.register(contentUri, cleanTitle, artist, album, durationMs, category.orEmpty().trim())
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

/**
 * Builds a provider playlist card and registers its cover in [ProviderArtworkRegistry] under
 * [providerPlaylistArtworkKey] so [ProviderArtwork] can render it without extra request headers.
 */
internal fun providerPlaylist(
    provider: MusicProviderId,
    stableId: String,
    title: String,
    artworkUrl: String? = null,
    trackCount: Int? = null,
    subtitle: String? = null,
    artworkHeaders: Map<String, String> = emptyMap(),
): ProviderPlaylist {
    val cleanTitle = title.trim().ifEmpty { stableId }
    val url = normalizeProviderImageUrl(artworkUrl)
    ProviderArtworkRegistry.register(providerPlaylistArtworkKey(provider, stableId), url, artworkHeaders)
    return ProviderPlaylist(
        provider = provider,
        stableId = stableId,
        title = cleanTitle,
        artworkUrl = url,
        trackCount = trackCount?.takeIf { it > 0 },
        subtitle = subtitle?.trim()?.takeIf { it.isNotEmpty() },
    )
}
