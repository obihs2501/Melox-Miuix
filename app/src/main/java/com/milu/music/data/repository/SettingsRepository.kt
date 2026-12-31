package com.milu.music.data.repository

import kotlin.math.roundToInt
import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.milu.music.model.LyricsTranslationLanguage
import com.milu.music.model.LyricAnimationMode
import com.milu.music.model.resolveLyricAnimationMode
import com.milu.music.model.AppSettings
import com.milu.music.model.TrackTransitionMode
import com.milu.music.model.TrackTransitionSettings
import com.milu.music.model.TransientAudioFocusBehavior
import com.milu.music.data.playlist.PlaylistSortConfig
import com.milu.music.data.playlist.PlaylistSortField
import com.milu.music.model.normalizeCustomBackgroundBlurPercent
import com.milu.music.model.resolveCustomBackgroundBlurPercent
import com.milu.music.model.normalizeCustomBackgroundDimPercent
import com.milu.music.model.normalizeCustomBackgroundCardBlurPercent
import com.milu.music.model.DEFAULT_CUSTOM_BACKGROUND_CARD_BLUR_PERCENT
import com.milu.music.model.DEFAULT_CUSTOM_BACKGROUND_CARD_OPACITY_PERCENT
import com.milu.music.model.normalizeCustomBackgroundCardOpacityPercent
import com.milu.music.model.resolveStoredNavigationStyle
import android.os.Build
import com.milu.music.model.availableBottomBarStyle
import com.milu.music.model.BottomBarStyle
import com.milu.music.model.DynamicColorSource
import com.milu.music.model.CoverShape
import com.milu.music.model.DynamicFlowStyle
import com.milu.music.model.LyricsFormatPriority
import com.milu.music.model.LyricsSourcePriority
import com.milu.music.model.NavigationTransitionStyle
import com.milu.music.model.PlaybackBackgroundStyle
import com.milu.music.model.normalizePlaybackSpeed
import com.milu.music.model.DEFAULT_REPLAY_GAIN_ENABLED
import com.milu.music.model.ThemeMode
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "melox_settings",
)

/**
 * Persists appearance choices for the whole application.
 *
 * Enum names are the on-disk representation, so renaming an enum constant requires a migration.
 * Unknown values deliberately fall back to defaults to remain compatible with older app versions.
 */
class SettingsRepository(context: Context) {
    private val dataStore = context.applicationContext.settingsDataStore
    private val customBackgroundRepository = CustomBackgroundRepository(context)
    private val backgroundImageMutex = Mutex()

