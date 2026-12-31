// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.ui.screen.home

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.milu.music.providers.ProviderArtist
import com.milu.music.providers.ProviderPage
import com.milu.music.providers.ProviderPlaylist
import com.milu.music.providers.bilibili.BilibiliWebClient
import com.milu.music.providers.kugou.KugouWebClient
import com.milu.music.providers.kuwo.KuwoWebClient
import com.milu.music.providers.playback.ProviderArtworkRegistry
import com.milu.music.providers.playback.ProviderCrossSource
import com.milu.music.providers.playback.ProviderPlayback
import com.milu.music.providers.playback.SearchRelevanceRanker
import com.milu.music.providers.playback.providerPlaylistArtworkKey
import com.milu.music.providers.qq.QqWebClient
import com.milu.music.ui.adaptiveWindowSize
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.PageCard
import com.milu.music.ui.component.PreferenceArrow
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.filledMusic1
import com.milu.music.ui.component.library.CloudPlaylistArtwork
import com.milu.music.ui.component.library.MusicTrackDescriptionMode
import com.milu.music.ui.component.library.MusicTrackRow
import com.milu.music.ui.component.library.OnlineTrackActionsSheet
import com.milu.music.ui.component.library.PlaylistGridHorizontalPadding
import com.milu.music.ui.component.library.ProviderArtwork
import com.milu.music.ui.component.library.gridViewportWidth
import com.milu.music.ui.component.library.playlistGridColumnCount
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.screen.library.CloudArtistSongsState
import com.milu.music.ui.screen.library.CloudPagedSearchState
import com.milu.music.ui.screen.library.CloudSearchHistory
import com.milu.music.ui.screen.library.CloudSearchKind
import com.milu.music.ui.screen.library.CloudSearchLoadingItem
import com.milu.music.ui.screen.playlist.CloudTrackActionsOverlay
import com.milu.music.ui.screen.library.MusicLibraryEmptyMessage
import com.milu.music.ui.screen.library.rememberCloudPagedSearchState
import com.milu.music.ui.screen.library.rememberCloudSearchState
import com.milu.music.ui.screen.playlist.CloudPlaylistCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/** Category tabs backed by real endpoints for the selected platform. */
private typealias MultiSearchAddToQueueAction = (List<MusicTrack>, QueueInsertion, () -> Unit) -> Unit

internal enum class MultiSearchCategory(@StringRes val labelRes: Int) {
    SONGS(R.string.search_category_songs),
    ARTISTS(R.string.search_category_artists),
    UPLOADERS(R.string.search_category_uploaders),
    PLAYLISTS(R.string.search_category_playlists),
    ALBUMS(R.string.song_info_album),
    MVS(R.string.cloud_search_tab_mvs),
}

internal fun categoriesForPlatform(platform: MusicProviderId?): List<MultiSearchCategory> = when (platform) {
    null -> listOf(MultiSearchCategory.SONGS)
    MusicProviderId.NETEASE -> listOf(
        MultiSearchCategory.SONGS,
        MultiSearchCategory.ARTISTS,
        MultiSearchCategory.PLAYLISTS,
        MultiSearchCategory.MVS,
    )
    MusicProviderId.BILIBILI -> listOf(MultiSearchCategory.SONGS, MultiSearchCategory.UPLOADERS)
    MusicProviderId.QQ -> listOf(MultiSearchCategory.SONGS, MultiSearchCategory.ARTISTS, MultiSearchCategory.ALBUMS)
    MusicProviderId.KUGOU -> listOf(MultiSearchCategory.SONGS, MultiSearchCategory.ARTISTS, MultiSearchCategory.PLAYLISTS)
    MusicProviderId.KUWO -> listOf(MultiSearchCategory.SONGS, MultiSearchCategory.ARTISTS, MultiSearchCategory.PLAYLISTS)
    MusicProviderId.BODIAN -> listOf(MultiSearchCategory.SONGS)
}

/**
 * In-memory session cache so opening the full player and pressing Back (or briefly disposing
 * the search overlay) restores results immediately instead of flashing a fresh network load.
 */
private object MultiSearchSessionCache {
    val providerGroups: MutableMap<String, Pair<Map<MusicProviderId, List<MusicTrack>>, Map<MusicProviderId, Int?>>> = mutableMapOf()
    val categoryItems: MutableMap<String, Pair<List<Any>, Int?>> = mutableMapOf()
}

