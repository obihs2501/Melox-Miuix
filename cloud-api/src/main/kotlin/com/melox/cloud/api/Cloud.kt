package com.melox.cloud.api

import kotlinx.coroutines.flow.StateFlow

/** Only public account information crosses the module boundary. */
data class CloudAccount(val id: Long, val nickname: String, val avatar: String? = null)
data class CloudAccountState(
    val accounts: List<CloudAccount> = emptyList(),
    val active: CloudAccount? = null,
    val revision: Long = 0,
)

enum class CloudError { InvalidInput, VerificationFailed, VerificationRequired, SecurityBlocked, RateLimited, LoginExpired, NetworkError, InvalidResponse, Unavailable, StaleSession }
class CloudException(val error: CloudError) : Exception(error.name)

/** Ephemeral, never saved in route state. */
class QrChallenge(val key: String, val url: String)
enum class QrStatus { WaitingForScan, WaitingForConfirmation, Expired, Success }

interface CloudAuthRepository {
    val state: StateFlow<CloudAccountState>
    suspend fun sendCode(phone: String)
    suspend fun login(phone: String, code: String)
    suspend fun createQr(): QrChallenge
    suspend fun pollQr(challenge: QrChallenge): QrStatus
    suspend fun authorizeWeb(cookie: String)
    suspend fun switchAccount(accountId: Long)
    suspend fun logout()
}

data class CloudTrack(
    val id: Long, val title: String, val artists: List<String>, val album: String,
    val durationMs: Long, val artwork: String? = null, val albumId: Long? = null,
    val artistIds: List<Long> = emptyList(),
)
data class CloudPlaylist(val id: Long, val title: String, val cover: String?, val count: Int, val liked: Boolean)
data class CloudArtist(val id: Long, val name: String, val avatar: String?, val description: String = "", val songCount: Int = 0)
data class CloudMv(val id: Long, val title: String, val cover: String?, val artistName: String, val durationMs: Long = 0)
data class CloudPage<T>(val items: List<T>, val nextOffset: Int?)
enum class RecommendationType { NewChineseSongs, Daily }
data class Recommendations(val type: RecommendationType, val tracks: List<CloudTrack>)

interface CloudMusicRepository {
    val likedIds: StateFlow<Set<Long>>
    val likesRevision: StateFlow<Long?>
    suspend fun trackDetails(id: Long): CloudTrack?
    suspend fun recommendations(): Recommendations
    suspend fun songRadio(): List<CloudTrack>
    suspend fun recentSongs(limit: Int = 100): List<CloudTrack> = emptyList()
    suspend fun recommendedPlaylists(): List<CloudPlaylist>
    suspend fun explorePlaylists(category: String, limit: Int = 50): List<CloudPlaylist> = emptyList()
    suspend fun search(query: String, offset: Int = 0, limit: Int = 30): CloudPage<CloudTrack>
    suspend fun searchArtists(query: String, offset: Int = 0, limit: Int = 20): CloudPage<CloudArtist> = CloudPage(emptyList(), null)
    suspend fun searchPlaylists(query: String, offset: Int = 0, limit: Int = 20): CloudPage<CloudPlaylist> = CloudPage(emptyList(), null)
    suspend fun searchMvs(query: String, offset: Int = 0, limit: Int = 20): CloudPage<CloudMv> = CloudPage(emptyList(), null)
    suspend fun similarSongs(songId: Long, limit: Int = 50): List<CloudTrack> = emptyList()
    suspend fun intelligenceSongs(seedSongId: Long, playlistId: Long): List<CloudTrack> = emptyList()
    suspend fun newSongs(limit: Int = 12): List<CloudTrack> = emptyList()
    suspend fun podcasts(limit: Int = 12): List<CloudTrack> = emptyList()
    suspend fun playlists(offset: Int = 0, limit: Int = 30): CloudPage<CloudPlaylist>
    suspend fun playlist(id: Long, offset: Int = 0, limit: Int = 50): CloudPage<CloudTrack>
    suspend fun refreshLikes()
    suspend fun setLiked(trackId: Long, liked: Boolean, revision: Long)
}

enum class AudioQuality { Standard, High, Lossless, HiRes, Surround, Immersive, Master, Dolby }
enum class CloudAudioError { NoCopyrightOrVip, LoginExpired, NetworkError, NoMatch }
sealed interface CloudAudioResult {
    /** Pass directly to the playback data source. Never persist or expose in a queue. */
    class Stream(val url: String, val quality: AudioQuality, val headers: Map<String, String> = emptyMap()) : CloudAudioResult
    data class Failure(val error: CloudAudioError) : CloudAudioResult
}
fun interface CloudAudioResolver {
    suspend fun resolve(trackId: Long, quality: AudioQuality, autoSwitch: Boolean): CloudAudioResult
}

data class CloudWord(val startMs: Long, val durationMs: Long, val text: String)
data class CloudLine(val startMs: Long?, val text: String, val words: List<CloudWord> = emptyList(), val durationMs: Long? = null)
data class CloudLyrics(
    val lines: List<CloudLine> = emptyList(),
    val translation: List<CloudLine> = emptyList(),
    val romanization: List<CloudLine> = emptyList(),
)
interface CloudLyricProvider {
    suspend fun lyrics(trackId: Long): CloudLyrics
    suspend fun artwork(trackId: Long): String?
}
interface CloudServices {
    val auth: CloudAuthRepository
    val music: CloudMusicRepository
    val audio: CloudAudioResolver
    val lyrics: CloudLyricProvider
}
