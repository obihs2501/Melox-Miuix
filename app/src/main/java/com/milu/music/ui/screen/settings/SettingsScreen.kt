package com.milu.music.ui.screen.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.asmr.AlistApiClient
import com.milu.music.asmr.AsmrApiClient
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.OverlayDialog
import com.milu.music.ui.component.OverlayDialogActions
import com.milu.music.ui.component.OverlayDropdownPreference
import com.milu.music.ui.component.PageCard as Card
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.locale.AppLanguage
import com.milu.music.ui.locale.currentAppLanguage
import com.milu.music.ui.locale.setAppLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun SettingsScreen(
    onOpenThemeSettings: () -> Unit,
    onOpenLyricsSettings: () -> Unit,
    onOpenPlaybackBehavior: () -> Unit,
    onOpenAudioOutput: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenCloud: () -> Unit,
    onOpenLxSources: () -> Unit,
    onOpenListeningStatistics: () -> Unit,
    scrollBehavior: ScrollBehavior,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    asmrSpaceEnabled: Boolean = false,
    onAsmrSpaceEnabledChange: (Boolean) -> Unit = {},
    asmrSubtitleOnly: Boolean = false,
    onAsmrSubtitleOnlyChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as MeloxApplication }
    val scope = rememberCoroutineScope()
    val asmrMirror by app.asmrStore.mirrorUrl.collectAsStateWithLifecycle()
    val alistMirror by app.asmrStore.alistMirrorUrl.collectAsStateWithLifecycle()
    val asmrAccount by app.asmrStore.account.collectAsStateWithLifecycle()

    var showMirrorDialog by remember { mutableStateOf(false) }
    var editingAlistMirror by remember { mutableStateOf(false) }
    val customMirrorState = rememberTextFieldState()
    var mirrorError by remember { mutableStateOf<String?>(null) }

    var showLoginDialog by remember { mutableStateOf(false) }
    val userState = rememberTextFieldState()
    val passState = rememberTextFieldState()
    var loginBusy by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf<String?>(null) }
    var showLogoutDialog by remember { mutableStateOf(false) }

    val customMirrorLabel = stringResource(R.string.asmr_mirror_custom)
    val mirrorInvalidMsg = stringResource(R.string.asmr_mirror_invalid)
    val loginSuccessFmt = stringResource(R.string.asmr_account_login_success)

    val mirrorOptions = remember(asmrMirror, customMirrorLabel) {
        val base = AsmrApiClient.BUILTIN_MIRRORS
        val list = if (asmrMirror in base) base else listOf(asmrMirror) + base
        list + customMirrorLabel
    }
    val selectedMirrorIndex = mirrorOptions.indexOf(asmrMirror).coerceAtLeast(0)

    val alistMirrorOptions = remember(alistMirror, customMirrorLabel) {
        val base = AlistApiClient.BUILTIN_MIRRORS
        val list = if (alistMirror in base) base else listOf(alistMirror) + base
        list + customMirrorLabel
    }
    val selectedAlistMirrorIndex = alistMirrorOptions.indexOf(alistMirror).coerceAtLeast(0)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .scrollEndHaptic()
            .overScrollVertical(scrollBehavior = scrollBehavior)
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = contentPadding,
        overscrollEffect = null,
    ) {
        item(key = "personalization_title") {
            SmallTitle(text = stringResource(R.string.settings_section_personalization))
        }
        item(key = "personalization") {
            SettingsCard {
                LanguagePreference()
                ArrowPreference(
                    title = stringResource(R.string.settings_theme_settings_title),
                    summary = stringResource(R.string.settings_theme_settings_summary),
                    onClick = onOpenThemeSettings,
                )
                ArrowPreference(
                    title = stringResource(R.string.settings_lyrics_entry_title),
                    onClick = onOpenLyricsSettings,
                )
            }
        }
        item(key = "playback_title") {
            SmallTitle(text = stringResource(R.string.settings_section_playback))
        }
        item(key = "playback") {
            SettingsCard {
                ArrowPreference(
                    title = stringResource(R.string.settings_audio_output_title),
                    onClick = onOpenAudioOutput,
                )
                ArrowPreference(
                    title = stringResource(R.string.settings_playback_behavior_title),
                    onClick = onOpenPlaybackBehavior,
                )
                if (!asmrSpaceEnabled) {
                    ArrowPreference(
                        title = stringResource(R.string.listening_statistics_title),
                        onClick = onOpenListeningStatistics,
                    )
                }
            }
        }
        if (!asmrSpaceEnabled) {
            item(key = "cloud_title") {
                SmallTitle(text = stringResource(R.string.cloud_section))
            }
            item(key = "cloud") {
                SettingsCard {
                    ArrowPreference(title = stringResource(R.string.cloud_title), onClick = onOpenCloud)
                    ArrowPreference(
                        title = stringResource(R.string.lx_sources_title),
                        summary = stringResource(R.string.lx_sources_entry_summary),
                        onClick = onOpenLxSources,
                    )
                }
            }
        }
        item(key = "space_title") {
            SmallTitle(text = stringResource(R.string.asmr_space_section))
        }
        item(key = "space") {
            SettingsCard {
                SwitchPreference(
                    title = stringResource(R.string.asmr_space_title),
                    summary = stringResource(
                        if (asmrSpaceEnabled) R.string.asmr_space_active_summary else R.string.asmr_space_summary,
                    ),
                    checked = asmrSpaceEnabled,
                    onCheckedChange = onAsmrSpaceEnabledChange,
                )
                if (asmrSpaceEnabled) {
                    OverlayDropdownPreference(
                        items = mirrorOptions,
                        selectedIndex = selectedMirrorIndex,
                        title = stringResource(R.string.asmr_mirror_title),
                        onSelectedIndexChange = { index ->
                            val picked = mirrorOptions.getOrNull(index) ?: return@OverlayDropdownPreference
                            if (picked == customMirrorLabel) {
                                editingAlistMirror = false
                                mirrorError = null
                                customMirrorState.setTextAndPlaceCursorAtEnd(asmrMirror)
                                showMirrorDialog = true
                            } else {
                                app.asmrStore.setMirrorUrl(picked)
                            }
                        },
                    )
                    OverlayDropdownPreference(
                        items = alistMirrorOptions,
                        selectedIndex = selectedAlistMirrorIndex,
                        title = stringResource(R.string.asmr_alist_mirror_title),
                        onSelectedIndexChange = { index ->
                            val picked = alistMirrorOptions.getOrNull(index) ?: return@OverlayDropdownPreference
                            if (picked == customMirrorLabel) {
                                editingAlistMirror = true
                                mirrorError = null
                                customMirrorState.setTextAndPlaceCursorAtEnd(alistMirror)
                                showMirrorDialog = true
                            } else {
                                app.asmrStore.setAlistMirrorUrl(picked)
                            }
                        },
                    )
                    SwitchPreference(
                        title = stringResource(R.string.asmr_subtitle_only_title),
                        summary = stringResource(R.string.asmr_subtitle_only_summary),
                        checked = asmrSubtitleOnly,
                        onCheckedChange = onAsmrSubtitleOnlyChange,
                    )
                    ArrowPreference(
                        title = stringResource(R.string.asmr_account_title),
                        summary = asmrAccount?.let {
                            stringResource(R.string.asmr_account_signed_in, it.username)
                        } ?: stringResource(R.string.asmr_account_guest),
                        onClick = {
                            if (asmrAccount != null) {
                                showLogoutDialog = true
                            } else {
                                loginError = null
                                userState.setTextAndPlaceCursorAtEnd("")
                                passState.setTextAndPlaceCursorAtEnd("")
                                showLoginDialog = true
                            }
                        },
                    )
                }
            }
        }
        item(key = "other_title") {
            SmallTitle(text = stringResource(R.string.settings_section_other))
        }
        item(key = "other") {
            SettingsCard {
                ArrowPreference(
                    title = stringResource(R.string.settings_about_title),
                    onClick = onOpenAbout,
                )
            }
        }
    }

    OverlayDialog(
        show = showMirrorDialog,
        title = stringResource(
            if (editingAlistMirror) R.string.asmr_alist_mirror_dialog_title else R.string.asmr_mirror_dialog_title,
        ),
        enableWindowDim = true,
        onDismissRequest = { showMirrorDialog = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(
                state = customMirrorState,
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(
                    if (editingAlistMirror) R.string.asmr_alist_mirror_dialog_hint else R.string.asmr_mirror_dialog_hint,
                ),
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            val err = mirrorError
            if (err != null) {
                Text(
                    text = err,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )
            }
            OverlayDialogActions(
                dismissText = stringResource(R.string.clear_queue_confirm_cancel),
                confirmText = stringResource(R.string.clear_queue_confirm_confirm),
                onDismiss = { showMirrorDialog = false },
                onConfirm = {
                    val value = customMirrorState.text.toString().trim()
                    if (value.startsWith("http://", true) || value.startsWith("https://", true)) {
                        if (editingAlistMirror) app.asmrStore.setAlistMirrorUrl(value)
                        else app.asmrStore.setMirrorUrl(value)
                        showMirrorDialog = false
                    } else {
                        mirrorError = mirrorInvalidMsg
                    }
                },
            )
        }
    }

    OverlayDialog(
        show = showLoginDialog,
        title = stringResource(R.string.asmr_account_login_title),
        enableWindowDim = true,
        onDismissRequest = { if (!loginBusy) showLoginDialog = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(
                state = userState,
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.asmr_account_username),
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.SingleLine,
                enabled = !loginBusy,
            )
            TextField(
                state = passState,
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.asmr_account_password),
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.SingleLine,
                enabled = !loginBusy,
            )
            val err = loginError
            if (err != null) {
                Text(
                    text = err,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )
            }
            OverlayDialogActions(
                dismissText = stringResource(R.string.clear_queue_confirm_cancel),
                confirmText = if (loginBusy) {
                    stringResource(R.string.cloud_home_quick_loading)
                } else {
                    stringResource(R.string.clear_queue_confirm_confirm)
                },
                dismissEnabled = !loginBusy,
                confirmEnabled = !loginBusy && userState.text.isNotBlank() && passState.text.isNotBlank(),
                onDismiss = { showLoginDialog = false },
                onConfirm = {
                    loginBusy = true
                    loginError = null
                    val user = userState.text.toString().trim()
                    val pass = passState.text.toString()
                    scope.launch {
                        try {
                            val acc = app.asmrApi.login(user, pass)
                            app.asmrStore.setAccount(acc)
                            showLoginDialog = false
                            Toast.makeText(context, loginSuccessFmt.format(acc.username), Toast.LENGTH_SHORT).show()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            loginError = error.message ?: error.javaClass.simpleName
                        } finally {
                            loginBusy = false
                        }
                    }
                },
            )
        }
    }

    OverlayDialog(
        show = showLogoutDialog,
        title = stringResource(R.string.asmr_account_logout),
        summary = asmrAccount?.let { stringResource(R.string.asmr_account_signed_in, it.username) },
        enableWindowDim = true,
        onDismissRequest = { showLogoutDialog = false },
    ) {
        OverlayDialogActions(
            dismissText = stringResource(R.string.clear_queue_confirm_cancel),
            confirmText = stringResource(R.string.asmr_account_logout),
            confirmRole = GlassDialogButtonRole.Destructive,
            onDismiss = { showLogoutDialog = false },
            onConfirm = {
                app.asmrStore.setAccount(null)
                showLogoutDialog = false
            },
        )
    }
}

