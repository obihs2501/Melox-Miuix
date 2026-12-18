package com.melox.player.ui.screen.library

import com.melox.player.ui.component.filledMusic1
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.toImageVector
import com.melox.player.ui.component.adjustPadding
import com.melox.player.ui.component.rememberBlurBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

import com.melox.player.ui.component.LocalGlassSearchQuery
import com.melox.player.ui.component.LocalPageAlphabetIndexPadding
import com.melox.player.ui.component.library.MusicLocationAction
import com.melox.player.ui.component.library.PreserveSortScrollPosition

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import com.melox.player.ui.component.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.melox.player.R
import com.melox.player.cloud.cloudSongId
import com.melox.player.data.library.ArtistGroup
import com.melox.player.data.library.MusicSortConfig
import com.melox.player.data.library.MusicSortField
import com.melox.player.model.MusicTrack
import com.melox.player.model.QueueInsertion
import com.melox.player.model.ScanStatus
import com.melox.player.ui.component.library.AlphabetSections
import com.melox.player.ui.component.library.AlphabetSideBar
import com.melox.player.ui.component.library.MusicTrackRow
import com.melox.player.ui.component.library.TrackActionsOverlay
import com.melox.player.ui.component.library.toggleTrackSelection
import com.melox.player.ui.component.library.offsetSectionIndices
import com.melox.player.ui.screen.playlist.CloudTrackActionsOverlay
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import com.melox.player.ui.component.Icon
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.RefreshState
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberPullToRefreshState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.melox.player.ui.component.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun MusicListScreen(
    onTrackClick: (List<MusicTrack>, Int) -> Unit,
    displayedTracks: List<MusicTrack>,
    queueTracks: List<MusicTrack> = displayedTracks,
    sectionIndexMap: Map<String, Int>,
    scanStatus: ScanStatus,
    currentTrackId: Long?,
    query: String,
    sortConfig: MusicSortConfig,
    onAddToQueue: (List<MusicTrack>, QueueInsertion, () -> Unit) -> Unit,
    onAddToPlaylist: (MusicTrack) -> Unit,
    onGoToAlbum: (MusicTrack) -> Unit,
    artistGroups: List<ArtistGroup>,
    onGoToArtist: (ArtistGroup) -> Unit,
    onExternalEditReturned: (Long) -> Unit,
    showMusicTagEditor: Boolean,
    showLyricoEditor: Boolean,
    showLunaBeatEditor: Boolean,
    showSaltAudioEditor: Boolean,
    showSaltAudioAnalyzer: Boolean,
    scrollBehavior: ScrollBehavior,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    topContentSpacing: Dp = 12.dp,
    showIndex: Boolean = true,
    selectionMode: Boolean = false,
    selectedTrackUris: Set<String> = emptySet(),
    onSelectionChange: ((Set<String>) -> Unit)? = null,
    onSelectionModeChange: ((Boolean) -> Unit)? = null,
    showLocateAction: Boolean = false,
    currentTrackContentUri: String? = null,
    miniPlayerTop: Float? = null,
    playerContentBounds: Rect = Rect.Zero,
    leadingItemCount: Int = 0,
    leadingContent: LazyListScope.() -> Unit = {},
    emptyContent: (@Composable (Modifier) -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    cloudSearchEnabled: Boolean = false,
    onSearchQueryChange: ((String) -> Unit)? = null,
) {
    val searchDraft = LocalGlassSearchQuery.current
    val showingSearchResults = searchDraft != null
    val cloudSearchActive = cloudSearchEnabled && showingSearchResults
    val cloudSearchQuery = if (cloudSearchActive) searchDraft.orEmpty().trim() else ""
    val cloudSearchState = rememberCloudSearchState(
        enabled = cloudSearchActive && cloudSearchQuery.isNotEmpty(),
        query = cloudSearchQuery,
    )
    val cloudTracks = cloudSearchState
        ?.takeIf { it.query == cloudSearchQuery }
        ?.tracks
        .orEmpty()
    val localSearchTracks = if (cloudSearchActive) {
        if (query.trim() == cloudSearchQuery) displayedTracks else emptyList()
    } else {
        displayedTracks
    }
    val searchListTracks = if (cloudSearchActive && cloudSearchQuery.isNotEmpty()) {
        remember(localSearchTracks, cloudTracks) {
            mergeCloudSearchTracks(localSearchTracks, cloudTracks)
        }
    } else {
        displayedTracks
    }
    LaunchedEffect(cloudSearchActive, cloudSearchQuery) {
        if (cloudSearchActive && cloudSearchQuery.isNotEmpty()) {
            delay(500)
            CloudSearchHistory.record(cloudSearchQuery)
        }
    }
    val selectionAllowed = !showingSearchResults
    val selectingTracks = selectionAllowed && selectionMode
    val density = LocalDensity.current
    val locateActionSize = ButtonDefaults.MinHeight
    val trackIndex = if (showLocateAction && currentTrackContentUri != null) {
        remember(displayedTracks, currentTrackContentUri) {
            displayedTracks.indexOfFirst { it.contentUri == currentTrackContentUri }
        }
    } else -1
    val currentIndex = if (trackIndex < 0) -1 else trackIndex + leadingItemCount
    val listSectionIndexMap = remember(sectionIndexMap, leadingItemCount) {
        offsetSectionIndices(sectionIndexMap, leadingItemCount)
    }
    val showAlphabetIndex = showIndex &&
        displayedTracks.isNotEmpty() &&
        (
            sortConfig.field == MusicSortField.TITLE ||
                sortConfig.field == MusicSortField.ARTIST ||
                sortConfig.field == MusicSortField.FILE_NAME
        ) &&
        query.isBlank()
    val locateTop = miniPlayerTop?.takeIf {
        showLocateAction && currentIndex >= 0 && !selectingTracks && playerContentBounds.width > 0f
    }
    val locateActionVisible = locateTop != null
    val locateBottomPadding = locateTop?.let {
        with(density) {
            (playerContentBounds.bottom - it).coerceAtLeast(0f).toDp()
        } + 12.dp + locateActionSize
    } ?: 0.dp
    PreserveSortScrollPosition(
        sortKey = sortConfig,
        query = if (cloudSearchActive) cloudSearchQuery else query,
        itemCount = searchListTracks.size + leadingItemCount,
        scrollState = listState,
    ) {
        listState.requestScrollToItem(
            listState.firstVisibleItemIndex,
            listState.firstVisibleItemScrollOffset,
        )
    }
    var selectedTrack by remember { mutableStateOf<MusicTrack?>(null) }
    val listContentPadding = contentPadding.adjustPadding(
        start = { if (onRefresh == null) it else 0.dp },
        top = { it + topContentSpacing },
        end = { if (onRefresh == null) it else 0.dp },
        bottom = { maxOf(it, locateBottomPadding) + 12.dp },
    )
    val sections = remember(sortConfig.descending) {
        if (sortConfig.descending) AlphabetSections.asReversed() else AlphabetSections
    }
    if (selectionAllowed && selectedTrackUris.isNotEmpty()) {
        val displayedTrackUris = remember(displayedTracks) {
            displayedTracks.mapTo(HashSet(), MusicTrack::contentUri)
        }
        LaunchedEffect(displayedTrackUris, selectedTrackUris) {
            val retainedSelection = selectedTrackUris intersect displayedTrackUris
            if (retainedSelection != selectedTrackUris) {
                onSelectionChange?.invoke(retainedSelection)
            }
        }
    }

    var locationCaptureCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var locationContentComposed by remember { mutableStateOf(false) }
    val locationBackdrop = if (showLocateAction && (locateActionVisible || locationContentComposed)) {
        rememberBlurBackdrop(captureCoordinates = { locationCaptureCoordinates })
    } else null
    val renderTrackRow: @Composable (
        index: Int,
        track: MusicTrack,
        tracksForSelection: List<MusicTrack>,
        selectionQuery: String,
    ) -> Unit = { index, track, tracksForSelection, selectionQuery ->
        MusicTrackRow(
            track = track,
            isCurrent = track.id == currentTrackId ||
                (currentTrackContentUri != null && track.contentUri == currentTrackContentUri),
            onClick = {
                if (selectingTracks) {
                    onSelectionChange?.invoke(
                        toggleTrackSelection(selectedTrackUris, track.contentUri),
                    )
                } else {
                    if (cloudSearchActive && cloudSearchQuery.isNotEmpty()) {
                        CloudSearchHistory.record(cloudSearchQuery)
                    }
                    resolveMusicPlaybackSelection(
                        displayedTracks = tracksForSelection,
                        queueTracks = queueTracks,
                        query = selectionQuery,
                        selectedIndex = index,
                    )?.let { (playbackTracks, playbackIndex) ->
                        onTrackClick(playbackTracks, playbackIndex)
                    }
                }
            },
            onMoreClick = { selectedTrack = track },
            selectionMode = selectingTracks,
            selected = track.contentUri in selectedTrackUris,
            onLongClick = onSelectionChange?.takeIf { selectionAllowed }?.let { selectionChange ->
                {
                    selectedTrack = null
                    onSelectionModeChange?.invoke(true)
                    selectionChange(selectedTrackUris + track.contentUri)
                }
            },
        )
    }
    val listContent: @Composable () -> Unit = {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .then(locationBackdrop?.let {
                    Modifier.onGloballyPositioned { coordinates -> locationCaptureCoordinates = coordinates }.layerBackdrop(it)
                } ?: Modifier)
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior = scrollBehavior)
                .then(
                    if (onRefresh == null) {
                        Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
                    } else {
                        Modifier
                    },
                ),
            state = listState,
            contentPadding = listContentPadding,
            overscrollEffect = null,
        ) {
            leadingContent()
            if (cloudSearchActive) {
                if (cloudSearchQuery.isEmpty()) {
                    val history = CloudSearchHistory.queries
                    if (history.isNotEmpty()) {
                        item(key = "cloud_search_history_header", contentType = "section_title") {
                            CloudSearchHistoryHeader(onClear = { CloudSearchHistory.clear() })
                        }
                        items(
                            items = history,
                            key = { "cloud_search_history:$it" },
                            contentType = { "cloud_search_history" },
                        ) { entry ->
                            CloudSearchHistoryRow(
                                query = entry,
                                onClick = { onSearchQueryChange?.invoke(entry) },
                            )
                        }
                    }
                } else {
                    val state = cloudSearchState?.takeIf { it.query == cloudSearchQuery }
                    val loadingInitial = state == null || state.loading
                    val initialFailed = state?.failed == true
                    val completedInitial = state?.loaded == true
                    val hasMore = state?.hasMore == true
                    val loadingMore = state?.loadingMore == true
                    val loadMoreFailed = state?.loadMoreFailed == true
                    if (searchListTracks.isNotEmpty()) {
                        itemsIndexed(
                            items = searchListTracks,
                            key = { _, track -> cloudSearchTrackKey(track) },
                            contentType = { _, _ -> "track" },
                        ) { index, track ->
                            renderTrackRow(index, track, searchListTracks, cloudSearchQuery)
                        }
                        when {
                            loadingInitial || loadingMore -> item(key = "cloud_search_loading_footer") {
                                CloudSearchLoadingItem()
                            }

                            initialFailed || loadMoreFailed -> item(key = "cloud_search_error_footer") {
                                CloudSearchErrorItem(
                                    message = stringResource(R.string.cloud_search_load_failed),
                                    retryLabel = stringResource(R.string.cloud_search_retry),
                                    onRetry = { state?.retry() },
                                )
                            }

                            hasMore -> item(key = "cloud_search_more_footer") {
                                LaunchedEffect(cloudSearchQuery, searchListTracks.size, hasMore) {
                                    state?.loadMore()
                                }
                                CloudSearchLoadingItem()
                            }
                        }
                    } else {
                        when {
                            loadingInitial -> item(key = "cloud_search_loading") {
                                CloudSearchLoadingItem()
                            }

                            initialFailed -> item(key = "cloud_search_error") {
                                CloudSearchErrorItem(
                                    message = stringResource(R.string.cloud_search_load_failed),
                                    retryLabel = stringResource(R.string.cloud_search_retry),
                                    onRetry = { state?.retry() },
                                )
                            }

                            completedInitial -> item(key = "cloud_search_empty", contentType = "empty") {
                                Box(
                                    modifier = Modifier.fillParentMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    MusicLibraryEmptyMessage(
                                        icon = filledMusic1,
                                        text = stringResource(R.string.cloud_search_empty),
                                    )
                                }
                            }

                            else -> item(key = "cloud_search_loading") {
                                CloudSearchLoadingItem()
                            }
                        }
                    }
                }
            } else if (displayedTracks.isEmpty() && leadingItemCount == 0 && !showingSearchResults) {
                item(key = "empty_music", contentType = "empty") {
                    val emptyModifier = Modifier.fillParentMaxSize()
                    if (emptyContent != null) {
                        emptyContent(emptyModifier)
                    } else {
                        EmptyMusicState(
                            scanStatus = scanStatus,
                            query = query,
                            modifier = emptyModifier,
                        )
                    }
                }
            } else {
                itemsIndexed(
                    items = displayedTracks,
                    key = { _, track -> track.id },
                    contentType = { _, _ -> "track" },
                ) { index, track ->
                    renderTrackRow(index, track, displayedTracks, query)
                }
            }
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
    ) {
        if (onRefresh != null) {
            val pullToRefreshState = rememberPullToRefreshState()
            PullToRefresh(
                isRefreshing = shouldKeepMusicPullRefreshing(scanStatus, pullToRefreshState.refreshState),
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize().padding(
                    contentPadding.adjustPadding(top = { 0.dp }, bottom = { 0.dp }),
                ),
                pullToRefreshState = pullToRefreshState,
                contentPadding = listContentPadding,
                topAppBarScrollBehavior = scrollBehavior,
                refreshTexts = listOf(
                    stringResource(R.string.music_pull_to_refresh),
                    stringResource(R.string.music_release_to_refresh),
                    stringResource(R.string.music_refreshing),
                    stringResource(R.string.music_refresh_complete),
                ),
                content = listContent,
            )
        } else {
            listContent()
        }

        if (showAlphabetIndex) {
            AlphabetSideBar(
                contentPadding = LocalPageAlphabetIndexPadding.current,
                sectionIndexMap = listSectionIndexMap,
                itemCount = displayedTracks.size + leadingItemCount,
                scrollStateKey = listState,
                isAtTarget = { targetIndex ->
                    listState.firstVisibleItemIndex == targetIndex &&
                        listState.firstVisibleItemScrollOffset == 0
                },
                scrollToItem = listState::scrollToItem,
                sections = sections,
                canScrollBackward = { listState.canScrollBackward },
                scrollBehavior = scrollBehavior,
                modifier = Modifier
                    .align(Alignment.TopEnd)
            )
        }
        if (showLocateAction) {
            MusicLocationAction(
                visible = locateActionVisible,
                onContentComposed = { locationContentComposed = it },
                currentIndex = currentIndex,
                listState = listState,
                scrollBehavior = scrollBehavior,
                miniPlayerTop = miniPlayerTop,
                contentPadding = contentPadding,
                backdrop = locationBackdrop,
                alphabetIndexVisible = showAlphabetIndex,
            )
        }
    }

    if (selectedTrack?.contentUri?.cloudSongId() != null) {
        CloudTrackActionsOverlay(
            track = selectedTrack,
            onDismiss = { selectedTrack = null },
            onAddToQueue = onAddToQueue,
            onAddToPlaylist = onAddToPlaylist,
        )
    } else {
        TrackActionsOverlay(
            track = selectedTrack,
            onDismiss = { selectedTrack = null },
            onAddToQueue = onAddToQueue,
            onAddToPlaylist = onAddToPlaylist,
            onGoToAlbum = onGoToAlbum,
            artistGroups = artistGroups,
            onGoToArtist = onGoToArtist,
            onExternalEditReturned = onExternalEditReturned,
            showMusicTagEditor = showMusicTagEditor,
            showLyricoEditor = showLyricoEditor,
            showLunaBeatEditor = showLunaBeatEditor,
            showSaltAudioEditor = showSaltAudioEditor,
            showSaltAudioAnalyzer = showSaltAudioAnalyzer,
        )
    }
}

