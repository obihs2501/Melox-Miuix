// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers

import com.milu.cloud.api.CloudTrack
import com.milu.music.data.lyrics.buildProviderLyricQuery
import com.milu.music.data.lyrics.normalizeLyricTitle
import com.milu.music.data.lyrics.pickProviderLyricMatch
import com.milu.music.providers.bilibili.parseBilibiliSubtitleLrc
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderLyricsTest {
    @Test
    fun lrcTimestampAndBuildLrcSortAndSkipBlankLines() {
        assertEquals("[00:00.00]", lrcTimestamp(0L))
        assertEquals("[01:02.34]", lrcTimestamp(62_340L))
        val lrc = buildLrc(listOf(2_000L to " 第二句 ", 1_000L to "第一句", 3_000L to "  "))
        assertEquals("[00:01.00]第一句\n[00:02.00]第二句", lrc)
        assertNull(buildLrc(emptyList()))
    }

    @Test
    fun decodeBase64TextHandlesStandardPayloadsAndRejectsGarbage() {
        assertEquals("晴天", decodeBase64Text("5pm05aSp"))
        assertEquals("line one\nline two", decodeBase64Text("bGluZSBvbmUKbGluZSB0d28="))
        assertNull(decodeBase64Text("   "))
        assertNull(decodeBase64Text("not*base64!"))
    }

    @Test
    fun parsesBilibiliSubtitleJsonIntoTimeOrderedLrc() {
        val json = JSONObject(
            """{"body":[{"from":12.5,"to":14.0,"content":"second"},{"from":1.25,"to":3.0,"content":" first "},{"from":5.0,"content":"  "}]}""",
        )
        assertEquals("[00:01.25]first\n[00:12.50]second", parseBilibiliSubtitleLrc(json))
        assertNull(parseBilibiliSubtitleLrc(JSONObject("""{"body":[]}""")))
        assertNull(parseBilibiliSubtitleLrc(JSONObject("{}")))
    }

    @Test
    fun buildsQueryFromDecoratedBilibiliVideoTitle() {
        val query = buildProviderLyricQuery(
            "【官方 MV】Never Gonna Give You Up - Rick Astley",
            listOf("RickAstleyVEVO"),
        )
        assertNotNull(query)
        assertEquals("Never Gonna Give You Up", query!!.title)
        assertEquals("Rick Astley", query.artist)
        assertEquals(
            listOf("Never Gonna Give You Up Rick Astley", "Never Gonna Give You Up"),
            query.searchTexts,
        )
    }

    @Test
    fun buildsQueryByStrippingVersionTagsAndBookMarks() {
        val single = buildProviderLyricQuery("晴天 (官方版)", emptyList())
        assertEquals("晴天", single!!.title)
        assertNull(single.artist)
        assertEquals(listOf("晴天"), single.searchTexts)

        val split = buildProviderLyricQuery("《稻香》- 周杰伦 高清", listOf("某UP主"))
        assertEquals("稻香", split!!.title)
        assertEquals("周杰伦", split.artist)

        val uploaderOnly = buildProviderLyricQuery("夜曲 完整版", listOf("音乐搬运"))
        assertEquals("夜曲", uploaderOnly!!.title)
        assertEquals("音乐搬运", uploaderOnly.artist)
        assertNull(buildProviderLyricQuery("   ", listOf("x")))
    }

    @Test
    fun normalizesTitlesIgnoringCaseWidthAndPunctuation() {
        assertEquals("nevergonnagiveyouuplive", normalizeLyricTitle("Never Gonna Give You Up (Live)"))
        assertEquals("晴天", normalizeLyricTitle(" 晴天！"))
    }

    @Test
    fun picksExactTitleMatchWithArtistAndDurationAgreement() {
        val query = buildProviderLyricQuery("晴天 - 周杰伦", emptyList())!!
        val wrong = track(1L, "晴天 (Live)", listOf("周杰伦"), 310_000L)
        val right = track(2L, "晴天", listOf("周杰伦"), 269_000L)
        val picked = pickProviderLyricMatch(listOf(wrong, right), query, 269_800L)
        assertEquals(2L, picked?.id)
    }

    @Test
    fun rejectsPartialTitleMatchesWithoutArtistOrDurationSupport() {
        val query = buildProviderLyricQuery("晴天 伴奏", listOf("未知UP主"))!!
        val partial = track(1L, "晴天", listOf("周杰伦"), 269_000L)
        assertNull(pickProviderLyricMatch(listOf(partial), query, 0L))
    }

    @Test
    fun rejectsExactTitleWhenDurationIsFarOff() {
        val query = buildProviderLyricQuery("晴天", emptyList())!!
        val live = track(1L, "晴天", listOf("周杰伦"), 330_000L)
        assertNull(pickProviderLyricMatch(listOf(live), query, 269_000L))
        // Without any duration information the exact title still passes.
        assertEquals(1L, pickProviderLyricMatch(listOf(live), query, 0L)?.id)
    }

    @Test
    fun artistHintMatchesUploaderContainingCandidateArtist() {
        val query = buildProviderLyricQuery("Never Gonna Give You Up", listOf("RickAstleyVEVO"))!!
        val candidate = track(9L, "Never Gonna Give You Up", listOf("Rick Astley"), 213_000L)
        assertEquals(9L, pickProviderLyricMatch(listOf(candidate), query, 213_500L)?.id)
    }

    @Test
    fun rejectsModerateDurationDriftOnExactTitle() {
        val query = buildProviderLyricQuery("晴天", emptyList())!!
        // 25s offset (intro/outro) used to pass with score 90; must now be rejected.
        val shifted = track(1L, "晴天", listOf("周杰伦"), 294_000L)
        assertNull(pickProviderLyricMatch(listOf(shifted), query, 269_000L))
        val close = track(2L, "晴天", listOf("周杰伦"), 272_000L)
        assertEquals(2L, pickProviderLyricMatch(listOf(shifted, close), query, 269_000L)?.id)
    }

    @Test
    fun rejectsVariantMismatchWhenQueryIsStudioVersion() {
        val query = buildProviderLyricQuery("晴天 - 周杰伦", emptyList())!!
        val live = track(1L, "晴天 (Live)", listOf("周杰伦"), 269_000L)
        val inst = track(2L, "晴天 伴奏", listOf("周杰伦"), 269_000L)
        val studio = track(3L, "晴天", listOf("周杰伦"), 269_500L)
        assertEquals(3L, pickProviderLyricMatch(listOf(live, inst, studio), query, 269_000L)?.id)
        assertNull(pickProviderLyricMatch(listOf(live, inst), query, 269_000L))
    }

    @Test
    fun uploaderArtistMismatchDoesNotBlockExactDurationMatch() {
        val query = buildProviderLyricQuery("夜曲 完整版", listOf("音乐搬运"))!!
        assertEquals(false, query.explicitArtist)
        val candidate = track(5L, "夜曲", listOf("周杰伦"), 269_000L)
        assertEquals(5L, pickProviderLyricMatch(listOf(candidate), query, 269_500L)?.id)
        // Uploader name must not be used in search query text.
        assertEquals(listOf("夜曲"), query.searchTexts)
    }

    @Test
    fun explicitArtistMismatchRequiresExactDuration() {
        val query = buildProviderLyricQuery("夜曲 - 周杰伦", emptyList())!!
        assertEquals(true, query.explicitArtist)
        val otherSinger = track(1L, "夜曲", listOf("翻唱者"), 295_000L)
        assertNull(pickProviderLyricMatch(listOf(otherSinger), query, 269_000L))
    }

    private fun track(id: Long, title: String, artists: List<String>, durationMs: Long): CloudTrack =
        CloudTrack(
            id = id,
            title = title,
            artists = artists,
            album = "",
            durationMs = durationMs,
        )
}
