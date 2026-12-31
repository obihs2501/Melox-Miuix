package com.milu.music.lx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LxCrossPlatformMatcherTest {
    @Test
    fun prefersOriginalRecordingOverCoversAndDjRemixes() {
        val query = LxTrackQuery(
            trackId = 287398L,
            title = "我不难过",
            artists = listOf("孙燕姿"),
            album = "未完成",
            durationMs = 320_400L,
        )
        val candidates = listOf(
            LxPlatformTrack(
                source = LxCrossPlatformMatcher.SOURCE_KW,
                songmid = "357254553",
                name = "我不难过&nbsp;(cover:&nbsp;孙燕姿)&nbsp;(Live)",
                singer = "K.S",
                albumName = "溹洄",
                durationSeconds = 99L,
            ),
            LxPlatformTrack(
                source = LxCrossPlatformMatcher.SOURCE_KW,
                songmid = "298011947",
                name = "我不难过 (DJ版)",
                singer = "孙燕姿",
                albumName = "未完成",
                durationSeconds = 320L,
            ),
            LxPlatformTrack(
                source = LxCrossPlatformMatcher.SOURCE_KW,
                songmid = "95769",
                name = "我不难过",
                singer = "孙燕姿",
                albumName = "未完成",
                durationSeconds = 320L,
            ),
        )
        val matched = LxCrossPlatformMatcher.pickBestMatch(query, candidates)
        assertEquals("95769", matched?.songmid)
    }

    @Test
    fun rejectsTracksWithExcessiveDurationMismatch() {
        val query = LxTrackQuery(
            trackId = 1L,
            title = "晴天",
            artists = listOf("周杰伦"),
            album = "叶惠美",
            durationMs = 269_000L,
        )
        val candidates = listOf(
            LxPlatformTrack(
                source = LxCrossPlatformMatcher.SOURCE_KW,
                songmid = "short-clip",
                name = "晴天",
                singer = "周杰伦",
                albumName = "叶惠美",
                durationSeconds = 45L,
            ),
        )
        assertNull(LxCrossPlatformMatcher.pickBestMatch(query, candidates))
    }

    @Test
    fun matchesMultiArtistTracksRegardlessOfSeparatorOrOrder() {
        val query = LxTrackQuery(
            trackId = 2L,
            title = "珊瑚海",
            artists = listOf("周杰伦", "梁心颐"),
            album = "十一月的萧邦",
            durationMs = 256_000L,
        )
        val candidates = listOf(
            LxPlatformTrack(
                source = LxCrossPlatformMatcher.SOURCE_TX,
                songmid = "003abc",
                name = "珊瑚海 (《十一月的萧邦》)",
                singer = "梁心颐&amp;周杰伦",
                albumName = "十一月的萧邦",
                durationSeconds = 255L,
            ),
        )
        val matched = LxCrossPlatformMatcher.pickBestMatch(query, candidates)
        assertEquals("003abc", matched?.songmid)
    }

    @Test
    fun rejectsUnrelatedArtistEvenWhenTitleMatches() {
        val query = LxTrackQuery(
            trackId = 3L,
            title = "后来",
            artists = listOf("刘若英"),
            album = "我等你",
            durationMs = 341_000L,
        )
        val candidates = listOf(
            LxPlatformTrack(
                source = LxCrossPlatformMatcher.SOURCE_KW,
                songmid = "other-singer",
                name = "后来",
                singer = "某翻唱歌手",
                albumName = "翻唱合集",
                durationSeconds = 341L,
            ),
        )
        assertNull(LxCrossPlatformMatcher.pickBestMatch(query, candidates))
    }

    @Test
    fun decodesHtmlEntitiesAndNormalizesKeys() {
        assertEquals("A & B 'C'", LxCrossPlatformMatcher.decodeHtmlEntities("A&nbsp;&amp;&nbsp;B&nbsp;&#39;C&#39;"))
        assertEquals("我不难过", LxCrossPlatformMatcher.baseTitleKey("我不难过 (电影主题曲)"))
        assertEquals(listOf("孙燕姿", "林俊杰"), LxCrossPlatformMatcher.splitArtists("孙燕姿\\u0026林俊杰"))
    }

    @Test
    fun rejectsFemaleCoverWhenQueryIsMaleOriginal() {
        val query = LxTrackQuery(
            trackId = 4L,
            title = "稻香",
            artists = listOf("周杰伦"),
            album = "魔杰座",
            durationMs = 223_000L,
        )
        val candidates = listOf(
            LxPlatformTrack(
                source = LxCrossPlatformMatcher.SOURCE_TX,
                songmid = "female-cover",
                name = "稻香 (女声版)",
                singer = "某女声",
                albumName = "翻唱集",
                durationSeconds = 223L,
            ),
            LxPlatformTrack(
                source = LxCrossPlatformMatcher.SOURCE_TX,
                songmid = "original",
                name = "稻香",
                singer = "周杰伦",
                albumName = "魔杰座",
                durationSeconds = 223L,
            ),
        )
        assertEquals("original", LxCrossPlatformMatcher.pickBestMatch(query, candidates)?.songmid)
    }

    @Test
    fun rejectsCoverOnlyCandidates() {
        val query = LxTrackQuery(
            trackId = 5L,
            title = "稻香",
            artists = listOf("周杰伦"),
            album = "魔杰座",
            durationMs = 223_000L,
        )
        val candidates = listOf(
            LxPlatformTrack(
                source = LxCrossPlatformMatcher.SOURCE_TX,
                songmid = "piano",
                name = "稻香 (钢琴版)",
                singer = "周杰伦",
                albumName = "纯音乐",
                durationSeconds = 223L,
            ),
            LxPlatformTrack(
                source = LxCrossPlatformMatcher.SOURCE_TX,
                songmid = "child",
                name = "稻香 - 童声版",
                singer = "某童声",
                albumName = "儿歌",
                durationSeconds = 223L,
            ),
        )
        assertNull(LxCrossPlatformMatcher.pickBestMatch(query, candidates))
    }
}
