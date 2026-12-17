package com.lladlam.melox.ui.miuix

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.lladlam.melox.core.account.NeteaseSessionStore
import com.lladlam.melox.core.account.rememberNeteaseSessionStore
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.provider.ThirdPartyMusicSourceConsentStore
import com.lladlam.melox.core.provider.kugou.KugouSessionStore
import com.lladlam.melox.playback.CrossProviderPlaybackPreferences
import com.lladlam.melox.ui.MeloXApp
import com.lladlam.melox.ui.account.KugouLoginScreen
import com.lladlam.melox.ui.account.MeloXNeteaseLoginActivity
import com.lladlam.melox.ui.player.rememberMeloXPlaybackUiState
import com.lladlam.melox.ui.provider.MeloXProviderServicesActivity
import com.lladlam.melox.ui.settings.MeloXSettingsDetailActivity
import com.lladlam.melox.ui.settings.SettingsRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val tabs = listOf("首页", "歌曲", "音乐库", "设置")

@Composable
fun MiuixApp(openNowPlayingRequest: Int = 0) {
    MeloxMiuixTheme {
        val session = rememberNeteaseSessionStore()
        val owner = LocalLifecycleOwner.current
        val playback = rememberMeloXPlaybackUiState()
        var legacy by rememberSaveable { mutableStateOf(false) }
        var showKugou by rememberSaveable { mutableStateOf(false) }
        val sheet = remember { PlayerSheetMotion() }
        var player by rememberSaveable { mutableStateOf(false) }
        var queue by rememberSaveable { mutableStateOf(false) }
        var handled by rememberSaveable { mutableIntStateOf(0) }
        var refresh by remember { mutableIntStateOf(0) }
        DisposableEffect(owner, session) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) session.reloadFromStorage()
            }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
        }
        LaunchedEffect(session.cookie, refresh) { session.refreshProfile(force = true) }
        LaunchedEffect(openNowPlayingRequest) {
            if (openNowPlayingRequest > 0 && openNowPlayingRequest != handled) {
                handled = openNowPlayingRequest
                legacy = false
                showKugou = false
                player = true
            }
        }
        val pager = rememberPagerState { tabs.size }
        val scope = rememberCoroutineScope()
        val focus = LocalFocusManager.current
        fun select(index: Int) {
            focus.clearFocus()
            scope.launch { pager.animateScrollToPage(index, animationSpec = spring(1f, 300f)) }
        }
        LaunchedEffect(pager.currentPage) { focus.clearFocus() }
        val context = LocalContext.current
        val login = { MeloXNeteaseLoginActivity.launch(context) }
        val catalog = rememberCloudCatalog(session, refresh)
        var detail by remember(session.cookie) { mutableStateOf<CloudCollection?>(null) }
        val showDetail: (CloudCollection) -> Unit = { detail = it }
        val openQueue = { queue = true; player = true }
        BackHandler(!player && !showKugou && !legacy && detail != null) { detail = null }
        Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
            Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                val backdrop = rememberLayerBackdrop()
                val glass = android.os.Build.VERSION.SDK_INT >= 31
                val record = if (glass) Modifier.layerBackdrop(backdrop) else Modifier
                Box(Modifier.fillMaxSize().then(record).background(MiuixTheme.colorScheme.surface)) {
                    HorizontalPager(state = pager, overscrollEffect = null, modifier = Modifier.fillMaxSize()) { page ->
                        when (page) {
                            0 -> CloudHome(catalog, session, login, { select(2) }, showDetail)
                            1 -> SongsPage(catalog, session, login, showDetail)
                            2 -> CloudLibrary(catalog, session, login, { refresh++ }, showDetail)
                            else -> SettingsPage(session, login, showKugou, { showKugou = true }, { legacy = true })
                        }
                    }
                    key(catalog) {
                        AnimatedContent(
                            targetState = detail,
                            transitionSpec = {
                                if (targetState != null) (slideInHorizontally { it } + fadeIn()) togetherWith fadeOut()
                                else fadeIn() togetherWith (slideOutHorizontally { it } + fadeOut())
                            }, label = "collection",
                        ) { collection ->
                            if (collection != null) CollectionPage(collection, catalog, onBack = { detail = null })
                        }
                    }
                }
                val keyboardOpen = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
                if (!keyboardOpen) CompositionLocalProvider(LocalDockBackdrop provides backdrop.takeIf { glass }) {
                    Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 620.dp).padding(horizontal = 16.dp, vertical = 6.dp)) {
                        MiuixMiniPlayer(playback, sheet, onOpenPlayer = {
                            if (playback.hasMedia) player = true else { detail = null; select(1) }
                        }, onQueue = openQueue)
                        Spacer(Modifier.height(6.dp))
                        NavigationDock(pager) { detail = null; select(it) }
                    }
                }
            }
            if (legacy) {
                BackHandler { legacy = false }
                MeloXApp()
            }
            if (showKugou) {
                BackHandler { showKugou = false }
                KugouLoginScreen(lite = true, onDismiss = { showKugou = false }, onLoggedIn = { showKugou = false })
            }
            PlayerOverlay(playback, sheet, player, queue, catalog, login,
                onQueue = { queue = it }, onClose = { queue = false; player = false })
        }
    }
}

