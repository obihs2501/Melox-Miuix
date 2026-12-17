package com.lladlam.melox.ui.miuix

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lladlam.melox.core.account.NeteaseSessionStore
import com.lladlam.melox.core.library.NeteasePlaylistSummary
import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.playback.PlaybackCommands
import com.lladlam.melox.ui.account.MeloXNeteaseLoginActivity
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs

@Composable
internal fun CloudHome(catalog: CloudCatalog, session: NeteaseSessionStore, login: () -> Unit,
    library: () -> Unit, open: (CloudCollection) -> Unit) {
    val feed = catalog.recommendations
    val playlists = catalog.playlists.value.orEmpty()
    val songs = feed.value.orEmpty()
    val heading = if (session.isLoggedIn) "每日推荐" else "华语热门"
    LazyColumn(Modifier.fillMaxSize(), contentPadding = DockPadding) {
        item {
            Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) {
                Text("首页", style = MiuixTheme.textStyles.title4, fontWeight = FontWeight.Medium)
            }
        }
        item { Section(heading) { open(CloudCollection(heading, if (session.isLoggedIn) Feed.Daily else Feed.Popular)) } }
        item {
            when {
                feed.failed -> Hint("推荐加载失败，点击重试", feed::retry)
                feed.value == null -> Hint("正在加载推荐…")
                songs.isEmpty() -> Hint("暂无推荐，点击刷新", feed::retry)
                else -> Recommendations(songs)
            }
        }
        item { Section("歌单", library) }
        if (!session.isLoggedIn) item { LoginCard(login) }
        else if (playlists.isEmpty()) item { LibraryStatus(catalog, session, library) }
        else playlistGrid(playlists.take(4), 2, open)
    }
}

@Composable
private fun Recommendations(songs: List<SearchSong>) {
    val context = LocalContext.current
    val pager = rememberPagerState { songs.size }
    HorizontalPager(state = pager, pageSize = PageSize.Fixed(220.dp), contentPadding = PaddingValues(horizontal = 16.dp),
        pageSpacing = 12.dp, beyondViewportPageCount = 1, modifier = Modifier.fillMaxWidth()) { index ->
        val song = songs[index]
        Box(Modifier.fillMaxWidth().height(290.dp).graphicsLayer {
            val distance = abs(pager.currentPage - index + pager.currentPageOffsetFraction).coerceAtMost(1f)
            scaleY = 1f - .025f * distance
        }.clip(RoundedCornerShape(20.dp)).clickable {
            PlaybackCommands.playQueue(context, songs, song.id, selectedOccurrence = index)
        }) {
            Cover(song.artworkUrl, Modifier.matchParentSize(), 0)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent,
                .48f to Color.Transparent, 1f to Color.Black.copy(alpha = .76f))))
            TrackInfo(song.name, song.artists, Modifier.align(Alignment.BottomStart).padding(horizontal = 18.dp, vertical = 14.dp), Color.White)
        }
    }
}

