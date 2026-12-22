package com.milu.music.ui.screen.asmr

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
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.asmr.AsmrApiClient
import com.milu.music.asmr.AsmrWork
import com.milu.music.asmr.AsmrWorkOrder
import com.milu.music.ui.adaptiveWindowSize
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.PageCard
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.library.PlaylistGridHorizontalPadding
import com.milu.music.ui.component.library.gridViewportWidth
import com.milu.music.ui.component.library.playlistGridColumnCount
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.screen.playlist.CloudPlaylistsLoadingCard
import com.milu.music.ui.screen.playlist.CloudPlaylistsMessageCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.TabRowDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

internal enum class AsmrDiscoverCategory(
    @StringRes val titleRes: Int,
    val order: AsmrWorkOrder = AsmrWorkOrder.DL_COUNT,
    val tagAliases: List<String> = emptyList(),
    val fallbackKeyword: String = "",
    val forceSubtitle: Boolean = false,
) {
    SUBTITLED(R.string.asmr_cat_subtitled, order = AsmrWorkOrder.CREATE_DATE, forceSubtitle = true),
    LATEST(R.string.asmr_cat_latest, order = AsmrWorkOrder.RELEASE),
    POPULAR(R.string.asmr_cat_popular, order = AsmrWorkOrder.DL_COUNT),
    RATED(R.string.asmr_cat_rated, order = AsmrWorkOrder.RATING),
    SLEEP(
        R.string.asmr_cat_sleep,
        tagAliases = listOf("安眠", "睡眠", "助眠", "哄睡", "添い寝", "陪睡", "催眠音声", "催眠"),
        fallbackKeyword = "安眠",
    ),
    EAR(
        R.string.asmr_cat_ear,
        tagAliases = listOf("掏耳", "耳かき", "耳掃除", "舔耳", "耳舐め"),
        fallbackKeyword = "耳かき",
    ),
    HEAL(
        R.string.asmr_cat_heal,
        tagAliases = listOf("治愈", "癒し", "治癒", "放松"),
        fallbackKeyword = "癒し",
    ),
    WHISPER(
        R.string.asmr_cat_whisper,
        tagAliases = listOf("耳语", "囁き", "ささやき", "呢喃", "低语"),
        fallbackKeyword = "囁き",
    ),
    BINAURAL(
        R.string.asmr_cat_binaural,
        tagAliases = listOf("双声道", "立体声", "バイノーラル", "ダミヘ", "バイノーラル/ダミヘ", "人头麦"),
        fallbackKeyword = "バイノーラル",
    ),
}

internal data class AsmrCategoryFeed(
    val works: List<AsmrWork> = emptyList(),
    val page: Int = 0,
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val loaded: Boolean = false,
    val failed: Boolean = false,
)

