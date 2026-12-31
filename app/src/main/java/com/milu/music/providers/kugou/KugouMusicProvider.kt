/*
 * Track handoff URL shape adapted from AliveSmusic IslandShare.kt.
 * Reference: https://github.com/1989930042-pixel/AliveSmusic (user-supplied checkout).
 * Licensed AGPL-3.0-or-later; see the source repository LICENSE.
 */
package com.milu.music.providers.kugou

import com.milu.music.providers.MusicProvider
import com.milu.music.providers.MusicProviderCapabilities
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.ProviderPage
import com.milu.music.providers.ProviderPlaylist
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Kugou song hashes and album-audio IDs are opaque strings, not numeric local keys. */
data class KugouTrackId(val hash: String, val albumAudioId: String? = null) {
    init {
        require(hash.matches(HASH_PATTERN)) { "Invalid Kugou track hash" }
        require(albumAudioId == null || albumAudioId.matches(ID_PATTERN)) { "Invalid Kugou album audio ID" }
    }
    val stableId: String get() = "kugou:track:${hash.lowercase()}:${albumAudioId.orEmpty()}"
    fun officialUri(): String = "https://www.kugou.com/song/#hash=${encode(hash)}" +
        (albumAudioId?.let { "&album_audio_id=${encode(it)}" } ?: "")

    companion object {
        private val HASH_PATTERN = Regex("[A-Fa-f0-9]{8,64}")
        private val ID_PATTERN = Regex("[A-Za-z0-9_-]{1,128}")
    }
}

/** A global collection ID is preserved exactly, rather than converted to a colliding integer. */
@JvmInline
value class KugouPlaylistId(val globalCollectionId: String) {
    init { require(globalCollectionId.matches(Regex("[A-Za-z0-9_-]{1,160}"))) { "Invalid Kugou collection ID" } }
    val stableId: String get() = "kugou:playlist:$globalCollectionId"
    fun officialUri(): String = "https://www.kugou.com/playlist/${encode(globalCollectionId)}"
}

/** Accept only official HTTPS Kugou URLs and known song/collection reference shapes. */
object KugouLinkParser {
    private val hashPattern = Regex("(?i)(?:^|[^a-z0-9])hash=([a-f0-9]{8,64})(?:&|$)")
    private val aidPattern = Regex("(?i)(?:^|[^a-z0-9])album_audio_id=([a-z0-9_-]{1,128})(?:&|$)")
    private val collectionPattern = Regex("/playlist/([A-Za-z0-9_-]{1,160})/?")

    fun track(input: String): KugouTrackId? {
        val uri = parseUri(input) ?: return null
        if (uri.host.equals("m.kugou.com", true) || uri.host.equals("mobile.kugou.com", true)) return null
        val source = listOfNotNull(uri.rawFragment, uri.rawQuery).joinToString("&")
        val hash = hashPattern.find(source)?.groupValues?.get(1) ?: return null
        val aid = aidPattern.find(source)?.groupValues?.get(1)
        return runCatching { KugouTrackId(hash, aid) }.getOrNull()
    }

    fun playlist(input: String): KugouPlaylistId? {
        val uri = parseUri(input) ?: return null
        val id = collectionPattern.matchEntire(uri.rawPath.orEmpty())?.groupValues?.get(1)
            ?: queryValue(uri.rawQuery, "global_collection_id")
        return id?.let { runCatching { KugouPlaylistId(it) }.getOrNull() }
    }

    private fun parseUri(input: String): URI? = runCatching { URI(input.trim()) }.getOrNull()
        ?.takeIf { it.scheme.equals("https", true) && it.host?.lowercase() in setOf("www.kugou.com", "kugou.com", "5sing.kugou.com") && it.userInfo == null }

    private fun queryValue(raw: String?, key: String): String? = raw.orEmpty().split('&').firstNotNullOfOrNull { part ->
        val pair = part.split('=', limit = 2)
        if (pair.firstOrNull() == key) decode(pair.getOrElse(1) { "" }) else null
    }

    private fun decode(value: String): String? = runCatching { java.net.URLDecoder.decode(value, StandardCharsets.UTF_8) }.getOrNull()
}

/** Service-independent handoff interface; callers may inject an app/web implementation for tests. */
interface KugouMusicHandoff {
    fun searchUri(query: String): String
    fun accountUri(): String
    fun trackUri(id: KugouTrackId): String = id.officialUri()
    fun playlistUri(id: KugouPlaylistId): String = id.officialUri()
}

object OfficialKugouMusicHandoff : KugouMusicHandoff {
    override fun searchUri(query: String): String = "https://www.kugou.com/yy/html/search.html#searchType=song&searchKey=${encode(query)}"
    override fun accountUri(): String = "https://www.kugou.com/"
}

/** Metadata/catalog and account APIs are not exposed: supplied references rely on undocumented services. */
class KugouMusicProvider(private val handoff: KugouMusicHandoff = OfficialKugouMusicHandoff) : MusicProvider {
    override val id: MusicProviderId = MusicProviderId.KUGOU
    override val displayName: String = "酷狗概念版"
    override val capabilities = MusicProviderCapabilities(search = false, pastedLinks = false, account = false, playlists = false)

    override suspend fun search(query: String, offset: Int, limit: Int): ProviderPage<com.milu.music.model.MusicTrack> =
        ProviderPage(emptyList()) // No documented catalog API is configured.

    override suspend fun resolvePlaylist(stableId: String, offset: Int, limit: Int): ProviderPage<com.milu.music.model.MusicTrack> =
        ProviderPage(emptyList()) // Stable external refs are not playable queue entries.

    override suspend fun playlists(offset: Int, limit: Int): ProviderPage<ProviderPlaylist> = ProviderPage(emptyList())

    override suspend fun parseSharedLink(input: String): com.milu.music.model.MusicTrack? = null

    fun searchUri(query: String): String = handoff.searchUri(query.trim())
    fun accountUri(): String = handoff.accountUri()
    fun trackUri(id: KugouTrackId): String = handoff.trackUri(id)
    fun playlistUri(id: KugouPlaylistId): String = handoff.playlistUri(id)
    fun parseTrackLink(input: String): KugouTrackId? = KugouLinkParser.track(input)
    fun parsePlaylistLink(input: String): KugouPlaylistId? = KugouLinkParser.playlist(input)

    /** These empty metadata projections avoid inventing synthetic playable MusicTrack entries. */
    fun unavailableSearch(): ProviderPage<com.milu.music.model.MusicTrack> = ProviderPage(emptyList())
    fun unavailablePlaylists(): ProviderPage<ProviderPlaylist> = ProviderPage(emptyList())
}

private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
