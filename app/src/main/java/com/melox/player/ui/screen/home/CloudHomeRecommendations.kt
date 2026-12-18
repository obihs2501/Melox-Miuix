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

@Composable
internal fun rememberCloudHomeRecommendations(): CloudHomeRecommendationController {
    val context = LocalContext.current.applicationContext
    val cloud = remember(context) {
        (context as MeloxApplication).cloud
    }
    val authState by cloud.auth.state.collectAsStateWithLifecycle()
    val accountKey = remember(authState.active?.id, authState.revision) {
        CloudHomeAccountKey(authState.active?.id, authState.revision)
    }
    val controller = remember(cloud, accountKey) { CloudHomeRecommendationController(cloud.music) }
    val retryToken = controller.retryToken
    LaunchedEffect(accountKey, retryToken) {
        controller.load(accountKey)
    }
    return controller
}
