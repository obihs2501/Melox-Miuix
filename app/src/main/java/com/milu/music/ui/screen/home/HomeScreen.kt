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
import com.milu.music.ui.component.Icon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.PageCard
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import com.milu.music.ui.component.library.CloudPlaylistArtwork
import com.milu.music.ui.component.library.TrackArtwork
import androidx.compose.foundation.shape.RoundedCornerShape
import com.milu.music.ui.component.PreferenceArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.overScrollVertical
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import com.milu.music.ui.screen.playlist.CloudPlaylistsState
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import java.util.Calendar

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
                    dailyLoading = cloudRecommendationState is CloudHomeRecommendationState.Loading,
                    dailyTrackCount = recommendationTracks.size,
                    roamActive = roamActive,
                    roamLoading = radioLoading,
                    onDailyClick = onOpenRecommendations,
                    onRoamClick = startRoam,
                )
            }
            when (val blocksState = homeBlocksController.state) {
                CloudHomeBlocksState.Loading -> item(key = "home_blocks_loading") {
                    HomeCloudSectionLoadingCard()
                }

                CloudHomeBlocksState.Failed -> {
                    item(key = "home_fallback_dragon_ball", contentType = "dragon_ball") {
                        HomeDragonBallRow(
                            actions = emptyList(),
                            heartLoading = heartLoading,
                            similarLoading = similarLoading,
                            onRadarClick = onOpenRadar,
                            onHeartClick = onPlayHeartMode,
                            onSimilarClick = onPlaySimilar,
                            onPlaylistsClick = {
                                onOpenHomeList(CloudHomeListKind.Playlists, "推荐歌单", 0L)
                            },
                            onChartsClick = {
                                onOpenHomeList(CloudHomeListKind.Charts, "排行榜", 0L)
                            },
                            onPodcastsClick = {
                                onOpenHomeList(CloudHomeListKind.Podcasts, "热门播客", 0L)
                            },
                        )
                    }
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
                    item(key = "home_dragon_ball", contentType = "dragon_ball") {
                        HomeDragonBallRow(
                            actions = dragon?.actions.orEmpty(),
                            heartLoading = heartLoading,
                            similarLoading = similarLoading,
                            onRadarClick = onOpenRadar,
                            onHeartClick = onPlayHeartMode,
                            onSimilarClick = onPlaySimilar,
                            onPlaylistsClick = {
                                onOpenHomeList(CloudHomeListKind.Playlists, "推荐歌单", 0L)
                            },
                            onChartsClick = {
                                onOpenHomeList(CloudHomeListKind.Charts, "排行榜", 0L)
                            },
                            onPodcastsClick = {
                                onOpenHomeList(CloudHomeListKind.Podcasts, "热门播客", 0L)
                            },
                        )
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
    dailyLoading: Boolean,
    dailyTrackCount: Int,
    roamActive: Boolean,
    roamLoading: Boolean,
    onDailyClick: () -> Unit,
    onRoamClick: () -> Unit,
) {
    val todaySymbol = remember { todayCalendarSymbol().toImageVector() }
    val roamSymbol = remember { MiuixIcons.Symbol.SoundWave.toImageVector() }
    val dailySubtitle = when {
        dailyLoading && dailyTrackCount == 0 -> stringResource(R.string.cloud_home_quick_loading)
        dailyTrackCount > 0 -> stringResource(R.string.cloud_home_song_radio_description, dailyTrackCount)
        else -> stringResource(R.string.cloud_home_quick_daily_summary)
    }
    val roamSubtitle = when {
        roamActive -> stringResource(R.string.cloud_home_quick_roam_active)
        roamLoading -> stringResource(R.string.cloud_home_quick_loading)
        else -> stringResource(R.string.cloud_home_quick_roam_summary)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HomeHeroCard(
            title = stringResource(R.string.cloud_home_quick_daily),
            subtitle = dailySubtitle,
            symbol = todaySymbol,
            accent = true,
            loading = dailyLoading && dailyTrackCount == 0,
            onClick = onDailyClick,
            modifier = Modifier.weight(1f),
        )
        HomeHeroCard(
            title = stringResource(R.string.cloud_home_quick_roam),
            subtitle = roamSubtitle,
            symbol = roamSymbol,
            accent = roamActive,
            loading = roamLoading && !roamActive,
            onClick = onRoamClick,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun todayCalendarSymbol() = when (Calendar.getInstance().get(Calendar.DAY_OF_MONTH)) {
    1 -> MiuixIcons.Symbol.Th1
    2 -> MiuixIcons.Symbol.Th2
    3 -> MiuixIcons.Symbol.Th3
    4 -> MiuixIcons.Symbol.Th4
    5 -> MiuixIcons.Symbol.Th5
    6 -> MiuixIcons.Symbol.Th6
    7 -> MiuixIcons.Symbol.Th7
    8 -> MiuixIcons.Symbol.Th8
    9 -> MiuixIcons.Symbol.Th9
    10 -> MiuixIcons.Symbol.Th10
    11 -> MiuixIcons.Symbol.Th11
    12 -> MiuixIcons.Symbol.Th12
    13 -> MiuixIcons.Symbol.Th13
    14 -> MiuixIcons.Symbol.Th14
    15 -> MiuixIcons.Symbol.Th15
    16 -> MiuixIcons.Symbol.Th16
    17 -> MiuixIcons.Symbol.Th17
    18 -> MiuixIcons.Symbol.Th18
    19 -> MiuixIcons.Symbol.Th19
    20 -> MiuixIcons.Symbol.Th20
    21 -> MiuixIcons.Symbol.Th21
    22 -> MiuixIcons.Symbol.Th22
    23 -> MiuixIcons.Symbol.Th23
    24 -> MiuixIcons.Symbol.Th24
    25 -> MiuixIcons.Symbol.Th25
    26 -> MiuixIcons.Symbol.Th26
    27 -> MiuixIcons.Symbol.Th27
    28 -> MiuixIcons.Symbol.Th28
    29 -> MiuixIcons.Symbol.Th29
    30 -> MiuixIcons.Symbol.Th30
    31 -> MiuixIcons.Symbol.Th31
    else -> MiuixIcons.Symbol.Date
}

@Composable
private fun HomeHeroCard(
    title: String,
    subtitle: String,
    symbol: ImageVector,
    accent: Boolean,
    loading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MiuixTheme.colorScheme
    val cardColor = if (accent) colorScheme.primaryContainer else colorScheme.surfaceContainer
    val titleColor = if (accent) colorScheme.onPrimaryContainer else colorScheme.onSurface
    val subtitleColor = if (accent) {
        colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
    } else {
        colorScheme.onSurfaceVariantSummary
    }
    val badgeBg = if (accent) {
        colorScheme.primary
    } else {
        colorScheme.secondaryContainer
    }
    val badgeTint = if (accent) {
        colorScheme.onPrimary
    } else {
        colorScheme.primary
    }
    PageCard(
        modifier = modifier,
        cornerRadius = CardDefaults.CornerRadius,
        insideMargin = PaddingValues(16.dp),
        colors = CardDefaults.defaultColors(color = cardColor),
        pressFeedbackType = PressFeedbackType.Sink,
        showIndication = true,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                if (loading) {
                    InfiniteProgressIndicator(color = badgeTint)
                } else {
                    Icon(
                        imageVector = symbol,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = badgeTint,
                    )
                }
            }
            PreferenceArrow(
                contentDescription = null,
                tint = subtitleColor,
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = title,
            style = MiuixTheme.textStyles.title4,
            fontWeight = FontWeight.SemiBold,
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            modifier = Modifier.padding(top = 2.dp),
            style = MiuixTheme.textStyles.footnote1,
            color = subtitleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private data class HomeQuickMenuItem(
    val key: String,
    val title: String,
    val symbol: ImageVector,
    val loading: Boolean,
    val onClick: () -> Unit,
)

@Composable
private fun HomeDragonBallRow(
    actions: List<CloudHomeAction>,
    heartLoading: Boolean,
    similarLoading: Boolean,
    onRadarClick: () -> Unit,
    onHeartClick: () -> Unit,
    onSimilarClick: () -> Unit,
    onPlaylistsClick: () -> Unit,
    onChartsClick: () -> Unit,
    onPodcastsClick: () -> Unit,
) {
    val radarIcon = remember { MiuixIcons.Symbol.Compass.toImageVector() }
    val heartIcon = remember { MiuixIcons.Symbol.FavoritesFill.toImageVector() }
    val playlistIcon = remember { MiuixIcons.Symbol.Playlist.toImageVector() }
    val chartIcon = remember { MiuixIcons.Symbol.TopDownloads.toImageVector() }
    val similarIcon = remember { MiuixIcons.Symbol.Music2.toImageVector() }
    val podcastIcon = remember { MiuixIcons.Symbol.Mic.toImageVector() }

    val defaultTitles = mapOf(
        CloudHomeActionKind.Radar to stringResource(R.string.cloud_home_quick_radar),
        CloudHomeActionKind.Heart to stringResource(R.string.cloud_home_quick_heart),
        CloudHomeActionKind.Playlists to stringResource(R.string.cloud_home_recommended_playlists_title),
        CloudHomeActionKind.Charts to stringResource(R.string.cloud_home_charts_title),
        CloudHomeActionKind.Similar to stringResource(R.string.cloud_home_quick_similar),
    )
    val remoteTitles = remember(actions) {
        actions.associate { it.kind to it.title }
    }
    val items = listOf(
        HomeQuickMenuItem(
            key = "radar",
            title = remoteTitles[CloudHomeActionKind.Radar]?.takeIf { it.isNotBlank() }
                ?: defaultTitles.getValue(CloudHomeActionKind.Radar),
            symbol = radarIcon,
            loading = false,
            onClick = onRadarClick,
        ),
        HomeQuickMenuItem(
            key = "heart",
            title = remoteTitles[CloudHomeActionKind.Heart]?.takeIf { it.isNotBlank() }
                ?: defaultTitles.getValue(CloudHomeActionKind.Heart),
            symbol = heartIcon,
            loading = heartLoading,
            onClick = onHeartClick,
        ),
        HomeQuickMenuItem(
            key = "playlists",
            title = remoteTitles[CloudHomeActionKind.Playlists]?.takeIf { it.isNotBlank() }
                ?: defaultTitles.getValue(CloudHomeActionKind.Playlists),
            symbol = playlistIcon,
            loading = false,
            onClick = onPlaylistsClick,
        ),
        HomeQuickMenuItem(
            key = "charts",
            title = remoteTitles[CloudHomeActionKind.Charts]?.takeIf { it.isNotBlank() }
                ?: defaultTitles.getValue(CloudHomeActionKind.Charts),
            symbol = chartIcon,
            loading = false,
            onClick = onChartsClick,
        ),
        HomeQuickMenuItem(
            key = "similar",
            title = remoteTitles[CloudHomeActionKind.Similar]?.takeIf { it.isNotBlank() }
                ?: defaultTitles.getValue(CloudHomeActionKind.Similar),
            symbol = similarIcon,
            loading = similarLoading,
            onClick = onSimilarClick,
        ),
        HomeQuickMenuItem(
            key = "podcasts",
            title = stringResource(R.string.cloud_home_podcasts_title),
            symbol = podcastIcon,
            loading = false,
            onClick = onPodcastsClick,
        ),
    )
    PageCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 14.dp),
        cornerRadius = CardDefaults.CornerRadius,
        insideMargin = PaddingValues(vertical = 12.dp),
    ) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(
                items = items,
                key = { _, entry -> entry.key },
            ) { _, entry ->
                val interactionSource = remember { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .width(68.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            onClick = entry.onClick,
                        )
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MiuixTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (entry.loading) {
                            InfiniteProgressIndicator(color = MiuixTheme.colorScheme.primary)
                        } else {
                            Icon(
                                imageVector = entry.symbol,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = MiuixTheme.colorScheme.primary,
                            )
                        }
                    }
                    Text(
                        text = entry.title,
                        modifier = Modifier.padding(top = 6.dp),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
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
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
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

private const val HomeTrackRowLimit = 12
