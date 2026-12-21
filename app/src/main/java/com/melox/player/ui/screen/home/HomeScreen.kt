package com.melox.player.ui.screen.home

import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.toImageVector
import com.melox.cloud.api.CloudPlaylist
import com.melox.cloud.api.RecommendationType
import com.melox.player.R
import com.melox.player.model.MusicTrack
import com.melox.player.ui.PlayerPagerNavigationSpringSpec
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import com.melox.player.ui.component.Icon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import com.melox.player.ui.component.LazyColumn
import com.melox.player.ui.component.PageCard
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.melox.player.ui.component.library.TrackArtwork
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import com.melox.player.ui.component.PreferenceArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.melox.player.ui.component.adjustPadding
import com.melox.player.ui.component.expandHorizontalScrollViewport
import com.melox.player.ui.component.home.HOME_RECOMMENDATION_ARTWORK_SIZE_PX
import com.melox.player.ui.component.home.loadHomeRecommendationReflection
import com.melox.player.ui.component.home.rememberHomeRecommendationReflection
import com.melox.player.ui.component.library.PlaybackArtworkFrame
import com.melox.player.ui.component.library.createArtworkCacheKey
import com.melox.player.ui.component.library.currentPlaceholderArtworkPalette
import com.melox.player.ui.component.library.extractArtworkColor
import com.melox.player.ui.component.library.getArtworkLoadResultFromMemoryCache
import com.melox.player.ui.component.library.loadArtworkBitmap
import com.melox.player.ui.component.library.loadPlaceholderArtworkBitmap
import com.melox.player.ui.component.library.rememberArtworkBitmapPixels
import com.melox.player.ui.component.library.rememberPlaceholderArtworkBitmap
import com.melox.player.ui.component.overScrollVertical
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import com.melox.player.ui.component.rememberHorizontalEdgeScroll
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.ProgressiveBlur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlurEffect
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import com.melox.player.ui.screen.playlist.CloudPlaylistCard
import com.melox.player.ui.screen.playlist.CloudPlaylistsState
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

data class HomeRecommendations(
    val tracks: List<MusicTrack>,
    val artworkTrackIds: Set<Long>,
)

