package com.milu.music.ui.screen.discover

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.milu.cloud.api.CloudMusicRepository
import com.milu.cloud.api.CloudPlaylist
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.ui.adaptiveWindowSize
import com.milu.music.ui.component.LazyColumn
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
import top.yukonga.miuix.kmp.basic.TabRowDefaults
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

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

internal data class DiscoverCategoryFeed(
    val playlists: List<CloudPlaylist> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val failed: Boolean = false,
)

internal class DiscoverPlaylistsState(
    private val music: CloudMusicRepository,
    private val scope: CoroutineScope,
) {
    var category by mutableStateOf(DiscoverCategory.RECOMMENDED)
        private set

    private val feeds = mutableStateMapOf<DiscoverCategory, DiscoverCategoryFeed>()
    private val jobs = mutableMapOf<DiscoverCategory, Job>()
    private val generations = mutableMapOf<DiscoverCategory, Int>()

    fun feedFor(target: DiscoverCategory): DiscoverCategoryFeed =
        feeds[target] ?: DiscoverCategoryFeed()

    fun ensureLoaded() {
        ensureCategoryLoaded(category, debounce = false)
    }

    fun select(target: DiscoverCategory, debounce: Boolean = false) {
        category = target
        ensureCategoryLoaded(target, debounce = debounce)
    }

    fun refresh(target: DiscoverCategory = category) =
        request(target, force = true, debounce = false)

    fun retry(target: DiscoverCategory = category) =
        request(target, force = true, debounce = false)

    fun ensureCategoryLoaded(target: DiscoverCategory, debounce: Boolean = false) {
        val current = feeds[target]
        if (current != null && (current.loading || (current.loaded && !current.failed))) return
        request(target, force = false, debounce = debounce)
    }

    private fun request(target: DiscoverCategory, force: Boolean, debounce: Boolean) {
        val existing = feeds[target]
        if (!force && existing != null && existing.loaded && !existing.failed) return
        val generation = (generations[target] ?: 0) + 1
        generations[target] = generation
        jobs[target]?.cancel()
        feeds[target] = DiscoverCategoryFeed(
            playlists = if (force) emptyList() else existing?.playlists.orEmpty(),
            loading = true,
            loaded = false,
            failed = false,
        )
        jobs[target] = scope.launch {
            try {
                if (debounce) delay(CATEGORY_SWITCH_DEBOUNCE_MS)
                val result = loadWithRetry(target)
                if (generations[target] != generation) return@launch
                feeds[target] = DiscoverCategoryFeed(
                    playlists = result,
                    loading = false,
                    loaded = true,
                    failed = false,
                )
            } catch (cancelled: CancellationException) {
                if (generations[target] == generation) {
                    val prev = feeds[target]
                    if (prev != null && prev.loading && !prev.loaded) {
                        feeds[target] = prev.copy(loading = false)
                    }
                }
                throw cancelled
            } catch (_: Exception) {
                if (generations[target] != generation) return@launch
                feeds[target] = DiscoverCategoryFeed(
                    playlists = emptyList(),
                    loading = false,
                    loaded = true,
                    failed = true,
                )
            }
        }
    }

    private suspend fun loadWithRetry(requestedCategory: DiscoverCategory): List<CloudPlaylist> =
        try {
            music.explorePlaylists(requestedCategory.apiName, DISCOVER_PLAYLIST_LIMIT)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // NetEase briefly rate-limits bursts; one short backoff usually recovers.
            delay(FAILURE_RETRY_DELAY_MS)
            music.explorePlaylists(requestedCategory.apiName, DISCOVER_PLAYLIST_LIMIT)
        }

    private companion object {
        const val DISCOVER_PLAYLIST_LIMIT = 50
        const val CATEGORY_SWITCH_DEBOUNCE_MS = 180L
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

// Keep horizontal edge drags inside the category tab bar from dragging the root tab pager.
private object TabRowHorizontalEdgeGuard : NestedScrollConnection {
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset = if (available.x == 0f) Offset.Zero else Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (available.x == 0f) Velocity.Zero else Velocity(available.x, 0f)
}

@Composable
internal fun DiscoverCategoryTabBar(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val categories = remember { DiscoverCategory.entries }
    val tabLabels = categories.map { stringResource(it.titleRes) }
    val safeIndex = selectedIndex.coerceIn(0, (categories.size - 1).coerceAtLeast(0))
    Box(
        modifier = modifier
            .fillMaxWidth()
            .nestedScroll(TabRowHorizontalEdgeGuard)
            .padding(horizontal = 12.dp)
            .padding(top = 4.dp, bottom = 10.dp),
    ) {
        TabRow(
            tabs = tabLabels,
            selectedTabIndex = safeIndex,
            onTabSelected = onSelect,
            colors = TabRowDefaults.tabRowColors(
                backgroundColor = Color.Transparent,
            ),
            minWidth = 98.dp,
            maxWidth = 112.dp,
        )
    }
}

@Composable
internal fun DiscoverScreen(
    state: DiscoverPlaylistsState,
    pagerState: PagerState,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    onCloudPlaylistClick: (CloudPlaylist) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val categories = remember { DiscoverCategory.entries }
    val listStates = remember(listState, categories.size) {
        List(categories.size) { index -> if (index == 0) listState else LazyListState() }
    }
    val window = adaptiveWindowSize()
    val landscape = window.width > window.height
    val direction = LocalLayoutDirection.current
    val flingBehavior = PagerDefaults.flingBehavior(
        state = pagerState,
        snapAnimationSpec = PagerNavigationSpringSpec,
    )

    LaunchedEffect(pagerState, state) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            val target = categories.getOrNull(page) ?: return@collect
            state.select(target, debounce = true)
        }
    }

    HorizontalPager(
        state = pagerState,
        modifier = modifier.fillMaxSize(),
        beyondViewportPageCount = 1,
        flingBehavior = flingBehavior,
        overscrollEffect = null,
        key = { page -> categories.getOrNull(page)?.name ?: page },
    ) { page ->
        val pageCategory = categories[page]
        val feed = state.feedFor(pageCategory)
        val activeScrollBehavior = scrollBehavior.takeIf { page == pagerState.currentPage }
        DiscoverCategoryGrid(
            category = pageCategory,
            feed = feed,
            listState = listStates[page],
            scrollBehavior = scrollBehavior,
            activeScrollBehavior = activeScrollBehavior,
            landscape = landscape,
            direction = direction,
            contentPadding = contentPadding,
            onRetry = { state.retry(pageCategory) },
            onRefresh = { state.refresh(pageCategory) },
            onCloudPlaylistClick = onCloudPlaylistClick,
        )
    }
}

