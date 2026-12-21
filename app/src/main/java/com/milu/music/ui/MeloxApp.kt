package com.milu.music.ui

import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.toImageVector
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.os.Build
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.ui.graphics.isUnspecified
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.State
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.milu.music.model.isDuetForMedia
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.cloud.cloudSongId
import com.milu.music.cloud.toMusicTrack
import com.milu.music.ui.component.*
import com.milu.music.data.library.AlbumGroup
import com.milu.music.data.library.MusicSortConfig
import com.milu.music.data.library.MusicSortField
import com.milu.music.data.library.ArtistGroup
import com.milu.music.data.library.INTERNAL_STORAGE_ROOT
import com.milu.music.data.library.internalStorageDirectoryTrail
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import com.milu.music.model.BottomBarStyle
import com.milu.music.model.normalizeCustomBackgroundDimPercent
import com.milu.music.model.DefaultHomePage
import com.milu.music.model.DynamicColorSource
import com.milu.music.model.PlaybackBackgroundStyle
import com.milu.music.model.usesDarkPlaybackBackground
import com.milu.music.model.ScanStatus
import com.milu.music.model.MusicTrack
import com.milu.music.ui.component.animation.InteractiveHighlight
import com.milu.music.ui.component.playback.playerSheetBarAlpha
import com.milu.music.ui.component.playback.playerSheetMiniContentAlpha
import com.milu.music.ui.component.GlassMenuLayer
import com.milu.music.ui.component.LocalGlassMenus
import com.milu.music.ui.component.GlassMenuEntry
import com.milu.music.ui.component.LocalBottomSheetBlurBackdrop
import com.milu.music.ui.component.LocalRootOverlayBackdropConsumers
import com.milu.music.ui.component.captureRootOverlayBackdrop
import com.milu.music.ui.component.LocalTopBarBlurSettings
import com.milu.music.ui.component.LocalCustomPageBackground
import com.milu.music.ui.component.LocalCustomBackgroundBlurRadius
import com.milu.music.ui.component.LocalCustomBackgroundDimAlpha
import com.milu.music.ui.component.LocalPageCardBlurRadius
import com.milu.music.ui.component.pageCardBlurRadius
import com.milu.music.ui.component.LocalPageCardSurfaceAlpha
import com.milu.music.ui.component.pageCardSurfaceAlpha
import com.milu.music.ui.component.LocalRootPageWallpaperFixed
import com.milu.music.ui.component.FixedPageBackgroundHost
import com.milu.music.ui.component.trackFixedWallpaperMotion
import com.milu.music.ui.component.rememberCustomPageBackground
import com.milu.music.ui.component.customWallpaperBlurRadius
import com.milu.music.ui.component.customPageBackground
import com.milu.music.ui.component.rootPageContainerColor
import com.milu.music.ui.component.TopBarBlurSettings
import com.milu.music.ui.component.rememberBlurBackdrop
import com.milu.music.ui.component.library.LibrarySearchBar
import com.milu.music.ui.component.library.LibrarySearchButton
import com.milu.music.ui.component.library.publishLibraryBottomSearchAction
import com.milu.music.ui.component.LocalAlphabetIndexBottomPadding
import com.milu.music.ui.component.library.SelectionActionsAnimatedContent
import com.milu.music.ui.component.library.SelectionNavigationIconAnimatedContent
import com.milu.music.ui.component.library.ShufflePlayButton
import com.milu.music.ui.component.library.rememberSearchTopBarScrollBehavior
import com.milu.music.ui.component.library.AddSelectedTracksActions
import com.milu.music.ui.component.library.extractArtworkColor
import com.milu.music.ui.component.library.rememberArtworkBitmap
import com.milu.music.ui.component.library.normalizeArtworkTargetSize
import com.milu.music.model.CoverShape
import com.milu.music.model.DynamicFlowStyle
import com.milu.music.model.withTrackMetadata
import com.milu.music.ui.component.playback.rememberPlaybackArtworkTransitions
import com.milu.music.ui.component.library.handleSongListTrackClick
import com.milu.music.ui.component.playlist.PlaylistNameDialog
import com.milu.music.ui.component.playlist.PlaylistPickerOverlay
import com.milu.music.ui.component.playback.playerNavigationOffset
import com.milu.music.ui.component.playback.miniPlayerHeight
import com.milu.music.ui.component.playback.miniPlayerArtworkCornerRadius
import com.milu.music.ui.component.playback.PLAYER_FULL_ARTWORK_REQUEST_SIZE
import com.milu.music.ui.component.playback.PlayerSheetArtworkOverlay
import com.milu.music.ui.component.playback.PlayerSheetContentOverlay
import com.milu.music.ui.component.playback.PlayerSheetDragInputOverlay
import com.milu.music.ui.component.playback.PlayerSheetMiniControlsInputOverlay
import com.milu.music.ui.component.playback.sharedArtworkTargetIsOnscreen
import com.milu.music.ui.component.playback.playerSheetUsesFullPlayerStatusBar
import com.milu.music.ui.component.playback.playerSheetResidentHostTranslationY
import com.milu.music.ui.component.playback.rememberDynamicFlowBackgroundState
import com.milu.music.ui.component.playback.rememberPlaybackArtworkResource
import com.milu.music.ui.component.playback.rememberPlayerSheetTransitionState
import com.milu.music.ui.navigation.PredictiveNavDisplay
import com.milu.music.ui.navigation.ImmediateNavigationTransition
import com.milu.music.ui.screen.library.CloudSearchResultsScreen
import com.milu.music.ui.screen.library.LibraryOverviewScreen
import com.milu.music.ui.screen.library.LikedSongsHeader
import com.milu.music.ui.screen.library.rememberCloudLikedSongsState
import com.milu.music.ui.screen.library.rememberCloudRecentSongsState
import com.milu.music.ui.navigation.secondaryPageEnterMotion
import com.milu.music.ui.screen.library.MusicListScreen
import com.milu.music.ui.screen.discover.DiscoverScreen
import com.milu.music.ui.screen.discover.rememberDiscoverPlaylistsState
import com.milu.music.ui.screen.home.HomeAccountChip
import com.milu.music.ui.screen.home.HomeScreen
import com.milu.music.ui.screen.home.homeGreetingRes
import com.milu.music.ui.screen.home.rememberCloudHomeAccountKey
import com.milu.music.ui.screen.home.rememberCloudHomeAccountNickname
import com.milu.music.ui.screen.home.rememberCloudHomeRecommendations
import com.milu.music.ui.screen.playlist.rememberCloudPlaylists
import com.milu.music.ui.screen.playlist.CloudPlaylistsMessageCard
import com.milu.music.ui.screen.playlist.CloudPlaylistsLoadingCard
import com.milu.music.ui.screen.playback.FullPlayerHost
import com.milu.music.ui.screen.playback.MiniPlayerHost
import com.milu.music.ui.screen.playback.PlaybackArtworkPrefetchEffect
import com.milu.music.ui.screen.playback.QueueSheetHost
import com.milu.music.ui.screen.playback.playerLayout
import com.milu.music.ui.screen.playback.playerHidesSystemNavigation
import com.milu.music.ui.screen.playback.rememberImmersiveArtworkBackdrops
import com.milu.music.ui.screen.playlist.PlaylistDetailScreen
import com.milu.music.ui.screen.playlist.CloudPlaylistDetailScreen
import com.milu.music.ui.screen.playlist.CloudAlbumDetailScreen
import com.milu.music.ui.screen.playlist.CloudArtistDetailScreen
import com.milu.music.ui.screen.playlist.CloudNavigator
import com.milu.music.ui.screen.playlist.LocalCloudNavigator
import com.milu.music.data.playlist.cloudPlaylistIdOrNull
import com.milu.music.cloud.cloudTrackOrNull
import com.milu.music.ui.screen.settings.SettingsScreen
import com.milu.music.ui.screen.settings.ListeningStatisticsScreen
import com.milu.music.ui.screen.settings.AboutScreen
import com.milu.music.ui.screen.settings.CloudAccountScreen
import com.milu.music.ui.screen.settings.LxSourcesScreen
import com.milu.music.ui.screen.settings.CloudPhoneScreen
import com.milu.music.ui.screen.settings.CloudQrScreen
import com.milu.music.ui.screen.settings.CloudWebScreen
import com.milu.music.ui.screen.settings.WebBackState
import com.milu.music.ui.screen.settings.PlaybackBehaviorScreen
import com.milu.music.ui.screen.settings.AudioOutputScreen
import com.milu.music.ui.screen.playback.EqualizerScreen
import com.milu.music.ui.screen.settings.SponsorScreen
import com.milu.music.ui.screen.settings.ThemeSettingsScreen
import com.milu.music.ui.screen.settings.MainBackgroundScreen
import com.milu.music.ui.screen.settings.LyricsSettingsScreen
import com.milu.music.ui.screen.settings.LyricsInterfaceSettingsScreen
import com.milu.music.ui.viewmodel.MeloxViewModel
import com.milu.music.ui.viewmodel.AppUiState
import com.milu.music.ui.theme.MeloxTheme
import com.milu.music.ui.theme.rememberPlaybackContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.milu.music.ui.theme.isInDarkTheme
import com.milu.music.ui.component.library.LocalSongListArtworkVisible
import com.milu.music.ui.component.library.LocalTrackMutationActions
import com.milu.music.ui.component.library.TrackMutationActions
import com.milu.music.ui.component.library.rememberTrackSourceDeletionHandler
import com.milu.music.ui.component.library.LocalSongListFileNameVisible
import com.milu.music.ui.component.library.LocalSongListDurationVisible
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.IconButton
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import androidx.compose.runtime.snapshots.Snapshot
import top.yukonga.miuix.kmp.nav.core.LocalNavTransitionScope
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils.Companion.MiuixPopupHost
import top.yukonga.miuix.kmp.utils.overScrollHorizontal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val LIBRARY_ALBUMS_TAB_INDEX = 0
private const val LIBRARY_ARTISTS_TAB_INDEX = 1
private const val LIBRARY_FOLDERS_TAB_INDEX = 2
private const val LIBRARY_TAB_COUNT = 3
private const val ROAM_REFILL_THRESHOLD = 3
private const val HOT_CHART_PLAYLIST_ID = 3778678L
private const val HOT_CHART_TRACK_LIMIT = 50
private const val SIMILAR_SONG_LIMIT = 30

