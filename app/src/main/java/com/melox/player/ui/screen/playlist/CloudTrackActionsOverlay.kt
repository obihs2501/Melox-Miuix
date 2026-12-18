package com.melox.player.ui.screen.playlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
    OverlayBottomSheet(
        show = track != null,
        title = displayedTrack?.title ?: stringResource(R.string.music_unknown_title),
        enableWindowDim = true,
        onDismissRequest = onDismiss,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PageCard(modifier = Modifier.fillMaxWidth()) {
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
