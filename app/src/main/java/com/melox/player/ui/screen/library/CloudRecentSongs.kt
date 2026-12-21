package com.melox.player.ui.screen.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import com.melox.cloud.api.CloudMusicRepository
import com.melox.player.MeloxApplication
import com.melox.player.cloud.toMusicTrack
import com.melox.player.model.MusicTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Recently played songs from the NetEase listening history. */
internal class CloudRecentSongsState(
    private val music: CloudMusicRepository,
    private val scope: CoroutineScope,
    signedIn: Boolean,
) {
    var signedIn by mutableStateOf(signedIn)
        private set
    var loginExpired by mutableStateOf(false)
        private set
    var tracks by mutableStateOf<List<MusicTrack>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var generation = 0
    private var job: Job? = null

    fun onSignedOut() {
        generation++
        job?.cancel()
        job = null
        signedIn = false
        loginExpired = false
        tracks = emptyList()
        loading = false
        loaded = false
        failed = false
    }

    /** Loads on first visit to the library tab. */
    fun ensureLoaded() {
        if (!signedIn || loading || loaded) return
        refresh()
    }

    fun refresh() {
        generation++
        job?.cancel()
        val requestGeneration = generation
        signedIn = true
        loginExpired = false
        failed = false
        loading = tracks.isEmpty()
        job = scope.launch {
            try {
                val songs = music.recentSongs(limit = RECENT_SONGS_LIMIT)
                if (requestGeneration != generation) return@launch
                tracks = songs.map { it.toMusicTrack() }
                loaded = true
                failed = false
                loginExpired = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (requestGeneration != generation) return@launch
                loaded = true
                if ((failure as? CloudException)?.error == CloudError.LoginExpired) {
                    loginExpired = true
                }
                if (tracks.isEmpty()) failed = true
            } finally {
                if (requestGeneration == generation) {
                    loading = false
                }
            }
        }
    }

    private companion object {
        const val RECENT_SONGS_LIMIT = 100
    }
}

@Composable
internal fun rememberCloudRecentSongsState(): CloudRecentSongsState {
    val context = LocalContext.current
    val cloud = remember(context) {
        (context.applicationContext as MeloxApplication).cloud
    }
    val authState by cloud.auth.state.collectAsStateWithLifecycle()
    val accountKey = authState.active?.let { it.id to authState.revision }
    val scope = rememberCoroutineScope()
    val state = remember(cloud, accountKey) {
        CloudRecentSongsState(cloud.music, scope, signedIn = accountKey != null)
    }
    DisposableEffect(state) {
        onDispose { state.onSignedOut() }
    }
    return state
}
