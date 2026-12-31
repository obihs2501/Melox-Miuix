package com.milu.music.ui.screen.settings

import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.cloud.AUDIO_CACHE_LIMIT_MB_OPTIONS
import com.milu.music.cloud.formatCacheBytes
import com.milu.music.model.AppSettings
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.IconButton
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.OverlayDialog
import com.milu.music.ui.component.OverlayDialogActions
import com.milu.music.ui.component.OverlayDropdownPreference
import com.milu.music.ui.component.PageCard
import com.milu.music.ui.component.PageScaffold
import com.milu.music.ui.component.TopAppBar
import com.milu.music.ui.component.TopBarBackdrop
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.navigationBackIcon
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.component.topBarIconSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@OptIn(UnstableApi::class)
@Composable
internal fun PlaybackBehaviorScreen(
    settings: AppSettings,
    bottomContentPadding: Dp,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    onBack: () -> Unit,
    onAutoPlayOnStartChange: (Boolean) -> Unit,
    onTerminateOnTaskRemovedChange: (Boolean) -> Unit,
    onShowNotificationPlaybackModeButtonChange: (Boolean) -> Unit,
    onShowNotificationCloseButtonChange: (Boolean) -> Unit,
    onAudioCacheLimitMbChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as MeloxApplication }
    val scope = rememberCoroutineScope()
    var autoPlay by remember(settings.autoPlayOnStart) { mutableStateOf(settings.autoPlayOnStart) }
    var terminate by remember(settings.terminateOnTaskRemoved) {
        mutableStateOf(settings.terminateOnTaskRemoved)
    }
    var showNotificationPlaybackModeButton by remember(
        settings.showNotificationPlaybackModeButton,
    ) {
        mutableStateOf(settings.showNotificationPlaybackModeButton)
    }
    var showNotificationCloseButton by remember(settings.showNotificationCloseButton) {
        mutableStateOf(settings.showNotificationCloseButton)
    }
    var cacheLimitMb by remember(settings.audioCacheLimitMb) {
        mutableStateOf(settings.audioCacheLimitMb)
    }
    var cacheUsedBytes by remember { mutableLongStateOf(0L) }
    var confirmClearCache by remember { mutableStateOf(false) }

    LaunchedEffect(cacheLimitMb) {
        cacheUsedBytes = withContext(Dispatchers.IO) { app.audioDiskCache.usedBytes() }
    }

    val cacheOptionLabels = AUDIO_CACHE_LIMIT_MB_OPTIONS.map { mb ->
        when {
            mb == com.milu.music.cloud.AUDIO_CACHE_LIMIT_UNLIMITED -> stringResource(R.string.audio_cache_limit_unlimited)
            mb <= 0 -> stringResource(R.string.audio_cache_limit_off)
            mb >= 1024 -> "${mb / 1024} GB"
            else -> "$mb MB"
        }
    }
    val selectedCacheIndex = AUDIO_CACHE_LIMIT_MB_OPTIONS.indexOf(cacheLimitMb).coerceAtLeast(0)
    val clearedMessage = stringResource(R.string.audio_cache_cleared)

    PageScaffold(
        modifier = modifier,
        topBar = {
            TopBarBackdrop {
                TopAppBar(
                    title = stringResource(R.string.settings_playback_behavior_title),
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = navigationBackIcon(),
                                contentDescription = stringResource(R.string.back),
                                modifier = Modifier.topBarIconSize(),
                            )
                        }
                    },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical(scrollBehavior = scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                state = listState,
                contentPadding = padding.adjustPadding(
                    top = { it + 12.dp },
                    bottom = { maxOf(it, bottomContentPadding) + 16.dp },
                ),
                overscrollEffect = null,
            ) {
                item(key = "auto_play") {
                    PageCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                        SwitchPreference(
                            title = stringResource(R.string.settings_auto_play_title),
                            summary = stringResource(R.string.settings_auto_play_summary),
                            checked = autoPlay,
                            onCheckedChange = {
                                autoPlay = it
                                onAutoPlayOnStartChange(it)
                            },
                        )
                    }
                }
                item(key = "terminate_on_task_removed") {
                    PageCard(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(top = 12.dp),
                    ) {
                        SwitchPreference(
                            title = stringResource(R.string.settings_terminate_on_task_removed_title),
                            summary = stringResource(R.string.settings_terminate_on_task_removed_summary),
                            checked = terminate,
                            onCheckedChange = {
                                terminate = it
                                onTerminateOnTaskRemovedChange(it)
                            },
                        )
                    }
                }
                item(key = "notification_buttons") {
                    PageCard(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(top = 12.dp),
                    ) {
                        SwitchPreference(
                            title = stringResource(R.string.settings_notification_playback_mode_button_title),
                            summary = stringResource(R.string.settings_notification_playback_mode_button_summary),
                            checked = showNotificationPlaybackModeButton,
                            onCheckedChange = {
                                showNotificationPlaybackModeButton = it
                                onShowNotificationPlaybackModeButtonChange(it)
                            },
                        )
                        SwitchPreference(
                            title = stringResource(R.string.settings_notification_close_button_title),
                            summary = stringResource(R.string.settings_notification_close_button_summary),
                            checked = showNotificationCloseButton,
                            onCheckedChange = {
                                showNotificationCloseButton = it
                                onShowNotificationCloseButtonChange(it)
                            },
                        )
                    }
                }
                item(key = "audio_cache_title") {
                    SmallTitle(
                        text = stringResource(R.string.audio_cache_section),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                item(key = "audio_cache") {
                    PageCard(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    ) {
                        OverlayDropdownPreference(
                            items = cacheOptionLabels,
                            selectedIndex = selectedCacheIndex,
                            title = stringResource(R.string.audio_cache_limit_title),
                            summary = stringResource(R.string.audio_cache_limit_summary),
                            onSelectedIndexChange = { index ->
                                val target = AUDIO_CACHE_LIMIT_MB_OPTIONS.getOrNull(index) ?: return@OverlayDropdownPreference
                                if (target != cacheLimitMb) {
                                    cacheLimitMb = target
                                    onAudioCacheLimitMbChange(target)
                                    scope.launch {
                                        cacheUsedBytes = withContext(Dispatchers.IO) {
                                            app.audioDiskCache.updateLimitMb(target)
                                            app.audioDiskCache.usedBytes()
                                        }
                                    }
                                }
                            },
                        )
                        ArrowPreference(
                            title = stringResource(R.string.audio_cache_clear_title),
                            summary = stringResource(
                                R.string.audio_cache_used_summary,
                                formatCacheBytes(cacheUsedBytes),
                            ),
                            onClick = { confirmClearCache = true },
                        )
                    }
                }
            }
        }
    }

    OverlayDialog(
        show = confirmClearCache,
        title = stringResource(R.string.audio_cache_clear_title),
        summary = stringResource(R.string.audio_cache_clear_summary, formatCacheBytes(cacheUsedBytes)),
        enableWindowDim = true,
        onDismissRequest = { confirmClearCache = false },
    ) {
        OverlayDialogActions(
            dismissText = stringResource(R.string.clear_queue_confirm_cancel),
            confirmText = stringResource(R.string.clear_queue_confirm_confirm),
            confirmRole = GlassDialogButtonRole.Destructive,
            onDismiss = { confirmClearCache = false },
            onConfirm = {
                confirmClearCache = false
                scope.launch {
                    cacheUsedBytes = withContext(Dispatchers.IO) { app.audioDiskCache.clear() }
                    Toast.makeText(context, clearedMessage, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
}
