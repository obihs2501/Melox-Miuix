package com.milu.music

import com.milu.cloud.api.CloudAudioError
import com.milu.cloud.api.CloudTrack
import com.milu.music.cloud.*
import org.junit.Assert.*
import org.junit.Test

class CloudTracksTest {
    @Test fun metadataNeverChangesTheStableQueueIdentifier() {
        val source = CloudTrack(71L, "title", listOf("artist"), "album", 1500)
        val track = source.toMusicTrack()
        assertEquals(-71L, track.id)
        assertEquals(71L, track.contentUri.cloudSongId())
        assertEquals(track, source.copy(artwork = "https://example.org/art").toMusicTrack())
        assertNull("melox://song/71?url=anything".cloudSongId())
        assertNull("melox://song/-71".cloudSongId())
        assertNull("content://media/71".cloudSongId())
    }

    @Test fun threeFailuresStopSkippingAndPlaybackClearsTheCount() {
        val counter = CloudFailureCounter()
        assertEquals(FailureAction.Skip, counter.record(CloudAudioError.NoMatch, true))
        assertEquals(FailureAction.Skip, counter.record(CloudAudioError.NoCopyrightOrVip, true))
        assertEquals(FailureAction.Stop, counter.record(CloudAudioError.NoMatch, true))
        counter.reset()
        assertEquals(FailureAction.Skip, counter.record(CloudAudioError.NoMatch, true))
        assertEquals(FailureAction.Retry, counter.record(CloudAudioError.NetworkError, true))
        assertEquals(FailureAction.SignIn, counter.record(CloudAudioError.LoginExpired, true))
        assertEquals(FailureAction.Stop, counter.record(CloudAudioError.NoMatch, false))
    }
}
