package com.melox.player.ui.screen.home

import com.melox.cloud.api.CloudMusicRepository
import com.melox.cloud.api.CloudPage
import com.melox.cloud.api.CloudPlaylist
import com.melox.cloud.api.CloudTrack
import com.melox.cloud.api.RecommendationType
import com.melox.cloud.api.Recommendations
import com.melox.player.model.MusicTrack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudHomeRecommendationsTest {
    @Test
    fun loadSkipsDuplicateKeyAndMapsCloudTracks() = runBlocking {
        val repository = FakeCloudMusicRepository()
        repository.recommendationsHandler = {
            Recommendations(
                type = RecommendationType.NewChineseSongs,
                tracks = listOf(cloudTrack(1L), cloudTrack(2L)),
            )
        }
        val controller = CloudHomeRecommendationController(repository)
        val key = CloudHomeAccountKey(accountId = null, revision = 0L)

        controller.load(key)
        controller.load(key)

        val loaded = controller.state as CloudHomeRecommendationState.Loaded
        assertEquals(RecommendationType.NewChineseSongs, loaded.type)
        assertEquals(listOf(-1L, -2L), loaded.tracks.map(MusicTrack::id))
        assertEquals(listOf("melox://song/1", "melox://song/2"), loaded.tracks.map(MusicTrack::contentUri))
        assertEquals(1, repository.recommendationCalls)
    }

    @Test
    fun failureStaysFailedUntilExplicitRetry() = runBlocking {
        val repository = FakeCloudMusicRepository()
        repository.recommendationsHandler = { throw IllegalStateException("offline") }
        val controller = CloudHomeRecommendationController(repository)
        val key = CloudHomeAccountKey(accountId = 7L, revision = 1L)

        controller.load(key)
        assertTrue(controller.state is CloudHomeRecommendationState.Failed)

        controller.load(key)
        assertTrue(controller.state is CloudHomeRecommendationState.Failed)
        assertEquals(1, repository.recommendationCalls)

        controller.retry()
        assertTrue(controller.state is CloudHomeRecommendationState.Loading)
        assertEquals(1, controller.retryToken)

        repository.recommendationsHandler = {
            Recommendations(RecommendationType.Daily, listOf(cloudTrack(3L)))
        }
        controller.load(key)

        val loaded = controller.state as CloudHomeRecommendationState.Loaded
        assertEquals(RecommendationType.Daily, loaded.type)
        assertEquals(listOf(-3L), loaded.tracks.map(MusicTrack::id))
        assertEquals(2, repository.recommendationCalls)
    }

    @Test
    fun accountOrRevisionChangeLoadsAgain() = runBlocking {
        val repository = FakeCloudMusicRepository()
        var requestNumber = 0
        repository.recommendationsHandler = {
            requestNumber++
            Recommendations(
                type = if (requestNumber == 1) {
                    RecommendationType.NewChineseSongs
                } else {
                    RecommendationType.Daily
                },
                tracks = listOf(cloudTrack(requestNumber.toLong())),
            )
        }
        val controller = CloudHomeRecommendationController(repository)

        controller.load(CloudHomeAccountKey(accountId = null, revision = 0L))
        assertEquals(
            RecommendationType.NewChineseSongs,
            (controller.state as CloudHomeRecommendationState.Loaded).type,
        )

        controller.load(CloudHomeAccountKey(accountId = 7L, revision = 1L))
        val accountLoaded = controller.state as CloudHomeRecommendationState.Loaded
        assertEquals(RecommendationType.Daily, accountLoaded.type)
        assertEquals(listOf(-2L), accountLoaded.tracks.map(MusicTrack::id))

        controller.load(CloudHomeAccountKey(accountId = 7L, revision = 2L))
        val revisedLoaded = controller.state as CloudHomeRecommendationState.Loaded
        assertEquals(listOf(-3L), revisedLoaded.tracks.map(MusicTrack::id))
        assertEquals(3, repository.recommendationCalls)
    }

    @Test
    fun emptyCloudRecommendationsStillLoadAsLoaded() = runBlocking {
        val repository = FakeCloudMusicRepository()
        repository.recommendationsHandler = {
            Recommendations(RecommendationType.Daily, emptyList())
        }
        val controller = CloudHomeRecommendationController(repository)

        controller.load(CloudHomeAccountKey(accountId = 1L, revision = 1L))

        val loaded = controller.state as CloudHomeRecommendationState.Loaded
        assertEquals(RecommendationType.Daily, loaded.type)
        assertTrue(loaded.tracks.isEmpty())
    }

    @Test
    fun cancellationResetsAttemptAndAllowsReload() = runBlocking {
        val repository = FakeCloudMusicRepository()
        val pending = CompletableDeferred<Recommendations>()
        var shouldSuspend = true
        repository.recommendationsHandler = {
            if (shouldSuspend) {
                pending.await()
            } else {
                Recommendations(RecommendationType.Daily, listOf(cloudTrack(7L)))
            }
        }
        val controller = CloudHomeRecommendationController(repository)
        val key = CloudHomeAccountKey(accountId = 5L, revision = 1L)

        val job = launch(Dispatchers.Unconfined) {
            controller.load(key)
        }
        assertTrue(controller.state is CloudHomeRecommendationState.Loading)

        job.cancelAndJoin()
        assertTrue(controller.state is CloudHomeRecommendationState.Loading)

        shouldSuspend = false
        controller.load(key)

        val loaded = controller.state as CloudHomeRecommendationState.Loaded
        assertEquals(listOf(-7L), loaded.tracks.map(MusicTrack::id))
        assertEquals(2, repository.recommendationCalls)
    }

    @Test
    fun songRadioLoadsMapsTracksAndSkipsDuplicateKey() = runBlocking {
        val repository = FakeCloudMusicRepository()
        repository.songRadioHandler = { listOf(cloudTrack(10L), cloudTrack(11L)) }
        val controller = CloudSongRadioController(repository)
        val key = CloudHomeAccountKey(accountId = null, revision = 0L)

        controller.load(key)
        controller.load(key)

        val loaded = controller.state as CloudSongRadioState.Loaded
        assertEquals(listOf(-10L, -11L), loaded.tracks.map(MusicTrack::id))
        assertEquals(1, repository.songRadioCalls)
    }

    @Test
    fun songRadioRefreshFetchesNewBatchAndDropsStaleResponse() = runBlocking {
        val repository = FakeCloudMusicRepository()
        val first = CompletableDeferred<List<CloudTrack>>()
        val second = CompletableDeferred<List<CloudTrack>>()
        var calls = 0
        repository.songRadioHandler = {
            calls++
            if (calls == 1) first.await() else second.await()
        }
        val controller = CloudSongRadioController(repository)
        val key = CloudHomeAccountKey(accountId = 1L, revision = 1L)

        val firstJob = launch(Dispatchers.Unconfined) { controller.load(key) }
        assertTrue(controller.state is CloudSongRadioState.Loading)

        controller.refresh()
        assertEquals(1, controller.retryToken)
        val secondJob = launch(Dispatchers.Unconfined) { controller.load(key) }
        second.complete(listOf(cloudTrack(2L)))
        secondJob.join()
        first.complete(listOf(cloudTrack(1L)))
        firstJob.join()

        val loaded = controller.state as CloudSongRadioState.Loaded
        assertEquals(listOf(-2L), loaded.tracks.map(MusicTrack::id))
        assertEquals(2, repository.songRadioCalls)
    }

    @Test
    fun songRadioFailureRetriesExplicitly() = runBlocking {
        val repository = FakeCloudMusicRepository()
        repository.songRadioHandler = { throw IllegalStateException("login required") }
        val controller = CloudSongRadioController(repository)
        val key = CloudHomeAccountKey(accountId = null, revision = 0L)

        controller.load(key)
        assertTrue(controller.state is CloudSongRadioState.Failed)
        controller.load(key)
        assertEquals(1, repository.songRadioCalls)

        repository.songRadioHandler = { listOf(cloudTrack(4L)) }
        controller.retry()
        controller.load(key)

        val loaded = controller.state as CloudSongRadioState.Loaded
        assertEquals(listOf(-4L), loaded.tracks.map(MusicTrack::id))
        assertEquals(2, repository.songRadioCalls)
    }

    @Test
    fun recommendedPlaylistsLoadOnceAndRefreshByAccountRevision() = runBlocking {
        val repository = FakeCloudMusicRepository()
        var requestNumber = 0
        repository.recommendedPlaylistsHandler = {
            requestNumber++
            listOf(cloudPlaylist(requestNumber.toLong()))
        }
        val controller = CloudRecommendedPlaylistsController(repository)
        val key = CloudHomeAccountKey(accountId = 3L, revision = 1L)

        controller.load(key)
        controller.load(key)
        val first = controller.state as CloudRecommendedPlaylistsState.Loaded
        assertEquals(listOf(1L), first.playlists.map(CloudPlaylist::id))
        assertEquals(1, repository.recommendedPlaylistCalls)

        controller.load(CloudHomeAccountKey(accountId = 3L, revision = 2L))
        val revised = controller.state as CloudRecommendedPlaylistsState.Loaded
        assertEquals(listOf(2L), revised.playlists.map(CloudPlaylist::id))
        assertEquals(2, repository.recommendedPlaylistCalls)
    }

    @Test
    fun recommendedPlaylistsEmptyAndFailureStayVisible() = runBlocking {
        val repository = FakeCloudMusicRepository()
        repository.recommendedPlaylistsHandler = { throw IllegalStateException("denied") }
        val controller = CloudRecommendedPlaylistsController(repository)
        val key = CloudHomeAccountKey(accountId = null, revision = 0L)

        controller.load(key)
        assertTrue(controller.state is CloudRecommendedPlaylistsState.Failed)

        repository.recommendedPlaylistsHandler = { emptyList() }
        controller.retry()
        controller.load(key)
        val loaded = controller.state as CloudRecommendedPlaylistsState.Loaded
        assertTrue(loaded.playlists.isEmpty())
        assertEquals(2, repository.recommendedPlaylistCalls)
    }
}

