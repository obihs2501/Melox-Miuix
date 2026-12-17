package com.melox.player

import android.content.Context
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.Composable
import androidx.media3.datasource.DataSource
import com.melox.player.model.LocalPlaylist
import com.melox.player.model.LyricsDocument
import com.melox.player.model.MusicTrack

/** The host owns network/authentication. No credentials or expiring URLs enter the UI or queue. */
interface CloudMusic {
    fun dataSource(context: Context): DataSource.Factory
    fun artwork(uri: String): ByteArray?
    suspend fun lyrics(uri: String): LyricsDocument?
    val sessionRevision: StateFlow<Long>
    suspend fun favorites(): Set<Long>?
    suspend fun setFavorite(songId: Long, liked: Boolean, revision: Long)
    suspend fun account(): CloudAccount?
    suspend fun recommendations(account: CloudAccount?): List<MusicTrack>
    suspend fun playlists(account: CloudAccount): List<LocalPlaylist>
    suspend fun playlist(id: Long): List<MusicTrack>
    suspend fun search(query: String, page: Int): SongPage
    @Composable fun AccountPreferences()
}

data class CloudAccount(val id: Long, val nickname: String)
data class SongPage(
    val songs: List<MusicTrack>,
    val hasMore: Boolean,
    val withArtwork: (suspend () -> List<MusicTrack>)? = null,
)
val Context.cloudMusic: CloudMusic get() = (applicationContext as MeloxApplication).cloudMusic
internal fun String.isCloudSong() = startsWith("melox://song/")
