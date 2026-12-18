package com.melox.player.ui.screen.settings

import android.content.Context
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melox.cloud.api.*
import com.melox.player.R
import com.melox.player.ui.AppRoute
import com.melox.player.ui.component.OverlayDialog
import com.melox.player.ui.component.OverlayDialogActions
import com.melox.player.ui.component.OverlayDropdownPreference
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun CloudSettingsPage(
    titleRes: Int,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    content: LazyListScope.() -> Unit,
) = LyricsSettingsPage(titleRes, bottomContentPadding, rememberLazyListState(), MiuixScrollBehavior(), onBack, content)

@Composable
internal fun CloudAccountScreen(
    auth: CloudAuthRepository,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    open: (AppRoute) -> Unit,
) {
    val state by auth.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var target by remember(state.revision) { mutableStateOf<CloudAccount?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val active = state.active
    val context = LocalContext.current
    val preferences = remember(context) { CloudPlaybackPreferences(context) }
    var quality by remember { mutableStateOf(preferences.quality) }
    var autoSwitch by remember { mutableStateOf(preferences.autoSwitch) }
    CloudSettingsPage(R.string.cloud_title, bottomContentPadding, onBack) {
        item { SmallTitle(text = stringResource(R.string.cloud_accounts)) }
        item {
            SettingsCard {
                BasicComponent(
                    title = active?.nickname ?: stringResource(R.string.cloud_guest),
                    summary = if (active != null) stringResource(R.string.cloud_current) else null,
                )
                state.accounts.filterNot { it.id == active?.id }.forEach { other ->
                    ArrowPreference(title = other.nickname, onClick = { if (!busy) target = other })
                }
                if (active != null) {
                    ArrowPreference(title = stringResource(R.string.cloud_sign_out), onClick = { if (!busy) target = active })
                }
                if (failed) BasicComponent(title = stringResource(R.string.cloud_action_failed))
            }
        }
        item { SmallTitle(text = stringResource(R.string.cloud_logins)) }
        item {
            SettingsCard {
                ArrowPreference(title = stringResource(R.string.cloud_entry_phone), onClick = { open(AppRoute.CLOUD_PHONE) })
                ArrowPreference(title = stringResource(R.string.cloud_entry_qr), onClick = { open(AppRoute.CLOUD_QR) })
                ArrowPreference(title = stringResource(R.string.cloud_entry_web), onClick = { open(AppRoute.CLOUD_WEB) })
            }
        }
        item { SmallTitle(text = stringResource(R.string.cloud_audio)) }
        item {
            SettingsCard {
                OverlayDropdownPreference(
                    title = stringResource(R.string.cloud_quality),
                    items = stringArrayResource(R.array.cloud_qualities).toList(),
                    selectedIndex = quality.ordinal,
                    onSelectedIndexChange = { index ->
                        quality = AudioQuality.entries[index]
                        preferences.quality = quality
                    },
                )
                SwitchPreference(
                    title = stringResource(R.string.cloud_auto_switch),
                    summary = stringResource(R.string.cloud_auto_hint),
                    checked = autoSwitch,
                    onCheckedChange = { autoSwitch = it; preferences.autoSwitch = it },
                )
            }
        }
    }
    val logout = target?.id == active?.id
    OverlayDialog(
        show = target != null,
        title = stringResource(if (logout) R.string.cloud_logout_question else R.string.cloud_switch_question, target?.nickname.orEmpty()),
        summary = stringResource(R.string.cloud_keep_local),
        enableWindowDim = true,
        onDismissRequest = { target = null },
    ) {
        OverlayDialogActions(
            dismissText = stringResource(R.string.clear_queue_confirm_cancel),
            confirmText = stringResource(R.string.clear_queue_confirm_confirm),
            onDismiss = { target = null },
            onConfirm = {
                val selected = target
                target = null
                if (selected != null && !busy) {
                    busy = true
                    failed = false
                    scope.launch {
                        try {
                            if (logout) auth.logout() else auth.switchAccount(selected.id)
                        } catch (_: CloudException) {
                            failed = true
                        } finally { busy = false }
                    }
                }
            },
        )
    }
}

internal class CloudPlaybackPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("cloud-playback", Context.MODE_PRIVATE)
    var quality: AudioQuality
        get() = AudioQuality.entries.firstOrNull { it.name == prefs.getString("quality", null) } ?: AudioQuality.Standard
        set(value) { prefs.edit().putString("quality", value.name).apply() }
    var autoSwitch: Boolean
        get() = prefs.getBoolean("autoSwitch", false)
        set(value) { prefs.edit().putBoolean("autoSwitch", value).apply() }
}