// Only a real pull may open the native indicator; startup scans stay silent.
internal fun shouldKeepMusicPullRefreshing(
    scanStatus: ScanStatus,
    refreshState: RefreshState,
): Boolean = scanStatus is ScanStatus.Scanning && refreshState != RefreshState.Idle

internal fun resolveMusicPlaybackSelection(
    displayedTracks: List<MusicTrack>,
    queueTracks: List<MusicTrack>,
    query: String,
    selectedIndex: Int,
): Pair<List<MusicTrack>, Int>? {
    val selectedTrack = displayedTracks.getOrNull(selectedIndex) ?: return null
    val preferredQueue = if (query.isNotBlank() && queueTracks.isNotEmpty()) {
        queueTracks
    } else {
        displayedTracks
    }
    val preferredIndex = preferredQueue.indexOfSelectedTrack(selectedTrack)
    if (preferredIndex >= 0) return preferredQueue to preferredIndex
    if (preferredQueue !== displayedTracks) {
        val displayedIndex = displayedTracks.indexOfSelectedTrack(selectedTrack)
        if (displayedIndex >= 0) return displayedTracks to displayedIndex
    }
    return null
}

private fun List<MusicTrack>.indexOfSelectedTrack(selectedTrack: MusicTrack): Int {
    val byUri = indexOfFirst { it.contentUri == selectedTrack.contentUri }
    if (byUri >= 0) return byUri
    return indexOfFirst { it.id == selectedTrack.id }
}

