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

data class ProviderPage<T>(val items: List<T>, val nextOffset: Int? = null)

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
}
