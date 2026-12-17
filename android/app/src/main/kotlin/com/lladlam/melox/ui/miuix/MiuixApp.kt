package com.lladlam.melox.ui.miuix

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.lladlam.melox.core.account.NeteaseSessionStore
import com.lladlam.melox.core.account.rememberNeteaseSessionStore
import com.lladlam.melox.core.library.NeteaseLibraryClient
import com.lladlam.melox.core.library.NeteasePlaylistDetail
import com.lladlam.melox.core.library.NeteasePlaylistSummary
import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.provider.ThirdPartyMusicSourceConsentStore
import com.lladlam.melox.core.network.NeteaseSearchClient
import com.lladlam.melox.playback.CrossProviderPlaybackPreferences
import com.lladlam.melox.playback.PlaybackCommands
import com.lladlam.melox.ui.MeloXApp
import com.lladlam.melox.ui.account.MeloXNeteaseLoginActivity
import com.lladlam.melox.ui.player.MeloXPlaybackUiState
import com.lladlam.melox.ui.player.rememberMeloXPlaybackUiState
import com.lladlam.melox.ui.provider.MeloXProviderServicesActivity
import com.lladlam.melox.ui.settings.MeloXSettingsDetailActivity
import com.lladlam.melox.ui.settings.SettingsRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.JumpNext
import top.yukonga.miuix.kmp.icon.symbol.JumpPrevious
import top.yukonga.miuix.kmp.icon.symbol.Music1
import top.yukonga.miuix.kmp.icon.symbol.Pause
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.icon.symbol.Playlist
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val TabTitles = listOf("弥乐 Miuix", "搜索", "音乐库", "音源与账号", "设置")

