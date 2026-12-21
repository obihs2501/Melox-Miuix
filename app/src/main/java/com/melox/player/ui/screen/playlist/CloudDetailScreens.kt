package com.melox.player.ui.screen.playlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melox.cloud.api.CloudAlbumDetail
import com.melox.cloud.api.CloudArtistDetail
import com.melox.player.MeloxApplication
import com.melox.player.data.playlist.PlaylistSortConfig
import com.melox.player.data.playlist.cloudMusicTracksAsLocalPlaylist
import com.melox.player.data.playlist.cloudTracksAsLocalPlaylist
import com.melox.player.model.MusicTrack
import com.melox.player.model.QueueInsertion
import com.melox.player.ui.screen.library.CloudArtistSongsState
import kotlinx.coroutines.CancellationException

@Composable
fun CloudAlbumDetailScreen(
    albumId: Long,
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
    var detail by remember(albumId, cloud.music, accountKey) { mutableStateOf<CloudAlbumDetail?>(null) }
    var loading by remember(albumId, cloud.music, accountKey) { mutableStateOf(true) }
    var failed by remember(albumId, cloud.music, accountKey) { mutableStateOf(false) }
    var retryKey by remember(albumId) { mutableIntStateOf(0) }
    LaunchedEffect(albumId, cloud.music, accountKey, retryKey) {
        loading = true
        failed = false
        try {
            val loaded = cloud.music.album(albumId)
            detail = loaded
            if (loaded == null) failed = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
    var sortConfig by remember(albumId) { mutableStateOf(PlaylistSortConfig()) }
    val tracks = detail?.tracks.orEmpty()
    val localPlaylist = remember(detail, albumId) {
        cloudTracksAsLocalPlaylist(
            id = "cloud-album:$albumId",
            name = detail?.album?.title.orEmpty(),
            tracks = tracks,
        )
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
        loading = loading && detail == null,
        loadError = failed && detail == null,
        onRetry = { retryKey++ },
    )
}

@Composable
fun CloudArtistDetailScreen(
    artistId: Long,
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
    val songs = remember(artistId, cloud.music, accountKey) {
        CloudArtistSongsState(cloud.music, scope)
    }
    var profile by remember(artistId, cloud.music, accountKey) { mutableStateOf<CloudArtistDetail?>(null) }
    LaunchedEffect(songs, artistId) {
        songs.load(artistId)
    }
    LaunchedEffect(artistId, cloud.music, accountKey) {
        profile = try {
            cloud.music.artistDetail(artistId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    DisposableEffect(songs) {
        onDispose { songs.clear() }
    }
    var sortConfig by remember(artistId) { mutableStateOf(PlaylistSortConfig()) }
    val localPlaylist = remember(songs.tracks, profile, artistId) {
        val title = profile?.name?.takeIf { it.isNotBlank() }
            ?: songs.tracks.firstOrNull()?.artist.orEmpty()
        cloudMusicTracksAsLocalPlaylist(
            id = "cloud-artist:$artistId",
            name = title,
            tracks = songs.tracks,
        )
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
        loading = songs.loading && songs.tracks.isEmpty(),
        loadError = songs.failed && songs.tracks.isEmpty(),
        onRetry = songs::retry,
        hasMore = songs.hasMore,
        loadingMore = songs.loadingMore,
        loadMoreError = songs.loadMoreFailed,
        onLoadMore = songs::loadMore,
    )
}
