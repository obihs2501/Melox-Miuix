package com.milu.music.ui.screen.home

import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.toImageVector
import com.milu.cloud.api.CloudHomeAction
import com.milu.cloud.api.CloudHomeActionKind
import com.milu.cloud.api.CloudHomeBlockKind
import com.milu.cloud.api.CloudPlaylist
import com.milu.cloud.api.CloudStyleTag
import com.milu.cloud.api.RecommendationType
import com.milu.music.R
import com.milu.music.cloud.toMusicTrack
import com.milu.music.model.MusicTrack
import com.milu.music.ui.PlayerPagerNavigationSpringSpec
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.milu.music.ui.component.Icon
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.PageCard
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import com.milu.music.ui.component.library.CloudPlaylistArtwork
import com.milu.music.ui.component.library.TrackArtwork
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import com.milu.music.ui.component.PreferenceArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.home.HOME_RECOMMENDATION_ARTWORK_SIZE_PX
import com.milu.music.ui.component.home.loadHomeRecommendationReflection
import com.milu.music.ui.component.library.createArtworkCacheKey
import com.milu.music.ui.component.library.currentPlaceholderArtworkPalette
import com.milu.music.ui.component.library.getArtworkLoadResultFromMemoryCache
import com.milu.music.ui.component.library.loadArtworkBitmap
import com.milu.music.ui.component.library.loadPlaceholderArtworkBitmap
import com.milu.music.ui.component.overScrollVertical
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import com.milu.music.ui.component.rememberHorizontalEdgeScroll
import com.milu.music.ui.screen.playlist.CloudPlaylistsState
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
    onOpenRecommendations: () -> Unit = {},
    onOpenRadar: () -> Unit = {},
    onOpenHomeList: (CloudHomeListKind, String, Long) -> Unit = { _, _, _ -> },
) {
    val homeBlocksController = rememberCloudHomeBlocks()
    val cloudSongRadioController = rememberCloudSongRadio()
    val cloudPlaylistsController = rememberCloudRecommendedPlaylists()
    val cloudChartPlaylistsController = rememberCloudChartPlaylists()
    val podcastController = rememberCloudHomeTrackRow("podcasts") { music ->
        music.podcasts(HomeTrackRowLimit)
    }
    val cloudRecommendationState = cloudRecommendationController.state
    val cloudRecommendations = cloudRecommendationState as? CloudHomeRecommendationState.Loaded
    val recommendationTracks = cloudRecommendations?.tracks.orEmpty()
    val recommendationTitleRes = when (cloudRecommendations?.type) {
        RecommendationType.NewChineseSongs -> R.string.cloud_home_new_chinese_songs
        RecommendationType.Daily -> R.string.cloud_home_daily_recommendations
        null -> R.string.home_recommendation_title
    }
    val radioState = cloudSongRadioController.state
    val radioTracks = (radioState as? CloudSongRadioState.Loaded)?.tracks.orEmpty()
    val radioLoading = radioState is CloudSongRadioState.Loading
    val podcastTracks = (podcastController.state as? CloudSongRadioState.Loaded)
        ?.tracks.orEmpty()
    val startRoam: () -> Unit = {
        when {
            radioTracks.isNotEmpty() -> onRoamStart(radioTracks)
            !radioLoading -> cloudSongRadioController.refresh()
        }
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior = scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = contentPadding.adjustPadding(
                top = { it + 8.dp },
                bottom = { it + 24.dp },
            ),
            overscrollEffect = null,
        ) {
            item(key = "home_hero", contentType = "hero") {
                HomeHeroCards(
                    roamActive = roamActive,
                    roamLoading = radioLoading,
                    onRoamClick = startRoam,
                    onRadarClick = onOpenRadar,
                )
            }
            when (val blocksState = homeBlocksController.state) {
                CloudHomeBlocksState.Loading -> item(key = "home_blocks_loading") {
                    HomeCloudSectionLoadingCard()
                }

                CloudHomeBlocksState.Failed -> {
                    item(key = "home_fallback_daily_title") {
                        HomeSectionTitle(recommendationTitleRes)
                    }
                    when {
                        recommendationTracks.isNotEmpty() -> item(key = "home_fallback_daily") {
                            HomeTrackColumns(
                                tracks = recommendationTracks,
                                onTrackClick = { index ->
                                    recommendationTracks.getOrNull(index)?.let { track ->
                                        onRecommendationClick(track, recommendationTracks)
                                    }
                                },
                            )
                        }
                        cloudRecommendationState is CloudHomeRecommendationState.Loading ->
                            item(key = "home_fallback_daily_loading") { HomeCloudSectionLoadingCard() }
                        cloudRecommendationState is CloudHomeRecommendationState.Failed ->
                            item(key = "home_fallback_daily_failed") {
                                HomeRecommendationRetryCard(onRetry = cloudRecommendationController::retry)
                            }
                        else -> item(key = "home_fallback_daily_empty") {
                            HomeCloudSectionMessageCard(
                                title = stringResource(R.string.cloud_home_recommendations_empty),
                            )
                        }
                    }
                    if (radioTracks.isNotEmpty()) {
                        item(key = "home_fallback_radio_title") {
                            HomeSectionTitle(
                                stringRes = R.string.cloud_home_song_radio_title,
                                trailingText = stringResource(R.string.cloud_home_song_radio_refresh),
                                onTrailingClick = cloudSongRadioController::refresh,
                            )
                        }
                        item(key = "home_fallback_radio") {
                            HomeTrackColumns(
                                tracks = radioTracks,
                                onTrackClick = { index ->
                                    val rotated = radioTracks.drop(index) + radioTracks.take(index)
                                    if (rotated.isNotEmpty()) onRoamStart(rotated)
                                },
                            )
                        }
                    }
                    item(key = "home_fallback_charts_title") {
                        HomeSectionTitle(R.string.cloud_home_charts_title)
                    }
                    item(key = "home_fallback_charts") {
                        when (val chartsState = cloudChartPlaylistsController.state) {
                            CloudRecommendedPlaylistsState.Loading -> HomeCloudSectionLoadingCard()
                            CloudRecommendedPlaylistsState.Failed -> HomeCloudSectionMessageCard(
                                title = stringResource(R.string.cloud_home_charts_failed),
                                description = stringResource(R.string.cloud_home_error_description),
                                actionLabel = stringResource(R.string.cloud_home_retry),
                                onAction = cloudChartPlaylistsController::retry,
                            )
                            is CloudRecommendedPlaylistsState.Loaded -> {
                                if (chartsState.playlists.isEmpty()) {
                                    HomeCloudSectionMessageCard(
                                        title = stringResource(R.string.cloud_home_charts_empty),
                                    )
                                } else {
                                    HomeCollectionRow(
                                        playlists = chartsState.playlists,
                                        onCloudPlaylistClick = onCloudPlaylistClick,
                                    )
                                }
                            }
                        }
                    }
                    item(key = "home_fallback_playlists_title") {
                        HomeSectionTitle(R.string.cloud_home_recommended_playlists_title)
                    }
                    item(key = "home_fallback_playlists") {
                        when (val playlistsState = cloudPlaylistsController.state) {
                            CloudRecommendedPlaylistsState.Loading -> HomeCloudSectionLoadingCard()
                            CloudRecommendedPlaylistsState.Failed -> HomeCloudSectionMessageCard(
                                title = stringResource(R.string.cloud_home_recommended_playlists_failed),
                                description = stringResource(R.string.cloud_home_error_description),
                                actionLabel = stringResource(R.string.cloud_home_retry),
                                onAction = cloudPlaylistsController::retry,
                            )
                            is CloudRecommendedPlaylistsState.Loaded -> {
                                if (playlistsState.playlists.isEmpty()) {
                                    HomeCloudSectionMessageCard(
                                        title = stringResource(R.string.cloud_home_recommended_playlists_empty),
                                    )
                                } else {
                                    HomeCollectionRow(
                                        playlists = playlistsState.playlists,
                                        onCloudPlaylistClick = onCloudPlaylistClick,
                                    )
                                }
                            }
                        }
                    }
                    if (podcastTracks.isNotEmpty()) {
                        item(key = "home_fallback_podcasts_title") {
                            HomeSectionTitle(R.string.cloud_home_podcasts_title)
                        }
                        item(key = "home_fallback_podcasts") {
                            HomeTrackColumns(
                                tracks = podcastTracks,
                                onTrackClick = { index -> onPlayCloudTracks(podcastTracks, index) },
                            )
                        }
                    }
                }

                is CloudHomeBlocksState.Loaded -> {
                    val blocks = blocksState.blocks
                    val dragon = blocks.firstOrNull { it.kind == CloudHomeBlockKind.DragonBall }
                    if (dragon != null && dragon.actions.isNotEmpty()) {
                        item(key = "home_dragon_ball", contentType = "dragon_ball") {
                            HomeDragonBallRow(
                                actions = dragon.actions,
                                dailyLoading = cloudRecommendationState is CloudHomeRecommendationState.Loading,
                                heartLoading = heartLoading,
                                similarLoading = similarLoading,
                                roamLoading = radioLoading,
                                roamActive = roamActive,
                                onDailyClick = onOpenRecommendations,
                                onRoamClick = startRoam,
                                onRadarClick = onOpenRadar,
                                onHeartClick = onPlayHeartMode,
                                onSimilarClick = onPlaySimilar,
                                onPlaylistsClick = {
                                    onOpenHomeList(CloudHomeListKind.Playlists, "推荐歌单", 0L)
                                },
                                onChartsClick = {
                                    onOpenHomeList(CloudHomeListKind.Charts, "排行榜", 0L)
                                },
                            )
                        }
                    }
                    blocks
                        .filter { it.kind != CloudHomeBlockKind.DragonBall }
                        .forEachIndexed { index, block ->
                            val keyPrefix = "home_block_${block.code}_$index"
                            when (block.kind) {
                                CloudHomeBlockKind.Styles -> {
                                    if (block.tags.isNotEmpty()) {
                                        item(key = "${keyPrefix}_title") {
                                            HomeSectionTitleText(
                                                title = block.title ?: "试试这些？你可能感兴趣的",
                                            )
                                        }
                                        item(key = "${keyPrefix}_tags") {
                                            HomeStyleTagsRow(
                                                tags = block.tags,
                                                onTagClick = { tag ->
                                                    onOpenHomeList(CloudHomeListKind.Style, tag.name, tag.id)
                                                },
                                            )
                                        }
                                    }
                                }

                                CloudHomeBlockKind.Playlists -> {
                                    if (block.playlists.isNotEmpty()) {
                                        val isRadar = block.title?.contains("雷达") == true ||
                                            block.playlists.any { "雷达" in it.title }
                                        item(key = "${keyPrefix}_title") {
                                            HomeSectionTitleText(
                                                title = block.title ?: if (isRadar) "雷达歌单" else "推荐歌单",
                                                trailingText = "更多 >",
                                                onTrailingClick = {
                                                    if (isRadar) {
                                                        onOpenRadar()
                                                    } else {
                                                        onOpenHomeList(
                                                            CloudHomeListKind.Playlists,
                                                            block.title ?: "推荐歌单",
                                                            0L,
                                                        )
                                                    }
                                                },
                                            )
                                        }
                                        item(key = "${keyPrefix}_row") {
                                            HomeCollectionRow(
                                                playlists = block.playlists,
                                                onCloudPlaylistClick = onCloudPlaylistClick,
                                            )
                                        }
                                    }
                                }

                                CloudHomeBlockKind.Songs -> {
                                    if (block.tracks.isNotEmpty()) {
                                        val tracks = block.tracks.map { it.toMusicTrack() }
                                        item(key = "${keyPrefix}_title") {
                                            HomeSectionTitleText(title = block.title ?: "推荐歌曲")
                                        }
                                        item(key = "${keyPrefix}_row") {
                                            HomeTrackColumns(
                                                tracks = tracks,
                                                onTrackClick = { trackIndex ->
                                                    onPlayCloudTracks(tracks, trackIndex)
                                                },
                                            )
                                        }
                                    }
                                }

                                CloudHomeBlockKind.Podcasts -> {
                                    if (block.tracks.isNotEmpty()) {
                                        val tracks = block.tracks.map { it.toMusicTrack() }
                                        item(key = "${keyPrefix}_title") {
                                            HomeSectionTitleText(
                                                title = block.title ?: "热门播客",
                                                trailingText = block.moreLabel?.let { "$it >" },
                                                onTrailingClick = {
                                                    onOpenHomeList(
                                                        CloudHomeListKind.Podcasts,
                                                        block.title ?: "热门播客",
                                                        0L,
                                                    )
                                                },
                                            )
                                        }
                                        item(key = "${keyPrefix}_row") {
                                            HomeTrackColumns(
                                                tracks = tracks,
                                                onTrackClick = { trackIndex ->
                                                    onPlayCloudTracks(tracks, trackIndex)
                                                },
                                            )
                                        }
                                    }
                                }

                                CloudHomeBlockKind.DragonBall -> Unit
                            }
                        }
                }
            }
        }
    }
}