@Composable
private fun DiscoverCategoryGrid(
    category: DiscoverCategory,
    feed: DiscoverCategoryFeed,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    activeScrollBehavior: ScrollBehavior?,
    landscape: Boolean,
    direction: androidx.compose.ui.unit.LayoutDirection,
    contentPadding: PaddingValues,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    onCloudPlaylistClick: (CloudPlaylist) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = playlistGridColumnCount(
            landscape = landscape,
            availableWidth = contentPadding.gridViewportWidth(maxWidth, direction),
        )
        LazyColumn(
            state = listState,
            contentPadding = contentPadding.adjustPadding(
                top = { it + 4.dp },
                bottom = { it + 16.dp },
            ),
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior = activeScrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            overscrollEffect = null,
        ) {
            when {
                feed.loading && feed.playlists.isEmpty() ->
                    item(key = "discover_loading_${category.name}", contentType = "empty") {
                        CloudPlaylistsLoadingCard()
                    }

                feed.failed && feed.playlists.isEmpty() ->
                    item(key = "discover_error_${category.name}", contentType = "empty") {
                        CloudPlaylistsMessageCard(
                            message = stringResource(R.string.cloud_discover_load_failed),
                            actionLabel = stringResource(R.string.cloud_library_retry),
                            onAction = onRetry,
                        )
                    }

                feed.playlists.isEmpty() && feed.loaded ->
                    item(key = "discover_empty_${category.name}", contentType = "empty") {
                        CloudPlaylistsMessageCard(
                            message = stringResource(R.string.cloud_discover_empty),
                            actionLabel = stringResource(R.string.cloud_library_refresh),
                            onAction = onRefresh,
                        )
                    }

                feed.playlists.isEmpty() ->
                    item(key = "discover_idle_${category.name}", contentType = "empty") {
                        CloudPlaylistsLoadingCard()
                    }

                else -> {
                    items(
                        items = feed.playlists.chunked(columns),
                        key = { row -> "discover_row_${category.name}_${row.first().id}" },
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