@Composable
internal fun HomeScreen(
    cloudRecommendationController: CloudHomeRecommendationController,
    myCloudPlaylistsState: CloudPlaylistsState,
    blurEnabled: Boolean,
    onOpenPlaylists: () -> Unit,
    onOpenAccount: () -> Unit,
    onRecommendationClick: (MusicTrack, List<MusicTrack>) -> Unit,
    onRecommendationGestureActiveChanged: (Boolean) -> Unit,
    scrollBehavior: ScrollBehavior,
    listState: LazyListState,
    landscape: Boolean,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onCloudPlaylistClick: (CloudPlaylist) -> Unit = {},
    onSearchClick: () -> Unit = {},
    roamActive: Boolean = false,
    onRoamStart: (List<MusicTrack>) -> Unit = {},
    onPlayQueue: (List<MusicTrack>) -> Unit = {},
    onPlayHotChart: () -> Unit = {},
    hotChartLoading: Boolean = false,
    onPlayHeartMode: () -> Unit = {},
    heartLoading: Boolean = false,
    onPlaySimilar: () -> Unit = {},
    similarLoading: Boolean = false,
    onPlayCloudTracks: (List<MusicTrack>, Int) -> Unit = { _, _ -> },
) {
    val artworkSize = if (landscape) 240.dp else HomeRecommendationArtworkSize
    val layoutDirection = LocalLayoutDirection.current
    val cloudSongRadioController = rememberCloudSongRadio()
    val cloudPlaylistsController = rememberCloudRecommendedPlaylists()
    val cloudChartPlaylistsController = rememberCloudChartPlaylists()
    val newSongsController = rememberCloudHomeTrackRow("new_songs") { music ->
        music.newSongs(HomeTrackRowLimit)
    }
    val podcastController = rememberCloudHomeTrackRow("podcasts") { music ->
        music.podcasts(HomeTrackRowLimit)
    }
    val accountNickname = rememberCloudHomeAccountNickname()
    val cloudAccountKey = rememberCloudHomeAccountKey()
    val signedIn = cloudAccountKey.accountId != null
    val newSongsTracks = (newSongsController.state as? CloudSongRadioState.Loaded)
        ?.tracks.orEmpty()
    val podcastTracks = (podcastController.state as? CloudSongRadioState.Loaded)
        ?.tracks.orEmpty()
    val radarPlaylists = remember(myCloudPlaylistsState.playlists) {
        myCloudPlaylistsState.playlists.filter { "雷达" in it.title }
    }
    val cloudRecommendationState = cloudRecommendationController.state
    val cloudRecommendations = cloudRecommendationState as? CloudHomeRecommendationState.Loaded
    val recommendationTracks = cloudRecommendations?.tracks.orEmpty()
    val artworkTrackIds = remember(recommendationTracks) {
        recommendationTracks.mapTo(HashSet(), MusicTrack::id)
    }
    val recommendationTitleRes = when (cloudRecommendations?.type) {
        RecommendationType.NewChineseSongs -> R.string.cloud_home_new_chinese_songs
        RecommendationType.Daily -> R.string.cloud_home_daily_recommendations
        null -> R.string.home_recommendation_title
    }
    val currentOnRecommendationGestureActiveChanged by rememberUpdatedState(
        onRecommendationGestureActiveChanged,
    )
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior = scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = contentPadding.adjustPadding(
                top = { it + 12.dp },
                bottom = { it + 16.dp },
            ),
            overscrollEffect = null,
        ) {
        item(key = "home_greeting", contentType = "greeting") {
            HomeGreeting(
                nickname = accountNickname,
                onOpenAccount = onOpenAccount,
            )
        }
        item(key = "home_search_bar", contentType = "search") {
            HomeSearchBox(onClick = onSearchClick)
        }
        item(key = "home_quick_actions", contentType = "quick_actions") {
            val radioTracks = (cloudSongRadioController.state as? CloudSongRadioState.Loaded)
                ?.tracks.orEmpty()
            val radioLoading = cloudSongRadioController.state is CloudSongRadioState.Loading
            val dailyLoading = cloudRecommendationState is CloudHomeRecommendationState.Loading
            HomeQuickActionsRow(
                dailyLoading = dailyLoading,
                onDailyClick = {
                    when {
                        recommendationTracks.isNotEmpty() -> onPlayQueue(recommendationTracks)
                        cloudRecommendationState is CloudHomeRecommendationState.Failed ->
                            cloudRecommendationController.retry()
                    }
                },
                hotLoading = hotChartLoading,
                onHotClick = onPlayHotChart,
                heartLoading = heartLoading,
                onHeartClick = onPlayHeartMode,
                roamActive = roamActive,
                roamLoading = radioLoading,
                onRoamClick = {
                    when {
                        radioTracks.isNotEmpty() -> onRoamStart(radioTracks)
                        !radioLoading -> cloudSongRadioController.refresh()
                    }
                },
                onRadarClick = {
                    val radar = radarPlaylists.firstOrNull()
                    when {
                        radar != null -> onCloudPlaylistClick(radar)
                        !signedIn -> onOpenAccount()
                        else -> myCloudPlaylistsState.retry()
                    }
                },
                similarLoading = similarLoading,
                onSimilarClick = onPlaySimilar,
            )
        }
        item(key = "home_recommendation_title") {
            HomeSectionTitle(recommendationTitleRes)
        }
        when {
            recommendationTracks.isNotEmpty() -> item(key = "home_recommendations") {
                val pagerState = rememberPagerState(
                    pageCount = { recommendationTracks.size },
                )
                DisposableEffect(pagerState) {
                    onDispose {
                        currentOnRecommendationGestureActiveChanged(false)
                    }
                }
                val edgeScroll = rememberHorizontalEdgeScroll(
                    scrollState = pagerState,
                    snap = PagerDefaults.flingBehavior(
                        state = pagerState,
                        snapAnimationSpec = PlayerPagerNavigationSpringSpec,
                    ),
                    canHandoff = false,
                )
                HorizontalPager(
                    state = pagerState,
                    pageSize = PageSize.Fixed(artworkSize),
                    contentPadding = contentPadding.adjustPadding(
                        start = { it + HomeRecommendationHorizontalContentPadding },
                        top = { 0.dp },
                        end = { it + HomeRecommendationHorizontalContentPadding },
                        bottom = { 0.dp },
                    ),
                    flingBehavior = edgeScroll.flingBehavior,
                    pageSpacing = HomeRecommendationPageSpacing,
                    beyondViewportPageCount = HomeRecommendationPrefetchCount,
                    modifier = Modifier
                        .expandHorizontalScrollViewport(contentPadding)
                        .fillMaxWidth()
                        .padding(bottom = HomeRecommendationSectionBottomSpacing)
                        .height(artworkSize + HomeRecommendationInfoHeight)
                        .then(edgeScroll.modifier)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial,
                                )
                                currentOnRecommendationGestureActiveChanged(true)
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent(
                                            pass = PointerEventPass.Initial,
                                        )
                                        val change = event.changes.firstOrNull {
                                            it.id == down.id
                                        } ?: break
                                        if (!change.pressed) break
                                    }
                                } finally {
                                    currentOnRecommendationGestureActiveChanged(false)
                                }
                            }
                        },
                    overscrollEffect = null,
                    key = { page -> "$page-${recommendationTracks[page].contentUri}" },
                ) { page ->
                    val track = recommendationTracks[page]
                    HomeRecommendationCard(
                        track = track,
                        hasArtwork = track.id in artworkTrackIds,
                        artworkSize = artworkSize,
                        blurEnabled = blurEnabled,
                        onClick = {
                            onRecommendationClick(track, recommendationTracks)
                        },
                    )
                }
            }

            cloudRecommendationState is CloudHomeRecommendationState.Loading ->
                item(key = "home_recommendation_loading") {
                    HomeRecommendationLoadingState(artworkSize = artworkSize)
                }

            cloudRecommendationState is CloudHomeRecommendationState.Failed ->
                item(key = "home_recommendation_cloud_error") {
                    HomeRecommendationRetryCard(
                        onRetry = cloudRecommendationController::retry,
                    )
                }

            else -> item(key = "home_recommendation_empty") {
                HomeCloudSectionMessageCard(
                    title = stringResource(R.string.cloud_home_recommendations_empty),
                )
            }
        }

        if (newSongsTracks.isNotEmpty()) {
            item(key = "home_new_songs_title") {
                HomeSectionTitle(R.string.cloud_home_new_songs_title)
            }
            item(key = "home_new_songs") {
                HomeTrackCardRow(
                    tracks = newSongsTracks,
                    onTrackClick = onPlayCloudTracks,
                )
            }
        }

        item(key = "home_charts_title") {
            HomeSectionTitle(R.string.cloud_home_charts_title)
        }
        item(key = "home_charts") {
            when (val chartsState = cloudChartPlaylistsController.state) {
                CloudRecommendedPlaylistsState.Loading -> HomeCloudSectionLoadingCard()

                CloudRecommendedPlaylistsState.Failed -> HomeCloudSectionMessageCard(
                    title = stringResource(R.string.cloud_home_charts_failed),
                    description = stringResource(R.string.cloud_home_error_description),
                    actionLabel = stringResource(R.string.cloud_home_retry),
                    onAction = cloudChartPlaylistsController::retry,
                )

                is CloudRecommendedPlaylistsState.Loaded -> {
                    val charts = chartsState.playlists
                    if (charts.isEmpty()) {
                        HomeCloudSectionMessageCard(
                            title = stringResource(R.string.cloud_home_charts_empty),
                        )
                    } else {
                        HomeCloudPlaylistRow(
                            playlists = charts,
                            onCloudPlaylistClick = onCloudPlaylistClick,
                        )
                    }
                }
            }
        }

        item(key = "home_song_radio_title") {
            HomeSectionTitle(R.string.cloud_home_song_radio_title)
        }
        item(key = "home_song_radio") {
            when (val radioState = cloudSongRadioController.state) {
                CloudSongRadioState.Loading -> HomeCloudSectionLoadingCard()

                CloudSongRadioState.Failed -> HomeCloudSectionMessageCard(
                    title = stringResource(R.string.cloud_home_song_radio_failed),
                    description = stringResource(R.string.cloud_home_error_description),
                    actionLabel = stringResource(R.string.cloud_home_retry),
                    onAction = cloudSongRadioController::retry,
                )

                is CloudSongRadioState.Loaded -> {
                    val radioTracks = radioState.tracks
                    if (radioTracks.isEmpty()) {
                        HomeCloudSectionMessageCard(
                            title = stringResource(R.string.cloud_home_song_radio_empty),
                        )
                    } else {
                        HomeSongRadioCard(
                            tracks = radioTracks,
                            roamActive = roamActive,
                            onRoamStart = { onRoamStart(radioTracks) },
                            onRefresh = cloudSongRadioController::refresh,
                        )
                    }
                }
            }
        }

        item(key = "home_cloud_playlists_title") {
            HomeSectionTitle(R.string.cloud_home_recommended_playlists_title)
        }
        item(key = "home_cloud_playlists") {
            when (val playlistsState = cloudPlaylistsController.state) {
                CloudRecommendedPlaylistsState.Loading -> HomeCloudSectionLoadingCard()

                CloudRecommendedPlaylistsState.Failed -> HomeCloudSectionMessageCard(
                    title = stringResource(R.string.cloud_home_recommended_playlists_failed),
                    description = stringResource(R.string.cloud_home_error_description),
                    actionLabel = stringResource(R.string.cloud_home_retry),
                    onAction = cloudPlaylistsController::retry,
                )

                is CloudRecommendedPlaylistsState.Loaded -> {
                    val cloudPlaylists = playlistsState.playlists
                    if (cloudPlaylists.isEmpty()) {
                        HomeCloudSectionMessageCard(
                            title = stringResource(R.string.cloud_home_recommended_playlists_empty),
                        )
                    } else {
                        HomeCloudPlaylistRow(
                            playlists = cloudPlaylists,
                            onCloudPlaylistClick = onCloudPlaylistClick,
                        )
                    }
                }
            }
        }

        if (signedIn) {
            item(key = "home_my_cloud_playlists_title") {
                HomeCloudPlaylistsHeader(
                    title = stringResource(R.string.cloud_home_my_playlists_title),
                    actionLabel = stringResource(R.string.cloud_home_view_all),
                    onAction = onOpenPlaylists,
                )
            }
            item(key = "home_my_cloud_playlists") {
                val myPlaylists = myCloudPlaylistsState.playlists
                when {
                    myCloudPlaylistsState.loginExpired -> HomeCloudSectionMessageCard(
                        title = stringResource(R.string.cloud_playback_expired),
                        actionLabel = stringResource(R.string.cloud_playback_login),
                        onAction = onOpenAccount,
                    )
                    myCloudPlaylistsState.failed && myPlaylists.isEmpty() ->
                        HomeCloudSectionMessageCard(
                            title = stringResource(R.string.cloud_home_my_playlists_failed),
                            description = stringResource(R.string.cloud_home_error_description),
                            actionLabel = stringResource(R.string.cloud_home_retry),
                            onAction = myCloudPlaylistsState::retry,
                        )

                    !myCloudPlaylistsState.loaded && myPlaylists.isEmpty() ->
                        HomeCloudSectionLoadingCard()

                    myPlaylists.isEmpty() -> HomeCloudSectionMessageCard(
                        title = stringResource(R.string.cloud_home_my_playlists_empty),
                    )

                    else -> HomeCloudPlaylistRow(
                        playlists = myPlaylists,
                        onCloudPlaylistClick = onCloudPlaylistClick,
                    )
                }
            }
        }

        if (signedIn && radarPlaylists.isNotEmpty()) {
            item(key = "home_radar_title") {
                HomeSectionTitle(R.string.cloud_home_radar_title)
            }
            item(key = "home_radar") {
                HomeCloudPlaylistRow(
                    playlists = radarPlaylists,
                    onCloudPlaylistClick = onCloudPlaylistClick,
                )
            }
        }

        if (podcastTracks.isNotEmpty()) {
            item(key = "home_podcasts_title") {
                HomeSectionTitle(R.string.cloud_home_podcasts_title)
            }
            item(key = "home_podcasts") {
                HomeTrackCardRow(
                    tracks = podcastTracks,
                    onTrackClick = onPlayCloudTracks,
                )
            }
        }
    }
}
}