    val settings: Flow<AppSettings> = dataStore.data
        .catch { exception ->
            // An I/O read failure uses defaults; programming and cancellation errors still propagate.
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map(::decodeSettings)

    internal val playbackHiddenTrackUris: Flow<Set<String>> =
        settings.map { it.hiddenTrackUris }.distinctUntilChanged()

    internal suspend fun loadPlaybackHiddenTrackUris(): Set<String> = loadSettings().hiddenTrackUris

    private fun decodeSettings(preferences: Preferences): AppSettings =
        AppSettings(
            themeMode = preferences[Keys.ThemeMode]
                ?.let { storedValue ->
                    enumValueOrDefault(storedValue, ThemeMode.SYSTEM)
                }
                ?: ThemeMode.SYSTEM,
            dynamicColorEnabled = preferences[Keys.DynamicColorEnabled] ?: false,
            customBackgroundId = preferences[Keys.CustomBackgroundId]?.takeIf(::isCustomBackgroundId),
            customBackgroundEnabled = preferences[Keys.CustomBackgroundEnabled] ?: true,
            customBackgroundBlurPercent = resolveCustomBackgroundBlurPercent(
                preferences[Keys.CustomBackgroundBlurPercent],
                preferences[Keys.LegacyCustomBackgroundBlurEnabled],
            ),
            customBackgroundDimPercent = preferences[Keys.CustomBackgroundDimPercent]
                ?.let(::normalizeCustomBackgroundDimPercent) ?: 0,
            customBackgroundCardBlurPercent = preferences[Keys.CustomBackgroundCardBlurPercent]
                ?.let(::normalizeCustomBackgroundCardBlurPercent) ?: DEFAULT_CUSTOM_BACKGROUND_CARD_BLUR_PERCENT,
            customBackgroundCardOpacityPercent = preferences[Keys.CustomBackgroundCardOpacityPercent]
                ?.let(::normalizeCustomBackgroundCardOpacityPercent) ?: DEFAULT_CUSTOM_BACKGROUND_CARD_OPACITY_PERCENT,
            dynamicColorSource = preferences[Keys.DynamicColorSource]
                ?.let { storedValue ->
                    enumValueOrDefault(storedValue, DynamicColorSource.PLAYBACK_ARTWORK)
                }
                ?: DynamicColorSource.PLAYBACK_ARTWORK,
            playbackBackgroundStyle = preferences[Keys.PlaybackBackgroundStyle]
                ?.let { storedValue ->
                    enumValueOrDefault(
                        storedValue,
                        PlaybackBackgroundStyle.DYNAMIC_FLOW,
                    )
                }
                ?: PlaybackBackgroundStyle.DYNAMIC_FLOW,
            dynamicFlowStyle = preferences[Keys.DynamicFlowStyle]
                ?.let { enumValueOrDefault(it, DynamicFlowStyle.DARK) }
                ?: DynamicFlowStyle.DARK,
            showSongListArtwork = preferences[Keys.ShowSongListArtwork] ?: true,
            coverShape = preferences[Keys.CoverShape]
                ?.let { enumValueOrDefault(it, CoverShape.DEFAULT) }
                ?: if (preferences[Keys.CircularArtwork] == true) {
                    CoverShape.CIRCLE
                } else {
                    CoverShape.DEFAULT
                },
            artworkFlipAnimation = preferences[Keys.ArtworkFlipAnimation] ?: true,
            showSongListFileName = preferences[Keys.ShowSongListFileName] ?: false,
            showSongListDuration = preferences[Keys.ShowSongListDuration] ?: true,
            showListeningDuration = preferences[Keys.ShowListeningDuration] ?: false,
            playbackSpeed = preferences[Keys.PlaybackSpeed]
                ?.let(::normalizePlaybackSpeed) ?: 1f,
            highPrecisionOutput = preferences[Keys.HighPrecisionOutput] ?: true,
            sleepTimerSeconds = preferences[Keys.SleepTimerSeconds]
                ?.coerceIn(0, 86_399) ?: 600,
            autoExtendSleepTimer = preferences[Keys.AutoExtendSleepTimer] ?: false,
            playbackPauseFade = preferences[Keys.PlaybackPauseFade] ?: true,
            trackTransition = TrackTransitionSettings(
                mode = preferences[Keys.TrackTransitionMode]
                    ?.let { enumValueOrDefault(it, TrackTransitionMode.DEFAULT) } ?: TrackTransitionMode.DEFAULT,
                crossfadeSeconds = (preferences[Keys.CrossfadeSeconds] ?: 4).coerceIn(3, 10),
                smartTransitionOnRepeatOne = preferences[Keys.SmartTransitionOnRepeatOne] ?: true,
            ),
            audioFocusEnabled = preferences[Keys.AudioFocusEnabled] ?: true,
            transientAudioFocusBehavior = preferences[Keys.TransientAudioFocusBehavior]
                ?.let { enumValueOrDefault(it, TransientAudioFocusBehavior.DUCK) }
                ?: TransientAudioFocusBehavior.DUCK,
            equalizerGains = List(10) { band -> preferences[Keys.EqualizerBands[band]]?.let { (it * 2).roundToInt().coerceIn(-12, 12) / 2f } ?: 0f },
            replayGainEnabled = preferences[Keys.ReplayGainEnabled] ?: DEFAULT_REPLAY_GAIN_ENABLED,
            autoPlayOnStart = preferences[Keys.AutoPlayOnStart] ?: false,
            terminateOnTaskRemoved = preferences[Keys.TerminateOnTaskRemoved] ?: false,
            showNotificationPlaybackModeButton =
                preferences[Keys.ShowNotificationPlaybackModeButton] ?: true,
            showNotificationCloseButton = preferences[Keys.ShowNotificationCloseButton] ?: true,
            lyricFontScale = preferences[Keys.LyricFontScale]
                ?.coerceIn(MIN_LYRIC_FONT_SCALE, MAX_LYRIC_FONT_SCALE)
                ?: preferences[Keys.LegacyLyricFontScale]
                    ?.let(::migrateLegacyLyricFontScale)
                ?: DEFAULT_LYRIC_FONT_SCALE,
            lyricFontWeight = preferences[Keys.LyricFontWeight]
                ?.let(::normalizeLyricFontWeight)
                ?: DEFAULT_LYRIC_FONT_WEIGHT,
            lyricAnimationMode = resolveLyricAnimationMode(
                preferences[Keys.LyricAnimationMode],
                preferences[Keys.LegacyForceWordByWordLyrics],
            ),
            lyricBlurEnabled = preferences[Keys.LyricBlurEnabled] ?: false,
            lyricAdvanceEnabled = preferences[Keys.LyricAdvanceEnabled] ?: false,
            centerLyrics = preferences[Keys.CenterLyrics] ?: false,
            leftAlignPlayerTitle = preferences[Keys.LeftAlignPlayerTitle] ?: false,
            hideControlsOnLyrics = preferences[Keys.HideControlsOnLyrics] ?: false,
            showLyricsTranslation = preferences[Keys.ShowLyricsTranslation] ?: true,
            autoLyricsReading = preferences[Keys.AutoLyricsReading] ?: true,
            showLyricsRomanization = preferences[Keys.ShowLyricsRomanization] ?: true,
            lyricsTranslationLanguage = preferences[Keys.LyricsTranslationLanguage]
                ?.let { enumValueOrDefault(it, LyricsTranslationLanguage.AUTO) }
                ?: LyricsTranslationLanguage.AUTO,
            showMiniPlayerLyrics = preferences[Keys.ShowMiniPlayerLyrics] ?: true,
            showArtworkLyrics = preferences[Keys.ShowArtworkLyrics] ?: false,
            showDesktopLyrics = preferences[Keys.ShowDesktopLyrics] ?: false,
            desktopLyricsLocked = preferences[Keys.DesktopLyricsLocked] ?: false,
            desktopLyricsBackground = preferences[Keys.DesktopLyricsBackground] ?: true,
            desktopLyricsShowTranslation = preferences[Keys.DesktopLyricsShowTranslation] ?: true,
            desktopLyricsTextArgb = preferences[Keys.DesktopLyricsTextArgb] ?: -1,
            desktopLyricsTextSizeSp = (preferences[Keys.DesktopLyricsTextSizeSp] ?: 18).coerceIn(12, 24),
            desktopLyricsTopOffsetDp = preferences[Keys.DesktopLyricsTopOffsetDp],
            audioCacheLimitMb = com.milu.music.cloud.normalizeAudioCacheLimitMb(
                preferences[Keys.AudioCacheLimitMb] ?: com.milu.music.cloud.DEFAULT_AUDIO_CACHE_LIMIT_MB,
            ),
            asmrSpaceEnabled = preferences[Keys.AsmrSpaceEnabled] ?: false,
            activeProviderWireName = preferences[Keys.ActiveProviderWireName]?.takeIf { it.isNotBlank() } ?: "netease",
            crossPlatformSearchEnabled = preferences[Keys.CrossPlatformSearchEnabled] ?: true,
            disabledProviderWireNames = preferences[Keys.DisabledProviderWireNames]
                .orEmpty()
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet(),
            kugouAutoClaimVipEnabled = preferences[Keys.KugouAutoClaimVipEnabled] ?: false,
            asmrSubtitleOnly = preferences[Keys.AsmrSubtitleOnly] ?: false,
            autoCheckUpdate = preferences[Keys.AutoCheckUpdate] ?: true,
            showMusicTagEditor = preferences[Keys.ShowMusicTagEditor] ?: true,
            showLyricoEditor = preferences[Keys.ShowLyricoEditor] ?: true,
            showLunaBeatEditor = preferences[Keys.ShowLunaBeatEditor] ?: true,
            showSaltAudioEditor = preferences[Keys.ShowSaltAudioEditor] ?: true,
            showSaltAudioAnalyzer = preferences[Keys.ShowSaltAudioAnalyzer] ?: true,
            lyricsSourcePriority = preferences[Keys.LyricsSourcePriority]
                ?.let { storedValue ->
                    enumValueOrDefault(storedValue, LyricsSourcePriority.EMBEDDED)
                }
                ?: LyricsSourcePriority.EMBEDDED,
            lyricsFormatPriority = preferences[Keys.LyricsFormatPriority]
                ?.let { storedValue ->
                    enumValueOrDefault(storedValue, LyricsFormatPriority.LRC)
                }
                ?: LyricsFormatPriority.LRC,
            selectedBottomBarStyle = resolveStoredNavigationStyle(
                stored = preferences[Keys.NavigationBarStyle],
                legacyStyle = preferences[Keys.BottomBarStyle],
                floating = preferences[Keys.FloatingBottomBar],
            ).let { availableBottomBarStyle(it, Build.VERSION.SDK_INT >= 33) },
            blurEnabled = preferences[Keys.BlurEnabled] ?: true,
            smallPlayerBar = preferences[Keys.SmallPlayerBar] ?: false,
            immersiveMode = preferences[Keys.ImmersiveMode] ?: false,
            hideStatusBar = preferences[Keys.HideStatusBar] ?: false,
            navigationRailExpanded = preferences[Keys.NavigationRailExpanded] ?: true,
            predictiveBackEnabled = preferences[Keys.PredictiveBackEnabled] ?: true,
            navigationTransitionStyle = preferences[Keys.NavigationTransitionStyle]
                ?.let { storedValue ->
                    enumValueOrDefault(storedValue, NavigationTransitionStyle.MIUIX)
                }
                ?: NavigationTransitionStyle.MIUIX,
            hapticFeedbackEnabled = preferences[Keys.TabSwitchHapticsEnabled] ?: false,
            hiddenTrackUris = preferences[Keys.HiddenTrackUris].orEmpty(),
            playlistSortConfigs = decodePlaylistSortConfigs(
                preferences[Keys.PlaylistSortConfigs].orEmpty(),
            ),
        )

    suspend fun loadSettings(): AppSettings = settings.first()

    suspend fun setCustomBackground(uri: Uri): Boolean = backgroundImageMutex.withLock {
        val id = customBackgroundRepository.importImage(uri) ?: return@withLock false
        withContext(NonCancellable) {
            var previousId: String? = null
            try {
                dataStore.edit { preferences ->
                    previousId = preferences[Keys.CustomBackgroundId]
                    preferences[Keys.CustomBackgroundId] = id
                    preferences[Keys.CustomBackgroundEnabled] = true
                }
            } catch (error: CancellationException) {
                customBackgroundRepository.deleteImage(id)
                throw error
            } catch (_: IOException) {
                customBackgroundRepository.deleteImage(id)
                return@withContext false
            }
            previousId?.let { customBackgroundRepository.deleteImage(it) }
            true
        }
    }

    suspend fun deleteCustomBackground(): Boolean = backgroundImageMutex.withLock {
        withContext(NonCancellable) {
            var previousId: String? = null
            try {
                dataStore.edit { preferences ->
                    previousId = preferences.remove(Keys.CustomBackgroundId)
                    preferences.remove(Keys.CustomBackgroundEnabled)
                    preferences.remove(Keys.LegacyCustomBackgroundBlurEnabled)
                    preferences.remove(Keys.CustomBackgroundBlurPercent)
                    preferences.remove(Keys.CustomBackgroundDimPercent)
                    preferences.remove(Keys.CustomBackgroundCardBlurPercent)
                    preferences.remove(Keys.CustomBackgroundCardOpacityPercent)
                }
            } catch (_: IOException) {
                return@withContext false
            }
            previousId?.let { customBackgroundRepository.deleteImage(it) }
            true
        }
    }

    suspend fun setCustomBackgroundEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.CustomBackgroundEnabled] = enabled }
    }

    suspend fun setCustomBackgroundBlurPercent(percent: Int) {
        dataStore.edit {
            it[Keys.CustomBackgroundBlurPercent] = normalizeCustomBackgroundBlurPercent(percent)
            it.remove(Keys.LegacyCustomBackgroundBlurEnabled)
        }
    }

    suspend fun setCustomBackgroundDimPercent(percent: Int) {
        dataStore.edit { it[Keys.CustomBackgroundDimPercent] = normalizeCustomBackgroundDimPercent(percent) }
    }

    suspend fun setCustomBackgroundCardBlurPercent(percent: Int) {
        dataStore.edit { it[Keys.CustomBackgroundCardBlurPercent] = normalizeCustomBackgroundCardBlurPercent(percent) }
    }

    suspend fun setCustomBackgroundCardOpacityPercent(percent: Int) {
        dataStore.edit { it[Keys.CustomBackgroundCardOpacityPercent] = normalizeCustomBackgroundCardOpacityPercent(percent) }
    }

    suspend fun setThemeMode(themeMode: ThemeMode) {
        dataStore.edit { preferences ->
            preferences[Keys.ThemeMode] = themeMode.name
        }
    }

    suspend fun setDynamicColorEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.DynamicColorEnabled] = enabled
        }
    }

    suspend fun setDynamicColorSource(source: DynamicColorSource) {
        dataStore.edit { preferences ->
            preferences[Keys.DynamicColorSource] = source.name
        }
    }

    suspend fun setPlaybackBackgroundStyle(style: PlaybackBackgroundStyle) {
        dataStore.edit { preferences ->
            preferences[Keys.PlaybackBackgroundStyle] = style.name
        }
    }

    suspend fun setDynamicFlowStyle(style: DynamicFlowStyle) {
        dataStore.edit { preferences ->
            preferences[Keys.DynamicFlowStyle] = style.name
        }
    }

    suspend fun setShowSongListArtwork(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowSongListArtwork] = enabled }
    }

    suspend fun setCircularArtwork(enabled: Boolean) {
        setCoverShape(if (enabled) CoverShape.CIRCLE else CoverShape.DEFAULT)
    }

    suspend fun setCoverShape(shape: CoverShape) {
        dataStore.edit { preferences ->
            preferences[Keys.CoverShape] = shape.name
        }
    }

    suspend fun setArtworkFlipAnimation(enabled: Boolean) {
        dataStore.edit { it[Keys.ArtworkFlipAnimation] = enabled }
    }

    suspend fun setShowSongListFileName(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowSongListFileName] = enabled }
    }

    suspend fun setShowSongListDuration(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowSongListDuration] = enabled }
    }

    suspend fun setShowListeningDuration(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowListeningDuration] = enabled }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        dataStore.edit { it[Keys.PlaybackSpeed] = normalizePlaybackSpeed(speed) }
    }

    suspend fun setHighPrecisionOutput(enabled: Boolean) {
        dataStore.edit { it[Keys.HighPrecisionOutput] = enabled }
    }

    suspend fun setSleepTimerSeconds(seconds: Int) {
        dataStore.edit { it[Keys.SleepTimerSeconds] = seconds.coerceIn(0, 86_399) }
    }

    suspend fun setAutoExtendSleepTimer(enabled: Boolean) {
        dataStore.edit { it[Keys.AutoExtendSleepTimer] = enabled }
    }

    suspend fun setPlaybackPauseFade(enabled: Boolean) {
        dataStore.edit { it[Keys.PlaybackPauseFade] = enabled }
    }

    suspend fun setTrackTransitionMode(mode: TrackTransitionMode) {
        dataStore.edit { it[Keys.TrackTransitionMode] = mode.name }
    }

    suspend fun setCrossfadeSeconds(seconds: Int) {
        dataStore.edit { it[Keys.CrossfadeSeconds] = seconds.coerceIn(3, 10) }
    }

    suspend fun setSmartTransitionOnRepeatOne(enabled: Boolean) {
        dataStore.edit { it[Keys.SmartTransitionOnRepeatOne] = enabled }
    }

    suspend fun setAutoPlayOnStart(enabled: Boolean) {
        dataStore.edit { it[Keys.AutoPlayOnStart] = enabled }
    }

    suspend fun setAudioFocusEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.AudioFocusEnabled] = enabled }
    }

    suspend fun setTransientAudioFocusBehavior(behavior: TransientAudioFocusBehavior) {
        dataStore.edit { it[Keys.TransientAudioFocusBehavior] = behavior.name }
    }

    suspend fun setEqualizerGain(band: Int, gain: Float) {
        dataStore.edit { it[Keys.EqualizerBands[band]] = (gain * 2).roundToInt().coerceIn(-12, 12) / 2f }
    }

    suspend fun resetEqualizer() {
        dataStore.edit { preferences -> Keys.EqualizerBands.forEach { preferences.remove(it) } }
    }

    suspend fun setReplayGainEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.ReplayGainEnabled] = enabled }
    }

    suspend fun setTerminateOnTaskRemoved(enabled: Boolean) {
        dataStore.edit { it[Keys.TerminateOnTaskRemoved] = enabled }
    }

    suspend fun setShowNotificationPlaybackModeButton(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowNotificationPlaybackModeButton] = enabled }
    }

    suspend fun setShowNotificationCloseButton(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowNotificationCloseButton] = enabled }
    }

    suspend fun setLyricFontScale(scale: Float) {
        dataStore.edit { preferences ->
            preferences[Keys.LyricFontScale] = scale.coerceIn(
                MIN_LYRIC_FONT_SCALE,
                MAX_LYRIC_FONT_SCALE,
            )
        }
    }

    suspend fun setLyricFontWeight(weight: Int) {
        dataStore.edit { preferences ->
            preferences[Keys.LyricFontWeight] = normalizeLyricFontWeight(weight)
        }
    }

    suspend fun setLyricAnimationMode(mode: LyricAnimationMode) {
        dataStore.edit { preferences ->
            preferences[Keys.LyricAnimationMode] = mode.name
            preferences.remove(Keys.LegacyForceWordByWordLyrics)
        }
    }

    suspend fun setLyricBlurEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.LyricBlurEnabled] = enabled
        }
    }

    suspend fun setLyricAdvanceEnabled(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[Keys.LyricAdvanceEnabled] = enabled }
    }

    suspend fun setCenterLyrics(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.CenterLyrics] = enabled
        }
    }

    suspend fun setLeftAlignPlayerTitle(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.LeftAlignPlayerTitle] = enabled
        }
    }

    suspend fun setHideControlsOnLyrics(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.HideControlsOnLyrics] = enabled
        }
    }

    suspend fun setShowMiniPlayerLyrics(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowMiniPlayerLyrics] = enabled }
    }

    suspend fun setShowArtworkLyrics(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowArtworkLyrics] = enabled }
    }

    suspend fun setShowDesktopLyrics(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowDesktopLyrics] = enabled }
    }

    suspend fun setDesktopLyricsLocked(locked: Boolean) {
        dataStore.edit { it[Keys.DesktopLyricsLocked] = locked }
    }

    suspend fun setDesktopLyricsBackground(enabled: Boolean) {
        dataStore.edit { it[Keys.DesktopLyricsBackground] = enabled }
    }

    suspend fun setDesktopLyricsShowTranslation(enabled: Boolean) {
        dataStore.edit { it[Keys.DesktopLyricsShowTranslation] = enabled }
    }

    suspend fun setAudioCacheLimitMb(limitMb: Int) {
        val normalized = com.milu.music.cloud.normalizeAudioCacheLimitMb(limitMb)
        dataStore.edit { it[Keys.AudioCacheLimitMb] = normalized }
    }

    suspend fun setAsmrSpaceEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.AsmrSpaceEnabled] = enabled }
    }

    /** Persists the selected music platform and ASMR space atomically for process restarts. */
    suspend fun setActiveProviderSpace(wireName: String, asmrSpaceEnabled: Boolean) {
        dataStore.edit {
            it[Keys.ActiveProviderWireName] = wireName.ifBlank { "netease" }
            it[Keys.AsmrSpaceEnabled] = asmrSpaceEnabled
        }
    }

    suspend fun setCrossPlatformSearchEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.CrossPlatformSearchEnabled] = enabled }
    }

    suspend fun setProviderEnabled(wireName: String, enabled: Boolean) {
        dataStore.edit { prefs ->
            val current = prefs[Keys.DisabledProviderWireNames]
                .orEmpty()
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toMutableSet()
            if (enabled) current.remove(wireName) else current.add(wireName)
            prefs[Keys.DisabledProviderWireNames] = current.sorted().joinToString(",")
        }
    }

    suspend fun setKugouAutoClaimVipEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.KugouAutoClaimVipEnabled] = enabled }
    }

    /** One-shot read used by playback threads before resolving cross-platform fallbacks. */
    suspend fun getCrossPlatformSearchEnabledOnce(): Boolean =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { settings.first().crossPlatformSearchEnabled }.getOrDefault(true)
        }

    suspend fun setAsmrSubtitleOnly(enabled: Boolean) {
        dataStore.edit { it[Keys.AsmrSubtitleOnly] = enabled }
    }

    suspend fun setAutoCheckUpdate(enabled: Boolean) {
        dataStore.edit { it[Keys.AutoCheckUpdate] = enabled }
    }

    suspend fun setDesktopLyricsTextColor(argb: Int) {
        dataStore.edit { it[Keys.DesktopLyricsTextArgb] = argb }
    }

    suspend fun setDesktopLyricsTextSize(sizeSp: Int) {
        dataStore.edit { it[Keys.DesktopLyricsTextSizeSp] = sizeSp.coerceIn(12, 24) }
    }

    suspend fun setDesktopLyricsTopOffset(topDp: Int) {
        dataStore.edit { it[Keys.DesktopLyricsTopOffsetDp] = topDp.coerceAtLeast(0) }
    }

    suspend fun setShowLyricsTranslation(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.ShowLyricsTranslation] = enabled
        }
    }

    suspend fun setLyricsTranslationLanguage(language: LyricsTranslationLanguage) {
        dataStore.edit { it[Keys.LyricsTranslationLanguage] = language.name }
    }

    suspend fun setAutoLyricsReading(enabled: Boolean) {
        dataStore.edit { it[Keys.AutoLyricsReading] = enabled }
    }

    suspend fun setShowLyricsRomanization(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowLyricsRomanization] = enabled }
    }

    suspend fun setLyricsSourcePriority(priority: LyricsSourcePriority) {
        dataStore.edit { preferences ->
            preferences[Keys.LyricsSourcePriority] = priority.name
        }
    }

    suspend fun setShowMusicTagEditor(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowMusicTagEditor] = enabled }
    }

    suspend fun setShowLyricoEditor(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowLyricoEditor] = enabled }
    }

    suspend fun setShowLunaBeatEditor(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowLunaBeatEditor] = enabled }
    }

    suspend fun setShowSaltAudioEditor(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowSaltAudioEditor] = enabled }
    }

    suspend fun setShowSaltAudioAnalyzer(enabled: Boolean) {
        dataStore.edit { it[Keys.ShowSaltAudioAnalyzer] = enabled }
    }

    suspend fun setLyricsFormatPriority(priority: LyricsFormatPriority) {
        dataStore.edit { preferences ->
            preferences[Keys.LyricsFormatPriority] = priority.name
        }
    }

    suspend fun setBottomBarStyle(bottomBarStyle: BottomBarStyle) {
        if (availableBottomBarStyle(bottomBarStyle, Build.VERSION.SDK_INT >= 33) != bottomBarStyle) return
        dataStore.edit { preferences ->
            preferences[Keys.NavigationBarStyle] = bottomBarStyle.name
            preferences[Keys.FloatingBottomBar] = bottomBarStyle != BottomBarStyle.NORMAL
            preferences[Keys.LiquidGlass] = bottomBarStyle == BottomBarStyle.LIQUID_GLASS
        }
    }

    suspend fun setBlurEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.BlurEnabled] = enabled
        }
    }

    suspend fun setSmallPlayerBar(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.SmallPlayerBar] = enabled
        }
    }

    suspend fun setImmersiveMode(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.ImmersiveMode] = enabled
        }
    }

    suspend fun setHideStatusBar(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.HideStatusBar] = enabled
        }
    }

    suspend fun setNavigationRailExpanded(expanded: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.NavigationRailExpanded] = expanded
        }
    }

    suspend fun setPredictiveBackEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.PredictiveBackEnabled] = enabled
        }
    }

    suspend fun setNavigationTransitionStyle(style: NavigationTransitionStyle) {
        dataStore.edit { preferences ->
            preferences[Keys.NavigationTransitionStyle] = style.name
        }
    }

    suspend fun setHapticFeedbackEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[Keys.TabSwitchHapticsEnabled] = enabled
        }
    }

    suspend fun setPlaylistSortConfig(playlistId: String, config: PlaylistSortConfig) {
        dataStore.edit { preferences ->
            val configs = decodePlaylistSortConfigs(
                preferences[Keys.PlaylistSortConfigs].orEmpty(),
            ).toMutableMap()
            if (config == PlaylistSortConfig()) configs.remove(playlistId)
            else configs[playlistId] = config
            preferences[Keys.PlaylistSortConfigs] = encodePlaylistSortConfigs(configs)
        }
    }

    private object Keys {
        val ThemeMode = stringPreferencesKey("theme_mode")
        val DynamicColorEnabled = booleanPreferencesKey("dynamic_color_enabled")
        val CustomBackgroundId = stringPreferencesKey("custom_background_id")
        val CustomBackgroundEnabled = booleanPreferencesKey("custom_background_enabled")
        val LegacyCustomBackgroundBlurEnabled = booleanPreferencesKey("custom_background_blur_enabled")
        val CustomBackgroundBlurPercent = intPreferencesKey("custom_background_blur_percent")
        val CustomBackgroundDimPercent = intPreferencesKey("custom_background_dim_percent")
        val CustomBackgroundCardBlurPercent = intPreferencesKey("custom_background_card_blur_percent")
        val CustomBackgroundCardOpacityPercent = intPreferencesKey("custom_background_card_opacity_percent")
        val DynamicColorSource = stringPreferencesKey("dynamic_color_source")
        val PlaybackBackgroundStyle = stringPreferencesKey("playback_background_style")
        val DynamicFlowStyle = stringPreferencesKey("dynamic_flow_style")
        val ShowSongListArtwork = booleanPreferencesKey("show_song_list_artwork")
        val CircularArtwork = booleanPreferencesKey("circular_artwork")
        val CoverShape = stringPreferencesKey("cover_shape")
        val ArtworkFlipAnimation = booleanPreferencesKey("artwork_flip_animation")
        val ShowSongListFileName = booleanPreferencesKey("show_song_list_file_name")
        val ShowSongListDuration = booleanPreferencesKey("show_song_list_duration")
        val ShowListeningDuration = booleanPreferencesKey("show_listening_duration")
        val PlaybackSpeed = floatPreferencesKey("playback_speed")
        val HighPrecisionOutput = booleanPreferencesKey("high_precision_output")
        val SleepTimerSeconds = intPreferencesKey("sleep_timer_seconds")
        val AutoExtendSleepTimer = booleanPreferencesKey("auto_extend_sleep_timer")
        val PlaybackPauseFade = booleanPreferencesKey("playback_pause_fade")
        val TrackTransitionMode = stringPreferencesKey("track_transition_mode")
        val CrossfadeSeconds = intPreferencesKey("crossfade_seconds")
        val SmartTransitionOnRepeatOne = booleanPreferencesKey("smart_transition_on_repeat_one")
        val AudioFocusEnabled = booleanPreferencesKey("audio_focus_enabled")
        val TransientAudioFocusBehavior = stringPreferencesKey("transient_audio_focus_behavior")
        val EqualizerBands = List(10) { androidx.datastore.preferences.core.floatPreferencesKey("equalizer_band_$it") }
        val ReplayGainEnabled = booleanPreferencesKey("replay_gain_enabled")
        val AutoPlayOnStart = booleanPreferencesKey("auto_play_on_start")
        val TerminateOnTaskRemoved = booleanPreferencesKey("terminate_on_task_removed")
        val ShowNotificationPlaybackModeButton =
            booleanPreferencesKey("show_notification_playback_mode_button")
        val ShowNotificationCloseButton =
            booleanPreferencesKey("show_notification_close_button")
        val LyricFontScale = floatPreferencesKey("lyric_font_scale_v2")
        val LegacyLyricFontScale = floatPreferencesKey("lyric_font_scale")
        val LyricFontWeight = intPreferencesKey("lyric_font_weight")
        val LyricAnimationMode = stringPreferencesKey("lyric_animation_mode")
        val LegacyForceWordByWordLyrics = booleanPreferencesKey("force_word_by_word_lyrics")
        val LyricBlurEnabled = booleanPreferencesKey("lyric_blur_enabled")
        val LyricAdvanceEnabled = booleanPreferencesKey("lyric_advance_enabled")
        val CenterLyrics = booleanPreferencesKey("center_lyrics")
        val LeftAlignPlayerTitle = booleanPreferencesKey("left_align_player_title")
        val HideControlsOnLyrics = booleanPreferencesKey("hide_controls_on_lyrics")
        val ShowLyricsTranslation = booleanPreferencesKey("show_lyrics_translation")
        val AutoLyricsReading = booleanPreferencesKey("auto_lyrics_reading")
        val ShowLyricsRomanization = booleanPreferencesKey("show_lyrics_romanization")
        val LyricsTranslationLanguage = stringPreferencesKey("lyrics_translation_language")
        val ShowMiniPlayerLyrics = booleanPreferencesKey("show_mini_player_lyrics")
        val ShowArtworkLyrics = booleanPreferencesKey("show_artwork_lyrics")
        val ShowDesktopLyrics = booleanPreferencesKey("show_desktop_lyrics")
        val DesktopLyricsLocked = booleanPreferencesKey("desktop_lyrics_locked")
        val DesktopLyricsBackground = booleanPreferencesKey("desktop_lyrics_background")
        val DesktopLyricsShowTranslation = booleanPreferencesKey("desktop_lyrics_show_translation")
        val DesktopLyricsTextArgb = intPreferencesKey("desktop_lyrics_text_argb")
        val DesktopLyricsTextSizeSp = intPreferencesKey("desktop_lyrics_text_size_sp")
        val DesktopLyricsTopOffsetDp = intPreferencesKey("desktop_lyrics_top_offset_dp")
        val AudioCacheLimitMb = intPreferencesKey("audio_cache_limit_mb")
        val AsmrSpaceEnabled = booleanPreferencesKey("asmr_space_enabled")
        val ActiveProviderWireName = stringPreferencesKey("active_provider_wire_name")
        val CrossPlatformSearchEnabled = booleanPreferencesKey("cross_platform_search_enabled")
        val DisabledProviderWireNames = stringPreferencesKey("disabled_provider_wire_names")
        val KugouAutoClaimVipEnabled = booleanPreferencesKey("kugou_auto_claim_vip_enabled")
        val AsmrSubtitleOnly = booleanPreferencesKey("asmr_subtitle_only")
        val AutoCheckUpdate = booleanPreferencesKey("auto_check_update")
        val ShowMusicTagEditor = booleanPreferencesKey("show_music_tag_editor")
        val ShowLyricoEditor = booleanPreferencesKey("show_lyrico_editor")
        val ShowLunaBeatEditor = booleanPreferencesKey("show_luna_beat_editor")
        val ShowSaltAudioEditor = booleanPreferencesKey("show_salt_audio_editor")
        val ShowSaltAudioAnalyzer = booleanPreferencesKey("show_salt_audio_analyzer")
        val LyricsSourcePriority = stringPreferencesKey("lyrics_source_priority")
        // Keep the existing key so saved external-format preferences apply to both sources.
        val LyricsFormatPriority = stringPreferencesKey("lyrics_sidecar_format_priority")
        val NavigationBarStyle = stringPreferencesKey("navigation_bar_style")
        val BottomBarStyle = stringPreferencesKey("bottom_bar_style")
        val BlurEnabled = booleanPreferencesKey("blur_enabled")
        val FloatingBottomBar = booleanPreferencesKey("floating_bottom_bar")
        val NavigationRailExpanded = booleanPreferencesKey("navigation_rail_expanded")
        val SmallPlayerBar = booleanPreferencesKey("small_player_bar")
        val ImmersiveMode = booleanPreferencesKey("immersive_mode")
        val HideStatusBar = booleanPreferencesKey("hide_status_bar")
        val LiquidGlass = booleanPreferencesKey("liquid_glass")
        val PredictiveBackEnabled = booleanPreferencesKey("predictive_back_enabled")
        val NavigationTransitionStyle = stringPreferencesKey("navigation_transition_style")
        val TabSwitchHapticsEnabled = booleanPreferencesKey("bottom_bar_switch_haptics_enabled")
        val HiddenTrackUris = stringSetPreferencesKey("hidden_track_uris")
        val PlaylistSortConfigs = stringSetPreferencesKey("playlist_sort_configs")
    }
}

