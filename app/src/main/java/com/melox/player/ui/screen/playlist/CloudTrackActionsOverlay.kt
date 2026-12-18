package com.melox.player.ui.screen.playlist

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.melox.player.MeloxApplication
import com.melox.player.cloud.cloudSongId
import com.melox.player.ui.component.OverlayDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.melox.player.R
import com.melox.player.model.MusicTrack
import com.melox.player.model.QueueInsertion
import com.melox.player.ui.component.OverlayBottomSheet
import com.melox.player.ui.component.OverlayDropdownMenu
import com.melox.player.ui.component.PageCard
import com.melox.player.ui.component.library.queueInsertionMenuItems
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownEntry

@Composable
internal fun CloudTrackActionsOverlay(
    track: MusicTrack?,
    onDismiss: () -> Unit,
    onAddToQueue: (List<MusicTrack>, QueueInsertion, () -> Unit) -> Unit,
    onAddToPlaylist: (MusicTrack) -> Unit,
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
    fun openDetails(album: Boolean) {
        scope.launch {
            try {
                val details = app.cloud.music.trackDetails(id) ?: error("Missing track")
                ensureActive()
                val path = if (album) "album" else "artist"
                val target = (if (album) details.albumId else details.artistIds.firstOrNull())
                    ?.takeIf { it > 0L } ?: error("Missing detail")
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://music.163.com/$path?id=$target")))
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
        title = displayedTrack?.title ?: stringResource(R.string.music_unknown_title),
        enableWindowDim = true,
        onDismissRequest = onDismiss,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PageCard(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = stringResource(if (liked) R.string.cloud_unlike else R.string.cloud_like),
                    onClick = { likes.toggle(id) },
                )
                OverlayDropdownMenu(
                    title = stringResource(R.string.music_add_to_queue),
                    modifier = Modifier.fillMaxWidth(),
                    entry = DropdownEntry(
                        items = queueInsertionMenuItems { position ->
                            displayedTrack?.let { selected ->
                                onAddToQueue(listOf(selected), position, onDismiss)
                            }
                        },
                    ),
                )
                BasicComponent(
                    title = stringResource(R.string.song_info_album),
                    summary = displayedTrack?.album,
                    onClick = { openDetails(true) },
                )
                BasicComponent(
                    title = stringResource(R.string.song_info_artist),
                    summary = displayedTrack?.artist,
                    onClick = { openDetails(false) },
                )
                BasicComponent(
                    title = stringResource(R.string.music_song_info),
                    onClick = { info = true },
                )
                BasicComponent(
                    title = stringResource(R.string.music_share),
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
                BasicComponent(
                    title = stringResource(R.string.playlist_add_to),
                    onClick = {
                        displayedTrack?.let { selected ->
                            onAddToPlaylist(selected)
                            onDismiss()
                        }
                    },
                )
            }
        }
    }
}
