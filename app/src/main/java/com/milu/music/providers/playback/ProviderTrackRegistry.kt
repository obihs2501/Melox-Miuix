// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import java.util.concurrent.ConcurrentHashMap

/** Metadata needed to look up a provider track through LX custom source scripts. */
data class ProviderTrackMetadata(
    val title: String,
    val artists: List<String>,
    val album: String,
    val durationMs: Long,
    val category: String = "",
)

/**
 * Session-scoped map from provider media URIs to the metadata of the track they describe.
 * Search results register here directly; restored queue items register when MediaItems are built.
 * Used only as the query for the LX custom-source fallback when native resolution fails.
 */
object ProviderTrackRegistry {
    private const val MAX_ENTRIES = 2_000
    private val entries = ConcurrentHashMap<String, ProviderTrackMetadata>()
    private val artistSplit = Regex("\\s*(?:/|、|&|;|,|\\|)\\s*")

    fun register(
        contentUri: String,
        title: String?,
        artist: String?,
        album: String?,
        durationMs: Long,
        category: String = "",
    ) {
        val cleanTitle = title?.trim().orEmpty()
        if (cleanTitle.isEmpty() || !contentUri.isProviderMediaUri()) return
        val artists = artist.orEmpty().split(artistSplit).map { it.trim() }.filter { it.isNotEmpty() }
        if (entries.size >= MAX_ENTRIES) entries.clear()
        entries[contentUri] = ProviderTrackMetadata(
            title = cleanTitle,
            artists = artists,
            album = album?.trim().orEmpty(),
            durationMs = durationMs.coerceAtLeast(0L),
            category = category.trim(),
        )
    }

    fun find(contentUri: String): ProviderTrackMetadata? = entries[contentUri]
}
