package com.milu.music.asmr

import com.milu.music.cloud.formatCacheBytes
import com.milu.music.cloud.normalizeAudioCacheLimitMb
import com.milu.music.data.lyrics.LyricsParser
import com.milu.music.model.LyricsSource
import com.milu.music.update.AppUpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AsmrAndSubtitleTest {
    @Test
    fun asmrUriRoundTripsWithSlashesInHash() {
        val uri = asmrTrackUri(1234567L, "1234567/98765")
        val ref = uri.asmrTrackRef()
        assertNotNull(ref)
        assertEquals(1234567L, ref!!.workId)
        assertEquals("1234567/98765", ref.hash)
        assertTrue(uri.isPlayableRemoteTrack())
        assertTrue(ref.stableTrackId < 0L)
        assertNull("melox://song/123".asmrTrackRef())
    }

    @Test
    fun matchesSubtitlesByStemAndFolderPriority() {
        val audios = listOf(
            AsmrTrackNode.Audio("01_耳かき.wav", "h1", "https://example.test/1", 600L, "WAV"),
            AsmrTrackNode.Audio("02_添い寝.mp3", "h2", "https://example.test/2", 900L, "MP3"),
        )
        val subtitles = listOf(
            AsmrSubtitleCandidate("01_耳かき.wav.vtt", "s1", "https://example.test/s1", "WAV"),
            AsmrSubtitleCandidate("01_耳かき.srt", "s1b", "https://example.test/s1b", "SUB"),
            AsmrSubtitleCandidate("02_添い寝_zh.lrc", "s2", "https://example.test/s2", "SUB"),
        )
        val matched = AsmrSubtitleMatcher.matchSubtitles(audios, subtitles)
        assertEquals("s1", matched["h1"]?.hash)
        assertEquals("s2", matched["h2"]?.hash)
    }

    @Test
    fun parsesWebVttAndBilingualSrtSubtitles() {
        val vtt = """
            WEBVTT

            00:00:01.200 --> 00:00:04.500
            おかえりなさい
            欢迎回来

            00:00:06.000 --> 00:00:09.000
            <i>ゆっくり休んでね</i>
        """.trimIndent()
        val doc = LyricsParser.parse(vtt, LyricsSource.SIDECAR, durationMs = 20_000L)
        assertNotNull(doc)
        assertEquals(2, doc!!.lines.size)
        assertEquals(1_200L, doc.lines[0].startTimeMs)
        assertEquals(4_500L, doc.lines[0].endTimeMs)
        assertEquals("おかえりなさい", doc.lines[0].displayText)
        assertEquals("欢迎回来", doc.lines[0].translation)
        assertEquals("ゆっくり休んでね", doc.lines[1].displayText)
        assertNull(doc.lines[1].translation)

        val srt = """
            1
            00:01:02,500 --> 00:01:05,000
            {\an8}第一句台词
        """.trimIndent()
        val srtDoc = LyricsParser.parse(srt, LyricsSource.SIDECAR, durationMs = 120_000L)
        assertNotNull(srtDoc)
        assertEquals(1, srtDoc!!.lines.size)
        assertEquals(62_500L, srtDoc.lines[0].startTimeMs)
        assertEquals("第一句台词", srtDoc.lines[0].displayText)
    }

    @Test
    fun normalizesAudioCacheLimitsAndFormatsBytes() {
        assertEquals(0, normalizeAudioCacheLimitMb(0))
        assertEquals(256, normalizeAudioCacheLimitMb(256))
        assertEquals(512, normalizeAudioCacheLimitMb(512))
        assertEquals(1024, normalizeAudioCacheLimitMb(1024))
        assertEquals(2048, normalizeAudioCacheLimitMb(2048))
        assertEquals(512, normalizeAudioCacheLimitMb(999))
        assertEquals("0 B", formatCacheBytes(0L))
        assertEquals("1.0 MB", formatCacheBytes(1024L * 1024L))
        assertFalse("https://example.test/a.mp3".isPlayableRemoteTrack())
    }

    @Test
    fun comparesSemanticReleaseVersionsAccurately() {
        assertTrue(AppUpdateChecker.isRemoteVersionNewer("2.1.0", "v2.1.1"))
        assertTrue(AppUpdateChecker.isRemoteVersionNewer("2.1.0", "2.2.0"))
        assertTrue(AppUpdateChecker.isRemoteVersionNewer("2.1.0-rc1", "2.1.0"))
        assertFalse(AppUpdateChecker.isRemoteVersionNewer("2.1.0", "v2.1.0"))
        assertFalse(AppUpdateChecker.isRemoteVersionNewer("2.2.0", "v2.1.9"))
        assertFalse(AppUpdateChecker.isRemoteVersionNewer("2.1.0", "v2.1.0-beta1"))
    }

    @Test
    fun alistUriAndPathHelpersHandleUnicodeAndNestedDirs() {
        val rawPath = "/asmr/中文音声/35夏天/1 宿舍.mp3"
        val uri = alistTrackUri(rawPath)
        assertEquals(rawPath, uri.alistTrackPath())
        assertTrue(uri.isAsmrSpaceTrack())
        assertTrue(uri.isPlayableRemoteTrack())
        assertEquals("/asmr/中文音声/35夏天", AlistApiClient.parentPathOf(rawPath))
        assertEquals("/", AlistApiClient.parentPathOf("/asmr"))
        assertTrue(AlistApiClient.shouldIgnoreFile("._01.mp3", "/asmr/中文音声/a"))
        assertTrue(AlistApiClient.shouldIgnoreFile("readme.md", "/asmr"))
        assertFalse(AlistApiClient.shouldIgnoreFile("台本.txt", "/asmr/中文音声/作品A"))
        assertFalse(AlistApiClient.shouldIgnoreFile("台本.pdf", "/asmr/中文音声/作品A"))
        assertFalse(AlistApiClient.shouldIgnoreFile("01.lrc", "/asmr/中文音声/作品A"))
        assertFalse(AlistApiClient.shouldIgnoreFile("01.mp3", "/asmr/中文音声/作品A"))
    }

    @Test
    fun sortsAlistEntriesAndEstimatesPlainTextLyrics() {
        val entries = listOf(
            AlistEntry("b.mp3", "/b.mp3", isDir = false, sizeBytes = 100L, modified = "2026-01-02T10:00:00Z"),
            AlistEntry("a.mp3", "/a.mp3", isDir = false, sizeBytes = 500L, modified = "2026-09-20T10:00:00Z"),
            AlistEntry("c.mp3", "/c.mp3", isDir = false, sizeBytes = 250L, modified = "2025-12-01T10:00:00Z"),
        )
        assertEquals("a.mp3", sortAlistEntries(entries, AlistSortOption.MODIFIED_DESC).first().name)
        assertEquals("a.mp3", sortAlistEntries(entries, AlistSortOption.NAME_ASC).first().name)
        assertEquals("c.mp3", sortAlistEntries(entries, AlistSortOption.NAME_DESC).first().name)
        assertEquals("a.mp3", sortAlistEntries(entries, AlistSortOption.SIZE_DESC).first().name)
        assertEquals("2026-09-20", formatAlistDate("2026-09-20T10:00:00Z"))

        val estimated = LyricsParser.parsePlainTextAsEstimatedLyrics(
            raw = "# 台本标题\n第一段较短台词\n第二段稍微长一点点的台词内容",
            source = LyricsSource.SIDECAR,
            durationMs = 30_000L,
        )
        assertNotNull(estimated)
        assertEquals(3, estimated!!.lines.size)
        assertEquals(0L, estimated.lines[0].startTimeMs)
        assertTrue(estimated.lines[2].endTimeMs <= 30_000L)
    }

    @Test
    fun extractsRjWorkIdsAndPreferredCovers() {
        assertEquals(1029326L, extractRjWorkId("/asmr/中文音声/[RJ01029326]晚自习的危险诱惑/01.mp3"))
        assertEquals(357657L, extractRjWorkId("rj357657 汉化合集"))
        assertNull(extractRjWorkId("/asmr/中文音声/35夏天/1 宿舍.mp3"))

        val cover = pickPreferredCoverImage(
            listOf(
                AlistEntry("01.mp3", "/a/01.mp3", isDir = false),
                AlistEntry("preview.jpg", "/a/preview.jpg", isDir = false),
                AlistEntry("cover_main.png", "/a/cover_main.png", isDir = false),
            ),
        )
        assertEquals("cover_main.png", cover?.name)
    }

    @Test
    fun decodesShiftJisJapaneseAndGb18030ChineseWithoutMojibake() {
        val jpOriginal = "「おかえりなさい！今日もゆっくり休んでね♪」\n生イキなメスガキ愛月千佳をわからせる音声台本です。"
        val sjisBytes = jpOriginal.toByteArray(java.nio.charset.Charset.forName("Shift_JIS"))
        val decodedJp = decodeSmartTextBytes(sjisBytes, hintName = "[RJ332077]音声台本.txt")
        assertTrue("Expected Japanese kana, got: $decodedJp", decodedJp.contains("おかえりなさい"))
        assertTrue("Expected 台本 text, got: $decodedJp", decodedJp.contains("わからせる"))

        val zhOriginal = "欢迎回来，今天辛苦了，请放松心情闭上眼睛好好休息一下吧。"
        val gbBytes = zhOriginal.toByteArray(java.nio.charset.Charset.forName("GB18030"))
        val decodedZh = decodeSmartTextBytes(gbBytes, hintName = "中文台本.txt")
        assertTrue("Expected Chinese text, got: $decodedZh", decodedZh.contains("放松心情"))

        val utf8Bytes = "UTF-8 混合テスト与中文".toByteArray(Charsets.UTF_8)
        assertEquals("UTF-8 混合テスト与中文", decodeSmartTextBytes(utf8Bytes))
    }
}