@Composable
private fun HomeHeroCards(
    roamActive: Boolean,
    roamLoading: Boolean,
    onRoamClick: () -> Unit,
    onRadarClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HomeHeroCard(
            title = stringResource(R.string.cloud_home_quick_roam),
            subtitle = when {
                roamActive -> stringResource(R.string.cloud_home_quick_roam_active)
                roamLoading -> stringResource(R.string.cloud_home_quick_loading)
                else -> stringResource(R.string.cloud_home_quick_roam_summary)
            },
            symbol = MiuixIcons.Symbol.SoundWave.toImageVector(),
            colors = QuickRoamColors,
            loading = roamLoading && !roamActive,
            highlighted = roamActive,
            onClick = onRoamClick,
            modifier = Modifier.weight(1f),
        )
        HomeHeroCard(
            title = stringResource(R.string.cloud_home_quick_radar),
            subtitle = "每日更新 · 专属推荐",
            symbol = MiuixIcons.Symbol.Satellite.toImageVector(),
            colors = QuickRadarColors,
            loading = false,
            highlighted = false,
            onClick = onRadarClick,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun HomeHeroCard(
    title: String,
    subtitle: String,
    symbol: ImageVector,
    colors: List<Color>,
    loading: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .height(118.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(colors = colors))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Icon(
            imageVector = symbol,
            contentDescription = null,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 10.dp, end = 10.dp)
                .size(64.dp),
            tint = Color.White.copy(alpha = 0.24f),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(14.dp),
        ) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.title4.copy(fontSize = 18.sp),
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                modifier = Modifier.padding(top = 3.dp),
                style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp, lineHeight = 16.sp),
                color = Color.White.copy(alpha = if (highlighted) 0.98f else 0.82f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (loading) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
                    .size(22.dp),
                contentAlignment = Alignment.Center,
            ) {
                InfiniteProgressIndicator(color = Color.White)
            }
        }
    }
}

