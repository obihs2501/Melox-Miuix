package com.milu.music.ui.component.library

import androidx.compose.runtime.staticCompositionLocalOf
import com.milu.music.model.MusicTrack

internal data class TrackMutationActions(
    val hiddenContentUris: Set<String>,
    val onHide: (MusicTrack) -> Unit,
    val onRestore: (Set<String>) -> Unit,
    val onDelete: (MusicTrack) -> Unit,
)

internal val LocalTrackMutationActions = staticCompositionLocalOf<TrackMutationActions?> { null }
