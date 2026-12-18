package com.melox.cloud.melox

import com.melox.cloud.api.CloudAccountState
import com.melox.cloud.api.CloudAuthRepository
import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import com.melox.cloud.api.CloudWord
import com.melox.cloud.api.QrChallenge
import com.melox.cloud.api.QrStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LyricsTest {

    private class FakeAuth(revision: Long = 0L) : CloudAuthRepository {
        override val state: StateFlow<CloudAccountState> =
            MutableStateFlow(CloudAccountState(revision = revision))

        override suspend fun sendCode(phone: String) = Unit
        override suspend fun login(phone: String, code: String) = Unit
        override suspend fun createQr(): QrChallenge = QrChallenge("key", "url")
        override suspend fun pollQr(challenge: QrChallenge): QrStatus = QrStatus.WaitingForScan
        override suspend fun authorizeWeb(cookie: String) = Unit
        override suspend fun switchAccount(accountId: Long) = Unit
        override suspend fun logout() = Unit
    }

    private fun lyricSection(text: String): JSONObject = JSONObject().put("lyric", text)

    private fun lyricsJson(
        lrc: String = "",
        yrc: String = "",
        tlyric: String = "",
        ytlrc: String = "",
        romalrc: String = "",
        yromalrc: String = "",
        code: Int = 200,
    ): JSONObject = JSONObject().apply {
        put("code", code)
        if (lrc.isNotEmpty()) put("lrc", lyricSection(lrc))
        if (yrc.isNotEmpty()) put("yrc", lyricSection(yrc))
        if (tlyric.isNotEmpty()) put("tlyric", lyricSection(tlyric))
        if (ytlrc.isNotEmpty()) put("ytlrc", lyricSection(ytlrc))
        if (romalrc.isNotEmpty()) put("romalrc", lyricSection(romalrc))
        if (yromalrc.isNotEmpty()) put("yromalrc", lyricSection(yromalrc))
    }

    private fun provider(
        response: JSONObject,
        revision: Long = 0L,
        onCall: ((String, Map<String, String>, Long) -> Unit)? = null,
    ): Lyrics {
        val api = NeteaseApi { path, params, rev ->
            onCall?.invoke(path, params, rev)
            response
        }
        return Lyrics(api, FakeAuth(revision))
    }

    @Test
    fun emptyResponseReturnsEmptyLyrics() = runBlocking {
        val result = provider(JSONObject().put("code", 200)).lyrics(1L)
        assertTrue(result.lines.isEmpty())
        assertTrue(result.translation.isEmpty())
        assertTrue(result.romanization.isEmpty())
    }

    @Test
    fun untimedPlainLyricsKeepTextWithoutFakeTimeline() = runBlocking {
        val result = provider(
            lyricsJson(lrc = "第一行\n[ti:标题]\n第二行"),
        ).lyrics(1L)

        assertEquals(listOf("第一行", "第二行"), result.lines.map { it.text })
        assertTrue(result.lines.all { it.startMs == null && it.words.isEmpty() && it.durationMs == null })
        assertTrue(result.translation.isEmpty())
        assertTrue(result.romanization.isEmpty())
    }

    @Test
    fun lineLyricsSupportMultipleTimestampsAndTimeConversion() = runBlocking {
        val result = provider(
            lyricsJson(lrc = "[00:01.5][00:05.250]副歌\n[01:02.345]结尾"),
        ).lyrics(1L)

        assertEquals(listOf(1_500L, 5_250L, 62_345L), result.lines.map { it.startMs })
        assertEquals(listOf("副歌", "副歌", "结尾"), result.lines.map { it.text })
        assertEquals(3_750L, result.lines[0].durationMs)
        assertEquals(57_095L, result.lines[1].durationMs)
        assertEquals(2_000L, result.lines[2].durationMs)
        assertTrue(result.lines.all { it.words.isEmpty() })
    }

    @Test
    fun colonTimestampFractionIsSupported() = runBlocking {
        val result = provider(lyricsJson(lrc = "[00:01:50]冒号小数")).lyrics(1L)
        assertEquals(1_500L, result.lines.single().startMs)
    }

    @Test
    fun yrcProvidesPerWordTiming() = runBlocking {
        val yrc = "[5000,1000]无逐字\n" +
            "[11850,3240](11850,1200,0)君を(13050,2040,0)見てる\n" +
            "[35090,2770](35090,2770,0)二人"
        val result = provider(lyricsJson(yrc = yrc)).lyrics(1L)

        assertEquals(listOf(5_000L, 11_850L, 35_090L), result.lines.map { it.startMs })
        assertEquals(listOf("无逐字", "君を見てる", "二人"), result.lines.map { it.text })

        val plain = result.lines[0]
        assertEquals(1_000L, plain.durationMs)
        assertTrue(plain.words.isEmpty())

        val wordLine = result.lines[1]
        assertEquals(3_240L, wordLine.durationMs)
        assertEquals(
            listOf(
                CloudWord(startMs = 11_850L, durationMs = 1_200L, text = "君を"),
                CloudWord(startMs = 13_050L, durationMs = 2_040L, text = "見てる"),
            ),
            wordLine.words,
        )
        assertEquals(CloudWord(startMs = 35_090L, durationMs = 2_770L, text = "二人"), result.lines[2].words.single())
    }

    @Test
    fun translationAndRomanizationAreParsed() = runBlocking {
        val result = provider(
            lyricsJson(
                lrc = "[00:01.00]First\n[00:04.00]Second",
                tlyric = "[00:01.00]第一\n[00:04.00]第二",
                romalrc = "[00:01.00]first roman\n[00:04.00]second roman",
            ),
        ).lyrics(1L)

        assertEquals(listOf("第一", "第二"), result.translation.map { it.text })
        assertEquals(listOf(1_000L, 4_000L), result.translation.map { it.startMs })
        assertEquals(listOf("first roman", "second roman"), result.romanization.map { it.text })
        assertEquals(listOf(1_000L, 4_000L), result.romanization.map { it.startMs })
    }

    @Test
    fun yrcTranslationAndRomanizationFollowYrcTimeline() = runBlocking {
        val result = provider(
            lyricsJson(
                yrc = "[11850,3240](11850,1200,0)君を(13050,2040,0)見てる",
                ytlrc = "[00:11.850]每当看到你",
                yromalrc = "[00:11.850]kimi o miteru to",
            ),
        ).lyrics(1L)

        assertEquals("每当看到你", result.translation.single().text)
        assertEquals(11_850L, result.translation.single().startMs)
        assertEquals("kimi o miteru to", result.romanization.single().text)
        assertEquals(11_850L, result.romanization.single().startMs)
    }

    @Test
    fun translationOffsetIsAlignedToPrimaryLines() = runBlocking {
        val result = provider(
            lyricsJson(
                lrc = "[00:01.00]First\n[00:04.00]Second",
                tlyric = "[00:02.00]第一\n[00:05.00]第二",
            ),
        ).lyrics(1L)

        assertEquals(listOf("第一", "第二"), result.translation.map { it.text })
        assertEquals(listOf(1_000L, 4_000L), result.translation.map { it.startMs })
    }

    @Test
    fun placeholderLyricsAreDropped() = runBlocking {
        val result = provider(lyricsJson(lrc = "[00:01.00]纯音乐，请欣赏")).lyrics(1L)
        assertTrue(result.lines.isEmpty())
        assertTrue(result.translation.isEmpty())
        assertTrue(result.romanization.isEmpty())
    }

    @Test
    fun requestsUseApiPathsRevisionAndParameters() = runBlocking {
        val calls = mutableListOf<Triple<String, Map<String, String>, Long>>()
        val api = NeteaseApi { path, params, revision ->
            calls += Triple(path, params, revision)
            when (path) {
                "/api/song/lyric/v1" -> lyricsJson(lrc = "[00:01.00]A")
                "/api/v3/song/detail" -> JSONObject().put("code", 200).put(
                    "songs",
                    JSONArray().put(
                        JSONObject()
                            .put("id", 7L)
                            .put("al", JSONObject().put("picUrl", "http://img.example/a.jpg")),
                    ),
                )
                else -> JSONObject().put("code", 404)
            }
        }
        val lyrics = Lyrics(api, FakeAuth(revision = 42L))

        assertEquals("A", lyrics.lyrics(7L).lines.single().text)
        assertEquals("https://img.example/a.jpg", lyrics.artwork(7L))

        assertEquals(2, calls.size)
        assertEquals("/api/song/lyric/v1", calls[0].first)
        assertEquals("7", calls[0].second["id"])
        assertEquals(42L, calls[0].third)

        assertEquals("/api/v3/song/detail", calls[1].first)
        assertTrue(calls[1].second["c"]!!.contains("\"id\":7"))
        assertEquals(42L, calls[1].third)
    }

    @Test
    fun unidentifiedCoversAreRejectedAndCannotPoisonLaterLookups() = runBlocking {
        var calls = 0
        val api = NeteaseApi { _, _, _ ->
            val song = JSONObject().put("al", JSONObject().put("picUrl", "https://p1.music.126.net/cover.jpg"))
            if (++calls > 1) song.put("id", 42L)
            JSONObject().put("code", 200).put("songs", JSONArray().put(song))
        }
        val lyrics = Lyrics(api, FakeAuth())
        assertNull(lyrics.artwork(42L))
        assertEquals("https://p1.music.126.net/cover.jpg", lyrics.artwork(42L))
        assertEquals("https://p1.music.126.net/cover.jpg", lyrics.artwork(42L))
        assertEquals(2, calls)
    }

    @Test
    fun artworkFallsBackToBlurPicUrlAndAlbumKey() = runBlocking {
        val api = NeteaseApi { _, params, _ ->
            val c = params["c"].orEmpty()
            val song = when {
                c.contains("5") -> JSONObject()
                    .put("id", 5L)
                    .put("al", JSONObject().put("picUrl", "http://img.example/5.jpg"))
                c.contains("6") -> JSONObject()
                    .put("id", 6L)
                    .put("al", JSONObject().put("picUrl", "").put("blurPicUrl", "http://img.example/6.jpg"))
                c.contains("7") -> JSONObject()
                    .put("id", 7L)
                    .put("album", JSONObject().put("picUrl", "https://img.example/7.jpg"))
                else -> JSONObject().put("id", 99L)
            }
            JSONObject().put("code", 200).put("songs", JSONArray().put(song))
        }
        val lyrics = Lyrics(api, FakeAuth())

        assertEquals("https://img.example/5.jpg", lyrics.artwork(5L))
        assertEquals("https://img.example/6.jpg", lyrics.artwork(6L))
        assertEquals("https://img.example/7.jpg", lyrics.artwork(7L))
        assertNull(lyrics.artwork(8L))
    }

    @Test
    fun non200ThrowsCloudException() {
        val response = JSONObject().put("code", 500)
        val lyrics = provider(response)

        try {
            runBlocking { lyrics.lyrics(1L) }
            fail("Expected CloudException")
        } catch (error: CloudException) {
            assertEquals(CloudError.InvalidResponse, error.error)
        }

        try {
            runBlocking { lyrics.artwork(1L) }
            fail("Expected CloudException")
        } catch (error: CloudException) {
            assertEquals(CloudError.InvalidResponse, error.error)
        }
    }

    @Test
    fun resultsAreNotCachedAcrossTracks() = runBlocking {
        val calls = mutableListOf<Long>()
        val api = NeteaseApi { _, params, _ ->
            val id = params["id"]!!.toLong()
            calls += id
            lyricsJson(lrc = "[00:01.00]track$id")
        }
        val lyrics = Lyrics(api, FakeAuth())

        assertEquals("track1", lyrics.lyrics(1L).lines.single().text)
        assertEquals("track2", lyrics.lyrics(2L).lines.single().text)
        assertEquals("track1", lyrics.lyrics(1L).lines.single().text)
        assertEquals(listOf(1L, 2L, 1L), calls)
    }
}
