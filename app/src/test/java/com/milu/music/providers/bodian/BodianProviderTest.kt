// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.bodian

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class BodianProviderTest {
    @Test fun stableRefsHandoffAndRejectSpoofedHosts() {
        val ref = BodianTrackRef.parse("42")!!
        assertEquals(ref, BodianTrackRef.fromStableKey(ref.stableKey))
        assertEquals("https://bd.kuwo.cn/play_detail/42", ref.handoffUri)
        assertEquals(ref, BodianLinkParser.parse("https://bd.kuwo.cn/play_detail/42"))
        assertNull(BodianLinkParser.parse("https://bd.kuwo.cn.evil.invalid/play_detail/42"))
        assertNull(BodianTrackRef.parse("0"))
    }
    @Test fun mapperAndInjectableSearch() {
        val item = bodianTrackFromFields(mapOf("musicId" to "42", "songName" to "Track", "duration" to "123", "artist" to "A"))!!
        assertEquals(123000L, item.durationMs)
        var args = ""
        val client = BodianApiClient { q, o, n -> args = "$q:$o:$n"; BodianMetadataPage(listOf(item, item), 1) }
        assertEquals(listOf(item), client.search(" test ", 4, 3).items)
        assertEquals("test:4:3", args)
        assertNull(bodianTrackFromFields(mapOf("rid" to "4", "title" to "")))
        val failing = BodianApiClient { _, _, _ -> throw IOException("offline") }
        try { failing.search("x"); fail("expected injected transport error") } catch (expected: IOException) { assertEquals("offline", expected.message) }
    }
}
