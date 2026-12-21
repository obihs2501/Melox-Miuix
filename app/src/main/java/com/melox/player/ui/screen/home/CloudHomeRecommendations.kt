package com.melox.player.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melox.cloud.api.CloudMusicRepository
import com.melox.cloud.api.CloudPlaylist
import com.melox.cloud.api.CloudTrack
import com.melox.cloud.api.RecommendationType
import com.melox.player.MeloxApplication
import com.melox.player.cloud.toMusicTrack
import com.melox.player.model.MusicTrack
import kotlinx.coroutines.CancellationException

internal data class CloudHomeAccountKey(
    val accountId: Long?,
    val revision: Long,
)

internal sealed interface CloudHomeRecommendationState {
    data object Loading : CloudHomeRecommendationState

    data class Loaded(
        val type: RecommendationType,
        val tracks: List<MusicTrack>,
    ) : CloudHomeRecommendationState

    data object Failed : CloudHomeRecommendationState
}

internal class CloudHomeRecommendationController(
    private val music: CloudMusicRepository,
) {
    var state by mutableStateOf<CloudHomeRecommendationState>(CloudHomeRecommendationState.Loading)
        private set

    var retryToken by mutableIntStateOf(0)
        private set

    private var generation = 0L
    private var attemptedKey: CloudHomeAccountKey? = null

    fun retry() {
        attemptedKey = null
        state = CloudHomeRecommendationState.Loading
        retryToken++
    }

    suspend fun load(key: CloudHomeAccountKey) {
        if (attemptedKey == key) return
        val requestGeneration = ++generation
        attemptedKey = key
        state = CloudHomeRecommendationState.Loading
        try {
            val recommendations = music.recommendations()
            if (requestGeneration != generation) return
            state = CloudHomeRecommendationState.Loaded(
                type = recommendations.type,
                tracks = recommendations.tracks.map { it.toMusicTrack() },
            )
        } catch (cancelled: CancellationException) {
            if (requestGeneration == generation) {
                attemptedKey = null
                state = CloudHomeRecommendationState.Loading
            }
            throw cancelled
        } catch (_: Exception) {
            if (requestGeneration != generation) return
            state = CloudHomeRecommendationState.Failed
        }
    }
}

internal sealed interface CloudSongRadioState {
    data object Loading : CloudSongRadioState

    data class Loaded(
        val tracks: List<MusicTrack>,
    ) : CloudSongRadioState

    data object Failed : CloudSongRadioState
}

internal class CloudSongRadioController(
    private val music: CloudMusicRepository,
) {
    var state by mutableStateOf<CloudSongRadioState>(CloudSongRadioState.Loading)
        private set

    var retryToken by mutableIntStateOf(0)
        private set

    private var generation = 0L
    private var attemptedKey: CloudHomeAccountKey? = null

    fun retry() {
        attemptedKey = null
        state = CloudSongRadioState.Loading
        retryToken++
    }

    fun refresh() {
        retry()
    }

    suspend fun load(key: CloudHomeAccountKey) {
        if (attemptedKey == key) return
        val requestGeneration = ++generation
        attemptedKey = key
        state = CloudSongRadioState.Loading
        try {
            val tracks = music.songRadio()
            if (requestGeneration != generation) return
            state = CloudSongRadioState.Loaded(tracks.map { it.toMusicTrack() })
        } catch (cancelled: CancellationException) {
            if (requestGeneration == generation) {
                attemptedKey = null
                state = CloudSongRadioState.Loading
            }
            throw cancelled
        } catch (_: Exception) {
            if (requestGeneration != generation) return
            state = CloudSongRadioState.Failed
        }
    }
}

internal sealed interface CloudRecommendedPlaylistsState {
    data object Loading : CloudRecommendedPlaylistsState

    data class Loaded(
        val playlists: List<CloudPlaylist>,
    ) : CloudRecommendedPlaylistsState

    data object Failed : CloudRecommendedPlaylistsState
}

internal class CloudRecommendedPlaylistsController(
    private val music: CloudMusicRepository,
) {
    var state by mutableStateOf<CloudRecommendedPlaylistsState>(
        CloudRecommendedPlaylistsState.Loading,
    )
        private set

    var retryToken by mutableIntStateOf(0)
        private set

    private var generation = 0L
    private var attemptedKey: CloudHomeAccountKey? = null

    fun retry() {
        attemptedKey = null
        state = CloudRecommendedPlaylistsState.Loading
        retryToken++
    }

    suspend fun load(key: CloudHomeAccountKey) {
        if (attemptedKey == key) return
        val requestGeneration = ++generation
        attemptedKey = key
        state = CloudRecommendedPlaylistsState.Loading
        try {
            val playlists = music.recommendedPlaylists()
            if (requestGeneration != generation) return
            state = CloudRecommendedPlaylistsState.Loaded(playlists)
        } catch (cancelled: CancellationException) {
            if (requestGeneration == generation) {
                attemptedKey = null
                state = CloudRecommendedPlaylistsState.Loading
            }
            throw cancelled
        } catch (_: Exception) {
            if (requestGeneration != generation) return
            state = CloudRecommendedPlaylistsState.Failed
        }
    }
}

