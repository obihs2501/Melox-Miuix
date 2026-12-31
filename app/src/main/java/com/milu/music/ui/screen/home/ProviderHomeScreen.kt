// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.ui.screen.home

import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.milu.music.R
import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.MusicProviderRegistry
import com.milu.music.providers.ProviderHomeSection
import com.milu.music.providers.ProviderPlaylist
import com.milu.music.providers.ProviderTrackLayout
import com.milu.music.providers.playback.ProviderPlayback
import com.milu.music.providers.playback.ProviderTrackRegistry
import com.milu.music.providers.playback.providerPlaylistArtworkKey
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.OverlayDialog
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.library.MusicTrackDescriptionMode
import com.milu.music.ui.component.library.MusicTrackRow
import com.milu.music.ui.component.library.ProviderArtwork
import com.milu.music.ui.component.library.formatDuration
import com.milu.music.ui.component.overScrollVertical
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private const val PROVIDER_FEED_PAGE_SIZE = 20
private const val PROVIDER_PLAYLIST_PAGE_SIZE = 50
private const val PROVIDER_MAX_FILTER_CATEGORIES = 8
private val PROVIDER_SONG_CARD_WIDTH = 126.dp
private val BADGE_BACKGROUND = Color.Black.copy(alpha = 0.62f)

/**
 * Guest home feed for a non-NetEase platform. Sections come from the provider's ported
 * home API (AliveSmusic BilibiliHomePage / ExtraHomePage, AuraPlayer KugouSource): horizontal
 * song shelves, a two-column 16:9 video grid with category chips and paging (Bilibili), and
 * playlist/chart cards that open [ProviderPlaylistScreen].
 */
@Composable
internal fun ProviderHomeScreen(
    provider: MusicProviderId,
    isActive: Boolean,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    currentTrackContentUri: String?,
    onPlayTracks: (List<MusicTrack>, Int) -> Unit,
) {
    key(provider) {
        ProviderFeed(
            provider = provider,
            discover = false,
            isActive = isActive,
            contentPadding = contentPadding,
            scrollBehavior = scrollBehavior,
            currentTrackContentUri = currentTrackContentUri,
            onPlayTracks = onPlayTracks,
        )
    }
}

/** Guest discover feed (rankings, charts, recommended playlists) for a non-NetEase platform. */
@Composable
internal fun ProviderDiscoverScreen(
    provider: MusicProviderId,
    isActive: Boolean,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    currentTrackContentUri: String?,
    onPlayTracks: (List<MusicTrack>, Int) -> Unit,
) {
    key(provider) {
        ProviderFeed(
            provider = provider,
            discover = true,
            isActive = isActive,
            contentPadding = contentPadding,
            scrollBehavior = scrollBehavior,
            currentTrackContentUri = currentTrackContentUri,
            onPlayTracks = onPlayTracks,
        )
    }
}

