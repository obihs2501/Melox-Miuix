package com.melox.player.data.playlist

import com.melox.cloud.api.CloudPlaylist
import com.melox.cloud.api.CloudTrack
import com.melox.player.cloud.toMusicTrack
import com.melox.player.model.LocalPlaylist
import com.melox.player.model.PlaylistTrackEntry

internal const val CLOUD_PLAYLIST_ID_PREFIX = "cloud:"
internal const val CLOUD_PLAYLIST_PAGE_SIZE = 50

internal fun cloudPlaylistKey(id: Long): String = "$CLOUD_PLAYLIST_ID_PREFIX$id"

internal fun String.cloudPlaylistIdOrNull(): Long? {
    if (!startsWith(CLOUD_PLAYLIST_ID_PREFIX)) return null
    return removePrefix(CLOUD_PLAYLIST_ID_PREFIX).toLongOrNull()?.takeIf { it > 0L }
}

internal fun String.isCloudPlaylistId(): Boolean = cloudPlaylistIdOrNull() != null

internal fun cloudPlaylistEntryId(playlistId: Long, trackId: Long): String =
    "cloud:$playlistId:track:$trackId"

internal fun cloudPlaylistAsLocalPlaylist(
    playlist: CloudPlaylist,
    tracks: List<CloudTrack>,
): LocalPlaylist = LocalPlaylist(
    id = cloudPlaylistKey(playlist.id),
    name = playlist.title,
    createdAtEpochMillis = 0L,
    updatedAtEpochMillis = 0L,
    entries = tracks.map { track ->
        PlaylistTrackEntry(
            id = cloudPlaylistEntryId(playlist.id, track.id),
            addedAtEpochMillis = 0L,
            trackSnapshot = track.toMusicTrack(),
        )
    },
)

internal fun appendCloudTracks(
    existing: List<CloudTrack>,
    incoming: List<CloudTrack>,
): List<CloudTrack> {
    if (incoming.isEmpty()) return existing
    val seen = existing.mapTo(HashSet()) { it.id }
    val added = incoming.filter { seen.add(it.id) }
    return if (added.isEmpty()) existing else existing + added
}

internal fun appendCloudPlaylists(
    existing: List<CloudPlaylist>,
    incoming: List<CloudPlaylist>,
): List<CloudPlaylist> {
    if (incoming.isEmpty()) return existing
    val seen = existing.mapTo(HashSet()) { it.id }
    val added = incoming.filter { seen.add(it.id) }
    return if (added.isEmpty()) existing else existing + added
}

/** Rejects a next offset that does not advance, preventing an endless pagination loop. */
internal fun nextCloudOffset(currentOffset: Int, pageNextOffset: Int?): Int? =
    pageNextOffset?.takeIf { it > currentOffset }