@Composable
private fun HomeCloudPlaylistRow(
    playlists: List<CloudPlaylist>,
    onCloudPlaylistClick: (CloudPlaylist) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = HomeRecommendationSectionBottomSpacing),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(
            items = playlists,
            key = { playlist -> playlist.id },
        ) { playlist ->
            CloudPlaylistCard(
                playlist = playlist,
                onClick = { onCloudPlaylistClick(playlist) },
                modifier = Modifier.width(HomeCloudPlaylistCardWidth),
            )
        }
    }
}

@Composable
private fun HomeCloudPlaylistsHeader(
    title: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 28.dp, top = 2.dp, end = 16.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MiuixTheme.textStyles.title4,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = actionLabel,
            modifier = Modifier
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onAction,
                )
                .padding(horizontal = 4.dp, vertical = 4.dp),
            style = MiuixTheme.textStyles.button,
            color = MiuixTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun HomeCloudSectionLoadingCard(
    modifier: Modifier = Modifier,
) {
    PageCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .padding(bottom = HomeRecommendationSectionBottomSpacing),
        cornerRadius = 20.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp),
            contentAlignment = Alignment.Center,
        ) {
            InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun HomeCloudSectionMessageCard(
    title: String,
    description: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    PageCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = 16.dp,
                end = 16.dp,
                bottom = HomeRecommendationSectionBottomSpacing,
            ),
        cornerRadius = 20.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
            )
            if (description != null) {
                Text(
                    text = description,
                    modifier = Modifier.padding(top = 4.dp),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        if (actionLabel != null && onAction != null) {
            HomeEmptyActionRow(
                label = actionLabel,
                onClick = onAction,
            )
        }
    }
}

