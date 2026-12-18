package com.melox.player.ui.screen.playlist

import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import com.melox.cloud.api.CloudMusicRepository
import com.melox.cloud.api.CloudPage
import com.melox.cloud.api.CloudPlaylist
import com.melox.cloud.api.CloudTrack
import com.melox.cloud.api.Recommendations
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudPlaylistsStateTest {
    @Test
    fun loginExpiredIsDistinguishedAndClearedByRefresh() = runBlocking {
        val repository = FakeMusic()
        repository.playlistsHandler = { _, _ -> throw CloudException(CloudError.LoginExpired) }
        val state = CloudPlaylistsState(repository, this)

        state.refresh()
        yield()

        assertTrue(state.signedIn)
        assertTrue(state.loginExpired)
        assertTrue(state.failed)
        assertTrue(state.loaded)
        assertFalse(state.loading)

        repository.playlistsHandler = { _, _ -> CloudPage(listOf(playlist(1L, liked = false)), null) }
        state.refresh()
        assertFalse(state.loginExpired)
        yield()

        assertFalse(state.loginExpired)
        assertFalse(state.failed)
        assertEquals(listOf(1L), state.playlists.map(CloudPlaylist::id))
    }

    @Test
    fun signedOutStateIsGuestAndClearsLoginExpired() = runBlocking {
        val repository = FakeMusic()
        repository.playlistsHandler = { _, _ -> throw CloudException(CloudError.LoginExpired) }
        val state = CloudPlaylistsState(repository, this)

        state.refresh()
        yield()
        state.onSignedOut()

        assertFalse(state.signedIn)
        assertFalse(state.loginExpired)
        assertFalse(state.loaded)
        assertFalse(state.failed)
        assertTrue(state.playlists.isEmpty())
    }

    @Test
    fun likedPlaylistsArePinnedToTopAcrossPages() = runBlocking {
        val repository = FakeMusic()
        repository.playlistsHandler = { offset, _ ->
            when (offset) {
                0 -> CloudPage(
                    listOf(playlist(1L, liked = false), playlist(2L, liked = true)),
                    nextOffset = 2,
                )
                else -> CloudPage(
                    listOf(playlist(3L, liked = true), playlist(4L, liked = false)),
                    nextOffset = null,
                )
            }
        }
        val state = CloudPlaylistsState(repository, this)

        state.refresh()
        yield()
        assertEquals(listOf(2L, 1L), state.playlists.map(CloudPlaylist::id))
        assertTrue(state.hasMore)

        state.loadMore()
        yield()
        assertEquals(listOf(2L, 3L, 1L, 4L), state.playlists.map(CloudPlaylist::id))
        assertFalse(state.hasMore)
    }

    @Test
    fun paginationFailureKeepsLoadedPlaylistsAndRetriesTheSamePage() = runBlocking {
        val repository = FakeMusic()
        var failNextPage = true
        repository.playlistsHandler = { offset, _ ->
            when (offset) {
                0 -> CloudPage(listOf(playlist(1L)), nextOffset = 1)
                else -> if (failNextPage) {
                    throw CloudException(CloudError.NetworkError)
                } else {
                    CloudPage(listOf(playlist(2L)), nextOffset = null)
                }
            }
        }
        val state = CloudPlaylistsState(repository, this)

        state.refresh()
        yield()
        state.loadMore()
        yield()

        assertTrue(state.loadMoreFailed)
        assertFalse(state.loadingMore)
        assertFalse(state.failed)
        assertEquals(listOf(1L), state.playlists.map(CloudPlaylist::id))

        failNextPage = false
        state.retry()
        yield()

        assertFalse(state.loadMoreFailed)
        assertEquals(listOf(1L, 2L), state.playlists.map(CloudPlaylist::id))
        assertFalse(state.hasMore)
    }

    @Test
    fun loginExpiredDuringPaginationStopsFurtherPageRequestsUntilRefresh() = runBlocking {
        val repository = FakeMusic()
        var calls = 0
        repository.playlistsHandler = { offset, _ ->
            calls++
            when (offset) {
                0 -> CloudPage(listOf(playlist(1L)), nextOffset = 1)
                else -> throw CloudException(CloudError.LoginExpired)
            }
        }
        val state = CloudPlaylistsState(repository, this)

        state.refresh()
        yield()
        state.loadMore()
        yield()

        assertTrue(state.loginExpired)
        assertTrue(state.loadMoreFailed)
        assertEquals(2, calls)

        state.loadMore()
        yield()
        assertEquals(2, calls)
    }

    @Test
    fun refreshFailureCanBeRetriedAndEmptyPageStillLoads() = runBlocking {
        val repository = FakeMusic()
        repository.playlistsHandler = { _, _ -> throw CloudException(CloudError.NetworkError) }
        val state = CloudPlaylistsState(repository, this)

        state.refresh()
        yield()
        assertTrue(state.failed)
        assertTrue(state.loaded)
        assertFalse(state.loginExpired)

        repository.playlistsHandler = { _, _ -> CloudPage(emptyList(), null) }
        state.retry()
        yield()
        assertFalse(state.failed)
        assertTrue(state.loaded)
        assertTrue(state.playlists.isEmpty())
    }

    @Test
    fun likedSortIsStableWithinEachGroup() {
        val ordered = sortCloudPlaylists(
            listOf(
                playlist(1L, liked = false),
                playlist(2L, liked = true),
                playlist(3L, liked = false),
                playlist(4L, liked = true),
            ),
        )
        assertEquals(listOf(2L, 4L, 1L, 3L), ordered.map(CloudPlaylist::id))
    }

    private fun playlist(id: Long, liked: Boolean = false): CloudPlaylist =
        CloudPlaylist(id = id, title = "Playlist $id", cover = null, count = 1, liked = liked)

    private class FakeMusic : CloudMusicRepository {
        override val likedIds = MutableStateFlow(emptySet<Long>())
        override val likesRevision = MutableStateFlow<Long?>(1L)
        var playlistsHandler: suspend (Int, Int) -> CloudPage<CloudPlaylist> = { _, _ ->
            CloudPage(emptyList(), null)
        }

        override suspend fun playlists(offset: Int, limit: Int): CloudPage<CloudPlaylist> =
            playlistsHandler(offset, limit)

        override suspend fun trackDetails(id: Long): CloudTrack? = null
        override suspend fun recommendations(): Recommendations = error("unused")
        override suspend fun songRadio(): List<CloudTrack> = error("unused")
        override suspend fun recommendedPlaylists(): List<CloudPlaylist> = error("unused")
        override suspend fun search(query: String, offset: Int, limit: Int): CloudPage<CloudTrack> = error("unused")
        override suspend fun playlist(id: Long, offset: Int, limit: Int): CloudPage<CloudTrack> = error("unused")
        override suspend fun refreshLikes() = Unit
        override suspend fun setLiked(trackId: Long, liked: Boolean, revision: Long) = Unit
    }
}