@Composable
private fun ProviderFeed(
    provider: MusicProviderId,
    discover: Boolean,
    isActive: Boolean,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    currentTrackContentUri: String?,
    onPlayTracks: (List<MusicTrack>, Int) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val providerName = remember(provider) { MusicProviderRegistry.displayName(provider) }
    val feedError = stringResource(R.string.provider_feed_error)
    var sections by remember { mutableStateOf<List<ProviderHomeSection>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var reloadToken by remember { mutableIntStateOf(0) }
    var loadingMore by remember { mutableStateOf(false) }
    val videoFilters = remember { mutableStateMapOf<String, String>() }
    var openedPlaylist by remember { mutableStateOf<ProviderPlaylist?>(null) }
    var partsDialog by remember { mutableStateOf<List<MusicTrack>?>(null) }

    LaunchedEffect(provider, discover, reloadToken) {
        loading = true
        failed = false
        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                val client = ProviderPlayback.provider(provider)
                if (discover) client?.discover().orEmpty() else client?.home().orEmpty()
            }
        }
        outcome.onSuccess { loaded ->
            sections = loaded
            failed = false
        }.onFailure {
            if (sections.isEmpty()) failed = true else Toast.makeText(context, feedError, Toast.LENGTH_SHORT).show()
        }
        loading = false
    }

    BackHandler(enabled = isActive && openedPlaylist != null) {
        openedPlaylist = null
    }

    val opened = openedPlaylist
    if (opened != null) {
        key(opened.provider, opened.stableId) {
            ProviderPlaylistScreen(
                playlist = opened,
                contentPadding = contentPadding,
                scrollBehavior = scrollBehavior,
                currentTrackContentUri = currentTrackContentUri,
                onPlayTracks = onPlayTracks,
                onBack = { openedPlaylist = null },
            )
        }
    } else {
        val loadMore: (ProviderHomeSection.Tracks) -> Unit = { section ->
            val offset = section.nextOffset
            if (offset != null && !loadingMore) {
                loadingMore = true
                scope.launch {
                    val outcome = withContext(Dispatchers.IO) {
                        runCatching { ProviderPlayback.provider(provider)?.homePage(offset, PROVIDER_FEED_PAGE_SIZE) }
                    }
                    val page = outcome.getOrNull()
                    if (page != null) {
                        sections = sections.map { current ->
                            if (current.stableId == section.stableId && current is ProviderHomeSection.Tracks) {
                                val existing = current.tracks.mapTo(HashSet()) { it.contentUri }
                                current.copy(
                                    tracks = current.tracks + page.items.filter { it.contentUri !in existing },
                                    nextOffset = page.nextOffset,
                                )
                            } else {
                                current
                            }
                        }
                    } else {
                        Toast.makeText(context, feedError, Toast.LENGTH_SHORT).show()
                    }
                    loadingMore = false
                }
            }
        }

        val openVideo: (List<MusicTrack>, Int) -> Unit = { tracks, index ->
            val track = tracks.getOrNull(index)
            if (track == null) {
                // No-op; defensive against a stale index after a refresh.
            } else {
                scope.launch {
                    val parts = withContext(Dispatchers.IO) {
                        runCatching { ProviderPlayback.provider(provider)?.parts(track).orEmpty() }
                            .getOrDefault(emptyList())
                    }
                    if (parts.size > 1) {
                        partsDialog = parts
                    } else {
                        onPlayTracks(tracks, index)
                    }
                }
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val availableWidth = maxWidth
        val playlistColumns = when {
            availableWidth >= 1250.dp -> 6
            availableWidth >= 980.dp -> 5
            availableWidth >= 760.dp -> 4
            availableWidth >= 540.dp -> 3
            else -> 2
        }
        val videoColumns = when {
            availableWidth >= 1350.dp -> 4
            availableWidth >= 860.dp -> 3
            else -> 2
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 1360.dp)
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior = scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = contentPadding.adjustPadding(
                start = { it + 16.dp },
                end = { it + 16.dp },
                top = { it + 8.dp },
                bottom = { it + 24.dp },
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            overscrollEffect = null,
        ) {
            item(key = "provider_feed_header", contentType = "header") {
                ProviderFeedHeader(
                    title = stringResource(
                        if (discover) R.string.provider_discover_title else R.string.provider_home_title,
                        providerName,
                    ),
                    subtitle = stringResource(
                        if (discover) R.string.provider_discover_subtitle else R.string.provider_home_subtitle,
                    ),
                    onRefresh = { if (!loading) reloadToken += 1 },
                )
            }
            when {
                loading && sections.isEmpty() -> item(key = "provider_feed_loading") {
                    ProviderFeedStatus(text = stringResource(R.string.provider_feed_loading), loading = true)
                }
                failed && sections.isEmpty() -> item(key = "provider_feed_error") {
                    ProviderFeedStatus(
                        text = stringResource(R.string.provider_feed_error),
                        actionText = stringResource(R.string.provider_search_retry),
                        onAction = { reloadToken += 1 },
                    )
                }
                sections.isEmpty() -> item(key = "provider_feed_empty") {
                    ProviderFeedStatus(
                        text = stringResource(R.string.provider_feed_empty),
                        actionText = stringResource(R.string.provider_home_refresh),
                        onAction = { reloadToken += 1 },
                    )
                }
                else -> sections.forEachIndexed { sectionIndex, section ->
                    when (section) {
                        is ProviderHomeSection.Tracks -> {
                            if (section.tracks.isEmpty()) return@forEachIndexed
                            item(
                                key = "${section.stableId}_header_$sectionIndex",
                                contentType = "section_header",
                            ) {
                                ProviderSectionHeader(
                                    title = section.title,
                                    subtitle = section.subtitle,
                                    onPlayAll = { onPlayTracks(section.tracks, 0) },
                                )
                            }
                            if (section.layout == ProviderTrackLayout.VIDEO_GRID) {
                                val categories = videoCategories(section.tracks)
                                val activeFilter = videoFilters[section.stableId]
                                    .orEmpty()
                                    .takeIf { it in categories }
                                    .orEmpty()
                                if (categories.isNotEmpty()) {
                                    item(
                                        key = "${section.stableId}_filters_$sectionIndex",
                                        contentType = "filters",
                                    ) {
                                        ProviderFilterRow(
                                            categories = categories,
                                            selected = activeFilter,
                                            onSelect = { picked ->
                                                videoFilters[section.stableId] = picked
                                            },
                                        )
                                    }
                                }
                                val visible = if (activeFilter.isEmpty()) {
                                    section.tracks
                                } else {
                                    section.tracks.filter { trackCategory(it) == activeFilter }
                                }
                                if (visible.isEmpty()) {
                                    item(
                                        key = "${section.stableId}_filter_empty_$activeFilter",
                                        contentType = "hint",
                                    ) {
                                        ProviderFeedStatus(
                                            text = stringResource(R.string.provider_video_filter_empty),
                                        )
                                    }
                                } else {
                                    val rows = (visible.size + videoColumns - 1) / videoColumns
                                    items(
                                        count = rows,
                                        key = { row -> "${section.stableId}_video_row_${activeFilter}_${videoColumns}_$row" },
                                        contentType = { "video_row" },
                                    ) { row ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            for (column in 0 until videoColumns) {
                                                val index = row * videoColumns + column
                                                val track = visible.getOrNull(index)
                                                if (track == null) {
                                                    Spacer(Modifier.weight(1f))
                                                } else {
                                                    ProviderVideoCard(
                                                        track = track,
                                                        isCurrent = track.contentUri == currentTrackContentUri,
                                                        modifier = Modifier.weight(1f),
                                                        onClick = { openVideo(visible, index) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (section.nextOffset != null) {
                                    item(
                                        key = "${section.stableId}_more_$sectionIndex",
                                        contentType = "more",
                                    ) {
                                        ProviderLoadMoreButton(
                                            loading = loadingMore,
                                            onClick = { loadMore(section) },
                                        )
                                    }
                                }
                            } else {
                                item(
                                    key = "${section.stableId}_shelf_$sectionIndex",
                                    contentType = "shelf",
                                ) {
                                    ProviderSongShelf(
                                        tracks = section.tracks,
                                        currentTrackContentUri = currentTrackContentUri,
                                        onPlay = { index -> onPlayTracks(section.tracks, index) },
                                    )
                                }
                            }
                        }

                        is ProviderHomeSection.Playlists -> {
                            if (section.playlists.isEmpty()) return@forEachIndexed
                            item(
                                key = "${section.stableId}_header_$sectionIndex",
                                contentType = "section_header",
                            ) {
                                ProviderSectionHeader(
                                    title = section.title,
                                    subtitle = section.subtitle,
                                    onPlayAll = null,
                                )
                            }
                            val plCount = section.playlists.size
                            val plRows = (plCount + playlistColumns - 1) / playlistColumns
                            items(
                                count = plRows,
                                key = { row -> "${section.stableId}_playlist_row_${playlistColumns}_$row" },
                                contentType = { "playlist_row" },
                            ) { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    for (column in 0 until playlistColumns) {
                                        val playlist = section.playlists.getOrNull(row * playlistColumns + column)
                                        if (playlist == null) {
                                            Spacer(Modifier.weight(1f))
                                        } else {
                                            ProviderPlaylistCard(
                                                playlist = playlist,
                                                modifier = Modifier.weight(1f),
                                                onClick = { openedPlaylist = playlist },
                                            )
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

        val pendingParts = partsDialog
        if (pendingParts != null) {
            OverlayDialog(
                show = true,
                title = stringResource(R.string.provider_video_parts_title),
                enableWindowDim = true,
                onDismissRequest = { partsDialog = null },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        pendingParts.forEachIndexed { index, part ->
                            BasicComponent(
                                title = part.title,
                                summary = if (part.durationMs > 0L) formatDuration(part.durationMs) else null,
                                onClick = {
                                    partsDialog = null
                                    onPlayTracks(pendingParts, index)
                                },
                            )
                        }
                    }
                    GlassDialogButton(
                        onClick = { partsDialog = null },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.clear_queue_confirm_cancel),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
        }
    }
}

private fun trackCategory(track: MusicTrack): String =
    ProviderTrackRegistry.find(track.contentUri)?.category?.trim().orEmpty()

/** Top category names (by frequency, max 12) used as the Bilibili hot-video filter chips. */
private fun videoCategories(tracks: List<MusicTrack>): List<String> {
    val counts = LinkedHashMap<String, Int>()
    tracks.forEach { track ->
        val category = trackCategory(track)
        if (category.isNotEmpty()) counts[category] = (counts[category] ?: 0) + 1
    }
    return counts.entries
        .sortedByDescending { it.value }
        .map { it.key }
        .take(PROVIDER_MAX_FILTER_CATEGORIES)
}

@Composable
private fun ProviderFeedHeader(
    title: String,
    subtitle: String,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.title3,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                modifier = Modifier.padding(top = 2.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onRefresh,
                )
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = MiuixIcons.Symbol.Refresh.toImageVector(),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MiuixTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.provider_home_refresh),
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.primary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ProviderSectionHeader(
    title: String,
    subtitle: String?,
    onPlayAll: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    modifier = Modifier.padding(top = 2.dp),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onPlayAll != null) {
            val interactionSource = remember { MutableInteractionSource() }
            Text(
                text = stringResource(R.string.provider_play_all),
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onPlayAll,
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.primary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ProviderSongShelf(
    tracks: List<MusicTrack>,
    currentTrackContentUri: String?,
    onPlay: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(tracks, key = { _, track -> track.contentUri }) { index, track ->
            ProviderSongCard(
                track = track,
                isCurrent = track.contentUri == currentTrackContentUri,
                onClick = { onPlay(index) },
            )
        }
    }
}

@Composable
private fun ProviderSongCard(
    track: MusicTrack,
    isCurrent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .width(PROVIDER_SONG_CARD_WIDTH)
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(2.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(15.dp))
                .background(MiuixTheme.colorScheme.secondaryContainer),
        ) {
            ProviderArtwork(
                artworkKey = track.contentUri,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 15.dp,
            )
            if (isCurrent) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MiuixTheme.colorScheme.primary),
                )
            }
            if (track.durationMs > 0L) {
                DurationBadge(
                    text = formatDuration(track.durationMs),
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = track.title.orEmpty(),
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            color = if (isCurrent) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = track.artist ?: stringResource(R.string.music_unknown_artist),
            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
            style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp, lineHeight = 18.sp),
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ProviderVideoCard(
    track: MusicTrack,
    isCurrent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp))
                .background(MiuixTheme.colorScheme.secondaryContainer),
        ) {
            ProviderArtwork(
                artworkKey = track.contentUri,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 14.dp,
            )
            if (isCurrent) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(BADGE_BACKGROUND)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                ) {
                    Icon(
                        imageVector = MiuixIcons.Symbol.PlayFill.toImageVector(),
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = Color.White,
                    )
                }
            }
            if (track.durationMs > 0L) {
                DurationBadge(
                    text = formatDuration(track.durationMs),
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = track.title.orEmpty(),
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            color = if (isCurrent) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = track.artist ?: stringResource(R.string.music_unknown_artist),
            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
            style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp, lineHeight = 18.sp),
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DurationBadge(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier
            .padding(6.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(BADGE_BACKGROUND)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        style = MiuixTheme.textStyles.footnote2,
        color = Color.White,
        maxLines = 1,
    )
}

@Composable
private fun ProviderFilterRow(
    categories: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth().padding(end = 6.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "provider_filter_all") {
            ProviderFilterChip(
                label = stringResource(R.string.provider_filter_all),
                selected = selected.isEmpty(),
                onClick = { onSelect("") },
            )
        }
        itemsIndexed(categories, key = { _, category -> "provider_filter_$category" }) { _, category ->
            ProviderFilterChip(
                label = category,
                selected = selected == category,
                onClick = { onSelect(if (selected == category) "" else category) },
            )
        }
    }
}

@Composable
private fun ProviderFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (selected) scheme.primaryContainer.copy(alpha = 0.78f)
                else scheme.secondaryContainer.copy(alpha = 0.68f),
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ProviderPlaylistCard(
    playlist: ProviderPlaylist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(2.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(15.dp))
                .background(MiuixTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = MiuixIcons.Symbol.Music.toImageVector(),
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = MiuixTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.3f),
            )
            ProviderArtwork(
                artworkKey = providerPlaylistArtworkKey(playlist.provider, playlist.stableId),
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 15.dp,
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = playlist.title,
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val subtitle = playlistSubtitle(playlist)
        if (subtitle != null) {
            Text(
                text = subtitle,
                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp, lineHeight = 18.sp),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun playlistSubtitle(playlist: ProviderPlaylist): String? {
    val count = playlist.trackCount
        ?.takeIf { it > 0 }
        ?.let { pluralStringResource(R.plurals.playlist_card_song_count, it, it) }
    val parts = listOfNotNull(playlist.subtitle, count)
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

@Composable
private fun ProviderLoadMoreButton(loading: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Button(onClick = onClick, enabled = !loading) {
            Text(
                stringResource(
                    if (loading) R.string.provider_search_loading_more else R.string.provider_search_load_more,
                ),
            )
        }
    }
}

@Composable
private fun ProviderFeedStatus(
    text: String,
    loading: Boolean = false,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (loading) {
            InfiniteProgressIndicator(color = MiuixTheme.colorScheme.primary)
        }
        Text(
            text = text,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )
        if (actionText != null && onAction != null) {
            Button(onClick = onAction) {
                Text(actionText)
            }
        }
    }
}

/**
 * Playlist / chart detail pushed inside the provider feed. Mirrors the reference
 * `resolvePlaylist` flow: first page loads immediately, further pages via "load more".
 */
@Composable
internal fun ProviderPlaylistScreen(
    playlist: ProviderPlaylist,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    currentTrackContentUri: String?,
    onPlayTracks: (List<MusicTrack>, Int) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onTrackMore: ((MusicTrack) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var tracks by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var nextOffset by remember { mutableStateOf<Int?>(null) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var reloadToken by remember { mutableIntStateOf(0) }
    val loadError = stringResource(R.string.provider_playlist_error)

    LaunchedEffect(playlist.provider, playlist.stableId, reloadToken) {
        loading = true
        failed = false
        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                ProviderPlayback.provider(playlist.provider)
                    ?.resolvePlaylist(playlist.stableId, 0, PROVIDER_PLAYLIST_PAGE_SIZE)
            }
        }
        val page = outcome.getOrNull()
        if (page != null) {
            tracks = page.items
            nextOffset = page.nextOffset
        } else {
            tracks = emptyList()
            nextOffset = null
            failed = true
        }
        loading = false
    }

    val loadMore: () -> Unit = {
        val offset = nextOffset
        if (offset != null && !loadingMore) {
            loadingMore = true
            scope.launch {
                val outcome = withContext(Dispatchers.IO) {
                    runCatching {
                        ProviderPlayback.provider(playlist.provider)
                            ?.resolvePlaylist(playlist.stableId, offset, PROVIDER_PLAYLIST_PAGE_SIZE)
                    }
                }
                val page = outcome.getOrNull()
                if (page != null) {
                    val existing = tracks.mapTo(HashSet()) { it.contentUri }
                    tracks = tracks + page.items.filter { it.contentUri !in existing }
                    nextOffset = page.nextOffset
                } else {
                    Toast.makeText(context, loadError, Toast.LENGTH_SHORT).show()
                }
                loadingMore = false
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .scrollEndHaptic()
            .overScrollVertical(scrollBehavior = scrollBehavior)
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = contentPadding.adjustPadding(
            start = { it + 16.dp },
            end = { it + 16.dp },
            top = { it + 8.dp },
            bottom = { it + 24.dp },
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        overscrollEffect = null,
    ) {
        item(key = "provider_playlist_header", contentType = "header") {
            ProviderPlaylistHeader(
                playlist = playlist,
                trackCount = tracks.size.takeIf { it > 0 } ?: playlist.trackCount,
                onBack = onBack,
                onPlayAll = { if (tracks.isNotEmpty()) onPlayTracks(tracks, 0) },
            )
        }
        when {
            loading && tracks.isEmpty() -> item(key = "provider_playlist_loading") {
                ProviderFeedStatus(
                    text = stringResource(R.string.provider_playlist_loading),
                    loading = true,
                )
            }
            failed && tracks.isEmpty() -> item(key = "provider_playlist_error") {
                ProviderFeedStatus(
                    text = stringResource(R.string.provider_playlist_error),
                    actionText = stringResource(R.string.provider_search_retry),
                    onAction = { reloadToken += 1 },
                )
            }
            tracks.isEmpty() -> item(key = "provider_playlist_empty") {
                ProviderFeedStatus(text = stringResource(R.string.provider_playlist_empty))
            }
            else -> {
                itemsIndexed(
                    items = tracks,
                    key = { _, track -> track.contentUri },
                    contentType = { _, _ -> "track" },
                ) { index, track ->
                    MusicTrackRow(
                        track = track,
                        isCurrent = track.contentUri == currentTrackContentUri,
                        onClick = { onPlayTracks(tracks, index) },
                        onMoreClick = onTrackMore?.let { cb -> { cb(track) } },
                        descriptionMode = MusicTrackDescriptionMode.ArtistAndAlbum,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                    )
                }
                if (nextOffset != null) {
                    item(key = "provider_playlist_more", contentType = "more") {
                        ProviderLoadMoreButton(loading = loadingMore, onClick = loadMore)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderPlaylistHeader(
    playlist: ProviderPlaylist,
    trackCount: Int?,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
) {
    val backInteraction = remember { MutableInteractionSource() }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = backInteraction,
                        indication = null,
                        onClick = onBack,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                    contentDescription = stringResource(R.string.back),
                    modifier = Modifier.size(24.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = playlist.title,
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = playlistSubtitle(playlist.copy(trackCount = trackCount))
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        modifier = Modifier.padding(top = 2.dp),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Button(
            onClick = onPlayAll,
            enabled = trackCount != null && trackCount > 0,
            colors = ButtonDefaults.buttonColorsPrimary(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.PlayFill.toImageVector(),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MiuixTheme.colorScheme.onPrimary,
                )
                Text(
                    text = stringResource(R.string.provider_play_all),
                    style = MiuixTheme.textStyles.button,
                    color = MiuixTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}
