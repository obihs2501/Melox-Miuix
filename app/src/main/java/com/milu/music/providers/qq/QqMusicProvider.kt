/*
 * Platform handoff URL shapes adapted from AliveSmusic AuraPlayer SongUtilityActions.kt and
 * IslandShare.kt. Reference: https://github.com/1989930042-pixel/AliveSmusic (user-supplied checkout).
 * Licensed AGPL-3.0-or-later; see the source repository LICENSE.
 */
package com.milu.music.providers.qq

import com.milu.music.providers.MusicProvider
import com.milu.music.providers.MusicProviderCapabilities
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.ProviderPage
import com.milu.music.providers.ProviderPlaylist
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** QQ catalog IDs remain opaque provider IDs; never replace them with a lossy local hash. */
@JvmInline
value class QqTrackId(val mid: String) {
    init { require(mid.isNotBlank() && mid.none(Char::isWhitespace)) { "Invalid QQ track ID" } }
    val stableId: String get() = "qq:track:$mid"
    fun officialUri(): String = "https://y.qq.com/n/ryqq/songDetail/${encodePath(mid)}"
}

@JvmInline
value class QqPlaylistId(val dissId: String) {
    init { require(dissId.isNotBlank() && dissId.none(Char::isWhitespace)) { "Invalid QQ playlist ID" } }
    val stableId: String get() = "qq:playlist:$dissId"
    fun officialUri(): String = "https://y.qq.com/n/ryqq/playlist/${encodePath(dissId)}"
}

/** Strict parser: only QQ-owned HTTPS URLs and explicit, bounded ID forms are accepted. */
object QqLinkParser {
    private val midPattern = Regex("[A-Za-z0-9_-]{1,128}")
    private val playlistPath = Regex("/(?:n/ryqq/)?playlist/([A-Za-z0-9_-]{1,128})/?")
    private val songPath = Regex("/n/ryqq/songDetail/([A-Za-z0-9_-]{1,128})/?")

    fun track(input: String): QqTrackId? {
        val uri = parseUri(input) ?: return null
        val raw = songPath.matchEntire(uri.rawPath.orEmpty())?.groupValues?.get(1)
            ?: query(uri.rawQuery).firstValue("songmid")
            ?: query(uri.rawQuery).firstValue("mid")
        return raw?.takeIf(midPattern::matches)?.let(::QqTrackId)
    }

    fun playlist(input: String): QqPlaylistId? {
        val uri = parseUri(input) ?: return null
        val raw = playlistPath.matchEntire(uri.rawPath.orEmpty())?.groupValues?.get(1)
            ?: query(uri.rawQuery).firstValue("id")
            ?: query(uri.rawQuery).firstValue("dissid")
        return raw?.takeIf(midPattern::matches)?.let(::QqPlaylistId)
    }

    private fun parseUri(input: String): URI? = runCatching { URI(input.trim()) }.getOrNull()
        ?.takeIf { it.scheme.equals("https", true) && it.host?.lowercase() in setOf("y.qq.com", "i.y.qq.com", "c.y.qq.com") && it.userInfo == null }

    private fun query(raw: String?): Map<String, List<String>> = raw.orEmpty().split('&').mapNotNull { part ->
        val pair = part.split('=', limit = 2)
        val key = decode(pair[0]) ?: return@mapNotNull null
        val value = decode(pair.getOrElse(1) { "" }) ?: return@mapNotNull null
        key to value
    }.groupBy({ it.first }, { it.second })

    private fun Map<String, List<String>>.firstValue(name: String): String? = this[name]?.firstOrNull()
    private fun decode(raw: String): String? = runCatching { java.net.URLDecoder.decode(raw, StandardCharsets.UTF_8) }.getOrNull()
}

/** Service-independent handoff contract. No QQ web endpoint or media stream is called here. */
interface QqMusicHandoff {
    fun searchUri(query: String): String
    fun accountUri(): String
    fun trackUri(id: QqTrackId): String = id.officialUri()
    fun playlistUri(id: QqPlaylistId): String = id.officialUri()
}

object OfficialQqMusicHandoff : QqMusicHandoff {
    override fun searchUri(query: String): String = "https://y.qq.com/n/ryqq/search?w=${encodeQuery(query)}"
    override fun accountUri(): String = "https://y.qq.com/n/ryqq/profile"
}

/** Offline-first provider boundary; concrete catalog fetching is unavailable without a documented API. */
class QqMusicProvider(private val handoff: QqMusicHandoff = OfficialQqMusicHandoff) : MusicProvider {
    override val id: MusicProviderId = MusicProviderId.QQ
    override val displayName: String = "QQ音乐"
    override val capabilities = MusicProviderCapabilities(search = false, pastedLinks = false, account = false, playlists = false)

    override suspend fun search(query: String, offset: Int, limit: Int): ProviderPage<com.milu.music.model.MusicTrack> =
        ProviderPage(emptyList()) // No documented catalog API is configured.

    override suspend fun resolvePlaylist(stableId: String, offset: Int, limit: Int): ProviderPage<com.milu.music.model.MusicTrack> =
        ProviderPage(emptyList()) // Stable external refs are not playable queue entries.

    override suspend fun playlists(offset: Int, limit: Int): ProviderPage<ProviderPlaylist> = ProviderPage(emptyList())

    override suspend fun parseSharedLink(input: String): com.milu.music.model.MusicTrack? = null

    fun searchUri(query: String): String = handoff.searchUri(query.trim())
    fun accountUri(): String = handoff.accountUri()
    fun trackUri(id: QqTrackId): String = handoff.trackUri(id)
    fun playlistUri(id: QqPlaylistId): String = handoff.playlistUri(id)
    fun parseTrackLink(input: String): QqTrackId? = QqLinkParser.track(input)
    fun parsePlaylistLink(input: String): QqPlaylistId? = QqLinkParser.playlist(input)

    /** Metadata/playlist population is intentionally absent until a documented service exists. */
    fun unavailableSearch(): ProviderPage<com.milu.music.model.MusicTrack> = ProviderPage(emptyList())
    fun unavailablePlaylists(): ProviderPage<ProviderPlaylist> = ProviderPage(emptyList())
}

private fun encodePath(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
private fun encodeQuery(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)
