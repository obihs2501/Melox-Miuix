package com.melox.player.ui.screen.playlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melox.cloud.api.CloudPlaylist
import com.melox.player.MeloxApplication
import com.melox.player.data.playlist.PlaylistSortConfig
import com.melox.player.data.playlist.cloudPlaylistAsLocalPlaylist
import com.melox.player.model.MusicTrack
import com.melox.player.model.QueueInsertion

@Composable
fun CloudPlaylistDetailScreen(
    playlist: CloudPlaylist,
    currentTrackId: Long?,
    currentTrackContentUri: String?,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    selectionExitRequest: Int,
    onSelectionModeChange: (Boolean) -> Unit,
    onTrackClick: (List<MusicTrack>, Int) -> Unit,
    onShufflePlay: (List<MusicTrack>) -> Unit,
    onAddToQueue: (List<MusicTrack>, QueueInsertion, () -> Unit) -> Unit,
    onAddToPlaylist: (MusicTrack) -> Unit,
    miniPlayerTop: Float? = null,
    playerContentBounds: Rect = Rect.Zero,
) {
    val context = LocalContext.current
    val cloud = remember(context) {
        (context.applicationContext as MeloxApplication).cloud
    }
    val authState by cloud.auth.state.collectAsStateWithLifecycle()
    val accountKey = authState.active?.let { it.id to authState.revision }
    val scope = rememberCoroutineScope()
    val state = remember(playlist.id, cloud.music, accountKey) {
        CloudPlaylistDetailState(playlist.id, cloud.music, scope)
    }
    LaunchedEffect(accountKey) {
        if (accountKey == null) state.clear() else state.reload()
    }
    DisposableEffect(state) {
        onDispose { state.clear() }
    }
    var sortConfig by remember(playlist.id) { mutableStateOf(PlaylistSortConfig()) }
    val localPlaylist = remember(playlist, state.tracks) {
        cloudPlaylistAsLocalPlaylist(playlist, state.tracks)
    }
    PlaylistDetailScreen(
        playlist = localPlaylist,
        libraryTracks = emptyList(),
        readableContentUris = emptySet(),
        currentTrackId = currentTrackId,
        artistGroups = emptyList(),
        bottomContentPadding = bottomContentPadding,
        onBack = onBack,
        selectionExitRequest = selectionExitRequest,
        onSelectionModeChange = onSelectionModeChange,
        onTrackClick = onTrackClick,
        onShufflePlay = onShufflePlay,
        onAddToQueue = onAddToQueue,
        onAddToPlaylist = onAddToPlaylist,
        onGoToAlbum = { _ -> },
        onGoToArtist = { _ -> },
        onExternalEditReturned = { _ -> },
        showMusicTagEditor = false,
        showLyricoEditor = false,
        showLunaBeatEditor = false,
        showSaltAudioEditor = false,
        showSaltAudioAnalyzer = false,
        onRename = {},
        onSetCustomCover = { false },
        onDelete = {},
        onRemoveEntries = {},
        onMoveEntry = { false },
        sortConfig = sortConfig,
        onSortConfigChange = { sortConfig = it },
        currentTrackContentUri = currentTrackContentUri,
        miniPlayerTop = miniPlayerTop,
        playerContentBounds = playerContentBounds,
        readOnly = true,
        loading = (!state.loaded && accountKey != null) ||
            (state.loading && state.tracks.isEmpty()),
        loadError = state.failed && state.tracks.isEmpty(),
        onRetry = state::retry,
        hasMore = state.hasMore,
        loadingMore = state.loadingMore,
        loadMoreError = state.loadMoreFailed,
        onLoadMore = state::loadMore,
    )
}
