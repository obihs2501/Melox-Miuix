// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.bilibili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliWbiTest {
    private val img = "https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png"
    private val sub = "https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"

    @Test fun derivesMixinKeyFromWbiImageUrls() {
        assertEquals("ea1db124af3c7062474693fa704f4ff8", BilibiliWbi.mixinKey(img, sub))
        assertEquals("", BilibiliWbi.mixinKey("https://example.invalid/short.png", sub))
    }

    @Test fun signsSortedParamsWithWtsAndWrid() {
        val signed = BilibiliWbi.sign(
            mapOf("foo" to "114", "bar" to "514", "zab" to "1919810"),
            "ea1db124af3c7062474693fa704f4ff8",
            1702204169L,
        )
        assertEquals("1702204169", signed["wts"])
        assertEquals("8f6f2b5b3d485fe1886cec6a0be8c5d4", signed["w_rid"])
    }

    @Test fun emptyMixinKeyLeavesParamsUnsigned() {
        val signed = BilibiliWbi.sign(mapOf("a" to "b"), "", 1L)
        assertEquals("1", signed["wts"])
        assertFalse(signed.containsKey("w_rid"))
    }

    @Test fun encodeDropsReservedCharactersAndSpaces() {
        assertEquals("a%20b", BilibiliWbi.encode("a b"))
        assertEquals("abcdef", BilibiliWbi.encode("a!b'c(d)e*f"))
        assertEquals("%E6%99%B4%E5%A4%A9", BilibiliWbi.encode("晴天"))
        assertTrue(BilibiliWbi.encode("~").contains("~"))
    }
}