@Composable
private fun HomeSearchBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PageCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp),
        cornerRadius = 20.dp,
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = MiuixIcons.Symbol.Search.toImageVector(),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = stringResource(R.string.cloud_search_home_hint),
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HomeGreeting(
    nickname: String?,
    onOpenAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
    val greetingRes = when {
        hour < 12 -> R.string.cloud_home_greeting_morning
        hour < 18 -> R.string.cloud_home_greeting_afternoon
        else -> R.string.cloud_home_greeting_evening
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 28.dp, top = 4.dp, end = 16.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(greetingRes),
            modifier = Modifier.weight(1f),
            style = MiuixTheme.textStyles.title1,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        PageCard(
            cornerRadius = 18.dp,
            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
            pressFeedbackType = PressFeedbackType.Sink,
            onClick = onOpenAccount,
        ) {
            Row(
                modifier = Modifier.widthIn(max = 148.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Profile.toImageVector(),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MiuixTheme.colorScheme.primary,
                )
                Text(
                    text = nickname?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.cloud_home_greeting_login),
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HomeQuickActionsRow(
    dailyLoading: Boolean,
    onDailyClick: () -> Unit,
    hotLoading: Boolean,
    onHotClick: () -> Unit,
    heartLoading: Boolean,
    onHeartClick: () -> Unit,
    roamActive: Boolean,
    roamLoading: Boolean,
    onRoamClick: () -> Unit,
    onRadarClick: () -> Unit,
    similarLoading: Boolean,
    onSimilarClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = HomeRecommendationSectionBottomSpacing),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "quick_daily", contentType = "quick") {
            HomeQuickActionCard(
                icon = MiuixIcons.Symbol.DailySelection.toImageVector(),
                gradient = QuickDailyColors,
                title = stringResource(R.string.cloud_home_quick_daily),
                summary = if (dailyLoading) {
                    stringResource(R.string.cloud_home_quick_loading)
                } else {
                    stringResource(R.string.cloud_home_quick_daily_summary)
                },
                onClick = onDailyClick,
            )
        }
        item(key = "quick_hot", contentType = "quick") {
            HomeQuickActionCard(
                icon = MiuixIcons.Symbol.Starred.toImageVector(),
                gradient = QuickHotColors,
                title = stringResource(R.string.cloud_home_quick_hot),
                summary = if (hotLoading) {
                    stringResource(R.string.cloud_home_quick_loading)
                } else {
                    stringResource(R.string.cloud_home_quick_hot_summary)
                },
                onClick = onHotClick,
            )
        }
        item(key = "quick_heart", contentType = "quick") {
            HomeQuickActionCard(
                icon = MiuixIcons.Symbol.FavoritesFill.toImageVector(),
                gradient = QuickHeartColors,
                title = stringResource(R.string.cloud_home_quick_heart),
                summary = if (heartLoading) {
                    stringResource(R.string.cloud_home_quick_loading)
                } else {
                    stringResource(R.string.cloud_home_quick_heart_summary)
                },
                onClick = onHeartClick,
            )
        }
        item(key = "quick_radar", contentType = "quick") {
            HomeQuickActionCard(
                icon = MiuixIcons.Symbol.Satellite.toImageVector(),
                gradient = QuickRadarColors,
                title = stringResource(R.string.cloud_home_quick_radar),
                summary = stringResource(R.string.cloud_home_quick_radar_summary),
                onClick = onRadarClick,
            )
        }
        item(key = "quick_roam", contentType = "quick") {
            HomeQuickActionCard(
                icon = MiuixIcons.Symbol.SoundWave.toImageVector(),
                gradient = QuickRoamColors,
                title = stringResource(R.string.cloud_home_quick_roam),
                summary = when {
                    roamActive -> stringResource(R.string.cloud_home_quick_roam_active)
                    roamLoading -> stringResource(R.string.cloud_home_quick_loading)
                    else -> stringResource(R.string.cloud_home_quick_roam_summary)
                },
                highlighted = roamActive,
                onClick = onRoamClick,
            )
        }
        item(key = "quick_similar", contentType = "quick") {
            HomeQuickActionCard(
                icon = MiuixIcons.Symbol.SimilarFilter.toImageVector(),
                gradient = QuickSimilarColors,
                title = stringResource(R.string.cloud_home_quick_similar),
                summary = if (similarLoading) {
                    stringResource(R.string.cloud_home_quick_loading)
                } else {
                    stringResource(R.string.cloud_home_quick_similar_summary)
                },
                onClick = onSimilarClick,
            )
        }
    }
}

@Composable
private fun HomeQuickActionCard(
    icon: ImageVector,
    gradient: List<Color>,
    title: String,
    summary: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
) {
    PageCard(
        modifier = modifier.width(HomeQuickActionCardWidth),
        cornerRadius = 20.dp,
        insideMargin = PaddingValues(0.dp),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(
                        brush = Brush.linearGradient(colors = gradient),
                        shape = RoundedCornerShape(12.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = Color.White,
                )
            }
            Text(
                text = title,
                modifier = Modifier.padding(top = 12.dp),
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.Medium,
                color = if (highlighted) {
                    MiuixTheme.colorScheme.primary
                } else {
                    MiuixTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = summary,
                modifier = Modifier.padding(top = 2.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = if (highlighted) {
                    MiuixTheme.colorScheme.primary
                } else {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HomeTrackCardRow(
    tracks: List<MusicTrack>,
    onTrackClick: (List<MusicTrack>, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = HomeRecommendationSectionBottomSpacing),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(
            items = tracks,
            key = { index, track -> "${track.contentUri}:$index" },
        ) { index, track ->
            val interactionSource = remember { MutableInteractionSource() }
            Column(
                modifier = Modifier
                    .width(HomeTrackCardWidth)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = { onTrackClick(tracks, index) },
                    ),
            ) {
                TrackArtwork(
                    contentUri = track.contentUri,
                    dateModifiedEpochSeconds = track.dateModifiedEpochSeconds,
                    fileSizeBytes = track.fileSizeBytes,
                    modifier = Modifier.size(HomeTrackCardWidth),
                    size = HomeTrackCardWidth,
                    cornerRadius = 16.dp,
                    showLoadingBackground = true,
                )
                Text(
                    text = track.title ?: stringResource(R.string.music_unknown_title),
                    modifier = Modifier.padding(top = 8.dp),
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artist ?: stringResource(R.string.music_unknown_artist),
                    modifier = Modifier.padding(top = 2.dp),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HomeSongRadioCard(
    tracks: List<MusicTrack>,
    roamActive: Boolean,
    onRoamStart: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val refreshInteractionSource = remember { MutableInteractionSource() }
    PageCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = 16.dp,
                end = 16.dp,
                bottom = HomeRecommendationSectionBottomSpacing,
            ),
        cornerRadius = 20.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.cloud_home_song_radio_title),
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (roamActive) {
                        stringResource(R.string.cloud_home_song_radio_description_active)
                    } else {
                        stringResource(R.string.cloud_home_song_radio_description, tracks.size)
                    },
                    modifier = Modifier.padding(top = 4.dp),
                    style = MiuixTheme.textStyles.body2,
                    color = if (roamActive) {
                        MiuixTheme.colorScheme.primary
                    } else {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = stringResource(R.string.cloud_home_song_radio_refresh),
                modifier = Modifier
                    .clickable(
                        interactionSource = refreshInteractionSource,
                        indication = null,
                        onClick = onRefresh,
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                style = MiuixTheme.textStyles.button,
                color = MiuixTheme.colorScheme.primary,
                maxLines = 1,
            )
        }
        HomeEmptyActionRow(
            label = stringResource(R.string.cloud_home_song_radio_play),
            onClick = onRoamStart,
        )
    }
}

@Composable
private fun HomeRecommendationLoadingState(
    modifier: Modifier = Modifier,
    artworkSize: Dp = HomeRecommendationArtworkSize,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = HomeRecommendationSectionBottomSpacing)
            .height(artworkSize + HomeRecommendationInfoHeight),
        contentAlignment = Alignment.Center,
    ) {
        InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurface)
    }
}

@Composable
private fun HomeRecommendationRetryCard(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PageCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = 16.dp,
                end = 16.dp,
                bottom = HomeRecommendationSectionBottomSpacing,
            ),
        cornerRadius = 20.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.cloud_home_error_title),
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.cloud_home_error_description),
                modifier = Modifier.padding(top = 4.dp),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        HomeEmptyActionRow(
            label = stringResource(R.string.cloud_home_retry),
            onClick = onRetry,
        )
    }
}