/** NetEase chart playlists (排行榜) shown as a horizontal row on Home. */
internal class CloudChartPlaylistsController(
    private val music: CloudMusicRepository,
) {
    var state by mutableStateOf<CloudRecommendedPlaylistsState>(
        CloudRecommendedPlaylistsState.Loading,
    )
        private set

    var retryToken by mutableIntStateOf(0)
        private set

    private var generation = 0L
    private var attemptedKey: CloudHomeAccountKey? = null

    fun retry() {
        attemptedKey = null
        state = CloudRecommendedPlaylistsState.Loading
        retryToken++
    }

    suspend fun load(key: CloudHomeAccountKey) {
        if (attemptedKey == key) return
        val requestGeneration = ++generation
        attemptedKey = key
        state = CloudRecommendedPlaylistsState.Loading
        try {
            val playlists = music.explorePlaylists("排行榜", 12)
            if (requestGeneration != generation) return
            state = CloudRecommendedPlaylistsState.Loaded(playlists)
        } catch (cancelled: CancellationException) {
            if (requestGeneration == generation) {
                attemptedKey = null
                state = CloudRecommendedPlaylistsState.Loading
            }
            throw cancelled
        } catch (_: Exception) {
            if (requestGeneration != generation) return
            state = CloudRecommendedPlaylistsState.Failed
        }
    }
}

@Composable
internal fun rememberCloudHomeAccountKey(): CloudHomeAccountKey {
    val context = LocalContext.current.applicationContext
    val cloud = remember(context) {
        (context as MeloxApplication).cloud
    }
    val authState by cloud.auth.state.collectAsStateWithLifecycle()
    return remember(authState.active?.id, authState.revision) {
        CloudHomeAccountKey(authState.active?.id, authState.revision)
    }
}

@Composable
private fun rememberCloudHomeEnvironment(): Pair<CloudMusicRepository, CloudHomeAccountKey> {
    val context = LocalContext.current.applicationContext
    val cloud = remember(context) {
        (context as MeloxApplication).cloud
    }
    return cloud.music to rememberCloudHomeAccountKey()
}

@Composable
internal fun rememberCloudHomeRecommendations(): CloudHomeRecommendationController {
    val (music, accountKey) = rememberCloudHomeEnvironment()
    val controller = remember(music, accountKey) { CloudHomeRecommendationController(music) }
    val retryToken = controller.retryToken
    LaunchedEffect(accountKey, retryToken) {
        controller.load(accountKey)
    }
    return controller
}

@Composable
internal fun rememberCloudSongRadio(): CloudSongRadioController {
    val (music, accountKey) = rememberCloudHomeEnvironment()
    val controller = remember(music, accountKey) { CloudSongRadioController(music) }
    val retryToken = controller.retryToken
    LaunchedEffect(accountKey, retryToken) {
        controller.load(accountKey)
    }
    return controller
}

@Composable
internal fun rememberCloudRecommendedPlaylists(): CloudRecommendedPlaylistsController {
    val (music, accountKey) = rememberCloudHomeEnvironment()
    val controller = remember(music, accountKey) { CloudRecommendedPlaylistsController(music) }
    val retryToken = controller.retryToken
    LaunchedEffect(accountKey, retryToken) {
        controller.load(accountKey)
    }
    return controller
}

/** Generic horizontal track row on Home (新歌 / 播客). Failures simply hide the section. */
internal class CloudHomeTrackRowController(
    private val music: CloudMusicRepository,
    private val loader: suspend (CloudMusicRepository) -> List<CloudTrack>,
) {
    var state by mutableStateOf<CloudSongRadioState>(CloudSongRadioState.Loading)
        private set

    var retryToken by mutableIntStateOf(0)
        private set

    private var generation = 0L
    private var attemptedKey: CloudHomeAccountKey? = null

    fun retry() {
        attemptedKey = null
        state = CloudSongRadioState.Loading
        retryToken++
    }

    suspend fun load(key: CloudHomeAccountKey) {
        if (attemptedKey == key) return
        val requestGeneration = ++generation
        attemptedKey = key
        state = CloudSongRadioState.Loading
        try {
            val tracks = loader(music)
            if (requestGeneration != generation) return
            state = CloudSongRadioState.Loaded(tracks.map { it.toMusicTrack() })
        } catch (cancelled: CancellationException) {
            if (requestGeneration == generation) {
                attemptedKey = null
                state = CloudSongRadioState.Loading
            }
            throw cancelled
        } catch (_: Exception) {
            if (requestGeneration != generation) return
            state = CloudSongRadioState.Failed
        }
    }
}

@Composable
internal fun rememberCloudHomeAccountNickname(): String? {
    val context = LocalContext.current.applicationContext
    val cloud = remember(context) {
        (context as MeloxApplication).cloud
    }
    val authState by cloud.auth.state.collectAsStateWithLifecycle()
    return authState.active?.nickname
}

@Composable
internal fun rememberCloudHomeTrackRow(
    tag: String,
    loader: suspend (CloudMusicRepository) -> List<CloudTrack>,
): CloudHomeTrackRowController {
    val (music, accountKey) = rememberCloudHomeEnvironment()
    val controller = remember(music, accountKey, tag) { CloudHomeTrackRowController(music, loader) }
    val retryToken = controller.retryToken
    LaunchedEffect(accountKey, retryToken) {
        controller.load(accountKey)
    }
    return controller
}

@Composable
internal fun rememberCloudChartPlaylists(): CloudChartPlaylistsController {
    val (music, accountKey) = rememberCloudHomeEnvironment()
    val controller = remember(music, accountKey) { CloudChartPlaylistsController(music) }
    val retryToken = controller.retryToken
    LaunchedEffect(accountKey, retryToken) {
        controller.load(accountKey)
    }
    return controller
}
