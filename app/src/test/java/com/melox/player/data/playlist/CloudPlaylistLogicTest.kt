package com.melox.player.data.playlist

import com.melox.cloud.api.CloudPlaylist
import com.melox.cloud.api.CloudTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudPlaylistLogicTest {
    @Test
    fun cloudPlaylistKeyRoundTripsOnlyPositiveIds() {
        assertEquals("cloud:17", cloudPlaylistKey(17L))
        assertEquals(17L, "cloud:17".cloudPlaylistIdOrNull())
        assertTrue("cloud:17".isCloudPlaylistId())
        assertNull("cloud:0".cloudPlaylistIdOrNull())
        assertNull("cloud:-1".cloudPlaylistIdOrNull())
        assertNull("local-id".cloudPlaylistIdOrNull())
        assertNull("cloud:".cloudPlaylistIdOrNull())
        assertFalse("local-id".isCloudPlaylistId())
    }

    @Test
    fun cloudPlaylistMapsToReadOnlyLocalPlaylistShape() {
        val playlist = CloudPlaylist(
            id = 9L,
            title = "Liked",
            cover = null,
            count = 2,
            liked = true,
        )
        val tracks = listOf(
            CloudTrack(101L, "First", listOf("Artist"), "Album", 120_000L),
            CloudTrack(202L, "Second", listOf("Artist"), "Album", 180_000L),
        )

        val mapped = cloudPlaylistAsLocalPlaylist(playlist, tracks)

        assertEquals("cloud:9", mapped.id)
        assertEquals("Liked", mapped.name)
        assertEquals(0L, mapped.createdAtEpochMillis)
        assertEquals(0L, mapped.updatedAtEpochMillis)
        assertEquals(listOf("cloud:9:track:101", "cloud:9:track:202"), mapped.entries.map { it.id })
        assertEquals(listOf(-101L, -202L), mapped.entries.map { it.trackSnapshot.id })
        assertEquals(
            listOf("melox://song/101", "melox://song/202"),
            mapped.entries.map { it.trackSnapshot.contentUri },
        )
    }

    @Test
    fun appendingCloudTracksDeduplicatesAcrossPagesAndKeepsOrder() {
        val first = CloudTrack(1L, "One", emptyList(), "", 0L)
        val second = CloudTrack(2L, "Two", emptyList(), "", 0L)
        val third = CloudTrack(3L, "Three", emptyList(), "", 0L)
        val existing = listOf(first, second)

        val merged = appendCloudTracks(existing, listOf(second, third, first))

        assertEquals(listOf(first, second, third), merged)
        assertEquals(existing, appendCloudTracks(existing, listOf(second)))
    }

    @Test
    fun appendingCloudPlaylistsDeduplicatesAndKeepsOrder() {
        val first = CloudPlaylist(1L, "One", null, 1, false)
        val second = CloudPlaylist(2L, "Two", null, 2, false)
        val third = CloudPlaylist(3L, "Three", null, 3, true)

        assertEquals(
            listOf(first, second, third),
            appendCloudPlaylists(listOf(first, second), listOf(second, third)),
        )
    }

    @Test
    fun nextCloudOffsetRequiresForwardProgress() {
        assertEquals(50, nextCloudOffset(0, 50))
        assertNull(nextCloudOffset(0, null))
        assertNull(nextCloudOffset(50, 50))
        assertNull(nextCloudOffset(50, 49))
    }
}
