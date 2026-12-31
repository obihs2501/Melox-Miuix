package com.milu.music.ui.screen.settings

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.milu.music.BuildConfig
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.asmr.AlistApiClient
import com.milu.music.asmr.AsmrApiClient
import com.milu.music.model.AppSettings
import com.milu.music.model.BottomBarStyle
import com.milu.music.model.ThemeMode
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.MusicProviderRegistry
import com.milu.music.providers.account.ProviderAccounts
import com.milu.music.ui.screen.home.rememberCloudHomeAccountNickname
import com.milu.music.ui.component.Icon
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
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Album
import top.yukonga.miuix.kmp.icon.symbol.Background
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Compass
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Notes
import top.yukonga.miuix.kmp.icon.symbol.Playlist
import top.yukonga.miuix.kmp.icon.symbol.Profile
import top.yukonga.miuix.kmp.icon.symbol.SoundWave
import top.yukonga.miuix.kmp.icon.symbol.StarFill
import top.yukonga.miuix.kmp.icon.symbol.Translate
import top.yukonga.miuix.kmp.icon.symbol.Tune
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun SettingsScreen(
    settings: AppSettings,
    liquidGlassSupported: Boolean,
    onBlurChange: (Boolean) -> Unit,
    onBottomBarStyleChange: (BottomBarStyle) -> Unit,
    onOpenThemeSettings: () -> Unit,
    onOpenLyricsSettings: () -> Unit,
    onOpenPlaybackBehavior: () -> Unit,
    onOpenAudioOutput: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenCloud: () -> Unit,
    onOpenLxSources: () -> Unit,
    onOpenListeningStatistics: () -> Unit,
    scrollBehavior: ScrollBehavior,
    activeProvider: MusicProviderId = MusicProviderId.NETEASE,
    onProviderSelected: (MusicProviderId) -> Unit = {},
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    asmrSpaceEnabled: Boolean = settings.asmrSpaceEnabled,
    onAsmrSpaceEnabledChange: (Boolean) -> Unit = {},
    onAsmrSelected: () -> Unit = {},
    asmrSubtitleOnly: Boolean = settings.asmrSubtitleOnly,
    onAsmrSubtitleOnlyChange: (Boolean) -> Unit = {},
    crossPlatformSearchEnabled: Boolean = settings.crossPlatformSearchEnabled,
    onCrossPlatformSearchChange: (Boolean) -> Unit = {},
    kugouAutoClaimVipEnabled: Boolean = settings.kugouAutoClaimVipEnabled,
    onKugouAutoClaimVipChange: (Boolean) -> Unit = {},
    onProviderEnabledChange: (String, Boolean) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as MeloxApplication }
    val scope = rememberCoroutineScope()
    val asmrMirror by app.asmrStore.mirrorUrl.collectAsStateWithLifecycle()
    val alistMirror by app.asmrStore.alistMirrorUrl.collectAsStateWithLifecycle()
    val asmrAccount by app.asmrStore.account.collectAsStateWithLifecycle()
    val neteaseNickname = rememberCloudHomeAccountNickname()
    val biliAccount by remember { ProviderAccounts.accountFlow(MusicProviderId.BILIBILI) }.collectAsStateWithLifecycle()
    val qqAccount by remember { ProviderAccounts.accountFlow(MusicProviderId.QQ) }.collectAsStateWithLifecycle()
    val kugouAccount by remember { ProviderAccounts.accountFlow(MusicProviderId.KUGOU) }.collectAsStateWithLifecycle()
    val bodianAccount by remember { ProviderAccounts.accountFlow(MusicProviderId.BODIAN) }.collectAsStateWithLifecycle()
    val kuwoAccount by remember { ProviderAccounts.accountFlow(MusicProviderId.KUWO) }.collectAsStateWithLifecycle()
    val providerAccountNames = mapOf(
        MusicProviderId.BILIBILI to biliAccount.account?.nickname,
        MusicProviderId.QQ to qqAccount.account?.nickname,
        MusicProviderId.KUGOU to kugouAccount.account?.nickname,
        MusicProviderId.BODIAN to bodianAccount.account?.nickname,
        MusicProviderId.KUWO to kuwoAccount.account?.nickname,
    )
    var loginProvider by remember { mutableStateOf<MusicProviderId?>(null) }
    var vipBadges by remember { mutableStateOf<Map<MusicProviderId, String>>(emptyMap()) }
    val neteaseAccountId = app.cloud.auth.state.collectAsStateWithLifecycle().value.active?.id
    LaunchedEffect(
        biliAccount.account?.userId, qqAccount.account?.userId, kugouAccount.account?.userId,
        kuwoAccount.account?.userId, bodianAccount.account?.userId, neteaseAccountId,
    ) {
        runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.milu.music.providers.account.ProviderLogin.refreshKugouNicknameIfPlaceholder()
            }
        }
        val badges = mutableMapOf<MusicProviderId, String>()
        for (provider in listOf(MusicProviderId.BILIBILI, MusicProviderId.QQ, MusicProviderId.KUGOU, MusicProviderId.KUWO, MusicProviderId.BODIAN)) {
            val badge = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.milu.music.providers.account.ProviderAccountFeatures.vipBadge(provider)
                }
            }.getOrNull()
            if (!badge.isNullOrBlank()) badges[provider] = badge
        }
        if (neteaseAccountId != null) {
            val neLabel = runCatching { app.cloud.music.vipInfoLabel() }.getOrNull()
            if (!neLabel.isNullOrBlank()) badges[MusicProviderId.NETEASE] = neLabel
        }
        vipBadges = badges
    }
    fun accountSummaryWithVip(name: String?, provider: MusicProviderId): String? {
        val badge = vipBadges[provider]
        return if (name != null && badge != null) "$name · $badge" else name
    }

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

    val themeIcon = remember { MiuixIcons.Symbol.Background.toImageVector() }
    val glassIcon = remember { MiuixIcons.Symbol.Album.toImageVector() }
    val blurIcon = remember { MiuixIcons.Symbol.Tune.toImageVector() }
    val lyricsIcon = remember { MiuixIcons.Symbol.Notes.toImageVector() }
    val langIcon = remember { MiuixIcons.Symbol.Translate.toImageVector() }
    val audioIcon = remember { MiuixIcons.Symbol.SoundWave.toImageVector() }
    val cacheIcon = remember { MiuixIcons.Symbol.Download.toImageVector() }
    val statsIcon = remember { MiuixIcons.Symbol.StarFill.toImageVector() }
    val spaceIcon = remember { MiuixIcons.Symbol.Compass.toImageVector() }
    val accountIcon = remember { MiuixIcons.Symbol.Profile.toImageVector() }
    val sourceIcon = remember { MiuixIcons.Symbol.Playlist.toImageVector() }
    val folderIcon = remember { MiuixIcons.Symbol.Folder.toImageVector() }
    val infoIcon = remember { MiuixIcons.Symbol.Info.toImageVector() }

    val themeModeSummary = when (settings.themeMode) {
        ThemeMode.SYSTEM -> stringResource(R.string.theme_mode_system)
        ThemeMode.LIGHT -> stringResource(R.string.theme_mode_light)
        ThemeMode.DARK -> stringResource(R.string.theme_mode_dark)
    }
    val themeSummary = if (settings.dynamicColorEnabled) {
        "$themeModeSummary · ${stringResource(R.string.settings_dynamic_color_title)}"
    } else {
        "$themeModeSummary · ${stringResource(R.string.settings_theme_settings_summary)}"
    }

    val cacheLimitLabel = when (settings.audioCacheLimitMb) {
        0 -> null
        com.milu.music.cloud.AUDIO_CACHE_LIMIT_UNLIMITED ->
            stringResource(R.string.audio_cache_limit_unlimited)
        in 1024..Int.MAX_VALUE -> "${settings.audioCacheLimitMb / 1024} GB"
        else -> "${settings.audioCacheLimitMb} MB"
    }
    val playbackBehaviorSummary = if (cacheLimitLabel != null) {
        stringResource(R.string.settings_playback_behavior_cache_on, cacheLimitLabel)
    } else {
        stringResource(R.string.settings_playback_behavior_cache_off)
    }

    val bottomBarStyles = remember {
        listOf(BottomBarStyle.GLASS, BottomBarStyle.LIQUID_GLASS, BottomBarStyle.NORMAL)
    }
    val bottomBarLabels = listOf(
        stringResource(R.string.settings_bottom_bar_glass),
        stringResource(R.string.settings_bottom_bar_ios_like),
        stringResource(R.string.settings_bottom_bar_original),
    )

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
                ArrowPreference(
                    title = stringResource(R.string.settings_theme_settings_title),
                    summary = themeSummary,
                    startAction = { SettingsRowIcon(themeIcon) },
                    onClick = onOpenThemeSettings,
                )
                OverlayDropdownPreference(
                    title = stringResource(R.string.settings_bottom_bar_style_title),
                    summary = if (!liquidGlassSupported) stringResource(R.string.settings_glass_styles_unsupported) else null,
                    startAction = { SettingsRowIcon(glassIcon) },
                    entry = DropdownEntry(
                        items = bottomBarStyles.mapIndexed { index, style ->
                            DropdownItem(
                                text = bottomBarLabels[index],
                                selected = settings.bottomBarStyle == style,
                                enabled = liquidGlassSupported || style != BottomBarStyle.LIQUID_GLASS,
                                onClick = { onBottomBarStyleChange(style) },
                            )
                        },
                    ),
                )
                ArrowPreference(
                    title = stringResource(R.string.settings_lyrics_entry_title),
                    summary = stringResource(
                        if (settings.showDesktopLyrics) R.string.settings_lyrics_summary_on else R.string.settings_lyrics_summary_off,
                    ),
                    startAction = { SettingsRowIcon(lyricsIcon) },
                    onClick = onOpenLyricsSettings,
                )
                CollapsibleHeader(
                    title = stringResource(R.string.settings_more_appearance_title),
                    summary = stringResource(R.string.settings_more_appearance_summary),
                    icon = blurIcon,
                    sectionKey = "appearance_more",
                ) {
                    SwitchPreference(
                        title = stringResource(R.string.settings_blur_title),
                        summary = stringResource(
                            if (liquidGlassSupported) R.string.settings_blur_summary else R.string.settings_blur_unsupported,
                        ),
                        startAction = { SettingsRowIcon(blurIcon) },
                        checked = settings.blurEnabled && liquidGlassSupported,
                        enabled = liquidGlassSupported,
                        onCheckedChange = onBlurChange,
                    )
                    LanguagePreference(startIcon = langIcon)
                }
            }
        }

        item(key = "playback_title") {
            SmallTitle(text = stringResource(R.string.settings_section_playback))
        }
        item(key = "playback") {
            SettingsCard {
                ArrowPreference(
                    title = stringResource(R.string.settings_audio_output_title),
                    summary = stringResource(R.string.settings_audio_output_summary),
                    startAction = { SettingsRowIcon(audioIcon) },
                    onClick = onOpenAudioOutput,
                )
                ArrowPreference(
                    title = stringResource(R.string.settings_playback_behavior_title),
                    summary = playbackBehaviorSummary,
                    startAction = { SettingsRowIcon(cacheIcon) },
                    onClick = onOpenPlaybackBehavior,
                )
                ArrowPreference(
                    title = stringResource(R.string.listening_statistics_title),
                    startAction = { SettingsRowIcon(statsIcon) },
                    onClick = onOpenListeningStatistics,
                )
                ArrowPreference(
                    title = stringResource(R.string.lx_sources_title),
                    summary = stringResource(R.string.lx_sources_entry_summary),
                    startAction = { SettingsRowIcon(sourceIcon) },
                    onClick = onOpenLxSources,
                )
                SwitchPreference(
                    title = stringResource(R.string.settings_cross_platform_title),
                    summary = stringResource(R.string.settings_cross_platform_summary),
                    startAction = { SettingsRowIcon(sourceIcon) },
                    checked = crossPlatformSearchEnabled,
                    onCheckedChange = onCrossPlatformSearchChange,
                )
            }
        }

        item(key = "platform_title") {
            SmallTitle(text = stringResource(R.string.settings_section_platforms))
        }
        item(key = "platforms") {
            val enabledNonNeteaseCount = MusicProviderRegistry.order.count {
                it == MusicProviderId.NETEASE || it.wireName !in settings.disabledProviderWireNames
            }
            SettingsCard {
                val platformSummary = when {
                    asmrSpaceEnabled -> stringResource(R.string.settings_asmr_space_entry)
                    activeProvider == MusicProviderId.NETEASE -> stringResource(R.string.settings_platform_netease_summary)
                    else -> stringResource(R.string.settings_platform_provider_summary)
                }
                OverlayDropdownPreference(
                    title = stringResource(R.string.settings_platform_title),
                    summary = platformSummary,
                    startAction = { SettingsRowIcon(accountIcon, active = asmrSpaceEnabled) },
                    entry = DropdownEntry(
                        items = MusicProviderRegistry.order
                            .filter { it == MusicProviderId.NETEASE || it.wireName !in settings.disabledProviderWireNames }
                            .map { provider ->
                            DropdownItem(
                                text = MusicProviderRegistry.displayName(provider),
                                selected = !asmrSpaceEnabled && activeProvider == provider,
                                onClick = { onProviderSelected(provider) },
                            )
                        } + DropdownItem(
                            text = stringResource(R.string.settings_asmr_space_entry),
                            selected = asmrSpaceEnabled,
                            onClick = onAsmrSelected,
                        ),
                    ),
                )
                CollapsibleHeader(
                    title = stringResource(R.string.settings_platform_switches_title),
                    summary = "$enabledNonNeteaseCount / ${MusicProviderRegistry.order.size}",
                    icon = sourceIcon,
                    sectionKey = "enabled_platforms",
                ) {
                    Text(
                        text = stringResource(R.string.settings_platform_switches_summary),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    MusicProviderRegistry.order.forEach { provider ->
                        val alwaysOn = provider == MusicProviderId.NETEASE
                        SwitchPreference(
                            title = MusicProviderRegistry.displayName(provider),
                            summary = if (alwaysOn) stringResource(R.string.settings_platform_netease_summary) else null,
                            checked = alwaysOn || provider.wireName !in settings.disabledProviderWireNames,
                            onCheckedChange = { checked ->
                                if (!alwaysOn) onProviderEnabledChange(provider.wireName, checked)
                            },
                            enabled = !alwaysOn,
                            startAction = { SettingsRowIcon(sourceIcon) },
                        )
                    }
                }
            }
        }

        item(key = "accounts_title") {
            SmallTitle(text = stringResource(R.string.settings_accounts_title))
        }
        item(key = "accounts_and_asmr") {
            SettingsCard {
                val notLoggedIn = stringResource(R.string.settings_not_logged_in)
                val accountLabels = mapOf(
                    MusicProviderId.NETEASE to neteaseNickname,
                ) + providerAccountNames
                val accountSummary = stringResource(
                    R.string.settings_accounts_summary,
                    accountLabels.values.count { !it.isNullOrBlank() },
                    6,
                )
                CollapsibleHeader(
                    title = stringResource(R.string.settings_accounts_title),
                    summary = accountSummary,
                    icon = accountIcon,
                    sectionKey = "platform_accounts",
                ) {
                    ArrowPreference(
                        title = MusicProviderRegistry.displayName(MusicProviderId.NETEASE),
                        summary = accountSummaryWithVip(neteaseNickname, MusicProviderId.NETEASE) ?: notLoggedIn,
                        startAction = { SettingsRowIcon(accountIcon) },
                        onClick = onOpenCloud,
                    )
                    listOf(
                        MusicProviderId.BILIBILI,
                        MusicProviderId.QQ,
                        MusicProviderId.KUGOU,
                        MusicProviderId.BODIAN,
                        MusicProviderId.KUWO,
                    ).forEach { provider ->
                        ArrowPreference(
                            title = MusicProviderRegistry.displayName(provider),
                            summary = accountSummaryWithVip(providerAccountNames[provider], provider) ?: notLoggedIn,
                            startAction = { SettingsRowIcon(accountIcon) },
                            onClick = { loginProvider = provider },
                        )
                    }
                }
                CollapsibleHeader(
                    title = stringResource(R.string.settings_asmr_options_title),
                    summary = asmrAccount?.let {
                        stringResource(R.string.asmr_account_signed_in, it.username)
                    } ?: stringResource(R.string.settings_asmr_options_summary),
                    icon = spaceIcon,
                    sectionKey = "asmr_space_settings",
                ) {
                    ArrowPreference(
                        title = stringResource(R.string.asmr_account_title),
                        summary = asmrAccount?.let {
                            stringResource(R.string.asmr_account_signed_in, it.username)
                        } ?: stringResource(R.string.asmr_account_guest),
                        startAction = { SettingsRowIcon(accountIcon) },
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
                    OverlayDropdownPreference(
                        items = mirrorOptions,
                        selectedIndex = selectedMirrorIndex,
                        title = stringResource(R.string.asmr_mirror_title),
                        startAction = { SettingsRowIcon(spaceIcon) },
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
                        startAction = { SettingsRowIcon(folderIcon) },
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
                        startAction = { SettingsRowIcon(langIcon) },
                        checked = asmrSubtitleOnly,
                        onCheckedChange = onAsmrSubtitleOnlyChange,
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
                    summary = stringResource(
                        R.string.settings_about_summary,
                        BuildConfig.VERSION_NAME.ifBlank { "2.2.1" },
                    ),
                    startAction = { SettingsRowIcon(infoIcon) },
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

    ProviderAccountDialogHost(
        provider = loginProvider,
        onDismiss = { loginProvider = null },
        kugouAutoClaimVipEnabled = kugouAutoClaimVipEnabled,
        onKugouAutoClaimVipChange = onKugouAutoClaimVipChange,
    )
}

@Composable
private fun CollapsibleHeader(
    title: String,
    summary: String?,
    icon: ImageVector,
    sectionKey: String,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable(sectionKey) { mutableStateOf(false) }
    val chevron = remember { MiuixIcons.Symbol.ChevronBackward.toImageVector() }
    BasicComponent(
        title = title,
        summary = summary,
        startAction = { SettingsRowIcon(icon, active = expanded) },
        endActions = {
            Icon(
                imageVector = chevron,
                contentDescription = stringResource(
                    if (expanded) R.string.collapse else R.string.expand,
                ),
                modifier = Modifier.rotate(if (expanded) 90f else -90f),
            )
        },
        onClick = { expanded = !expanded },
    )
    AnimatedVisibility(visible = expanded) {
        Column { content() }
    }
}

@Composable
private fun SettingsRowIcon(
    imageVector: ImageVector,
    active: Boolean = false,
) {
    Icon(
        imageVector = imageVector,
        contentDescription = null,
        modifier = Modifier
            .padding(end = 4.dp)
            .size(22.dp),
        tint = if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantActions,
    )
}

@Composable
private fun LanguagePreference(startIcon: ImageVector) {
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
        startAction = { SettingsRowIcon(startIcon) },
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
