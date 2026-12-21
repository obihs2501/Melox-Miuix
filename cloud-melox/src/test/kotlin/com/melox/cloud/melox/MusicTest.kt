package com.melox.cloud.melox

import com.melox.cloud.api.CloudAccount
import com.melox.cloud.api.CloudAccountState
import com.melox.cloud.api.CloudAuthRepository
import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import com.melox.cloud.api.CloudMusicRepository
import com.melox.cloud.api.QrChallenge
import com.melox.cloud.api.QrStatus
import com.melox.cloud.api.RecommendationType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicTest {
    private data class Call(val path: String, val params: Map<String, String>, val revision: Long)

    private class RecordingApi(
        private val handler: suspend (path: String, params: Map<String, String>, revision: Long) -> JSONObject,
    ) : NeteaseApi {
        val calls = mutableListOf<Call>()

        override suspend fun call(path: String, params: Map<String, String>, revision: Long): JSONObject {
            calls += Call(path, params.toMap(), revision)
            return handler(path, params, revision)
        }

        fun paths(): List<String> = calls.map(Call::path)
    }

    private class FakeAuth(initial: CloudAccountState) : CloudAuthRepository {
        private val mutableState = MutableStateFlow(initial)
        override val state: StateFlow<CloudAccountState> = mutableState

        override suspend fun sendCode(phone: String) = Unit
        override suspend fun login(phone: String, code: String) = Unit
        override suspend fun createQr(): QrChallenge = QrChallenge("key", "url")
        override suspend fun pollQr(challenge: QrChallenge): QrStatus = QrStatus.Expired
        override suspend fun authorizeWeb(cookie: String) = Unit
        override suspend fun switchAccount(accountId: Long) = Unit
        override suspend fun logout() = Unit

        fun update(state: CloudAccountState) {
            mutableState.value = state
        }
    }

    private fun testScope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private suspend fun settle() {
        repeat(20) { yield() }
    }

    private suspend fun expectCloudError(block: suspend () -> Unit): CloudError {
        try {
            block()
        } catch (error: CloudException) {
            return error.error
        }
        throw AssertionError("Expected CloudException")
    }

    private fun song(id: Long, artwork: String? = null): JSONObject {
        val album = JSONObject()
            .put("id", 1000L + id)
            .put("name", "专辑$id")
        if (artwork != null) album.put("picUrl", artwork)
        return JSONObject()
            .put("id", id)
            .put("name", "歌曲$id")
            .put("dt", 60_000L + id)
            .put("ar", JSONArray().put(JSONObject().put("id", 2000L + id).put("name", "歌手$id")))
            .put("al", album)
    }

    @Test
    fun guestRadioAndRecommendedPlaylistsUseSeparateEndpointsAndDeduplicate() = runBlocking {
        val scope = testScope()
        try {
            val api = RecordingApi { path, params, revision ->
                assertEquals(0L, revision)
                when (path) {
                    "/api/v1/radio/get" -> {
                        assertEquals("EXPLORE", params["mode"])
                        JSONObject().put("data", JSONArray().put(song(42)).put(song(42)))
                    }
                    "/api/personalized/playlist" -> {
                        assertEquals("12", params["limit"])
                        val item = JSONObject().put("id", 5).put("name", "歌单").put("trackCount", 11)
                            .put("picUrl", "http://p1.music.126.net/cover.jpg")
                        JSONObject().put("result", JSONArray().put(item).put(item).put(JSONObject()))
                    }
                    else -> error("Unexpected endpoint")
                }
            }
            val music = Music(api, FakeAuth(CloudAccountState()), scope)
            assertEquals(42L, music.songRadio().single().id)
            val playlist = music.recommendedPlaylists().single()
            assertEquals(5L, playlist.id)
            assertEquals(11, playlist.count)
            assertEquals("https://p1.music.126.net/cover.jpg", playlist.cover)
        } finally { scope.cancel() }
    }

    @Test
    fun recentSongsRequireLoginAndParseListeningHistory() = runBlocking {
        val scope = testScope()
        try {
            val api = RecordingApi { path, params, revision ->
                assertEquals(4L, revision)
                when (path) {
                    "/api/song/like/get" -> JSONObject().put("code", 200).put("ids", JSONArray())
                    "/api/play-record/song/list" -> JSONObject()
                        .put("code", 200)
                        .put(
                            "data",
                            JSONObject().put(
                                "list",
                                JSONArray()
                                    .put(JSONObject().put("data", song(11L, artwork = "http://p1.music.126.net/11.jpg")))
                                    .put(JSONObject().put("data", song(11L)))
                                    .put(JSONObject().put("data", song(12L)))
                                    .put(JSONObject()),
                            ),
                        )
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val guest = Music(api, FakeAuth(CloudAccountState()), scope)
            assertEquals(CloudError.LoginExpired, expectCloudError { guest.recentSongs() })
            assertTrue(api.calls.isEmpty())
            assertTrue(guest.recentSongs(limit = 0).isEmpty())

            val account = CloudAccount(42L, "tester")
            val music = Music(
                api,
                FakeAuth(CloudAccountState(accounts = listOf(account), active = account, revision = 4L)),
                scope,
            )

            val tracks = music.recentSongs()
            val recentCalls = api.calls.filter { it.path == "/api/play-record/song/list" }
            assertEquals("100", recentCalls.single().params["limit"])
            assertEquals(listOf(11L, 12L), tracks.map { it.id })
            assertEquals("歌曲11", tracks.first().title)
            assertEquals("https://p1.music.126.net/11.jpg", tracks.first().artwork)

            music.recentSongs(limit = 500)
            assertEquals(
                "200",
                api.calls.last { it.path == "/api/play-record/song/list" }.params["limit"],
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun explorePlaylistsUseCategoryEndpointsAndParseSummaries() = runBlocking {
        val scope = testScope()
        try {
            fun playlist(id: Long, name: String, cover: String? = null) = JSONObject()
                .put("id", id)
                .put("name", name)
                .put("trackCount", 12)
                .also { if (cover != null) it.put("coverImgUrl", cover) }
            val api = RecordingApi { path, params, _ ->
                when (path) {
                    "/api/personalized/playlist" -> {
                        assertEquals("50", params["limit"])
                        JSONObject().put("result", JSONArray().put(playlist(1L, "推荐", "http://p1.music.126.net/1.jpg")))
                    }
                    "/api/toplist" -> JSONObject().put(
                        "list",
                        JSONArray()
                            .put(playlist(2L, "热歌榜", "http://p1.music.126.net/2.jpg"))
                            .put(playlist(2L, "热歌榜")),
                    )
                    "/api/playlist/highquality/list" -> {
                        assertEquals("全部", params["cat"])
                        assertEquals("0", params["lasttime"])
                        JSONObject().put("playlists", JSONArray().put(playlist(3L, "精品")))
                    }
                    "/api/playlist/list" -> {
                        assertEquals("华语", params["cat"])
                        assertEquals("hot", params["order"])
                        assertEquals("100", params["limit"])
                        JSONObject().put("playlists", JSONArray().put(playlist(4L, "华语流行")))
                    }
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val music = Music(api, FakeAuth(CloudAccountState()), scope)

            val recommended = music.explorePlaylists("推荐歌单")
            assertEquals(listOf(1L), recommended.map { it.id })
            assertEquals("https://p1.music.126.net/1.jpg", recommended.single().cover)
            assertEquals(12, recommended.single().count)

            val charts = music.explorePlaylists("排行榜")
            assertEquals(listOf(2L), charts.map { it.id })
            assertEquals("热歌榜", charts.single().title)

            assertEquals(listOf(3L), music.explorePlaylists("精品歌单").map { it.id })
            assertEquals(listOf(4L), music.explorePlaylists("华语", limit = 500).map { it.id })
            assertEquals(CloudError.InvalidInput, expectCloudError { music.explorePlaylists("华语", limit = 0) })
        } finally { scope.cancel() }
    }

    @Test
    fun cloudSearchTypesAndHomeEndpointsParseResults() = runBlocking {
        val scope = testScope()
        try {
            val api = RecordingApi { path, params, _ ->
                when (path) {
                    "/api/song/like/get" -> JSONObject().put("ids", JSONArray())
                    "/api/cloudsearch/pc" -> when (params["type"]) {
                        "100" -> JSONObject().put("code", 200).put(
                            "result",
                            JSONObject()
                                .put("artistCount", 1)
                                .put(
                                    "artists",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("id", 11L)
                                            .put("name", "歌手")
                                            .put("picUrl", "http://p1.music.126.net/a.jpg")
                                            .put("musicSize", 42),
                                    ),
                                ),
                        )
                        "1000" -> JSONObject().put("code", 200).put(
                            "result",
                            JSONObject()
                                .put("playlistCount", 1)
                                .put(
                                    "playlists",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("id", 22L)
                                            .put("name", "歌单")
                                            .put("coverImgUrl", "http://p1.music.126.net/p.jpg")
                                            .put("trackCount", 7),
                                    ),
                                ),
                        )
                        "1004" -> JSONObject().put("code", 200).put(
                            "result",
                            JSONObject()
                                .put("mvCount", 1)
                                .put(
                                    "mvs",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("id", 33L)
                                            .put("name", "MV")
                                            .put("cover", "http://p1.music.126.net/m.jpg")
                                            .put("artistName", "歌手")
                                            .put("duration", 210_000L),
                                    ),
                                ),
                        )
                        else -> throw AssertionError("Unexpected search type: ${params["type"]}")
                    }
                    "/api/v1/discovery/simiSong" -> {
                        assertEquals("55", params["songid"])
                        JSONObject().put("songs", JSONArray().put(song(56L)))
                    }
                    "/api/personalized/newsong" -> JSONObject().put(
                        "result",
                        JSONArray().put(JSONObject().put("song", song(57L))),
                    )
                    "/api/program/recommend/v1" -> JSONObject().put(
                        "programs",
                        JSONArray().put(
                            JSONObject()
                                .put("name", "节目")
                                .put("coverUrl", "http://p1.music.126.net/prog.jpg")
                                .put("mainSong", song(58L))
                                .put(
                                    "radio",
                                    JSONObject()
                                        .put("id", 99L)
                                        .put("name", "电台")
                                        .put("picUrl", "http://p1.music.126.net/r.jpg"),
                                )
                                .put("dj", JSONObject().put("nickname", "主播")),
                        ),
                    )
                    "/api/playmode/intelligence/list" -> {
                        assertEquals("55", params["songId"])
                        JSONObject().put("data", JSONArray().put(JSONObject().put("id", 56L)))
                    }
                    "/api/v3/song/detail" -> JSONObject().put("songs", JSONArray().put(song(56L)))
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val account = CloudAccount(1L, "用户")
            val auth = FakeAuth(CloudAccountState(accounts = listOf(account), active = account, revision = 1L))
            val music = Music(api, auth, scope)

            val artist = music.searchArtists("歌手").items.single()
            assertEquals(11L, artist.id)
            assertEquals("https://p1.music.126.net/a.jpg", artist.avatar)
            assertEquals(42, artist.songCount)

            val playlist = music.searchPlaylists("歌单").items.single()
            assertEquals(22L, playlist.id)
            assertEquals(7, playlist.count)

            val mv = music.searchMvs("MV").items.single()
            assertEquals(33L, mv.id)
            assertEquals("歌手", mv.artistName)

            assertEquals(listOf(56L), music.similarSongs(55L).map { it.id })
            assertEquals(listOf(57L), music.newSongs().map { it.id })

            val podcast = music.podcasts().single()
            assertEquals(58L, podcast.id)
            assertEquals("节目", podcast.title)
            assertEquals(listOf("主播"), podcast.artists)
            assertEquals("https://p1.music.126.net/prog.jpg", podcast.artwork)

            assertEquals(listOf(56L), music.intelligenceSongs(55L, 77L).map { it.id })
        } finally { scope.cancel() }
    }

    @Test
    fun guestRecommendationsUseOfficialChineseNewSongs() = runBlocking {
        val scope = testScope()
        try {
            val api = RecordingApi { path, params, revision ->
                assertEquals("/api/v1/discovery/new/songs", path)
                assertEquals(mapOf("areaId" to "7", "total" to "true"), params)
                assertEquals(0L, revision)
                JSONObject()
                    .put("code", 200)
                    .put(
                        "data",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("id", 1L)
                                    .put("name", "华语新歌")
                                    .put("duration", 180_000L)
                                    .put(
                                        "artists",
                                        JSONArray()
                                            .put(JSONObject().put("id", 11L).put("name", "歌手A"))
                                            .put(JSONObject().put("id", 12L).put("name", "歌手B")),
                                    )
                                    .put(
                                        "album",
                                        JSONObject()
                                            .put("id", 21L)
                                            .put("name", "专辑A")
                                            .put("picUrl", "http://p1.music.126.net/a.jpg"),
                                    ),
                            )
                            .put(song(1L))
                            .put(song(2L)),
                    )
            }
            val auth = FakeAuth(CloudAccountState())
            val hints = ArtworkHints()
            val music: CloudMusicRepository = Music(api, auth, scope, hints)

            val result = music.recommendations()
            assertEquals("https://p1.music.126.net/a.jpg", Lyrics(api, auth, hints).artwork(1L))
            assertNull(hints[2L])
            assertEquals(RecommendationType.NewChineseSongs, result.type)
            assertEquals(listOf(1L, 2L), result.tracks.map { it.id })
            val first = result.tracks.first()
            assertEquals("华语新歌", first.title)
            assertEquals(listOf("歌手A", "歌手B"), first.artists)
            assertEquals(listOf(11L, 12L), first.artistIds)
            assertEquals("专辑A", first.album)
            assertEquals(21L, first.albumId)
            assertEquals(180_000L, first.durationMs)
            assertEquals("https://p1.music.126.net/a.jpg", first.artwork)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun signedInRecommendationsUseDailySongs() = runBlocking {
        val scope = testScope()
        try {
            val account = CloudAccount(42L, "tester")
            val api = RecordingApi { path, params, revision ->
                when (path) {
                    "/api/song/like/get" -> JSONObject().put("code", 200).put("ids", JSONArray())
                    "/api/v3/discovery/recommend/songs" -> {
                        assertEquals(
                            mapOf("offset" to "0", "total" to "true", "limit" to "100"),
                            params,
                        )
                        assertEquals(3L, revision)
                        JSONObject()
                            .put("code", 200)
                            .put(
                                "data",
                                JSONObject().put("dailySongs", JSONArray().put(song(5L)).put(song(5L)).put(song(6L))),
                            )
                    }
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val auth = FakeAuth(CloudAccountState(accounts = listOf(account), active = account, revision = 3L))
            val music = Music(api, auth, scope)

            val result = music.recommendations()

            assertEquals(RecommendationType.Daily, result.type)
            assertEquals(listOf(5L, 6L), result.tracks.map { it.id })
            assertEquals(3L, api.calls.last().revision)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun searchCapsPageSizeAndReturnsBeforeArtworkLookup() = runBlocking {
        val scope = testScope()
        try {
            val api = RecordingApi { path, params, revision ->
                assertEquals(0L, revision)
                when (path) {
                    "/api/search/get/web" -> {
                        assertEquals(
                            mapOf("s" to "测试歌曲", "type" to "1", "limit" to "20", "offset" to "0"),
                            params,
                        )
                        JSONObject()
                            .put("code", 200)
                            .put(
                                "result",
                                JSONObject()
                                    .put("songCount", 21L)
                                    .put(
                                        "songs",
                                        JSONArray().put(
                                            JSONObject()
                                                .put("id", 7L)
                                                .put("name", "测试歌曲")
                                                .put("duration", 249_000L)
                                                .put("artists", JSONArray().put(JSONObject().put("id", 70L).put("name", "测试歌手")))
                                                .put("album", JSONObject().put("id", 700L).put("name", "测试专辑")),
                                        ),
                                    ),
                            )
                    }
                    "/api/v3/song/detail" -> {
                        assertEquals(mapOf("c" to """[{"id":7}]"""), params)
                        JSONObject()
                            .put("code", 200)
                            .put(
                                "songs",
                                JSONArray().put(song(7L, artwork = "http://p1.music.126.net/7.jpg")),
                            )
                    }
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val music = Music(api, FakeAuth(CloudAccountState()), scope)

            val page = music.search(" 测试歌曲 ", offset = 0, limit = 30)

            assertEquals(listOf(7L), page.items.map { it.id })
            assertEquals(20, page.nextOffset)
            val track = page.items.single()
            assertEquals("测试歌曲", track.title)
            assertEquals(listOf("测试歌手"), track.artists)
            assertEquals(listOf(70L), track.artistIds)
            assertEquals("测试专辑", track.album)
            assertEquals(700L, track.albumId)
            assertEquals(249_000L, track.durationMs)
            assertNull(track.artwork)
            assertEquals(listOf("/api/search/get/web"), api.paths())
            val lyrics = Lyrics(api, FakeAuth(CloudAccountState()))
            assertEquals("https://p1.music.126.net/7.jpg", lyrics.artwork(track.id))
            assertEquals(listOf(7L), page.items.map { it.id })
            assertEquals(listOf("/api/search/get/web", "/api/v3/song/detail"), api.paths())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun searchFallsBackToMobilePageWhenWebRouteFails() = runBlocking {
        val scope = testScope()
        try {
            val api = RecordingApi { path, params, revision ->
                when (path) {
                    "/api/search/get/web" -> throw CloudException(CloudError.NetworkError)
                    "/api/search/song/list/page" -> {
                        assertEquals("测试", params["keyword"])
                        assertEquals("1", params["needCorrect"])
                        assertEquals("typing", params["channel"])
                        assertEquals("normal", params["scene"])
                        assertEquals("20", params["limit"])
                        val offset = requireNotNull(params["offset"])
                        if (offset == "0") {
                            assertEquals("true", params["total"])
                            JSONObject()
                                .put("code", 200)
                                .put(
                                    "data",
                                    JSONObject()
                                        .put("totalCount", 21)
                                        .put("hasMore", true)
                                        .put(
                                            "resources",
                                            JSONArray().put(
                                                JSONObject().put(
                                                    "baseInfo",
                                                    JSONObject().put(
                                                        "simpleSongData",
                                                        song(1L, artwork = "https://p1.music.126.net/1.jpg"),
                                                    ),
                                                ),
                                            ),
                                        ),
                                )
                        } else {
                            assertEquals("20", offset)
                            assertEquals("false", params["total"])
                            JSONObject()
                                .put("code", 200)
                                .put(
                                    "data",
                                    JSONObject()
                                        .put("totalCount", 21)
                                        .put("hasMore", false)
                                        .put(
                                            "resources",
                                            JSONArray().put(
                                                JSONObject().put(
                                                    "baseInfo",
                                                    JSONObject().put(
                                                        "simpleSongData",
                                                        song(21L, artwork = "https://p1.music.126.net/21.jpg"),
                                                    ),
                                                ),
                                            ),
                                        ),
                                )
                        }
                    }
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val music = Music(api, FakeAuth(CloudAccountState()), scope)

            val first = music.search("测试", offset = 0, limit = 20)
            val second = music.search("测试", offset = 20, limit = 20)

            assertEquals(1L, first.items.single().id)
            assertEquals(20, first.nextOffset)
            assertEquals(21L, second.items.single().id)
            assertNull(second.nextOffset)
            assertEquals(
                listOf(
                    "/api/search/get/web",
                    "/api/search/song/list/page",
                    "/api/search/get/web",
                    "/api/search/song/list/page",
                ),
                api.paths(),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun searchKeepsTracksWhenDelayedArtworkLookupFails() = runBlocking {
        val scope = testScope()
        try {
            val api = RecordingApi { path, _, _ ->
                when (path) {
                    "/api/search/get/web" -> JSONObject()
                        .put("code", 200)
                        .put(
                            "result",
                            JSONObject()
                                .put("songCount", 1)
                                .put(
                                    "songs",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("id", 9L)
                                            .put("name", "无封面")
                                            .put("duration", 1_000L)
                                            .put("artists", JSONArray())
                                            .put("album", JSONObject().put("name", "专辑")),
                                    ),
                                ),
                        )
                    "/api/v3/song/detail" -> throw CloudException(CloudError.Unavailable)
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val music = Music(api, FakeAuth(CloudAccountState()), scope)

            val page = music.search("无封面", offset = 0, limit = 20)

            assertEquals(9L, page.items.single().id)
            assertNull(page.items.single().artwork)
            assertEquals(listOf("未知歌手"), page.items.single().artists)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun playlistsPaginateAndFlagLikedPlaylist() = runBlocking {
        val scope = testScope()
        try {
            val account = CloudAccount(42L, "tester")
            val api = RecordingApi { path, params, revision ->
                when (path) {
                    "/api/song/like/get" -> JSONObject().put("code", 200).put("ids", JSONArray())
                    "/api/user/playlist" -> {
                        assertEquals("42", params["uid"])
                        assertEquals("2", params["limit"])
                        assertEquals("true", params["includeVideo"])
                        assertEquals(7L, revision)
                        when (params["offset"]) {
                            "0" -> JSONObject()
                                .put("code", 200)
                                .put("more", true)
                                .put(
                                    "playlist",
                                    JSONArray()
                                        .put(
                                            JSONObject()
                                                .put("id", 100L)
                                                .put("name", "我喜欢的音乐")
                                                .put("trackCount", 5)
                                                .put("specialType", 5)
                                                .put("coverImgUrl", "http://p1.music.126.net/100.jpg"),
                                        )
                                        .put(
                                            JSONObject()
                                                .put("id", 101L)
                                                .put("name", "我的歌单")
                                                .put("trackCount", 2)
                                                .put("coverImgUrl", "https://p1.music.126.net/101.jpg"),
                                        ),
                                )
                            "2" -> JSONObject()
                                .put("code", 200)
                                .put("more", false)
                                .put("playlist", JSONArray())
                            else -> throw AssertionError("Unexpected offset: ${params["offset"]}")
                        }
                    }
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val auth = FakeAuth(CloudAccountState(accounts = listOf(account), active = account, revision = 7L))
            val music = Music(api, auth, scope)

            val first = music.playlists(offset = 0, limit = 2)
            val second = music.playlists(offset = 2, limit = 2)

            assertEquals(listOf(100L, 101L), first.items.map { it.id })
            assertTrue(first.items[0].liked)
            assertFalse(first.items[1].liked)
            assertEquals("我喜欢的音乐", first.items[0].title)
            assertEquals(5, first.items[0].count)
            assertEquals("https://p1.music.126.net/100.jpg", first.items[0].cover)
            assertEquals(2, first.nextOffset)
            assertTrue(second.items.isEmpty())
            assertNull(second.nextOffset)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun playlistsRejectGuestAndInvalidPages() = runBlocking {
        val scope = testScope()
        try {
            val api = RecordingApi { path, _, _ ->
                when (path) {
                    "/api/song/like/get" -> JSONObject().put("code", 200).put("ids", JSONArray())
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val music = Music(api, FakeAuth(CloudAccountState()), scope)

            assertEquals(CloudError.LoginExpired, expectCloudError { music.playlists(0, 20) })
            val account = CloudAccount(1L, "tester")
            val signedIn = Music(
                api,
                FakeAuth(CloudAccountState(accounts = listOf(account), active = account, revision = 1L)),
                scope,
            )
            assertEquals(CloudError.InvalidInput, expectCloudError { signedIn.playlists(-1, 20) })
            assertEquals(CloudError.InvalidInput, expectCloudError { signedIn.playlists(0, 0) })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun playlistDetailPaginatesTrackIdsAndFetchesOnlyMissingSongs() = runBlocking {
        val scope = testScope()
        try {
            val requestedDetails = mutableListOf<List<Long>>()
            val api = RecordingApi { path, params, revision ->
                assertEquals(0L, revision)
                when (path) {
                    "/api/v6/playlist/detail" -> {
                        assertEquals(mapOf("id" to "9", "n" to "1000", "s" to "8"), params)
                        JSONObject()
                            .put("code", 200)
                            .put(
                                "playlist",
                                JSONObject()
                                    .put(
                                        "trackIds",
                                        JSONArray()
                                            .put(JSONObject().put("id", 1L))
                                            .put(JSONObject().put("id", 2L))
                                            .put(JSONObject().put("id", 3L))
                                            .put(JSONObject().put("id", 4L)),
                                    )
                                    .put(
                                        "tracks",
                                        JSONArray().put(song(1L, artwork = "https://p1.music.126.net/1.jpg")),
                                    ),
                            )
                    }
                    "/api/v3/song/detail" -> {
                        val descriptors = JSONArray(requireNotNull(params["c"]))
                        val ids = buildList {
                            for (index in 0 until descriptors.length()) {
                                add(descriptors.getJSONObject(index).getLong("id"))
                            }
                        }
                        requestedDetails += ids
                        val songs = JSONArray()
                        // Return out of order to prove the page preserves trackIds order.
                        ids.reversed().forEach { songs.put(song(it)) }
                        JSONObject().put("code", 200).put("songs", songs)
                    }
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val music = Music(api, FakeAuth(CloudAccountState()), scope)

            val first = music.playlist(id = 9, offset = 1, limit = 2)
            val second = music.playlist(id = 9, offset = 3, limit = 2)

            assertEquals(listOf(2L, 3L), first.items.map { it.id })
            assertEquals(3, first.nextOffset)
            assertEquals(listOf(4L), second.items.map { it.id })
            assertNull(second.nextOffset)
            assertEquals(listOf(listOf(2L, 3L), listOf(4L)), requestedDetails)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun playlistDetailSplitsSongDetailRequestsIntoServerBatches() = runBlocking {
        val scope = testScope()
        try {
            val batchSizes = mutableListOf<Int>()
            val api = RecordingApi { path, params, _ ->
                when (path) {
                    "/api/v6/playlist/detail" -> JSONObject()
                        .put("code", 200)
                        .put(
                            "playlist",
                            JSONObject().put(
                                "trackIds",
                                JSONArray().apply { (1L..150L).forEach { put(JSONObject().put("id", it)) } },
                            ),
                        )
                    "/api/v3/song/detail" -> {
                        val descriptors = JSONArray(requireNotNull(params["c"]))
                        batchSizes += descriptors.length()
                        val songs = JSONArray()
                        for (index in 0 until descriptors.length()) {
                            songs.put(song(descriptors.getJSONObject(index).getLong("id")))
                        }
                        JSONObject().put("code", 200).put("songs", songs)
                    }
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val music = Music(api, FakeAuth(CloudAccountState()), scope)

            val page = music.playlist(id = 1, offset = 0, limit = 150)

            assertEquals((1L..150L).toList(), page.items.map { it.id })
            assertEquals(listOf(100, 50), batchSizes)
            assertNull(page.nextOffset)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun likedIdsFollowAccountAndCursorPagination() = runBlocking {
        val scope = testScope()
        try {
            val account = CloudAccount(42L, "tester")
            val api = RecordingApi { path, params, revision ->
                assertEquals("/api/song/like/get", path)
                assertEquals("42", params["uid"])
                assertEquals(5L, revision)
                when (params["checkPoint"]) {
                    null -> JSONObject()
                        .put("code", 200)
                        .put("ids", JSONArray().put(1L).put(2L))
                        .put("hasMore", 1)
                        .put("checkPoint", "next")
                    "next" -> JSONObject()
                        .put("code", 200)
                        .put("ids", JSONArray().put(3L))
                        .put("hasMore", false)
                    else -> throw AssertionError("Unexpected checkpoint: ${params["checkPoint"]}")
                }
            }
            val auth = FakeAuth(CloudAccountState(accounts = listOf(account), active = account, revision = 5L))
            val music = Music(api, auth, scope)

            assertEquals(setOf(1L, 2L, 3L), music.likedIds.value)
            assertEquals(2, api.calls.size)

            music.refreshLikes()

            assertEquals(setOf(1L, 2L, 3L), music.likedIds.value)
            assertEquals(4, api.calls.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun setLikedUsesOfficialPayloadAndRejectsStaleRevision() = runBlocking {
        val scope = testScope()
        try {
            val account = CloudAccount(42L, "tester")
            val api = RecordingApi { path, params, revision ->
                when (path) {
                    "/api/song/like/get" -> JSONObject().put("code", 200).put("ids", JSONArray())
                    "/api/song/like" -> {
                        assertEquals("7", params["trackId"])
                        assertEquals("3", params["time"])
                        assertEquals("", params["checkToken"])
                        assertEquals(5L, revision)
                        JSONObject().put("code", 200).put("playlistId", 99L)
                    }
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val auth = FakeAuth(CloudAccountState(accounts = listOf(account), active = account, revision = 5L))
            val music = Music(api, auth, scope)

            music.setLiked(trackId = 7L, liked = true, revision = 5L)
            assertEquals("true", api.calls.last().params["like"])
            assertEquals(setOf(7L), music.likedIds.value)

            music.setLiked(trackId = 7L, liked = false, revision = 5L)
            assertEquals("false", api.calls.last().params["like"])
            assertTrue(music.likedIds.value.isEmpty())

            val callsBefore = api.calls.size
            assertEquals(CloudError.StaleSession, expectCloudError { music.setLiked(8L, true, 4L) })
            assertEquals(callsBefore, api.calls.size)
            assertEquals(CloudError.InvalidInput, expectCloudError { music.setLiked(0L, true, 5L) })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun accountSwitchDiscardsOldLikesAndLoadsNewAccount() = runBlocking {
        val scope = testScope()
        try {
            val oldAccount = CloudAccount(1L, "old")
            val newAccount = CloudAccount(2L, "new")
            val oldGate = CompletableDeferred<Unit>()
            val api = RecordingApi { path, params, _ ->
                assertEquals("/api/song/like/get", path)
                when (params["uid"]) {
                    "1" -> {
                        oldGate.await()
                        JSONObject().put("code", 200).put("ids", JSONArray().put(10L))
                    }
                    "2" -> JSONObject().put("code", 200).put("ids", JSONArray().put(20L))
                    else -> throw AssertionError("Unexpected uid: ${params["uid"]}")
                }
            }
            val auth = FakeAuth(
                CloudAccountState(accounts = listOf(oldAccount), active = oldAccount, revision = 1L),
            )
            val music = Music(api, auth, scope)

            assertEquals(listOf("1"), api.calls.map { it.params["uid"] })

            auth.update(
                CloudAccountState(
                    accounts = listOf(oldAccount, newAccount),
                    active = newAccount,
                    revision = 2L,
                ),
            )
            oldGate.complete(Unit)
            settle()

            assertEquals(setOf(20L), music.likedIds.value)
            assertEquals(listOf("1", "2"), api.calls.map { it.params["uid"] })
            assertEquals(listOf(1L, 2L), api.calls.map { it.revision })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun staleManualRefreshCannotOverwriteNewAccount() = runBlocking {
        val scope = testScope()
        try {
            val oldAccount = CloudAccount(1L, "old")
            val newAccount = CloudAccount(2L, "new")
            val oldGate = CompletableDeferred<Unit>()
            var phase = 0
            val api = RecordingApi { path, params, _ ->
                assertEquals("/api/song/like/get", path)
                when (params["uid"]) {
                    "1" -> {
                        if (phase == 0) {
                            phase = 1
                            JSONObject().put("code", 200).put("ids", JSONArray())
                        } else {
                            oldGate.await()
                            JSONObject().put("code", 200).put("ids", JSONArray().put(10L))
                        }
                    }
                    "2" -> JSONObject().put("code", 200).put("ids", JSONArray().put(20L))
                    else -> throw AssertionError("Unexpected uid: ${params["uid"]}")
                }
            }
            val auth = FakeAuth(
                CloudAccountState(accounts = listOf(oldAccount), active = oldAccount, revision = 1L),
            )
            val music = Music(api, auth, scope)
            assertEquals(emptySet<Long>(), music.likedIds.value)

            val staleRefresh = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { music.refreshLikes() }
            }
            assertEquals("1", api.calls.last().params["uid"])

            auth.update(
                CloudAccountState(
                    accounts = listOf(oldAccount, newAccount),
                    active = newAccount,
                    revision = 2L,
                ),
            )
            oldGate.complete(Unit)
            val staleResult = staleRefresh.await()
            settle()

            assertTrue(staleResult.exceptionOrNull() is CloudException)
            assertEquals(
                CloudError.StaleSession,
                (staleResult.exceptionOrNull() as CloudException).error,
            )
            assertEquals(setOf(20L), music.likedIds.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun setLikedDoesNotPublishAfterSessionRevisionChanges() = runBlocking {
        val scope = testScope()
        try {
            val account = CloudAccount(42L, "tester")
            val likeGate = CompletableDeferred<Unit>()
            val api = RecordingApi { path, _, _ ->
                when (path) {
                    "/api/song/like/get" -> JSONObject().put("code", 200).put("ids", JSONArray())
                    "/api/song/like" -> {
                        likeGate.await()
                        JSONObject().put("code", 200)
                    }
                    else -> throw AssertionError("Unexpected path: $path")
                }
            }
            val auth = FakeAuth(CloudAccountState(accounts = listOf(account), active = account, revision = 1L))
            val music = Music(api, auth, scope)

            val write = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { music.setLiked(7L, true, 1L) }
            }
            auth.update(CloudAccountState(accounts = listOf(account), active = account, revision = 2L))
            likeGate.complete(Unit)
            val result = write.await()
            settle()

            assertTrue(result.exceptionOrNull() is CloudException)
            assertEquals(CloudError.StaleSession, (result.exceptionOrNull() as CloudException).error)
            assertFalse(music.likedIds.value.contains(7L))
        } finally {
            scope.cancel()
        }
    }
}