private data class PlaylistCreateRequest(
    val tracks: List<MusicTrack>,
    val openAfterCreate: Boolean,
    val detailParentRoute: AppRoute = AppRoute.ROOT,
)

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun MeloxApp(
    viewModel: MeloxViewModel = viewModel(),
    appState: State<AppUiState> = viewModel.uiState.collectAsStateWithLifecycle(),
) {
    val uiState by appState
    val loadedCustomBackground by viewModel.customBackground.collectAsStateWithLifecycle()
    val compactPlaybackState = viewModel.compactPlaybackState.collectAsStateWithLifecycle()
    val compactPlayback by compactPlaybackState
    val currentTrackId by viewModel.currentTrackId.collectAsStateWithLifecycle()
    val hasCurrentItem by viewModel.hasCurrentItem.collectAsStateWithLifecycle()
    val internalStorageHierarchy by viewModel.internalStorageHierarchy.collectAsStateWithLifecycle()
    val hiddenTrackUris by viewModel.hiddenTrackUris.collectAsStateWithLifecycle()
    val playlistState by viewModel.playlistState.collectAsStateWithLifecycle()
    val settings = uiState.settings
    val context = LocalContext.current
    val webBack = remember { WebBackState() }
    LaunchedEffect(viewModel, context) {
        viewModel.queueActionMessages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    val resources = LocalResources.current
    LaunchedEffect(viewModel, context, resources) {
        viewModel.backupToasts.collect { toast ->
            val message = toast.count?.let { resources.getString(toast.message, it) }
                ?: resources.getString(toast.message)
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    val windowSize = adaptiveWindowSize()
    val playbackErrorText = stringResource(R.string.playback_error)
    val scanNoChangesText = stringResource(R.string.scan_no_changes)
    val hiddenFolderSaveErrorText = stringResource(R.string.hidden_folder_save_error)
    val hiddenTrackSaveErrorText = stringResource(R.string.hidden_song_save_error)
    val libraryCacheSaveErrorText = stringResource(R.string.music_cache_save_error)
    val deleteTrackSource = rememberTrackSourceDeletionHandler(viewModel::onTrackSourceDeleted)
    val playlistSaveErrorText = stringResource(R.string.playlist_save_error)
    LaunchedEffect(viewModel, playlistSaveErrorText) {
        viewModel.playlistSaveFailures.collectLatest {
            Toast.makeText(context, playlistSaveErrorText, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(viewModel, hiddenFolderSaveErrorText) {
        viewModel.hiddenFolderSaveFailures.collectLatest {
            Toast.makeText(context, hiddenFolderSaveErrorText, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(viewModel, hiddenTrackSaveErrorText) {
        viewModel.hiddenTrackSaveFailures.collectLatest {
            Toast.makeText(context, hiddenTrackSaveErrorText, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(viewModel, libraryCacheSaveErrorText) {
        viewModel.libraryCacheSaveFailures.collectLatest {
            Toast.makeText(context, libraryCacheSaveErrorText, Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(compactPlayback.errorMessage) {
        if (compactPlayback.errorMessage != null) {
            Toast.makeText(
                context,
                playbackErrorText,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    LaunchedEffect(viewModel, scanNoChangesText) {
        viewModel.scanNoChangesEvents.collectLatest {
            Toast.makeText(
                context,
                scanNoChangesText,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    LaunchedEffect(viewModel, context) {
        viewModel.scanCompletionEvents.collectLatest { songCount ->
            Toast.makeText(
                context,
                context.resources.getQuantityString(
                    R.plurals.scan_complete,
                    songCount,
                    songCount,
                ),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    val activity = remember(context) { context.findActivity() }
    val systemDark = isSystemInDarkTheme()
    val isDark = isInDarkTheme(settings.themeMode)
    val immersiveArtwork = settings.coverShape == CoverShape.IMMERSIVE
    val adaptiveFlow = !immersiveArtwork && settings.playbackBackgroundStyle == PlaybackBackgroundStyle.DYNAMIC_FLOW &&
        settings.dynamicFlowStyle == DynamicFlowStyle.ADAPTIVE
    val squarePlayerArtwork = settings.circularArtwork || settings.coverShape == CoverShape.ROUNDED_RECT
    val dynamicFlowBackgroundState = rememberDynamicFlowBackgroundState()
    // API level alone is insufficient: liquid glass also needs RuntimeShader support at runtime.
    val liquidGlassSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        isRuntimeShaderSupported()
    val density = LocalDensity.current
    val windowWidth = with(density) { windowSize.width.toDp() }
    val windowHeight = with(density) { windowSize.height.toDp() }
    val landscape = isMiuixWideLayout(windowWidth, windowHeight)
    val requestedBottomBarStyle = resolveBottomBarStyle(
        settings.bottomBarStyle,
        liquidGlassSupported,
    )
    val initialRootPage = remember {
        when (settings.defaultHomePage) {
            DefaultHomePage.HOME -> HOME_TAB_INDEX
            DefaultHomePage.SONGS -> SONGS_TAB_INDEX
            DefaultHomePage.LIBRARY -> LIBRARY_TAB_INDEX
        }
    }
    val pagerState = rememberPagerState(
        initialPage = initialRootPage,
        pageCount = { ROOT_TAB_COUNT },
    )
    var homeRecommendationGestureActive by remember { mutableStateOf(false) }
    val playerPagerState = rememberPlayerPagerState(pagerState)
    var firstVisitedPage by remember(pagerState) { mutableIntStateOf(pagerState.currentPage) }
    var lastVisitedPage by remember(pagerState) { mutableIntStateOf(pagerState.currentPage) }
    // A tab tap owns presentation until its scroll settles; swipes follow the visible page.
    val navigationPresentationPage = if (playerPagerState.isNavigating) playerPagerState.selectedPage else pagerState.currentPage
    val recommendations = rememberCloudHomeRecommendations()
    val cloudPlaylists = rememberCloudPlaylists()
    val cloudLikedSongs = rememberCloudLikedSongsState()
    val cloudRecentSongs = rememberCloudRecentSongsState()
    val discoverPlaylists = rememberDiscoverPlaylistsState()
    val cloudMusic = remember(context) {
        (context.applicationContext as MeloxApplication).cloud.music
    }
    val cloudAccountKey = rememberCloudHomeAccountKey()
    LaunchedEffect(playerPagerState.selectedPage, cloudAccountKey) {
        when (playerPagerState.selectedPage) {
            SONGS_TAB_INDEX -> discoverPlaylists.ensureLoaded()
            LIBRARY_TAB_INDEX -> {
                cloudLikedSongs.ensureLoaded()
                cloudRecentSongs.ensureLoaded()
            }
        }
    }
    val songSearchQuery = rememberTextFieldState()
    var songSearchVisible by rememberSaveable { mutableStateOf(false) }
    var songSearchFocused by remember { mutableStateOf(false) }
    val homeSearchQuery = rememberTextFieldState()
    var homeSearchVisible by rememberSaveable { mutableStateOf(false) }
    var homeSearchFocused by remember { mutableStateOf(false) }
    val librarySearchQuery = rememberTextFieldState()
    var librarySearchVisible by rememberSaveable { mutableStateOf(false) }
    var librarySearchFocused by remember { mutableStateOf(false) }
    var roamTrackUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var roamSession by remember { mutableIntStateOf(0) }
    var roamRefilledTrack by remember { mutableStateOf<String?>(null) }
    val roamCurrentUri = compactPlayback.currentItem?.contentUri
    val roamQueueSize = compactPlayback.queue.size
    val roamCurrentIndex = compactPlayback.currentIndex
    val roamActive = roamCurrentUri != null && roamCurrentUri in roamTrackUris
    LaunchedEffect(roamActive, roamSession, roamCurrentUri, roamQueueSize, roamCurrentIndex) {
        if (!roamActive || roamCurrentUri == null || roamCurrentIndex < 0) return@LaunchedEffect
        if (roamRefilledTrack == roamCurrentUri) return@LaunchedEffect
        val remaining = roamQueueSize - roamCurrentIndex - 1
        if (remaining > ROAM_REFILL_THRESHOLD) return@LaunchedEffect
        roamRefilledTrack = roamCurrentUri
        try {
            val knownUris = roamTrackUris
            val fresh = cloudMusic.songRadio()
                .map { it.toMusicTrack() }
                .filter { it.contentUri !in knownUris }
            if (fresh.isNotEmpty()) {
                viewModel.appendToQueue(fresh)
                roamTrackUris = knownUris + fresh.map { it.contentUri }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the current queue playing; the next track change retries.
        }
    }
    var showQueue by rememberSaveable { mutableStateOf(false) }
    val playerTransition = rememberPlayerSheetTransitionState()
    val playerMounted by remember(playerTransition) {
        derivedStateOf(structuralEqualityPolicy()) { playerTransition.isMounted }
    }
    val animateMiniArtwork = if (immersiveArtwork) {
        remember(playerTransition) {
            derivedStateOf(structuralEqualityPolicy()) {
                !playerTransition.isFullyExpanded || !playerTransition.targetOpen
            }
        }.value
    } else true
    val miniPlayerTop by remember(playerTransition) {
        derivedStateOf(structuralEqualityPolicy()) {
            val bounds = playerTransition.miniPlayerBounds
            bounds.top.takeUnless { bounds.isEmpty }
        }
    }
    var artworkDisplaySizePx by remember(density) {
        mutableIntStateOf(normalizeArtworkTargetSize(
            with(density) { PLAYER_FULL_ARTWORK_REQUEST_SIZE.roundToPx() },
        ))
    }
    val artworkItem = remember(compactPlayback.currentItem, uiState.tracks) {
        compactPlayback.currentItem?.let { item ->
            uiState.tracks.firstOrNull { it.id == item.trackId }?.let(item::withTrackMetadata) ?: item
        }
    }
    val keepFullPlayerPrepared = playerTransition.fullPlayerHostMounted
    var playerContentBounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val sharedPlayerArtworkEnabled = compactPlayback.currentItem != null && playerTransition.sharedArtworkEnabled
    val miniPlayerContentLayer = rememberGraphicsLayer()
    val miniPlayerHighlightScope = rememberCoroutineScope()
    val miniPlayerInteractiveHighlight = remember(miniPlayerHighlightScope) {
        InteractiveHighlight(
            miniPlayerHighlightScope,
            highlightAlpha = { playerSheetBarAlpha(playerTransition.progress) },
            spotRadius = miniPlayerHeight(BottomBarStyle.LIQUID_GLASS, smallPlayerBar = false) * 1.2f,
        )
    }
    val fullPlayerBackgroundLayer = rememberGraphicsLayer()
    val fullPlayerContentLayer = rememberGraphicsLayer()
    SideEffect {
        playerTransition.updateWindowSize(windowSize)
        playerTransition.updateSharedArtworkAvailable(!immersiveArtwork)
    }
    val frameRecordingGeneration = playerTransition.currentFrameRecordingGeneration
    var miniPlayerChrome by remember { mutableStateOf<MiniPlayerChrome?>(null) }
    var currentRoute by rememberSaveable(
        stateSaver = Saver<AppRoute, AppRoute>(save = { it }, restore = { it.restoredRoute() }),
    ) { mutableStateOf(AppRoute.ROOT) }
    var showEqualizer by rememberSaveable(currentRoute) { mutableStateOf(false) }
    var returnToPlayerFromEqualizer by rememberSaveable(currentRoute) { mutableStateOf(false) }
    var standaloneLibraryParent by rememberSaveable { mutableStateOf(AppRoute.ROOT) }
    var sidebarEntryRoute by rememberSaveable { mutableStateOf<AppRoute?>(null) }
    val bottomSearchActions = remember { mutableStateMapOf<Any, BottomSearchAction>() }
    var detailSelectionActive by remember { mutableStateOf(false) }
    var detailSelectionExitRequest by remember { mutableIntStateOf(0) }
    var selectedAlbumKey by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedArtistKey by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedFolderKey by rememberSaveable { mutableStateOf<String?>(null) }
    var internalStoragePath by rememberSaveable { mutableStateOf(INTERNAL_STORAGE_ROOT) }
    LaunchedEffect(internalStorageHierarchy, internalStoragePath, currentRoute) {
        if (currentRoute == AppRoute.INTERNAL_STORAGE) {
            internalStoragePath = internalStorageHierarchy.closestDirectoryKey(internalStoragePath)
        }
    }
    var selectedPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    var cloudPlaylistTitle by rememberSaveable { mutableStateOf("") }
    var selectedCloudAlbumId by rememberSaveable { mutableStateOf(0L) }
    var selectedCloudArtistId by rememberSaveable { mutableStateOf(0L) }
    var playlistParentRoute by rememberSaveable { mutableStateOf(AppRoute.ROOT) }
    var playlistPickerTracks by remember { mutableStateOf<List<MusicTrack>?>(null) }
    var playlistPickerOnAdded by remember { mutableStateOf<(() -> Unit)?>(null) }
    var playlistCreateRequest by remember { mutableStateOf<PlaylistCreateRequest?>(null) }
    var albumParentRoute by rememberSaveable { mutableStateOf(AppRoute.ROOT) }
    var albumParentArtistKey by rememberSaveable { mutableStateOf<String?>(null) }
    var artistParentRoute by rememberSaveable { mutableStateOf(AppRoute.ROOT) }
    var artistParentAlbumKey by rememberSaveable { mutableStateOf<String?>(null) }
    val musicSortConfig = MusicSortConfig(field = MusicSortField.TITLE, descending = false)
    val homeTitle = stringResource(R.string.navigation_home)
    val musicTitle = stringResource(R.string.navigation_music)
    val libraryTitle = stringResource(R.string.navigation_library)
    val settingsTitle = stringResource(R.string.navigation_settings)
    val closePlayer = { playerTransition.close() }
    val loginRequest = (context.applicationContext as com.milu.music.MeloxApplication).cloudLoginRequest
    val expiredId by loginRequest.collectAsStateWithLifecycle()
    val currentExpired = expiredId?.let { compactPlayback.currentItem?.contentUri == "melox://song/$it" } == true
    LaunchedEffect(expiredId, currentExpired) {
        if (!currentExpired) loginRequest.compareAndSet(expiredId, null)
    }
    com.milu.music.ui.component.OverlayDialog(
        show = currentExpired,
        title = stringResource(R.string.cloud_playback_expired),
        enableWindowDim = true,
        onDismissRequest = { loginRequest.value = null },
    ) {
        com.milu.music.ui.component.OverlayDialogActions(
            dismissText = stringResource(R.string.clear_queue_confirm_cancel),
            confirmText = stringResource(R.string.cloud_playback_login),
            onDismiss = { loginRequest.value = null },
            onConfirm = {
                loginRequest.value = null
                showQueue = false
                closePlayer()
                currentRoute = AppRoute.CLOUD
            },
        )
    }
    val playerUsesFullPlayerStatusBar by remember(playerTransition) {
        derivedStateOf(structuralEqualityPolicy()) {
            playerSheetUsesFullPlayerStatusBar(playerTransition.progress)
        }
    }
    val playerLayoutDirection = LocalLayoutDirection.current
    val stablePlayerInsets = WindowInsets.systemBarsIgnoringVisibility
        .union(WindowInsets.displayCutout).asPaddingValues()
    val systemChromePlayerLayout = playerLayout(
        windowWidth = (windowWidth - stablePlayerInsets.calculateStartPadding(playerLayoutDirection) -
            stablePlayerInsets.calculateEndPadding(playerLayoutDirection)).coerceAtLeast(0.dp),
        windowHeight = (windowHeight - stablePlayerInsets.calculateTopPadding() -
            stablePlayerInsets.calculateBottomPadding()).coerceAtLeast(0.dp),
    )
    StatusBarVisibilityEffect(
        activity = activity,
        hidden = settings.statusBarHidden,
        navigationBarHidden = playerHidesSystemNavigation(
            layout = systemChromePlayerLayout,
            fullPlayerVisible = playerMounted && playerUsesFullPlayerStatusBar,
        ),
    )
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collectLatest { page ->
            firstVisitedPage = minOf(firstVisitedPage, page)
            lastVisitedPage = maxOf(lastVisitedPage, page)
            playerPagerState.syncPage(page)
        }
    }
    LaunchedEffect(
        currentRoute,
        selectedAlbumKey,
        selectedArtistKey,
        selectedFolderKey,
        internalStoragePath,
        selectedPlaylistId,
    ) {
        detailSelectionActive = false
    }
    val glassMenus = remember { mutableStateMapOf<Any, GlassMenuEntry>() }
    val menuOwnsBack by remember {
        derivedStateOf(structuralEqualityPolicy()) { glassMenus.values.any { it.ownsBack() } }
    }
    LaunchedEffect(
        playerTransition.animationRequest,
        playerTransition.canSettle,
    ) {
        if (!playerTransition.canSettle || playerTransition.isDragging) {
            return@LaunchedEffect
        }
        withFrameNanos { }
        if (!playerTransition.canSettle || playerTransition.isDragging) {
            return@LaunchedEffect
        }
        playerTransition.animateToTarget()
    }
    LaunchedEffect(hasCurrentItem) {
        if (!hasCurrentItem && playerTransition.targetOpen) {
            closePlayer()
        }
    }
    val focusManager = LocalFocusManager.current
    val softwareKeyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(playerMounted) {
        if (playerMounted) {
            songSearchFocused = false
            focusManager.clearFocus(force = true)
            softwareKeyboardController?.hide()
        }
    }
    var previousRootPage by remember { mutableIntStateOf(playerPagerState.selectedPage) }
    LaunchedEffect(playerPagerState) {
        // A tab tap changes selection once; intermediate pages must not repeat IME work.
        snapshotFlow { playerPagerState.selectedPage }
            .distinctUntilChanged()
            .collectLatest { currentPage ->
                if (currentPage == previousRootPage) return@collectLatest
                songSearchFocused = false
                homeSearchFocused = false
                librarySearchFocused = false
                songSearchVisible = false
                homeSearchVisible = false
                librarySearchVisible = false
                songSearchQuery.setTextAndPlaceCursorAtEnd("")
                homeSearchQuery.setTextAndPlaceCursorAtEnd("")
                librarySearchQuery.setTextAndPlaceCursorAtEnd("")
                previousRootPage = currentPage
                focusManager.clearFocus(force = true)
                softwareKeyboardController?.hide()
            }
    }

    val playbackArtworkColor = if (
        settings.dynamicColorEnabled &&
            settings.dynamicColorSource == DynamicColorSource.PLAYBACK_ARTWORK
    ) {
        compactPlayback.currentItem?.let { item ->
            val artwork = rememberArtworkBitmap(
                contentUri = item.contentUri,
                dateModifiedEpochSeconds = item.dateModifiedEpochSeconds,
                fileSizeBytes = item.fileSizeBytes,
                size = 48.dp,
                foreground = true,
            )
            remember(artwork) { artwork?.extractArtworkColor() }
        }
    } else {
        null
    }

    MeloxTheme(
        settings = settings,
        playbackArtworkColor = playbackArtworkColor,
    ) {
        val immersiveBackdrops = if (immersiveArtwork) rememberImmersiveArtworkBackdrops(isDark) else null
        val playbackArtworkResource = if (!immersiveArtwork && playerTransition.fullPlayerHostMounted) {
            val blurred = settings.playbackBackgroundStyle == PlaybackBackgroundStyle.BLURRED_ARTWORK
            rememberPlaybackArtworkResource(
                contentUri = artworkItem?.contentUri.orEmpty(),
                dateModifiedEpochSeconds = artworkItem?.dateModifiedEpochSeconds ?: 0L,
                fileSizeBytes = artworkItem?.fileSizeBytes ?: 0L,
                requestSize = PLAYER_FULL_ARTWORK_REQUEST_SIZE,
                prioritizeBlurredBackground = blurred,
                classifyArtwork = adaptiveFlow,
            )
        } else null
        val prepareImmersiveArtwork = remember(immersiveBackdrops) {
            immersiveBackdrops?.let { it::prepare }
        }
        val (miniArtworkState, artworkState) = rememberPlaybackArtworkTransitions(
            item = artworkItem,
            direction = compactPlayback.trackChangeDirection,
            flipAnimationEnabled = settings.artworkFlipAnimation && !immersiveArtwork,
            fullPlayerTargetSizePx = artworkDisplaySizePx,
            fullPlayerMounted = keepFullPlayerPrepared,
            fullPlayerActive = playerMounted,
            animateMiniArtwork = animateMiniArtwork,
            prepareArtwork = prepareImmersiveArtwork,
        )
        val immersivePalette = if (immersiveBackdrops != null && playerMounted) {
            val hasTrack = compactPlayback.currentItem != null
            remember(artworkState, immersiveBackdrops, hasTrack) {
                derivedStateOf {
                    val visible = if (hasTrack) artworkState.frames.maxByOrNull { it.alpha } else null
                    visible?.takeUnless { it.isPlaceholder }?.let { immersiveBackdrops[it.value]?.palette }
                        ?: immersiveBackdrops.fallback
                }
            }.value
        } else immersiveBackdrops?.fallback
        val playerBackgroundDark = immersivePalette?.dark ?: usesDarkPlaybackBackground(
            backgroundStyle = settings.playbackBackgroundStyle,
            dynamicFlowDark = settings.dynamicFlowStyle.isDark(
                systemDark = systemDark,
                appDark = isDark,
                artworkDark = playbackArtworkResource?.artworkDark.takeIf { artworkItem != null },
            ),
            appDark = isDark,
            hasItem = artworkItem != null,
        )
        val statusBarUsesDarkMode = if (playerUsesFullPlayerStatusBar) playerBackgroundDark else isDark
        val navigationBarUsesDarkMode = if (
            playerUsesFullPlayerStatusBar &&
                (immersiveArtwork || settings.playbackBackgroundStyle == PlaybackBackgroundStyle.DYNAMIC_FLOW ||
                    compactPlayback.currentItem == null)
        ) playerBackgroundDark else isDark
        PlaybackArtworkPrefetchEffect(
            playback = compactPlaybackState,
            includeBlurredArtwork = !immersiveArtwork &&
                settings.playbackBackgroundStyle == PlaybackBackgroundStyle.BLURRED_ARTWORK,
        )

        DisposableEffect(activity, navigationBarUsesDarkMode, statusBarUsesDarkMode) {
            val componentActivity = activity as? ComponentActivity
            val statusBarStyle = SystemBarStyle.auto(
                Color.TRANSPARENT,
                Color.TRANSPARENT,
            ) { statusBarUsesDarkMode }
            val navigationBarStyle = SystemBarStyle.auto(
                Color.TRANSPARENT,
                Color.TRANSPARENT,
            ) { navigationBarUsesDarkMode }
            componentActivity?.enableEdgeToEdge(
                statusBarStyle = statusBarStyle,
                navigationBarStyle = navigationBarStyle,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                activity?.window?.isNavigationBarContrastEnforced = false
            }
            onDispose {}
        }
        val rootScope = rememberCoroutineScope()
        val homeListState = rememberLazyListState()
        val homeSearchListState = rememberLazyListState()
        val songsListState = rememberLazyListState()
        val songsSearchListState = rememberLazyListState()
        val librarySearchListState = rememberLazyListState()
        val themeSettingsListState = rememberLazyListState()
        var renderedBottomBarStyle by remember {
            mutableStateOf(settings.bottomBarStyle)
        }
        LaunchedEffect(settings.bottomBarStyle, currentRoute) {
            if (
                renderedBottomBarStyle != settings.bottomBarStyle &&
                (
                    currentRoute == AppRoute.THEME_SETTINGS ||
                        resolveBottomBarStyle(
                            renderedBottomBarStyle,
                            liquidGlassSupported,
                        ) == BottomBarStyle.NORMAL &&
                        requestedBottomBarStyle != BottomBarStyle.NORMAL ||
                        landscape &&
                            requestedBottomBarStyle == BottomBarStyle.NORMAL
                    )
            ) {
                delay(280)
            }
            renderedBottomBarStyle = settings.bottomBarStyle
        }
        val renderedSmallPlayerBar = settings.smallPlayerBar && !landscape &&
            resolveBottomBarStyle(renderedBottomBarStyle, liquidGlassSupported).supportsSmallPlayerBar
        val miniPlayerUsesNormalChrome = usesNormalMiniPlayerChrome(
            renderedBottomBarStyle = renderedBottomBarStyle,
            liquidGlassSupported = liquidGlassSupported,
        )
        val useSmallTopAppBar = landscape
        val homeScrollBehavior = rememberSearchTopBarScrollBehavior(homeSearchVisible)
        val songsScrollBehavior = rememberSearchTopBarScrollBehavior(songSearchVisible)
        val settingsScrollBehavior = MiuixScrollBehavior()
        val themeSettingsScrollBehavior = MiuixScrollBehavior()
        val openPlaylistPicker: (List<MusicTrack>) -> Unit = { tracks ->
            if ((playlistState.loaded || cloudPlaylists.signedIn) && tracks.isNotEmpty()) {
                playlistPickerOnAdded = null
                playlistPickerTracks = tracks
            }
        }
        val openPlaylistPickerForSelection: (List<MusicTrack>, () -> Unit) -> Unit =
            { tracks, onAdded ->
                if ((playlistState.loaded || cloudPlaylists.signedIn) && tracks.isNotEmpty()) {
                    playlistPickerOnAdded = onAdded
                    playlistPickerTracks = tracks
                }
            }
        val openPlaylist: (String, AppRoute) -> Unit = { playlistId, parentRoute ->
            selectedPlaylistId = playlistId
            playlistParentRoute = parentRoute
            currentRoute = AppRoute.PLAYLIST_DETAIL
        }
        fun openCloudPlaylist(playlist: com.milu.cloud.api.CloudPlaylist, parent: AppRoute) {
            cloudPlaylistTitle = playlist.title
            openPlaylist(com.milu.music.data.playlist.cloudPlaylistKey(playlist.id), parent)
        }
        val openCloudAlbum: (Long) -> Unit = { albumId ->
            if (albumId > 0L) {
                selectedCloudAlbumId = albumId
                currentRoute = AppRoute.CLOUD_ALBUM_DETAIL
                if (playerTransition.targetOpen) closePlayer()
            }
        }
        val openCloudArtist: (Long) -> Unit = { artistId ->
            if (artistId > 0L) {
                selectedCloudArtistId = artistId
                currentRoute = AppRoute.CLOUD_ARTIST_DETAIL
                if (playerTransition.targetOpen) closePlayer()
            }
        }
        val returnToArtistParentAlbum: (String?) -> Unit = { targetAlbumKey ->
            artistParentAlbumKey?.let { parentAlbumKey ->
                selectedAlbumKey = targetAlbumKey ?: parentAlbumKey
                artistParentRoute = AppRoute.ROOT
                artistParentAlbumKey = null
                currentRoute = AppRoute.ALBUM_DETAIL
            }
        }
        val returnToAlbumParentArtist: (String?) -> Unit = { targetArtistKey ->
            albumParentArtistKey?.let { parentArtistKey ->
                selectedArtistKey = targetArtistKey ?: parentArtistKey
                albumParentRoute = AppRoute.ROOT
                albumParentArtistKey = null
                currentRoute = AppRoute.ARTIST_DETAIL
            }
        }
        val openAlbumFromArtist: (AlbumGroup) -> Unit = { album ->
            if (
                artistParentRoute == AppRoute.ALBUM_DETAIL &&
                    artistParentAlbumKey != null
            ) {
                returnToArtistParentAlbum(album.key)
            } else {
                selectedAlbumKey = album.key
                albumParentRoute = AppRoute.ARTIST_DETAIL
                albumParentArtistKey = selectedArtistKey
                currentRoute = AppRoute.ALBUM_DETAIL
            }
        }
        val openTrackAlbum: (MusicTrack) -> Unit = { track ->
            if (currentRoute !in listOf(
                    AppRoute.ALBUMS, AppRoute.ARTISTS, AppRoute.FOLDERS,
                    AppRoute.ALBUM_DETAIL, AppRoute.ARTIST_DETAIL,
                    AppRoute.FOLDER_DETAIL, AppRoute.INTERNAL_STORAGE,
                )
            ) {
                standaloneLibraryParent = currentRoute.takeIf { it == AppRoute.PLAYLIST_DETAIL } ?: AppRoute.ROOT
            }
            uiState.albums.firstOrNull { album ->
                album.tracks.any { it.id == track.id }
            }?.let { album ->
                when {
                    currentRoute == AppRoute.ARTIST_DETAIL -> openAlbumFromArtist(album)
                    currentRoute == AppRoute.ALBUM_DETAIL && selectedAlbumKey == album.key -> Unit
                    else -> {
                        selectedAlbumKey = album.key
                        albumParentRoute = AppRoute.ROOT
                        albumParentArtistKey = null
                        currentRoute = AppRoute.ALBUM_DETAIL
                    }
                }
                if (playerTransition.targetOpen) closePlayer()
            }
        }
        val openTrackArtist: (ArtistGroup) -> Unit = { artist ->
            if (currentRoute !in listOf(
                    AppRoute.ALBUMS, AppRoute.ARTISTS, AppRoute.FOLDERS,
                    AppRoute.ALBUM_DETAIL, AppRoute.ARTIST_DETAIL,
                    AppRoute.FOLDER_DETAIL, AppRoute.INTERNAL_STORAGE,
                )
            ) {
                standaloneLibraryParent = currentRoute.takeIf { it == AppRoute.PLAYLIST_DETAIL } ?: AppRoute.ROOT
            }
            if (
                currentRoute == AppRoute.ALBUM_DETAIL &&
                    albumParentRoute == AppRoute.ARTIST_DETAIL &&
                    albumParentArtistKey != null
            ) {
                returnToAlbumParentArtist(artist.key)
            } else {
                if (currentRoute != AppRoute.ARTIST_DETAIL || selectedArtistKey != artist.key) {
                    if (currentRoute == AppRoute.ALBUM_DETAIL) {
                        artistParentRoute = AppRoute.ALBUM_DETAIL
                        artistParentAlbumKey = selectedAlbumKey
                    } else {
                        artistParentRoute = AppRoute.ROOT
                        artistParentAlbumKey = null
                        albumParentRoute = AppRoute.ROOT
                        albumParentArtistKey = null
                    }
                }
                selectedArtistKey = artist.key
                currentRoute = AppRoute.ARTIST_DETAIL
            }
            if (playerTransition.targetOpen) closePlayer()
        }
        val openCurrentPlayer: () -> Unit = {
            playerTransition.open(
                requireFreshMiniFrame = miniPlayerChrome?.let { chrome ->
                    chrome.liquidGlassActive && chrome.backdrop != null
                } == true,
            )
        }
        val onSongListTrackClick: (List<MusicTrack>, Int) -> Unit = { tracks, index ->
            tracks.getOrNull(index)?.let { track ->
                handleSongListTrackClick(
                    selectedTrack = track,
                    currentTrackContentUri = viewModel.playbackState.value.currentItem?.contentUri,
                    onOpenPlayer = openCurrentPlayer,
                    onPlayTrack = { viewModel.playTracks(tracks, index) },
                )
            }
        }
        val startRoam: (List<MusicTrack>) -> Unit = { tracks ->
            if (tracks.isNotEmpty()) {
                roamTrackUris = tracks.mapTo(HashSet()) { it.contentUri }
                roamRefilledTrack = null
                roamSession++
                viewModel.playTracks(tracks, 0)
            }
        }
        var hotChartLoading by remember { mutableStateOf(false) }
        val playHotChart: () -> Unit = {
            if (!hotChartLoading) {
                hotChartLoading = true
                rootScope.launch {
                    try {
                        val tracks = cloudMusic
                            .playlist(HOT_CHART_PLAYLIST_ID, 0, HOT_CHART_TRACK_LIMIT)
                            .items
                            .map { it.toMusicTrack() }
                        if (tracks.isNotEmpty()) {
                            viewModel.playTracks(tracks, 0)
                        } else {
                            Toast.makeText(
                                context,
                                R.string.cloud_home_charts_empty,
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        Toast.makeText(
                            context,
                            R.string.cloud_home_charts_failed,
                            Toast.LENGTH_SHORT,
                        ).show()
                    } finally {
                        hotChartLoading = false
                    }
                }
            }
        }
        var heartLoading by remember { mutableStateOf(false) }
        var similarLoading by remember { mutableStateOf(false) }
        val cloudSeedSongId: () -> Long? = {
            compactPlayback.currentItem?.contentUri?.cloudSongId()
                ?: cloudLikedSongs.tracks.firstOrNull()?.contentUri?.cloudSongId()
        }
        val showCloudActionToast: (Int) -> Unit = { messageRes ->
            Toast.makeText(context, messageRes, Toast.LENGTH_SHORT).show()
        }
        val playHeartMode: () -> Unit = {
            if (!heartLoading) {
                val signedInNow = cloudAccountKey.accountId != null
                val likedPlaylistId = cloudLikedSongs.likedPlaylistId
                    ?: cloudPlaylists.playlists.firstOrNull { it.liked }?.id
                val seed = cloudSeedSongId()
                when {
                    !signedInNow || likedPlaylistId == null ->
                        showCloudActionToast(R.string.cloud_home_action_login_required)

                    seed == null -> showCloudActionToast(R.string.cloud_home_action_no_seed)

                    else -> {
                        heartLoading = true
                        rootScope.launch {
                            try {
                                val tracks = cloudMusic
                                    .intelligenceSongs(seed, likedPlaylistId)
                                    .map { it.toMusicTrack() }
                                if (tracks.isNotEmpty()) {
                                    viewModel.playTracks(tracks, 0)
                                } else {
                                    showCloudActionToast(R.string.cloud_home_action_empty)
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                showCloudActionToast(R.string.cloud_home_action_heart_failed)
                            } finally {
                                heartLoading = false
                            }
                        }
                    }
                }
            }
        }
        val playSimilarSongs: () -> Unit = {
            if (!similarLoading) {
                val seed = cloudSeedSongId()
                if (seed == null) {
                    showCloudActionToast(R.string.cloud_home_action_no_seed)
                } else {
                    similarLoading = true
                    rootScope.launch {
                        try {
                            val tracks = cloudMusic
                                .similarSongs(seed, SIMILAR_SONG_LIMIT)
                                .map { it.toMusicTrack() }
                            if (tracks.isNotEmpty()) {
                                viewModel.playTracks(tracks, 0)
                            } else {
                                showCloudActionToast(R.string.cloud_home_action_empty)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            showCloudActionToast(R.string.cloud_home_action_similar_failed)
                        } finally {
                            similarLoading = false
                        }
                    }
                }
            }
        }
        val sidebarRoutes = listOf(AppRoute.PLAYLISTS)
        val libraryContent: @Composable (PaddingValues, AppRoute, () -> Unit) -> Unit =
            { outerPadding, parent, onBack ->
                val root = parent == AppRoute.ROOT
                val list = rememberLazyListState()
                val behavior = rememberSearchTopBarScrollBehavior(root && librarySearchVisible)
                PlayerPage(
                    title = if (root) libraryTitle else stringResource(R.string.cloud_home_my_playlists_title),
                    navigationIcon = {
                        if (!root) IconButton(onClick = onBack) {
                            Icon(com.milu.music.ui.component.navigationBackIcon(), stringResource(R.string.back))
                        }
                    },
                    outerPadding = outerPadding,
                    scrollBehavior = behavior,
                    useSmallTopAppBar = useSmallTopAppBar,
                    isRootPage = root,
                    actions = {
                        if (root) {
                            val toggleSearch = {
                                librarySearchVisible = !librarySearchVisible
                                librarySearchFocused = librarySearchVisible
                            }
                            val searchInBottomBar = publishLibraryBottomSearchAction(
                                visible = librarySearchVisible,
                                bottomActionActive = navigationPresentationPage == LIBRARY_TAB_INDEX,
                                onClick = toggleSearch,
                            )
                            if (!searchInBottomBar) {
                                LibrarySearchButton(visible = librarySearchVisible, onClick = toggleSearch)
                            }
                        }
                    },
                    bottomContent = {
                        if (root) {
                            LibrarySearchBar(
                                visible = librarySearchVisible,
                                focused = librarySearchFocused,
                                backEnabled = pagerState.currentPage == LIBRARY_TAB_INDEX,
                                queryState = librarySearchQuery,
                                label = stringResource(R.string.search_hint),
                                onFocusedChange = { librarySearchFocused = it },
                                onVisibleChange = { visible ->
                                    librarySearchVisible = visible
                                    if (!visible) librarySearchFocused = false
                                },
                            )
                        }
                    },
                ) { padding, scroll ->
                    val librarySearchDraft = LocalGlassSearchQuery.current
                    if (root && librarySearchDraft != null) {
                        CloudSearchResultsScreen(
                            query = librarySearchDraft,
                            onQueryChange = { librarySearchQuery.setTextAndPlaceCursorAtEnd(it) },
                            contentPadding = padding,
                            scrollBehavior = scroll,
                            listState = librarySearchListState,
                            currentTrackId = currentTrackId,
                            currentTrackContentUri = compactPlayback.currentItem?.contentUri,
                            onTrackClick = onSongListTrackClick,
                            onAddToQueue = viewModel::insertIntoQueue,
                            onAddToPlaylist = { track -> openPlaylistPicker(listOf(track)) },
                            onCloudPlaylistClick = { openCloudPlaylist(it, parent) },
                        )
                    } else {
                        LibraryOverviewScreen(
                            state = cloudPlaylists,
                            listState = list,
                            scrollBehavior = scroll,
                            onOpenAccount = { currentRoute = AppRoute.CLOUD },
                            onCloudPlaylistClick = { openCloudPlaylist(it, parent) },
                            contentPadding = padding,
                            showOverview = root,
                            likedSongsState = cloudLikedSongs,
                            recentSongsState = cloudRecentSongs,
                            currentTrackId = currentTrackId,
                            currentTrackContentUri = compactPlayback.currentItem?.contentUri,
                            onTrackClick = onSongListTrackClick,
                            onShuffleTracks = viewModel::shuffleTracks,
                            onAddToQueue = viewModel::insertIntoQueue,
                            onAddToPlaylist = { track -> openPlaylistPicker(listOf(track)) },
                        )
                    }
                }
            }
        val content: @Composable (PaddingValues) -> Unit =
            { outerPadding ->
            FixedPageBackgroundHost(
                modifier = Modifier.fillMaxSize(),
                refreshSignal = {
                    pagerState.currentPage + pagerState.currentPageOffsetFraction
                },
            ) {
            // Each page owns its top bar so the title moves with the Pager, like the Miuix demo.
            val rootPageNestedScroll = if (requestedBottomBarStyle == BottomBarStyle.GLASS && !landscape) {
                // Let the root scrollable settle edge drags handed off by its preview rows.
                remember { object : NestedScrollConnection { } }
            } else {
                PagerDefaults.pageNestedScrollConnection(pagerState, Orientation.Horizontal)
            }
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxSize()
                    .overScrollHorizontal()
                    .trackFixedWallpaperMotion(),
                userScrollEnabled = !(landscape && requestedBottomBarStyle == BottomBarStyle.GLASS) && rootPagerUserScrollEnabled(
                    selectedPage = playerPagerState.selectedPage,
                    homeRecommendationGestureActive = homeRecommendationGestureActive,
                ),
                verticalAlignment = Alignment.Top,
                beyondViewportPageCount = maxOf(
                    1, pagerState.currentPage - firstVisitedPage, lastVisitedPage - pagerState.currentPage,
                    kotlin.math.abs(playerPagerState.selectedPage - pagerState.currentPage),
                ),
                flingBehavior = PagerDefaults.flingBehavior(
                    state = pagerState,
                    snapAnimationSpec = PlayerPagerNavigationSpringSpec,
                ),
                pageNestedScrollConnection = rootPageNestedScroll,
                overscrollEffect = null,
                key = { it },
            ) { page ->
                Box(rememberRootPageConstraints(pagerState, page), propagateMinConstraints = true) {
                CompositionLocalProvider(LocalRootPageWallpaperFixed provides true) {
                when (page) {
                    HOME_TAB_INDEX -> PlayerPage(
                        title = if (useSmallTopAppBar) homeTitle else stringResource(homeGreetingRes()),
                        outerPadding = outerPadding,
                        scrollBehavior = homeScrollBehavior,
                        useSmallTopAppBar = useSmallTopAppBar,
                        actions = {
                            HomeAccountChip(
                                nickname = rememberCloudHomeAccountNickname(),
                                onClick = { currentRoute = AppRoute.CLOUD },
                            )
                            IconButton(onClick = {
                                homeSearchVisible = true
                                homeSearchFocused = true
                            }) {
                                Icon(
                                    imageVector = MiuixIcons.Symbol.Search.toImageVector(),
                                    contentDescription = stringResource(R.string.cloud_search_home_hint),
                                    modifier = Modifier.topBarIconSize(),
                                )
                            }
                        },
                        bottomContent = {
                            LibrarySearchBar(
                                visible = homeSearchVisible,
                                focused = homeSearchFocused,
                                backEnabled = pagerState.currentPage == HOME_TAB_INDEX,
                                queryState = homeSearchQuery,
                                label = stringResource(R.string.cloud_search_home_hint),
                                onFocusedChange = { homeSearchFocused = it },
                                onVisibleChange = { visible ->
                                    homeSearchVisible = visible
                                    if (!visible) {
                                        homeSearchFocused = false
                                    }
                                },
                            )
                        },
                    ) { contentPadding, scrollBehavior ->
                        val homeSearchDraft = LocalGlassSearchQuery.current
                        if (homeSearchDraft != null) {
                            CloudSearchResultsScreen(
                                query = homeSearchDraft,
                                onQueryChange = { homeSearchQuery.setTextAndPlaceCursorAtEnd(it) },
                                contentPadding = contentPadding,
                                scrollBehavior = scrollBehavior,
                                listState = homeSearchListState,
                                currentTrackId = currentTrackId,
                                currentTrackContentUri = compactPlayback.currentItem?.contentUri,
                                onTrackClick = onSongListTrackClick,
                                onAddToQueue = viewModel::insertIntoQueue,
                                onAddToPlaylist = { track -> openPlaylistPicker(listOf(track)) },
                                onCloudPlaylistClick = { openCloudPlaylist(it, AppRoute.ROOT) },
                            )
                        } else {
                            HomeScreen(
                                onCloudPlaylistClick = { openCloudPlaylist(it, AppRoute.ROOT) },
                                cloudRecommendationController = recommendations,
                                myCloudPlaylistsState = cloudPlaylists,
                                onOpenAccount = { currentRoute = AppRoute.CLOUD },
                                blurEnabled = settings.blurEnabled,
                                onOpenPlaylists = {
                                    sidebarEntryRoute = null
                                    currentRoute = AppRoute.PLAYLISTS
                                },
                                onRecommendationClick = { track, recommendations ->
                                    handleSongListTrackClick(
                                        selectedTrack = track,
                                        currentTrackContentUri =
                                            viewModel.playbackState.value.currentItem?.contentUri,
                                        onOpenPlayer = openCurrentPlayer,
                                        onPlayTrack = {
                                            viewModel.playHomeRecommendation(track, recommendations)
                                        },
                                    )
                                },
                                onRecommendationGestureActiveChanged = { active ->
                                    homeRecommendationGestureActive = active
                                },
                                scrollBehavior = scrollBehavior,
                                listState = homeListState,
                                landscape = windowWidth > windowHeight,
                                contentPadding = contentPadding,
                                onSearchClick = {
                                    homeSearchVisible = true
                                    homeSearchFocused = true
                                },
                                roamActive = roamActive,
                                onRoamStart = startRoam,
                                onPlayQueue = { tracks ->
                                    if (tracks.isNotEmpty()) {
                                        viewModel.playTracks(tracks, 0)
                                    }
                                },
                                onPlayHotChart = playHotChart,
                                hotChartLoading = hotChartLoading,
                                onPlayHeartMode = playHeartMode,
                                heartLoading = heartLoading,
                                onPlaySimilar = playSimilarSongs,
                                similarLoading = similarLoading,
                                onPlayCloudTracks = { tracks, index ->
                                    if (tracks.isNotEmpty()) {
                                        viewModel.playTracks(tracks, index)
                                    }
                                },
                            )
                        }
                    }

                    SONGS_TAB_INDEX -> PlayerPage(
                        title = musicTitle,
                        outerPadding = outerPadding,
                        scrollBehavior = songsScrollBehavior,
                        useSmallTopAppBar = useSmallTopAppBar,
                        actions = {
                            val toggleSearch = {
                                songSearchVisible = !songSearchVisible
                                songSearchFocused = songSearchVisible
                            }
                            val searchInBottomBar = publishLibraryBottomSearchAction(
                                visible = songSearchVisible,
                                bottomActionActive = navigationPresentationPage == SONGS_TAB_INDEX,
                                onClick = toggleSearch,
                            )
                            if (!searchInBottomBar) {
                                LibrarySearchButton(visible = songSearchVisible, onClick = toggleSearch)
                            }
                        },
                        bottomContent = {
                            LibrarySearchBar(
                                visible = songSearchVisible,
                                focused = songSearchFocused,
                                backEnabled = pagerState.currentPage == SONGS_TAB_INDEX,
                                queryState = songSearchQuery,
                                label = stringResource(R.string.search_hint),
                                onFocusedChange = { songSearchFocused = it },
                                onVisibleChange = { visible ->
                                    songSearchVisible = visible
                                    if (!visible) {
                                        songSearchFocused = false
                                    }
                                },
                            )
                        },
                    ) { contentPadding, scrollBehavior ->
                        val discoverSearchDraft = LocalGlassSearchQuery.current
                        if (discoverSearchDraft != null) {
                            CloudSearchResultsScreen(
                                query = discoverSearchDraft,
                                onQueryChange = { songSearchQuery.setTextAndPlaceCursorAtEnd(it) },
                                contentPadding = contentPadding,
                                scrollBehavior = scrollBehavior,
                                listState = songsSearchListState,
                                currentTrackId = currentTrackId,
                                currentTrackContentUri = compactPlayback.currentItem?.contentUri,
                                onTrackClick = onSongListTrackClick,
                                onAddToQueue = viewModel::insertIntoQueue,
                                onAddToPlaylist = { track -> openPlaylistPicker(listOf(track)) },
                                onCloudPlaylistClick = { openCloudPlaylist(it, AppRoute.ROOT) },
                            )
                        } else {
                            DiscoverScreen(
                                state = discoverPlaylists,
                                listState = songsListState,
                                scrollBehavior = scrollBehavior,
                                onCloudPlaylistClick = { openCloudPlaylist(it, AppRoute.ROOT) },
                                contentPadding = contentPadding,
                            )
                        }
                    }

                    LIBRARY_TAB_INDEX -> libraryContent(outerPadding, AppRoute.ROOT, {})

                    SETTINGS_TAB_INDEX -> PlayerPage(
                        title = settingsTitle,
                        outerPadding = outerPadding,
                        scrollBehavior = settingsScrollBehavior,
                        useSmallTopAppBar = useSmallTopAppBar,
                    ) { contentPadding, scrollBehavior ->
                        SettingsScreen(
                            onOpenThemeSettings = {
                                themeSettingsListState.requestScrollToItem(0)
                                themeSettingsScrollBehavior.state.heightOffset = 0f
                                themeSettingsScrollBehavior.state.contentOffset = 0f
                                currentRoute = AppRoute.THEME_SETTINGS
                            },
                            onOpenLyricsSettings = {
                                currentRoute = AppRoute.LYRICS_SETTINGS
                            },
                            onOpenCloud = { currentRoute = AppRoute.CLOUD },
                            onOpenLxSources = { currentRoute = AppRoute.LX_SOURCES },
                            onOpenAbout = { currentRoute = AppRoute.ABOUT },
                            onOpenPlaybackBehavior = { currentRoute = AppRoute.PLAYBACK_BEHAVIOR },
                            onOpenAudioOutput = { currentRoute = AppRoute.AUDIO_OUTPUT },
                            onOpenListeningStatistics = {
                                currentRoute = AppRoute.LISTENING_STATISTICS
                            },
                            scrollBehavior = scrollBehavior,
                            contentPadding = contentPadding,
                        )
                    }

                    else -> Unit
                }
                }
                }
            }
            }
        }

        val currentRouteContentKey = when (currentRoute) {
            AppRoute.ALBUM_DETAIL -> selectedAlbumKey
            AppRoute.ARTIST_DETAIL -> selectedArtistKey
            AppRoute.FOLDER_DETAIL -> selectedFolderKey
            AppRoute.INTERNAL_STORAGE -> INTERNAL_STORAGE_ROOT
            AppRoute.PLAYLIST_DETAIL -> selectedPlaylistId
            AppRoute.CLOUD_ALBUM_DETAIL -> selectedCloudAlbumId.takeIf { it > 0L }?.toString()
            AppRoute.CLOUD_ARTIST_DETAIL -> selectedCloudArtistId.takeIf { it > 0L }?.toString()
            else -> null
        }
        val baseNavBackStack = remember(
            currentRoute,
            currentRouteContentKey,
            albumParentRoute,
            albumParentArtistKey,
            artistParentRoute,
            artistParentAlbumKey,
            playlistParentRoute,
            selectedPlaylistId,
            standaloneLibraryParent,
        ) {
            val root = AppNavDestination(AppRoute.ROOT, depth = 0)
            val playlistStack = buildList {
                add(root)
                if (playlistParentRoute == AppRoute.PLAYLISTS) {
                    add(AppNavDestination(AppRoute.PLAYLISTS, depth = size))
                }
                add(AppNavDestination(AppRoute.PLAYLIST_DETAIL, selectedPlaylistId, depth = size))
            }
            val libraryParentStack = when (standaloneLibraryParent) {
                AppRoute.ROOT -> listOf(root)
                AppRoute.PLAYLIST_DETAIL -> playlistStack
                else -> listOf(root, AppNavDestination(standaloneLibraryParent, depth = 1))
            }
            when {
                currentRoute == AppRoute.ROOT -> listOf(root)
                currentRoute == AppRoute.INTERNAL_STORAGE -> buildList {
                    addAll(libraryParentStack)
                    add(AppNavDestination(AppRoute.INTERNAL_STORAGE, contentKey = INTERNAL_STORAGE_ROOT, depth = size))
                }
                currentRoute == AppRoute.ALBUM_DETAIL &&
                    albumParentRoute == AppRoute.ARTIST_DETAIL &&
                    albumParentArtistKey != null -> buildList {
                    addAll(libraryParentStack)
                    add(
                        AppNavDestination(
                            route = AppRoute.ARTIST_DETAIL,
                            contentKey = albumParentArtistKey,
                            depth = size,
                        ),
                    )
                    add(
                        AppNavDestination(
                            route = AppRoute.ALBUM_DETAIL,
                            contentKey = selectedAlbumKey,
                            depth = size,
                        ),
                    )
                }
                currentRoute == AppRoute.ARTIST_DETAIL &&
                    artistParentRoute == AppRoute.ALBUM_DETAIL &&
                    artistParentAlbumKey != null -> buildList {
                    addAll(libraryParentStack)
                    if (
                        albumParentRoute == AppRoute.ARTIST_DETAIL &&
                            albumParentArtistKey != null
                    ) {
                        add(
                            AppNavDestination(
                                route = AppRoute.ARTIST_DETAIL,
                                contentKey = albumParentArtistKey,
                                depth = size,
                            ),
                        )
                    }
                    add(
                        AppNavDestination(
                            route = AppRoute.ALBUM_DETAIL,
                            contentKey = artistParentAlbumKey,
                            depth = size,
                        ),
                    )
                    add(
                        AppNavDestination(
                            route = AppRoute.ARTIST_DETAIL,
                            contentKey = selectedArtistKey,
                            depth = size,
                        ),
                    )
                }
                currentRoute == AppRoute.BLOCKED_FOLDERS ||
                    currentRoute == AppRoute.HIDDEN_SONGS -> listOf(
                    root,
                    AppNavDestination(
                        route = AppRoute.SCAN_SETTINGS,
                        depth = 1,
                    ),
                    AppNavDestination(
                        route = currentRoute,
                        depth = 2,
                    ),
                )
                currentRoute == AppRoute.MAIN_BACKGROUND -> listOf(
                    root,
                    AppNavDestination(AppRoute.THEME_SETTINGS, depth = 1),
                    AppNavDestination(currentRoute, depth = 2),
                )
                currentRoute == AppRoute.LYRICS_INTERFACE -> listOf(
                    root,
                    AppNavDestination(AppRoute.LYRICS_SETTINGS, depth = 1),
                    AppNavDestination(AppRoute.LYRICS_INTERFACE, depth = 2),
                )
                currentRoute.isCloudLogin -> listOf(
                    root,
                    AppNavDestination(AppRoute.CLOUD, depth = 1),
                    AppNavDestination(currentRoute, depth = 2),
                )
                currentRoute == AppRoute.SPONSOR -> listOf(
                    root,
                    AppNavDestination(AppRoute.ABOUT, depth = 1),
                    AppNavDestination(AppRoute.SPONSOR, depth = 2),
                )
                currentRoute == AppRoute.PLAYLIST_DETAIL -> playlistStack
                currentRoute in listOf(AppRoute.ALBUM_DETAIL, AppRoute.ARTIST_DETAIL, AppRoute.FOLDER_DETAIL) &&
                    standaloneLibraryParent != AppRoute.ROOT -> libraryParentStack + AppNavDestination(
                    route = currentRoute,
                    contentKey = currentRouteContentKey,
                    depth = libraryParentStack.size,
                )
                else -> listOf(
                    root,
                    AppNavDestination(
                        route = currentRoute,
                        contentKey = currentRouteContentKey,
                        depth = 1,
                    ),
                )
            }
        }
        val desiredNavBackStack = if (showEqualizer) {
            baseNavBackStack + AppNavDestination(AppRoute.EQUALIZER, depth = baseNavBackStack.size)
        } else baseNavBackStack
        val navBackStack = rememberNavBackStack<AppNavDestination>(
            *desiredNavBackStack.toTypedArray(),
        )
        // Reconcile before composing entries so no frame renders the new route with the old stack.
        Snapshot.withMutableSnapshot {
            synchronizeAppNavBackStack(navBackStack, desiredNavBackStack)
        }
        fun popRoute() {
            if (showEqualizer) {
                showEqualizer = false
                if (navBackStack.lastOrNull()?.let { (it as? AppNavDestination)?.route } == AppRoute.EQUALIZER) {
                    navBackStack.removeAt(navBackStack.lastIndex)
                }
                if (returnToPlayerFromEqualizer) openCurrentPlayer()
                returnToPlayerFromEqualizer = false
                return
            }
            val previousRoute = currentRoute
            if (currentRoute == AppRoute.INTERNAL_STORAGE) {
                val trail = internalStorageDirectoryTrail(internalStoragePath)
                val parent = trail.getOrNull(trail.lastIndex - 1)
                if (parent == null) currentRoute = standaloneLibraryParent else internalStoragePath = parent
            } else if (
                currentRoute == AppRoute.ALBUM_DETAIL &&
                albumParentRoute == AppRoute.ARTIST_DETAIL &&
                albumParentArtistKey != null
            ) {
                returnToAlbumParentArtist(null)
            } else if (
                currentRoute == AppRoute.ARTIST_DETAIL &&
                artistParentRoute == AppRoute.ALBUM_DETAIL &&
                artistParentAlbumKey != null
            ) {
                returnToArtistParentAlbum(null)
            } else if (
                currentRoute == AppRoute.BLOCKED_FOLDERS ||
                currentRoute == AppRoute.HIDDEN_SONGS
            ) {
                currentRoute = AppRoute.SCAN_SETTINGS
            } else if (currentRoute == AppRoute.LYRICS_INTERFACE) {
                currentRoute = AppRoute.LYRICS_SETTINGS
            } else if (currentRoute == AppRoute.MAIN_BACKGROUND) {
                currentRoute = AppRoute.THEME_SETTINGS
            } else if (currentRoute.isCloudLogin) {
                currentRoute = AppRoute.CLOUD
            } else if (currentRoute == AppRoute.SPONSOR) {
                currentRoute = AppRoute.ABOUT
            } else if (
                currentRoute == AppRoute.PLAYLIST_DETAIL &&
                playlistParentRoute == AppRoute.PLAYLISTS
            ) {
                currentRoute = AppRoute.PLAYLISTS
            } else {
                currentRoute = when (currentRoute) {
                    AppRoute.ALBUM_DETAIL, AppRoute.ARTIST_DETAIL, AppRoute.FOLDER_DETAIL -> standaloneLibraryParent
                    else -> AppRoute.ROOT
                }
            }
            // Miuix consumes the pop synchronously before releasing predictive gesture ownership.
            if (currentRoute != previousRoute && navBackStack.size > 1) {
                navBackStack.removeAt(navBackStack.lastIndex)
            }
        }
        val navigateBack = {
            Snapshot.withMutableSnapshot {
                when {
                    showEqualizer -> popRoute()
                    detailSelectionActive -> detailSelectionExitRequest += 1
                    showQueue -> showQueue = false
                    else -> popRoute()
                }
            }
        }
        val missingLibraryDetails = if (uiState.settingsLoaded && uiState.scanStatus !is ScanStatus.Scanning) {
            remember(desiredNavBackStack, uiState.albums, uiState.artists, uiState.folders) {
                desiredNavBackStack.missingLibraryDetailCount(uiState.albums, uiState.artists, uiState.folders)
            }
        } else 0
        val hapticFeedback = LocalHapticFeedback.current
        val onNavigationTabSelected: (Int) -> Unit = { selectedTab ->
            val shouldHaptic = shouldTriggerTabSwitchHaptic(
                enabled = settings.hapticFeedbackEnabled,
                selectedPage = playerPagerState.selectedPage,
                targetPage = selectedTab,
            )
            if (shouldHaptic) hapticFeedback.performHapticFeedback(HapticFeedbackType.SegmentTick)
            val wideSidebar = landscape && requestedBottomBarStyle == BottomBarStyle.GLASS
            Snapshot.withMutableSnapshot {
                if (wideSidebar && (showEqualizer || currentRoute != AppRoute.ROOT)) {
                    sidebarEntryRoute = AppRoute.ROOT
                }
                showEqualizer = false
                returnToPlayerFromEqualizer = false
                if (navBackStack.size > 1) navBackStack.subList(1, navBackStack.size).clear()
                currentRoute = AppRoute.ROOT
            }
            if (wideSidebar) playerPagerState.snapToPage(selectedTab)
            else playerPagerState.animateToPage(selectedTab)
        }
        var customBackgroundBlurPreview by remember(settings.customBackgroundId) {
            mutableStateOf<Int?>(null)
        }
        LaunchedEffect(settings.customBackgroundBlurPercent, customBackgroundBlurPreview) {
            if (customBackgroundBlurPreview == settings.customBackgroundBlurPercent) {
                customBackgroundBlurPreview = null
            }
        }
        val customPageBackground = rememberCustomPageBackground(
            settings, loadedCustomBackground, customBackgroundBlurPreview,
        )
        var customBackgroundDimPreview by remember(settings.customBackgroundId) { mutableStateOf<Int?>(null) }
        LaunchedEffect(settings.customBackgroundDimPercent, customBackgroundDimPreview) {
            if (customBackgroundDimPreview == settings.customBackgroundDimPercent) customBackgroundDimPreview = null
        }
        var customBackgroundCardBlurPreview by remember(settings.customBackgroundId) { mutableStateOf<Int?>(null) }
        LaunchedEffect(settings.customBackgroundCardBlurPercent, customBackgroundCardBlurPreview) {
            if (customBackgroundCardBlurPreview == settings.customBackgroundCardBlurPercent) customBackgroundCardBlurPreview = null
        }
        var customBackgroundCardOpacityPreview by remember(settings.customBackgroundId) { mutableStateOf<Int?>(null) }
        LaunchedEffect(settings.customBackgroundCardOpacityPercent, customBackgroundCardOpacityPreview) {
            if (customBackgroundCardOpacityPreview == settings.customBackgroundCardOpacityPercent) customBackgroundCardOpacityPreview = null
        }
        val cloudNavigator = remember { CloudNavigator(openCloudAlbum, openCloudArtist) }
        CompositionLocalProvider(
            LocalCloudNavigator provides cloudNavigator,
            LocalTrackMutationActions provides TrackMutationActions(
                hiddenContentUris = hiddenTrackUris,
                onHide = viewModel::hideTrack,
                onRestore = viewModel::restoreTracks,
                onDelete = deleteTrackSource,
            ),
            LocalCustomPageBackground provides customPageBackground,
            LocalCustomBackgroundBlurRadius provides customWallpaperBlurRadius(
                customBackgroundBlurPreview ?: settings.customBackgroundBlurPercent,
            ),
            LocalSongListArtworkVisible provides settings.showSongListArtwork,
            LocalSongListFileNameVisible provides settings.showSongListFileName,
            LocalSongListDurationVisible provides settings.showSongListDuration,
            LocalCustomBackgroundDimAlpha provides
                (normalizeCustomBackgroundDimPercent(customBackgroundDimPreview ?: settings.customBackgroundDimPercent) / 100f),
            LocalPageCardBlurRadius provides pageCardBlurRadius(
                customBackgroundCardBlurPreview ?: settings.customBackgroundCardBlurPercent,
            ),
            LocalPageCardSurfaceAlpha provides pageCardSurfaceAlpha(
                customBackgroundCardOpacityPreview ?: settings.customBackgroundCardOpacityPercent,
            ),
            LocalTopBarBlurSettings provides TopBarBlurSettings(
                blurEnabled = settings.blurEnabled,
            ),
        ) {
            val rootContainerColor = rootPageContainerColor()
            val opaqueRoot = rootContainerColor.isUnspecified
            FixedPageBackgroundHost(
                modifier = Modifier.fillMaxSize(),
                refreshSignal = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
                opaqueContent = opaqueRoot,
            ) {
            val bottomSheetBackdrop = rememberBlurBackdrop(opaqueContent = opaqueRoot)
            val overlayBackdropConsumers = remember { mutableStateMapOf<Any, Unit>() }
            val useBottomSearch = requestedBottomBarStyle == BottomBarStyle.GLASS && !landscape
            // Overlay content is composed by the root popup host.
            CompositionLocalProvider(
                LocalGlassMenus provides glassMenus,
                LocalBottomSheetBlurBackdrop provides bottomSheetBackdrop,
                LocalRootOverlayBackdropConsumers provides overlayBackdropConsumers,
                LocalBottomSearchActions provides bottomSearchActions.takeIf { useBottomSearch },
            ) {
                Scaffold(
                    modifier = Modifier.customPageBackground(),
                    containerColor = rootContainerColor,
                    popupHost = {
                        GlassMenuLayer(glassMenus)
                        MiuixPopupHost()
                    },
                ) { _ ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .captureRootOverlayBackdrop(bottomSheetBackdrop) { menuOwnsBack }
                        .then(if (opaqueRoot) Modifier.background(MiuixTheme.colorScheme.surface) else Modifier),
                ) {
                    val searchDestination = desiredNavBackStack.lastOrNull()?.entryContentKey()
                    val currentSearchAction = bottomSearchActions.values.firstOrNull {
                        useBottomSearch && it.owner == searchDestination && it.active.value
                    }
                    val searchDestinationKey = searchDestination to navigationPresentationPage.takeIf { currentRoute == AppRoute.ROOT }
                    var preparedSearchDestination by remember { mutableStateOf<Pair<String?, Int?>?>(null) }
                    val destinationHasSearch = !showEqualizer && useBottomSearch && when (currentRoute) {
                        AppRoute.ROOT ->
                            navigationPresentationPage == SONGS_TAB_INDEX ||
                                navigationPresentationPage == LIBRARY_TAB_INDEX
                        AppRoute.PLAYLIST_DETAIL -> true
                        else -> false
                    }
                    if (currentSearchAction != null || !destinationHasSearch) {
                        SideEffect { preparedSearchDestination = searchDestinationKey }
                    }
                    val pageNavigationHideMotion = if (!showEqualizer && currentRoute == AppRoute.ROOT) null
                        else secondaryPageEnterMotion(settings.navigationTransitionStyle)
                    val sidebarSelection = selectedSidebarShortcut(desiredNavBackStack, sidebarRoutes)
                    val pageScaffoldContent: @Composable () -> Unit = {
                    PlayerScaffold(
                            playerNavigationOffset = {
                                playerNavigationOffset(
                                    source = playerTransition.overlayMiniPlayerBounds,
                                    target = playerTransition.fullPlayerBounds,
                                    progress = playerTransition.progress,
                                )
                            },
                            bottomSearchAction = currentSearchAction,
                            showBottomSearch = currentSearchAction != null ||
                                (destinationHasSearch && preparedSearchDestination != searchDestinationKey),
                            searchExpanded = currentSearchAction?.expanded?.value == true,
                            searchOpen = currentSearchAction?.searchOpen?.value == true,
                            selectedTab = playerPagerState.selectedPage,
                            onTabSelected = onNavigationTabSelected,
                            sidebarShortcutItems = listOf(
                                    NavigationItem(stringResource(R.string.cloud_home_my_playlists_title), MiuixIcons.Symbol.Item.toImageVector()),
                            ),
                            selectedSidebarShortcut = sidebarSelection,
                            selectedSidebarPrimaryTab = sidebarShortcutPrimaryPage(sidebarSelection?.let { sidebarRoutes[it] }),
                            onSidebarShortcutSelected = { index ->
                                val target = sidebarRoutes[index]
                                Snapshot.withMutableSnapshot {
                                    if (showEqualizer || currentRoute != target) sidebarEntryRoute = target
                                    showEqualizer = false
                                    returnToPlayerFromEqualizer = false
                                    currentRoute = target
                                }
                            },
                            navigationHideMotion = pageNavigationHideMotion,
                            showNavigation = shouldShowNavigation(
                                currentRouteIsRoot = !showEqualizer && currentRoute == AppRoute.ROOT,
                                landscape = landscape,
                                requestedBottomBarStyle = requestedBottomBarStyle,
                                renderedBottomBarStyle = resolveBottomBarStyle(
                                    renderedBottomBarStyle,
                                    liquidGlassSupported,
                                ),
                            ),
                            showNavigationRailOnSecondary =
                                landscape &&
                                    (requestedBottomBarStyle == BottomBarStyle.NORMAL || requestedBottomBarStyle == BottomBarStyle.LIQUID_GLASS),
                            persistedNavigationRailExpanded = settings.navigationRailExpanded,
                            onNavigationRailExpandedChange = viewModel::setNavigationRailExpanded,
                            bottomBarStyle = renderedBottomBarStyle,
                            smallPlayerBar = renderedSmallPlayerBar,
                            liquidGlassSupported = liquidGlassSupported,
                            isDark = isDark,
                            blurEnabled = settings.blurEnabled,
                            backdropRefreshKey = currentRoute,
                            backdropPagingSignal = {
                                pagerState.currentPage + pagerState.currentPageOffsetFraction
                            },
                            miniPlayer = { chrome ->
                                MiniPlayerHost(
                                    viewModel = viewModel,
                                    compactPlayback = compactPlaybackState,
                                    artworkState = miniArtworkState,
                                    circularArtwork = settings.circularArtwork,
                                    squareArtwork = squarePlayerArtwork,
                                    showMiniPlayerLyrics = settings.showMiniPlayerLyrics,
                                    lyricAnimationMode = settings.lyricAnimationMode,
                                    lyricAdvanceEnabled = settings.lyricAdvanceEnabled,
                                    chrome = chrome,
                                    onChromeChanged = { miniPlayerChrome = it },
                                    interactiveHighlight = miniPlayerInteractiveHighlight,
                                    onOpen = { scale, offsetX ->
                                        playerTransition.open(
                                            miniPlayerScale = scale,
                                            miniPlayerOffsetX = offsetX,
                                            requireFreshMiniFrame =
                                                chrome.liquidGlassActive && chrome.backdrop != null,
                                        )
                                    },
                                    onOpenQueue = { showQueue = true },
                                    onPlayerDragStart = { scale, offsetX ->
                                        playerTransition.beginMiniPlayerDrag(
                                            miniPlayerScale = scale,
                                            miniPlayerOffsetX = offsetX,
                                            requireFreshMiniFrame =
                                                chrome.liquidGlassActive && chrome.backdrop != null,
                                        )
                                    },
                                    onPlayerDrag = playerTransition::dragMiniPlayerBy,
                                    onPlayerDragEnd = playerTransition::endMiniPlayerDrag,
                                    onPlayerDragCancel = playerTransition::cancelDrag,
                                    capturedPressScale = playerTransition.capturedMiniPlayerPressScale,
                                    capturedSwipeTranslationX = playerTransition.capturedMiniPlayerOffsetX,
                                    playerContentLayer = miniPlayerContentLayer,
                                    frameRecordingGeneration = frameRecordingGeneration,
                                    recordForTransition = playerTransition.isMounted,
                                    drawInPlace =
                                        !playerTransition.isMounted || !playerTransition.sharedLayersReady,
                                    inPlaceContentAlpha = if (immersiveArtwork) {
                                        { playerSheetMiniContentAlpha(playerTransition.progress) }
                                    } else null,
                                    surfaceVisible =
                                        !playerTransition.isMounted ||
                                            !playerTransition.sharedLayersReady,
                                    sharedArtworkVisible =
                                        !playerTransition.separateArtworkOverlayReady ||
                                            !playerTransition.isTransitionActive ||
                                            !sharedPlayerArtworkEnabled ||
                                            playerSheetArtworkIsOffscreen(playerTransition),
                                    playerSheetProgress = { playerTransition.progress },
                                    onLayerRecorded = { generation, size ->
                                        playerTransition.markMiniContentFrameRecorded(
                                            windowSize,
                                            generation,
                                            size,
                                        )
                                    },
                                    onPlayerBoundsChanged = { playerTransition.updateMiniPlayerBounds(it, windowSize) },
                                    onPlayerContentBoundsChanged =
                                        { playerTransition.updateMiniPlayerContentBounds(it, windowSize) },
                                    onPlayerControlsBoundsChanged =
                                        { playerTransition.updateMiniPlayerControlsBounds(it, windowSize) },
                                    onArtworkBoundsChanged = { playerTransition.updateMiniArtworkBounds(it, windowSize) },
                                )
                            },
                    ) { outerPadding, _ ->
                            val layoutDirection = LocalLayoutDirection.current
                            val currentOuterPadding by rememberUpdatedState(outerPadding)
                            var retainedRootBottomPadding by remember(
                                miniPlayerUsesNormalChrome,
                            ) {
                                mutableStateOf(outerPadding.calculateBottomPadding())
                            }
                            if (currentRoute == AppRoute.ROOT) {
                                SideEffect {
                                    retainedRootBottomPadding = maxOf(
                                        retainedRootBottomPadding,
                                        outerPadding.calculateBottomPadding(),
                                    )
                                }
                            }
                            val rootPadding = PaddingValues(
                                start = outerPadding.calculateStartPadding(layoutDirection),
                                top = outerPadding.calculateTopPadding(),
                                end = outerPadding.calculateEndPadding(layoutDirection),
                                bottom = retainedRootBottomPadding,
                            )
                            val currentRootPadding by rememberUpdatedState(rootPadding)
                            Box(
                                modifier = Modifier.fillMaxSize().onGloballyPositioned {
                                    playerContentBounds = it.boundsInRoot()
                                },
                            ) {
                                val indexBottomPadding = miniPlayerTop?.takeIf {
                                    hasCurrentItem && playerContentBounds.height > 0f
                                }?.let { top ->
                                    with(density) {
                                        (playerContentBounds.bottom - top).coerceIn(0f, playerContentBounds.height).toDp()
                                    }
                                } ?: outerPadding.calculateBottomPadding()
                                CompositionLocalProvider(
                                    LocalAlphabetIndexBottomPadding provides indexBottomPadding,
                                ) {
                                PredictiveNavDisplay(
                                    backStack = navBackStack,
                                    predictiveBackEnabled =
                                        settings.predictiveBackEnabled && !showQueue,
                                    backEnabled = !playerTransition.isMounted,
                                    menuOwnsBack = { menuOwnsBack },
                                    withinPageBackEnabled = (currentRoute == AppRoute.CLOUD_WEB && webBack.hasLocalBack) ||
                                        currentSearchAction?.searchOpen?.value == true ||
                                        (!showEqualizer && currentRoute == AppRoute.INTERNAL_STORAGE &&
                                        internalStoragePath != INTERNAL_STORAGE_ROOT && !showQueue),
                                    transitionStyle = settings.navigationTransitionStyle,
                                    isDark = isDark,
                                    onBack = {
                                        if (currentRoute == AppRoute.CLOUD_WEB && !showQueue) webBack.back(navigateBack)
                                        else if (currentSearchAction?.searchOpen?.value == true) currentSearchAction.onClick.value()
                                        else navigateBack()
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    entry<AppNavDestination>(
                                        contentKey = AppNavDestination::entryContentKey,
                                        transition = if (
                                            landscape && shouldUseImmediateSidebarNavigation(windowWidth, windowHeight, requestedBottomBarStyle) &&
                                            sidebarEntryRoute != null
                                        ) ImmediateNavigationTransition else null,
                                        swipeDismiss = when {
                                            menuOwnsBack -> NavSwipeDirection.None
                                            currentRoute == AppRoute.CLOUD_WEB && webBack.hasLocalBack -> NavSwipeDirection.None
                                            !showEqualizer && currentRoute == AppRoute.INTERNAL_STORAGE &&
                                                internalStoragePath != INTERNAL_STORAGE_ROOT -> NavSwipeDirection.None
                                            else -> null
                                        },
                                    ) { route ->
                                        val transitionScope = LocalNavTransitionScope.current
                                        if (missingLibraryDetails > 0 && route == desiredNavBackStack.last()) {
                                            LaunchedEffect(route, missingLibraryDetails, transitionScope) {
                                                // Let an active back gesture commit or cancel before popping.
                                                snapshotFlow {
                                                    !transitionScope.isRunning && transitionScope.relativeDepth == 0f
                                                }.first { it }
                                                Snapshot.withMutableSnapshot {
                                                    if (currentRoute == route.route && navBackStack.lastOrNull() == route) {
                                                        detailSelectionActive = false
                                                        repeat(missingLibraryDetails) { popRoute() }
                                                    }
                                                }
                                            }
                                        }
                                        LaunchedEffect(route.route, sidebarEntryRoute, transitionScope) {
                                            if (route.route != sidebarEntryRoute) return@LaunchedEffect
                                            snapshotFlow {
                                                !transitionScope.isRunning && transitionScope.relativeDepth == 0f
                                            }.first { it }
                                            // End the immediate sidebar switch; subsequent pushes and pops use the normal transition.
                                            if (sidebarEntryRoute == route.route) sidebarEntryRoute = null
                                        }
                                        CompositionLocalProvider(
                                            LocalBottomSearchOwner provides route.entryContentKey(),
                                            LocalSecondaryTopBar provides (route.route != AppRoute.ROOT),
                                        ) {
                                            if (route.route == AppRoute.ROOT) {
                                                content(
                                                    currentRootPadding,
                                                )
                                            } else {
                                                val routeBottomPadding =
                                                    currentOuterPadding
                                                        .calculateBottomPadding()
                                                Box(
                                                    modifier = Modifier.fillMaxSize(),
                                                ) {
                                                    when (route.route) {
                                                    AppRoute.INTERFACE_STYLE, AppRoute.THEME_SETTINGS ->
                                                        ThemeSettingsScreen(
                                                            settings = settings,
                                                            bottomContentPadding =
                                                                routeBottomPadding,
                                                            listState = themeSettingsListState,
                                                            scrollBehavior =
                                                                themeSettingsScrollBehavior,
                                                            onBack = navigateBack,
                                                            onThemeModeChange =
                                                                viewModel::setThemeMode,
                                                            onImmersiveModeChange =
                                                                viewModel::setImmersiveMode,
                                                            onHideStatusBarChange =
                                                                viewModel::setHideStatusBar,
                                                            onDynamicColorChange =
                                                                viewModel::setDynamicColorEnabled,
                                                            onDynamicColorSourceChange =
                                                                viewModel::setDynamicColorSource,
                                                            onPlaybackBackgroundStyleChange =
                                                                viewModel::setPlaybackBackgroundStyle,
                                                            onDynamicFlowStyleChange =
                                                                viewModel::setDynamicFlowStyle,
                                                            onCoverShapeChange =
                                                                viewModel::setCoverShape,
                                                            onArtworkFlipAnimationChange =
                                                                viewModel::setArtworkFlipAnimation,
                                                            onShowSongListArtworkChange =
                                                                viewModel::setShowSongListArtwork,
                                                            onShowSongListFileNameChange =
                                                                viewModel::setShowSongListFileName,
                                                            onShowSongListDurationChange =
                                                                viewModel::setShowSongListDuration,
                                                            onPredictiveBackChange =
                                                                viewModel::setPredictiveBackEnabled,
                                                            onNavigationTransitionStyleChange =
                                                                viewModel::setNavigationTransitionStyle,
                                                            onHapticFeedbackEnabledChange =
                                                                viewModel::setHapticFeedbackEnabled,
                                                            liquidGlassSupported = liquidGlassSupported,
                                                            onBlurChange = viewModel::setBlurEnabled,
                                                            onBottomBarStyleChange = viewModel::setBottomBarStyle,
                                                            onSmallPlayerBarChange = viewModel::setSmallPlayerBar,
                                                            onOpenMainBackground = {
                                                                currentRoute = AppRoute.MAIN_BACKGROUND
                                                            },
                                                        )

                                                    AppRoute.MAIN_BACKGROUND ->
                                                        MainBackgroundScreen(
                                                            settings = settings,
                                                            bottomContentPadding = routeBottomPadding,
                                                            listState = rememberLazyListState(),
                                                            scrollBehavior = MiuixScrollBehavior(),
                                                            onBack = navigateBack,
                                                            onImageChange = viewModel::setCustomBackground,
                                                            onDeleteImage = viewModel::deleteCustomBackground,
                                                            onBackgroundEnabledChange = viewModel::setCustomBackgroundEnabled,
                                                            onDimPercentChange = {
                                                                customBackgroundDimPreview = it
                                                                viewModel.setCustomBackgroundDimPercent(it)
                                                            },
                                                            onBlurPercentChange = {
                                                                customBackgroundBlurPreview = it
                                                                viewModel.setCustomBackgroundBlurPercent(it)
                                                            },
                                                            onCardBlurPercentChange = {
                                                                customBackgroundCardBlurPreview = it
                                                                viewModel.setCustomBackgroundCardBlurPercent(it)
                                                            },
                                                            onCardOpacityPercentChange = {
                                                                customBackgroundCardOpacityPreview = it
                                                                viewModel.setCustomBackgroundCardOpacityPercent(it)
                                                            },
                                                        )

                                                    AppRoute.LYRICS_SETTINGS ->
                                                        LyricsSettingsScreen(
                                                            settings = settings,
                                                            bottomContentPadding =
                                                                routeBottomPadding,
                                                            listState = rememberLazyListState(),
                                                            scrollBehavior = MiuixScrollBehavior(),
                                                            onBack = navigateBack,
                                                            onLyricsSourcePriorityChange =
                                                                viewModel::setLyricsSourcePriority,
                                                            onLyricsFormatPriorityChange =
                                                                viewModel::setLyricsFormatPriority,
                                                            onShowMiniPlayerLyricsChange =
                                                                viewModel::setShowMiniPlayerLyrics,
                                                            onShowArtworkLyricsChange =
                                                                viewModel::setShowArtworkLyrics,
                                                            onShowDesktopLyricsChange =
                                                                viewModel::setShowDesktopLyrics,
                                                            onDesktopLyricsLockedChange =
                                                                viewModel::setDesktopLyricsLocked,
                                                            onShowMusicTagEditorChange =
                                                                viewModel::setShowMusicTagEditor,
                                                            onShowLyricoEditorChange =
                                                                viewModel::setShowLyricoEditor,
                                                            onShowLunaBeatEditorChange =
                                                                viewModel::setShowLunaBeatEditor,
                                                            onShowSaltAudioEditorChange =
                                                                viewModel::setShowSaltAudioEditor,
                                                            onShowSaltAudioAnalyzerChange =
                                                                viewModel::setShowSaltAudioAnalyzer,
                                                            onOpenLyricsInterface = {
                                                                currentRoute = AppRoute.LYRICS_INTERFACE
                                                            },
                                                        )

                                                    AppRoute.LYRICS_INTERFACE -> {
                                                        val currentLyrics by viewModel.lyricsState.collectAsStateWithLifecycle()
                                                        LyricsInterfaceSettingsScreen(
                                                            settings = settings,
                                                            centerLyricsEnabled = !currentLyrics.isDuetForMedia(compactPlayback.currentItem?.mediaId),
                                                            bottomContentPadding =
                                                                routeBottomPadding,
                                                            listState = rememberLazyListState(),
                                                            scrollBehavior = MiuixScrollBehavior(),
                                                            onBack = navigateBack,
                                                            onLeftAlignPlayerTitleChange =
                                                                viewModel::setLeftAlignPlayerTitle,
                                                            onCenterLyricsChange =
                                                                viewModel::setCenterLyrics,
                                                            onShowLyricsTranslationChange =
                                                                viewModel::setShowLyricsTranslation,
                                                            onShowLyricsRomanizationChange =
                                                                viewModel::setShowLyricsRomanization,
                                                            onAutoLyricsReadingChange = viewModel::setAutoLyricsReading,
                                                            onLyricsTranslationLanguageChange =
                                                                viewModel::setLyricsTranslationLanguage,
                                                            onLyricFontScaleChange =
                                                                viewModel::setLyricFontScale,
                                                            onLyricFontWeightChange =
                                                                viewModel::setLyricFontWeight,
                                                            onLyricBlurEnabledChange =
                                                                viewModel::setLyricBlurEnabled,
                                                            onLyricAdvanceEnabledChange =
                                                                viewModel::setLyricAdvanceEnabled,
                                                            onLyricAnimationModeChange =
                                                                viewModel::setLyricAnimationMode,
                                                            onHideControlsOnLyricsChange =
                                                                viewModel::setHideControlsOnLyrics,
                                                        )

                                                    }

                                                    AppRoute.LISTENING_STATISTICS -> {
                                                        ListeningStatisticsScreen(
                                                            tracks = uiState.tracks,
                                                            currentUri = compactPlayback.currentItem?.contentUri,
                                                            hiddenUris = hiddenTrackUris,
                                                            showDuration = settings.showListeningDuration,
                                                            onShowDurationChange = viewModel::setShowListeningDuration,
                                                            bottomContentPadding = routeBottomPadding,
                                                            onBack = navigateBack,
                                                            onPlay = onSongListTrackClick,
                                                        )
                                                    }

                                                    AppRoute.EQUALIZER -> EqualizerScreen(
                                                        gains = settings.equalizerGains,
                                                        onGainChange = viewModel::setEqualizerGain,
                                                        onReset = viewModel::resetEqualizer,
                                                        onBack = navigateBack,
                                                        bottomContentPadding = routeBottomPadding,
                                                    )

                                                    AppRoute.AUDIO_OUTPUT -> {
                                                        val highPrecision by viewModel.highPrecisionOutput.collectAsStateWithLifecycle()
                                                        val pauseFade by viewModel.playbackPauseFade.collectAsStateWithLifecycle()
                                                        AudioOutputScreen(
                                                            settings = settings,
                                                            bottomContentPadding = routeBottomPadding,
                                                            listState = rememberLazyListState(),
                                                            scrollBehavior = MiuixScrollBehavior(),
                                                            onBack = navigateBack,
                                                            playbackSpeed = compactPlayback.playbackSpeed,
                                                            audioSessionId = compactPlayback.audioSessionId,
                                                            onOpenEqualizer = {
                                                                returnToPlayerFromEqualizer = false
                                                                showEqualizer = true
                                                            },
                                                            highPrecisionOutput = highPrecision,
                                                            playbackPauseFade = pauseFade,
                                                            onAudioFocusEnabledChange = viewModel::setAudioFocusEnabled,
                                                            onTransientAudioFocusBehaviorChange = viewModel::setTransientAudioFocusBehavior,
                                                            onReplayGainEnabledChange = viewModel::setReplayGainEnabled,
                                                            onPlaybackSpeedChange = viewModel::setPlaybackSpeed,
                                                            onHighPrecisionOutputChange = viewModel::setHighPrecisionOutput,
                                                            onPlaybackPauseFadeChange = viewModel::setPlaybackPauseFade,
                                                            trackTransitionPreferences = {
                                                                com.milu.music.ui.screen.playback.TrackTransitionPreferences(
                                                                    settings.trackTransition,
                                                                    viewModel::setTrackTransitionMode,
                                                                    viewModel::setCrossfadeSeconds,
                                                                    viewModel::setSmartTransitionOnRepeatOne,
                                                                )
                                                            },
                                                        )
                                                    }

                                                    AppRoute.PLAYBACK_BEHAVIOR -> PlaybackBehaviorScreen(
                                                        settings = settings,
                                                        bottomContentPadding = routeBottomPadding,
                                                        listState = rememberLazyListState(),
                                                        scrollBehavior = MiuixScrollBehavior(),
                                                        onBack = navigateBack,
                                                        onAutoPlayOnStartChange = viewModel::setAutoPlayOnStart,
                                                        onTerminateOnTaskRemovedChange = viewModel::setTerminateOnTaskRemoved,
                                                        onShowNotificationPlaybackModeButtonChange =
                                                            viewModel::setShowNotificationPlaybackModeButton,
                                                        onShowNotificationCloseButtonChange =
                                                            viewModel::setShowNotificationCloseButton,
                                                    )

                                                    AppRoute.LX_SOURCES -> {
                                                        val app = context.applicationContext as com.milu.music.MeloxApplication
                                                        LxSourcesScreen(
                                                            store = app.lxSourceStore,
                                                            bottomContentPadding = routeBottomPadding,
                                                            onBack = navigateBack,
                                                        )
                                                    }

                                                    AppRoute.CLOUD, AppRoute.CLOUD_PHONE,
                                                    AppRoute.CLOUD_QR, AppRoute.CLOUD_WEB -> {
                                                        val auth = (context.applicationContext as com.milu.music.MeloxApplication).cloud.auth
                                                        val close = { if (currentRoute == route.route) navigateBack() }
                                                        when (route.route) {
                                                            AppRoute.CLOUD_PHONE -> CloudPhoneScreen(auth, routeBottomPadding, close)
                                                            AppRoute.CLOUD_QR -> CloudQrScreen(auth, routeBottomPadding, close)
                                                            AppRoute.CLOUD_WEB -> CloudWebScreen(auth, webBack, routeBottomPadding, close)
                                                            else -> CloudAccountScreen(auth, routeBottomPadding, close) { currentRoute = it }
                                                        }
                                                    }

                                                    AppRoute.ABOUT -> AboutScreen(
                                                        bottomContentPadding = routeBottomPadding,
                                                        customBackgroundSelected = settings.customBackgroundEnabled && settings.customBackgroundId != null,
                                                        onBack = navigateBack,
                                                        onOpenSponsor = {
                                                            currentRoute = AppRoute.SPONSOR
                                                        },
                                                    )

                                                    AppRoute.SPONSOR -> SponsorScreen(
                                                        bottomContentPadding = routeBottomPadding,
                                                        onBack = navigateBack,
                                                    )

                                                    AppRoute.PLAYLISTS ->
                                                        libraryContent(currentOuterPadding, AppRoute.PLAYLISTS, navigateBack)

                                                    AppRoute.CLOUD_ALBUM_DETAIL -> {
                                                        CloudAlbumDetailScreen(
                                                            albumId = selectedCloudAlbumId,
                                                            currentTrackId = currentTrackId,
                                                            currentTrackContentUri = compactPlayback.currentItem?.contentUri,
                                                            bottomContentPadding = routeBottomPadding,
                                                            onBack = navigateBack,
                                                            selectionExitRequest = detailSelectionExitRequest,
                                                            onSelectionModeChange = {},
                                                            onTrackClick = onSongListTrackClick,
                                                            onShufflePlay = viewModel::shuffleTracks,
                                                            onAddToQueue = viewModel::insertIntoQueue,
                                                            onAddToPlaylist = { openPlaylistPicker(listOf(it)) },
                                                            miniPlayerTop = miniPlayerTop,
                                                            playerContentBounds = playerContentBounds,
                                                        )
                                                    }

                                                    AppRoute.CLOUD_ARTIST_DETAIL -> {
                                                        CloudArtistDetailScreen(
                                                            artistId = selectedCloudArtistId,
                                                            currentTrackId = currentTrackId,
                                                            currentTrackContentUri = compactPlayback.currentItem?.contentUri,
                                                            bottomContentPadding = routeBottomPadding,
                                                            onBack = navigateBack,
                                                            selectionExitRequest = detailSelectionExitRequest,
                                                            onSelectionModeChange = {},
                                                            onTrackClick = onSongListTrackClick,
                                                            onShufflePlay = viewModel::shuffleTracks,
                                                            onAddToQueue = viewModel::insertIntoQueue,
                                                            onAddToPlaylist = { openPlaylistPicker(listOf(it)) },
                                                            miniPlayerTop = miniPlayerTop,
                                                            playerContentBounds = playerContentBounds,
                                                        )
                                                    }

                                                    AppRoute.PLAYLIST_DETAIL -> {
                                                        val cloudId = route.contentKey?.cloudPlaylistIdOrNull()
                                                        if (cloudId != null) {
                                                            CloudPlaylistDetailScreen(
                                                                playlist = com.milu.cloud.api.CloudPlaylist(
                                                                    cloudId, cloudPlaylistTitle, null, 0, false,
                                                                ),
                                                                currentTrackId = currentTrackId,
                                                                currentTrackContentUri = compactPlayback.currentItem?.contentUri,
                                                                bottomContentPadding = routeBottomPadding,
                                                                onBack = navigateBack,
                                                                selectionExitRequest = detailSelectionExitRequest,
                                                                onSelectionModeChange = {},
                                                                onTrackClick = onSongListTrackClick,
                                                                onShufflePlay = viewModel::shuffleTracks,
                                                                onAddToQueue = viewModel::insertIntoQueue,
                                                                onAddToPlaylist = { openPlaylistPicker(listOf(it)) },
                                                                miniPlayerTop = miniPlayerTop,
                                                                playerContentBounds = playerContentBounds,
                                                            )
                                                        }
                                                        val playlist = remember(
                                                            playlistState.playlists,
                                                            route.contentKey,
                                                        ) {
                                                            playlistState.playlists.firstOrNull {
                                                                it.id == route.contentKey
                                                            }
                                                        }
                                                        playlist?.let {
                                                            PlaylistDetailScreen(
                                                                currentTrackContentUri = compactPlayback.currentItem?.contentUri,
                                                                miniPlayerTop = miniPlayerTop,
                                                                playerContentBounds = playerContentBounds,
                                                                onShufflePlay = viewModel::shuffleTracks,
                                                                playlist = it,
                                                                sortConfig = settings.playlistSortConfigs[it.id]
                                                                    ?: com.milu.music.data.playlist.PlaylistSortConfig(),
                                                                onSortConfigChange = { config ->
                                                                    viewModel.setPlaylistSortConfig(it.id, config)
                                                                },
                                                                libraryTracks = uiState.tracks,
                                                                readableContentUris =
                                                                    playlistState.readableContentUris,
                                                                currentTrackId = currentTrackId,
                                                                artistGroups = uiState.artists,
                                                                bottomContentPadding =
                                                                    routeBottomPadding,
                                                                onBack = navigateBack,
                                                                selectionExitRequest =
                                                                    detailSelectionExitRequest,
                                                                onSelectionModeChange = { active ->
                                                                    if (
                                                                        currentRoute ==
                                                                        AppRoute.PLAYLIST_DETAIL &&
                                                                        selectedPlaylistId ==
                                                                        route.contentKey
                                                                    ) {
                                                                        detailSelectionActive = active
                                                                    }
                                                                },
                                                                onTrackClick = onSongListTrackClick,
                                                                onAddToQueue = viewModel::insertIntoQueue,
                                                                onAddToPlaylist = { track ->
                                                                    openPlaylistPicker(listOf(track))
                                                                },
                                                                onGoToAlbum = openTrackAlbum,
                                                                onGoToArtist = openTrackArtist,
                                                                onExternalEditReturned =
                                                                    viewModel::refreshTrackAfterExternalEdit,
                                                                showMusicTagEditor = settings.showMusicTagEditor,
                                                                showLyricoEditor = settings.showLyricoEditor,
                                                                showLunaBeatEditor = settings.showLunaBeatEditor,
                                                                showSaltAudioEditor = settings.showSaltAudioEditor,
                                                                showSaltAudioAnalyzer = settings.showSaltAudioAnalyzer,
                                                                onRename = { name ->
                                                                    viewModel.renamePlaylist(
                                                                        it.id,
                                                                        name,
                                                                    )
                                                                },
                                                                onSetCustomCover = { uri ->
                                                                    viewModel.setPlaylistCustomCover(it.id, uri)
                                                                },
                                                                onDelete = {
                                                                    currentRoute =
                                                                        playlistParentRoute
                                                                    selectedPlaylistId = null
                                                                    viewModel.deletePlaylist(it.id)
                                                                },
                                                                onRemoveEntries = { entryIds ->
                                                                    viewModel.removePlaylistEntries(
                                                                        it.id,
                                                                        entryIds,
                                                                    )
                                                                },
                                                                onMoveEntry = { orderedEntryIds ->
                                                                    viewModel.movePlaylistEntry(
                                                                        it.id,
                                                                        orderedEntryIds,
                                                                    )
                                                                },
                                                            )
                                                        }
                                                    }

                                                    AppRoute.SCAN_SETTINGS, AppRoute.MUSIC_STATISTICS,
                                                    AppRoute.BLOCKED_FOLDERS, AppRoute.HIDDEN_SONGS,
                                                    AppRoute.ALBUM_DETAIL, AppRoute.ARTIST_DETAIL, AppRoute.FOLDER_DETAIL,
                                                    AppRoute.ALBUMS, AppRoute.ARTISTS, AppRoute.FOLDERS, AppRoute.INTERNAL_STORAGE,
                                                    AppRoute.ROOT, AppRoute.BACKUP -> content(currentRootPadding)
                                                        }
                                                }
                                            }
                                        }
                                        }
                                    }
                                }
                                }
                        }
                    }
                    val retainedScaffoldContent = com.milu.music.ui.navigation.rememberNavigationHostContent(pageScaffoldContent)
                    retainedScaffoldContent()
                    BackHandler(enabled = playerTransition.isMounted && !menuOwnsBack) {
                        if (!menuOwnsBack) closePlayer()
                    }
                    if (keepFullPlayerPrepared) {
                        val fullPlayerRecordingActive =
                            playerTransition.sharedLayersReady &&
                            playerTransition.isTransitionActive
                        val fullPlayerHostTranslationY = playerSheetResidentHostTranslationY(
                            miniPlayerAcceptsInput = playerTransition.miniPlayerAcceptsInput,
                            windowHeight = windowSize.height,
                        ).takeUnless { fullPlayerRecordingActive } ?: 0f
                        val contentArtworkColor = if (adaptiveFlow && !playerBackgroundDark &&
                            settings.dynamicColorEnabled && settings.dynamicColorSource == DynamicColorSource.PLAYBACK_ARTWORK
                        ) {
                            val source = playbackArtworkResource?.takeIf { it.artworkDark != null }?.artwork
                            remember(source) { source?.extractArtworkColor() }
                        } else playbackArtworkColor
                        FullPlayerHost(
                            viewModel = viewModel,
                            compactPlayback = compactPlaybackState,
                            artworkState = artworkState,
                            onArtworkDisplaySizeChanged = { artworkDisplaySizePx = it },
                            coverShape = settings.coverShape,
                            tracks = remember(compactPlayback.currentItem) {
                                listOfNotNull(compactPlayback.currentItem?.cloudTrackOrNull())
                            },
                            artistGroups = uiState.artists,
                            playbackBackgroundStyle =
                                settings.playbackBackgroundStyle,
                            artworkResource = playbackArtworkResource,
                            dynamicFlowBackgroundState = dynamicFlowBackgroundState,
                            playbackBackgroundDark = playerBackgroundDark,
                            adaptiveFlow = adaptiveFlow,
                            immersiveBackdrops = immersiveBackdrops,
                            dynamicColorEnabled = settings.dynamicColorEnabled,
                            playbackContentColor = immersivePalette?.foreground ?: rememberPlaybackContentColor(
                                settings = settings,
                                playbackArtworkColor = contentArtworkColor,
                                backgroundDark = playerBackgroundDark,
                                hasItem = compactPlayback.currentItem != null,
                                animateArtworkChanges = !adaptiveFlow,
                            ),
                            immersiveLightAccent = if (immersiveArtwork && settings.dynamicColorEnabled &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && compactPlayback.currentItem != null
                            ) {
                                rememberPlaybackContentColor(
                                    settings = settings,
                                    playbackArtworkColor = playbackArtworkColor,
                                    backgroundDark = false,
                                    hasItem = true,
                                )
                            } else null,
                            lyricFontScale = settings.lyricFontScale,
                            lyricFontWeight = settings.lyricFontWeight,
                            lyricAnimationMode = settings.lyricAnimationMode,
                            lyricBlurEnabled = settings.lyricBlurEnabled,
                            lyricAdvanceEnabled = settings.lyricAdvanceEnabled,
                            centerLyrics = settings.centerLyrics,
                            leftAlignPlayerTitle = settings.leftAlignPlayerTitle,
                            hideControlsOnLyrics = settings.hideControlsOnLyrics,
                            immersiveMode = settings.immersiveMode,
                            showLyricsTranslation = settings.showLyricsTranslation,
                            showLyricsRomanization = settings.showLyricsRomanization,
                            autoLyricsReading = settings.autoLyricsReading,
                            lyricsTranslationLanguage = settings.lyricsTranslationLanguage,
                            showArtworkLyrics = settings.showArtworkLyrics,
                            showMusicTagEditor = settings.showMusicTagEditor,
                            showLyricoEditor = settings.showLyricoEditor,
                            showLunaBeatEditor = settings.showLunaBeatEditor,
                            showSaltAudioEditor = settings.showSaltAudioEditor,
                            showSaltAudioAnalyzer = settings.showSaltAudioAnalyzer,
                            onDismiss = closePlayer,
                            onOpenEqualizer = {
                                returnToPlayerFromEqualizer = true
                                closePlayer()
                                showEqualizer = true
                            },
                            onOpenQueue = { showQueue = true },
                            onAddToPlaylist = { track ->
                                openPlaylistPicker(listOf(track))
                            },
                            onGoToAlbum = openTrackAlbum,
                            onGoToArtist = openTrackArtist,
                            backgroundLayer = fullPlayerBackgroundLayer,
                            contentLayer = fullPlayerContentLayer,
                            frameRecordingGeneration = frameRecordingGeneration,
                            interactionEnabled = playerTransition.fullPlayerAcceptsInput &&
                                playerTransition.progress > 0f,
                            playerActive = playerTransition.isMounted,
                            blockUnderlyingInput = playerTransition.blocksUnderlyingInput,
                            lyricsPagingEnabled = playerTransition.isFullyExpanded,
                            drawInPlace = playerTransition.fullPlayerDrawsInPlace,
                            recordInPlace = playerTransition.fullPlayerFramesNeedRecording,
                            sharedArtworkVisible =
                                !playerTransition.separateArtworkOverlayReady ||
                                    !playerTransition.isTransitionActive ||
                                    !sharedPlayerArtworkEnabled ||
                                    playerSheetArtworkIsOffscreen(playerTransition),
                            initialArtworkPageSelected =
                                playerTransition.fullPlayerArtworkPageSelected,
                            onPlayerDragStart = playerTransition::beginFullPlayerDrag,
                            onPlayerDrag = playerTransition::dragBy,
                            onPlayerDragEnd = playerTransition::endDrag,
                            onPlayerDragCancel = playerTransition::cancelDrag,
                            onBackgroundLayerRecorded = { generation, size ->
                                playerTransition.markFullBackgroundFrameRecorded(
                                    windowSize,
                                    generation,
                                    size,
                                )
                            },
                            onContentLayerRecorded = { generation, size ->
                                playerTransition.markFullContentFrameRecorded(
                                    windowSize,
                                    generation,
                                    size,
                                )
                            },
                            onPlayerBoundsChanged = { bounds ->
                                playerTransition.updateFullPlayerBounds(
                                    androidx.compose.ui.geometry.Rect(
                                        left = bounds.left,
                                        top = bounds.top - fullPlayerHostTranslationY,
                                        right = bounds.right,
                                        bottom = bounds.bottom - fullPlayerHostTranslationY,
                                    ),
                                    windowSize,
                                )
                            },
                            onArtworkBoundsChanged = { bounds ->
                                playerTransition.updateFullArtworkBounds(
                                    androidx.compose.ui.geometry.Rect(
                                        left = bounds.left,
                                        top = bounds.top - fullPlayerHostTranslationY,
                                        right = bounds.right,
                                        bottom = bounds.bottom - fullPlayerHostTranslationY,
                                    ),
                                    windowSize,
                                )
                            },
                            onArtworkPageSelectedChanged =
                                playerTransition::updateFullPlayerArtworkPageSelected,
                            onLyricsArtworkBoundsChanged = { bounds ->
                                playerTransition.updateFullLyricsArtworkBounds(bounds, windowSize)
                            },
                            modifier = Modifier
                                .zIndex(
                                    if (playerTransition.fullPlayerDrawsInPlace) 1f else -1f,
                                )
                                .graphicsLayer {
                                    // Hidden recording sources must not inherit the animated input clip.
                                    translationY = fullPlayerHostTranslationY
                                },
                        )
                    }
                    PlayerSheetDragInputOverlay(
                        transition = playerTransition,
                        hasItem = true,
                        modifier = Modifier.zIndex(2f),
                        collapsedCornerRadius =
                            miniPlayerChrome?.cornerRadius ?: if (miniPlayerUsesNormalChrome) 18.dp else 32.dp,
                        liquidGlassActive =
                            miniPlayerChrome?.let { it.liquidGlassActive && it.backdrop != null } == true,
                    )
                    PlayerSheetMiniControlsInputOverlay(
                        transition = playerTransition,
                        hasItem = compactPlayback.currentItem != null,
                        normalChrome = miniPlayerUsesNormalChrome,
                        smallPlayerBar = renderedSmallPlayerBar,
                        onTogglePlayPause = viewModel::togglePlayPause,
                        onOpenQueue = { showQueue = true },
                        modifier = Modifier.zIndex(3f),
                    )
                    PlayerSheetContentOverlay(
                        transition = playerTransition,
                        miniPlayerContentLayer = miniPlayerContentLayer,
                        fullPlayerBackgroundLayer = fullPlayerBackgroundLayer,
                        fullPlayerContentLayer = fullPlayerContentLayer,
                        miniPlayerChrome = miniPlayerChrome,
                        miniPlayerInteractiveHighlight = miniPlayerInteractiveHighlight,
                        collapsedCornerRadius =
                            miniPlayerChrome?.cornerRadius ?: if (miniPlayerUsesNormalChrome) 18.dp else 32.dp,
                        floatingMiniPlayer = !miniPlayerUsesNormalChrome,
                        isDark = isDark,
                        immersiveArtwork = immersiveArtwork,
                    )
                    PlayerSheetArtworkOverlay(
                        playback = compactPlayback,
                        artworkState = artworkState,
                        transition = playerTransition,
                        collapsedCornerRadius = if (miniPlayerChrome?.style == BottomBarStyle.GLASS) {
                            if (settings.circularArtwork) miniPlayerChrome!!.artworkSize / 2
                            else miniPlayerChrome!!.glassArtworkCornerRadius
                        } else miniPlayerArtworkCornerRadius(
                            normalChrome = miniPlayerUsesNormalChrome,
                            smallPlayerBar = renderedSmallPlayerBar,
                            circular = settings.circularArtwork,
                        ),
                        enabled = sharedPlayerArtworkEnabled,
                        circularArtwork = settings.circularArtwork,
                        squareArtwork = squarePlayerArtwork,
                    )
                QueueSheetHost(
                    viewModel = viewModel,
                    playback = compactPlaybackState,
                    show = showQueue,
                    onDismiss = { showQueue = false },
                )
                PlaylistPickerOverlay(
                    tracks = playlistPickerTracks,
                    playlists = playlistState.playlists,
                    cloudPlaylists = if (cloudPlaylists.signedIn) cloudPlaylists.playlists else emptyList(),
                    onDismiss = {
                        playlistPickerTracks = null
                        playlistPickerOnAdded = null
                    },
                    onCreateRequestDismiss = {
                        playlistPickerTracks = null
                    },
                    onCreatePlaylist = { tracks ->
                        playlistCreateRequest = PlaylistCreateRequest(
                            tracks = tracks,
                            openAfterCreate = false,
                        )
                    },
                    onCloudPlaylistSelected = { cloudPlaylist, tracks ->
                        val trackIds = tracks.mapNotNull { it.contentUri.cloudSongId() }
                        if (trackIds.isEmpty() || trackIds.size != tracks.size) {
                            Toast.makeText(
                                context,
                                R.string.cloud_playlist_add_failed,
                                Toast.LENGTH_SHORT,
                            ).show()
                        } else {
                            rootScope.launch {
                                try {
                                    cloudMusic.addToPlaylist(cloudPlaylist.id, trackIds)
                                    Toast.makeText(
                                        context,
                                        resources.getString(R.string.playlist_added_to, cloudPlaylist.title),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    playlistPickerTracks = null
                                    val onAdded = playlistPickerOnAdded
                                    playlistPickerOnAdded = null
                                    onAdded?.invoke()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    Toast.makeText(
                                        context,
                                        R.string.cloud_playlist_add_failed,
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        }
                    },
                    onPlaylistSelected = { playlistId, tracks ->
                        val playlist = playlistState.playlists.firstOrNull { candidate ->
                            candidate.id == playlistId
                        }
                        if (
                            playlist != null &&
                            viewModel.addTracksToPlaylist(playlistId, tracks)
                        ) {
                            Toast.makeText(
                                context,
                                resources.getString(R.string.playlist_added_to, playlist.name),
                                Toast.LENGTH_SHORT,
                            ).show()
                            playlistPickerTracks = null
                            val onAdded = playlistPickerOnAdded
                            playlistPickerOnAdded = null
                            onAdded?.invoke()
                        }
                    },
                )
                val createRequest = playlistCreateRequest
                PlaylistNameDialog(
                    show = createRequest != null,
                    title = stringResource(R.string.playlist_create_title),
                    requestFocusOnShow = true,
                    onDismiss = {
                        val request = playlistCreateRequest
                        playlistCreateRequest = null
                        if (request != null && !request.openAfterCreate) {
                            playlistPickerTracks = request.tracks
                        }
                    },
                    onConfirm = createPlaylist@{ name ->
                        val request = playlistCreateRequest ?: return@createPlaylist
                        val playlistId = viewModel.createPlaylist(
                            name = name,
                            initialTracks = if (request.openAfterCreate) {
                                request.tracks
                            } else {
                                emptyList()
                            },
                        )
                        if (playlistId != null) {
                            playlistCreateRequest = null
                            if (request.openAfterCreate) {
                                openPlaylist(playlistId, request.detailParentRoute)
                            } else {
                                playlistPickerTracks = request.tracks
                            }
                        }
                    },
                )
            }
            }
        }
    }
        }
}
}

private fun playerSheetArtworkIsOffscreen(
    transition: com.milu.music.ui.component.playback.PlayerSheetTransitionState,
): Boolean = transition.separateArtworkOverlayReady &&
    !sharedArtworkTargetIsOnscreen(
        artworkBounds = transition.overlayFullArtworkBounds,
        viewportBounds = transition.fullPlayerBounds,
    )

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
