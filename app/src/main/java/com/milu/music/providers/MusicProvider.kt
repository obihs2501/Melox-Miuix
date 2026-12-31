package com.milu.music.providers

import com.milu.music.model.MusicTrack

/** Stable identity for a first-party online music catalogue. */
enum class MusicProviderId(val wireName: String) {
    NETEASE("netease"),
    BILIBILI("bilibili"),
    QQ("qq"),
    KUGOU("kugou"),
    BODIAN("bodian"),
    KUWO("kuwo"),
}

/** Features advertised by a provider; UI must not render unsupported actions. */
data class MusicProviderCapabilities(
    val search: Boolean = true,
    val pastedLinks: Boolean = false,
    val home: Boolean = false,
    val charts: Boolean = false,
    val playlists: Boolean = false,
    val account: Boolean = false,
    val lyrics: Boolean = false,
    val qualitySelection: Boolean = false,
)

data class ProviderPlaylist(
    val provider: MusicProviderId,
    val stableId: String,
    val title: String,
    val artworkUrl: String? = null,
    val trackCount: Int? = null,
    val subtitle: String? = null,
)

data class ProviderArtist(
    val provider: MusicProviderId,
    val stableId: String,
    val name: String,
    val avatarUrl: String? = null,
    val description: String? = null,
)

data class ProviderPage<T>(val items: List<T>, val nextOffset: Int? = null)

/** How the provider feed renders a section's tracks. */
enum class ProviderTrackLayout { CARDS, VIDEO_GRID }

/** One section of a provider's guest home or discover feed. */
sealed interface ProviderHomeSection {
    val stableId: String
    val title: String

    /** Horizontal song shelf ([ProviderTrackLayout.CARDS]) or two-column video grid. */
    data class Tracks(
        override val stableId: String,
        override val title: String,
        val subtitle: String? = null,
        val tracks: List<MusicTrack>,
        val layout: ProviderTrackLayout = ProviderTrackLayout.CARDS,
        val nextOffset: Int? = null,
    ) : ProviderHomeSection

    /** Playlist, chart or album cards that open through [MusicProvider.resolvePlaylist]. */
    data class Playlists(
        override val stableId: String,
        override val title: String,
        val subtitle: String? = null,
        val playlists: List<ProviderPlaylist>,
    ) : ProviderHomeSection
}

/** Implementations return stable track refs; signed stream URLs are resolved only at playback time. */
interface MusicProvider {
    val id: MusicProviderId
    val displayName: String
    val capabilities: MusicProviderCapabilities

    suspend fun search(query: String, offset: Int = 0, limit: Int = 30): ProviderPage<MusicTrack>

    suspend fun resolvePlaylist(stableId: String, offset: Int = 0, limit: Int = 50): ProviderPage<MusicTrack> =
        ProviderPage(emptyList())

    suspend fun playlists(offset: Int = 0, limit: Int = 30): ProviderPage<ProviderPlaylist> =
        ProviderPage(emptyList())

    suspend fun parseSharedLink(input: String): MusicTrack? = null

    /** Guest home feed. Empty when the provider has no home content. */
    suspend fun home(): List<ProviderHomeSection> = emptyList()

    /** Next page of a paginated home section (Bilibili hot videos); empty when not paginated. */
    suspend fun homePage(offset: Int = 0, limit: Int = 20): ProviderPage<MusicTrack> = ProviderPage(emptyList())

    /** Guest discover feed (rankings, charts, recommended playlists). */
    suspend fun discover(): List<ProviderHomeSection> = emptyList()

    /** Expands a multipart video track into selectable parts; empty when not applicable. */
    suspend fun parts(track: MusicTrack): List<MusicTrack> = emptyList()

    /**
     * Timed lyrics text (LRC or WebVTT/SRT) for a stable provider media URI, or null when the
     * provider has none. Called off the main thread; implementations must not throw for a miss.
     */
    suspend fun lyrics(contentUri: String): String? = null
}
