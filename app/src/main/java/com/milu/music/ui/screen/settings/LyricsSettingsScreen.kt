package com.milu.music.ui.screen.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.milu.music.model.LyricsTranslationLanguage
import com.milu.music.model.LyricAnimationMode
import com.milu.music.R
import com.milu.music.model.AppSettings
import com.milu.music.model.LyricsFormatPriority
import com.milu.music.model.LyricsSourcePriority
import com.milu.music.ui.component.TopAppBar
import com.milu.music.ui.component.TopBarBackdrop
import com.milu.music.ui.component.PageCard as Card
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.IconButton
import com.milu.music.ui.component.PageScaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import com.milu.music.ui.component.navigationBackIcon
import com.milu.music.ui.component.topBarIconSize
import top.yukonga.miuix.kmp.preference.ArrowPreference
import com.milu.music.ui.component.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import com.milu.music.ui.component.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
@Suppress("UNUSED_PARAMETER")
internal fun LyricsSettingsScreen(
    settings: AppSettings,
    bottomContentPadding: Dp,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    onBack: () -> Unit,
    onLyricsSourcePriorityChange: (LyricsSourcePriority) -> Unit,
    onLyricsFormatPriorityChange: (LyricsFormatPriority) -> Unit,
    onOpenLyricsInterface: () -> Unit,
    onShowMiniPlayerLyricsChange: (Boolean) -> Unit,
    onShowArtworkLyricsChange: (Boolean) -> Unit,
    onShowDesktopLyricsChange: (Boolean) -> Unit,
    onDesktopLyricsLockedChange: (Boolean) -> Unit,
    onDesktopLyricsBackgroundChange: (Boolean) -> Unit,
    onDesktopLyricsShowTranslationChange: (Boolean) -> Unit,
    onShowMusicTagEditorChange: (Boolean) -> Unit,
    onShowLyricoEditorChange: (Boolean) -> Unit,
    onShowLunaBeatEditorChange: (Boolean) -> Unit,
    onShowSaltAudioEditorChange: (Boolean) -> Unit,
    onShowSaltAudioAnalyzerChange: (Boolean) -> Unit,
) {
    var showMiniPlayerLyrics by remember(settings.showMiniPlayerLyrics) {
        mutableStateOf(settings.showMiniPlayerLyrics)
    }
    var showArtworkLyrics by remember(settings.showArtworkLyrics) {
        mutableStateOf(settings.showArtworkLyrics)
    }
    val context = LocalContext.current
    var canDrawOverlays by remember(context) { mutableStateOf(Settings.canDrawOverlays(context)) }
    LifecycleResumeEffect(context) {
        canDrawOverlays = Settings.canDrawOverlays(context)
        onPauseOrDispose {}
    }
    val overlayPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        canDrawOverlays = Settings.canDrawOverlays(context)
        if (canDrawOverlays) onShowDesktopLyricsChange(true)
    }
    LyricsSettingsPage(
        titleRes = R.string.settings_lyrics_title,
        bottomContentPadding = bottomContentPadding,
        listState = listState,
        scrollBehavior = scrollBehavior,
        onBack = onBack,
    ) {
        item(key = "lyrics_display_title") {
            SmallTitle(
                text = stringResource(R.string.lyrics_display_section),
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        item(key = "lyrics_interface") {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            ) {
                ArrowPreference(
                    title = stringResource(R.string.settings_lyrics_interface_title),
                    onClick = onOpenLyricsInterface,
                )
                SwitchPreference(
                    title = stringResource(R.string.lyrics_mini_player),
                    checked = showMiniPlayerLyrics,
                    onCheckedChange = {
                        showMiniPlayerLyrics = it
                        onShowMiniPlayerLyricsChange(it)
                    },
                )
                SwitchPreference(
                    title = stringResource(R.string.lyrics_artwork_page),
                    summary = stringResource(R.string.lyrics_artwork_page_summary),
                    checked = showArtworkLyrics,
                    onCheckedChange = {
                        showArtworkLyrics = it
                        onShowArtworkLyricsChange(it)
                    },
                )
                SwitchPreference(
                    title = stringResource(R.string.lyrics_desktop),
                    checked = settings.showDesktopLyrics && canDrawOverlays,
                    onCheckedChange = { enabled ->
                        if (!enabled || Settings.canDrawOverlays(context)) {
                            canDrawOverlays = Settings.canDrawOverlays(context)
                            onShowDesktopLyricsChange(enabled)
                        } else {
                            try {
                                overlayPermission.launch(
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri()),
                                )
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(context, R.string.lyrics_desktop_permission_unavailable, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                )
                AnimatedVisibility(settings.showDesktopLyrics && canDrawOverlays) {
                    androidx.compose.foundation.layout.Column {
                        SwitchPreference(
                            title = stringResource(R.string.lyrics_desktop_lock),
                            checked = settings.desktopLyricsLocked,
                            onCheckedChange = onDesktopLyricsLockedChange,
                        )
                        SwitchPreference(
                            title = stringResource(R.string.lyrics_desktop_background),
                            summary = stringResource(R.string.lyrics_desktop_background_summary),
                            checked = settings.desktopLyricsBackground,
                            onCheckedChange = onDesktopLyricsBackgroundChange,
                        )
                        SwitchPreference(
                            title = stringResource(R.string.lyrics_desktop_translation),
                            summary = stringResource(R.string.lyrics_desktop_translation_summary),
                            checked = settings.desktopLyricsShowTranslation,
                            onCheckedChange = onDesktopLyricsShowTranslationChange,
                        )
                    }
                }
            }
        }

    }
}

@Composable
internal fun LyricsInterfaceSettingsScreen(
    settings: AppSettings,
    centerLyricsEnabled: Boolean,
    bottomContentPadding: Dp,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    onBack: () -> Unit,
    onLeftAlignPlayerTitleChange: (Boolean) -> Unit,
    onCenterLyricsChange: (Boolean) -> Unit,
    onShowLyricsTranslationChange: (Boolean) -> Unit,
    onShowLyricsRomanizationChange: (Boolean) -> Unit,
    onAutoLyricsReadingChange: (Boolean) -> Unit,
    onLyricsTranslationLanguageChange: (LyricsTranslationLanguage) -> Unit,
    onLyricFontScaleChange: (Float) -> Unit,
    onLyricFontWeightChange: (Int) -> Unit,
    onLyricBlurEnabledChange: (Boolean) -> Unit,
    onLyricAdvanceEnabledChange: (Boolean) -> Unit = {},
    onLyricAnimationModeChange: (LyricAnimationMode) -> Unit,
    onHideControlsOnLyricsChange: (Boolean) -> Unit,
) {
    var leftAlignTitle by remember(settings.leftAlignPlayerTitle) {
        mutableStateOf(settings.leftAlignPlayerTitle)
    }
    var centerLyrics by remember(settings.centerLyrics) { mutableStateOf(settings.centerLyrics) }
    var translation by remember(settings.showLyricsTranslation) {
        mutableStateOf(settings.showLyricsTranslation)
    }
    var translationLanguage by remember(settings.lyricsTranslationLanguage) {
        mutableStateOf(settings.lyricsTranslationLanguage)
    }
    var romanization by remember(settings.showLyricsRomanization) {
        mutableStateOf(settings.showLyricsRomanization)
    }
    var fontScale by remember(settings.lyricFontScale) { mutableFloatStateOf(settings.lyricFontScale) }
    var fontWeight by remember(settings.lyricFontWeight) { mutableIntStateOf(settings.lyricFontWeight) }
    var blur by remember(settings.lyricBlurEnabled) { mutableStateOf(settings.lyricBlurEnabled) }
    var advance by remember(settings.lyricAdvanceEnabled) { mutableStateOf(settings.lyricAdvanceEnabled) }
    var animationMode by remember(settings.lyricAnimationMode) {
        mutableStateOf(settings.lyricAnimationMode)
    }
    var hideControls by remember(settings.hideControlsOnLyrics) {
        mutableStateOf(settings.hideControlsOnLyrics)
    }
    LyricsSettingsPage(
        titleRes = R.string.settings_lyrics_interface_title,
        bottomContentPadding = bottomContentPadding,
        listState = listState,
        scrollBehavior = scrollBehavior,
        onBack = onBack,
    ) {
        item(key = "lyrics_interface_title") {
            SmallTitle(text = stringResource(R.string.lyrics_settings_section))
        }
        item(key = "lyrics_interface_preferences") {
            LyricsInterfacePreferences(
                leftAlignPlayerTitle = leftAlignTitle,
                centerLyrics = centerLyrics,
                centerLyricsEnabled = centerLyricsEnabled,
                lyricFontScale = fontScale,
                lyricFontWeight = fontWeight,
                lyricBlurEnabled = blur,
                lyricAdvanceEnabled = advance,
                lyricAnimationMode = animationMode,
                hideControlsOnLyrics = hideControls,
                onLeftAlignPlayerTitleChange = {
                    leftAlignTitle = it
                    onLeftAlignPlayerTitleChange(it)
                },
                onCenterLyricsChange = {
                    centerLyrics = it
                    onCenterLyricsChange(it)
                },
                onLyricFontScalePreview = { fontScale = it },
                onLyricFontScaleCommit = { onLyricFontScaleChange(fontScale) },
                onLyricFontWeightPreview = { fontWeight = it },
                onLyricFontWeightCommit = { onLyricFontWeightChange(fontWeight) },
                onLyricBlurEnabledChange = {
                    blur = it
                    onLyricBlurEnabledChange(it)
                },
                onLyricAdvanceEnabledChange = {
                    advance = it
                    onLyricAdvanceEnabledChange(it)
                },
                onLyricAnimationModeChange = {
                    animationMode = it
                    onLyricAnimationModeChange(it)
                },
                onHideControlsOnLyricsChange = {
                    hideControls = it
                    onHideControlsOnLyricsChange(it)
                },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        item(key = "lyrics_translation_title") {
            SmallTitle(text = stringResource(R.string.lyrics_translation), modifier = Modifier.padding(top = 12.dp))
        }
        item(key = "lyrics_translation_preferences") {
            LyricsTranslationPreferences(
                showLyricsTranslation = translation,
                showLyricsRomanization = romanization,
                autoLyricsReading = settings.autoLyricsReading,
                lyricsTranslationLanguage = translationLanguage,
                onShowLyricsTranslationChange = {
                    translation = it
                    onShowLyricsTranslationChange(it)
                },
                onAutoLyricsReadingChange = onAutoLyricsReadingChange,
                onLyricsTranslationLanguageChange = {
                    translationLanguage = it
                    onLyricsTranslationLanguageChange(it)
                },
                onShowLyricsRomanizationChange = {
                    romanization = it
                    onShowLyricsRomanizationChange(it)
                },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}

@Composable
internal fun LyricsSettingsPage(
    @StringRes titleRes: Int,
    bottomContentPadding: Dp,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    onBack: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    PageScaffold(
        topBar = {
            TopBarBackdrop {
                TopAppBar(
                    title = stringResource(titleRes),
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
                content = content,
            )
        }
    }
}
