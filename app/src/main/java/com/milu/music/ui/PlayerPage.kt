package com.milu.music.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.LocalGlassSearchQuery
import com.milu.music.ui.component.LocalMiniPlayerBottomPadding
import com.milu.music.ui.component.PageScaffold
import com.milu.music.ui.component.SmallTopAppBar
import com.milu.music.ui.component.TopAppBar
import com.milu.music.ui.component.TopBarBackdrop
import com.milu.music.ui.component.refreshFixedWallpaperSample
import top.yukonga.miuix.kmp.basic.ScrollBehavior

// Compose forwards a descendant scrollable's leftover post-scroll to ancestor scrollables,
// including the root tab Pager. Consume horizontal leftovers at the root page boundary so
// horizontal rows and pagers inside a page bounce at their own edge instead of dragging
// the root pager toward a neighboring tab.
private object RootPageHorizontalEdgeGuard : NestedScrollConnection {
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset = if (available.x == 0f) Offset.Zero else Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (available.x == 0f) Velocity.Zero else Velocity(available.x, 0f)
}

@Composable
internal fun PlayerPage(
    title: String,
    outerPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    useSmallTopAppBar: Boolean,
    isRootPage: Boolean = true,
    allowHorizontalEdgeHandoff: Boolean = false,
    hasAlphabetIndex: Boolean = false,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    bottomContent: @Composable () -> Unit = {},
    content: @Composable (PaddingValues, ScrollBehavior) -> Unit,
) {
    val landscapeNavigation = LocalLandscapeNavigation.current.takeIf { isRootPage }
    val replaceTitle = landscapeNavigation?.labels?.contains(title) == true
    PageScaffold(
        hasAlphabetIndex = hasAlphabetIndex,
        topBar = {
            TopBarBackdrop {
                if (!isRootPage) {
                    TopAppBar(
                        title = title,
                        scrollBehavior = scrollBehavior,
                        navigationIcon = navigationIcon,
                        actions = actions,
                        bottomContent = bottomContent,
                    )
                } else if (useSmallTopAppBar) {
                    SmallTopAppBar(
                        title = title,
                        inlineTitleEnabled = !replaceTitle,
                        modifier = Modifier,
                        navigationIcon = navigationIcon,
                        actions = actions,
                        scrollBehavior = scrollBehavior,
                        bottomContent = bottomContent,
                    )
                } else {
                    TopAppBar(
                        title = title,
                        modifier = Modifier,
                        navigationIcon = navigationIcon,
                        actions = actions,
                        scrollBehavior = scrollBehavior,
                        bottomContent = bottomContent,
                    )
                }
            }
        },
    ) { innerPadding ->
        val showingSearch = LocalGlassSearchQuery.current != null
        val miniBottom = LocalMiniPlayerBottomPadding.current
        // The page bar owns top/system insets; the outer scaffold owns bottom-bar clearance.
        // Keep the whole scroll viewport above the floating mini player (not just LazyColumn
        // trailing contentPadding, which still draws middle rows underneath the bar). This
        // applies to every platform and to search result lists hosted by PlayerPage.
        val bottomClearance = maxOf(
            outerPadding.calculateBottomPadding(),
            miniBottom,
            innerPadding.calculateBottomPadding(),
        )
        // Keep a visible gap above the floating mini player so the last visible row never
        // looks sliced off against the glass bar edge, and add matching scroll padding so the
        // final rows can scroll fully clear of the bar.
        val viewportBottom = if (bottomClearance > 0.dp) bottomClearance + 14.dp else 0.dp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = viewportBottom)
                .then(
                    if (isRootPage && !allowHorizontalEdgeHandoff) {
                        Modifier.nestedScroll(RootPageHorizontalEdgeGuard)
                    } else {
                        Modifier
                    },
                )
                .then(if (showingSearch) Modifier else Modifier.refreshFixedWallpaperSample()),
        ) {
            content(
                innerPadding.adjustPadding(
                    bottom = { inner -> inner + 24.dp },
                ),
                scrollBehavior,
            )
        }
    }
}
