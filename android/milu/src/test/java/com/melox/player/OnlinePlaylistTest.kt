package com.melox.player

import com.melox.player.data.playlist.resolvePlaylistTracks
import com.melox.player.model.LocalPlaylist
import com.melox.player.model.MusicTrack
import com.melox.player.model.PlaylistTrackEntry
import org.junit.Assert.*
import org.junit.Test

class OnlinePlaylistTest {
    private fun track(id: Long, uri: String) = MusicTrack(
        id = id, contentUri = uri, title = "Title", artist = null, album = null,
        durationMs = 0L, dateAddedEpochSeconds = 0, dateModifiedEpochSeconds = 0,
        fileName = null, fileSizeBytes = 0, titleSortKey = "Title", titleSectionKey = "T",
    )

    @Test fun cloudEntriesDoNotRequireLocalStoragePermission() {
        val online = track(-31, "melox://song/31?title=test")
        val local = track(31, "content://media/external/audio/media/31")
        val entries = listOf(online, local).map { PlaylistTrackEntry(it.id.toString(), 0, it) }
        val playlist = LocalPlaylist("mixed", "Test", 0, 0, entries)
        assertEquals(listOf(true, false), resolvePlaylistTracks(playlist, emptyList(), emptySet()).map { it.available })
        assertFalse(resolvePlaylistTracks(playlist, listOf(local), emptySet()).last().available)
        assertTrue(resolvePlaylistTracks(playlist, listOf(local), setOf(local.contentUri)).all { it.available })
    }
}
