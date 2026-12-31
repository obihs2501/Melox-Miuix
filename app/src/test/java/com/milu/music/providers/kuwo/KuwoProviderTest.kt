// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.kuwo

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class KuwoProviderTest {
    @Test fun supportsRidFormsAndOfficialHandoff() {
        val ref = KuwoTrackRef.parse("MUSIC_42")!!
        assertEquals(ref, KuwoTrackRef.fromStableKey(ref.stableKey))
        assertEquals(ref, KuwoLinkParser.parse("https://www.kuwo.cn/play_detail/42"))
        assertEquals(ref, KuwoLinkParser.parse("https://www.kuwo.cn/x?musicId=42"))
        assertNull(KuwoLinkParser.parse("https://kuwo.cn.evil.invalid/play_detail/42"))
        assertNull(KuwoLinkParser.parse("https://www.kuwo.cn/x?rid=42&musicId=43"))
    }
    @Test fun mapperAndSearchAreMetadataOnly() {
        val item = kuwoTrackFromFields(mapOf("MUSICRID" to "MUSIC_42", "NAME" to "Tune", "DURATION" to "60", "ARTIST" to "B"))!!
        assertEquals(60000L, item.durationMs)
        var args = ""
        val client = KuwoApiClient { q, o, n -> args = "$q:$o:$n"; KuwoMetadataPage(listOf(item, item), 1) }
        assertEquals(listOf(item), client.search(" tune ", 2, 9).items)
        assertEquals("tune:2:9", args)
        val failing = KuwoApiClient { _, _, _ -> throw IOException("offline") }
        try { failing.search("x"); fail("expected injected transport error") } catch (expected: IOException) { assertEquals("offline", expected.message) }
    }
}
