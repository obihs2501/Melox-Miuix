package com.milu.music.ui.screen.playlist

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.cloud.cloudSongId
import com.milu.music.model.MusicTrack
import com.milu.music.model.QueueInsertion
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.OverlayBottomSheet
import com.milu.music.ui.component.OverlayDialog
import com.milu.music.ui.component.OverlayDropdownMenu
import com.milu.music.ui.component.library.MusicTrackSummary
import com.milu.music.ui.component.library.queueInsertionMenuItems
import com.milu.music.ui.component.overScrollVertical
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.glass.GlassCard as Card
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val CloudActionIconSize = 24.dp
private val CloudActionSummaryArtworkSize = 56.dp
private val CloudActionSummaryArtworkCornerRadius = 8.dp

/** In-app navigation for cloud album / artist pages; null falls back to the web page. */
internal class CloudNavigator(
    val openAlbum: (Long) -> Unit,
    val openArtist: (Long) -> Unit,
)

internal val LocalCloudNavigator = staticCompositionLocalOf<CloudNavigator?> { null }

@Composable
internal fun CloudTrackActionsOverlay(
    track: MusicTrack?,
    onDismiss: () -> Unit,
    onAddToQueue: (List<MusicTrack>, QueueInsertion, () -> Unit) -> Unit,
    onAddToPlaylist: (MusicTrack) -> Unit,
    onOpenAudioSettings: (() -> Unit)? = null,
) {
    var retainedTrack by remember { mutableStateOf<MusicTrack?>(null) }
    LaunchedEffect(track) {
        if (track != null) retainedTrack = track
    }
    val displayedTrack = track ?: retainedTrack
    val id = displayedTrack?.contentUri?.cloudSongId() ?: return
    val context = LocalContext.current
    val app = context.applicationContext as MeloxApplication
    val likes = app.cloudLikes
    val liked by remember(id, likes) { likes.changes.map { likes.liked(id) } }
        .collectAsStateWithLifecycle(initialValue = likes.liked(id))
    var info by remember(id) { mutableStateOf(false) }
    val scope = androidx.compose.runtime.key(id) { rememberCoroutineScope() }
    val navigationBarBottomPadding = WindowInsets.navigationBars
        .asPaddingValues()
        .calculateBottomPadding()
    val actionsScrollState = rememberScrollState()
    val navigator = LocalCloudNavigator.current
    fun openDetails(album: Boolean) {
        scope.launch {
            try {
                val details = app.cloud.music.trackDetails(id) ?: error("Missing track")
                ensureActive()
                val path = if (album) "album" else "artist"
                val target = (if (album) details.albumId else details.artistIds.firstOrNull())
                    ?.takeIf { it > 0L } ?: error("Missing detail")
                onDismiss()
                val open = if (album) navigator?.openAlbum else navigator?.openArtist
                if (open != null) {
                    open(target)
                } else {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://music.163.com/$path?id=$target")))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(context, R.string.cloud_details_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    if (info && displayedTrack != null) {
        OverlayDialog(
            show = true, title = stringResource(R.string.music_song_info),
            summary = stringResource(
                R.string.cloud_track_info, displayedTrack.title.orEmpty(), displayedTrack.artist.orEmpty(),
                displayedTrack.album.orEmpty(), android.text.format.DateUtils.formatElapsedTime(displayedTrack.durationMs / 1000), id,
            ),
            onDismissRequest = { info = false },
        ) {}
    }
    OverlayBottomSheet(
        show = track != null,
        enableWindowDim = true,
        progressiveBlur = true,
        scrollOffset = { actionsScrollState.value.toFloat() },
        headerBottomContent = {
            displayedTrack?.let { selected ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                ) {
                    MusicTrackSummary(
                        track = selected,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, top = 12.dp, end = 16.dp, bottom = 12.dp),
                        artworkSize = CloudActionSummaryArtworkSize,
                        artworkCornerRadius = CloudActionSummaryArtworkCornerRadius,
                    )
                }
            }
        },
        onDismissRequest = onDismiss,
        onDismissFinished = {
            actionsScrollState.dispatchRawDelta(-actionsScrollState.value.toFloat())
            retainedTrack = null
        },
    ) { headerPadding ->
        displayedTrack?.let { selected ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .overScrollVertical(isEnabled = { actionsScrollState.maxValue > 0 })
                    .verticalScroll(actionsScrollState, overscrollEffect = null)
                    .padding(headerPadding)
                    .padding(bottom = navigationBarBottomPadding + 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                ) {
                    CloudAction(
                        icon = if (liked) {
                            MiuixIcons.Symbol.FavoritesFill.toImageVector()
                        } else {
                            MiuixIcons.Symbol.Favorites.toImageVector()
                        },
                        text = stringResource(if (liked) R.string.cloud_unlike else R.string.cloud_like),
                        tint = if (liked) MiuixTheme.colorScheme.primary else null,
                        onClick = { likes.toggle(id) },
                    )
                    OverlayDropdownMenu(
                        title = stringResource(R.string.music_add_to_queue),
                        modifier = Modifier.fillMaxWidth(),
                        startAction = {
                            CloudActionIcon(MiuixIcons.Symbol.AddCircle.toImageVector())
                        },
                        entry = DropdownEntry(
                            items = queueInsertionMenuItems { position ->
                                onAddToQueue(listOf(selected), position, onDismiss)
                            },
                        ),
                    )
                    CloudAction(
                        icon = MiuixIcons.Symbol.Album2.toImageVector(),
                        text = stringResource(R.string.song_info_album),
                        summary = selected.album,
                        onClick = { openDetails(true) },
                    )
                    CloudAction(
                        icon = MiuixIcons.Symbol.AccountsSync.toImageVector(),
                        text = stringResource(R.string.song_info_artist),
                        summary = selected.artist,
                        onClick = { openDetails(false) },
                    )
                    CloudAction(
                        icon = MiuixIcons.Symbol.CopyEditPoint.toImageVector(),
                        text = stringResource(R.string.playlist_add_to),
                        onClick = {
                            onAddToPlaylist(selected)
                            onDismiss()
                        },
                    )
                    CloudAction(
                        icon = MiuixIcons.Symbol.Info.toImageVector(),
                        text = stringResource(R.string.music_song_info),
                        onClick = { info = true },
                    )
                    CloudAction(
                        icon = MiuixIcons.Symbol.Share.toImageVector(),
                        text = stringResource(R.string.music_share),
                        onClick = {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "https://music.163.com/song?id=$id")
                            }
                            try {
                                context.startActivity(Intent.createChooser(share, context.getString(R.string.music_share)))
                            } catch (_: android.content.ActivityNotFoundException) {
                                Toast.makeText(context, R.string.cloud_details_failed, Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                    onOpenAudioSettings?.let { openAudioSettings ->
                        CloudAction(
                            icon = MiuixIcons.Symbol.Tune.toImageVector(),
                            text = stringResource(R.string.playback_audio_settings),
                            onClick = {
                                onDismiss()
                                openAudioSettings()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudActionIcon(
    icon: ImageVector,
    tint: Color? = null,
) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(CloudActionIconSize),
        tint = tint ?: MiuixTheme.colorScheme.onSurfaceVariantActions,
    )
}

@Composable
private fun CloudAction(
    icon: ImageVector,
    text: String,
    summary: String? = null,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    if (summary != null) {
        BasicComponent(
            title = text,
            summary = summary,
            startAction = { CloudActionIcon(icon, tint) },
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        BasicComponent(
            title = text,
            startAction = { CloudActionIcon(icon, tint) },
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