internal class AsmrDiscoverState(
    private val api: AsmrApiClient,
    private val scope: CoroutineScope,
    private val subtitleOnlyDefault: () -> Boolean,
) {
    var category by mutableStateOf(AsmrDiscoverCategory.SUBTITLED)
        private set
    private val feeds = mutableStateMapOf<AsmrDiscoverCategory, AsmrCategoryFeed>()
    private val jobs = mutableMapOf<AsmrDiscoverCategory, Job>()

    fun feedFor(cat: AsmrDiscoverCategory): AsmrCategoryFeed = feeds[cat] ?: AsmrCategoryFeed()

    fun ensureLoaded() = ensureCategoryLoaded(category)

    fun select(cat: AsmrDiscoverCategory, debounce: Boolean = false) {
        category = cat
        ensureCategoryLoaded(cat, debounce)
    }

    fun ensureCategoryLoaded(cat: AsmrDiscoverCategory, debounce: Boolean = false) {
        val current = feeds[cat]
        if (current != null && (current.loading || (current.loaded && !current.failed))) return
        loadPage(cat, nextPage = 1, append = false, debounce = debounce)
    }

    fun retry(cat: AsmrDiscoverCategory) = loadPage(cat, nextPage = 1, append = false, debounce = false)

    fun loadMore(cat: AsmrDiscoverCategory) {
        val current = feeds[cat] ?: return
        if (current.loading || current.loadingMore || !current.hasMore) return
        loadPage(cat, nextPage = current.page + 1, append = true, debounce = false)
    }

    private fun loadPage(cat: AsmrDiscoverCategory, nextPage: Int, append: Boolean, debounce: Boolean) {
        jobs[cat]?.cancel()
        val prev = feeds[cat] ?: AsmrCategoryFeed()
        feeds[cat] = if (append) {
            prev.copy(loadingMore = true)
        } else {
            prev.copy(loading = true, failed = false)
        }
        jobs[cat] = scope.launch {
            try {
                if (debounce) delay(160L)
                val subOnly = cat.forceSubtitle || subtitleOnlyDefault()
                val res = if (cat.tagAliases.isEmpty() && cat.fallbackKeyword.isBlank()) {
                    api.fetchWorks(order = cat.order, page = nextPage, pageSize = 20, subtitleOnly = subOnly)
                } else {
                    val primaryQuery = api.resolveTagQuery(cat.tagAliases, cat.fallbackKeyword)
                    val primary = api.searchWorks(
                        keyword = primaryQuery,
                        order = cat.order,
                        page = nextPage,
                        pageSize = 20,
                        subtitleOnly = subOnly,
                    )
                    if (primary.works.isNotEmpty() || primaryQuery == cat.fallbackKeyword) {
                        primary
                    } else {
                        api.searchWorks(
                            keyword = cat.fallbackKeyword,
                            order = cat.order,
                            page = nextPage,
                            pageSize = 20,
                            subtitleOnly = subOnly,
                        )
                    }
                }
                val merged = if (append) {
                    (prev.works + res.works).distinctBy(AsmrWork::id)
                } else {
                    res.works
                }
                feeds[cat] = AsmrCategoryFeed(
                    works = merged,
                    page = nextPage,
                    hasMore = res.hasMore,
                    loading = false,
                    loadingMore = false,
                    loaded = true,
                    failed = false,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                feeds[cat] = prev.copy(
                    loading = false,
                    loadingMore = false,
                    loaded = true,
                    failed = !append,
                )
            }
        }
    }
}

@Composable
internal fun rememberAsmrDiscoverState(subtitleOnlyDefault: () -> Boolean): AsmrDiscoverState {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as MeloxApplication }
    val scope = rememberCoroutineScope()
    return remember(app, scope) { AsmrDiscoverState(app.asmrApi, scope, subtitleOnlyDefault) }
}

private object AsmrTabRowEdgeGuard : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (available.x == 0f) Offset.Zero else Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (available.x == 0f) Velocity.Zero else Velocity(available.x, 0f)
}

@Composable
internal fun AsmrDiscoverTabBar(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val categories = remember { AsmrDiscoverCategory.entries }
    val labels = categories.map { stringResource(it.titleRes) }
    val safeIndex = selectedIndex.coerceIn(0, (categories.size - 1).coerceAtLeast(0))
    Box(
        modifier = modifier
            .fillMaxWidth()
            .nestedScroll(AsmrTabRowEdgeGuard)
            .padding(horizontal = 12.dp)
            .padding(top = 4.dp, bottom = 10.dp),
    ) {
        TabRow(
            tabs = labels,
            selectedTabIndex = safeIndex,
            onTabSelected = onSelect,
            colors = TabRowDefaults.tabRowColors(backgroundColor = Color.Transparent),
            minWidth = 98.dp,
            maxWidth = 112.dp,
        )
    }
}

@Composable
internal fun AsmrDiscoverScreen(
    state: AsmrDiscoverState,
    pagerState: PagerState,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    onWorkClick: (AsmrWork) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val categories = remember { AsmrDiscoverCategory.entries }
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
        val category = categories[page]
        val feed = state.feedFor(category)
        val activeScroll = scrollBehavior.takeIf { page == pagerState.currentPage }
        AsmrWorkGridPage(
            pageKey = category.name,
            works = feed.works,
            loading = feed.loading,
            loadingMore = feed.loadingMore,
            loaded = feed.loaded,
            failed = feed.failed,
            hasMore = feed.hasMore,
            listState = listStates[page],
            scrollBehavior = scrollBehavior,
            activeScrollBehavior = activeScroll,
            landscape = landscape,
            direction = direction,
            contentPadding = contentPadding,
            onRetry = { state.retry(category) },
            onLoadMore = { state.loadMore(category) },
            onWorkClick = onWorkClick,
        )
    }
}

