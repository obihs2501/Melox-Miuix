package com.melox.player.ui.screen.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import com.melox.cloud.api.CloudMusicRepository
import com.melox.player.MeloxApplication
import com.melox.player.R
import com.melox.player.cloud.cloudSongId
import com.melox.player.cloud.toMusicTrack
import com.melox.player.data.playlist.nextCloudOffset
import com.melox.player.model.MusicTrack
import com.melox.player.ui.component.PageCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * "我喜欢的音乐": the special NetEase playlist (specialType == 5) keeps the canonical order,
 * while like/unlike changes observed through [CloudMusicRepository.likedIds] are folded in.
 */
internal class CloudLikedSongsState(
    private val music: CloudMusicRepository,
    private val scope: CoroutineScope,
    signedIn: Boolean,
) {
    var signedIn by mutableStateOf(signedIn)
        private set
    var loginExpired by mutableStateOf(false)
        private set
    var likedPlaylistId by mutableStateOf<Long?>(null)
        private set
    var tracks by mutableStateOf<List<MusicTrack>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    private var generation = 0
    private var job: Job? = null
    private var lastLikedIds: Set<Long>? = null

    fun onSignedOut() {
        generation++
        job?.cancel()
        job = null
        signedIn = false
        loginExpired = false
        likedPlaylistId = null
        tracks = emptyList()
        loading = false
        loaded = false
        failed = false
        loadingMore = false
        lastLikedIds = null
    }

    /** Loads on first visit to a tab that shows liked songs. */
    fun ensureLoaded() {
        if (!signedIn || loading || loaded) return
        load(clear = true)
    }

    fun refresh() = load(clear = true)

    /** Drops songs that were unliked and reloads when new likes appeared elsewhere. */
    fun reconcileLikes(ids: Set<Long>) {
        val previous = lastLikedIds
        lastLikedIds = ids
        if (previous == null) return
        val removed = previous - ids
        if (removed.isNotEmpty() && tracks.isNotEmpty()) {
            tracks = tracks.filterNot { track ->
                val cloudId = track.contentUri.cloudSongId()
                cloudId != null && cloudId in removed
            }
        }
        if ((ids - previous).isNotEmpty() && loaded && signedIn && !loginExpired && job?.isActive != true) {
            load(clear = false)
        }
    }

    private fun load(clear: Boolean) {
        generation++
        job?.cancel()
        val requestGeneration = generation
        signedIn = true
        loginExpired = false
        failed = false
        loadingMore = false
        if (clear) {
            tracks = emptyList()
            loaded = false
            loading = true
        } else {
            loading = false
        }
        job = scope.launch {
            try {
                val playlistId = likedPlaylistId ?: findLikedPlaylist()
                if (requestGeneration != generation) return@launch
                likedPlaylistId = playlistId
                val collected = LinkedHashMap<String, MusicTrack>()
                var offset = 0
                while (true) {
                    val page = music.playlist(playlistId, offset = offset, limit = LIKED_SONGS_PAGE_SIZE)
                    if (requestGeneration != generation) return@launch
                    for (item in page.items) {
                        val track = item.toMusicTrack()
                        collected[track.contentUri] = track
                    }
                    tracks = collected.values.toList()
                    loaded = true
                    loading = false
                    val next = nextCloudOffset(offset, page.nextOffset)?.takeIf { page.items.isNotEmpty() }
                    if (next == null) break
                    loadingMore = true
                    offset = next
                }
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
                    loadingMore = false
                }
            }
        }
    }

    private suspend fun findLikedPlaylist(): Long {
        var offset = 0
        var pages = 0
        while (pages < LIKED_PLAYLIST_SEARCH_PAGES) {
            val page = music.playlists(offset = offset, limit = LIKED_PLAYLIST_PAGE_SIZE)
            page.items.firstOrNull { it.liked }?.let { return it.id }
            val next = nextCloudOffset(offset, page.nextOffset) ?: break
            offset = next
            pages++
        }
        throw CloudException(CloudError.Unavailable)
    }

    private companion object {
        const val LIKED_SONGS_PAGE_SIZE = 50
        const val LIKED_PLAYLIST_PAGE_SIZE = 50
        const val LIKED_PLAYLIST_SEARCH_PAGES = 4
    }
}

@Composable
internal fun rememberCloudLikedSongsState(): CloudLikedSongsState {
    val context = LocalContext.current
    val cloud = remember(context) {
        (context.applicationContext as MeloxApplication).cloud
    }
    val authState by cloud.auth.state.collectAsStateWithLifecycle()
    val accountKey = authState.active?.let { it.id to authState.revision }
    val scope = rememberCoroutineScope()
    val state = remember(cloud, accountKey) {
        CloudLikedSongsState(cloud.music, scope, signedIn = accountKey != null)
    }
    LaunchedEffect(accountKey, state, cloud.music) {
        snapshotFlow { cloud.music.likedIds.value to cloud.music.likesRevision.value }
            .collect { (ids, revision) ->
                if (accountKey != null && revision == accountKey.second) {
                    state.reconcileLikes(ids)
                }
            }
    }
    DisposableEffect(state) {
        onDispose { state.onSignedOut() }
    }
    return state
}

@Composable
internal fun LikedSongsHeader(
    count: Int,
    busy: Boolean,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val enabled = count > 0
    val shuffleInteraction = remember { MutableInteractionSource() }
    val playInteraction = remember { MutableInteractionSource() }
    PageCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        cornerRadius = 20.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.cloud_liked_title),
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (busy && count == 0) {
                        stringResource(R.string.cloud_liked_loading)
                    } else {
                        pluralStringResource(R.plurals.playlist_card_song_count, count, count)
                    },
                    modifier = Modifier.padding(top = 4.dp),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = stringResource(R.string.cloud_liked_shuffle),
                modifier = Modifier
                    .clickable(
                        interactionSource = shuffleInteraction,
                        indication = null,
                        enabled = enabled,
                        onClick = onShuffle,
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                style = MiuixTheme.textStyles.button,
                color = if (enabled) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.disabledOnSecondaryVariant,
                maxLines = 1,
            )
            Text(
                text = stringResource(R.string.cloud_liked_play_all),
                modifier = Modifier
                    .clickable(
                        interactionSource = playInteraction,
                        indication = null,
                        enabled = enabled,
                        onClick = onPlayAll,
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                style = MiuixTheme.textStyles.button,
                color = if (enabled) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.disabledOnSecondaryVariant,
                maxLines = 1,
            )
        }
    }
}