private class FakeCloudMusicRepository : CloudMusicRepository {
    override val likedIds: StateFlow<Set<Long>> = MutableStateFlow(emptySet())
    override val likesRevision = MutableStateFlow<Long?>(null)
    override suspend fun trackDetails(id: Long): CloudTrack? = null

    var recommendationCalls = 0

    var recommendationsHandler: suspend () -> Recommendations = {
        Recommendations(RecommendationType.NewChineseSongs, emptyList())
    }

    override suspend fun recommendations(): Recommendations {
        recommendationCalls++
        return recommendationsHandler()
    }

    var songRadioCalls = 0

    var songRadioHandler: suspend () -> List<CloudTrack> = { emptyList() }

    override suspend fun songRadio(): List<CloudTrack> {
        songRadioCalls++
        return songRadioHandler()
    }

    var recommendedPlaylistCalls = 0

    var recommendedPlaylistsHandler: suspend () -> List<CloudPlaylist> = { emptyList() }

    override suspend fun recommendedPlaylists(): List<CloudPlaylist> {
        recommendedPlaylistCalls++
        return recommendedPlaylistsHandler()
    }

    override suspend fun search(query: String, offset: Int, limit: Int): CloudPage<CloudTrack> =
        error("unused")

    override suspend fun playlists(offset: Int, limit: Int): CloudPage<CloudPlaylist> =
        error("unused")

    override suspend fun playlist(id: Long, offset: Int, limit: Int): CloudPage<CloudTrack> =
        error("unused")

    override suspend fun refreshLikes() = Unit

    override suspend fun setLiked(trackId: Long, liked: Boolean, revision: Long) = Unit
}

private fun cloudTrack(id: Long): CloudTrack = CloudTrack(
    id = id,
    title = "Song $id",
    artists = listOf("Artist"),
    album = "Album",
    durationMs = 1_000L,
)

private fun cloudPlaylist(id: Long): CloudPlaylist = CloudPlaylist(
    id = id,
    title = "Playlist $id",
    cover = null,
    count = 5,
    liked = false,
)