@Composable
private fun EmptyMusicState(
    scanStatus: ScanStatus,
    modifier: Modifier = Modifier,
    query: String = "",
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        when (scanStatus.toMusicLibraryPlaceholder()) {
            MusicLibraryPlaceholder.Loading -> InfiniteProgressIndicator(
                color = MiuixTheme.colorScheme.onSurface,
            )

            MusicLibraryPlaceholder.Error,
            MusicLibraryPlaceholder.Empty,
            -> MusicLibraryEmptyMessage(
                icon = filledMusic1,
                text = when {
                    query.isNotBlank() -> stringResource(R.string.music_no_search_results)
                    scanStatus is ScanStatus.Error -> stringResource(R.string.music_scan_failed)
                    else -> stringResource(R.string.music_empty_after_scan)
                },
            )
        }
    }
}

@Composable
internal fun MusicLibraryEmptyState(
    scanStatus: ScanStatus,
    query: String,
    emptyMessageRes: Int,
    noSearchResultsRes: Int,
    icon: ImageVector,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        when (scanStatus.toMusicLibraryPlaceholder()) {
            MusicLibraryPlaceholder.Loading -> InfiniteProgressIndicator(
                color = MiuixTheme.colorScheme.onSurface,
            )

            MusicLibraryPlaceholder.Error,
            MusicLibraryPlaceholder.Empty,
            -> MusicLibraryEmptyMessage(
                icon = icon,
                text = stringResource(
                    if (query.isBlank()) emptyMessageRes else noSearchResultsRes,
                ),
            )
        }
    }
}

@Composable
internal fun MusicLibraryEmptyMessage(
    icon: ImageVector,
    text: String,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.disabledOnSecondaryVariant,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = text,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

internal enum class MusicLibraryPlaceholder {
    Loading,
    Empty,
    Error,
}

internal fun ScanStatus.toMusicLibraryPlaceholder(): MusicLibraryPlaceholder = when (this) {
    ScanStatus.Idle -> MusicLibraryPlaceholder.Empty
    ScanStatus.Scanning -> MusicLibraryPlaceholder.Loading

    ScanStatus.PermissionRequired -> MusicLibraryPlaceholder.Empty
    is ScanStatus.Success -> MusicLibraryPlaceholder.Empty
    is ScanStatus.Error -> MusicLibraryPlaceholder.Error
}
