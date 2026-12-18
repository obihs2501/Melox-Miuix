package com.melox.player.ui.screen.library

import com.melox.cloud.api.CloudMusicRepository
import com.melox.cloud.api.CloudPage
import com.melox.cloud.api.CloudPlaylist
import com.melox.cloud.api.CloudTrack
import com.melox.cloud.api.Recommendations
import com.melox.player.cloud.toMusicTrack
import com.melox.player.musicTrack
import com.melox.player.model.MusicTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CloudMusicSearchTest {
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        CloudSearchHistory.clear()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
        CloudSearchHistory.clear()
    }

    @Test
    fun mergeKeepsLocalFirstAndDeduplicatesMetadataAndCloudIds() {
        val localFirst = musicTrack(
            id = 1L,
            title = "Hello, World!",
            dateAddedEpochSeconds = 1L,
            fileName = "1.mp3",
            fileSizeBytes = 1L,
            durationMs = 1_000L,
            artist = "Artist",
        )
        val localSecond = musicTrack(
            id = 2L,
            title = "Local Only",
            dateAddedEpochSeconds = 2L,
            fileName = "2.mp3",
            fileSizeBytes = 2L,
            durationMs = 1_000L,
            artist = "Local",
        )
        val duplicateMeta = cloudTrack(101L, "hello world", "artist").toMusicTrack()
        val remoteHit = cloudTrack(102L, "Remote Hit", "Singer").toMusicTrack()
        val duplicateId = cloudTrack(102L, "Changed", "Other").toMusicTrack()
        val duplicateLocalMeta = cloudTrack(103L, "Local Only!", "local").toMusicTrack()
        val differentArtist = cloudTrack(104L, "Hello World", "Another").toMusicTrack()

        val merged = mergeCloudSearchTracks(
            localTracks = listOf(localFirst, localSecond),
            cloudTracks = listOf(
                duplicateMeta,
                remoteHit,
                duplicateId,
                duplicateLocalMeta,
                differentArtist,
            ),
        )

        assertEquals(
            listOf(1L, 2L, -102L, -104L),
            merged.map(MusicTrack::id),
        )
        assertSame(localFirst, merged[0])
        assertSame(localSecond, merged[1])
        assertSame(remoteHit, merged[2])
        assertSame(differentArtist, merged[3])
    }

    @Test
    fun appendDeduplicatesAcrossPagesAndReusesExistingListWhenUnchanged() {
        val first = cloudTrack(201L).toMusicTrack()
        val second = cloudTrack(202L).toMusicTrack()
        val third = cloudTrack(203L).toMusicTrack()
        val existing = listOf(first, second)

        val appended = appendCloudSearchTracks(
            existing,
            listOf(second, third, first),
        )

        assertEquals(listOf(-201L, -202L, -203L), appended.map(MusicTrack::id))
        assertSame(existing, appendCloudSearchTracks(existing, listOf(first)))
        assertSame(existing, appendCloudSearchTracks(existing, emptyList()))

        val local = musicTrack(
            id = 5L,
            title = "Shared Song",
            dateAddedEpochSeconds = 5L,
            fileName = "5.mp3",
            fileSizeBytes = 5L,
            durationMs = 1_000L,
            artist = "Artist",
        )
        val cloudDuplicate = cloudTrack(205L, "shared song!", "artist").toMusicTrack()
        val localList = listOf(local)
        assertSame(localList, appendCloudSearchTracks(localList, listOf(cloudDuplicate)))
    }

    @Test
    fun historyKeepsNewestFirstDeduplicatesCaseInsensitivelyAndClears() {
        CloudSearchHistory.record("   ")
        CloudSearchHistory.record(" One ")
        CloudSearchHistory.record("Two")
        CloudSearchHistory.record("one")
        assertEquals(listOf("one", "Two"), CloudSearchHistory.queries.toList())

        for (index in 1..12) {
            CloudSearchHistory.record("q$index")
        }
        assertEquals(10, CloudSearchHistory.queries.size)
        assertEquals("q12", CloudSearchHistory.queries.first())
        assertEquals("q3", CloudSearchHistory.queries.last())

        CloudSearchHistory.clear()
        assertTrue(CloudSearchHistory.queries.isEmpty())
    }

    @Test
    fun holderLoadsPagesInOrderAndDeduplicatesRepeatedTracks() {
        val repository = FakeCloudMusicRepository()
        repository.searchHandler = { _, offset, _ ->
            when (offset) {
                0 -> CloudPage(listOf(cloudTrack(1L), cloudTrack(2L)), nextOffset = 2)
                2 -> CloudPage(listOf(cloudTrack(2L), cloudTrack(3L)), nextOffset = null)
                else -> error("unexpected offset $offset")
            }
        }
        val holder = CloudSearchStateHolder(repository, scope)

        holder.search("song", revision = 1L)

        assertEquals("song", holder.query)
        assertEquals(listOf(-1L, -2L), holder.tracks.map(MusicTrack::id))
        assertTrue(holder.loaded)
        assertFalse(holder.loading)
        assertFalse(holder.failed)
        assertTrue(holder.hasMore)
        assertEquals(1, repository.searchCalls.size)

        holder.loadMore()

        assertEquals(listOf(-1L, -2L, -3L), holder.tracks.map(MusicTrack::id))
        assertFalse(holder.hasMore)
        assertEquals(listOf(0, 2), repository.searchCalls.map { it.offset })
        assertTrue(repository.searchCalls.all { it.query == "song" })
        assertTrue(repository.searchCalls.all { it.limit == CLOUD_SEARCH_PAGE_SIZE })

        holder.loadMore()
        assertEquals(2, repository.searchCalls.size)
    }

    @Test
    fun initialFailureCanBeRetried() {
        val repository = FakeCloudMusicRepository()
        var shouldFail = true
        repository.searchHandler = { _, _, _ ->
            if (shouldFail) {
                shouldFail = false
                throw IllegalStateException("offline")
            }
            CloudPage(listOf(cloudTrack(9L)), nextOffset = null)
        }
        val holder = CloudSearchStateHolder(repository, scope)

        holder.search("abc", revision = 1L)

        assertTrue(holder.failed)
        assertTrue(holder.loaded)
        assertFalse(holder.loading)
        assertTrue(holder.tracks.isEmpty())

        holder.retry()

        assertFalse(holder.failed)
        assertTrue(holder.loaded)
        assertFalse(holder.loading)
        assertEquals(listOf(-9L), holder.tracks.map(MusicTrack::id))
        assertEquals(2, repository.searchCalls.size)
    }

    @Test
    fun loadMoreFailureRetriesTheSameOffset() {
        val repository = FakeCloudMusicRepository()
        var failSecondPage = true
        repository.searchHandler = { _, offset, _ ->
            when (offset) {
                0 -> CloudPage(listOf(cloudTrack(1L)), nextOffset = 1)
                1 -> {
                    if (failSecondPage) {
                        failSecondPage = false
                        throw IllegalStateException("offline")
                    }
                    CloudPage(listOf(cloudTrack(2L)), nextOffset = null)
                }
                else -> error("unexpected offset $offset")
            }
        }
        val holder = CloudSearchStateHolder(repository, scope)

        holder.search("abc", revision = 1L)
        holder.loadMore()

        assertTrue(holder.loadMoreFailed)
        assertFalse(holder.loadingMore)
        assertTrue(holder.hasMore)
        assertEquals(listOf(-1L), holder.tracks.map(MusicTrack::id))

        holder.retry()

        assertFalse(holder.loadMoreFailed)
        assertFalse(holder.hasMore)
        assertEquals(listOf(-1L, -2L), holder.tracks.map(MusicTrack::id))
        assertEquals(listOf(0, 1, 1), repository.searchCalls.map { it.offset })
    }

    @Test
    fun sameQuerySkipsUnlessRevisionChanges() {
        val repository = FakeCloudMusicRepository()
        var requestNumber = 0
        repository.searchHandler = { _, _, _ ->
            requestNumber++
            CloudPage(listOf(cloudTrack(requestNumber.toLong())), nextOffset = null)
        }
        val holder = CloudSearchStateHolder(repository, scope)

        holder.search("abc", revision = 1L)
        holder.search("abc", revision = 1L)
        assertEquals(1, repository.searchCalls.size)

        holder.search("abc", revision = 2L)

        assertEquals(2, repository.searchCalls.size)
        assertEquals(listOf(-2L), holder.tracks.map(MusicTrack::id))
    }

    @Test
    fun lateResponseFromPreviousQueryIsIgnored() {
        val repository = FakeCloudMusicRepository()
        repository.searchHandler = { query, _, _ ->
            if (query == "old") {
                try {
                    CompletableDeferred<CloudPage<CloudTrack>>().await()
                } catch (_: CancellationException) {
                }
                CloudPage(listOf(cloudTrack(1L)), nextOffset = null)
            } else {
                CloudPage(listOf(cloudTrack(2L)), nextOffset = null)
            }
        }
        val holder = CloudSearchStateHolder(repository, scope)

        holder.search("old", revision = 1L)
        assertTrue(holder.loading)

        holder.search("new", revision = 1L)

        assertEquals("new", holder.query)
        assertFalse(holder.loading)
        assertEquals(listOf(-2L), holder.tracks.map(MusicTrack::id))
        assertEquals(listOf("old", "new"), repository.searchCalls.map { it.query })
    }

    @Test
    fun clearCancelsPendingRequestAndResetsState() {
        val repository = FakeCloudMusicRepository()
        repository.searchHandler = { _, _, _ ->
            CompletableDeferred<CloudPage<CloudTrack>>().await()
        }
        val holder = CloudSearchStateHolder(repository, scope)

        holder.search("abc", revision = 1L)
        assertTrue(holder.loading)

        holder.clear()

        assertFalse(holder.loading)
        assertEquals("", holder.query)
        assertTrue(holder.tracks.isEmpty())
        assertFalse(holder.loaded)
        assertFalse(holder.failed)
    }

    @Test
    fun resolvePlaybackSelectionFallsBackToCombinedResultsForCloudTrack() {
        val localFirst = musicTrack(1L, "Local 1", 1L, "1.mp3", 1L, 1_000L)
        val localSecond = musicTrack(2L, "Local 2", 2L, "2.mp3", 2L, 1_000L)
        val cloud = cloudTrack(50L).toMusicTrack()
        val combined = listOf(localFirst, cloud, localSecond)
        val localQueue = listOf(localFirst, localSecond)

        val cloudSelection = requireNotNull(
            resolveMusicPlaybackSelection(
                displayedTracks = combined,
                queueTracks = localQueue,
                query = "query",
                selectedIndex = 1,
            ),
        )
        assertEquals(1, cloudSelection.second)
        assertSame(combined, cloudSelection.first)

        val localSelection = requireNotNull(
            resolveMusicPlaybackSelection(
                displayedTracks = combined,
                queueTracks = localQueue,
                query = "query",
                selectedIndex = 0,
            ),
        )
        assertEquals(0, localSelection.second)
        assertSame(localQueue, localSelection.first)
    }
}

