package com.milu.music.ui.screen.discover

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.milu.cloud.api.CloudMusicRepository
import com.milu.cloud.api.CloudPlaylist
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.ui.adaptiveWindowSize
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.library.PlaylistGridHorizontalPadding
import com.milu.music.ui.component.library.gridViewportWidth
import com.milu.music.ui.component.library.playlistGridColumnCount
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.screen.playlist.CloudPlaylistCard
import com.milu.music.ui.screen.playlist.CloudPlaylistsLoadingCard
import com.milu.music.ui.screen.playlist.CloudPlaylistsMessageCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.utils.springAnimateToPage

/** Explore feed categories; [apiName] is the NetEase category name sent to the server. */
internal enum class DiscoverCategory(val apiName: String, @StringRes val titleRes: Int) {
    RECOMMENDED("推荐歌单", R.string.cloud_discover_category_recommended),
    CHARTS("排行榜", R.string.cloud_discover_category_charts),
    HIGH_QUALITY("精品歌单", R.string.cloud_discover_category_high_quality),
    ALL("全部", R.string.cloud_discover_category_all),
    MANDARIN("华语", R.string.cloud_discover_category_mandarin),
    WESTERN("欧美", R.string.cloud_discover_category_western),
    POP("流行", R.string.cloud_discover_category_pop),
    ROCK("摇滚", R.string.cloud_discover_category_rock),
    FOLK("民谣", R.string.cloud_discover_category_folk),
    ELECTRONIC("电子", R.string.cloud_discover_category_electronic),
    LIGHT("轻音乐", R.string.cloud_discover_category_light),
    SOUNDTRACK("影视原声", R.string.cloud_discover_category_soundtrack),
    ACG("ACG", R.string.cloud_discover_category_acg),
}

internal class DiscoverPlaylistsState(
    private val music: CloudMusicRepository,
    private val scope: CoroutineScope,
) {
    var category by mutableStateOf(DiscoverCategory.RECOMMENDED)
        private set
    var playlists by mutableStateOf<List<CloudPlaylist>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private val cache = mutableMapOf<DiscoverCategory, List<CloudPlaylist>>()
    private var generation = 0
    private var job: Job? = null

    fun ensureLoaded() {
        if (loading || loaded) return
        refresh()
    }

    fun select(target: DiscoverCategory) {
        if (target == category) return
        category = target
        val cached = cache[target]
        if (cached != null) {
            generation++
            job?.cancel()
            playlists = cached
            loading = false
            loaded = true
            failed = false
            return
        }
        request(debounce = true)
    }

    fun refresh() = request(debounce = false)

    fun retry() = request(debounce = false)

    fun peekCached(target: DiscoverCategory): List<CloudPlaylist> = cache[target].orEmpty()

    fun isCached(target: DiscoverCategory): Boolean = cache.containsKey(target)

    private fun request(debounce: Boolean) {
        generation++
        job?.cancel()
        val requestedCategory = category
        val requestGeneration = generation
        val cached = cache[requestedCategory]
        if (cached != null) {
            playlists = cached
            loading = false
            loaded = true
            failed = false
            return
        }
        playlists = emptyList()
        loaded = false
        failed = false
        loading = true
        job = scope.launch {
            try {
                if (debounce) delay(CATEGORY_SWITCH_DEBOUNCE_MS)
                val result = loadWithRetry(requestedCategory)
                if (requestGeneration != generation) return@launch
                cache[requestedCategory] = result
                playlists = result
                loaded = true
                failed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requestGeneration != generation) return@launch
                loaded = true
                failed = true
            } finally {
                if (requestGeneration == generation) {
                    loading = false
                }
            }
        }
    }

    private suspend fun loadWithRetry(requestedCategory: DiscoverCategory): List<CloudPlaylist> =
        try {
            music.explorePlaylists(requestedCategory.apiName, DISCOVER_PLAYLIST_LIMIT)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            delay(FAILURE_RETRY_DELAY_MS)
            music.explorePlaylists(requestedCategory.apiName, DISCOVER_PLAYLIST_LIMIT)
        }

    private companion object {
        const val DISCOVER_PLAYLIST_LIMIT = 50
        const val CATEGORY_SWITCH_DEBOUNCE_MS = 250L
        const val FAILURE_RETRY_DELAY_MS = 700L
    }
}

@Composable
internal fun rememberDiscoverPlaylistsState(): DiscoverPlaylistsState {
    val context = LocalContext.current
    val cloud = remember(context) {
        (context.applicationContext as MeloxApplication).cloud
    }
    val scope = rememberCoroutineScope()
    return remember(cloud, scope) { DiscoverPlaylistsState(cloud.music, scope) }
}

