// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDiskCacheLimitTest {
    @Test fun optionsIncludeOffAndUnlimited() {
        assertTrue(0 in AUDIO_CACHE_LIMIT_MB_OPTIONS)
        assertTrue(AUDIO_CACHE_LIMIT_UNLIMITED in AUDIO_CACHE_LIMIT_MB_OPTIONS)
        assertEquals(AUDIO_CACHE_LIMIT_UNLIMITED, normalizeAudioCacheLimitMb(-1))
        assertEquals(DEFAULT_AUDIO_CACHE_LIMIT_MB, normalizeAudioCacheLimitMb(123))
    }

    @Test fun convertsLimitsToBytes() {
        assertEquals(Long.MAX_VALUE, audioCacheLimitToBytes(AUDIO_CACHE_LIMIT_UNLIMITED))
        assertEquals(0L, audioCacheLimitToBytes(0))
        assertEquals(512L * 1024L * 1024L, audioCacheLimitToBytes(512))
    }
}
