package com.milu.music.ui.screen.library

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.milu.cloud.api.CloudArtist
import com.milu.cloud.api.CloudMv
import com.milu.cloud.api.CloudPlaylist
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.cloud.cloudSongId
import com.milu.music.model.MusicTrack
import com.milu.music.model.QueueInsertion
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.MusicProviderRegistry
import com.milu.music.providers.playback.ProviderCrossSource
import com.milu.music.providers.playback.SearchRelevanceRanker
import com.milu.music.ui.adaptiveWindowSize
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.PageCard
import com.milu.music.ui.component.PreferenceArrow
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.filledMusic1
import com.milu.music.ui.component.library.CloudPlaylistArtwork
import com.milu.music.ui.component.library.MusicTrackRow
import com.milu.music.ui.component.library.PlaylistGridHorizontalPadding
import com.milu.music.ui.component.library.gridViewportWidth
import com.milu.music.ui.component.library.playlistGridColumnCount
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.screen.playlist.CloudPlaylistCard
import com.milu.music.ui.screen.playlist.CloudTrackActionsOverlay
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

internal enum class CloudSearchType(@StringRes val titleRes: Int) {
    SONGS(R.string.cloud_search_tab_songs),
    ARTISTS(R.string.cloud_search_tab_artists),
    PLAYLISTS(R.string.cloud_search_tab_playlists),
    MVS(R.string.cloud_search_tab_mvs),
}