@Composable
internal fun HomeEmptyActionRow(
    label: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp))
        BasicComponent(
            insideMargin = PaddingValues(horizontal = 20.dp),
            onClick = onClick,
        ) {
            Text(
                text = label,
                style = MiuixTheme.textStyles.button,
                color = MiuixTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
internal fun HomeEmptyCardContent(
    imageVector: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(HomeEmptyCardContentHeight)
            .padding(horizontal = 20.dp),
    ) {
        Spacer(modifier = Modifier.weight(2f))
        Icon(
            imageVector = imageVector,
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = MiuixTheme.colorScheme.disabledOnSecondaryVariant,
        )
        Spacer(modifier = Modifier.weight(1f))
        Column {
            Text(
                text = title,
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Text(
                text = description,
                modifier = Modifier.padding(top = 4.dp),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Spacer(modifier = Modifier.weight(4f))
    }
}

internal fun homeInitialRecommendationCount(viewportWidth: Dp, landscape: Boolean = false): Int {
    val artworkSize = if (landscape) 240.dp else HomeRecommendationArtworkSize
    val pageViewportWidth = (viewportWidth - HomeRecommendationHorizontalContentPadding * 2)
        .coerceAtLeast(0.dp)
    val pageExtent = artworkSize + HomeRecommendationPageSpacing
    return ceil(
        ((pageViewportWidth + HomeRecommendationPageSpacing) / pageExtent).toDouble(),
    ).toInt()
        .coerceAtLeast(HomePriorityRecommendationCount)
        .plus(HomeRecommendationPrefetchCount)
}

@Composable
internal fun rememberHomeRecommendations(
    tracks: List<MusicTrack>,
    active: Boolean,
    initialRecommendationCount: Int,
    blurEnabled: Boolean,
): HomeRecommendations? {
    val context = LocalContext.current.applicationContext
    val placeholderPalette = currentPlaceholderArtworkPalette()
    val placeholderSizePx = with(LocalDensity.current) { HomeRecommendationArtworkSize.roundToPx() }
    val needsCachedReflection = blurEnabled && !isRuntimeShaderSupported()
    return rememberHomeRecommendationSelection(
        tracks = tracks,
        active = active,
        initialRecommendationCount = initialRecommendationCount,
        preparationKey = Triple(needsCachedReflection, placeholderPalette, placeholderSizePx),
        probeArtwork = { track ->
            val bitmap = loadArtworkBitmap(
                context = context,
                contentUri = track.contentUri,
                dateModifiedEpochSeconds = track.dateModifiedEpochSeconds,
                fileSizeBytes = track.fileSizeBytes,
                targetSizePx = HOME_RECOMMENDATION_ARTWORK_SIZE_PX,
                prefetch = !active,
            )
            if (bitmap != null) true else getArtworkLoadResultFromMemoryCache(
                createArtworkCacheKey(
                    contentUri = track.contentUri,
                    dateModifiedEpochSeconds = track.dateModifiedEpochSeconds,
                    fileSizeBytes = track.fileSizeBytes,
                    targetSizePx = HOME_RECOMMENDATION_ARTWORK_SIZE_PX,
                ),
            )?.let { it.value != null }
        },
        prepareTrack = { track, hasArtwork ->
            val bitmap = if (hasArtwork) {
                loadArtworkBitmap(
                    context = context,
                    contentUri = track.contentUri,
                    dateModifiedEpochSeconds = track.dateModifiedEpochSeconds,
                    fileSizeBytes = track.fileSizeBytes,
                    targetSizePx = HOME_RECOMMENDATION_ARTWORK_SIZE_PX,
                    prefetch = !active,
                )
            } else {
                loadPlaceholderArtworkBitmap(
                    context = context,
                    palette = placeholderPalette,
                    targetSizePx = placeholderSizePx,
                )
            }
            if (needsCachedReflection && bitmap != null) {
                loadHomeRecommendationReflection(
                    context = context,
                    contentUri = if (hasArtwork) {
                        track.contentUri
                    } else {
                        placeholderPalette.cacheKey
                    },
                    dateModifiedEpochSeconds = if (hasArtwork) track.dateModifiedEpochSeconds else 0L,
                    fileSizeBytes = if (hasArtwork) track.fileSizeBytes else 0L,
                    sourceBitmap = bitmap,
                )
            }
        },
    )
}

@Composable
internal fun rememberHomeRecommendationSelection(
    tracks: List<MusicTrack>,
    active: Boolean,
    initialRecommendationCount: Int,
    preparationKey: Any,
    probeArtwork: suspend (MusicTrack) -> Boolean?,
    prepareTrack: suspend (MusicTrack, Boolean) -> Unit,
): HomeRecommendations? {
    val recommendationSeed = rememberSaveable { Random.nextInt() }
    val loader = remember(recommendationSeed) { HomeRecommendationLoader(recommendationSeed) }
    val currentProbeArtwork by rememberUpdatedState(probeArtwork)
    val currentPrepareTrack by rememberUpdatedState(prepareTrack)
    val sources = remember(tracks) { homeRecommendationSources(tracks) }
    var selectionComplete by rememberSaveable { mutableStateOf(false) }
    var selectedTrackIds by rememberSaveable { mutableStateOf(LongArray(0)) }
    var artworkTrackIds by rememberSaveable { mutableStateOf(LongArray(0)) }
    val selectedTracks = remember(tracks, selectedTrackIds) {
        if (selectedTrackIds.isEmpty()) return@remember emptyList()
        val selectedIds = selectedTrackIds.toHashSet()
        val tracksById = HashMap<Long, MusicTrack>(selectedIds.size)
        for (track in tracks) {
            if (track.id in selectedIds) tracksById[track.id] = track
        }
        buildList { for (id in selectedTrackIds) tracksById[id]?.let(::add) }
    }
    val artworkIds = remember(artworkTrackIds) { artworkTrackIds.toSet() }

    val preparationCount = if (active) initialRecommendationCount else {
        (initialRecommendationCount - HomeRecommendationPrefetchCount)
            .coerceAtLeast(HomePriorityRecommendationCount)
    }
    LaunchedEffect(sources, preparationKey, preparationCount) {
        if (tracks.isEmpty()) return@LaunchedEffect
        val probe = currentProbeArtwork
        val prepare = currentPrepareTrack
        val selected = withContext(Dispatchers.Default) {
            val selection = if (selectionComplete) {
                HomeRecommendationSelection(selectedTracks, artworkIds)
            } else {
                loader.select(
                    tracks = tracks,
                    count = HomeRecommendationLimit,
                    probeBatchSize = HomeRecommendationProbeBatchSize,
                    currentSources = sources,
                    probeArtwork = probe,
                )
            }
            coroutineScope {
                // Warm the visible cards; the rest prepare as they enter the carousel.
                selection.tracks.take(preparationCount).map { track ->
                    async { prepare(track, track.id in selection.artworkTrackIds) }
                }.awaitAll()
            }
            selection
        }
        currentCoroutineContext().ensureActive()
        val newTrackIds = LongArray(selected.tracks.size) { selected.tracks[it].id }
        if (!selectedTrackIds.contentEquals(newTrackIds)) selectedTrackIds = newTrackIds
        if (artworkIds != selected.artworkTrackIds) artworkTrackIds = selected.artworkTrackIds.toLongArray()
        selectionComplete = true
    }

    return when {
        tracks.isEmpty() -> HomeRecommendations(emptyList(), emptySet())
        !selectionComplete -> null
        else -> remember(selectedTracks, artworkIds) { HomeRecommendations(selectedTracks, artworkIds) }
    }
}

@Composable
internal fun HomeSectionTitle(
    stringRes: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    topPadding: Dp = 2.dp,
    endPadding: Dp = 16.dp,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(start = 28.dp, top = topPadding, end = endPadding, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(stringRes),
            modifier = Modifier.weight(1f),
            style = MiuixTheme.textStyles.title4,
            fontWeight = FontWeight.Medium,
        )
        if (onClick != null) {
            PreferenceArrow(
                contentDescription = stringResource(stringRes),
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        }
    }
}

@Composable
private fun HomeRecommendationCard(
    track: MusicTrack,
    hasArtwork: Boolean,
    artworkSize: Dp,
    blurEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val artwork = if (hasArtwork) rememberArtworkBitmapPixels(
        contentUri = track.contentUri,
        dateModifiedEpochSeconds = track.dateModifiedEpochSeconds,
        fileSizeBytes = track.fileSizeBytes,
        targetSizePx = HOME_RECOMMENDATION_ARTWORK_SIZE_PX,
    ) else rememberPlaceholderArtworkBitmap(artworkSize)
    val placeholderPalette = currentPlaceholderArtworkPalette()
    val useProgressiveBlur = blurEnabled && isRuntimeShaderSupported()
    val blurredArtwork = rememberHomeRecommendationReflection(
        contentUri = if (hasArtwork) track.contentUri else placeholderPalette.cacheKey,
        dateModifiedEpochSeconds = if (hasArtwork) track.dateModifiedEpochSeconds else 0L,
        fileSizeBytes = if (hasArtwork) track.fileSizeBytes else 0L,
        sourceBitmap = artwork,
        enabled = blurEnabled && !useProgressiveBlur,
    )
    val informationColor = remember(artwork) {
        artwork
            ?.extractArtworkColor()
            ?.let { color -> lerp(color, Color.Black, 0.48f) }
            ?: Color.Black
    }
    val artworkAvailable = artwork != null
    val reflectionAvailable = useProgressiveBlur || blurredArtwork != null
    if (
        !homeRecommendationCardReady(
            blurEnabled = blurEnabled,
            artworkAvailable = artworkAvailable,
            reflectionAvailable = reflectionAvailable,
        )
    ) {
        Box(
            modifier = modifier
                .width(artworkSize)
                .height(artworkSize + HomeRecommendationInfoHeight),
        )
        return
    }
    Card(
        modifier = modifier
            .width(artworkSize)
            .height(artworkSize + HomeRecommendationInfoHeight),
        cornerRadius = HomeRecommendationCardCornerRadius,
        insideMargin = PaddingValues(0.dp),
        colors = CardDefaults.defaultColors(
            color = informationColor,
            contentColor = Color.White,
        ),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds(),
        ) {
            if (
                homeRecommendationUsesReflection(
                    blurEnabled = blurEnabled,
                    artworkAvailable = artworkAvailable,
                    reflectionAvailable = reflectionAvailable,
                )
            ) {
                HomeRecommendationExtendedArtwork(
                    clearArtwork = checkNotNull(artwork),
                    blurredArtwork = blurredArtwork,
                    clearArtworkHeight = artworkSize,
                    backgroundColor = informationColor,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                PlaybackArtworkFrame(
                    bitmap = artwork,
                    size = artworkSize,
                    cornerRadius = 0.dp,
                    modifier = Modifier.align(Alignment.TopStart),
                )
            }
            HomeRecommendationMetadata(
                track = track,
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }
    }
}

@Composable
private fun HomeRecommendationMetadata(
    track: MusicTrack,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = HomeRecommendationMetadataHorizontalPadding,
                end = HomeRecommendationMetadataHorizontalPadding,
                bottom = HomeRecommendationMetadataBottomPadding,
            ),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = track.title ?: stringResource(R.string.music_unknown_title),
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = track.artist ?: stringResource(R.string.music_unknown_artist),
            style = MiuixTheme.textStyles.footnote1,
            color = Color.White.copy(alpha = 0.68f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HomeRecommendationExtendedArtwork(
    clearArtwork: Bitmap,
    blurredArtwork: Bitmap?,
    clearArtworkHeight: Dp,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
) {
    val backdrop = if (blurredArtwork == null) rememberLayerBackdrop(backgroundColor = backgroundColor) else null
    val artwork = Modifier.drawWithCache {
        val clearHeight = clearArtworkHeight.toPx()
        val clearRect = homeRecommendationCropPlacement(
            sourceWidth = clearArtwork.width,
            sourceHeight = clearArtwork.height,
            destinationWidth = size.width,
            destinationHeight = clearHeight,
        ).toRectF()
        val extensionArtwork = blurredArtwork ?: clearArtwork
        val extensionCrop = if (blurredArtwork == null) clearRect else {
            homeRecommendationCropPlacement(
                sourceWidth = extensionArtwork.width,
                sourceHeight = extensionArtwork.height,
                destinationWidth = size.width,
                destinationHeight = clearHeight,
            ).toRectF()
        }
        val seam = clearHeight.toInt().toFloat()
        val bottomRow = homeRecommendationBottomEdgeRow(
            sourceHeight = extensionArtwork.height,
            cropTop = extensionCrop.top,
            cropHeight = extensionCrop.height(),
            visibleBottom = seam,
        )
        val extensionSource = Rect(0, bottomRow, extensionArtwork.width, bottomRow + 1)
        val extensionDestination = RectF(extensionCrop.left, seam, extensionCrop.right, size.height)
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val extensionShade = if (backdrop != null && size.height > seam) Paint().apply {
            shader = LinearGradient(0f, seam, 0f, size.height, 0x00000000, 0x7A000000, Shader.TileMode.CLAMP)
        } else null
        onDrawBehind {
            drawIntoCanvas { composeCanvas ->
                val canvas = composeCanvas.nativeCanvas
                val coverSave = canvas.save()
                canvas.clipRect(0f, 0f, size.width, seam)
                canvas.drawBitmap(clearArtwork, null, clearRect, bitmapPaint)
                canvas.restoreToCount(coverSave)
                canvas.drawBitmap(extensionArtwork, extensionSource, extensionDestination, bitmapPaint)
                if (extensionShade != null) {
                    canvas.drawRect(0f, seam, size.width, size.height, extensionShade)
                }
            }
        }
    }
    if (backdrop == null) {
        Spacer(modifier.then(artwork))
    } else {
        val cardHeight = clearArtworkHeight + HomeRecommendationInfoHeight
        val gradient = remember(cardHeight) {
            val progressiveHeight = HomeRecommendationInfoHeight + 16.dp
            val endFraction = 1f - progressiveHeight / cardHeight
            ProgressiveBlur.Top.copy(
                startFraction = 1f,
                endFraction = (endFraction * 100f).roundToInt() / 100f,
            )
        }
        val clearEdgeMask = remember(cardHeight, gradient) {
            val start = gradient.endFraction
            val span = 16.dp / cardHeight
            Brush.verticalGradient(
                start to Color.Transparent,
                (start + span * 0.25f) to Color.Black.copy(alpha = 0.15625f),
                (start + span * 0.5f) to Color.Black.copy(alpha = 0.5f),
                (start + span * 0.75f) to Color.Black.copy(alpha = 0.84375f),
                (start + span) to Color.Black,
            )
        }
        Box(modifier) {
            Spacer(Modifier.matchParentSize().layerBackdrop(backdrop).then(artwork))
            Spacer(
                Modifier.matchParentSize().drawBackdrop(
                    backdrop = backdrop,
                    shape = { RectangleShape },
                    effects = { progressiveTextureBlurEffect(blurRadiusX = 50f, gradient = gradient) },
                    progressiveGradient = gradient,
                    // Let the original artwork show through near the clear end of the blur.
                    onDrawFront = { drawRect(clearEdgeMask, blendMode = BlendMode.DstIn) },
                ),
            )
        }
    }
}

internal fun homeRecommendationBottomEdgeRow(
    sourceHeight: Int,
    cropTop: Float,
    cropHeight: Float,
    visibleBottom: Float,
): Int = (ceil((visibleBottom - cropTop) / cropHeight.coerceAtLeast(1f) * sourceHeight).toInt() - 1)
    .coerceIn(0, sourceHeight - 1)

internal data class HomeRecommendationCropPlacement(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    fun toRectF(): RectF = RectF(
        left.toInt().toFloat(),
        top.toInt().toFloat(),
        (left + width).toInt().toFloat(),
        (top + height).toInt().toFloat(),
    )
}

internal fun homeRecommendationCropPlacement(
    sourceWidth: Int,
    sourceHeight: Int,
    destinationWidth: Float,
    destinationHeight: Float,
): HomeRecommendationCropPlacement {
    val scale = max(
        destinationWidth / sourceWidth.coerceAtLeast(1),
        destinationHeight / sourceHeight.coerceAtLeast(1),
    )
    val scaledWidth = sourceWidth * scale
    val scaledHeight = sourceHeight * scale
    return HomeRecommendationCropPlacement(
        left = (destinationWidth - scaledWidth) / 2f,
        top = (destinationHeight - scaledHeight) / 2f,
        width = scaledWidth,
        height = scaledHeight,
    )
}

internal fun homeRecommendationUsesReflection(
    blurEnabled: Boolean,
    artworkAvailable: Boolean,
    reflectionAvailable: Boolean,
): Boolean = blurEnabled && artworkAvailable && reflectionAvailable

internal fun homeRecommendationCardReady(
    blurEnabled: Boolean,
    artworkAvailable: Boolean,
    reflectionAvailable: Boolean,
): Boolean = artworkAvailable && (!blurEnabled || reflectionAvailable)

private const val HomePriorityRecommendationCount = 2
private const val HomeRecommendationLimit = 30
private const val HomeRecommendationProbeBatchSize = 8
private const val HomeRecommendationPrefetchCount = 2
private val HomeRecommendationArtworkSize = 220.dp
private val HomeRecommendationCardCornerRadius = 20.dp
private val HomeRecommendationPageSpacing = 12.dp
private val HomeRecommendationHorizontalContentPadding = 16.dp
private val HomeRecommendationInfoHeight = 70.dp
private val HomeRecommendationMetadataHorizontalPadding = 18.dp
private val HomeRecommendationMetadataBottomPadding = 14.dp
internal val HomeSectionSpacing = 32.dp
private val HomeRecommendationSectionBottomSpacing = 14.dp
private val HomeEmptyCardContentHeight = 160.dp
private val HomeCloudPlaylistCardWidth = 148.dp
private val HomeQuickActionCardWidth = 152.dp
private val HomeTrackCardWidth = 128.dp
private const val HomeTrackRowLimit = 12
private val QuickDailyColors = listOf(Color(0xFFFF5B8A), Color(0xFFFF3147))
private val QuickHotColors = listOf(Color(0xFFFFA14A), Color(0xFFFF5A36))
private val QuickHeartColors = listOf(Color(0xFFFF6EAC), Color(0xFF9B5DE5))
private val QuickRoamColors = listOf(Color(0xFF26C6DA), Color(0xFF4285F4))
private val QuickRadarColors = listOf(Color(0xFF6B7BFF), Color(0xFF8C52FF))
private val QuickSimilarColors = listOf(Color(0xFF58C9A3), Color(0xFF159D9A))
