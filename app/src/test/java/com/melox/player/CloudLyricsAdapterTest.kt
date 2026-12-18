package com.melox.player

import com.melox.cloud.api.CloudLine
import com.melox.cloud.api.CloudLyrics
import com.melox.cloud.api.CloudWord
import com.melox.player.cloud.cloudSongId
import com.melox.player.data.lyrics.LatestCloudSongGuard
import com.melox.player.data.lyrics.loadCloudLyricsDocument
import com.melox.player.data.lyrics.toLyricsDocument
import com.melox.player.model.LyricsFormat
import com.melox.player.model.LyricsSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudLyricsAdapterTest {
    @Test
    fun cloudSongIdAcceptsOnlyCanonicalCloudSongUris() {
        assertEquals(123L, "melox://song/123".cloudSongId())
        assertEquals(1L, "melox://song/1".cloudSongId())
        assertNull("".cloudSongId())
        assertNull("melox://song/0".cloudSongId())
        assertNull("melox://song/-1".cloudSongId())
        assertNull("melox://song/abc".cloudSongId())
        assertNull("melox://album/1".cloudSongId())
        assertNull("http://song/1".cloudSongId())
        assertNull("melox://song/1/extra".cloudSongId())
        assertNull("melox://song/1?x=1".cloudSongId())
        assertNull("melox://user@song/1".cloudSongId())
        assertNull("melox://song:443/1".cloudSongId())
        assertNull("melox://song/999999999999999999999999".cloudSongId())
    }

    @Test
    fun emptyCloudLyricsHaveNoDocument() {
        assertNull(CloudLyrics().toLyricsDocument())
        assertNull(CloudLyrics(lines = listOf(CloudLine(null, "  "))).toLyricsDocument())
        assertNull(CloudLyrics(lines = listOf(CloudLine(1_000L, ""))).toLyricsDocument())
    }

    @Test
    fun untimedPlainLyricsKeepTextWithoutFabricatingTimeline() {
        val document = CloudLyrics(
            lines = listOf(
                CloudLine(startMs = null, text = "第一行"),
                CloudLine(startMs = null, text = "第二行"),
            ),
        ).toLyricsDocument(durationMs = 30_000L)

        assertNotNull(document)
        assertEquals(LyricsFormat.LRC, document!!.format)
        assertEquals(LyricsSource.SIDECAR, document.source)
        assertEquals(listOf("第一行", "第二行"), document.lines.map { it.text })
        assertTrue(document.lines.all {
            it.startTimeMs == 0L && it.endTimeMs == 0L && it.words.isEmpty() && !it.hasWordTiming
        })
    }

    @Test
    fun lineLyricsAlignCompressedTranslationsAndRomanizationsByTimestamp() {
        val document = CloudLyrics(
            lines = listOf(
                CloudLine(startMs = 1_000L, text = "First", durationMs = 3_000L),
                CloudLine(startMs = 4_000L, text = "Second", durationMs = 2_000L),
            ),
            translation = listOf(
                CloudLine(startMs = 4_000L, text = "第二"),
            ),
            romanization = listOf(
                CloudLine(startMs = 1_000L, text = "fɜrst"),
                CloudLine(startMs = 4_000L, text = "ˈsɛkənd"),
            ),
        ).toLyricsDocument(durationMs = 30_000L)!!

        assertEquals(LyricsFormat.LRC, document.format)
        assertEquals(2, document.lines.size)
        assertNull(document.lines[0].translation)
        assertEquals("第二", document.lines[1].translation)
        assertEquals(listOf("第二"), document.lines[1].translations.map { it.text })
        assertEquals("fɜrst", document.lines[0].romanization)
        assertEquals("ˈsɛkənd", document.lines[1].romanization)
        assertEquals(1_000L, document.lines[0].startTimeMs)
        assertEquals(4_000L, document.lines[0].endTimeMs)
        assertEquals(4_000L, document.lines[1].startTimeMs)
        assertEquals(6_000L, document.lines[1].endTimeMs)
    }

    @Test
    fun wordTimedLyricsKeepNativeWordTimingAndAuxiliaryTracks() {
        val document = CloudLyrics(
            lines = listOf(
                CloudLine(
                    startMs = 11_850L,
                    text = "君を見てる",
                    words = listOf(
                        CloudWord(startMs = 11_850L, durationMs = 1_200L, text = "君を"),
                        CloudWord(startMs = 13_050L, durationMs = 2_040L, text = "見てる"),
                    ),
                    durationMs = 3_240L,
                ),
            ),
            translation = listOf(
                CloudLine(
                    startMs = 11_850L,
                    text = "每当看到你",
                    words = listOf(
                        CloudWord(startMs = 11_850L, durationMs = 1_200L, text = "每当"),
                        CloudWord(startMs = 13_050L, durationMs = 2_040L, text = "看到你"),
                    ),
                    durationMs = 3_240L,
                ),
            ),
            romanization = listOf(
                CloudLine(startMs = 11_850L, text = "kimi o miteru"),
            ),
        ).toLyricsDocument()!!

        assertEquals(LyricsFormat.TTML, document.format)
        val line = document.lines.single()
        assertNull(line.text)
        assertEquals("君を見てる", line.displayText)
        assertTrue(line.hasWordTiming)
        assertEquals(11_850L, line.startTimeMs)
        assertEquals(15_090L, line.endTimeMs)
        assertEquals(listOf("君を", "見てる"), line.words.map { it.text })
        assertEquals(listOf(11_850L, 13_050L), line.words.map { it.startTimeMs })
        assertEquals(listOf(13_050L, 15_090L), line.words.map { it.endTimeMs })
        assertEquals("每当看到你", line.translation)
        assertEquals(2, line.translations.single().words.size)
        assertEquals(listOf(11_850L, 13_050L), line.translations.single().words.map { it.startTimeMs })
        assertEquals("kimi o miteru", line.romanization)
    }

    @Test
    fun wordWhitespaceMovesIntoTrailingSpaceFlags() {
        val trailing = CloudLine(
            startMs = 1_000L,
            text = "Hello world",
            words = listOf(
                CloudWord(startMs = 1_000L, durationMs = 500L, text = "Hello "),
                CloudWord(startMs = 1_500L, durationMs = 500L, text = "world"),
            ),
            durationMs = 1_000L,
        )
        val leading = trailing.copy(
            words = listOf(
                CloudWord(startMs = 1_000L, durationMs = 500L, text = "Hello"),
                CloudWord(startMs = 1_500L, durationMs = 500L, text = " world"),
            ),
        )
        for (cloudLine in listOf(trailing, leading)) {
            val line = CloudLyrics(lines = listOf(cloudLine)).toLyricsDocument()!!.lines.single()
            assertEquals("Hello world", line.displayText)
            assertEquals(listOf("Hello", "world"), line.words.map { it.text })
            assertTrue(line.words[0].hasTrailingSpace)
            assertFalse(line.words[1].hasTrailingSpace)
        }
    }

    @Test
    fun timedLineWithoutDurationFallsBackToNextLineOrTrackDuration() {
        val document = CloudLyrics(
            lines = listOf(
                CloudLine(startMs = 1_000L, text = "One"),
                CloudLine(startMs = 4_000L, text = "Two"),
            ),
        ).toLyricsDocument(durationMs = 12_000L)!!

        assertEquals(4_000L, document.lines[0].endTimeMs)
        assertEquals(12_000L, document.lines[1].endTimeMs)
    }

    @Test
    fun lateCloudLyricsForAnotherSongAreDiscarded() = runBlocking {
        val guard = LatestCloudSongGuard()
        guard.begin(1L)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<CloudLyrics>()
        val pending = async {
            loadCloudLyricsDocument(1L, 0L, guard) {
                started.complete(Unit)
                release.await()
            }
        }
        started.await()
        guard.begin(2L)
        release.complete(CloudLyrics(lines = listOf(CloudLine(1_000L, "old song"))))
        assertNull(pending.await())
        assertFalse(guard.isCurrent(1L))
        assertTrue(guard.isCurrent(2L))

        guard.begin(1L)
        val current = loadCloudLyricsDocument(1L, 0L, guard) {
            CloudLyrics(lines = listOf(CloudLine(1_000L, "current song")))
        }
        assertEquals("current song", current!!.lines.single().text)
    }

    @Test
    fun localRequestsInvalidatePendingCloudLyrics() = runBlocking {
        val guard = LatestCloudSongGuard()
        guard.begin(7L)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<CloudLyrics>()
        val pending = async {
            loadCloudLyricsDocument(7L, 0L, guard) {
                started.complete(Unit)
                release.await()
            }
        }
        started.await()
        guard.begin(null)
        release.complete(CloudLyrics(lines = listOf(CloudLine(1_000L, "cloud song"))))
        assertNull(pending.await())
        assertFalse(guard.isCurrent(7L))
    }

    @Test
    fun cloudFailuresReturnNullAndCancellationIsPreserved() = runBlocking {
        val guard = LatestCloudSongGuard()
        guard.begin(3L)
        assertNull(loadCloudLyricsDocument(3L, 0L, guard) {
            throw IllegalStateException("network failure")
        })
        val thrown = try {
            loadCloudLyricsDocument(3L, 0L, guard) {
                throw CancellationException("cancelled")
            }
            null
        } catch (cancellation: CancellationException) {
            cancellation
        }
        assertNotNull(thrown)
    }
}