internal fun encodePlaylistSortConfigs(configs: Map<String, PlaylistSortConfig>): Set<String> =
    configs.mapTo(mutableSetOf()) { (id, config) ->
        "${config.field.name}|${config.descending}|$id"
    }

internal fun decodePlaylistSortConfigs(stored: Set<String>): Map<String, PlaylistSortConfig> =
    stored.mapNotNull { value ->
        val parts = value.split('|', limit = 3)
        if (parts.size != 3 || parts[2].isBlank()) return@mapNotNull null
        val field = PlaylistSortField.entries.firstOrNull { it.name == parts[0] }
            ?: return@mapNotNull null
        val descending = parts[1].toBooleanStrictOrNull() ?: return@mapNotNull null
        parts[2] to PlaylistSortConfig(field, descending)
    }.toMap()

private inline fun <reified T : Enum<T>> enumValueOrDefault(value: String, default: T): T =
    enumValues<T>().firstOrNull { enumValue -> enumValue.name == value } ?: default

internal fun migrateLegacyLyricFontScale(storedScale: Float): Float =
    (storedScale / LEGACY_LYRIC_FONT_BASE_SCALE).coerceIn(
        MIN_LYRIC_FONT_SCALE,
        MAX_LYRIC_FONT_SCALE,
    )

internal fun normalizeLyricFontWeight(weight: Int): Int =
    ((weight.coerceIn(MIN_LYRIC_FONT_WEIGHT, MAX_LYRIC_FONT_WEIGHT) +
        LYRICS_FONT_WEIGHT_STEP / 2) / LYRICS_FONT_WEIGHT_STEP) * LYRICS_FONT_WEIGHT_STEP

private const val LEGACY_LYRIC_FONT_BASE_SCALE = 0.8f
private const val MIN_LYRIC_FONT_SCALE = 0.6666667f
private const val MAX_LYRIC_FONT_SCALE = 2f
private const val DEFAULT_LYRIC_FONT_SCALE = 1f
private const val MIN_LYRIC_FONT_WEIGHT = 100
private const val MAX_LYRIC_FONT_WEIGHT = 900
private const val DEFAULT_LYRIC_FONT_WEIGHT = 400
private const val LYRICS_FONT_WEIGHT_STEP = 100
