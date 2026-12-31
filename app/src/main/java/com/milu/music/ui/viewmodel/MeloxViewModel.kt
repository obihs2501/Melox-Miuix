package com.milu.music.ui.viewmodel

import com.milu.music.asmr.isPlayableRemoteTrack
import com.milu.music.providers.bilibili.BilibiliRef
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import com.milu.music.cloud.cloudSongId

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.milu.music.R
import com.milu.music.model.CoverShape
import com.milu.music.data.lyrics.LyricReadings
import com.milu.music.model.LyricsTranslationLanguage
import com.milu.music.model.LyricAnimationMode
import com.milu.music.data.repository.CustomBackgroundRepository
import com.milu.music.data.repository.LyricsRequest
import com.milu.music.MeloxApplication
import com.milu.music.data.playlist.addTracksToPlaylist
import com.milu.music.data.playlist.PlaylistSortConfig
import com.milu.music.data.playlist.PlaylistSaveQueue
import com.milu.music.data.playlist.removePlaylistEntries
import com.milu.music.data.playlist.reorderPlaylistEntries
import com.milu.music.data.playlist.reorderPlaylists
import com.milu.music.model.AppSettings
import com.milu.music.model.TransientAudioFocusBehavior
import com.milu.music.model.BottomBarStyle
import com.milu.music.model.DynamicColorSource
import com.milu.music.model.LocalPlaylist
import com.milu.music.model.LyricsFormatPriority
import com.milu.music.model.LyricsSourcePriority
import com.milu.music.model.MusicTrack
import com.milu.music.model.PlaybackMode
import com.milu.music.model.QueueInsertion
import com.milu.music.model.NavigationTransitionStyle
import com.milu.music.model.LyricsUiState
import com.milu.music.model.PlaybackUiState
import com.milu.music.model.PlaybackBackgroundStyle
import com.milu.music.model.DynamicFlowStyle
import com.milu.music.model.ThemeMode
import com.milu.music.model.withoutPosition
import com.milu.music.playback.PlaybackController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** Immutable screen state assembled from persisted settings. */
data class AppUiState(
    val settings: AppSettings,
    val settingsLoaded: Boolean,
)

data class PlaylistUiState(
    val playlists: List<LocalPlaylist> = emptyList(),
    val readableContentUris: Set<String> = emptySet(),
    val loaded: Boolean = false,
)

private data class LoadedSettings(
    val value: AppSettings = AppSettings(),
    val loaded: Boolean = false,
)

/** Coordinates appearance persistence, cloud playback, lyrics and playlists. */
class MeloxViewModel(application: Application) : AndroidViewModel(application) {
    private val meloxApplication = application as MeloxApplication
    private val settingsRepository = meloxApplication.settingsRepository
    private val startupSettings = viewModelScope.async(Dispatchers.IO) {
        settingsRepository.loadSettings()
    }
    private val playlistRepository = meloxApplication.playlistRepository
    private val lyricsRepository = meloxApplication.lyricsRepository
    private val playbackController = PlaybackController(application)
    private val initialSettings = runBlocking { startupSettings.await() }
    val customBackground = CustomBackgroundRepository(application)
        .observeImages(
            settingsRepository.settings.onStart { emit(initialSettings) },
            prepareBlurredImage = true,
        )
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val mutableSleepTimerSelectionSeconds = MutableStateFlow(initialSettings.sleepTimerSeconds)
    val sleepTimerSelectionSeconds: StateFlow<Int> = mutableSleepTimerSelectionSeconds
    private val loadedSettings = settingsRepository.settings
        .map { settings -> LoadedSettings(value = settings, loaded = true) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = LoadedSettings(
                value = initialSettings,
                loaded = true,
            ),
        )