/**
 * Online search used by the Home, Discover and Library tabs while the glass search session is open.
 * Results cover songs, artists, playlists and MVs; recent queries show while the field is empty.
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
    onCloudPlaylistClick: (CloudPlaylist) -> Unit = {},
) {
    val context = LocalContext.current
    val cloudMusic = remember(context) {
        (context.applicationContext as MeloxApplication).cloud.music
    }
    val trimmedQuery = query.trim()
    var selectedType by rememberSaveable { mutableStateOf(CloudSearchType.SONGS) }
    var selectedArtist by remember { mutableStateOf<CloudArtist?>(null) }
    var selectedTrack by remember { mutableStateOf<MusicTrack?>(null) }
    val searchScope = rememberCoroutineScope()
    val app = context.applicationContext as MeloxApplication
    val crossSettings by remember(app) { app.settingsRepository.settings }.collectAsState(initial = null)
    val crossEnabled = crossSettings?.crossPlatformSearchEnabled ?: true
    var crossSongResults by remember { mutableStateOf<List<Pair<MusicProviderId, List<MusicTrack>>>>(emptyList()) }
    var crossSongLoading by remember { mutableStateOf(false) }
    LaunchedEffect(trimmedQuery, crossEnabled) {
        if (trimmedQuery.isEmpty() || !crossEnabled) {
            crossSongResults = emptyList()
            crossSongLoading = false
            return@LaunchedEffect
        }
        crossSongLoading = true
        delay(850)
        crossSongResults = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                ProviderCrossSource.searchOtherProviders(
                    query = trimmedQuery,
                    exclude = MusicProviderId.NETEASE,
                    includeNetease = false,
                    perProvider = 10,
                )
            }.getOrDefault(emptyList())
        }
        crossSongLoading = false
    }
    val crossTaggedTracks = remember(crossSongResults) {
        interleaveCrossSources(crossSongResults)
    }
    val artistSongsState = remember(cloudMusic) { CloudArtistSongsState(cloudMusic, searchScope) }
    LaunchedEffect(trimmedQuery) {
        selectedArtist = null
    }
    val searching = trimmedQuery.isNotEmpty()
    val cloudSearchState = rememberCloudSearchState(
        enabled = searching,
        query = trimmedQuery,
        active = selectedType == CloudSearchType.SONGS && selectedArtist == null,
    )
    val artistState = rememberCloudPagedSearchState<CloudArtist>(
        kind = CloudSearchKind.ARTISTS,
        enabled = searching,
        active = selectedType == CloudSearchType.ARTISTS && selectedArtist == null,
        query = trimmedQuery,
    )
    val playlistState = rememberCloudPagedSearchState<CloudPlaylist>(
        kind = CloudSearchKind.PLAYLISTS,
        enabled = searching,
        active = selectedType == CloudSearchType.PLAYLISTS,
        query = trimmedQuery,
    )
    val mvState = rememberCloudPagedSearchState<CloudMv>(
        kind = CloudSearchKind.MVS,
        enabled = searching,
        active = selectedType == CloudSearchType.MVS,
        query = trimmedQuery,
    )
    LaunchedEffect(selectedArtist) {
        val artist = selectedArtist
        if (artist == null) artistSongsState.clear() else artistSongsState.load(artist.id)
    }
    DisposableEffect(artistSongsState) {
        onDispose { artistSongsState.clear() }
    }
    LaunchedEffect(trimmedQuery) {
        if (trimmedQuery.isNotEmpty()) {
            delay(500)
            CloudSearchHistory.record(trimmedQuery)
        }
    }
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
            if (!searching) {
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
                return@LazyColumn
            }
            item(key = "cloud_search_types", contentType = "search_types") {
                CloudSearchTypeRow(
                    selected = selectedType,
                    onSelect = { type ->
                        selectedType = type
                        selectedArtist = null
                    },
                )
            }
            val artist = selectedArtist
            when {
                artist != null -> {
                    item(key = "cloud_search_artist_back", contentType = "header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clickable { selectedArtist = null }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                                    contentDescription = stringResource(R.string.cloud_search_artist_back),
                                    modifier = Modifier.size(20.dp),
                                    tint = MiuixTheme.colorScheme.primary,
                                )
                                Text(
                                    text = stringResource(R.string.cloud_search_artist_back),
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                    item(key = "cloud_search_artist_title", contentType = "section_title") {
                        Text(
                            text = stringResource(R.string.cloud_search_artist_top_songs, artist.name),
                            modifier = Modifier.padding(start = 28.dp, top = 4.dp, end = 28.dp, bottom = 10.dp),
                            style = MiuixTheme.textStyles.title4,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val artistSongs = artistSongsState.tracks
                    val artistSongsLoading = artistSongsState.loading
                    val artistSongsFailed = artistSongsState.failed
                    val artistSongsLoaded = artistSongsState.loaded
                    val artistSongsHasMore = artistSongsState.hasMore
                    val artistSongsLoadingMore = artistSongsState.loadingMore
                    val artistSongsLoadMoreFailed = artistSongsState.loadMoreFailed
                    when {
                        artistSongs.isEmpty() && artistSongsLoading -> item(key = "cloud_search_artist_loading") {
                            CloudSearchLoadingItem()
                        }

                        artistSongs.isEmpty() && artistSongsFailed -> item(key = "cloud_search_artist_error") {
                            CloudSearchErrorItem(
                                message = stringResource(R.string.cloud_search_load_failed),
                                retryLabel = stringResource(R.string.cloud_search_retry),
                                onRetry = { artistSongsState.retry() },
                            )
                        }

                        artistSongs.isEmpty() && artistSongsLoaded -> item(key = "cloud_search_artist_empty", contentType = "empty") {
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

                        artistSongs.isEmpty() -> item(key = "cloud_search_artist_loading") {
                            CloudSearchLoadingItem()
                        }

                        else -> {
                            itemsIndexed(
                                items = artistSongs,
                                key = { _, track -> "artist_track:${cloudSearchTrackKey(track)}" },
                                contentType = { _, _ -> "track" },
                            ) { index, track ->
                                MusicTrackRow(
                                    track = track,
                                    isCurrent = track.id == currentTrackId ||
                                        (currentTrackContentUri != null && track.contentUri == currentTrackContentUri),
                                    onClick = {
                                        CloudSearchHistory.record(trimmedQuery)
                                        onTrackClick(artistSongs, index)
                                    },
                                    onMoreClick = { selectedTrack = track },
                                )
                            }
                            when {
                                artistSongsLoadingMore -> item(key = "cloud_search_artist_loading_footer") {
                                    CloudSearchLoadingItem()
                                }

                                artistSongsLoadMoreFailed -> item(key = "cloud_search_artist_error_footer") {
                                    CloudSearchErrorItem(
                                        message = stringResource(R.string.cloud_search_load_failed),
                                        retryLabel = stringResource(R.string.cloud_search_retry),
                                        onRetry = { artistSongsState.retry() },
                                    )
                                }

                                artistSongsHasMore -> item(key = "cloud_search_artist_more_footer") {
                                    LaunchedEffect(artist.id, artistSongs.size, artistSongsHasMore) {
                                        artistSongsState.loadMore()
                                    }
                                    CloudSearchLoadingItem()
                                }
                            }
                        }
                    }
                }

                selectedType == CloudSearchType.SONGS -> {
                    val state = cloudSearchState?.takeIf { it.query == trimmedQuery }
                    val tracks = state?.tracks.orEmpty()
                    val loadingInitial = state == null || state.loading
                    val initialFailed = state?.failed == true
                    val completedInitial = state?.loaded == true
                    val hasMore = state?.hasMore == true
                    val loadingMore = state?.loadingMore == true
                    val loadMoreFailed = state?.loadMoreFailed == true

                    // One unified cross-platform list: NetEase songs and other-platform songs
                    // are interleaved so results from multiple sources appear on screen immediately,
                    // each row labelled with its source platform.
                    val nativeByProvider = listOf(MusicProviderId.NETEASE to tracks)
                    val rankedBySource = SearchRelevanceRanker.rank(trimmedQuery, nativeByProvider + crossSongResults)
                    val sourceByUri = HashMap<String, MusicProviderId>()
                    crossSongResults.forEach { (src, list) -> list.forEach { sourceByUri.putIfAbsent(it.contentUri, src) } }
                    tracks.forEach { sourceByUri[it.contentUri] = MusicProviderId.NETEASE }
                    val combinedEntries = rankedBySource.map { (_, track) -> (sourceByUri[track.contentUri] ?: MusicProviderId.NETEASE) to track }
                    val combinedMusicTracks = combinedEntries.map { it.second }
                    if (combinedEntries.isNotEmpty()) {
                        itemsIndexed(
                            items = combinedEntries,
                            key = { _, entry -> "unified_${entry.first.wireName}_${entry.second.contentUri}" },
                            contentType = { _, _ -> "track" },
                        ) { index, entry ->
                            val (sourceProvider, track) = entry
                            MusicTrackRow(
                                track = track,
                                isCurrent = track.id == currentTrackId ||
                                    (currentTrackContentUri != null && track.contentUri == currentTrackContentUri),
                                onClick = {
                                    CloudSearchHistory.record(trimmedQuery)
                                    onTrackClick(combinedMusicTracks, index)
                                },
                                onMoreClick = { selectedTrack = track },
                                descriptionOverride = listOf(
                                    MusicProviderRegistry.displayName(sourceProvider),
                                    track.artist.orEmpty(),
                                ).filter { it.isNotBlank() }.joinToString(" · "),
                            )
                        }
                        when {
                            crossSongLoading && crossTaggedTracks.isEmpty() -> item(key = "cloud_search_cross_loading") {
                                CloudSearchLoadingItem()
                            }
                            loadingMore -> item(key = "cloud_search_loading_footer") {
                                CloudSearchLoadingItem()
                            }

                            loadMoreFailed -> item(key = "cloud_search_error_footer") {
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
                            loadingInitial || crossSongLoading -> item(key = "cloud_search_loading") {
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

                selectedType == CloudSearchType.ARTISTS -> {
                    pagedSearchContent(
                        state = artistState,
                        trimmedQuery = trimmedQuery,
                        keyPrefix = "cloud_search_artist",
                        emptyRes = R.string.cloud_search_artists_empty,
                        emptyIcon = filledMusic1,
                        contentType = "artist",
                    ) { _, item ->
                        CloudArtistRow(
                            artist = item,
                            onClick = {
                                CloudSearchHistory.record(trimmedQuery)
                                selectedArtist = item
                            },
                        )
                    }
                }

                selectedType == CloudSearchType.PLAYLISTS -> {
                    val state = playlistState?.takeIf { it.query == trimmedQuery }
                    val playlists = state?.items.orEmpty()
                    val loadingInitial = state == null || state.loading
                    val initialFailed = state?.failed == true
                    val completedInitial = state?.loaded == true
                    val hasMore = state?.hasMore == true
                    val loadingMore = state?.loadingMore == true
                    val loadMoreFailed = state?.loadMoreFailed == true
                    if (playlists.isNotEmpty()) {
                        items(
                            items = playlists.chunked(columns),
                            key = { row -> "cloud_search_playlist_row_${row.first().id}" },
                            contentType = { "playlist_row" },
                        ) { row ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = PlaylistGridHorizontalPadding)
                                    .padding(bottom = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                row.forEach { playlist ->
                                    CloudPlaylistCard(
                                        playlist = playlist,
                                        onClick = {
                                            CloudSearchHistory.record(trimmedQuery)
                                            onCloudPlaylistClick(playlist)
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                        when {
                            loadingInitial || loadingMore -> item(key = "cloud_search_playlist_loading_footer") {
                                CloudSearchLoadingItem()
                            }

                            initialFailed || loadMoreFailed -> item(key = "cloud_search_playlist_error_footer") {
                                CloudSearchErrorItem(
                                    message = stringResource(R.string.cloud_search_load_failed),
                                    retryLabel = stringResource(R.string.cloud_search_retry),
                                    onRetry = { state?.retry() },
                                )
                            }

                            hasMore -> item(key = "cloud_search_playlist_more_footer") {
                                LaunchedEffect(trimmedQuery, playlists.size, hasMore) {
                                    state?.loadMore()
                                }
                                CloudSearchLoadingItem()
                            }
                        }
                    } else {
                        when {
                            loadingInitial -> item(key = "cloud_search_playlist_loading") {
                                CloudSearchLoadingItem()
                            }

                            initialFailed -> item(key = "cloud_search_playlist_error") {
                                CloudSearchErrorItem(
                                    message = stringResource(R.string.cloud_search_load_failed),
                                    retryLabel = stringResource(R.string.cloud_search_retry),
                                    onRetry = { state?.retry() },
                                )
                            }

                            completedInitial -> item(key = "cloud_search_playlist_empty", contentType = "empty") {
                                Box(
                                    modifier = Modifier.fillParentMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    MusicLibraryEmptyMessage(
                                        icon = filledMusic1,
                                        text = stringResource(R.string.cloud_search_playlists_empty),
                                    )
                                }
                            }

                            else -> item(key = "cloud_search_playlist_loading") {
                                CloudSearchLoadingItem()
                            }
                        }
                    }
                }

                selectedType == CloudSearchType.MVS -> {
                    pagedSearchContent(
                        state = mvState,
                        trimmedQuery = trimmedQuery,
                        keyPrefix = "cloud_search_mv",
                        emptyRes = R.string.cloud_search_mvs_empty,
                        emptyIcon = filledMusic1,
                        contentType = "mv",
                    ) { _, mv ->
                        CloudMvRow(
                            mv = mv,
                            onClick = {
                                CloudSearchHistory.record(trimmedQuery)
                                val opened = runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse("https://music.163.com/#/mv?id=${mv.id}")),
                                    )
                                }.isSuccess
                                if (!opened) {
                                    Toast.makeText(
                                        context,
                                        R.string.cloud_search_mv_open_failed,
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
    val activeSelected = selectedTrack
    if (activeSelected?.contentUri?.cloudSongId() != null) {
        CloudTrackActionsOverlay(
            track = activeSelected,
            onDismiss = { selectedTrack = null },
            onAddToQueue = onAddToQueue,
            onAddToPlaylist = onAddToPlaylist,
        )
    } else {
        com.milu.music.ui.component.library.OnlineTrackActionsSheet(
            track = activeSelected,
            onDismiss = { selectedTrack = null },
            onAddToQueue = onAddToQueue,
            onAddToPlaylist = onAddToPlaylist,
        )
    }
}

private fun <T> LazyListScope.pagedSearchContent(
    state: CloudPagedSearchState<T>?,
    trimmedQuery: String,
    keyPrefix: String,
    emptyRes: Int,
    emptyIcon: ImageVector,
    contentType: String,
    itemContent: @Composable (index: Int, item: T) -> Unit,
) {
    val visible = state?.takeIf { it.query == trimmedQuery }
    val entries = visible?.items.orEmpty()
    val loadingInitial = visible == null || visible.loading
    val initialFailed = visible?.failed == true
    val completedInitial = visible?.loaded == true
    val hasMore = visible?.hasMore == true
    val loadingMore = visible?.loadingMore == true
    val loadMoreFailed = visible?.loadMoreFailed == true
    if (entries.isNotEmpty()) {
        itemsIndexed(
            items = entries,
            key = { index, item -> "$keyPrefix:${cloudSearchItemKey(item)}:$index" },
            contentType = { _, _ -> contentType },
        ) { index, item ->
            itemContent(index, item)
        }
        when {
            loadingInitial || loadingMore -> item(key = "${keyPrefix}_loading_footer") {
                CloudSearchLoadingItem()
            }

            initialFailed || loadMoreFailed -> item(key = "${keyPrefix}_error_footer") {
                CloudSearchErrorItem(
                    message = stringResource(R.string.cloud_search_load_failed),
                    retryLabel = stringResource(R.string.cloud_search_retry),
                    onRetry = { visible?.retry() },
                )
            }

            hasMore -> item(key = "${keyPrefix}_more_footer") {
                LaunchedEffect(trimmedQuery, entries.size, hasMore) {
                    visible?.loadMore()
                }
                CloudSearchLoadingItem()
            }
        }
    } else {
        when {
            loadingInitial -> item(key = "${keyPrefix}_loading") {
                CloudSearchLoadingItem()
            }

            initialFailed -> item(key = "${keyPrefix}_error") {
                CloudSearchErrorItem(
                    message = stringResource(R.string.cloud_search_load_failed),
                    retryLabel = stringResource(R.string.cloud_search_retry),
                    onRetry = { visible?.retry() },
                )
            }

            completedInitial -> item(key = "${keyPrefix}_empty", contentType = "empty") {
                Box(
                    modifier = Modifier.fillParentMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    MusicLibraryEmptyMessage(
                        icon = emptyIcon,
                        text = stringResource(emptyRes),
                    )
                }
            }

            else -> item(key = "${keyPrefix}_loading") {
                CloudSearchLoadingItem()
            }
        }
    }
}

@Composable
private fun CloudSearchTypeRow(
    selected: CloudSearchType,
    onSelect: (CloudSearchType) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(
            items = CloudSearchType.entries,
            key = { it.name },
            contentType = { "search_type" },
        ) { type ->
            val isSelected = type == selected
            val colors = if (isSelected) {
                CardDefaults.defaultColors(
                    color = MiuixTheme.colorScheme.primaryContainer,
                    contentColor = MiuixTheme.colorScheme.onPrimaryContainer,
                )
            } else {
                CardDefaults.defaultColors()
            }
            PageCard(
                cornerRadius = 20.dp,
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                colors = colors,
                pressFeedbackType = PressFeedbackType.Sink,
                onClick = { if (!isSelected) onSelect(type) },
            ) {
                Text(
                    text = stringResource(type.titleRes),
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                    color = if (isSelected) {
                        MiuixTheme.colorScheme.onPrimaryContainer
                    } else {
                        MiuixTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CloudArtistRow(
    artist: CloudArtist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PageCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        cornerRadius = 20.dp,
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .squircleClip(24.dp)
                    .background(MiuixTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = filledMusic1,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MiuixTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.3f),
                )
                CloudPlaylistArtwork(
                    playlistId = artist.id,
                    coverUrl = artist.avatar,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 24.dp,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = artist.name,
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (artist.description.isNotBlank()) {
                    Text(
                        text = artist.description,
                        modifier = Modifier.padding(top = 2.dp),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            PreferenceArrow(
                contentDescription = artist.name,
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        }
    }
}

@Composable
private fun CloudMvRow(
    mv: CloudMv,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PageCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        cornerRadius = 20.dp,
        insideMargin = PaddingValues(10.dp),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(width = 112.dp, height = 63.dp)
                    .squircleClip(10.dp)
                    .background(MiuixTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = filledMusic1,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = MiuixTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.3f),
                )
                CloudPlaylistArtwork(
                    playlistId = mv.id,
                    coverUrl = mv.cover,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 10.dp,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = mv.title,
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (mv.artistName.isNotBlank()) {
                    Text(
                        text = mv.artistName,
                        modifier = Modifier.padding(top = 2.dp),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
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


/** Round-robin interleaves per-provider cross results and deduplicates by content URI. */
private fun interleaveCrossSources(
    groups: List<Pair<MusicProviderId, List<MusicTrack>>>,
): List<Pair<MusicProviderId, MusicTrack>> {
    val nonEmpty = groups.filter { it.second.isNotEmpty() }
    if (nonEmpty.isEmpty()) return emptyList()
    val out = ArrayList<Pair<MusicProviderId, MusicTrack>>()
    val seen = HashSet<String>()
    val maxLen = nonEmpty.maxOf { it.second.size }
    for (i in 0 until maxLen) {
        for ((provider, list) in nonEmpty) {
            val track = list.getOrNull(i) ?: continue
            if (seen.add(track.contentUri)) out += provider to track
        }
    }
    return out
}

