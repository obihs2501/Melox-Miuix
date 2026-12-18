package com.melox.player

import com.melox.cloud.api.*
import com.melox.player.cloud.CloudLikes
import com.melox.player.cloud.cloudTrackOrNull
import com.melox.player.model.PlaybackQueueItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class CloudLikesTest {
    private val account = MutableStateFlow(CloudAccountState(active = CloudAccount(1, "one"), revision = 1))
    private val music = Music()
    private val failures = mutableListOf<Long>()

    @Test fun repeatedTapsCoalesceAndFailureRollsBackOnlyThatSong() = runBlocking {
        val likes = CloudLikes(account, music, this, { id, _ -> failures.add(id) })
        likes.toggle(42)
        likes.toggle(42)
        likes.toggle(55)
        assertTrue(likes.liked(42))
        assertTrue(likes.liked(55))
        yield()
        assertEquals(listOf(42L, 55L), music.calls)
        music.result.complete(false)
        yield()
        assertFalse(likes.liked(42))
        assertTrue(likes.liked(55))
        assertEquals(listOf(42L), failures)
    }

    @Test fun oldAccountCannotRollbackNewSongOrPublishItsFailure() = runBlocking {
        val likes = CloudLikes(account, music, this, { id, _ -> failures.add(id) })
        likes.toggle(42)
        yield()
        account.value = CloudAccountState(active = CloudAccount(2, "two"), revision = 2)
        assertFalse(likes.liked(42))
        music.likedIds.value = setOf(42L)
        music.likesRevision.value = 2
        music.result.complete(false)
        yield()
        assertTrue(likes.liked(42))
        assertTrue(failures.isEmpty())
    }

    @Test fun emptyHeartBeforeInitialSyncDoesNotUnlikeAnExistingSong() = runBlocking {
        music.likesRevision.value = null
        val likes = CloudLikes(account, music, this, { _, _ -> fail() })
        likes.toggle(42)
        yield()
        assertTrue(likes.liked(42))
        assertTrue(music.calls.isEmpty())
    }

    @Test fun restoredQueueUsesCanonicalUriForPlayerActions() {
        val item = PlaybackQueueItem("-42", -42, "melox://song/42", "Song", "Artist", "Album", 123, 0, 0)
        val track = requireNotNull(item.cloudTrackOrNull())
        assertEquals(-42L, track.id)
        assertEquals("Artist", track.artist)
        assertEquals(item.contentUri, track.contentUri)
        assertNull(item.copy(contentUri = "content://media/42").cloudTrackOrNull())
    }

    private class Music : CloudMusicRepository {
        override val likedIds = MutableStateFlow(emptySet<Long>())
        override val likesRevision = MutableStateFlow<Long?>(1)
        val calls = mutableListOf<Long>()
        val result = CompletableDeferred<Boolean>()
        override suspend fun setLiked(trackId: Long, liked: Boolean, revision: Long) {
            calls += trackId
            if (trackId == 42L && !result.await()) throw CloudException(CloudError.NetworkError)
            likedIds.value = if (liked) likedIds.value + trackId else likedIds.value - trackId
        }
        override suspend fun refreshLikes() {
            likedIds.value = setOf(42L)
            likesRevision.value = 1L
        }
        override suspend fun trackDetails(id: Long): CloudTrack? = null
        override suspend fun recommendations(): Recommendations = error("unused")
        override suspend fun songRadio(): List<CloudTrack> = error("unused")
        override suspend fun recommendedPlaylists(): List<CloudPlaylist> = error("unused")
        override suspend fun search(query: String, offset: Int, limit: Int): CloudPage<CloudTrack> = error("unused")
        override suspend fun playlists(offset: Int, limit: Int): CloudPage<CloudPlaylist> = error("unused")
        override suspend fun playlist(id: Long, offset: Int, limit: Int): CloudPage<CloudTrack> = error("unused")
    }
}