    private val mutableQueueActionMessages = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    val queueActionMessages = mutableQueueActionMessages.asSharedFlow()
    private val playlists = MutableStateFlow<List<LocalPlaylist>>(emptyList())
    private val playlistsLoaded = MutableStateFlow(false)
    private val mutablePlaylistSaveFailures = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val playlistSaveFailures = mutablePlaylistSaveFailures.asSharedFlow()
    private val deletedPlaylistCoverIds = mutableSetOf<String>()
    private val playlistCoverEditMutex = Mutex()
    private val canEditPlaylists: Boolean get() = playlistsLoaded.value
    private val playlistSaveQueue = PlaylistSaveQueue(
        scope = viewModelScope,
        save = { snapshot ->
            playlistRepository.save(snapshot)
            if (deletedPlaylistCoverIds.isNotEmpty()) {
                val savedIds = snapshot.mapTo(HashSet(), LocalPlaylist::id)
                for (id in deletedPlaylistCoverIds.filterNot(savedIds::contains)) {
                    playlistRepository.deleteCustomCover(id)
                    deletedPlaylistCoverIds.remove(id)
                }
            }
        },
        onFailure = { mutablePlaylistSaveFailures.tryEmit(Unit) },
    )
    val playlistState: StateFlow<PlaylistUiState> = combine(
        playlists,
        playlistsLoaded,
    ) { playlists, loaded ->
        PlaylistUiState(
            playlists = playlists,
            loaded = loaded,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = PlaylistUiState(),
    )
    val playbackState: StateFlow<PlaybackUiState> = playbackController.state
    val sleepTimerState = playbackController.sleepTimerState
    val autoExtendSleepTimer = playbackController.autoExtendSleepTimer
    val playbackPauseFade = playbackController.playbackPauseFade
    val currentTrackId: StateFlow<Long?> = playbackState
        .map { state -> state.currentItem?.trackId }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = playbackState.value.currentItem?.trackId,
        )
    val hasCurrentItem: StateFlow<Boolean> = playbackState
        .map { state -> state.currentItem != null }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = playbackState.value.currentItem != null,
        )
    val compactPlaybackState: StateFlow<PlaybackUiState> = playbackState
        .map { it.withoutPosition() }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = playbackState.value.withoutPosition(),
        )
    private val lyricPlaybackTarget = playbackState
        .map { it.currentItem to it.durationMs }
        .distinctUntilChanged()
    private val lyricsRequests = combine(
        lyricPlaybackTarget,
        loadedSettings,
        lyricsRepository.offsetVersion,
    ) { target, loadedSettings, _ ->
        val item = target.first ?: return@combine null
        LyricsRequest(
            mediaId = item.mediaId,
            contentUri = item.contentUri,
            fileName = null,
            folderPath = null,
            durationMs = target.second,
            sourcePriority = loadedSettings.value.lyricsSourcePriority,
            formatPriority = loadedSettings.value.lyricsFormatPriority,
        )
    }
        .distinctUntilChanged()

    private val lyricReadings = LyricReadings { meloxApplication.assets.open("readings/$it") }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val lyricsState: StateFlow<LyricsUiState> = lyricsRequests
        .resolveLyricsStates(lyricsRepository::load)
        .combine(loadedSettings.map { it.value.autoLyricsReading }.distinctUntilChanged()) { state, auto ->
            state to auto
        }
        .mapLatest { (state, auto) ->
            if (!auto || state !is LyricsUiState.Available) return@mapLatest state
            try {
                state.copy(document = lyricReadings.annotate(state.document))
            } catch (_: java.io.IOException) {
                state
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = LyricsUiState.Unavailable,
        )
    val uiState: StateFlow<AppUiState> = loadedSettings
        .map { settings -> AppUiState(settings = settings.value, settingsLoaded = settings.loaded) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = AppUiState(
                settings = loadedSettings.value.value,
                settingsLoaded = loadedSettings.value.loaded,
            ),
        )

    init {
        playbackController.setHighPrecisionOutput(initialSettings.highPrecisionOutput)
        playbackController.setPlaybackSpeed(initialSettings.playbackSpeed)
        playbackController.setAutoExtendSleepTimer(initialSettings.autoExtendSleepTimer)
        playbackController.setPlaybackPauseFade(initialSettings.playbackPauseFade)
        viewModelScope.launch {
            playlists.value = playlistRepository.load()
            playlistsLoaded.value = true
        }
    }

    fun setThemeMode(themeMode: ThemeMode) {
        viewModelScope.launch {
            settingsRepository.setThemeMode(themeMode)
        }
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDynamicColorEnabled(enabled)
        }
    }

    fun setDynamicColorSource(source: DynamicColorSource) {
        viewModelScope.launch {
            settingsRepository.setDynamicColorSource(source)
        }
    }

    fun setPlaybackBackgroundStyle(style: PlaybackBackgroundStyle) {
        viewModelScope.launch {
            settingsRepository.setPlaybackBackgroundStyle(style)
        }
    }

    fun setDynamicFlowStyle(style: DynamicFlowStyle) {
        viewModelScope.launch {
            settingsRepository.setDynamicFlowStyle(style)
        }
    }

    fun setShowSongListDuration(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowSongListDuration(enabled)
        }
    }

    fun setShowListeningDuration(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowListeningDuration(enabled)
        }
    }

    fun setShowSongListArtwork(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowSongListArtwork(enabled)
        }
    }

    fun setCircularArtwork(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setCircularArtwork(enabled)
        }
    }

    fun setCoverShape(shape: CoverShape) {
        viewModelScope.launch {
            settingsRepository.setCoverShape(shape)
        }
    }

    fun setArtworkFlipAnimation(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setArtworkFlipAnimation(enabled)
        }
    }

    fun setShowSongListFileName(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowSongListFileName(enabled)
        }
    }
    fun setLyricFontScale(scale: Float) {
        viewModelScope.launch {
            settingsRepository.setLyricFontScale(scale)
        }
    }

    fun setLyricFontWeight(weight: Int) {
        viewModelScope.launch {
            settingsRepository.setLyricFontWeight(weight)
        }
    }

    fun setLyricAnimationMode(mode: LyricAnimationMode) {
        viewModelScope.launch {
            settingsRepository.setLyricAnimationMode(mode)
        }
    }

    fun setLyricBlurEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setLyricBlurEnabled(enabled)
        }
    }

    fun setLyricAdvanceEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setLyricAdvanceEnabled(enabled) }
    }

    fun setCenterLyrics(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setCenterLyrics(enabled)
        }
    }

    fun setLeftAlignPlayerTitle(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setLeftAlignPlayerTitle(enabled)
        }
    }

    fun setHideControlsOnLyrics(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setHideControlsOnLyrics(enabled)
        }
    }

    fun setShowMiniPlayerLyrics(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setShowMiniPlayerLyrics(enabled) }
    }

    fun setShowArtworkLyrics(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setShowArtworkLyrics(enabled) }
    }

    fun setShowDesktopLyrics(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setShowDesktopLyrics(enabled) }
    }

    fun setDesktopLyricsLocked(locked: Boolean) {
        viewModelScope.launch { settingsRepository.setDesktopLyricsLocked(locked) }
    }

    fun setDesktopLyricsBackground(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDesktopLyricsBackground(enabled) }
    }

    fun setDesktopLyricsShowTranslation(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDesktopLyricsShowTranslation(enabled) }
    }

    fun setAudioCacheLimitMb(limitMb: Int) {
        viewModelScope.launch { settingsRepository.setAudioCacheLimitMb(limitMb) }
    }

    fun setAsmrSpaceEnabled(enabled: Boolean) {
        playbackController.switchSpace(enabled)
        viewModelScope.launch { settingsRepository.setAsmrSpaceEnabled(enabled) }
    }

    /** Selects the active platform and ASMR space together so both survive app restarts. */
    fun setActiveProviderSpace(wireName: String, asmrSpaceEnabled: Boolean) {
        if (uiState.value.settings.asmrSpaceEnabled != asmrSpaceEnabled) {
            playbackController.switchSpace(asmrSpaceEnabled)
        }
        viewModelScope.launch {
            settingsRepository.setActiveProviderSpace(wireName, asmrSpaceEnabled)
        }
    }

    fun setCrossPlatformSearchEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setCrossPlatformSearchEnabled(enabled) }
    }

    fun setProviderEnabled(wireName: String, enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setProviderEnabled(wireName, enabled) }
    }

    fun setKugouAutoClaimVipEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setKugouAutoClaimVipEnabled(enabled) }
    }

    fun setAsmrSubtitleOnly(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAsmrSubtitleOnly(enabled) }
    }

    fun setAutoCheckUpdate(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoCheckUpdate(enabled) }
    }

    fun refreshPlaybackLyrics(contentUri: String) {
        playbackController.refreshPlaybackLyrics(contentUri)
    }

    fun setShowLyricsTranslation(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowLyricsTranslation(enabled)
        }
    }

    fun setLyricsTranslationLanguage(language: LyricsTranslationLanguage) {
        viewModelScope.launch { settingsRepository.setLyricsTranslationLanguage(language) }
    }

    fun setAutoLyricsReading(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoLyricsReading(enabled) }
    }

    fun setShowLyricsRomanization(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowLyricsRomanization(enabled)
        }
    }

    fun setLyricsSourcePriority(priority: LyricsSourcePriority) {
        viewModelScope.launch {
            settingsRepository.setLyricsSourcePriority(priority)
        }
    }

    suspend fun setCustomBackground(uri: Uri): Boolean = settingsRepository.setCustomBackground(uri)

    suspend fun deleteCustomBackground(): Boolean = settingsRepository.deleteCustomBackground()

    fun setCustomBackgroundEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setCustomBackgroundEnabled(enabled)
        }
    }

    fun setCustomBackgroundDimPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setCustomBackgroundDimPercent(percent)
        }
    }

    fun setCustomBackgroundBlurPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setCustomBackgroundBlurPercent(percent)
        }
    }

    fun setCustomBackgroundCardBlurPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setCustomBackgroundCardBlurPercent(percent)
        }
    }

    fun setCustomBackgroundCardOpacityPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setCustomBackgroundCardOpacityPercent(percent)
        }
    }

    fun setShowMusicTagEditor(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowMusicTagEditor(enabled)
        }
    }

    fun setShowLyricoEditor(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowLyricoEditor(enabled)
        }
    }

    fun setShowLunaBeatEditor(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowLunaBeatEditor(enabled)
        }
    }

    fun setShowSaltAudioEditor(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowSaltAudioEditor(enabled)
        }
    }

    fun setShowSaltAudioAnalyzer(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowSaltAudioAnalyzer(enabled)
        }
    }

    fun setLyricsFormatPriority(priority: LyricsFormatPriority) {
        viewModelScope.launch {
            settingsRepository.setLyricsFormatPriority(priority)
        }
    }

    fun setBottomBarStyle(bottomBarStyle: BottomBarStyle) {
        viewModelScope.launch {
            settingsRepository.setBottomBarStyle(bottomBarStyle)
        }
    }

    fun setBlurEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setBlurEnabled(enabled)
        }
    }

    fun setSmallPlayerBar(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setSmallPlayerBar(enabled)
        }
    }

    fun setImmersiveMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setImmersiveMode(enabled)
        }
    }

    fun setHideStatusBar(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setHideStatusBar(enabled)
        }
    }

    fun setNavigationRailExpanded(expanded: Boolean) {
        viewModelScope.launch {
            settingsRepository.setNavigationRailExpanded(expanded)
        }
    }

    fun setPredictiveBackEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setPredictiveBackEnabled(enabled)
        }
    }

    fun setNavigationTransitionStyle(style: NavigationTransitionStyle) {
        viewModelScope.launch {
            settingsRepository.setNavigationTransitionStyle(style)
        }
    }

    fun setHapticFeedbackEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setHapticFeedbackEnabled(enabled)
        }
    }

    fun createPlaylist(
        name: String,
        initialTracks: List<MusicTrack> = emptyList(),
    ): String? {
        if (!canEditPlaylists) return null
        val normalizedName = name.trim()
        if (normalizedName.isEmpty()) return null
        val now = System.currentTimeMillis().coerceAtLeast(0L)
        val playlistId = UUID.randomUUID().toString()
        val playlist = addTracksToPlaylist(
            playlist = LocalPlaylist(
                id = playlistId,
                name = normalizedName,
                createdAtEpochMillis = now,
                updatedAtEpochMillis = now,
            ),
            tracks = initialTracks,
            nowEpochMillis = now,
            newEntryId = { UUID.randomUUID().toString() },
        )
        playlists.value = listOf(playlist) + playlists.value
        persistPlaylists()
        return playlistId
    }

    fun renamePlaylist(playlistId: String, name: String): Boolean {
        if (!canEditPlaylists) return false
        val normalizedName = name.trim()
        if (normalizedName.isEmpty()) return false
        val currentPlaylists = playlists.value
        val index = currentPlaylists.indexOfFirst { it.id == playlistId }
        if (index < 0) return false
        val current = currentPlaylists[index]
        if (current.name == normalizedName) return true
        val updated = current.copy(
            name = normalizedName,
            updatedAtEpochMillis = System.currentTimeMillis().coerceAtLeast(0L),
        )
        playlists.value = currentPlaylists.toMutableList().apply { set(index, updated) }
        persistPlaylists()
        return true
    }

    suspend fun setPlaylistCustomCover(playlistId: String, uri: Uri): Boolean = viewModelScope.async {
        playlistCoverEditMutex.withLock {
            if (!canEditPlaylists || playlists.value.none { it.id == playlistId }) return@withLock false
            if (!playlistRepository.setCustomCover(playlistId, uri)) return@withLock false
            playlists.value = playlists.value.map { playlist ->
                if (playlist.id == playlistId) {
                    playlist.copy(customCoverRevision = playlist.customCoverRevision + 1)
                } else {
                    playlist
                }
            }
            true
        }
    }.await()

    fun setPlaylistSortConfig(playlistId: String, config: PlaylistSortConfig) {
        viewModelScope.launch {
            settingsRepository.setPlaylistSortConfig(playlistId, config)
        }
    }

    fun deletePlaylist(playlistId: String): Boolean {
        if (!canEditPlaylists) return false
        val currentPlaylists = playlists.value
        val updated = currentPlaylists.filterNot { it.id == playlistId }
        if (updated.size == currentPlaylists.size) return false
        playlists.value = updated
        deletedPlaylistCoverIds.add(playlistId)
        persistPlaylists()
        setPlaylistSortConfig(playlistId, PlaylistSortConfig())
        return true
    }

    fun addTracksToPlaylist(
        playlistId: String,
        tracks: List<MusicTrack>,
    ): Boolean {
        if (!canEditPlaylists || tracks.isEmpty()) return false
        val currentPlaylists = playlists.value
        val index = currentPlaylists.indexOfFirst { it.id == playlistId }
        if (index < 0) return false
        val current = currentPlaylists[index]
        val updated = addTracksToPlaylist(
            playlist = current,
            tracks = tracks,
            nowEpochMillis = System.currentTimeMillis().coerceAtLeast(0L),
            newEntryId = { UUID.randomUUID().toString() },
        )
        if (updated === current) return true
        playlists.value = currentPlaylists.toMutableList().apply { set(index, updated) }
        persistPlaylists()
        return true
    }

    fun removePlaylistEntries(
        playlistId: String,
        entryIds: Set<String>,
    ): Boolean {
        if (!canEditPlaylists) return false
        val currentPlaylists = playlists.value
        val index = currentPlaylists.indexOfFirst { it.id == playlistId }
        if (index < 0) return false
        val current = currentPlaylists[index]
        val updated = removePlaylistEntries(
            playlist = current,
            entryIds = entryIds,
            nowEpochMillis = System.currentTimeMillis().coerceAtLeast(0L),
        )
        if (updated === current) return false
        playlists.value = currentPlaylists.toMutableList().apply { set(index, updated) }
        persistPlaylists()
        return true
    }

    fun movePlaylistEntry(
        playlistId: String,
        orderedEntryIds: List<String>,
    ): Boolean {
        if (!canEditPlaylists) return false
        val currentPlaylists = playlists.value
        val index = currentPlaylists.indexOfFirst { it.id == playlistId }
        if (index < 0) return false
        val current = currentPlaylists[index]
        val updated = reorderPlaylistEntries(
            playlist = current,
            orderedEntryIds = orderedEntryIds,
            nowEpochMillis = System.currentTimeMillis().coerceAtLeast(0L),
        ) ?: return false
        if (updated === current) return true
        playlists.value = currentPlaylists.toMutableList().apply { set(index, updated) }
        persistPlaylists()
        return true
    }

    fun movePlaylists(orderedPlaylistIds: List<String>): Boolean {
        if (!canEditPlaylists) return false
        val current = playlists.value
        val updated = reorderPlaylists(current, orderedPlaylistIds) ?: return false
        if (updated === current) return true
        playlists.value = updated
        persistPlaylists()
        return true
    }

    private fun persistPlaylists() {
        playlistSaveQueue.enqueue(playlists.value)
    }

    private fun playableCloudTracks(tracks: List<MusicTrack>): List<MusicTrack> =
        tracks.filter { it.contentUri.isPlayableRemoteTrack() }

    @Volatile private var bilibiliExpandGeneration: Int = 0
    companion object {
        private const val MAX_EXPAND_BILIBILI_VIDEOS = 12
        private const val MAX_EXPANDED_BILIBILI_QUEUE = 600
    }

    fun playTracks(
        tracks: List<MusicTrack>,
        startIndex: Int,
        startPositionMs: Long = androidx.media3.common.C.TIME_UNSET,
    ) {
        val visible = playableCloudTracks(tracks)
        if (visible.isEmpty()) return
        val hasBilibili = visible.any {
            com.milu.music.providers.bilibili.BilibiliRef.fromStableKey(it.contentUri) != null
        }
        if (!hasBilibili) {
            bilibiliExpandGeneration++
            val retainedUris = visible.mapTo(HashSet(), MusicTrack::contentUri)
            val sourceIndices = tracks.indices.filter { tracks[it].contentUri in retainedUris }
            val nextSourceIndex = sourceIndices.firstOrNull { it >= startIndex } ?: sourceIndices.first()
            playbackController.playQueue(
                tracks = visible,
                startIndex = sourceIndices.indexOf(nextSourceIndex),
                startPositionMs = startPositionMs,
            )
            return
        }
        val generation = ++bilibiliExpandGeneration
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val (expanded, expandedIndex) = expandBilibiliQueue(tracks, startIndex)
            if (generation != bilibiliExpandGeneration) return@launch
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (generation != bilibiliExpandGeneration) return@withContext
                val queue = playableCloudTracks(expanded)
                if (queue.isEmpty()) return@withContext
                val target = queue.getOrNull(expandedIndex)?.contentUri
                val idx = target?.let { u -> queue.indexOfFirst { it.contentUri == u }.takeIf { it >= 0 } } ?: 0
                playbackController.playQueue(
                    tracks = queue,
                    startIndex = idx,
                    startPositionMs = startPositionMs,
                )
            }
        }
    }

    /**
     * Expands multi-part Bilibili compilations into individual P tracks so the whole
     * collection (P1..Pn) enters the playback queue instead of only P1. De-duplicates parts
     * per video, keeps the clicked part as the start item, and bounds work per click.
     */
    private suspend fun expandBilibiliQueue(
        tracks: List<MusicTrack>,
        startIndex: Int,
    ): Pair<List<MusicTrack>, Int> {
        val partsCache = java.util.concurrent.ConcurrentHashMap<String, List<MusicTrack>>()
        val biliClient = com.milu.music.providers.playback.ProviderPlayback.provider(
            com.milu.music.providers.MusicProviderId.BILIBILI,
        )
        val distinctBvs = tracks.mapNotNull {
            com.milu.music.providers.bilibili.BilibiliRef.fromStableKey(it.contentUri)
                ?.let { ref -> ref.videoId.value to ref }
        }.distinctBy { it.first }.take(MAX_EXPAND_BILIBILI_VIDEOS).map { it.second }

        if (biliClient != null && distinctBvs.isNotEmpty()) {
            kotlinx.coroutines.coroutineScope {
                distinctBvs.map { ref ->
                    async {
                        val representative = tracks.first { it.contentUri == ref.stableKey }
                        val parts = runCatching { biliClient.parts(representative) }
                            .getOrDefault(emptyList())
                        if (parts.size > 1) {
                            partsCache[BilibiliRef(ref.videoId, 1).stableKey] = parts
                        } else {
                            partsCache.remove(BilibiliRef(ref.videoId, 1).stableKey)
                        }
                    }
                }.forEach { it.await() }
            }
        }

        val out = ArrayList<MusicTrack>()
        val seen = HashSet<String>()
        var chosenStartContentUri: String? = tracks.getOrNull(startIndex.coerceIn(0, (tracks.size - 1).coerceAtLeast(0)))?.contentUri

        for ((idx, track) in tracks.withIndex()) {
            val ref = com.milu.music.providers.bilibili.BilibiliRef.fromStableKey(track.contentUri)
            val p1Key = ref?.let { com.milu.music.providers.bilibili.BilibiliRef(it.videoId, 1).stableKey }
            val partsForVideo = p1Key?.let { partsCache[it] }
            if (ref != null && partsForVideo != null && out.size < MAX_EXPANDED_BILIBILI_QUEUE) {
                for (p in partsForVideo) {
                    if (out.size >= MAX_EXPANDED_BILIBILI_QUEUE) break
                    if (seen.add(p.contentUri)) {
                        if (idx == startIndex && ref.page == 1 && chosenStartContentUri == track.contentUri) {
                            chosenStartContentUri = partsForVideo.first().contentUri
                        }
                        out += p
                    }
                }
            } else {
                if (seen.add(track.contentUri)) {
                    out += track
                }
            }
        }
        val startIdx = chosenStartContentUri
            ?.let { uri -> out.indexOfFirst { it.contentUri == uri } }
            ?.takeIf { it >= 0 } ?: 0
        return out to startIdx
    }

    fun shuffleTracks(tracks: List<MusicTrack>) {
        val visible = playableCloudTracks(tracks)
        if (visible.isEmpty()) return
        playbackController.playQueue(
            tracks = visible,
            startIndex = visible.indices.random(),
            requestedMode = PlaybackMode.RANDOM,
        )
    }

    fun refreshTrackAfterExternalEdit(trackId: Long) {
        // Local tag editing is not available in the cloud-only player.
    }

    fun playHomeRecommendation(
        selectedTrack: MusicTrack,
        loadedRecommendations: List<MusicTrack>,
    ) {
        if (selectedTrack.contentUri.cloudSongId() == null) return
        val index = loadedRecommendations.indexOfFirst { it.contentUri == selectedTrack.contentUri }
        if (index >= 0) playTracks(loadedRecommendations, index) else playTracks(listOf(selectedTrack), 0)
    }

    fun applyStartupPlayback(allowAutoPlay: Boolean) {
        playbackController.applyStartupPlayback(allowAutoPlay)
    }

    fun playExternalAudio(uri: Uri) {
        // Local external audio import is disabled in the cloud-only player.
    }

    fun togglePlayPause() = playbackController.togglePlayPause()

    fun seekTo(positionMs: Long) = playbackController.seekTo(positionMs)

    fun previous() = playbackController.previous()

    fun next() = playbackController.next()

    fun cyclePlaybackMode() = playbackController.cyclePlaybackMode()

    fun setPlaybackSpeed(speed: Float) {
        playbackController.setPlaybackSpeed(speed)
        viewModelScope.launch { settingsRepository.setPlaybackSpeed(speed) }
    }

    val highPrecisionOutput = playbackController.highPrecisionOutput

    fun setHighPrecisionOutput(enabled: Boolean) {
        playbackController.setHighPrecisionOutput(enabled)
        viewModelScope.launch { settingsRepository.setHighPrecisionOutput(enabled) }
    }

    fun setSleepTimerSelectionSeconds(seconds: Int) {
        val value = seconds.coerceIn(0, 86_399)
        mutableSleepTimerSelectionSeconds.value = value
        viewModelScope.launch { settingsRepository.setSleepTimerSeconds(value) }
    }

    fun startSleepTimer(seconds: Int) = playbackController.startSleepTimer(seconds)

    fun cancelSleepTimer() = playbackController.cancelSleepTimer()

    fun acknowledgeSleepTimerInterruption() = playbackController.acknowledgeSleepTimerInterruption()

    fun setAutoExtendSleepTimer(enabled: Boolean) {
        playbackController.setAutoExtendSleepTimer(enabled)
        viewModelScope.launch { settingsRepository.setAutoExtendSleepTimer(enabled) }
    }

    fun setPlaybackPauseFade(enabled: Boolean) {
        playbackController.setPlaybackPauseFade(enabled)
        viewModelScope.launch { settingsRepository.setPlaybackPauseFade(enabled) }
    }

    fun setTrackTransitionMode(mode: com.milu.music.model.TrackTransitionMode) {
        viewModelScope.launch { settingsRepository.setTrackTransitionMode(mode) }
    }

    fun setCrossfadeSeconds(seconds: Int) {
        viewModelScope.launch { settingsRepository.setCrossfadeSeconds(seconds) }
    }

    fun setSmartTransitionOnRepeatOne(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setSmartTransitionOnRepeatOne(enabled) }
    }

    fun setEqualizerGain(band: Int, gain: Float) {
        viewModelScope.launch { settingsRepository.setEqualizerGain(band, gain) }
    }

    fun resetEqualizer() {
        viewModelScope.launch { settingsRepository.resetEqualizer() }
    }

    fun setReplayGainEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setReplayGainEnabled(enabled) }
    }

    fun setAudioFocusEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAudioFocusEnabled(enabled) }
    }

    fun setTransientAudioFocusBehavior(behavior: TransientAudioFocusBehavior) {
        viewModelScope.launch { settingsRepository.setTransientAudioFocusBehavior(behavior) }
    }

    fun setAutoPlayOnStart(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoPlayOnStart(enabled) }
    }

    fun setTerminateOnTaskRemoved(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setTerminateOnTaskRemoved(enabled) }
    }

    fun setShowNotificationPlaybackModeButton(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setShowNotificationPlaybackModeButton(enabled) }
    }

    fun setShowNotificationCloseButton(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setShowNotificationCloseButton(enabled) }
    }

    fun insertIntoQueue(
        tracks: List<MusicTrack>,
        position: QueueInsertion,
        onAdded: () -> Unit,
    ) {
        val visibleTracks = playableCloudTracks(tracks)
        if (visibleTracks.isEmpty()) return
        playbackController.insertTracks(visibleTracks, position) {
            mutableQueueActionMessages.tryEmit(
                if (visibleTracks.size == 1 && position == QueueInsertion.AFTER_CURRENT) {
                    R.string.music_play_next_confirmation
                } else {
                    R.string.music_add_to_queue_confirmation
                },
            )
            onAdded()
        }
    }

    /** Extends a roaming queue without the user-facing "added to queue" confirmation. */
    fun appendToQueue(tracks: List<MusicTrack>) {
        val visibleTracks = playableCloudTracks(tracks)
        if (visibleTracks.isEmpty()) return
        playbackController.insertTracks(visibleTracks, QueueInsertion.END) {}
    }

    fun jumpToQueueItem(index: Int) = playbackController.jumpTo(index)

    fun moveQueueItem(fromIndex: Int, toIndex: Int) =
        playbackController.move(fromIndex, toIndex)

    fun removeQueueItem(index: Int) = playbackController.remove(index)

    fun clearQueue() = playbackController.clear()

    override fun onCleared() {
        playbackController.release()
        super.onCleared()
    }
}
