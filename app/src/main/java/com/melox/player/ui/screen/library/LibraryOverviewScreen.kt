package com.melox.player.ui.screen.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.melox.cloud.api.CloudPlaylist
import com.melox.player.R
import com.melox.player.cloud.cloudSongId
import com.melox.player.model.MusicTrack
import com.melox.player.model.QueueInsertion
import com.melox.player.ui.adaptiveWindowSize
import com.melox.player.ui.component.LazyColumn
import com.melox.player.ui.component.PageCard
import com.melox.player.ui.component.adjustPadding
import com.melox.player.ui.component.library.MusicTrackRow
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
import com.melox.player.ui.screen.playlist.CloudTrackActionsOverlay
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

internal enum class LibrarySection { LIKED, PLAYLISTS, RECENT }

@Composable
internal fun LibraryOverviewScreen(
    state: CloudPlaylistsState,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    onOpenAccount: () -> Unit,
    onCloudPlaylistClick: (CloudPlaylist) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    showOverview: Boolean = true,
    likedSongsState: CloudLikedSongsState? = null,
    recentSongsState: CloudRecentSongsState? = null,
    currentTrackId: Long? = null,
    currentTrackContentUri: String? = null,
    onTrackClick: (List<MusicTrack>, Int) -> Unit = { _, _ -> },
    onShuffleTracks: (List<MusicTrack>) -> Unit = {},
    onAddToQueue: (List<MusicTrack>, QueueInsertion, () -> Unit) -> Unit = { _, _, _ -> },
    onAddToPlaylist: (MusicTrack) -> Unit = {},
) {
    val window = adaptiveWindowSize()
    val landscape = window.width > window.height
    val direction = LocalLayoutDirection.current
    var selectedSectionIndex by rememberSaveable {
        mutableIntStateOf(LibrarySection.PLAYLISTS.ordinal)
    }
    val selectedSection = if (showOverview) {
        LibrarySection.entries.getOrElse(selectedSectionIndex) { LibrarySection.PLAYLISTS }
    } else {
        LibrarySection.PLAYLISTS
    }
    var selectedTrack by remember { mutableStateOf<MusicTrack?>(null) }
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
            if (showOverview) {
                item(key = "cloud_library_overview", contentType = "overview") {
                    LibrarySectionRow(
                        selected = selectedSection,
                        likedSongsState = likedSongsState,
                        playlistsState = state,
                        recentSongsState = recentSongsState,
                        onSelect = { selectedSectionIndex = it.ordinal },
                    )
                }
            }
            when (selectedSection) {
                LibrarySection.LIKED -> {
                    val liked = likedSongsState
                    when {
                        liked == null || (!liked.signedIn && !liked.loading) ->
                            item(key = "cloud_library_liked_guest", contentType = "empty") {
                                CloudPlaylistsMessageCard(
                                    message = stringResource(R.string.cloud_liked_guest),
                                    actionLabel = stringResource(R.string.cloud_library_sign_in),
                                    onAction = onOpenAccount,
                                )
                            }

                        liked.loginExpired ->
                            item(key = "cloud_library_liked_expired", contentType = "empty") {
                                CloudPlaylistsMessageCard(
                                    message = stringResource(R.string.cloud_library_login_expired),
                                    actionLabel = stringResource(R.string.cloud_library_open_account),
                                    onAction = onOpenAccount,
                                )
                            }

                        liked.tracks.isEmpty() && (liked.loading || !liked.loaded) ->
                            item(key = "cloud_library_liked_loading", contentType = "empty") {
                                CloudPlaylistsLoadingCard()
                            }

                        liked.tracks.isEmpty() && liked.failed ->
                            item(key = "cloud_library_liked_error", contentType = "empty") {
                                CloudPlaylistsMessageCard(
                                    message = stringResource(R.string.cloud_liked_load_failed),
                                    actionLabel = stringResource(R.string.cloud_library_retry),
                                    onAction = liked::refresh,
                                )
                            }

                        liked.tracks.isEmpty() ->
                            item(key = "cloud_library_liked_empty", contentType = "empty") {
                                CloudPlaylistsMessageCard(
                                    message = stringResource(R.string.cloud_liked_empty),
                                    actionLabel = stringResource(R.string.cloud_library_refresh),
                                    onAction = liked::refresh,
                                )
                            }

                        else -> {
                            val likedTracks = liked.tracks
                            item(key = "cloud_library_liked_header", contentType = "header") {
                                LikedSongsHeader(
                                    count = likedTracks.size,
                                    busy = liked.loading || liked.loadingMore,
                                    onPlayAll = { onTrackClick(likedTracks, 0) },
                                    onShuffle = { onShuffleTracks(likedTracks) },
                                )
                            }
                            itemsIndexed(
                                items = likedTracks,
                                key = { _, track -> "liked:${track.contentUri}" },
                                contentType = { _, _ -> "track" },
                            ) { index, track ->
                                LibraryTrackRow(
                                    track = track,
                                    currentTrackId = currentTrackId,
                                    currentTrackContentUri = currentTrackContentUri,
                                    onClick = { onTrackClick(likedTracks, index) },
                                    onMoreClick = { selectedTrack = track },
                                )
                            }
                            if (liked.loadingMore) {
                                item(key = "cloud_library_liked_footer", contentType = "footer") {
                                    CloudSearchLoadingItem()
                                }
                            }
                        }
                    }
                }

                LibrarySection.RECENT -> {
                    val recent = recentSongsState
                    item(key = "cloud_library_recent_header", contentType = "section_title") {
                        CloudPlaylistLibraryHeader(
                            title = stringResource(R.string.cloud_recent_title),
                            refreshLabel = stringResource(R.string.cloud_library_refresh),
                            refreshingLabel = stringResource(R.string.cloud_library_refreshing),
                            showRefresh = recent != null && recent.signedIn && !recent.loginExpired,
                            refreshing = recent?.loading == true,
                            onRefresh = { recent?.refresh() },
                        )
                    }
                    when {
                        recent == null || (!recent.signedIn && !recent.loading) ->
                            item(key = "cloud_library_recent_guest", contentType = "empty") {
                                CloudPlaylistsMessageCard(
                                    message = stringResource(R.string.cloud_recent_guest),
                                    actionLabel = stringResource(R.string.cloud_library_sign_in),
                                    onAction = onOpenAccount,
                                )
                            }

                        recent.loginExpired ->
                            item(key = "cloud_library_recent_expired", contentType = "empty") {
                                CloudPlaylistsMessageCard(
                                    message = stringResource(R.string.cloud_library_login_expired),
                                    actionLabel = stringResource(R.string.cloud_library_open_account),
                                    onAction = onOpenAccount,
                                )
                            }

                        recent.tracks.isEmpty() && (recent.loading || !recent.loaded) ->
                            item(key = "cloud_library_recent_loading", contentType = "empty") {
                                CloudPlaylistsLoadingCard()
                            }

                        recent.tracks.isEmpty() && recent.failed ->
                            item(key = "cloud_library_recent_error", contentType = "empty") {
                                CloudPlaylistsMessageCard(
                                    message = stringResource(R.string.cloud_recent_load_failed),
                                    actionLabel = stringResource(R.string.cloud_library_retry),
                                    onAction = recent::refresh,
                                )
                            }

                        recent.tracks.isEmpty() ->
                            item(key = "cloud_library_recent_empty", contentType = "empty") {
                                CloudPlaylistsMessageCard(
                                    message = stringResource(R.string.cloud_recent_empty),
                                    actionLabel = stringResource(R.string.cloud_library_refresh),
                                    onAction = recent::refresh,
                                )
                            }

                        else -> {
                            val recentTracks = recent.tracks
                            itemsIndexed(
                                items = recentTracks,
                                key = { _, track -> "recent:${track.contentUri}" },
                                contentType = { _, _ -> "track" },
                            ) { index, track ->
                                LibraryTrackRow(
                                    track = track,
                                    currentTrackId = currentTrackId,
                                    currentTrackContentUri = currentTrackContentUri,
                                    onClick = { onTrackClick(recentTracks, index) },
                                    onMoreClick = { selectedTrack = track },
                                )
                            }
                        }
                    }
                }

                LibrarySection.PLAYLISTS -> {
                    item(key = "cloud_library_title", contentType = "section_title") {
                        CloudPlaylistLibraryHeader(
                            title = stringResource(
                                if (showOverview) R.string.cloud_library_tab_playlists else R.string.cloud_library_title,
                            ),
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

@Composable
private fun LibraryTrackRow(
    track: MusicTrack,
    currentTrackId: Long?,
    currentTrackContentUri: String?,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    MusicTrackRow(
        track = track,
        isCurrent = track.id == currentTrackId ||
            (currentTrackContentUri != null && track.contentUri == currentTrackContentUri),
        onClick = onClick,
        onMoreClick = onMoreClick,
    )
}

@Composable
private fun LibrarySectionRow(
    selected: LibrarySection,
    likedSongsState: CloudLikedSongsState?,
    playlistsState: CloudPlaylistsState,
    recentSongsState: CloudRecentSongsState?,
    onSelect: (LibrarySection) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LibrarySectionCard(
            title = stringResource(R.string.cloud_library_tab_liked),
            summary = songCountSummary(
                count = likedSongsState?.tracks?.size ?: 0,
                busy = likedSongsState == null || (likedSongsState.loading && likedSongsState.tracks.isEmpty()),
            ),
            selected = selected == LibrarySection.LIKED,
            onClick = { onSelect(LibrarySection.LIKED) },
            modifier = Modifier.weight(1f),
        )
        LibrarySectionCard(
            title = stringResource(R.string.cloud_library_tab_playlists),
            summary = playlistCountSummary(
                count = playlistsState.playlists.size,
                busy = playlistsState.loading && playlistsState.playlists.isEmpty(),
                hasMore = playlistsState.hasMore,
            ),
            selected = selected == LibrarySection.PLAYLISTS,
            onClick = { onSelect(LibrarySection.PLAYLISTS) },
            modifier = Modifier.weight(1f),
        )
        LibrarySectionCard(
            title = stringResource(R.string.cloud_library_tab_recent),
            summary = songCountSummary(
                count = recentSongsState?.tracks?.size ?: 0,
                busy = recentSongsState == null || (recentSongsState.loading && recentSongsState.tracks.isEmpty()),
            ),
            selected = selected == LibrarySection.RECENT,
            onClick = { onSelect(LibrarySection.RECENT) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun songCountSummary(count: Int, busy: Boolean): String =
    if (busy) {
        stringResource(R.string.cloud_library_loading)
    } else {
        pluralStringResource(R.plurals.playlist_card_song_count, count, count)
    }

@Composable
private fun playlistCountSummary(count: Int, busy: Boolean, hasMore: Boolean): String = when {
    busy -> stringResource(R.string.cloud_library_loading)
    hasMore -> stringResource(R.string.cloud_library_playlist_count_more, count)
    else -> pluralStringResource(R.plurals.cloud_library_playlist_count, count, count)
}

@Composable
private fun LibrarySectionCard(
    title: String,
    summary: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = if (selected) {
        CardDefaults.defaultColors(
            color = MiuixTheme.colorScheme.primaryContainer,
            contentColor = MiuixTheme.colorScheme.onPrimaryContainer,
        )
    } else {
        CardDefaults.defaultColors()
    }
    val titleColor = if (selected) {
        MiuixTheme.colorScheme.onPrimaryContainer
    } else {
        MiuixTheme.colorScheme.onSurface
    }
    val summaryColor = if (selected) {
        MiuixTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
    } else {
        MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    PageCard(
        modifier = modifier,
        cornerRadius = 20.dp,
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
        colors = colors,
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = summary,
                modifier = Modifier.padding(top = 4.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = summaryColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
