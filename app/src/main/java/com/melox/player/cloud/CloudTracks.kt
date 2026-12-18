package com.melox.player.cloud

import com.melox.cloud.api.CloudAudioError
import com.melox.cloud.api.CloudTrack
import com.melox.player.model.MusicTrack

internal fun CloudTrack.toMusicTrack(): MusicTrack {
    require(id > 0)
    return MusicTrack(
        id = -id, title = title, artist = artists.joinToString(" / ").ifEmpty { null },
        album = album.ifBlank { null }, durationMs = durationMs.coerceAtLeast(0),
        dateAddedEpochSeconds = 0, dateModifiedEpochSeconds = 0,
        fileName = null, fileSizeBytes = 0, contentUri = "$CLOUD_SONG_PREFIX$id",
        titleSectionKey = "#", titleSortKey = title.lowercase(), audioPropertiesScanned = true,
    )
}

internal fun com.melox.player.model.PlaybackQueueItem.cloudTrackOrNull(): MusicTrack? {
    val id = contentUri.cloudSongId() ?: return null
    return CloudTrack(id, title, listOfNotNull(artist), album.orEmpty(), durationMs).toMusicTrack()
}

internal enum class FailureAction { Skip, Stop, Retry, SignIn }

internal class CloudFailureCounter {
    private var failures = 0
    fun reset() { failures = 0 }
    fun record(error: CloudAudioError, canAdvance: Boolean): FailureAction = when (error) {
        CloudAudioError.LoginExpired -> FailureAction.SignIn
        CloudAudioError.NetworkError -> FailureAction.Retry
        else -> if (++failures < 3 && canAdvance) FailureAction.Skip else FailureAction.Stop
    }
}
