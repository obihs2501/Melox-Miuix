package com.melox.player.ui.screen.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.melox.player.ui.component.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.melox.player.R
import com.melox.player.ui.locale.AppLanguage
import com.melox.player.ui.locale.currentAppLanguage
import com.melox.player.ui.locale.setAppLanguage
import com.melox.player.ui.component.PageCard as Card
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.ArrowPreference
import com.melox.player.ui.component.OverlayDropdownPreference
import com.melox.player.ui.component.overScrollVertical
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
) {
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
                ArrowPreference(
                    title = stringResource(R.string.listening_statistics_title),
                    onClick = onOpenListeningStatistics,
                )
            }
        }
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