@Composable
private fun LoginCard(login: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), onClick = login) {
        Column(Modifier.padding(18.dp)) {
            Text("登录网易云音乐", style = MiuixTheme.textStyles.title4)
            Spacer(Modifier.height(5.dp))
            Text("查看每日推荐、喜欢的音乐和收藏歌单", color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Spacer(Modifier.height(20.dp))
            Text("去登录", color = MiuixTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun LibraryStatus(catalog: CloudCatalog, session: NeteaseSessionStore, retry: () -> Unit) {
    val state = catalog.playlists
    when {
        session.errorMessage != null -> Hint("账号信息读取失败，点击刷新", retry)
        state.failed -> Hint("歌单加载失败，点击重试", state::retry)
        state.value == null -> Hint("正在同步网易云歌单…")
        else -> Hint("暂无歌单")
    }
}

private fun LazyListScope.playlistGrid(playlists: List<NeteasePlaylistSummary>, columns: Int, open: (CloudCollection) -> Unit) {
    items(playlists.chunked(columns)) { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (playlist in row) Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable {
                open(CloudCollection(playlist.name, Feed.Playlist, playlist.id))
            }) {
                Cover(playlist.coverUrl, Modifier.fillMaxWidth().aspectRatio(if (columns == 2) 1.5f else 1f), 16)
                Text(playlist.name, modifier = Modifier.padding(top = 6.dp, start = 3.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
                Text("${playlist.trackCount} 首", modifier = Modifier.padding(start = 3.dp), style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
internal fun CloudLibrary(catalog: CloudCatalog, session: NeteaseSessionStore, login: () -> Unit, refresh: () -> Unit, open: (CloudCollection) -> Unit) {
    val playlists = catalog.playlists.value.orEmpty()
    val user = session.profile
    LazyColumn(Modifier.fillMaxSize(), contentPadding = DockPadding) {
        item { PageTitle("音乐库") { if (session.isLoggedIn) Text("刷新", modifier = Modifier.clickable(onClick = refresh).padding(12.dp), color = MiuixTheme.colorScheme.primary) } }
        if (!session.isLoggedIn) item { LoginCard(login) } else {
            if (user != null) item {
                Row(Modifier.fillMaxWidth().clickable(onClick = login).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(user.avatarUrl, Modifier.size(52.dp), 26)
                    Spacer(Modifier.width(12.dp))
                    TrackInfo(user.nickname, "网易云音乐 · ${playlists.size} 个歌单", Modifier.weight(1f))
                }
            }
            item { Section("最近播放") { open(CloudCollection("最近播放", Feed.Recent)) } }
            if (playlists.isEmpty()) item { LibraryStatus(catalog, session, refresh) }
            else {
                val (mine, saved) = playlists.partition { it.creatorUserId == user?.userId || it.specialType == 5 }
                if (mine.isNotEmpty()) {
                    item { Section("创建的歌单") }
                    playlistGrid(mine, 3, open)
                }
                if (saved.isNotEmpty()) {
                    item { Section("收藏的歌单") }
                    playlistGrid(saved, 3, open)
                }
            }
        }
    }
}

@Composable
internal fun SongsPage(catalog: CloudCatalog, session: NeteaseSessionStore, login: () -> Unit, open: (CloudCollection) -> Unit) {
    val field = rememberTextFieldState(catalog.query)
    val focus = LocalFocusManager.current
    val search = catalog.search
    val searched = catalog.query.isNotEmpty()
    val list = rememberLazyListState()
    LaunchedEffect(catalog.query) { list.scrollToItem(0) }
    val submit = { catalog.submit(field.text.toString()); focus.clearFocus() }
    Column(Modifier.fillMaxSize()) {
        PageTitle("歌曲") {
            if (searched) Text("取消搜索", modifier = Modifier.clickable {
                field.edit { replace(0, length, "") }
                catalog.submit("")
                focus.clearFocus()
            }.padding(10.dp), color = MiuixTheme.colorScheme.primary)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(state = field, modifier = Modifier.weight(1f), label = "搜索网易云音乐", useLabelAsPlaceholder = true,
                cornerRadius = 24.dp, lineLimits = TextFieldLineLimits.SingleLine, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = { submit() })
            IconButton(onClick = submit) { Icon(rememberSymbolPainter(MiuixIcons.Symbol.Search), contentDescription = "搜索") }
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = DockPadding) {
            if (searched) {
                val result = search.value
                trackRows(result?.items.orEmpty(), catalog, login)
                item {
                    when {
                        search.failed -> Hint("搜索失败，点击重试", search::retry)
                        search.loading || result == null -> Hint("正在搜索…")
                        result.items.isEmpty() -> Hint("没有找到相关歌曲")
                        result.more -> Hint("加载更多") { catalog.requestedPage = result.page + 1 }
                    }
                }
            } else {
                if (session.isLoggedIn) item { Section("私人 FM") { open(CloudCollection("私人 FM", Feed.Radio)) } }
                item { Section(if (session.isLoggedIn) "每日推荐" else "华语热门") }
                trackRows(catalog.recommendations.value.orEmpty(), catalog, login)
                if (catalog.recommendations.failed) item { Hint("加载失败，点击重试", catalog.recommendations::retry) }
            }
        }
    }
}

@Composable
internal fun CollectionPage(collection: CloudCollection, catalog: CloudCatalog, onBack: () -> Unit) {
    val context = LocalContext.current
    val state = remember(collection, catalog) { LoadState<List<SearchSong>>() }
    LaunchedEffect(state, state.revision) { state.load { catalog.songs(collection) } }
    val songs = state.value.orEmpty()
    Column(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward), contentDescription = "返回") }
            Text(collection.name, style = MiuixTheme.textStyles.title4, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = DockPadding) {
            item {
                when {
                    state.failed -> Hint("加载失败，点击重试", state::retry)
                    state.value == null -> Hint("正在加载歌曲…")
                    songs.isEmpty() -> Hint("暂无歌曲")
                    else -> Section("播放全部 · ${songs.size} 首") {
                        PlaybackCommands.playQueue(context, songs, songs.first().id, playlistId = collection.playlistId)
                    }
                }
            }
            trackRows(songs, catalog, { MeloXNeteaseLoginActivity.launch(context) }, collection.playlistId)
        }
    }
}
