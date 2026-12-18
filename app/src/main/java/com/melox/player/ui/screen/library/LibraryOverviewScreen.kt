package com.melox.player.ui.screen.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.melox.cloud.api.CloudPlaylist
import com.melox.player.R
import com.melox.player.ui.adaptiveWindowSize
import com.melox.player.ui.component.LazyColumn
import com.melox.player.ui.component.adjustPadding
import com.melox.player.ui.component.library.PlaylistGridHorizontalPadding
import com.melox.player.ui.component.library.gridViewportWidth
import com.melox.player.ui.component.library.playlistGridColumnCount
import com.melox.player.ui.component.library.responsiveGridColumnCount
import com.melox.player.ui.component.overScrollVertical
import com.melox.player.ui.screen.playlist.CloudPlaylistCard
import com.melox.player.ui.screen.playlist.CloudPlaylistsFooter
import com.melox.player.ui.screen.playlist.CloudPlaylistsLoadingCard
import com.melox.player.ui.screen.playlist.CloudPlaylistsMessageCard
import com.melox.player.ui.screen.playlist.CloudPlaylistsState
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
internal fun LibraryOverviewScreen(
    state: CloudPlaylistsState,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    onOpenAccount: () -> Unit,
    onCloudPlaylistClick: (CloudPlaylist) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val window = adaptiveWindowSize()
    val landscape = window.width > window.height
    val direction = LocalLayoutDirection.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val columns = playlistGridColumnCount(
            landscape = landscape,
            availableWidth = contentPadding.gridViewportWidth(maxWidth, direction),
        )
        LazyColumn(
            state = listState,
            contentPadding = contentPadding.adjustPadding(
                top = { it + 12.dp },
                bottom = { it + 16.dp },
            ),
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior = scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            overscrollEffect = null,
        ) {
            item(key = "cloud_library_title", contentType = "section_title") {
                CloudPlaylistLibraryHeader(
                    title = stringResource(R.string.cloud_library_title),
                    refreshLabel = stringResource(R.string.cloud_library_refresh),
                    refreshingLabel = stringResource(R.string.cloud_library_refreshing),
                    showRefresh = state.signedIn && !state.loginExpired,
                    refreshing = state.loading,
                    onRefresh = state::refresh,
                )
            }
            when {
                state.loginExpired -> item(key = "cloud_library_login_expired", contentType = "empty") {
                    CloudPlaylistsMessageCard(
                        message = stringResource(R.string.cloud_library_login_expired),
                        actionLabel = stringResource(R.string.cloud_library_open_account),
                        onAction = onOpenAccount,
                    )
                }
                !state.signedIn -> item(key = "cloud_library_guest", contentType = "empty") {
                    CloudPlaylistsMessageCard(
                        message = stringResource(R.string.cloud_library_guest),
                        actionLabel = stringResource(R.string.cloud_library_sign_in),
                        onAction = onOpenAccount,
                    )
                }
                state.playlists.isEmpty() &&
                    (state.loading || !state.loaded) -> item(key = "cloud_library_loading", contentType = "empty") {
                    CloudPlaylistsLoadingCard()
                }
                state.playlists.isEmpty() && state.failed -> item(key = "cloud_library_error", contentType = "empty") {
                    CloudPlaylistsMessageCard(
                        message = stringResource(R.string.cloud_library_load_failed),
                        actionLabel = stringResource(R.string.cloud_library_retry),
                        onAction = state::retry,
                    )
                }
                state.playlists.isEmpty() -> item(key = "cloud_library_empty", contentType = "empty") {
                    CloudPlaylistsMessageCard(
                        message = stringResource(R.string.cloud_library_empty),
                        actionLabel = stringResource(R.string.cloud_library_refresh),
                        onAction = state::refresh,
                    )
                }
                else -> {
                    items(
                        items = state.playlists.chunked(columns),
                        key = { row -> "cloud_playlist_row_${row.first().id}" },
                        contentType = { "cloud_playlist_row" },
                    ) { row ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = PlaylistGridHorizontalPadding)
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            row.forEach { playlist ->
                                CloudPlaylistCard(
                                    playlist = playlist,
                                    onClick = { onCloudPlaylistClick(playlist) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    if (state.hasMore || state.loadingMore || state.loadMoreFailed) {
                        item(key = "cloud_library_footer", contentType = "footer") {
                            CloudPlaylistsFooter(
                                loadingMore = state.loadingMore,
                                loadMoreFailed = state.loadMoreFailed,
                                hasMore = state.hasMore,
                                onLoadMore = state::loadMore,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudPlaylistLibraryHeader(
    title: String,
    refreshLabel: String,
    refreshingLabel: String,
    showRefresh: Boolean,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 28.dp, top = 2.dp, end = 16.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MiuixTheme.textStyles.title4,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
        )
        if (showRefresh) {
            Text(
                text = if (refreshing) refreshingLabel else refreshLabel,
                modifier = Modifier
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = !refreshing,
                        onClick = onRefresh,
                    )
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                style = MiuixTheme.textStyles.button,
                color = if (refreshing) {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                } else {
                    MiuixTheme.colorScheme.primary
                },
            )
        }
    }
}

internal fun libraryPreviewColumnCount(landscape: Boolean, availableWidth: Dp): Int =
    if (landscape) responsiveGridColumnCount(
        availableWidth = availableWidth,
        horizontalPadding = 32.dp,
        minimumCellWidth = 360.dp,
        minimumColumns = 5,
        maximumColumns = 7,
    ) else 3

internal fun libraryPreviewColumns(
    count: Int,
    landscape: Boolean,
    availableWidth: Dp,
    packColumns: Boolean = false,
): List<List<Int>> {
    val columns = libraryPreviewColumnCount(landscape, availableWidth)
    val rows = if (landscape) 5 else 4
    val visibleCount = minOf(count, rows * columns)
    if (!packColumns) return (0 until visibleCount).groupBy { it % columns }.values.toList()

    val groups = List((visibleCount + rows - 1) / rows) { mutableListOf<Int>() }
    var index = 0
    repeat(rows) { row ->
        groups.forEachIndexed { column, group ->
            if (column * rows + row < visibleCount) group.add(index++)
        }
    }
    return groups
}