@Composable
private fun NavigationDock(pager: PagerState, select: (Int) -> Unit) {
    val icons = listOf(MiuixIcons.Symbol.HomeScreen, MiuixIcons.Symbol.Music1, MiuixIcons.Symbol.Playlist, MiuixIcons.Symbol.Settings)
    Box(Modifier.dock().padding(4.dp)) {
        Box(Modifier.fillMaxWidth(0.25f).height(50.dp).graphicsLayer {
            translationX = size.width * (pager.currentPage + pager.currentPageOffsetFraction)
        }.background(MiuixTheme.colorScheme.onSurface.copy(alpha = .075f), CircleShape))
        Row(Modifier.fillMaxWidth()) {
            tabs.forEachIndexed { index, title ->
                val active = index == pager.currentPage
                val color by animateColorAsState(if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface, label = "tab")
                Column(Modifier.weight(1f).height(50.dp).clip(CircleShape).clickable { select(index) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(rememberSymbolPainter(icons[index]), contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
                    Text(title, color = color, style = MiuixTheme.textStyles.footnote2, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

private val LocalDockBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
internal fun Modifier.dock(): Modifier {
    val base = fillMaxWidth().shadow(7.dp, CircleShape).clip(CircleShape)
    val color = MiuixTheme.colorScheme.surfaceContainer
    val backdrop = LocalDockBackdrop.current ?: return base.background(color)
    return base.drawBackdrop(
        backdrop = backdrop, shape = { CircleShape }, effects = { blur(18.dp.toPx()) },
        shadow = { null }, onDrawSurface = { drawRect(color.copy(alpha = .76f)) },
    )
}

@Composable
private fun SettingsPage(session: NeteaseSessionStore, login: () -> Unit, showingLogin: Boolean, kugou: () -> Unit, legacy: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var fallback by remember { mutableStateOf(CrossProviderPlaybackPreferences.enabled(context)) }
    var thirdParty by remember { mutableStateOf(ThirdPartyMusicSourceConsentStore.enabled(context)) }
    var lite by remember { mutableStateOf(false) }
    var logout by remember(session.cookie) { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) revision++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(revision, showingLogin) {
        if (showingLogin) return@LaunchedEffect
        fallback = CrossProviderPlaybackPreferences.enabled(context)
        thirdParty = ThirdPartyMusicSourceConsentStore.enabled(context)
        lite = withContext(Dispatchers.IO) { KugouSessionStore.readLite(context).isLoggedIn }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = DockPadding) {
        item { PageTitle("设置") }
        item { Section("网易云音乐") }
        item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                ArrowPreference(title = session.profile?.nickname ?: if (session.isLoggedIn) "网易云账号" else "登录网易云音乐",
                    summary = if (session.isLoggedIn) "切换账号" else "同步歌单、收藏与每日推荐", onClick = login)
                if (session.isLoggedIn) ArrowPreference(title = if (logout) "确认退出网易云" else "退出登录",
                    onClick = { if (logout) session.clear() else logout = true })
            }
        }
        item { Section("备用音源") }
        item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                SwitchPreference(title = "无版权时自动换源", summary = "优先匹配酷狗概念版，按账号权限播放",
                    checked = fallback, onCheckedChange = { fallback = it; CrossProviderPlaybackPreferences.setEnabled(context, it) })
                ArrowPreference(title = "酷狗概念版", summary = if (lite) "已登录 · 切换账号" else "扫码登录", onClick = kugou)
                if (lite) ArrowPreference(title = "退出酷狗概念版", onClick = { KugouSessionStore.clearLiteLogin(context); lite = false })
                SwitchPreference(title = "启用第三方音源", checked = thirdParty, onCheckedChange = {
                    thirdParty = it
                    if (it) ThirdPartyMusicSourceConsentStore.accept(context) else ThirdPartyMusicSourceConsentStore.reject(context)
                })
                ArrowPreference(title = "音源服务与插件", onClick = { MeloXProviderServicesActivity.launch(context) })
            }
        }
        item { Section("播放器") }
        item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                ArrowPreference(title = "音质与播放", onClick = { MeloXSettingsDetailActivity.launch(context, SettingsRoute.Playback, MusicSource.Netease) })
                ArrowPreference(title = "歌词与外观", onClick = { MeloXSettingsDetailActivity.launch(context, SettingsRoute.Lyrics, MusicSource.Netease) })
                ArrowPreference(title = "通用", onClick = { MeloXSettingsDetailActivity.launch(context, SettingsRoute.General, MusicSource.Netease) })
                ArrowPreference(title = "更多弥乐功能", summary = "下载、播客与其他平台", onClick = legacy)
            }
        }
    }
}