@Composable
internal fun AsmrSearchResultsScreen(
    query: String,
    subtitleOnly: Boolean,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    onWorkClick: (AsmrWork) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as MeloxApplication }
    val scope = rememberCoroutineScope()
    var works by remember { mutableStateOf<List<AsmrWork>>(emptyList()) }
    var page by remember { mutableStateOf(1) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun runSearch(targetPage: Int, append: Boolean) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            works = emptyList()
            loaded = false
            loading = false
            failed = false
            return
        }
        scope.launch {
            if (append) loadingMore = true else {
                loading = true
                failed = false
            }
            try {
                val res = app.asmrApi.searchWorks(
                    keyword = trimmed,
                    order = AsmrWorkOrder.DL_COUNT,
                    page = targetPage,
                    pageSize = 20,
                    subtitleOnly = subtitleOnly,
                )
                works = if (append) (works + res.works).distinctBy(AsmrWork::id) else res.works
                page = targetPage
                hasMore = res.hasMore
                loaded = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!append) failed = true
                loaded = true
            } finally {
                loading = false
                loadingMore = false
            }
        }
    }

    LaunchedEffect(query, subtitleOnly) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            works = emptyList()
            loaded = false
            loading = false
            return@LaunchedEffect
        }
        delay(320L)
        runSearch(1, append = false)
    }

    val window = adaptiveWindowSize()
    val landscape = window.width > window.height
    val direction = LocalLayoutDirection.current
    AsmrWorkGridPage(
        pageKey = "search_$query",
        works = works,
        loading = loading,
        loadingMore = loadingMore,
        loaded = loaded,
        failed = failed,
        hasMore = hasMore,
        listState = listState,
        scrollBehavior = scrollBehavior,
        activeScrollBehavior = scrollBehavior,
        landscape = landscape,
        direction = direction,
        contentPadding = contentPadding,
        onRetry = { runSearch(1, append = false) },
        onLoadMore = { runSearch(page + 1, append = true) },
        onWorkClick = onWorkClick,
        modifier = modifier,
    )
}

@Composable
private fun AsmrWorkGridPage(
    pageKey: String,
    works: List<AsmrWork>,
    loading: Boolean,
    loadingMore: Boolean,
    loaded: Boolean,
    failed: Boolean,
    hasMore: Boolean,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    activeScrollBehavior: ScrollBehavior?,
    landscape: Boolean,
    direction: androidx.compose.ui.unit.LayoutDirection,
    contentPadding: PaddingValues,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onWorkClick: (AsmrWork) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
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
                loading && works.isEmpty() ->
                    item(key = "asmr_loading_$pageKey", contentType = "empty") {
                        CloudPlaylistsLoadingCard()
                    }

                failed && works.isEmpty() ->
                    item(key = "asmr_error_$pageKey", contentType = "empty") {
                        CloudPlaylistsMessageCard(
                            message = stringResource(R.string.asmr_load_failed),
                            actionLabel = stringResource(R.string.cloud_library_retry),
                            onAction = onRetry,
                        )
                    }

                works.isEmpty() && loaded ->
                    item(key = "asmr_empty_$pageKey", contentType = "empty") {
                        CloudPlaylistsMessageCard(
                            message = stringResource(R.string.asmr_empty),
                            actionLabel = stringResource(R.string.cloud_library_refresh),
                            onAction = onRetry,
                        )
                    }

                works.isEmpty() ->
                    item(key = "asmr_idle_$pageKey", contentType = "empty") {
                        CloudPlaylistsLoadingCard()
                    }

                else -> {
                    items(
                        items = works.chunked(columns),
                        key = { row -> "asmr_row_${pageKey}_${row.first().id}" },
                        contentType = { "asmr_row" },
                    ) { row ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = PlaylistGridHorizontalPadding)
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            row.forEach { work ->
                                AsmrWorkCard(
                                    work = work,
                                    onClick = { onWorkClick(work) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    if (hasMore) {
                        item(key = "asmr_more_$pageKey") {
                            PageCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp)
                                    .padding(bottom = 12.dp),
                            ) {
                                BasicComponent(
                                    onClick = if (loadingMore) null else onLoadMore,
                                ) {
                                    Text(
                                        text = if (loadingMore) {
                                            stringResource(R.string.cloud_home_quick_loading)
                                        } else {
                                            stringResource(R.string.asmr_load_more)
                                        },
                                        style = MiuixTheme.textStyles.button,
                                        color = MiuixTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