private data class SearchCall(
    val query: String,
    val offset: Int,
    val limit: Int,
)

private class FakeCloudMusicRepository : CloudMusicRepository {
    override val likedIds: StateFlow<Set<Long>> = MutableStateFlow(emptySet())
    override val likesRevision = MutableStateFlow<Long?>(null)
    override suspend fun trackDetails(id: Long): CloudTrack? = null
    override suspend fun songRadio(): List<CloudTrack> = error("unused")
    override suspend fun recommendedPlaylists(): List<CloudPlaylist> = error("unused")

    val searchCalls = mutableListOf<SearchCall>()

    var searchHandler: suspend (query: String, offset: Int, limit: Int) -> CloudPage<CloudTrack> =
        { _, _, _ -> CloudPage(emptyList(), nextOffset = null) }

    override suspend fun recommendations(): Recommendations =
        error("unused")

    override suspend fun search(query: String, offset: Int, limit: Int): CloudPage<CloudTrack> {
        searchCalls += SearchCall(query, offset, limit)
        return searchHandler(query, offset, limit)
    }

    override suspend fun playlists(offset: Int, limit: Int): CloudPage<CloudPlaylist> =
        error("unused")

    override suspend fun playlist(id: Long, offset: Int, limit: Int): CloudPage<CloudTrack> =
        error("unused")

    override suspend fun refreshLikes() = Unit

    override suspend fun setLiked(trackId: Long, liked: Boolean, revision: Long) = Unit
}

private fun cloudTrack(
    id: Long,
    title: String = "Song $id",
    artist: String = "Artist $id",
): CloudTrack = CloudTrack(
    id = id,
    title = title,
    artists = listOf(artist),
    album = "Album",
    durationMs = 1_000L,
)