/**
 * Puts a few top native results first and then interleaves cross-platform tracks every couple of
 * native rows so sources appear together right at the top instead of buried below native paging.
 */
private fun mergeNeteaseAndCrossTracks(
    netease: List<MusicTrack>,
    cross: List<Pair<MusicProviderId, MusicTrack>>,
): List<Pair<MusicProviderId, MusicTrack>> {
    val neteaseTagged = netease.map { MusicProviderId.NETEASE to it }
    if (cross.isEmpty()) return neteaseTagged
    if (neteaseTagged.isEmpty()) return cross
    val out = ArrayList<Pair<MusicProviderId, MusicTrack>>()
    val seen = HashSet<String>()
    var ni = 0
    var ci = 0
    val lead = neteaseTagged.size.coerceAtMost(4)
    while (ni < lead) {
        val item = neteaseTagged[ni++]
        if (seen.add(item.second.contentUri)) out += item
    }
    while (ni < neteaseTagged.size || ci < cross.size) {
        repeat(2) {
            if (ni < neteaseTagged.size) {
                val item = neteaseTagged[ni++]
                if (seen.add(item.second.contentUri)) out += item
            }
        }
        if (ci < cross.size) {
            val item = cross[ci++]
            if (seen.add(item.second.contentUri)) out += item
        }
    }
    return out
}