@Composable
internal fun MultiPlatformSearchScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    currentTrackContentUri: String?,
    onTrackClick: (List<MusicTrack>, Int) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    activeProvider: MusicProviderId = MusicProviderId.NETEASE,
    crossEnabled: Boolean = true,
    disabledProviderWireNames: Set<String> = emptySet(),
    onAddToQueue: MultiSearchAddToQueueAction? = null,
    onAddToPlaylist: ((MusicTrack) -> Unit)? = null,
    onCloudPlaylistClick: (CloudPlaylist) -> Unit = {},
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as MeloxApplication }
    val enabledPlatforms = remember(disabledProviderWireNames) {
        MusicProviderRegistry.order.filter { it == MusicProviderId.NETEASE || it.wireName !in disabledProviderWireNames }
    }
    LaunchedEffect(enabledPlatforms) {
        ProviderCrossSource.enabledProviders = enabledPlatforms.toSet()
    }

    val defaultWire = when {
        activeProvider != MusicProviderId.NETEASE && enabledPlatforms.any { it == activeProvider } -> activeProvider.wireName
        else -> ""
    }
    var selectedPlatformWire by rememberSaveable(activeProvider) { mutableStateOf(defaultWire) }
    val platformOptions = remember(enabledPlatforms) { listOf("") + enabledPlatforms.map { it.wireName } }
    LaunchedEffect(platformOptions) {
        if (selectedPlatformWire.isNotEmpty() && selectedPlatformWire !in platformOptions) {
            selectedPlatformWire = defaultWire
        }
    }

    val selectedPlatform: MusicProviderId? = selectedPlatformWire.takeIf { it.isNotEmpty() }
        ?.let { wire -> enabledPlatforms.firstOrNull { it.wireName == wire } }
    val availableCategories = remember(selectedPlatform) { categoriesForPlatform(selectedPlatform) }
    var selectedCategoryName by rememberSaveable { mutableStateOf(MultiSearchCategory.SONGS.name) }
    val selectedCategory = availableCategories.firstOrNull { it.name == selectedCategoryName }
        ?: availableCategories.first()

    val trimmedQuery = query.trim()
    val searching = trimmedQuery.isNotEmpty()

    LaunchedEffect(trimmedQuery) {
        if (trimmedQuery.isNotEmpty()) {
            delay(650)
            if (trimmedQuery == query.trim()) CloudSearchHistory.record(trimmedQuery)
        }
    }

    // NetEase native search holders.
    val neParticipatesSongs = selectedPlatform == null || selectedPlatform == MusicProviderId.NETEASE
    val cloudSearchState = rememberCloudSearchState(
        enabled = searching && selectedCategory == MultiSearchCategory.SONGS && neParticipatesSongs,
        query = trimmedQuery,
        active = searching && selectedCategory == MultiSearchCategory.SONGS && neParticipatesSongs,
    )
    val cloudArtistState = rememberCloudPagedSearchState<CloudArtist>(
        kind = CloudSearchKind.ARTISTS,
        enabled = searching && selectedCategory == MultiSearchCategory.ARTISTS && neParticipatesSongs,
        active = searching && selectedCategory == MultiSearchCategory.ARTISTS && neParticipatesSongs,
        query = trimmedQuery,
    )
    val cloudPlaylistState = rememberCloudPagedSearchState<CloudPlaylist>(
        kind = CloudSearchKind.PLAYLISTS,
        enabled = searching && selectedCategory == MultiSearchCategory.PLAYLISTS && neParticipatesSongs,
        active = searching && selectedCategory == MultiSearchCategory.PLAYLISTS && neParticipatesSongs,
        query = trimmedQuery,
    )
    val cloudMvState = rememberCloudPagedSearchState<CloudMv>(
        kind = CloudSearchKind.MVS,
        enabled = searching && selectedCategory == MultiSearchCategory.MVS && selectedPlatform == MusicProviderId.NETEASE,
        active = searching && selectedCategory == MultiSearchCategory.MVS && selectedPlatform == MusicProviderId.NETEASE,
        query = trimmedQuery,
    )

    val songProviders: List<MusicProviderId> = remember(selectedPlatform, enabledPlatforms) {
        when (selectedPlatform) {
            null -> enabledPlatforms.filter { it != MusicProviderId.NETEASE }
            MusicProviderId.NETEASE -> emptyList()
            else -> listOf(selectedPlatform)
        }
    }
    val cacheKeyForSongs = remember(trimmedQuery, selectedPlatformWire, enabledPlatforms) {
        "songs|${if (selectedPlatform == null) "all" else selectedPlatform.wireName}|$trimmedQuery|" +
            enabledPlatforms.joinToString(",") { it.wireName }
    }
    var providerGroupsMap by remember(cacheKeyForSongs) {
        mutableStateOf(MultiSearchSessionCache.providerGroups[cacheKeyForSongs]?.first.orEmpty())
    }
    var providerNextOffsets by remember(cacheKeyForSongs) {
        mutableStateOf(MultiSearchSessionCache.providerGroups[cacheKeyForSongs]?.second.orEmpty())
    }
    var providerSongsLoading by remember(cacheKeyForSongs) { mutableStateOf(false) }
    var providerSongsLoaded by remember(cacheKeyForSongs) {
        mutableStateOf(MultiSearchSessionCache.providerGroups.containsKey(cacheKeyForSongs))
    }
    var providerSongsFailed by remember(cacheKeyForSongs) { mutableStateOf(false) }
    var retryTick by remember { mutableStateOf(0) }

    LaunchedEffect(cacheKeyForSongs, songProviders, retryTick) {
        if (trimmedQuery.isEmpty() || songProviders.isEmpty()) {
            providerGroupsMap = emptyMap()
            providerNextOffsets = emptyMap()
            providerSongsLoading = false
            providerSongsFailed = false
            providerSongsLoaded = false
            return@LaunchedEffect
        }
        if (MultiSearchSessionCache.providerGroups.containsKey(cacheKeyForSongs)) {
            providerGroupsMap = MultiSearchSessionCache.providerGroups[cacheKeyForSongs]?.first.orEmpty()
            providerNextOffsets = MultiSearchSessionCache.providerGroups[cacheKeyForSongs]?.second.orEmpty()
            providerSongsLoaded = true
            providerSongsLoading = false
            return@LaunchedEffect
        }
        delay(380)
        providerSongsLoading = true
        providerSongsFailed = false
        val fetched: List<Pair<MusicProviderId, ProviderPage<MusicTrack>?>> = withContext(Dispatchers.IO) {
            coroutineScope {
                songProviders.map { p ->
                    async {
                        val page = withTimeoutOrNull(7_500L) {
                            runCatching { searchTracksForProvider(p, trimmedQuery, 0, 25) }.getOrNull()
                        }
                        p to page
                    }
                }.awaitAll()
            }
        }
        val groups = LinkedHashMap<MusicProviderId, List<MusicTrack>>()
        val offsets = HashMap<MusicProviderId, Int?>()
        fetched.forEach { (p, page) ->
            if (page != null) {
                groups[p] = page.items
                offsets[p] = page.nextOffset
            }
        }
        providerGroupsMap = groups
        providerNextOffsets = offsets
        providerSongsFailed = groups.isEmpty()
        providerSongsLoaded = true
        providerSongsLoading = false
        MultiSearchSessionCache.providerGroups[cacheKeyForSongs] = groups to offsets
    }

    val scope = rememberCoroutineScope()
    val loadMoreProviderSongs: () -> Unit = {
        if (!providerSongsLoading) {
            val offsets = providerNextOffsets
            val targets = songProviders.filter { offsets[it] != null }
            if (targets.isNotEmpty()) {
                providerSongsLoading = true
                scope.launch {
                    val extra: List<Pair<MusicProviderId, ProviderPage<MusicTrack>?>> = withContext(Dispatchers.IO) {
                        coroutineScope {
                            targets.map { p ->
                                async {
                                    val off = offsets[p] ?: 0
                                    p to runCatching { searchTracksForProvider(p, trimmedQuery, off, 25) }.getOrNull()
                                }
                            }.awaitAll()
                        }
                    }
                    val merged = providerGroupsMap.toMutableMap()
                    val nextMap = offsets.toMutableMap()
                    extra.forEach { (p, page) ->
                        if (page != null) {
                            val old = merged[p].orEmpty()
                            val known = old.mapTo(HashSet()) { it.contentUri }
                            merged[p] = old + page.items.filter { it.contentUri !in known }
                            nextMap[p] = page.nextOffset
                        }
                    }
                    providerGroupsMap = merged
                    providerNextOffsets = nextMap
                    providerSongsLoading = false
                    MultiSearchSessionCache.providerGroups[cacheKeyForSongs] = merged to nextMap
                }
            }
        }
    }

    // Category results for specific non-NetEase platform.
    val nonSongCategoryActive = selectedCategory != MultiSearchCategory.SONGS &&
        selectedPlatform != null && selectedPlatform != MusicProviderId.NETEASE
    val categoryCacheKey = "cat|${selectedPlatform?.wireName.orEmpty()}|${selectedCategory.name}|$trimmedQuery"
    var categoryItems by remember(categoryCacheKey) {
        mutableStateOf(MultiSearchSessionCache.categoryItems[categoryCacheKey]?.first.orEmpty())
    }
    var categoryNextOffset by remember(categoryCacheKey) {
        mutableStateOf(MultiSearchSessionCache.categoryItems[categoryCacheKey]?.second)
    }
    var categoryLoading by remember(categoryCacheKey) { mutableStateOf(false) }
    var categoryFailed by remember(categoryCacheKey) { mutableStateOf(false) }

    LaunchedEffect(categoryCacheKey, nonSongCategoryActive, retryTick) {
        if (!nonSongCategoryActive || trimmedQuery.isEmpty()) {
            categoryItems = emptyList()
            categoryNextOffset = null
            categoryLoading = false
            categoryFailed = false
            return@LaunchedEffect
        }
        MultiSearchSessionCache.categoryItems[categoryCacheKey]?.let { cached ->
            categoryItems = cached.first
            categoryNextOffset = cached.second
            return@LaunchedEffect
        }
        delay(320)
        categoryLoading = true
        categoryFailed = false
        val result = withContext(Dispatchers.IO) {
            runCatching { fetchProviderCategory(selectedPlatform, selectedCategory, trimmedQuery, 0, 30) }.getOrNull()
        }
        if (result != null) {
            categoryItems = result.items
            categoryNextOffset = result.nextOffset
            MultiSearchSessionCache.categoryItems[categoryCacheKey] = result.items to result.nextOffset
        } else {
            categoryItems = emptyList()
            categoryNextOffset = null
            categoryFailed = true
        }
        categoryLoading = false
    }

    val loadMoreCategory: () -> Unit = {
        val off = categoryNextOffset
        val platform = selectedPlatform
        if (off != null && !categoryLoading && platform != null) {
            categoryLoading = true
            scope.launch {
                val next = withContext(Dispatchers.IO) {
                    runCatching { fetchProviderCategory(platform, selectedCategory, trimmedQuery, off, 30) }.getOrNull()
                }
                if (next != null) {
                    val merged = categoryItems + next.items.filter { n -> categoryItems.none { it.keyOf() == n.keyOf() } }
                    categoryItems = merged
                    categoryNextOffset = next.nextOffset
                    MultiSearchSessionCache.categoryItems[categoryCacheKey] = merged to next.nextOffset
                }
                categoryLoading = false
            }
        }
    }

    // Drill-down state.
    var openedArtist by remember { mutableStateOf<ProviderArtist?>(null) }
    var openedCloudArtist by remember { mutableStateOf<CloudArtist?>(null) }
    var openedPlaylist by remember { mutableStateOf<ProviderPlaylist?>(null) }
    LaunchedEffect(trimmedQuery, selectedPlatformWire, selectedCategoryName) {
        openedArtist = null
        openedCloudArtist = null
        openedPlaylist = null
    }
    BackHandler(enabled = openedPlaylist != null || openedArtist != null || openedCloudArtist != null) {
        openedPlaylist = null
        openedArtist = null
        openedCloudArtist = null
    }

    val artistSongsState = remember(app) { CloudArtistSongsState(app.cloud.music, scope) }
    LaunchedEffect(openedCloudArtist) {
        val ca = openedCloudArtist
        if (ca == null) artistSongsState.clear() else artistSongsState.load(ca.id)
    }
    DisposableEffect(artistSongsState) {
        onDispose { artistSongsState.clear() }
    }

    var actionTrack by remember { mutableStateOf<MusicTrack?>(null) }
    val window = adaptiveWindowSize()
    val direction = LocalLayoutDirection.current

    if (openedPlaylist != null) {
        val pl = openedPlaylist!!
        Box(modifier = modifier.fillMaxSize()) {
            ProviderPlaylistScreen(
                playlist = pl,
                contentPadding = contentPadding,
                scrollBehavior = scrollBehavior,
                currentTrackContentUri = currentTrackContentUri,
                onPlayTracks = onTrackClick,
                onBack = { openedPlaylist = null },
                modifier = Modifier.fillMaxSize(),
                onTrackMore = { actionTrack = it },
            )
        }
    } else {
        BoxWithConstraints(modifier = modifier.fillMaxSize()) {
            val columns = playlistGridColumnCount(
                landscape = window.width > window.height,
                availableWidth = contentPadding.gridViewportWidth(maxWidth, direction),
            )
            LazyColumn(
                state = listState,
                contentPadding = contentPadding.adjustPadding(
                    start = { it + 4.dp },
                    end = { it + 4.dp },
                    top = { it + 4.dp },
                    bottom = { it + 16.dp },
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical(scrollBehavior = scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                overscrollEffect = null,
            ) {
                if (openedArtist != null || openedCloudArtist != null) {
                    item(key = "ms_back", contentType = "back") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    openedArtist = null
                                    openedCloudArtist = null
                                }
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.cloud_search_artist_back),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.primary,
                            )
                        }
                    }
                    if (openedCloudArtist != null) {
                        cloudArtistSongsItems(artistSongsState, currentTrackContentUri, onTrackClick) { actionTrack = it }
                    } else if (openedArtist != null) {
                        providerArtistSongsItems(openedArtist!!, currentTrackContentUri, onTrackClick) { actionTrack = it }
                    }
                } else {
                    item(key = "ms_tabs", contentType = "search_tabs") {
                        Column {
                            MultiSearchChipRow(
                                options = listOf("" to stringResource(R.string.search_platform_all)) +
                                    enabledPlatforms.map { it.wireName to MusicProviderRegistry.displayName(it) },
                                selectedKey = selectedPlatformWire,
                                onSelect = { wire -> selectedPlatformWire = wire },
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            MultiSearchChipRow(
                                options = availableCategories.map { it.name to stringResource(it.labelRes) },
                                selectedKey = selectedCategory.name,
                                onSelect = { name -> selectedCategoryName = name },
                                bottomPadding = 10.dp,
                            )
                        }
                    }

                    if (!searching) {
                        item(key = "ms_idle", contentType = "hint") {
                            Text(
                                text = if (selectedPlatform != null) {
                                    stringResource(
                                        R.string.provider_search_idle,
                                        MusicProviderRegistry.displayName(selectedPlatform),
                                    )
                                } else {
                                    stringResource(R.string.provider_search_idle, activeProvider.let { MusicProviderRegistry.displayName(it) })
                                },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    } else when (selectedCategory) {
                        MultiSearchCategory.SONGS -> {
                            val neState = cloudSearchState?.takeIf { it.query == trimmedQuery }
                            val includeNe = neParticipatesSongs
                            val entries: List<Pair<MusicProviderId, MusicTrack>> = if (selectedPlatform != null) {
                                providerGroupsMap[selectedPlatform].orEmpty().map { selectedPlatform to it }
                            } else {
                                val groups = ArrayList<Pair<MusicProviderId, List<MusicTrack>>>()
                                groups += MusicProviderId.NETEASE to neState?.tracks.orEmpty()
                                songProviders.forEach { p -> groups += p to (providerGroupsMap[p].orEmpty()) }
                                SearchRelevanceRanker.rank(trimmedQuery, groups)
                            }
                            val tracks = entries.map { it.second }
                            val neLoading = includeNe && (neState == null || neState.loading)
                            val crossLoading = songProviders.isNotEmpty() && providerSongsLoading && !providerSongsLoaded

                            if (tracks.isNotEmpty()) {
                                itemsIndexed(
                                    items = tracks,
                                    key = { i, t -> "ms_song_${t.contentUri}_$i" },
                                    contentType = { _, _ -> "track" },
                                ) { index, track ->
                                    val p = if (selectedPlatform != null) selectedPlatform else entries.getOrNull(index)?.first
                                    MusicTrackRow(
                                        track = track,
                                        isCurrent = track.contentUri == currentTrackContentUri,
                                        onClick = {
                                            CloudSearchHistory.record(trimmedQuery)
                                            onTrackClick(tracks, index)
                                        },
                                        onMoreClick = { actionTrack = track },
                                        descriptionMode = MusicTrackDescriptionMode.ArtistAndAlbum,
                                        descriptionOverride = if (selectedPlatform == null) {
                                            listOfNotNull(
                                                p?.let { MusicProviderRegistry.displayName(it) },
                                                track.artist?.takeIf { a -> a.isNotBlank() },
                                            ).joinToString(" · ")
                                        } else {
                                            null
                                        },
                                    )
                                }
                                val hasNeMore = includeNe && neState?.hasMore == true
                                val hasCrossMore = songProviders.any { providerNextOffsets[it] != null }
                                when {
                                    neState?.loadingMore == true -> item("ms_ne_more_loading") { CloudSearchLoadingItem() }
                                    hasNeMore -> item("ms_ne_more") {
                                        LaunchedEffect(neState?.tracks?.size) { neState?.loadMore() }
                                        CloudSearchLoadingItem()
                                    }
                                    hasCrossMore -> item("ms_cross_more") {
                                        if (providerSongsLoading) {
                                            CloudSearchLoadingItem()
                                        } else {
                                            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                                Button(onClick = loadMoreProviderSongs) {
                                                    Text(stringResource(R.string.provider_search_load_more))
                                                }
                                            }
                                        }
                                    }
                                    neLoading || crossLoading -> item("ms_tail_loading") { CloudSearchLoadingItem() }
                                }
                            } else when {
                                neLoading || crossLoading -> item("ms_loading") { CloudSearchLoadingItem() }
                                (includeNe && neState?.failed == true) || (songProviders.isNotEmpty() && providerSongsFailed) ->
                                    item("ms_error") {
                                        MultiSearchRetry(stringResource(R.string.provider_search_error)) { retryTick += 1 }
                                    }
                                else -> item("ms_empty", contentType = "empty") {
                                    MusicLibraryEmptyMessage(
                                        icon = filledMusic1,
                                        text = stringResource(R.string.cloud_search_empty),
                                    )
                                }
                            }
                        }

                        MultiSearchCategory.ARTISTS, MultiSearchCategory.UPLOADERS -> {
                            if (neParticipatesSongs) {
                                cloudArtistItems(
                                    state = cloudArtistState,
                                    query = trimmedQuery,
                                    onArtistClick = {
                                        CloudSearchHistory.record(trimmedQuery)
                                        openedCloudArtist = it
                                    },
                                )
                            } else {
                                providerCategoryItems(
                                    loading = categoryLoading,
                                    failed = categoryFailed,
                                    items = categoryItems,
                                    nextOffset = categoryNextOffset,
                                    onLoadMore = loadMoreCategory,
                                    onRetry = { retryTick += 1 },
                                    emptyRes = R.string.cloud_search_artists_empty,
                                ) { item ->
                                    val artist = item as ProviderArtist
                                    MultiSearchArtistRow(
                                        name = artist.name,
                                        subtitle = artist.description.orEmpty(),
                                        avatarUrl = artist.avatarUrl,
                                        onClick = {
                                            CloudSearchHistory.record(trimmedQuery)
                                            openedArtist = artist
                                        },
                                    )
                                }
                            }
                        }

                        MultiSearchCategory.PLAYLISTS, MultiSearchCategory.ALBUMS -> {
                            if (selectedCategory == MultiSearchCategory.PLAYLISTS && neParticipatesSongs) {
                                cloudPlaylistItems(
                                    state = cloudPlaylistState,
                                    query = trimmedQuery,
                                    columns = columns,
                                    onPlaylistClick = {
                                        CloudSearchHistory.record(trimmedQuery)
                                        onCloudPlaylistClick(it)
                                    },
                                )
                            } else {
                                providerCategoryItems(
                                    loading = categoryLoading,
                                    failed = categoryFailed,
                                    items = categoryItems,
                                    nextOffset = categoryNextOffset,
                                    onLoadMore = loadMoreCategory,
                                    onRetry = { retryTick += 1 },
                                    emptyRes = R.string.cloud_search_playlists_empty,
                                ) { item ->
                                    val pl = item as ProviderPlaylist
                                    MultiSearchPlaylistRow(playlist = pl, onClick = {
                                        CloudSearchHistory.record(trimmedQuery)
                                        openedPlaylist = pl
                                    })
                                }
                            }
                        }

                        MultiSearchCategory.MVS -> cloudMvItems(
                            state = cloudMvState,
                            query = trimmedQuery,
                            onMvClick = { mv ->
                                CloudSearchHistory.record(trimmedQuery)
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse("https://music.163.com/#/mv?id=${mv.id}")),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    val activeTrack = actionTrack
    if (activeTrack?.contentUri?.cloudSongId() != null && onAddToQueue != null && onAddToPlaylist != null) {
        CloudTrackActionsOverlay(
            track = activeTrack,
            onDismiss = { actionTrack = null },
            onAddToQueue = onAddToQueue,
            onAddToPlaylist = onAddToPlaylist,
        )
    } else {
        OnlineTrackActionsSheet(
            track = activeTrack,
            onDismiss = { actionTrack = null },
            onAddToQueue = onAddToQueue,
            onAddToPlaylist = onAddToPlaylist,
        )
    }
}

private fun Any.keyOf(): String = when (this) {
    is ProviderPlaylist -> "${provider.wireName}:${stableId}"
    is ProviderArtist -> "${provider.wireName}:${stableId}"
    else -> toString()
}

private suspend fun searchTracksForProvider(
    provider: MusicProviderId,
    query: String,
    offset: Int,
    limit: Int,
): ProviderPage<MusicTrack>? = withContext(Dispatchers.IO) {
    if (provider == MusicProviderId.BILIBILI) {
        (ProviderPlayback.provider(provider) as? BilibiliWebClient)?.searchMusicVideos(query, offset, limit)
    } else {
        ProviderPlayback.provider(provider)?.search(query, offset, limit)
    }
}

private suspend fun fetchProviderCategory(
    provider: MusicProviderId?,
    category: MultiSearchCategory,
    query: String,
    offset: Int,
    limit: Int,
): ProviderPage<Any>? = withContext(Dispatchers.IO) {
    if (provider == null) return@withContext null
    when {
        provider == MusicProviderId.QQ && category == MultiSearchCategory.ARTISTS -> {
            val p = QqWebClient().searchSingers(query, offset, limit)
            ProviderPage(p.items, p.nextOffset)
        }
        provider == MusicProviderId.QQ && category == MultiSearchCategory.ALBUMS -> {
            val p = QqWebClient().searchAlbums(query, offset, limit)
            ProviderPage(p.items, p.nextOffset)
        }
        provider == MusicProviderId.KUGOU && category == MultiSearchCategory.PLAYLISTS -> {
            val p = (ProviderPlayback.provider(provider) as? KugouWebClient)?.searchPlaylists(query, offset, limit)
                ?: return@withContext null
            ProviderPage(p.items, p.nextOffset)
        }
        provider == MusicProviderId.KUGOU && category == MultiSearchCategory.ARTISTS -> {
            val p = (ProviderPlayback.provider(provider) as? KugouWebClient)?.searchSingers(query, offset, limit)
                ?: return@withContext null
            ProviderPage(p.items, p.nextOffset)
        }
        provider == MusicProviderId.KUWO && category == MultiSearchCategory.PLAYLISTS -> {
            val p = (ProviderPlayback.provider(provider) as? KuwoWebClient)?.searchPlaylists(query, offset, limit)
                ?: return@withContext null
            ProviderPage(p.items, p.nextOffset)
        }
        provider == MusicProviderId.KUWO && category == MultiSearchCategory.ARTISTS -> {
            val p = (ProviderPlayback.provider(provider) as? KuwoWebClient)?.searchSingers(query, offset, limit)
                ?: return@withContext null
            ProviderPage(p.items, p.nextOffset)
        }
        provider == MusicProviderId.BILIBILI && category == MultiSearchCategory.UPLOADERS -> {
            val p = (ProviderPlayback.provider(provider) as? BilibiliWebClient)?.searchUploaders(query, offset, limit)
                ?: return@withContext null
            ProviderPage(p.items, p.nextOffset)
        }
        else -> null
    }
}

private suspend fun fetchArtistTracks(artist: ProviderArtist, offset: Int, limit: Int): ProviderPage<MusicTrack>? =
    withContext(Dispatchers.IO) {
        when (artist.provider) {
            MusicProviderId.QQ -> QqWebClient().singerTracks(artist.stableId, offset, limit)
            MusicProviderId.KUGOU -> (ProviderPlayback.provider(MusicProviderId.KUGOU) as? KugouWebClient)
                ?.singerSongs(artist.stableId, offset, limit)
            MusicProviderId.BILIBILI -> (ProviderPlayback.provider(MusicProviderId.BILIBILI) as? BilibiliWebClient)
                ?.uploaderVideos(artist.stableId, offset, limit)
            MusicProviderId.KUWO -> ProviderPlayback.provider(MusicProviderId.KUWO)
                ?.resolvePlaylist("artist:${artist.stableId}", offset, limit)
            else -> ProviderPlayback.provider(artist.provider)?.search(artist.name, offset, limit)
        }
    }

@Composable
private fun MultiSearchChipRow(
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 8.dp,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth().padding(bottom = bottomPadding),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items = options, key = { it.first }, contentType = { "ms_chip" }) { (key, label) ->
            val isSelected = key == selectedKey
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
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                colors = colors,
                pressFeedbackType = PressFeedbackType.Sink,
                onClick = { if (!isSelected) onSelect(key) },
            ) {
                Text(
                    text = label,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                    color = if (isSelected) MiuixTheme.colorScheme.onPrimaryContainer else MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MultiSearchRetry(text: String, onRetry: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = text, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Button(onClick = onRetry) { Text(stringResource(R.string.provider_search_retry)) }
        }
    }
}

@Composable
private fun MultiSearchArtistRow(
    name: String,
    subtitle: String,
    avatarUrl: String?,
    onClick: () -> Unit,
) {
    PageCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        cornerRadius = 20.dp,
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(48.dp).squircleClip(24.dp).background(MiuixTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (!avatarUrl.isNullOrBlank()) {
                    val key = remember(avatarUrl) { "artist-avatar:$avatarUrl" }
                    LaunchedEffect(key) { ProviderArtworkRegistry.register(key, avatarUrl) }
                    ProviderArtwork(artworkKey = key, modifier = Modifier.fillMaxSize(), cornerRadius = 24.dp)
                } else if (name.isNotEmpty()) {
                    Text(text = name.take(1), style = MiuixTheme.textStyles.body2)
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        modifier = Modifier.padding(top = 2.dp),
                        style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp, lineHeight = 17.sp),
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            PreferenceArrow(contentDescription = name, tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
        }
    }
}

@Composable
private fun MultiSearchPlaylistRow(playlist: ProviderPlaylist, onClick: () -> Unit) {
    PageCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        cornerRadius = 20.dp,
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(48.dp).squircleClip(10.dp).background(MiuixTheme.colorScheme.secondaryContainer),
            ) {
                ProviderArtwork(
                    artworkKey = providerPlaylistArtworkKey(playlist.provider, playlist.stableId),
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 10.dp,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist.title,
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = listOfNotNull(
                    playlist.subtitle?.takeIf { it.isNotBlank() },
                    playlist.trackCount?.takeIf { it > 0 }?.let { "$it" },
                ).joinToString(" · ")
                if (sub.isNotBlank()) {
                    Text(
                        text = sub,
                        modifier = Modifier.padding(top = 2.dp),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            PreferenceArrow(contentDescription = playlist.title, tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
        }
    }
}

private fun <T : Any> LazyListScope.providerCategoryItems(
    loading: Boolean,
    failed: Boolean,
    items: List<T>,
    nextOffset: Int?,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    @StringRes emptyRes: Int,
    rowContent: @Composable (T) -> Unit,
) {
    if (items.isNotEmpty()) {
        itemsIndexed(items = items, key = { i, item -> "ms_cat_${item.keyOf()}_$i" }) { _, item ->
            rowContent(item)
        }
        item(key = "ms_cat_footer") {
            if (loading) {
                CloudSearchLoadingItem()
            } else if (nextOffset != null) {
                Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                    Button(onClick = onLoadMore) { Text(stringResource(R.string.provider_search_load_more)) }
                }
            }
        }
    } else when {
        loading -> item("ms_cat_loading") { CloudSearchLoadingItem() }
        failed -> item("ms_cat_error") { MultiSearchRetry(stringResource(R.string.provider_search_error), onRetry) }
        else -> item("ms_cat_empty", contentType = "empty") {
            MusicLibraryEmptyMessage(icon = filledMusic1, text = stringResource(emptyRes))
        }
    }
}

private fun LazyListScope.cloudArtistItems(
    state: CloudPagedSearchState<CloudArtist>?,
    query: String,
    onArtistClick: (CloudArtist) -> Unit,
) {
    val visible = state?.takeIf { it.query == query }
    val artists = visible?.items.orEmpty()
    if (artists.isNotEmpty()) {
        itemsIndexed(items = artists, key = { _, a -> "ms_ca_${a.id}" }) { _, artist ->
            PageCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                cornerRadius = 20.dp,
                pressFeedbackType = PressFeedbackType.Sink,
                onClick = { onArtistClick(artist) },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier.size(48.dp).squircleClip(24.dp).background(MiuixTheme.colorScheme.secondaryContainer),
                    ) {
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
                    PreferenceArrow(contentDescription = artist.name, tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
                }
            }
        }
        item("ms_ca_more") {
            if (visible?.hasMore == true && visible.loadingMore.not()) LaunchedEffect(artists.size) { visible.loadMore() }
            if (visible?.loadingMore == true) CloudSearchLoadingItem()
        }
    } else when {
        visible == null || visible.loading -> item("ms_ca_loading") { CloudSearchLoadingItem() }
        visible.failed -> item("ms_ca_err") { MultiSearchRetry(stringResource(R.string.cloud_search_load_failed)) { visible.retry() } }
        else -> item("ms_ca_empty") {
            MusicLibraryEmptyMessage(icon = filledMusic1, text = stringResource(R.string.cloud_search_artists_empty))
        }
    }
}

private fun LazyListScope.cloudPlaylistItems(
    state: CloudPagedSearchState<CloudPlaylist>?,
    query: String,
    columns: Int,
    onPlaylistClick: (CloudPlaylist) -> Unit,
) {
    val visible = state?.takeIf { it.query == query }
    val playlists = visible?.items.orEmpty()
    if (playlists.isNotEmpty()) {
        items(items = playlists.chunked(columns), key = { "ms_cp_${it.first().id}" }) { row ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = PlaylistGridHorizontalPadding).padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                row.forEach { pl ->
                    CloudPlaylistCard(playlist = pl, onClick = { onPlaylistClick(pl) }, modifier = Modifier.weight(1f))
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        item("ms_cp_more") {
            if (visible?.hasMore == true && visible.loadingMore.not()) LaunchedEffect(playlists.size) { visible.loadMore() }
            if (visible?.loadingMore == true) CloudSearchLoadingItem()
        }
    } else when {
        visible == null || visible.loading -> item("ms_cp_loading") { CloudSearchLoadingItem() }
        visible.failed -> item("ms_cp_err") { MultiSearchRetry(stringResource(R.string.cloud_search_load_failed)) { visible.retry() } }
        else -> item("ms_cp_empty") {
            MusicLibraryEmptyMessage(icon = filledMusic1, text = stringResource(R.string.cloud_search_playlists_empty))
        }
    }
}

private fun LazyListScope.cloudMvItems(
    state: CloudPagedSearchState<CloudMv>?,
    query: String,
    onMvClick: (CloudMv) -> Unit,
) {
    val visible = state?.takeIf { it.query == query }
    val mvs = visible?.items.orEmpty()
    if (mvs.isNotEmpty()) {
        itemsIndexed(items = mvs, key = { _, m -> "ms_mv_${m.id}" }) { _, mv ->
            PageCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                cornerRadius = 20.dp,
                pressFeedbackType = PressFeedbackType.Sink,
                onClick = { onMvClick(mv) },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier.size(64.dp, 40.dp).squircleClip(8.dp)
                            .background(MiuixTheme.colorScheme.secondaryContainer),
                    ) {
                        CloudPlaylistArtwork(
                            playlistId = mv.id,
                            coverUrl = mv.cover,
                            modifier = Modifier.fillMaxSize(),
                            cornerRadius = 8.dp,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mv.title,
                            style = MiuixTheme.textStyles.title4,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (mv.artistName.isNotBlank()) {
                            Text(
                                text = mv.artistName,
                                style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp),
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        item("ms_mv_more") {
            if (visible?.hasMore == true && visible.loadingMore.not()) LaunchedEffect(mvs.size) { visible.loadMore() }
            if (visible?.loadingMore == true) CloudSearchLoadingItem()
        }
    } else when {
        visible == null || visible.loading -> item("ms_mv_loading") { CloudSearchLoadingItem() }
        visible.failed -> item("ms_mv_err") { MultiSearchRetry(stringResource(R.string.cloud_search_load_failed)) { visible.retry() } }
        else -> item("ms_mv_empty") {
            MusicLibraryEmptyMessage(icon = filledMusic1, text = stringResource(R.string.cloud_search_empty))
        }
    }
}

private fun LazyListScope.cloudArtistSongsItems(
    state: CloudArtistSongsState,
    currentTrackContentUri: String?,
    onTrackClick: (List<MusicTrack>, Int) -> Unit,
    onMore: (MusicTrack) -> Unit,
) {
    val tracks = state.tracks
    if (tracks.isNotEmpty()) {
        itemsIndexed(items = tracks, key = { _, t -> "ms_cat_track_${t.contentUri}" }) { index, track ->
            MusicTrackRow(
                track = track,
                isCurrent = track.contentUri == currentTrackContentUri,
                onClick = { onTrackClick(tracks, index) },
                onMoreClick = { onMore(track) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        item("ms_cat_more") {
            if (state.hasMore && !state.loadingMore) LaunchedEffect(tracks.size) { state.loadMore() }
            if (state.loadingMore) CloudSearchLoadingItem()
        }
    } else if (state.loading) {
        item("ms_cat_loading") { CloudSearchLoadingItem() }
    } else {
        item("ms_cat_empty") {
            MusicLibraryEmptyMessage(icon = filledMusic1, text = stringResource(R.string.cloud_search_empty))
        }
    }
}

private fun LazyListScope.providerArtistSongsItems(
    artist: ProviderArtist,
    currentTrackContentUri: String?,
    onTrackClick: (List<MusicTrack>, Int) -> Unit,
    onMore: (MusicTrack) -> Unit,
) {
    item(key = "ms_pa_tracks_${artist.provider.wireName}_${artist.stableId}") {
        ProviderArtistTracksBody(artist, currentTrackContentUri, onTrackClick, onMore)
    }
}

@Composable
private fun ProviderArtistTracksBody(
    artist: ProviderArtist,
    currentTrackContentUri: String?,
    onTrackClick: (List<MusicTrack>, Int) -> Unit,
    onMore: (MusicTrack) -> Unit,
) {
    var tracks by remember(artist.provider, artist.stableId) { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var loading by remember(artist.provider, artist.stableId) { mutableStateOf(true) }
    var failed by remember(artist.provider, artist.stableId) { mutableStateOf(false) }
    var nextOffset by remember(artist.provider, artist.stableId) { mutableStateOf<Int?>(null) }
    var busyMore by remember(artist.provider, artist.stableId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(artist.provider, artist.stableId) {
        loading = true
        failed = false
        val page = runCatching { fetchArtistTracks(artist, 0, 30) }.getOrNull()
        tracks = page?.items.orEmpty()
        nextOffset = page?.nextOffset
        failed = page == null
        loading = false
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        when {
            loading -> CloudSearchLoadingItem()
            tracks.isEmpty() && failed -> MultiSearchRetry(stringResource(R.string.provider_search_error)) {
                scope.launch {
                    loading = true
                    val page = runCatching { fetchArtistTracks(artist, 0, 30) }.getOrNull()
                    tracks = page?.items.orEmpty()
                    nextOffset = page?.nextOffset
                    failed = page == null
                    loading = false
                }
            }
            tracks.isEmpty() -> MusicLibraryEmptyMessage(
                icon = filledMusic1,
                text = stringResource(R.string.cloud_search_empty),
            )
            else -> {
                tracks.forEachIndexed { index, track ->
                    key("pa_${track.contentUri}") {
                        MusicTrackRow(
                            track = track,
                            isCurrent = track.contentUri == currentTrackContentUri,
                            onClick = { onTrackClick(tracks, index) },
                            onMoreClick = { onMore(track) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
                if (nextOffset != null) {
                    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                        Button(
                            enabled = !busyMore,
                            onClick = {
                                val off = nextOffset ?: return@Button
                                busyMore = true
                                scope.launch {
                                    val page = runCatching { fetchArtistTracks(artist, off, 30) }.getOrNull()
                                    if (page != null) {
                                        tracks = tracks + page.items.filter { n -> tracks.none { it.contentUri == n.contentUri } }
                                        nextOffset = page.nextOffset
                                    }
                                    busyMore = false
                                }
                            },
                        ) { Text(stringResource(R.string.provider_search_load_more)) }
                    }
                }
            }
        }
    }
}