@Composable
fun MiuixApp(openNowPlayingRequest: Int = 0) {
    MeloxMiuixTheme {
        val context = LocalContext.current
        val session = rememberNeteaseSessionStore()
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var showPlayer by rememberSaveable { mutableStateOf(false) }
        var showLegacy by rememberSaveable { mutableStateOf(false) }
        val playback = rememberMeloXPlaybackUiState()

        LaunchedEffect(openNowPlayingRequest) {
            if (openNowPlayingRequest > 0) showPlayer = true
        }

        if (showLegacy) {
            BackHandler { showLegacy = false }
            MeloXApp()
            return@MeloxMiuixTheme
        }
        if (showPlayer) {
            MiuixPlayerScreen(playback, onBack = { showPlayer = false })
            return@MeloxMiuixTheme
        }

        Scaffold(
            topBar = { TopAppBar(title = TabTitles[tab]) },
            bottomBar = {
                Column {
                    MiuixMiniPlayer(playback, onOpenPlayer = { showPlayer = true })
                    NavigationBar {
                        NavigationBarItem(
                            selected = tab == 0,
                            onClick = { tab = 0 },
                            icon = MiuixIcons.Symbol.HomeScreen.toImageVector(),
                            label = "首页",
                        )
                        NavigationBarItem(
                            selected = tab == 1,
                            onClick = { tab = 1 },
                            icon = MiuixIcons.Symbol.Search.toImageVector(),
                            label = "搜索",
                        )
                        NavigationBarItem(
                            selected = tab == 2,
                            onClick = { tab = 2 },
                            icon = MiuixIcons.Symbol.Playlist.toImageVector(),
                            label = "音乐库",
                        )
                        NavigationBarItem(
                            selected = tab == 3,
                            onClick = { tab = 3 },
                            icon = MiuixIcons.Symbol.Music1.toImageVector(),
                            label = "音源",
                        )
                        NavigationBarItem(
                            selected = tab == 4,
                            onClick = { tab = 4 },
                            icon = MiuixIcons.Symbol.Settings.toImageVector(),
                            label = "设置",
                        )
                    }
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (tab) {
                    0 -> HomeTab(
                        context = context,
                        loggedIn = session.isLoggedIn,
                        onOpenSearch = { tab = 1 },
                        onOpenSources = { tab = 3 },
                    )
                    1 -> SearchTab(context)
                    2 -> LibraryTab(context, session, onOpenSources = { tab = 3 })
                    3 -> SourcesTab(context, session)
                    else -> SettingsTab(
                        context = context,
                        onOpenLegacy = { showLegacy = true },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeTab(
    context: android.content.Context,
    loggedIn: Boolean,
    onOpenSearch: () -> Unit,
    onOpenSources: () -> Unit,
) {
    val appContext = context.applicationContext
    val library = remember(appContext) {
        NeteaseLibraryClient({ NeteaseSessionStore.readCookie(appContext) })
    }
    var hotSongs by remember { mutableStateOf<List<SearchSong>>(emptyList()) }
    var dailySongs by remember { mutableStateOf<List<SearchSong>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(loggedIn) {
        loading = true
        error = null
        runCatching { library.topSongs("华语", 12) }
            .onSuccess { hotSongs = it }
            .onFailure { error = it.message ?: "加载热门歌曲失败" }
        dailySongs = if (loggedIn) {
            runCatching { library.dailyRecommendedSongs() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        loading = false
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                onClick = onOpenSearch,
                cornerRadius = 22.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.Search),
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("搜索网易云音乐", style = MiuixTheme.textStyles.title4)
                        Text(
                            if (loggedIn) "已登录，可同步收藏与歌单" else "未登录也可以搜索并播放免费歌曲",
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
        if (!loggedIn) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    onClick = onOpenSources,
                    cornerRadius = 22.dp,
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("登录网易云账号", style = MiuixTheme.textStyles.title4)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "登录后可查看每日推荐、收藏歌单，并按账号权限播放。",
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
        if (dailySongs.isNotEmpty()) {
            item { MiuixSectionTitle("每日推荐") }
            items(dailySongs, key = { "daily-${it.id}" }) { song ->
                MiuixSongRow(song, onClick = {
                    PlaybackCommands.playQueue(context, dailySongs, song.id)
                })
            }
        }
        item { MiuixSectionTitle("华语热门") }
        if (loading) {
            item { MiuixHint("正在加载…") }
        } else if (error != null && hotSongs.isEmpty()) {
            item { MiuixHint(error ?: "加载失败") }
        } else {
            items(hotSongs, key = { "hot-${it.id}" }) { song ->
                MiuixSongRow(song, onClick = {
                    PlaybackCommands.playQueue(context, hotSongs, song.id)
                })
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun SearchTab(context: android.content.Context) {
    val appContext = context.applicationContext
    val client = remember(appContext) {
        NeteaseSearchClient(cookieProvider = { NeteaseSessionStore.readCookie(appContext) })
    }
    val field = rememberTextFieldState("")
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<SearchSong>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun runSearch() {
        val query = field.text.toString().trim()
        if (query.isEmpty() || searching) return
        searching = true
        error = null
        scope.launch {
            runCatching { client.searchSongs(query, 30) }
                .onSuccess { results = it }
                .onFailure {
                    results = emptyList()
                    error = it.message ?: "搜索失败"
                }
            searching = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextField(
                state = field,
                modifier = Modifier.weight(1f),
                label = "歌曲、歌手、专辑",
                useLabelAsPlaceholder = true,
                cornerRadius = 18.dp,
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { runSearch() }, enabled = !searching) {
                Text(if (searching) "搜索中" else "搜索")
            }
        }
        when {
            error != null -> MiuixHint(error ?: "搜索失败")
            results.isEmpty() && !searching -> MiuixHint("输入关键词后点击搜索，结果来自网易云音乐")
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(results, key = { it.id }) { song ->
                    MiuixSongRow(song, onClick = {
                        PlaybackCommands.playQueue(context, results, song.id)
                    })
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun LibraryTab(
    context: android.content.Context,
    session: NeteaseSessionStore,
    onOpenSources: () -> Unit,
) {
    val appContext = context.applicationContext
    val library = remember(appContext) {
        NeteaseLibraryClient({ NeteaseSessionStore.readCookie(appContext) })
    }
    val scope = rememberCoroutineScope()
    var playlists by remember { mutableStateOf<List<NeteasePlaylistSummary>>(emptyList()) }
    var opened by remember { mutableStateOf<NeteasePlaylistDetail?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(session.isLoggedIn) {
        if (!session.isLoggedIn) {
            playlists = emptyList()
            opened = null
            return@LaunchedEffect
        }
        session.refreshProfile()
        val userId = session.profile?.userId ?: return@LaunchedEffect
        loading = true
        error = null
        runCatching { withContext(Dispatchers.IO) { library.userPlaylistsBlocking(userId) } }
            .onSuccess { playlists = it }
            .onFailure { error = it.message ?: "加载歌单失败" }
        loading = false
    }

    val detail = opened
    if (detail != null) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { opened = null }) {
                        Icon(
                            painter = rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward),
                            contentDescription = "返回歌单",
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Column(Modifier.weight(1f)) {
                        Text(detail.summary.name, style = MiuixTheme.textStyles.title3)
                        Text(
                            "${detail.songs.size} 首",
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
            items(detail.songs, key = { it.id }) { song ->
                MiuixSongRow(song, onClick = {
                    PlaybackCommands.playQueue(context, detail.songs, song.id)
                })
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
        return
    }

    if (!session.isLoggedIn) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("登录后查看网易云收藏与歌单", style = MiuixTheme.textStyles.title3)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onOpenSources) { Text("去登录 / 配置音源") }
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item { MiuixSectionTitle(session.profile?.nickname?.let { "我的歌单 · $it" } ?: "我的歌单") }
        when {
            loading -> item { MiuixHint("正在加载歌单…") }
            error != null -> item { MiuixHint(error ?: "加载失败") }
            playlists.isEmpty() -> item { MiuixHint("暂无歌单") }
            else -> items(playlists, key = { it.id }) { playlist ->
                MiuixPlaylistRow(playlist, onClick = {
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { library.playlistDetailBlocking(playlist.id) } }
                            .onSuccess { opened = it }
                            .onFailure { error = it.message ?: "打开歌单失败" }
                    }
                })
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun MiuixPlaylistRow(playlist: NeteasePlaylistSummary, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        onClick = onClick,
        cornerRadius = 18.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MiuixCover(url = playlist.coverUrl, size = 52.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    playlist.name,
                    style = MiuixTheme.textStyles.main,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                Text(
                    "${playlist.trackCount} 首 · ${playlist.creatorName}",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SourcesTab(context: android.content.Context, session: NeteaseSessionStore) {
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var crossProvider by remember { mutableStateOf(CrossProviderPlaybackPreferences.enabled(appContext)) }
    var thirdParty by remember { mutableStateOf(ThirdPartyMusicSourceConsentStore.enabled(appContext)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch { session.refreshProfile() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item { MiuixSectionTitle("网易云账号") }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                cornerRadius = 22.dp,
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(
                        if (session.isLoggedIn) {
                            session.profile?.nickname?.let { "已登录：$it" } ?: "已登录网易云"
                        } else {
                            "未登录（仍可播放免费歌曲）"
                        },
                        style = MiuixTheme.textStyles.title4,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "登录只用于访问你自己账号的歌单与已购/会员权限，不会绕过版权限制。",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (session.isLoggedIn) {
                            Button(onClick = { MeloXNeteaseLoginActivity.launch(context) }) { Text("切换账号") }
                            Button(onClick = { session.clear() }) { Text("退出登录") }
                        } else {
                            Button(onClick = { MeloXNeteaseLoginActivity.launch(context) }) { Text("登录网易云") }
                        }
                    }
                }
            }
        }
        item { MiuixSectionTitle("音源解析") }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                cornerRadius = 22.dp,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        title = "网易云不可用时从其他内置音源获取",
                        summary = "仅在当前歌曲明确无版权/无音源时，按标题、歌手和时长匹配完整音频；登录失效和网络错误不会换源。",
                        checked = crossProvider,
                        onCheckedChange = {
                            crossProvider = it
                            CrossProviderPlaybackPreferences.setEnabled(appContext, it)
                        },
                    )
                    SwitchPreference(
                        title = "启用第三方音乐源",
                        summary = "仅在你自行导入 LX 脚本或配置有权使用的 Metar/UNM/CHKSZ 服务后生效；仓库不内置任何第三方接口。",
                        checked = thirdParty,
                        onCheckedChange = {
                            thirdParty = it
                            if (it) ThirdPartyMusicSourceConsentStore.accept(appContext)
                            else ThirdPartyMusicSourceConsentStore.reject(appContext)
                        },
                    )
                    ArrowPreference(
                        title = "配置解析器、插件与 LX 脚本",
                        summary = "打开完整音源服务页（Meting / UNM / CHKSZ / 插件 / LX 导入）",
                        onClick = { MeloXProviderServicesActivity.launch(context) },
                    )
                }
            }
        }
        item { MiuixSectionTitle("内置音源") }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                cornerRadius = 22.dp,
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(
                        "网易云、QQ音乐、酷狗、Bilibili、YouTube Music 等内置音源由上游 Provider 提供，可在“完整音源服务页”中切换主音源与登录状态。",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun SettingsTab(context: android.content.Context, onOpenLegacy: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        item { MiuixSectionTitle("播放与界面") }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                cornerRadius = 22.dp,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    ArrowPreference(
                        title = "播放设置",
                        summary = "音质、输出、自动混音等（旧版设置页）",
                        onClick = {
                            MeloXSettingsDetailActivity.launch(context, SettingsRoute.Playback, MusicSource.Netease)
                        },
                    )
                    ArrowPreference(
                        title = "外观与歌词",
                        summary = "歌词、封面与背景（旧版设置页）",
                        onClick = {
                            MeloXSettingsDetailActivity.launch(context, SettingsRoute.Lyrics, MusicSource.Netease)
                        },
                    )
                    ArrowPreference(
                        title = "通用",
                        summary = "语言、启动行为、更新等（旧版设置页）",
                        onClick = {
                            MeloXSettingsDetailActivity.launch(context, SettingsRoute.General, MusicSource.Netease)
                        },
                    )
                }
            }
        }
        item { MiuixSectionTitle("关于") }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                cornerRadius = 22.dp,
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("弥乐 Miuix", style = MiuixTheme.textStyles.title4)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "基于 MeloX-Android 的 Miuix 风格分支。核心页面使用 Miuix，未迁移的页面仍保留旧界面。",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
        item { MiuixSectionTitle("旧版页面") }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                cornerRadius = 22.dp,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    ArrowPreference(
                        title = "打开完整旧版界面",
                        summary = "播客、Sonify、插件、下载等尚未迁移的页面",
                        onClick = onOpenLegacy,
                    )
                    ArrowPreference(
                        title = "音源服务（旧版）",
                        summary = "主音源选择、第三方解析器与 LX 脚本导入",
                        onClick = { MeloXProviderServicesActivity.launch(context) },
                    )
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun MiuixPlayerScreen(state: MeloXPlaybackUiState, onBack: () -> Unit) {
    BackHandler { onBack() }
    val duration = state.durationMs.coerceAtLeast(1L)
    var dragRatio by remember { mutableStateOf<Float?>(null) }
    var volume by remember { mutableFloatStateOf(state.volume) }
    var draggingVolume by remember { mutableStateOf(false) }
    LaunchedEffect(state.volume, draggingVolume) {
        if (!draggingVolume) volume = state.volume
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    painter = rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward),
                    contentDescription = "返回",
                )
            }
            Spacer(Modifier.width(8.dp))
            Text("正在播放", style = MiuixTheme.textStyles.title3)
        }
        Spacer(Modifier.height(16.dp))
        if (!state.hasMedia) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("还没有正在播放的歌曲", color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            return
        }
        MiuixCover(
            url = state.artworkUrl,
            size = 280.dp,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(24.dp))
        Text(
            state.title.ifBlank { "未知歌曲" },
            style = MiuixTheme.textStyles.title2,
            maxLines = 1,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            state.artist,
            style = MiuixTheme.textStyles.body1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
        )
        Spacer(Modifier.height(16.dp))
        Slider(
            value = dragRatio ?: (state.positionMs.toFloat() / duration).coerceIn(0f, 1f),
            onValueChange = { dragRatio = it },
            onValueChangeFinished = {
                dragRatio?.let { state.seekTo((it * duration).toLong()) }
                dragRatio = null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(
                formatTime((dragRatio?.let { (it * duration).toLong() } ?: state.positionMs)),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.weight(1f))
            Text(
                formatTime(state.durationMs),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { state.previous() }, enabled = state.hasPrevious) {
                Icon(
                    painter = rememberSymbolPainter(MiuixIcons.Symbol.JumpPrevious),
                    contentDescription = "上一首",
                )
            }
            IconButton(onClick = { state.togglePlayPause() }) {
                Icon(
                    painter = rememberSymbolPainter(
                        if (state.isPlaying) MiuixIcons.Symbol.Pause else MiuixIcons.Symbol.Play,
                    ),
                    contentDescription = if (state.isPlaying) "暂停" else "播放",
                    modifier = Modifier.size(36.dp),
                )
            }
            IconButton(onClick = { state.next() }, enabled = state.hasNext) {
                Icon(
                    painter = rememberSymbolPainter(MiuixIcons.Symbol.JumpNext),
                    contentDescription = "下一首",
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "音量",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Slider(
            value = volume,
            onValueChange = {
                draggingVolume = true
                volume = it.coerceIn(0f, 1f)
                state.changeVolume(volume)
            },
            onValueChangeFinished = { draggingVolume = false },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun MiuixSectionTitle(title: String) {
    Text(
        text = title,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp),
        style = MiuixTheme.textStyles.title4,
    )
}

@Composable
private fun MiuixHint(text: String) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        style = MiuixTheme.textStyles.body1,
    )
}

private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}
