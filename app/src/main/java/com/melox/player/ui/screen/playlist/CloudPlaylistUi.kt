package com.melox.player.ui.screen.playlist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import com.melox.cloud.api.CloudMusicRepository
import com.melox.cloud.api.CloudPlaylist
import com.melox.cloud.api.CloudTrack
import com.melox.player.MeloxApplication
import com.melox.player.R
import com.melox.player.data.playlist.CLOUD_PLAYLIST_PAGE_SIZE
import com.melox.player.data.playlist.appendCloudPlaylists
import com.melox.player.data.playlist.appendCloudTracks
import com.melox.player.data.playlist.nextCloudOffset
import com.melox.player.ui.component.Icon
import com.melox.player.ui.component.library.CloudPlaylistArtwork
import com.melox.player.ui.component.PageCard
import com.melox.player.ui.component.filledMusic1
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

internal class CloudPlaylistsState(
    private val music: CloudMusicRepository,
    private val scope: CoroutineScope,
) {
    var signedIn by mutableStateOf(false)
        private set
    var loginExpired by mutableStateOf(false)
        private set
    var playlists by mutableStateOf<List<CloudPlaylist>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var loadMoreFailed by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(false)
        private set
    private var nextOffset: Int? = null
    private var generation = 0
    private var job: Job? = null

    fun onSignedOut() {
        generation++
        job?.cancel()
        job = null
        signedIn = false
        loginExpired = false
        playlists = emptyList()
        loading = false
        loaded = false
        failed = false
        loadingMore = false
        loadMoreFailed = false
        hasMore = false
        nextOffset = null
    }

    fun refresh() {
        generation++
        job?.cancel()
        signedIn = true
        loginExpired = false
        playlists = emptyList()
        loaded = false
        failed = false
        loadingMore = false
        loadMoreFailed = false
        hasMore = false
        nextOffset = null
        request(offset = 0, initial = true)
    }

    fun loadMore() {
        if (loading || loadingMore || !hasMore || loginExpired) return
        val offset = nextOffset ?: return
        loadMoreFailed = false
        request(offset = offset, initial = false)
    }

    fun retry() {
        if (loginExpired || playlists.isEmpty()) refresh() else loadMore()
    }

    private fun request(offset: Int, initial: Boolean) {
        val requestGeneration = generation
        loginExpired = false
        if (initial) loading = true else loadingMore = true
        job = scope.launch {
            try {
                val page = music.playlists(offset = offset, limit = CLOUD_PLAYLIST_PAGE_SIZE)
                if (requestGeneration != generation) return@launch
                playlists = sortCloudPlaylists(appendCloudPlaylists(playlists, page.items))
                val next = nextCloudOffset(offset, page.nextOffset)
                nextOffset = next
                hasMore = next != null
                loaded = true
                failed = false
                loginExpired = false
                loadMoreFailed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (requestGeneration != generation) return@launch
                if ((failure as? CloudException)?.error == CloudError.LoginExpired) {
                    loginExpired = true
                }
                if (initial) {
                    failed = true
                    loaded = true
                } else {
                    loadMoreFailed = true
                }
            } finally {
                if (requestGeneration == generation) {
                    loading = false
                    loadingMore = false
                }
            }
        }
    }
}

@Composable
internal fun rememberCloudPlaylists(): CloudPlaylistsState {
    val context = LocalContext.current
    val cloud = remember(context) {
        (context.applicationContext as MeloxApplication).cloud
    }
    val authState by cloud.auth.state.collectAsStateWithLifecycle()
    val accountKey = authState.active?.let { it.id to authState.revision }
    val scope = rememberCoroutineScope()
    val state = remember(cloud, accountKey) { CloudPlaylistsState(cloud.music, scope) }
    LaunchedEffect(accountKey) {
        if (accountKey == null) state.onSignedOut() else state.refresh()
    }
    DisposableEffect(state) {
        onDispose { state.onSignedOut() }
    }
    return state
}

