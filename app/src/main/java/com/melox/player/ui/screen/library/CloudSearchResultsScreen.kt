package com.melox.player.ui.screen.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.melox.player.R
import com.melox.player.cloud.cloudSongId
import com.melox.player.model.MusicTrack
import com.melox.player.model.QueueInsertion
import com.melox.player.ui.component.LazyColumn
import com.melox.player.ui.component.adjustPadding
import com.melox.player.ui.component.filledMusic1
import com.melox.player.ui.component.library.MusicTrackRow
import com.melox.player.ui.component.overScrollVertical
import com.melox.player.ui.screen.playlist.CloudTrackActionsOverlay
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * Online song search used by the Home and Library tabs while the glass search session is open.
 * Recent queries are shown while the field is empty; results page in as the footer scrolls into view.
 */
@Composable
internal fun CloudSearchResultsScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    listState: LazyListState,
    currentTrackId: Long?,
    currentTrackContentUri: String?,
    onTrackClick: (List<MusicTrack>, Int) -> Unit,
    onAddToQueue: (List<MusicTrack>, QueueInsertion, () -> Unit) -> Unit,
    onAddToPlaylist: (MusicTrack) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trimmedQuery = query.trim()
    val cloudSearchState = rememberCloudSearchState(
        enabled = trimmedQuery.isNotEmpty(),
        query = trimmedQuery,
    )
    val state = cloudSearchState?.takeIf { it.query == trimmedQuery }
    val tracks = state?.tracks.orEmpty()
    var selectedTrack by remember { mutableStateOf<MusicTrack?>(null) }
    LaunchedEffect(trimmedQuery) {
        if (trimmedQuery.isNotEmpty()) {
            delay(500)
            CloudSearchHistory.record(trimmedQuery)
        }
    }
    LazyColumn(
        state = listState,
        contentPadding = contentPadding.adjustPadding(
            top = { it + 12.dp },
            bottom = { it + 16.dp },
        ),
        modifier = modifier
            .fillMaxSize()
            .scrollEndHaptic()
            .overScrollVertical(scrollBehavior = scrollBehavior)
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        overscrollEffect = null,
    ) {
        if (trimmedQuery.isEmpty()) {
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
                        onClick = { onQueryChange(entry) },
                    )
                }
            }
        } else {
            val loadingInitial = state == null || state.loading
            val initialFailed = state?.failed == true
            val completedInitial = state?.loaded == true
            val hasMore = state?.hasMore == true
            val loadingMore = state?.loadingMore == true
            val loadMoreFailed = state?.loadMoreFailed == true
            if (tracks.isNotEmpty()) {
                itemsIndexed(
                    items = tracks,
                    key = { _, track -> cloudSearchTrackKey(track) },
                    contentType = { _, _ -> "track" },
                ) { index, track ->
                    MusicTrackRow(
                        track = track,
                        isCurrent = track.id == currentTrackId ||
                            (currentTrackContentUri != null && track.contentUri == currentTrackContentUri),
                        onClick = {
                            CloudSearchHistory.record(trimmedQuery)
                            onTrackClick(tracks, index)
                        },
                        onMoreClick = { selectedTrack = track },
                    )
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
                        LaunchedEffect(trimmedQuery, tracks.size, hasMore) {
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
    }
    if (selectedTrack?.contentUri?.cloudSongId() != null) {
        CloudTrackActionsOverlay(
            track = selectedTrack,
            onDismiss = { selectedTrack = null },
            onAddToQueue = onAddToQueue,
            onAddToPlaylist = onAddToPlaylist,
        )
    }
}
