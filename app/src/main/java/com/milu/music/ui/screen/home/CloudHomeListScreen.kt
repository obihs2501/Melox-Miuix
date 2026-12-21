package com.milu.music.ui.screen.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.milu.cloud.api.CloudHomeBlockKind
import com.milu.cloud.api.CloudPlaylist
import com.milu.cloud.api.CloudStyleTag
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.cloud.toMusicTrack
import com.milu.music.model.MusicTrack
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.IconButton
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.PageScaffold
import com.milu.music.ui.component.TopAppBar
import com.milu.music.ui.component.TopBarBackdrop
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.library.CloudPlaylistArtwork
import com.milu.music.ui.component.library.MusicTrackDescriptionMode
import com.milu.music.ui.component.library.MusicTrackRow
import com.milu.music.ui.component.navigationBackIcon
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.component.topBarIconSize
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

internal enum class CloudHomeListKind { Recommendations, Playlists, Radar, Charts, Podcasts, Style }

private const val HOME_LIST_PAGE_SIZE = 30

@Composable
internal fun CloudHomeListScreen(
    kind: CloudHomeListKind,
    title: String,
    tagId: Long,
    tagName: String,
    currentTrackId: Long?,
    currentTrackContentUri: String?,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onTrackClick: (List<MusicTrack>, Int) -> Unit,
    onCloudPlaylistClick: (CloudPlaylist) -> Unit,
) {
    val context = LocalContext.current
    val cloud = remember(context) {
        (context.applicationContext as MeloxApplication).cloud
    }
    val authState by cloud.auth.state.collectAsStateWithLifecycle()
    val accountKey = authState.active?.let { it.id to authState.revision }
    val music = cloud.music
    val listState = rememberLazyListState()
    val scrollBehavior = MiuixScrollBehavior()

    var loading by remember(kind, tagId, music, accountKey) { mutableStateOf(true) }
    var failed by remember(kind, tagId, music, accountKey) { mutableStateOf(false) }
    var retryKey by remember(kind, tagId) { mutableIntStateOf(0) }
    var tracks by remember(kind, tagId, music, accountKey) { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var playlists by remember(kind, tagId, music, accountKey) { mutableStateOf<List<CloudPlaylist>>(emptyList()) }
    var recommended by remember(kind, tagId, music, accountKey) { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var tags by remember(kind, tagId, music, accountKey) { mutableStateOf<List<CloudStyleTag>>(emptyList()) }
    var selectedTagId by remember(kind, tagId) { mutableLongStateOf(if (kind == CloudHomeListKind.Style) tagId else 0L) }
    var nextCursor by remember(kind, tagId, music, accountKey) { mutableStateOf<Long?>(null) }
    var loadingMore by remember(kind, tagId) { mutableStateOf(false) }
    var loadMoreFailed by remember(kind, tagId) { mutableStateOf(false) }

    LaunchedEffect(kind, tagId, music, accountKey, retryKey) {
        loading = true
        failed = false
        loadMoreFailed = false
        nextCursor = null
        try {
            when (kind) {
                CloudHomeListKind.Recommendations -> {
                    val result = music.recommendations()
                    recommended = result.tracks.map { it.toMusicTrack() }
                    tags = try {
                        music.styleTags()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        emptyList()
                    }
                    tracks = recommended
                }
                CloudHomeListKind.Playlists -> {
                    playlists = try {
                        music.explorePlaylists("推荐歌单", 50)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        music.recommendedPlaylists()
                    }
                    if (playlists.isEmpty()) playlists = music.recommendedPlaylists()
                }
                CloudHomeListKind.Radar -> {
                    val fromHome = try {
                        music.homeBlocks()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        emptyList()
                    }
                    val merged = LinkedHashMap<Long, CloudPlaylist>()
                    fromHome.filter {
                        it.kind == CloudHomeBlockKind.Playlists &&
                            (it.title?.contains("雷达") == true || it.playlists.any { p -> "雷达" in p.title })
                    }.forEach { block ->
                        block.playlists.filter { "雷达" in it.title }.forEach { merged.putIfAbsent(it.id, it) }
                    }
                    CloudHomeBlocksController.DEFAULT_RADAR_PLAYLISTS.forEach { merged.putIfAbsent(it.id, it) }
                    playlists = merged.values.toList()
                }
                CloudHomeListKind.Charts -> {
                    playlists = music.explorePlaylists("排行榜", 50)
                }
                CloudHomeListKind.Podcasts -> {
                    tracks = music.podcasts(30).map { it.toMusicTrack() }
                }
                CloudHomeListKind.Style -> {
                    val page = music.styleSongs(tagId, 0L, HOME_LIST_PAGE_SIZE)
                    tracks = page.tracks.map { it.toMusicTrack() }
                    nextCursor = page.nextCursor
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }

    LaunchedEffect(selectedTagId, kind, music, accountKey) {
        if (kind != CloudHomeListKind.Recommendations || selectedTagId <= 0L) return@LaunchedEffect
        loading = true
        failed = false
        loadMoreFailed = false
        nextCursor = null
        try {
            val page = music.styleSongs(selectedTagId, 0L, HOME_LIST_PAGE_SIZE)
            tracks = page.tracks.map { it.toMusicTrack() }
            nextCursor = page.nextCursor
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            tracks = emptyList()
            failed = true
        } finally {
            loading = false
        }
    }

    val shouldLoadMore by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 3
        }
    }
    LaunchedEffect(shouldLoadMore, nextCursor, loading, loadingMore) {
        val cursor = nextCursor ?: return@LaunchedEffect
        if (!shouldLoadMore || loading || loadingMore || loadMoreFailed) return@LaunchedEffect
        val activeTag = if (kind == CloudHomeListKind.Recommendations) selectedTagId else tagId
        if (activeTag <= 0L) return@LaunchedEffect
        loadingMore = true
        try {
            val page = music.styleSongs(activeTag, cursor, HOME_LIST_PAGE_SIZE)
            tracks = tracks + page.tracks.map { it.toMusicTrack() }
            nextCursor = page.nextCursor
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadMoreFailed = true
        } finally {
            loadingMore = false
        }
    }

    val isCurrent: (MusicTrack) -> Boolean = { track ->
        if (currentTrackContentUri != null) {
            track.contentUri == currentTrackContentUri
        } else {
            currentTrackId != null && track.id == currentTrackId
        }
    }

    PageScaffold(
        topBar = {
            TopBarBackdrop {
                TopAppBar(
                    title = title,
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
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior = scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = padding.adjustPadding(
                top = { it + 8.dp },
                bottom = { maxOf(it, bottomContentPadding) + 20.dp },
            ),
            overscrollEffect = null,
        ) {
            when {
                loading -> item(key = "loading") {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(180.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurface)
                    }
                }
                failed -> item(key = "failed") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.cloud_home_error_description),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        Text(
                            text = stringResource(R.string.cloud_home_retry),
                            modifier = Modifier
                                .padding(top = 14.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { retryKey++ }
                                .padding(horizontal = 18.dp, vertical = 9.dp),
                            style = MiuixTheme.textStyles.button,
                            color = MiuixTheme.colorScheme.primary,
                        )
                    }
                }
                else -> {
                    if (kind == CloudHomeListKind.Recommendations && tags.isNotEmpty()) {
                        item(key = "style_header") {
                            Text(
                                text = "风格推荐",
                                modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 10.dp),
                                style = MiuixTheme.textStyles.title4,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        item(key = "style_tags") {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                item(key = "tag_recommend") {
                                    StyleTagChip(
                                        label = "推荐",
                                        selected = selectedTagId == 0L,
                                        onClick = { selectedTagId = 0L },
                                    )
                                }
                                itemsIndexed(
                                    items = tags,
                                    key = { _, tag -> tag.id },
                                ) { _, tag ->
                                    StyleTagChip(
                                        label = tag.name,
                                        selected = selectedTagId == tag.id,
                                        onClick = { selectedTagId = tag.id },
                                    )
                                }
                            }
                        }
                    }
                    if (kind == CloudHomeListKind.Playlists || kind == CloudHomeListKind.Radar || kind == CloudHomeListKind.Charts) {
                        if (playlists.isEmpty()) {
                            item(key = "empty") {
                                HomeListEmptyMessage()
                            }
                        } else {
                            itemsIndexed(
                                items = playlists,
                                key = { _, playlist -> playlist.id },
                            ) { _, playlist ->
                                HomePlaylistListRow(
                                    playlist = playlist,
                                    onClick = { onCloudPlaylistClick(playlist) },
                                )
                            }
                        }
                    } else {
                        if (tracks.isEmpty()) {
                            item(key = "empty") {
                                HomeListEmptyMessage()
                            }
                        } else {
                            item(key = "track_header") {
                                val header = when (kind) {
                                    CloudHomeListKind.Recommendations -> {
                                        if (selectedTagId == 0L) {
                                            "每日推荐"
                                        } else {
                                            tags.firstOrNull { it.id == selectedTagId }?.name ?: tagName
                                        }
                                    }
                                    CloudHomeListKind.Style -> tagName
                                    CloudHomeListKind.Podcasts -> "推荐节目"
                                    else -> title
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = header,
                                        modifier = Modifier.weight(1f),
                                        style = MiuixTheme.textStyles.title4,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = "播放全部",
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { onTrackClick(tracks, 0) }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        style = MiuixTheme.textStyles.button,
                                        color = MiuixTheme.colorScheme.primary,
                                    )
                                }
                            }
                            itemsIndexed(
                                items = tracks,
                                key = { index, track -> "track:${track.contentUri}:$index" },
                            ) { index, track ->
                                MusicTrackRow(
                                    track = track,
                                    isCurrent = isCurrent(track),
                                    onClick = { onTrackClick(tracks, index) },
                                    onMoreClick = null,
                                    descriptionMode = MusicTrackDescriptionMode.ArtistAndAlbum,
                                )
                            }
                            if (loadingMore) {
                                item(key = "loading_more") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().height(64.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurface)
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

@Composable
private fun StyleTagChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) {
                    MiuixTheme.colorScheme.primary
                } else {
                    MiuixTheme.colorScheme.secondaryContainer
                },
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 9.dp),
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) {
                MiuixTheme.colorScheme.onPrimary
            } else {
                MiuixTheme.colorScheme.onSurface
            },
            maxLines = 1,
        )
    }
}

@Composable
private fun HomePlaylistListRow(
    playlist: CloudPlaylist,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MiuixTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            CloudPlaylistArtwork(
                playlistId = playlist.id,
                coverUrl = playlist.cover,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 12.dp,
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.title,
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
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
                )
            }
        }
    }
}

@Composable
private fun HomeListEmptyMessage() {
    Box(
        modifier = Modifier.fillMaxWidth().height(160.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.cloud_home_action_empty),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}
