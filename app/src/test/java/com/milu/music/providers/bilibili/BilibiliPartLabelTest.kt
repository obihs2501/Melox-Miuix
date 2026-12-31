package com.milu.music.providers.bilibili

import org.junit.Assert.assertEquals
import org.junit.Test

class BilibiliPartLabelTest {
    @Test
    fun parsesNumberedSongAndArtist() {
        assertEquals(
            Pair("夜曲", "周杰伦"),
            parseBilibiliPartLabel("001. 夜曲-周杰伦", 1, "【无损音质可后台】周杰伦精选经典合集", "故事的小黄瓜丶丶"),
        )
    }

    @Test
    fun stripsTagsAndParenthesisedArtist() {
        assertEquals(
            Pair("晴天", "周杰伦"),
            parseBilibiliPartLabel("P2 晴天 (周杰伦) [无损]", 2, "周杰伦合集", "up主"),
        )
    }

    @Test
    fun ignoresNoiseTagsAsArtist() {
        val r = parseBilibiliPartLabel("003 告白气球 (无损音质)", 3, "告白气球 MV合集", "音乐up")
        assertEquals("告白气球", r.first)
        assertEquals("音乐up", r.second)
    }
}
