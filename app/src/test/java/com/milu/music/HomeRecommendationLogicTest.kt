package com.milu.music

import com.milu.music.model.MusicTrack
import com.milu.music.model.PlaybackMode
import com.milu.music.model.PlaybackQueueItem
import com.milu.music.playback.buildHomeRecommendationPlaybackQueue
import com.milu.music.playback.reorderQueueForPlaybackMode
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeRecommendationLogicTest {
    @Test
    fun homeRecommendationQueueStartsWithSelectedTrackAndKeepsLoadedPrefixOrder() {
        val tracks = (1L..5L).map { id ->
            musicTrack(id, "Track $id", id, "$id.mp3", id, id)
        }

        val queue = buildHomeRecommendationPlaybackQueue(
            selectedTrackId = 2L,
            recommendations = listOf(tracks[2], tracks[0], tracks[1], tracks[2]),
            allTracks = tracks,
            playbackMode = PlaybackMode.ORDER,
        )

        assertEquals(listOf(2L, 3L, 1L, 4L, 5L), queue.map(MusicTrack::id))
    }

    @Test
    fun homeRecommendationQueueKeepsItsPrefixUntilPlaybackModeChanges() {
        val tracks = (1L..6L).map { id ->
            musicTrack(id, "Track $id", id, "$id.mp3", id, id)
        }
        val randomQueue = buildHomeRecommendationPlaybackQueue(
            selectedTrackId = 2L,
            recommendations = listOf(tracks[2], tracks[0], tracks[1]),
            allTracks = tracks,
            playbackMode = PlaybackMode.RANDOM,
            random = Random(17),
        )

        assertEquals(listOf(2L, 3L, 1L), randomQueue.take(3).map(MusicTrack::id))
        assertEquals(
            setOf(4L, 5L, 6L),
            randomQueue.drop(3).map(MusicTrack::id).toSet(),
        )

        val sourceOrderByTrackId = tracks.mapIndexed { index, track -> track.id to index.toDouble() }.toMap()
        val normalized = reorderQueueForPlaybackMode(
            queue = randomQueue.map { track ->
                playbackQueueItem(track.id.toString()).copy(
                    sourceOrder = sourceOrderByTrackId.getValue(track.id),
                )
            },
            currentIndex = 0,
            targetMode = PlaybackMode.REPEAT_ONE,
        )

        assertEquals(listOf("1", "2", "3", "4", "5", "6"), normalized.queue.map(PlaybackQueueItem::mediaId))
        assertEquals(1, normalized.currentIndex)
        assertEquals(
            setOf(PlaybackMode.REPEAT_ONE),
            normalized.queue.map(PlaybackQueueItem::playbackMode).toSet(),
        )
    }
}