@Composable
internal fun DiscoverScreen(
    state: DiscoverPlaylistsState,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    onCloudPlaylistClick: (CloudPlaylist) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val categories = remember { DiscoverCategory.entries }
    val tabLabels = remember(categories) { categories.map { stringResource(it.titleRes) } }
    val pagerState = rememberPagerState(
        initialPage = categories.indexOf(state.category).coerceAtLeast(0),
        pageCount = { categories.size },
    )
    val scope = rememberCoroutineScope()

    LaunchedEffect(pagerState, state) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            val target = categories.getOrNull(page) ?: return@collect
            if (target != state.category) {
                state.select(target)
            }
        }
    }

    LaunchedEffect(state.category, categories) {
        val targetIndex = categories.indexOf(state.category)
        if (targetIndex >= 0 && pagerState.currentPage != targetIndex && !pagerState.isScrollInProgress) {
            pagerState.springAnimateToPage(targetIndex)
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val flingBehavior = PagerDefaults.flingBehavior(
            state = pagerState,
            snapAnimationSpec = PagerNavigationSpringSpec,
        )
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            flingBehavior = flingBehavior,
            key = { page -> categories.getOrNull(page)?.name ?: page },
            pageContent = { page ->
                val pageCategory = categories[page]
                val isSelectedPage = pageCategory == state.category
                val pageListState = remember(page) {
                    if (page == 0) listState else LazyListState()
                }
                DiscoverCategoryPage(
                    state = state,
                    pageCategory = pageCategory,
                    selected = isSelectedPage,
                    listState = pageListState,
                    scrollBehavior = scrollBehavior,
                    contentPadding = contentPadding,
                    onCategorySelected = { index ->
                        scope.launch { pagerState.springAnimateToPage(index) }
                    },
                    onCloudPlaylistClick = onCloudPlaylistClick,
                )
            },
        )
    }
}

@Composable
private fun DiscoverCategoryPage(
    state: DiscoverPlaylistsState,
    pageCategory: DiscoverCategory,
    selected: Boolean,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    contentPadding: PaddingValues,
    onCategorySelected: (Int) -> Unit,
    onCloudPlaylistClick: (CloudPlaylist) -> Unit,
) {
    val categories = remember { DiscoverCategory.entries }
    val tabLabels = remember(categories) { categories.map { stringResource(it.titleRes) } }
    val selectedIndex = categories.indexOf(pageCategory).coerceAtLeast(0)
    val window = adaptiveWindowSize()
    val landscape = window.width > window.height
    val direction = LocalLayoutDirection.current
    val pagePlaylists = if (selected) {
        state.playlists
    } else {
        state.peekCached(pageCategory)
    }
    val pageLoading = selected && state.loading
    val pageLoaded = if (selected) state.loaded else state.isCached(pageCategory)
    val pageFailed = selected && state.failed

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = playlistGridColumnCount(
            landscape = landscape,
            availableWidth = contentPadding.gridViewportWidth(maxWidth, direction),
        )
        LazyColumn(
            state = listState,
            contentPadding = contentPadding.adjustPadding(
                top = { it + 8.dp },
                bottom = { it + 16.dp },
            ),
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior = scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            overscrollEffect = null,
        ) {
            item(key = "discover_tabs", contentType = "tabs") {
                TabRow(
                    tabs = tabLabels,
                    selectedTabIndex = selectedIndex,
                    onTabSelected = onCategorySelected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                )
            }
            when {
                pageLoading && pagePlaylists.isEmpty() ->
                    item(key = "discover_loading", contentType = "empty") {
                        CloudPlaylistsLoadingCard()
                    }

                pageFailed && pagePlaylists.isEmpty() ->
                    item(key = "discover_error", contentType = "empty") {
                        CloudPlaylistsMessageCard(
                            message = stringResource(R.string.cloud_discover_load_failed),
                            actionLabel = stringResource(R.string.cloud_library_retry),
                            onAction = state::retry,
                        )
                    }

                pagePlaylists.isEmpty() && pageLoaded ->
                    item(key = "discover_empty", contentType = "empty") {
                        CloudPlaylistsMessageCard(
                            message = stringResource(R.string.cloud_discover_empty),
                            actionLabel = stringResource(R.string.cloud_library_refresh),
                            onAction = state::refresh,
                        )
                    }

                else -> {
                    items(
                        items = pagePlaylists.chunked(columns),
                        key = { row -> "discover_row_${pageCategory.name}_${row.first().id}" },
                        contentType = { "discover_row" },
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
                }
            }
        }
    }
}
