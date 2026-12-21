package com.melox.player.data.playlist

import com.melox.cloud.api.CloudPlaylist
import com.melox.cloud.api.CloudTrack
import com.melox.player.cloud.toMusicTrack
import com.melox.player.model.LocalPlaylist
import com.melox.player.model.MusicTrack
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
): LocalPlaylist = cloudTracksAsLocalPlaylist(cloudPlaylistKey(playlist.id), playlist.title, tracks)

/** Read-only playlist projection for cloud album / artist / playlist track lists. */
internal fun cloudTracksAsLocalPlaylist(
    id: String,
    name: String,
    tracks: List<CloudTrack>,
): LocalPlaylist = LocalPlaylist(
    id = id,
    name = name,
    createdAtEpochMillis = 0L,
    updatedAtEpochMillis = 0L,
    entries = tracks.map { track ->
        PlaylistTrackEntry(
            id = "$id:track:${track.id}",
            addedAtEpochMillis = 0L,
            trackSnapshot = track.toMusicTrack(),
        )
    },
)

/** Read-only playlist projection for already-converted cloud tracks (e.g. paged artist songs). */
internal fun cloudMusicTracksAsLocalPlaylist(
    id: String,
    name: String,
    tracks: List<MusicTrack>,
): LocalPlaylist = LocalPlaylist(
    id = id,
    name = name,
    createdAtEpochMillis = 0L,
    updatedAtEpochMillis = 0L,
    entries = tracks.mapIndexed { index, track ->
        val key = track.contentUri.substringAfterLast('/').ifBlank { index.toString() }
        PlaylistTrackEntry(
            id = "$id:track:$key",
            addedAtEpochMillis = 0L,
            trackSnapshot = track,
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