private data class HomeDragonBallEntry(
    val title: String,
    val symbol: ImageVector,
    val loading: Boolean,
    val highlighted: Boolean,
    val onClick: () -> Unit,
)

@Composable
private fun HomeDragonBallRow(
    actions: List<CloudHomeAction>,
    dailyLoading: Boolean,
    heartLoading: Boolean,
    similarLoading: Boolean,
    roamLoading: Boolean,
    roamActive: Boolean,
    onDailyClick: () -> Unit,
    onRoamClick: () -> Unit,
    onRadarClick: () -> Unit,
    onHeartClick: () -> Unit,
    onSimilarClick: () -> Unit,
    onPlaylistsClick: () -> Unit,
    onChartsClick: () -> Unit,
) {
    val entries = actions.mapNotNull { action ->
        val symbol: ImageVector
        val loading: Boolean
        val highlighted: Boolean
        val onClick: () -> Unit
        when (action.kind) {
            CloudHomeActionKind.Daily -> {
                symbol = MiuixIcons.Symbol.DailySelection.toImageVector()
                loading = dailyLoading; highlighted = false; onClick = onDailyClick
            }
            CloudHomeActionKind.Roam -> {
                symbol = MiuixIcons.Symbol.SoundWave.toImageVector()
                loading = roamLoading && !roamActive; highlighted = roamActive; onClick = onRoamClick
            }
            CloudHomeActionKind.Radar -> {
                symbol = MiuixIcons.Symbol.Satellite.toImageVector()
                loading = false; highlighted = false; onClick = onRadarClick
            }
            CloudHomeActionKind.Heart -> {
                symbol = MiuixIcons.Symbol.FavoritesFill.toImageVector()
                loading = heartLoading; highlighted = false; onClick = onHeartClick
            }
            CloudHomeActionKind.Similar -> {
                symbol = MiuixIcons.Symbol.SimilarFilter.toImageVector()
                loading = similarLoading; highlighted = false; onClick = onSimilarClick
            }
            CloudHomeActionKind.Playlists -> {
                symbol = MiuixIcons.Symbol.Music1.toImageVector()
                loading = false; highlighted = false; onClick = onPlaylistsClick
            }
            CloudHomeActionKind.Charts -> {
                symbol = MiuixIcons.Symbol.Starred.toImageVector()
                loading = false; highlighted = false; onClick = onChartsClick
            }
            CloudHomeActionKind.Other -> return@mapNotNull null
        }
        HomeDragonBallEntry(action.title, symbol, loading, highlighted, onClick)
    }.distinctBy { it.title }
    if (entries.isEmpty()) return
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 18.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        itemsIndexed(
            items = entries,
            key = { _, entry -> entry.title },
        ) { _, entry ->
            val interactionSource = remember { MutableInteractionSource() }
            Column(
                modifier = Modifier
                    .width(64.dp)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = entry.onClick,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(
                            if (entry.highlighted) {
                                MiuixTheme.colorScheme.primary
                            } else {
                                MiuixTheme.colorScheme.secondaryContainer
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (entry.loading) {
                        InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurface)
                    } else {
                        Icon(
                            imageVector = entry.symbol,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = if (entry.highlighted) {
                                MiuixTheme.colorScheme.onPrimary
                            } else {
                                MiuixTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
                Text(
                    text = entry.title,
                    modifier = Modifier.padding(top = 6.dp),
                    style = MiuixTheme.textStyles.footnote1.copy(fontSize = 11.sp, lineHeight = 14.sp),
                    fontWeight = if (entry.highlighted) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (entry.highlighted) {
                        MiuixTheme.colorScheme.primary
                    } else {
                        MiuixTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HomeStyleTagsRow(
    tags: List<CloudStyleTag>,
    onTagClick: (CloudStyleTag) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 18.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(
            items = tags,
            key = { _, tag -> tag.id },
        ) { _, tag ->
            val interactionSource = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(MiuixTheme.colorScheme.secondaryContainer)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = { onTagClick(tag) },
                    )
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            ) {
                Text(
                    text = tag.name,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun HomeSectionTitleText(
    title: String,
    modifier: Modifier = Modifier,
    trailingText: String? = null,
    onTrailingClick: (() -> Unit)? = null,
    topPadding: Dp = 2.dp,
    endPadding: Dp = 16.dp,
) {
    val trailingInteractionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, top = topPadding, end = endPadding, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MiuixTheme.textStyles.title4,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailingText != null) {
            Text(
                text = trailingText,
                modifier = Modifier
                    .then(
                        if (onTrailingClick != null) {
                            Modifier.clickable(
                                interactionSource = trailingInteractionSource,
                                indication = null,
                                onClick = onTrailingClick,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                style = MiuixTheme.textStyles.button,
                color = if (onTrailingClick != null) {
                    MiuixTheme.colorScheme.primary
                } else {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                },
                maxLines = 1,
            )
        }
    }
}

internal fun homeGreetingRes(): Int {
    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    return when {
        hour < 12 -> R.string.cloud_home_greeting_morning
        hour < 18 -> R.string.cloud_home_greeting_afternoon
        else -> R.string.cloud_home_greeting_evening
    }
}

@Composable
internal fun HomeAccountChip(
    nickname: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PageCard(
        modifier = modifier,
        cornerRadius = 18.dp,
        insideMargin = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.widthIn(max = 120.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = MiuixIcons.Symbol.Profile.toImageVector(),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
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

private data class HomeQuickAction(
    val key: String,
    val eyebrow: String,
    val title: String,
    val subtitle: String,
    val symbol: ImageVector,
    val colors: List<Color>,
    val loading: Boolean,
    val highlighted: Boolean,
    val onClick: () -> Unit,
)

@Composable
private fun HomeQuickActionsPager(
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
    onGestureActiveChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnGestureActiveChanged by rememberUpdatedState(onGestureActiveChanged)
    val actions = listOf(
        HomeQuickAction(
            key = "quick_daily",
            eyebrow = stringResource(R.string.cloud_home_eyebrow_daily),
            title = stringResource(R.string.cloud_home_quick_daily),
            subtitle = if (dailyLoading) {
                stringResource(R.string.cloud_home_quick_loading)
            } else {
                stringResource(R.string.cloud_home_quick_daily_summary)
            },
            symbol = MiuixIcons.Symbol.DailySelection.toImageVector(),
            colors = QuickDailyColors,
            loading = dailyLoading,
            highlighted = false,
            onClick = onDailyClick,
        ),
        HomeQuickAction(
            key = "quick_hot",
            eyebrow = stringResource(R.string.cloud_home_eyebrow_hot),
            title = stringResource(R.string.cloud_home_quick_hot),
            subtitle = if (hotLoading) {
                stringResource(R.string.cloud_home_quick_loading)
            } else {
                stringResource(R.string.cloud_home_quick_hot_summary)
            },
            symbol = MiuixIcons.Symbol.Starred.toImageVector(),
            colors = QuickHotColors,
            loading = hotLoading,
            highlighted = false,
            onClick = onHotClick,
        ),
        HomeQuickAction(
            key = "quick_heart",
            eyebrow = stringResource(R.string.cloud_home_eyebrow_heart),
            title = stringResource(R.string.cloud_home_quick_heart),
            subtitle = if (heartLoading) {
                stringResource(R.string.cloud_home_quick_loading)
            } else {
                stringResource(R.string.cloud_home_quick_heart_summary)
            },
            symbol = MiuixIcons.Symbol.FavoritesFill.toImageVector(),
            colors = QuickHeartColors,
            loading = heartLoading,
            highlighted = false,
            onClick = onHeartClick,
        ),
        HomeQuickAction(
            key = "quick_radar",
            eyebrow = stringResource(R.string.cloud_home_eyebrow_radar),
            title = stringResource(R.string.cloud_home_quick_radar),
            subtitle = stringResource(R.string.cloud_home_quick_radar_summary),
            symbol = MiuixIcons.Symbol.Satellite.toImageVector(),
            colors = QuickRadarColors,
            loading = false,
            highlighted = false,
            onClick = onRadarClick,
        ),
        HomeQuickAction(
            key = "quick_roam",
            eyebrow = stringResource(R.string.cloud_home_eyebrow_roam),
            title = stringResource(R.string.cloud_home_quick_roam),
            subtitle = when {
                roamActive -> stringResource(R.string.cloud_home_quick_roam_active)
                roamLoading -> stringResource(R.string.cloud_home_quick_loading)
                else -> stringResource(R.string.cloud_home_quick_roam_summary)
            },
            symbol = MiuixIcons.Symbol.SoundWave.toImageVector(),
            colors = QuickRoamColors,
            loading = roamLoading && !roamActive,
            highlighted = roamActive,
            onClick = onRoamClick,
        ),
        HomeQuickAction(
            key = "quick_similar",
            eyebrow = stringResource(R.string.cloud_home_eyebrow_similar),
            title = stringResource(R.string.cloud_home_quick_similar),
            subtitle = if (similarLoading) {
                stringResource(R.string.cloud_home_quick_loading)
            } else {
                stringResource(R.string.cloud_home_quick_similar_summary)
            },
            symbol = MiuixIcons.Symbol.SimilarFilter.toImageVector(),
            colors = QuickSimilarColors,
            loading = similarLoading,
            highlighted = false,
            onClick = onSimilarClick,
        ),
    )
    val pages = actions.chunked(2)
    val pagerState = rememberPagerState(pageCount = { pages.size })
    DisposableEffect(pagerState) {
        onDispose {
            currentOnGestureActiveChanged(false)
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
        contentPadding = PaddingValues(start = 20.dp, end = 44.dp),
        pageSpacing = 12.dp,
        flingBehavior = edgeScroll.flingBehavior,
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 18.dp)
            .then(edgeScroll.modifier)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial,
                    )
                    currentOnGestureActiveChanged(true)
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
                        currentOnGestureActiveChanged(false)
                    }
                }
            },
        overscrollEffect = null,
        key = { page -> "quick-page-$page" },
    ) { page ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            pages[page].forEach { action ->
                HomeQuickActionCard(
                    action = action,
                    modifier = Modifier.weight(1f),
                )
            }
            repeat(2 - pages[page].size) {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HomeQuickActionCard(
    action: HomeQuickAction,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = action.onClick,
            ),
    ) {
        Text(
            text = action.eyebrow.uppercase(),
            style = MiuixTheme.textStyles.footnote1.copy(fontSize = 10.sp, lineHeight = 13.sp),
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.55f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = action.title,
            modifier = Modifier.padding(top = 2.dp),
            style = MiuixTheme.textStyles.body1.copy(fontSize = 17.sp, lineHeight = 22.sp),
            fontWeight = FontWeight.SemiBold,
            color = if (action.highlighted) {
                MiuixTheme.colorScheme.primary
            } else {
                MiuixTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = action.subtitle,
            modifier = Modifier.padding(top = 1.dp),
            style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp, lineHeight = 16.sp),
            color = if (action.highlighted) {
                MiuixTheme.colorScheme.primary
            } else {
                MiuixTheme.colorScheme.onSurface.copy(alpha = 0.52f)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .aspectRatio(1.25f)
                .clip(RoundedCornerShape(14.dp))
                .background(Brush.linearGradient(colors = action.colors)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = action.symbol,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = Color.White.copy(alpha = 0.24f),
            )
            Text(
                text = action.title,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(14.dp),
                style = MiuixTheme.textStyles.title4.copy(fontSize = 18.sp),
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (action.loading) {
                Box(
                    modifier = Modifier.size(40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    InfiniteProgressIndicator(color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun HomeTrackColumns(
    tracks: List<MusicTrack>,
    onTrackClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val groups = remember(tracks) { tracks.chunked(3) }
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 18.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        itemsIndexed(
            items = groups,
            key = { groupIndex, _ -> groupIndex },
        ) { groupIndex, group ->
            Column(
                modifier = Modifier.width(320.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                group.forEachIndexed { rowIndex, track ->
                    val index = groupIndex * 3 + rowIndex
                    HomeSongRow(
                        track = track,
                        onClick = { onTrackClick(index) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeSongRow(
    track: MusicTrack,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(66.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackArtwork(
            contentUri = track.contentUri,
            dateModifiedEpochSeconds = track.dateModifiedEpochSeconds,
            fileSizeBytes = track.fileSizeBytes,
            modifier = Modifier.size(48.dp),
            size = 48.dp,
            cornerRadius = 9.dp,
            showLoadingBackground = true,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title ?: stringResource(R.string.music_unknown_title),
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.SemiBold,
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

@Composable
private fun HomeCollectionRow(
    playlists: List<CloudPlaylist>,
    onCloudPlaylistClick: (CloudPlaylist) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 18.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        itemsIndexed(
            items = playlists,
            key = { _, playlist -> playlist.id },
        ) { index, playlist ->
            HomeCollectionCard(
                playlist = playlist,
                width = if (index == 0) 246.dp else 174.dp,
                onClick = { onCloudPlaylistClick(playlist) },
            )
        }
    }
}

@Composable
private fun HomeCollectionCard(
    playlist: CloudPlaylist,
    width: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .width(width)
            .height(254.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(174.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MiuixTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = MiuixIcons.Symbol.Music1.toImageVector(),
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MiuixTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.3f),
            )
            CloudPlaylistArtwork(
                playlistId = playlist.id,
                coverUrl = playlist.cover,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 14.dp,
            )
        }
        Text(
            text = playlist.title,
            modifier = Modifier.padding(top = 7.dp),
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.weight(1f))
        if (playlist.count > 0) {
            Text(
                text = pluralStringResource(
                    R.plurals.playlist_card_song_count,
                    playlist.count,
                    playlist.count,
                ),
                modifier = Modifier.padding(top = 3.dp),
                style = MiuixTheme.textStyles.footnote1.copy(fontSize = 11.sp, lineHeight = 14.sp),
                color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.42f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HomeCloudSectionLoadingCard(
    modifier: Modifier = Modifier,
) {
    PageCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 18.dp),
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
            .padding(horizontal = 20.dp)
            .padding(bottom = 18.dp),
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
private fun HomeRecommendationRetryCard(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PageCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 18.dp),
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
    trailingText: String? = null,
    onTrailingClick: (() -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val trailingInteractionSource = remember { MutableInteractionSource() }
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
            .padding(start = 20.dp, top = topPadding, end = endPadding, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(stringRes),
            modifier = Modifier.weight(1f),
            style = MiuixTheme.textStyles.title4,
            fontWeight = FontWeight.Medium,
        )
        if (trailingText != null) {
            Text(
                text = trailingText,
                modifier = Modifier
                    .then(
                        if (onTrailingClick != null) {
                            Modifier.clickable(
                                interactionSource = trailingInteractionSource,
                                indication = null,
                                onClick = onTrailingClick,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                style = MiuixTheme.textStyles.button,
                color = if (onTrailingClick != null) {
                    MiuixTheme.colorScheme.primary
                } else {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                },
                maxLines = 1,
            )
        }
        if (onClick != null) {
            PreferenceArrow(
                contentDescription = stringResource(stringRes),
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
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
)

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
private val HomeRecommendationPageSpacing = 12.dp
private val HomeRecommendationHorizontalContentPadding = 16.dp
private const val HomeTrackRowLimit = 12
private val QuickDailyColors = listOf(Color(0xFFFF5B8A), Color(0xFFFF3147))
private val QuickHotColors = listOf(Color(0xFFFFA14A), Color(0xFFFF5A36))
private val QuickHeartColors = listOf(Color(0xFFFF6EAC), Color(0xFF9B5DE5))
private val QuickRoamColors = listOf(Color(0xFF26C6DA), Color(0xFF4285F4))
private val QuickRadarColors = listOf(Color(0xFF6B7BFF), Color(0xFF8C52FF))
private val QuickSimilarColors = listOf(Color(0xFF58C9A3), Color(0xFF159D9A))