internal class CloudPlaylistDetailState(
    private val playlistId: Long,
    private val music: CloudMusicRepository,
    private val scope: CoroutineScope,
) {
    var tracks by mutableStateOf<List<CloudTrack>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var loadMoreFailed by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(false)
        private set
    private var nextOffset: Int? = null
    private var generation = 0
    private var job: Job? = null

    fun clear() {
        generation++
        job?.cancel()
        job = null
        tracks = emptyList()
        loading = false
        loaded = false
        failed = false
        loadingMore = false
        loadMoreFailed = false
        hasMore = false
        nextOffset = null
    }

    fun reload() {
        generation++
        job?.cancel()
        tracks = emptyList()
        loaded = false
        failed = false
        loadingMore = false
        loadMoreFailed = false
        hasMore = false
        nextOffset = null
        request(offset = 0, initial = true)
    }

    fun loadMore() {
        if (loading || loadingMore || !hasMore) return
        val offset = nextOffset ?: return
        loadMoreFailed = false
        request(offset = offset, initial = false)
    }

    fun retry() {
        if (tracks.isEmpty()) reload() else loadMore()
    }

    private fun request(offset: Int, initial: Boolean) {
        val requestGeneration = generation
        if (initial) loading = true else loadingMore = true
        job = scope.launch {
            try {
                val page = music.playlist(playlistId, offset = offset, limit = CLOUD_PLAYLIST_PAGE_SIZE)
                if (requestGeneration != generation) return@launch
                tracks = appendCloudTracks(tracks, page.items)
                val next = nextCloudOffset(offset, page.nextOffset)
                nextOffset = next
                hasMore = next != null
                loaded = true
                failed = false
                loadMoreFailed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requestGeneration != generation) return@launch
                if (initial) {
                    failed = true
                    loaded = true
                } else {
                    loadMoreFailed = true
                }
            } finally {
                if (requestGeneration == generation) {
                    loading = false
                    loadingMore = false
                }
            }
        }
    }
}

/** Stable liked-first ordering; items keep their server order within each group. */
internal fun sortCloudPlaylists(playlists: List<CloudPlaylist>): List<CloudPlaylist> =
    playlists.sortedWith(compareByDescending<CloudPlaylist> { it.liked })

@Composable
internal fun CloudPlaylistCard(
    playlist: CloudPlaylist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PageCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        insideMargin = PaddingValues(8.dp),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(3f / 2f)
                    .squircleClip(12.dp)
                    .background(MiuixTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = filledMusic1,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                    tint = MiuixTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.3f),
                )
                CloudPlaylistArtwork(
                    playlistId = playlist.id,
                    coverUrl = playlist.cover,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 12.dp,
                )
            }
            Text(
                text = playlist.title,
                modifier = Modifier.padding(start = 6.dp, top = 12.dp),
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (playlist.count > 0) {
                Text(
                    text = pluralStringResource(
                        R.plurals.playlist_card_song_count,
                        playlist.count,
                        playlist.count,
                    ),
                    modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 6.dp),
                    style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Spacer(Modifier.padding(bottom = 6.dp))
            }
        }
    }
}

@Composable
internal fun CloudPlaylistsLoadingCard(modifier: Modifier = Modifier) {
    PageCard(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        cornerRadius = 20.dp,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().height(72.dp),
            contentAlignment = Alignment.Center,
        ) {
            InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurface)
        }
    }
}

@Composable
internal fun CloudPlaylistsMessageCard(
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    PageCard(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        cornerRadius = 20.dp,
    ) {
        if (onAction != null && actionLabel != null) {
            BasicComponent(title = message, summary = actionLabel, onClick = onAction)
        } else {
            BasicComponent(title = message)
        }
    }
}

@Composable
internal fun CloudPlaylistsFooter(
    loadingMore: Boolean,
    loadMoreFailed: Boolean,
    hasMore: Boolean,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            loadingMore -> InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurface)
            loadMoreFailed -> Text(
                text = stringResource(R.string.cloud_playlists_retry),
                modifier = Modifier.clickable(onClick = onLoadMore).padding(12.dp),
                color = MiuixTheme.colorScheme.primary,
            )
            hasMore -> Text(
                text = stringResource(R.string.cloud_playlists_load_more),
                modifier = Modifier.clickable(onClick = onLoadMore).padding(12.dp),
                color = MiuixTheme.colorScheme.primary,
            )
        }
    }
}
