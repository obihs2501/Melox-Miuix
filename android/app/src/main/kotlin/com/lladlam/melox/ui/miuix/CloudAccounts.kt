package com.lladlam.melox.ui.miuix

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.lladlam.melox.core.account.rememberNeteaseSessionStore
import com.lladlam.melox.core.audio.MusicQuality
import com.lladlam.melox.core.audio.MusicQualityPreferences
import com.lladlam.melox.core.provider.kugou.KugouSessionStore
import com.lladlam.melox.playback.CrossProviderPlaybackPreferences
import com.lladlam.melox.ui.account.KugouLoginScreen
import com.lladlam.melox.ui.account.MeloXNeteaseLoginActivity
import com.lladlam.melox.ui.theme.MeloXTheme
import com.melox.player.ui.component.OverlayDropdownPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun CloudAccounts() {
    val context = LocalContext.current
    val session = rememberNeteaseSessionStore()
    var quality by remember { mutableStateOf(MusicQualityPreferences.read(context)) }
    var fallback by remember { mutableStateOf(CrossProviderPlaybackPreferences.enabled(context)) }
    var login by remember { mutableStateOf(false) }
    var lite by remember { mutableStateOf(false) }
    var confirming by remember(session.cookie) { mutableStateOf(false) }
    LifecycleResumeEffect(session) {
        session.reloadFromStorage()
        onPauseOrDispose { }
    }
    LaunchedEffect(session.cookie) { session.refreshProfile() }
    LaunchedEffect(login) {
        if (!login) lite = withContext(Dispatchers.IO) { KugouSessionStore.readLite(context).isLoggedIn }
    }
    ArrowPreference(title = session.profile?.nickname ?: "网易云音乐",
        summary = if (session.isLoggedIn) "切换账号" else "登录后同步每日推荐与歌单",
        onClick = { MeloXNeteaseLoginActivity.launch(context) })
    if (session.isLoggedIn) ArrowPreference(title = if (confirming) "确认退出网易云音乐" else "退出网易云音乐",
        onClick = { if (confirming) session.clear() else confirming = true })
    OverlayDropdownPreference(items = MusicQuality.entries.map { it.title }, selectedIndex = quality.ordinal,
        title = "在线播放音质", onSelectedIndexChange = { index ->
            quality = MusicQuality.entries[index]
            MusicQualityPreferences.write(context, quality)
        })
    SwitchPreference(title = "无版权时自动换源", summary = "优先尝试酷狗概念版", checked = fallback,
        onCheckedChange = { fallback = it; CrossProviderPlaybackPreferences.setEnabled(context, it) })
    ArrowPreference(title = "酷狗概念版", summary = if (lite) "已登录 · 切换账号" else "扫码登录", onClick = { login = true })
    if (lite) ArrowPreference(title = "退出酷狗概念版", onClick = { KugouSessionStore.clearLiteLogin(context); lite = false })
    if (login) Dialog(onDismissRequest = { login = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MeloXTheme { KugouLoginScreen(lite = true, onDismiss = { login = false }, onLoggedIn = { login = false }) }
    }
}