@Composable
private fun LanguagePreference() {
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    val languages = listOf(
        AppLanguage.FOLLOW_SYSTEM to stringResource(R.string.language_follow_system),
        AppLanguage.SIMPLIFIED_CHINESE to stringResource(R.string.language_simplified_chinese),
        AppLanguage.TRADITIONAL_CHINESE to stringResource(R.string.language_traditional_chinese),
        AppLanguage.ENGLISH to stringResource(R.string.language_english),
        AppLanguage.JAPANESE to stringResource(R.string.language_japanese),
        AppLanguage.VIETNAMESE to stringResource(R.string.language_vietnamese),
    )
    var selectedLanguage by remember {
        mutableStateOf(currentAppLanguage(context))
    }
    LaunchedEffect(context, configuration) {
        selectedLanguage = currentAppLanguage(context)
    }
    OverlayDropdownPreference(
        items = languages.map { it.second },
        selectedIndex = languages.indexOfFirst {
            it.first == selectedLanguage
        }.coerceAtLeast(0),
        title = stringResource(R.string.language_title),
        onSelectedIndexChange = { index ->
            languages.getOrNull(index)?.first?.let { language ->
                if (language != selectedLanguage) {
                    selectedLanguage = language
                    setAppLanguage(context, language)
                }
            }
        },
    )
}

@Composable
internal fun SettingsCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
        content = { content() },
    )
}
