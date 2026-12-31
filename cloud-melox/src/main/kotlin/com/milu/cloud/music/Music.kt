package com.milu.cloud.music

import com.milu.cloud.api.CloudAccountState
import com.milu.cloud.api.CloudAlbum
import com.milu.cloud.api.CloudAlbumDetail
import com.milu.cloud.api.CloudArtist
import com.milu.cloud.api.CloudArtistDetail
import com.milu.cloud.api.CloudAuthRepository
import com.milu.cloud.api.CloudError
import com.milu.cloud.api.CloudHomeAction
import com.milu.cloud.api.CloudHomeActionKind
import com.milu.cloud.api.CloudHomeBlock
import com.milu.cloud.api.CloudHomeBlockKind
import com.milu.cloud.api.CloudException
import com.milu.cloud.api.CloudMv
import com.milu.cloud.api.CloudMusicRepository
import com.milu.cloud.api.CloudPage
import com.milu.cloud.api.CloudPlaylist
import com.milu.cloud.api.CloudStylePage
import com.milu.cloud.api.CloudStyleTag
import com.milu.cloud.api.CloudTrack
import com.milu.cloud.api.RecommendationType
import com.milu.cloud.api.Recommendations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * UI-less NetEase Cloud Music repository.
 *
 * The supplied [NeteaseApi] owns transport details (including authentication and session
 * revision validation). This class only builds official `/api/...` requests, parses the
 * public payloads, and keeps account-scoped liked state race-safe.
 */
internal class Music(
    private val api: NeteaseApi,
    private val auth: CloudAuthRepository,
    scope: CoroutineScope,
    private val artwork: ArtworkHints = ArtworkHints(),
) : CloudMusicRepository {
    private val _likedIds = MutableStateFlow<Set<Long>>(emptySet())
    override val likedIds: StateFlow<Set<Long>> = _likedIds.asStateFlow()
    private val _likesRevision = MutableStateFlow<Long?>(null)
    override val likesRevision = _likesRevision.asStateFlow()

    override suspend fun trackDetails(id: Long): CloudTrack? {
        if (id <= 0) return null
        return songDetails(listOf(id), auth.state.value.revision).firstOrNull { it.id == id }
    }

    override suspend fun album(id: Long): CloudAlbumDetail? {
        if (id <= 0L) return null
        val response = api.call("/api/v1/album/$id", emptyMap(), auth.state.value.revision)
        val value = response.optJSONObject("album") ?: return null
        val album = parseAlbum(value) ?: return null
        return CloudAlbumDetail(
            album = album,
            tracks = parseTracks(response.optJSONArray("songs")).distinctBy(CloudTrack::id),
        )
    }

    override suspend fun artistDetail(id: Long): CloudArtistDetail? {
        if (id <= 0L) return null
        val response = api.call("/api/v1/artist/$id", emptyMap(), auth.state.value.revision)
        val artist = response.optJSONObject("artist") ?: return null
        val avatar = sequenceOf("avatar", "cover", "picUrl", "img1v1Url")
            .mapNotNull { artist.optCleanString(it) }
            .firstOrNull()
            ?.let(::secureUrl)
        val aliases = artist.optJSONArray("alias") ?: artist.optJSONArray("transNames")
        val aliasText = aliases?.let { values ->
            (0 until values.length()).mapNotNull { index ->
                values.optString(index).trim().takeIf { it.isNotEmpty() }
            }.joinToString(" / ")
        }.orEmpty()
        val description = artist.optCleanString("briefDesc")
            ?: aliasText.takeIf { it.isNotEmpty() }
            ?: ""
        return CloudArtistDetail(
            id = artist.optLong("id", -1L).takeIf { it > 0L } ?: id,
            name = artist.optCleanString("name") ?: "未知歌手",
            avatar = avatar,
            description = description,
            songCount = artist.optInt("musicSize", 0).coerceAtLeast(0),
            albumCount = artist.optInt("albumSize", 0).coerceAtLeast(0),
            hotSongs = parseTracks(response.optJSONArray("hotSongs")).distinctBy(CloudTrack::id),
        )
    }

    override suspend fun artistSongs(artistId: Long, offset: Int, limit: Int): CloudPage<CloudTrack> {
        if (artistId <= 0L || offset < 0 || limit <= 0) throw CloudException(CloudError.InvalidInput)
        val pageSize = minOf(limit, ARTIST_SONGS_PAGE_CAP)
        val response = api.call(
            "/api/v1/artist/songs",
            linkedMapOf(
                "id" to artistId.toString(),
                "order" to "hot",
                "limit" to pageSize.toString(),
                "offset" to offset.toString(),
                "private_cloud" to "true",
                "work_type" to "1",
            ),
            auth.state.value.revision,
        )
        val rows = response.optJSONArray("songs") ?: throw CloudException(CloudError.InvalidResponse)
        val tracks = parseTracks(rows).distinctBy(CloudTrack::id)
        val hasMore = tracks.isNotEmpty() && rows.length() >= pageSize
        val next = if (hasMore) nextOffset(offset, rows.length().coerceAtLeast(1)) else null
        return CloudPage(tracks, next)
    }

    override suspend fun artistAlbums(artistId: Long, offset: Int, limit: Int): CloudPage<CloudAlbum> {
        if (artistId <= 0L || offset < 0 || limit <= 0) throw CloudException(CloudError.InvalidInput)
        val pageSize = minOf(limit, ARTIST_ALBUMS_PAGE_CAP)
        val response = api.call(
            "/api/artist/albums/$artistId",
            linkedMapOf(
                "limit" to pageSize.toString(),
                "offset" to offset.toString(),
                "total" to "true",
            ),
            auth.state.value.revision,
        )
        val rows = response.optJSONArray("hotAlbums") ?: JSONArray()
        val albums = buildList {
            for (index in 0 until rows.length()) {
                parseAlbum(rows.optJSONObject(index))?.let(::add)
            }
        }.distinctBy(CloudAlbum::id)
        val hasMore = albums.isNotEmpty() && (response.optBoolean("more", false) || rows.length() >= pageSize)
        val next = if (hasMore) nextOffset(offset, rows.length().coerceAtLeast(1)) else null
        return CloudPage(albums, next)
    }

    override suspend fun addToPlaylist(playlistId: Long, trackIds: List<Long>) {
        if (playlistId <= 0L || trackIds.isEmpty() || trackIds.any { it <= 0L }) {
            throw CloudException(CloudError.InvalidInput)
        }
        val revision = auth.state.value.revision
        if (auth.state.value.active == null) throw CloudException(CloudError.LoginExpired)
        val ids = trackIds.distinct().map { it.toString() }
        fun paramsFor(values: List<String>) = linkedMapOf(
            "op" to "add",
            "pid" to playlistId.toString(),
            "trackIds" to JSONArray(values).toString(),
            "imme" to "true",
        )
        try {
            api.call("/api/playlist/manipulate/tracks", paramsFor(ids), revision)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: CloudException) {
            // Code 512 means some tracks are already present; retrying with duplicated ids
            // adds the remaining ones (same workaround as the maintained API library).
            if (error.error != CloudError.InvalidResponse) throw error
            api.call("/api/playlist/manipulate/tracks", paramsFor(ids + ids), revision)
        }
    }

    private fun parseAlbum(value: JSONObject): CloudAlbum? {
        val id = value.optLong("id", -1L)
        if (id <= 0L) return null
        val artists = value.optJSONArray("artists") ?: value.optJSONArray("ar")
        val artistNames = buildList {
            if (artists != null) {
                for (index in 0 until artists.length()) {
                    artists.optJSONObject(index)?.optCleanString("name")?.let(::add)
                }
            }
        }
        val primaryArtist = value.optJSONObject("artist")
        val artistText = artistNames.joinToString(" / ").ifBlank {
            primaryArtist?.optCleanString("name").orEmpty().ifBlank { "未知歌手" }
        }
        val artistId = primaryArtist?.optLong("id", -1L)?.takeIf { it > 0L }
            ?: artists?.optJSONObject(0)?.optLong("id", -1L)?.takeIf { it > 0L }
        val cover = sequenceOf("picUrl", "blurPicUrl", "coverUrl")
            .mapNotNull { value.optCleanString(it) }
            .firstOrNull()
            ?.let(::secureUrl)
        return CloudAlbum(
            id = id,
            title = value.optCleanString("name") ?: "未命名专辑",
            artist = artistText,
            artistId = artistId,
            cover = cover,
            description = value.optCleanString("description") ?: value.optCleanString("briefDesc") ?: "",
            publishTime = value.optLong("publishTime", 0L).coerceAtLeast(0L),
            trackCount = value.optInt("size", 0).coerceAtLeast(0),
        )
    }

    private val likesStateMutex = Mutex()
    private val likesOpMutex = Mutex()
    private var hasObservedAuth = false
    private var observedKey: AccountKey? = null
    private var loadedKey: AccountKey? = null

    init {
        scope.launch {
            auth.state.collectLatest { state ->
                val key = state.active?.let { AccountKey(it.id, state.revision) }
                val shouldLoad = likesStateMutex.withLock {
                    when {
                        !hasObservedAuth -> {
                            hasObservedAuth = true
                            observedKey = key
                            // An explicit refreshLikes() may have won the race with this collector.
                            if (key != null && loadedKey == key) {
                                false
                            } else {
                                loadedKey = null
                                _likedIds.value = emptySet()
                                key != null
                            }
                        }
                        key != observedKey -> {
                            observedKey = key
                            loadedKey = null
                            _likedIds.value = emptySet()
                            key != null
                        }
                        else -> false
                    }
                }
                if (shouldLoad && key != null) {
                    try {
                        loadLikes(key, force = false)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Background account linkage must never crash the host scope.
                    }
                }
            }
        }
    }

    override suspend fun recommendations(): Recommendations {
        val state = auth.state.value
        val revision = state.revision
        if (state.active != null) {
            val response = api.call(
                "/api/v3/discovery/recommend/songs",
                linkedMapOf(
                    "offset" to "0",
                    "total" to "true",
                    "limit" to DAILY_RECOMMEND_LIMIT.toString(),
                ),
                revision,
            )
            val data = response.optJSONObject("data")
            val values = data?.optJSONArray("dailySongs")
                ?: response.optJSONArray("recommend")
                ?: JSONArray()
            return Recommendations(
                RecommendationType.Daily,
                parseTracks(values).distinctBy(CloudTrack::id),
            )
        }

        val response = api.call(
            "/api/v1/discovery/new/songs",
            linkedMapOf(
                "areaId" to "7",
                "total" to "true",
            ),
            revision,
        )
        val values = response.optJSONArray("data") ?: JSONArray()
        return Recommendations(
            RecommendationType.NewChineseSongs,
            parseTracks(values).distinctBy(CloudTrack::id).take(GUEST_NEW_SONG_LIMIT),
        )
    }

    override suspend fun homeBlocks(): List<CloudHomeBlock> {
        val response = api.call(
            "/api/homepage/block/page",
            linkedMapOf("refresh" to "false"),
            auth.state.value.revision,
        )
        val data = response.optJSONObject("data") ?: return emptyList()
        val rows = data.optJSONArray("blocks") ?: return emptyList()
        return buildList {
            for (index in 0 until rows.length()) {
                parseHomeBlock(rows.optJSONObject(index))?.let(::add)
            }
        }
    }

    override suspend fun styleTags(): List<CloudStyleTag> {
        val response = api.call("/api/tag/list/get", emptyMap(), auth.state.value.revision)
        val rows = response.optJSONArray("data") ?: return emptyList()
        return buildList {
            val seen = mutableSetOf<Long>()
            for (index in 0 until rows.length()) {
                val tag = rows.optJSONObject(index) ?: continue
                val id = tag.optLong("tagId", -1L)
                val name = tag.optCleanString("tagName") ?: continue
                if (id > 0L && seen.add(id)) {
                    add(CloudStyleTag(id, name, tag.optCleanString("picUrl")?.let(::secureUrl)))
                }
            }
        }
    }

    override suspend fun styleSongs(tagId: Long, cursor: Long, size: Int): CloudStylePage {
        if (tagId <= 0L || cursor < 0L || size <= 0) throw CloudException(CloudError.InvalidInput)
        val capped = size.coerceAtMost(STYLE_SONG_PAGE_CAP)
        val response = api.call(
            "/api/style-tag/home/song",
            linkedMapOf(
                "tagId" to tagId.toString(),
                "cursor" to cursor.toString(),
                "size" to capped.toString(),
                "sort" to "0",
            ),
            auth.state.value.revision,
        )
        val data = response.optJSONObject("data") ?: throw CloudException(CloudError.InvalidResponse)
        val tracks = parseTracks(data.optJSONArray("songs")).distinctBy(CloudTrack::id)
        val page = data.optJSONObject("page")
        val hasMore = page?.optBoolean("more", false) == true && tracks.isNotEmpty()
        val next = if (hasMore) cursor + capped else null
        return CloudStylePage(tracks, next)
    }

    private fun parseHomeBlock(value: JSONObject?): CloudHomeBlock? {
        value ?: return null
        val code = value.optString("blockCode")
        val showType = value.optString("showType")
        val ignored = listOf(
            "BANNER", "HOT_TOPIC", "YUNCUN_PRODUCED", "VIDEO_PLAYLIST", "MUSIC_CALENDAR",
            "NEW_HOT_COMMENT", "PODCAST24", "VOICEBOOK", "LISTEN_LIVE", "FUN_CLUB", "MUSIC_MLOG",
        )
        if (ignored.any { code.contains(it) }) return null
        val blockUi = value.optJSONObject("uiElement")
        val blockTitle = blockUi?.optJSONObject("subTitle")?.optCleanString("title")
        val moreLabel = blockUi?.optJSONObject("button")?.optCleanString("text")
            ?.takeIf { it.isNotBlank() && it != "播放" }
        val creatives = value.optJSONArray("creatives") ?: JSONArray()
        if (code.contains("DRAGON_BALL") || showType == "DRAGON_BALL") {
            val actions = ArrayList<CloudHomeAction>()
            val seen = mutableSetOf<String>()
            for (creativeIndex in 0 until creatives.length()) {
                val resources = creatives.optJSONObject(creativeIndex)?.optJSONArray("resources") ?: continue
                for (resourceIndex in 0 until resources.length()) {
                    val resource = resources.optJSONObject(resourceIndex) ?: continue
                    val ui = resource.optJSONObject("uiElement")
                    val title = ui?.optJSONObject("mainTitle")?.optCleanString("title") ?: continue
                    val action = resource.optCleanString("action")
                        ?: resource.optCleanString("resourceUrl").orEmpty()
                    val kind = classifyHomeAction(title, action)
                    if (kind == CloudHomeActionKind.Other) continue
                    if (!seen.add("${kind.name}:$title")) continue
                    val image = ui.optJSONObject("image")?.optCleanString("imageUrl")?.let(::secureUrl)
                    actions += CloudHomeAction(title = title, image = image, kind = kind)
                }
            }
            if (actions.isEmpty()) return null
            return CloudHomeBlock(
                code = code,
                title = blockTitle,
                moreLabel = moreLabel,
                kind = CloudHomeBlockKind.DragonBall,
                actions = actions,
            )
        }
        val playlists = LinkedHashMap<Long, CloudPlaylist>()
        val tracks = LinkedHashMap<Long, CloudTrack>()
        val tags = LinkedHashMap<Long, CloudStyleTag>()
        var voiceCount = 0
        for (creativeIndex in 0 until creatives.length()) {
            val resources = creatives.optJSONObject(creativeIndex)?.optJSONArray("resources") ?: continue
            for (resourceIndex in 0 until resources.length()) {
                val resource = resources.optJSONObject(resourceIndex) ?: continue
                val type = resource.optString("resourceType")
                val ui = resource.optJSONObject("uiElement")
                val title = ui?.optJSONObject("mainTitle")?.optCleanString("title")
                    ?: ui?.optJSONObject("subTitle")?.optCleanString("title")
                    ?: resource.optCleanString("name")
                val image = ui?.optJSONObject("image")?.optCleanString("imageUrl")?.let(::secureUrl)
                val ext = resource.optJSONObject("resourceExtInfo")
                when {
                    type == "list" -> {
                        val id = resource.optCleanString("resourceId")?.toLongOrNull() ?: continue
                        if (id <= 0L || title == null) continue
                        playlists[id] = CloudPlaylist(
                            id = id,
                            title = title,
                            cover = image,
                            count = ext?.optInt("trackCount", 0)?.coerceAtLeast(0) ?: 0,
                            liked = false,
                        )
                    }
                    type == "song" -> {
                        val song = ext?.optJSONObject("songData") ?: ext?.optJSONObject("song")
                        var parsed = parseTrack(song)
                        if (parsed == null) {
                            val id = resource.optCleanString("resourceId")?.toLongOrNull()
                            if (id != null && id > 0L) {
                                val artists = ext?.optJSONArray("artists")?.let { values ->
                                    buildList {
                                        for (i in 0 until values.length()) {
                                            values.optJSONObject(i)?.optCleanString("name")?.let(::add)
                                        }
                                    }
                                }.orEmpty()
                                parsed = CloudTrack(
                                    id = id,
                                    title = title ?: "未知歌曲",
                                    artists = artists.ifEmpty { listOf("未知歌手") },
                                    album = "",
                                    durationMs = ext?.optLong("duration", 0L)?.coerceAtLeast(0L) ?: 0L,
                                    artwork = image,
                                )
                            }
                        }
                        if (parsed != null) tracks[parsed.id] = parsed
                    }
                    type == "voice" || type == "program" || type == "djprogram" -> {
                        val program = ext?.optJSONObject("djProgram") ?: ext?.optJSONObject("program")
                        val parsed = parseProgramTrack(program, image) ?: continue
                        tracks[parsed.id] = parsed
                        voiceCount++
                    }
                    type.contains("style", ignoreCase = true) || type.contains("tag", ignoreCase = true) -> {
                        val id = resource.optCleanString("resourceId")?.toLongOrNull()
                            ?: ext?.optLong("tagId", -1L)?.takeIf { it > 0L }
                            ?: continue
                        if (id <= 0L || title == null) continue
                        tags[id] = CloudStyleTag(id, title, image)
                    }
                }
            }
        }
        val kind: CloudHomeBlockKind
        when {
            tags.isNotEmpty() -> kind = CloudHomeBlockKind.Styles
            playlists.isNotEmpty() -> kind = CloudHomeBlockKind.Playlists
            tracks.isNotEmpty() -> {
                val podcastTitle = blockTitle?.contains("播客") == true || blockTitle?.contains("节目") == true ||
                    blockTitle?.contains("有声") == true
                kind = if (voiceCount > 0 || podcastTitle) CloudHomeBlockKind.Podcasts else CloudHomeBlockKind.Songs
            }
            else -> return null
        }
        val firstCreativeTitle = creatives.optJSONObject(0)
            ?.optJSONObject("uiElement")
            ?.optJSONObject("mainTitle")
            ?.optCleanString("title")
        val title = blockTitle ?: firstCreativeTitle ?: when (kind) {
            CloudHomeBlockKind.Styles -> "你可能感兴趣的风格"
            CloudHomeBlockKind.Playlists -> "推荐歌单"
            CloudHomeBlockKind.Podcasts -> "热门播客"
            else -> null
        }
        return CloudHomeBlock(
            code = code,
            title = title,
            moreLabel = moreLabel,
            kind = kind,
            playlists = playlists.values.toList(),
            tracks = tracks.values.toList(),
            tags = tags.values.toList(),
        )
    }

    private fun classifyHomeAction(title: String, action: String): CloudHomeActionKind {
        val text = title.replace(" ", "")
        return when {
            action.contains("songrcmd", ignoreCase = true) || text.contains("每日推荐") -> CloudHomeActionKind.Daily
            action.contains("privatefm", ignoreCase = true) || text.contains("漫游") ||
                text.contains("私人FM") -> CloudHomeActionKind.Roam
            text.contains("雷达") -> CloudHomeActionKind.Radar
            text.contains("心动") -> CloudHomeActionKind.Heart
            text.contains("相似") -> CloudHomeActionKind.Similar
            action.contains("playlistCollection", ignoreCase = true) || text.contains("歌单") -> CloudHomeActionKind.Playlists
            action.contains("ranklist", ignoreCase = true) || text.contains("排行榜") ||
                text.contains("榜单") -> CloudHomeActionKind.Charts
            else -> CloudHomeActionKind.Other
        }
    }

    private fun parseProgramTrack(program: JSONObject?, fallbackCover: String?): CloudTrack? {
        program ?: return null
        val mainSong = program.optJSONObject("mainSong") ?: return null
        val base = parseTrack(mainSong) ?: return null
        val radio = program.optJSONObject("radio")
        val dj = program.optJSONObject("dj")
        val cover = sequenceOf(
            program.optCleanString("coverUrl"),
            radio?.optCleanString("picUrl"),
            radio?.optCleanString("coverUrl"),
        ).mapNotNull { it }.firstOrNull()?.let(::secureUrl) ?: fallbackCover
        val name = program.optCleanString("name") ?: base.title
        val djName = dj?.optCleanString("nickname") ?: radio?.optCleanString("name") ?: "播客"
        val radioName = radio?.optCleanString("name").orEmpty()
        return base.copy(
            title = name,
            artists = listOf(djName),
            album = radioName,
            artwork = cover ?: base.artwork,
        )
    }

    override suspend fun songRadio(): List<CloudTrack> {
        val response = api.call("/api/v1/radio/get", mapOf("mode" to "EXPLORE", "limit" to "30"), auth.state.value.revision)
        return parseTracks(response.optJSONArray("data")).distinctBy(CloudTrack::id).take(30)
    }

    override suspend fun recentSongs(limit: Int): List<CloudTrack> {
        if (limit <= 0) return emptyList()
        val state = auth.state.value
        if (state.active == null) throw CloudException(CloudError.LoginExpired)
        val response = api.call(
            "/api/play-record/song/list",
            mapOf("limit" to limit.coerceAtMost(RECENT_SONGS_LIMIT).toString()),
            state.revision,
        )
        val rows = response.optJSONObject("data")?.optJSONArray("list")
            ?: throw CloudException(CloudError.InvalidResponse)
        return buildList {
            for (index in 0 until rows.length()) {
                val song = rows.optJSONObject(index)?.optJSONObject("data") ?: continue
                parseTrack(song)?.let(::add)
            }
        }.distinctBy(CloudTrack::id)
    }

    override suspend fun recommendedPlaylists(): List<CloudPlaylist> {
        val response = api.call(
            "/api/personalized/playlist", mapOf("limit" to "12", "total" to "true", "n" to "1000"),
            auth.state.value.revision,
        )
        val rows = response.optJSONArray("result") ?: throw CloudException(CloudError.InvalidResponse)
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optLong("id").takeIf { it > 0L } ?: return@mapNotNull null
            val title = row.optCleanString("name") ?: return@mapNotNull null
            CloudPlaylist(id, title, row.optCleanString("picUrl")?.let(::secureUrl), row.optInt("trackCount").coerceAtLeast(0), false)
        }.distinctBy(CloudPlaylist::id).take(12)
    }

    override suspend fun explorePlaylists(category: String, limit: Int): List<CloudPlaylist> {
        if (limit <= 0) throw CloudException(CloudError.InvalidInput)
        val capped = limit.coerceAtMost(EXPLORE_PLAYLIST_LIMIT)
        val revision = auth.state.value.revision
        val cat = category.trim().ifEmpty { "全部" }
        val path: String
        val params: Map<String, String>
        when (cat) {
            "推荐歌单" -> {
                path = "/api/personalized/playlist"
                params = linkedMapOf("limit" to capped.toString(), "total" to "true", "n" to "1000")
            }
            "排行榜" -> {
                path = "/api/toplist"
                params = emptyMap()
            }
            "精品歌单" -> {
                path = "/api/playlist/highquality/list"
                params = linkedMapOf(
                    "cat" to "全部",
                    "limit" to capped.toString(),
                    "lasttime" to "0",
                    "total" to "true",
                )
            }
            else -> {
                path = "/api/playlist/list"
                params = linkedMapOf(
                    "cat" to cat,
                    "order" to "hot",
                    "offset" to "0",
                    "limit" to capped.toString(),
                    "total" to "true",
                )
            }
        }
        val response = try {
            api.call(path, params, revision)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: CloudException) {
            // /api/playlist/list is risk-controlled on some networks; the high-quality
            // endpoint accepts the same category and is not gated.
            if (error.error == CloudError.StaleSession || cat in FIXED_EXPLORE_CATEGORIES) throw error
            api.call(
                "/api/playlist/highquality/list",
                linkedMapOf(
                    "cat" to cat,
                    "limit" to capped.toString(),
                    "lasttime" to "0",
                    "total" to "true",
                ),
                revision,
            )
        }
        val rows = when (cat) {
            "推荐歌单" -> response.optJSONArray("result")
            "排行榜" -> response.optJSONArray("list")
            else -> response.optJSONArray("playlists")
        } ?: throw CloudException(CloudError.InvalidResponse)
        return buildList {
            val seen = mutableSetOf<Long>()
            for (index in 0 until rows.length()) {
                val value = rows.optJSONObject(index) ?: continue
                val id = value.optLong("id", -1L)
                if (id <= 0L || !seen.add(id)) continue
                val cover = sequenceOf("coverImgUrl", "picUrl", "coverUrl")
                    .mapNotNull { value.optCleanString(it) }
                    .firstOrNull()
                    ?.let(::secureUrl)
                add(
                    CloudPlaylist(
                        id = id,
                        title = value.optCleanString("name") ?: "未命名歌单",
                        cover = cover,
                        count = value.optInt("trackCount", 0).coerceAtLeast(0),
                        liked = false,
                    ),
                )
            }
        }.take(capped)
    }

    override suspend fun search(query: String, offset: Int, limit: Int): CloudPage<CloudTrack> {
        if (offset < 0 || limit <= 0) throw CloudException(CloudError.InvalidInput)
        val keyword = query.trim()
        if (keyword.isEmpty()) return CloudPage(emptyList(), null)

        val revision = auth.state.value.revision
        // The public web search route caps a page at 20 even when a larger limit is sent.
        val pageSize = minOf(limit, SEARCH_PAGE_CAP)
        val web = try {
            webSearch(keyword, offset, pageSize, revision)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: CloudException) {
            if (error.error == CloudError.StaleSession) throw error
            null
        } catch (_: JSONException) {
            null
        }
        val page = web ?: (
            try {
                mobileSearch(keyword, offset, pageSize, revision)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: CloudException) {
                if (error.error == CloudError.StaleSession) throw error
                null
            } catch (_: JSONException) {
                null
            }
            ) ?: legacySearch(keyword, offset, pageSize, revision)

        // Artwork is resolved separately for visible rows, never on the search critical path.
        return page
    }

    override suspend fun searchArtists(query: String, offset: Int, limit: Int): CloudPage<CloudArtist> {
        if (offset < 0 || limit <= 0) throw CloudException(CloudError.InvalidInput)
        val keyword = query.trim()
        if (keyword.isEmpty()) return CloudPage(emptyList(), null)
        val pageSize = minOf(limit, SEARCH_PAGE_CAP)
        val result = cloudSearch(keyword, type = 100, offset = offset, pageSize = pageSize)
        val rows = result.optJSONArray("artists")
        val total = result.optLong("artistCount", -1L).takeIf { it >= 0L }
        if (rows == null && total != 0L) throw CloudException(CloudError.InvalidResponse)
        val artists = buildList {
            if (rows != null) {
                for (index in 0 until rows.length()) {
                    val value = rows.optJSONObject(index) ?: continue
                    val id = value.optLong("id", -1L)
                    if (id <= 0L) continue
                    val name = value.optCleanString("name") ?: continue
                    val avatar = sequenceOf("picUrl", "img1v1Url", "cover")
                        .mapNotNull { value.optCleanString(it) }
                        .firstOrNull()
                        ?.let(::secureUrl)
                    val alias = value.optJSONArray("alias")?.let { aliases ->
                        (0 until aliases.length()).mapNotNull { aliasIndex ->
                            aliases.optString(aliasIndex).trim().takeIf { it.isNotEmpty() }
                        }.joinToString(" / ")
                    }.orEmpty()
                    val description = value.optCleanString("briefDesc")
                        ?: alias.takeIf { it.isNotEmpty() }
                        ?: value.optCleanString("trans")
                        ?: ""
                    add(
                        CloudArtist(
                            id = id,
                            name = name,
                            avatar = avatar,
                            description = description,
                            songCount = value.optInt("musicSize", value.optInt("songSize", 0)).coerceAtLeast(0),
                        ),
                    )
                }
            }
        }.distinctBy(CloudArtist::id)
        val hasMore = artists.isNotEmpty() && (
            total?.let { offset.toLong() + pageSize < it } ?: (artists.size >= pageSize)
            )
        return CloudPage(artists, if (hasMore) nextOffset(offset, pageSize) else null)
    }

    override suspend fun searchPlaylists(query: String, offset: Int, limit: Int): CloudPage<CloudPlaylist> {
        if (offset < 0 || limit <= 0) throw CloudException(CloudError.InvalidInput)
        val keyword = query.trim()
        if (keyword.isEmpty()) return CloudPage(emptyList(), null)
        val pageSize = minOf(limit, SEARCH_PAGE_CAP)
        val result = cloudSearch(keyword, type = 1000, offset = offset, pageSize = pageSize)
        val rows = result.optJSONArray("playlists")
        val total = result.optLong("playlistCount", -1L).takeIf { it >= 0L }
        if (rows == null && total != 0L) throw CloudException(CloudError.InvalidResponse)
        val playlists = parsePlaylistSummaries(rows).take(pageSize)
        val hasMore = playlists.isNotEmpty() && (
            total?.let { offset.toLong() + pageSize < it } ?: (playlists.size >= pageSize)
            )
        return CloudPage(playlists, if (hasMore) nextOffset(offset, pageSize) else null)
    }

    override suspend fun searchMvs(query: String, offset: Int, limit: Int): CloudPage<CloudMv> {
        if (offset < 0 || limit <= 0) throw CloudException(CloudError.InvalidInput)
        val keyword = query.trim()
        if (keyword.isEmpty()) return CloudPage(emptyList(), null)
        val pageSize = minOf(limit, SEARCH_PAGE_CAP)
        val result = cloudSearch(keyword, type = 1004, offset = offset, pageSize = pageSize)
        val rows = result.optJSONArray("mvs")
        val total = result.optLong("mvCount", -1L).takeIf { it >= 0L }
        if (rows == null && total != 0L) throw CloudException(CloudError.InvalidResponse)
        val mvs = buildList {
            if (rows != null) {
                for (index in 0 until rows.length()) {
                    val value = rows.optJSONObject(index) ?: continue
                    val id = value.optLong("id", -1L)
                    if (id <= 0L) continue
                    val title = value.optCleanString("name") ?: continue
                    val cover = sequenceOf("cover", "coverUrl", "imgurl")
                        .mapNotNull { value.optCleanString(it) }
                        .firstOrNull()
                        ?.let(::secureUrl)
                    add(
                        CloudMv(
                            id = id,
                            title = title,
                            cover = cover,
                            artistName = value.optCleanString("artistName").orEmpty(),
                            durationMs = value.optLong("duration", 0L).coerceAtLeast(0L),
                        ),
                    )
                }
            }
        }.distinctBy(CloudMv::id).take(pageSize)
        val hasMore = mvs.isNotEmpty() && (
            total?.let { offset.toLong() + pageSize < it } ?: (mvs.size >= pageSize)
            )
        return CloudPage(mvs, if (hasMore) nextOffset(offset, pageSize) else null)
    }

    override suspend fun similarSongs(songId: Long, limit: Int): List<CloudTrack> {
        if (songId <= 0L || limit <= 0) throw CloudException(CloudError.InvalidInput)
        val capped = limit.coerceAtMost(SIMILAR_SONG_LIMIT)
        val revision = auth.state.value.revision
        val params = linkedMapOf(
            "songid" to songId.toString(),
            "limit" to capped.toString(),
            "offset" to "0",
        )
        val response = try {
            api.call("/api/v1/discovery/simiSong", params, revision)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: CloudException) {
            if (error.error == CloudError.StaleSession) throw error
            api.call("/api/discovery/simiSong", params, revision)
        }
        val rows = response.optJSONArray("songs") ?: throw CloudException(CloudError.InvalidResponse)
        return parseTracks(rows).distinctBy(CloudTrack::id).take(capped)
    }

    override suspend fun intelligenceSongs(seedSongId: Long, playlistId: Long): List<CloudTrack> {
        if (seedSongId <= 0L || playlistId <= 0L) throw CloudException(CloudError.InvalidInput)
        val state = auth.state.value
        if (state.active == null) throw CloudException(CloudError.LoginExpired)
        val response = api.call(
            "/api/playmode/intelligence/list",
            linkedMapOf(
                "songId" to seedSongId.toString(),
                "type" to "fromPlayOne",
                "playlistId" to playlistId.toString(),
                "startMusicId" to seedSongId.toString(),
                "count" to "1",
            ),
            state.revision,
        )
        val data = response.optJSONArray("data") ?: throw CloudException(CloudError.InvalidResponse)
        val ids = buildList {
            for (index in 0 until data.length()) {
                data.optJSONObject(index)?.optLong("id", -1L)?.takeIf { it > 0L }?.let(::add)
            }
        }.distinct()
        if (ids.isEmpty()) return emptyList()
        val byId = songDetails(ids, state.revision).associateBy(CloudTrack::id)
        return ids.mapNotNull(byId::get)
    }

    override suspend fun newSongs(limit: Int): List<CloudTrack> {
        if (limit <= 0) throw CloudException(CloudError.InvalidInput)
        val capped = limit.coerceAtMost(HOME_SONG_LIMIT)
        val revision = auth.state.value.revision
        val response = try {
            api.call(
                "/api/personalized/newsong",
                linkedMapOf(
                    "type" to "recommend",
                    "limit" to capped.toString(),
                    "areaId" to "7",
                ),
                revision,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: CloudException) {
            if (error.error == CloudError.StaleSession) throw error
            api.call(
                "/api/v1/discovery/new/songs",
                linkedMapOf("areaId" to "7", "total" to "true"),
                revision,
            )
        }
        val rows = response.optJSONArray("result") ?: response.optJSONArray("data")
            ?: throw CloudException(CloudError.InvalidResponse)
        return buildList {
            for (index in 0 until rows.length()) {
                val item = rows.optJSONObject(index) ?: continue
                parseTrack(item.optJSONObject("song") ?: item)?.let(::add)
            }
        }.distinctBy(CloudTrack::id).take(capped)
    }

    override suspend fun podcasts(limit: Int): List<CloudTrack> {
        if (limit <= 0) throw CloudException(CloudError.InvalidInput)
        val capped = limit.coerceAtMost(HOME_SONG_LIMIT)
        val response = api.call(
            "/api/program/recommend/v1",
            linkedMapOf("limit" to capped.toString(), "offset" to "0"),
            auth.state.value.revision,
        )
        val rows = response.optJSONArray("programs") ?: throw CloudException(CloudError.InvalidResponse)
        return buildList {
            for (index in 0 until rows.length()) {
                val program = rows.optJSONObject(index) ?: continue
                val radio = program.optJSONObject("radio") ?: continue
                val radioId = radio.optLong("id", -1L)
                if (radioId <= 0L) continue
                val programName = program.optCleanString("name")
                    ?: radio.optCleanString("name")
                    ?: "播客节目"
                val cover = sequenceOf("coverUrl", "cover")
                    .mapNotNull { program.optCleanString(it) }
                    .firstOrNull()
                    ?: sequenceOf("picUrl", "coverUrl")
                        .mapNotNull { radio.optCleanString(it) }
                        .firstOrNull()
                val safeCover = cover?.let(::secureUrl)
                val djName = program.optJSONObject("dj")?.optCleanString("nickname")
                    ?: radio.optCleanString("name")
                val mainSong = parseTrack(program.optJSONObject("mainSong")) ?: continue
                val podcast = mainSong.copy(
                    title = programName,
                    artists = listOf(djName ?: "播客"),
                    album = radio.optCleanString("name").orEmpty(),
                    artwork = safeCover ?: mainSong.artwork,
                )
                safeCover?.let { artwork.remember(podcast.id, it) }
                add(podcast)
            }
        }.distinctBy(CloudTrack::id).take(capped)
    }

    private suspend fun cloudSearch(
        keyword: String,
        type: Int,
        offset: Int,
        pageSize: Int,
    ): JSONObject {
        val revision = auth.state.value.revision
        val modern = try {
            val response = api.call(
                "/api/cloudsearch/pc",
                linkedMapOf(
                    "s" to keyword,
                    "type" to type.toString(),
                    "limit" to pageSize.toString(),
                    "offset" to offset.toString(),
                    "total" to "true",
                ),
                revision,
            )
            if (response.optInt("code", 200) != 200) throw CloudException(CloudError.InvalidResponse)
            response.optJSONObject("result") ?: throw CloudException(CloudError.InvalidResponse)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: CloudException) {
            if (error.error == CloudError.StaleSession) throw error
            null
        } catch (_: JSONException) {
            null
        }
        if (modern != null) return modern
        // /api/v1/search/get is the legacy route. It is not risk-controlled and still
        // returns songs (1), artists (100), playlists (1000) and MVs (1004).
        val legacy = api.call(
            "/api/v1/search/get",
            linkedMapOf(
                "s" to keyword,
                "type" to type.toString(),
                "limit" to pageSize.toString(),
                "offset" to offset.toString(),
            ),
            revision,
        )
        if (legacy.optInt("code", 200) != 200) throw CloudException(CloudError.InvalidResponse)
        return legacy.optJSONObject("result") ?: throw CloudException(CloudError.InvalidResponse)
    }

    private fun parsePlaylistSummaries(rows: JSONArray?): List<CloudPlaylist> {
        if (rows == null) return emptyList()
        val result = buildList {
            val seen = mutableSetOf<Long>()
            for (index in 0 until rows.length()) {
                val value = rows.optJSONObject(index) ?: continue
                val id = value.optLong("id", -1L)
                if (id <= 0L || !seen.add(id)) continue
                val cover = sequenceOf("coverImgUrl", "picUrl", "coverUrl")
                    .mapNotNull { value.optCleanString(it) }
                    .firstOrNull()
                    ?.let(::secureUrl)
                add(
                    CloudPlaylist(
                        id = id,
                        title = value.optCleanString("name") ?: "未命名歌单",
                        cover = cover,
                        count = value.optInt("trackCount", 0).coerceAtLeast(0),
                        liked = false,
                    ),
                )
            }
        }
        return result
    }

    override suspend fun playlists(offset: Int, limit: Int): CloudPage<CloudPlaylist> {
        if (offset < 0 || limit <= 0) throw CloudException(CloudError.InvalidInput)
        val state = auth.state.value
        val account = state.active ?: throw CloudException(CloudError.LoginExpired)
        val response = api.call(
            "/api/user/playlist",
            linkedMapOf(
                "uid" to account.id.toString(),
                "limit" to limit.toString(),
                "offset" to offset.toString(),
                "includeVideo" to "true",
            ),
            state.revision,
        )
        val rows = response.optJSONArray("playlist") ?: throw CloudException(CloudError.InvalidResponse)
        val items = buildList {
            val seen = mutableSetOf<Long>()
            for (index in 0 until rows.length()) {
                val value = rows.optJSONObject(index) ?: continue
                val id = value.optLong("id", -1L)
                if (id <= 0L || !seen.add(id)) continue
                val cover = sequenceOf("coverImgUrl", "picUrl", "coverUrl")
                    .mapNotNull { value.optCleanString(it) }
                    .firstOrNull()
                    ?.let(::secureUrl)
                val liked = value.optInt("specialType", -1) == 5
                add(
                    CloudPlaylist(
                        id = id,
                        title = value.optCleanString("name") ?: "未命名歌单",
                        cover = cover,
                        count = value.optInt("trackCount", 0).coerceAtLeast(0),
                        liked = liked,
                    ),
                )
            }
        }
        val hasMore = when {
            response.has("more") -> response.optBoolean("more", false)
            response.has("hasMore") -> response.optBoolean("hasMore", false)
            else -> rows.length() >= limit
        } && items.isNotEmpty()
        val next = if (hasMore) nextOffset(offset, rows.length().coerceAtLeast(1)) else null
        return CloudPage(items, next)
    }

    override suspend fun playlist(id: Long, offset: Int, limit: Int): CloudPage<CloudTrack> {
        if (id <= 0L || offset < 0 || limit <= 0) throw CloudException(CloudError.InvalidInput)
        val revision = auth.state.value.revision
        val response = try {
            api.call(
                "/api/v6/playlist/detail",
                linkedMapOf(
                    "id" to id.toString(),
                    "n" to "1000",
                    "s" to "8",
                ),
                revision,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: CloudException) {
            if (error.error == CloudError.StaleSession) throw error
            // Legacy route: returns the full track objects under "result" and is not risk-controlled.
            api.call("/api/playlist/detail", linkedMapOf("id" to id.toString()), revision)
        }
        val playlist = response.optJSONObject("playlist") ?: response.optJSONObject("result")
            ?: throw CloudException(CloudError.InvalidResponse)
        val embeddedRows = playlist.optJSONArray("tracks")
        val embedded = LinkedHashMap<Long, CloudTrack>()
        if (embeddedRows != null) {
            for (index in 0 until embeddedRows.length()) {
                parseTrack(embeddedRows.optJSONObject(index))?.let { embedded[it.id] = it }
            }
        }
        val trackIds = playlist.optJSONArray("trackIds")
        val desiredIds = buildList {
            if (trackIds != null) {
                for (index in 0 until trackIds.length()) {
                    trackIdOf(trackIds.opt(index))?.let(::add)
                }
            }
            if (isEmpty() && embeddedRows != null) {
                for (index in 0 until embeddedRows.length()) {
                    val value = embeddedRows.optJSONObject(index) ?: continue
                    val trackId = value.optLong("id", -1L)
                    if (trackId > 0L) add(trackId)
                }
            }
        }
        if (offset >= desiredIds.size) return CloudPage(emptyList(), null)

        val end = minOf(desiredIds.size.toLong(), offset.toLong() + limit.toLong()).toInt()
        val pageIds = desiredIds.subList(offset, end)
        val missing = pageIds.asSequence().filterNot(embedded::containsKey).distinct().toList()
        val fetched = if (missing.isEmpty()) emptyList() else songDetails(missing, revision)
        val byId = LinkedHashMap(embedded)
        fetched.forEach { byId[it.id] = it }
        val tracks = pageIds.mapNotNull(byId::get)
        val next = if (end < desiredIds.size) end else null
        return CloudPage(tracks, next)
    }

    override suspend fun refreshLikes() {
        val state = auth.state.value
        val key = state.active?.let { AccountKey(it.id, state.revision) }
        if (key == null) {
            likesStateMutex.withLock {
                if (currentKey() == null) {
                    _likedIds.value = emptySet()
                    loadedKey = null
                }
            }
            return
        }
        loadLikes(key, force = true)
    }

    override suspend fun vipInfoLabel(): String? {
        val state = auth.state.value
        val active = state.active ?: return null
        val reply = runCatching {
            api.call(
                "/api/music-vip-membership/client/vip/info",
                linkedMapOf("userId" to active.id.toString()),
                state.revision,
            )
        }.getOrNull() ?: return null
        val data = reply.optJSONObject("data") ?: return null
        val now = data.optLong("now", System.currentTimeMillis())
        fun active(item: org.json.JSONObject?): Boolean =
            item != null && (item.optBoolean("rights", false) || item.optLong("expireTime", 0L) > now)
        val label = when {
            active(data.optJSONObject("redplus")) -> "黑胶SVIP"
            active(data.optJSONObject("associator")) -> "黑胶VIP"
            active(data.optJSONObject("musicPackage")) -> "音乐包"
            else -> null
        }
        return label
    }

    override suspend fun setLiked(trackId: Long, liked: Boolean, revision: Long) {
        if (trackId <= 0L) throw CloudException(CloudError.InvalidInput)
        val before = auth.state.value
        val account = before.active ?: throw CloudException(CloudError.LoginExpired)
        if (before.revision != revision) throw CloudException(CloudError.StaleSession)

        likesOpMutex.withLock {
            val current = auth.state.value
            val active = current.active ?: throw CloudException(CloudError.LoginExpired)
            if (active.id != account.id || current.revision != revision) {
                throw CloudException(CloudError.StaleSession)
            }
            api.call(
                "/api/song/like",
                linkedMapOf(
                    "trackId" to trackId.toString(),
                    "like" to if (liked) "true" else "false",
                    "time" to "3",
                    "checkToken" to "",
                ),
                revision,
            )
            val after = auth.state.value
            val afterActive = after.active ?: throw CloudException(CloudError.LoginExpired)
            if (afterActive.id != active.id || after.revision != revision) {
                throw CloudException(CloudError.StaleSession)
            }
            likesStateMutex.withLock {
                val now = auth.state.value
                val nowActive = now.active ?: throw CloudException(CloudError.LoginExpired)
                if (nowActive.id != active.id || now.revision != revision) {
                    throw CloudException(CloudError.StaleSession)
                }
                _likedIds.value = if (liked) {
                    _likedIds.value + trackId
                } else {
                    _likedIds.value - trackId
                }
            }
        }
    }

    private suspend fun loadLikes(key: AccountKey, force: Boolean) {
        likesOpMutex.withLock {
            if (currentKey() != key) throw CloudException(CloudError.StaleSession)
            if (!force) {
                val alreadyLoaded = likesStateMutex.withLock { loadedKey == key }
                if (alreadyLoaded) return
            }
            val ids = fetchLikedIds(key)
            likesStateMutex.withLock {
                if (currentKey() != key) throw CloudException(CloudError.StaleSession)
                _likedIds.value = ids
                _likesRevision.value = key.revision
                loadedKey = key
            }
        }
    }

    private suspend fun fetchLikedIds(key: AccountKey): Set<Long> {
        val ids = LinkedHashSet<Long>()
        var checkPoint: String? = null
        var page = 0
        while (true) {
            val params = linkedMapOf("uid" to key.accountId.toString())
            checkPoint?.let { params["checkPoint"] = it }
            val response = api.call("/api/song/like/get", params, key.revision)
            val values = response.optJSONArray("ids")
                ?: response.optJSONObject("data")?.optJSONArray("ids")
                ?: throw CloudException(CloudError.InvalidResponse)
            for (index in 0 until values.length()) {
                val id = when (val raw = values.opt(index)) {
                    is Number -> raw.toLong()
                    is String -> raw.toLongOrNull()
                    else -> null
                }
                if (id != null && id > 0L) ids.add(id)
            }
            page++
            val hasMore = response.optInt("hasMore", -1) == 1 || response.optBoolean("hasMore", false)
            val next = response.optString("checkPoint").takeIf(String::isNotBlank)
            if (!hasMore || next == null || next == checkPoint || page >= LIKED_IDS_MAX_PAGES) break
            checkPoint = next
        }
        return ids
    }

    private suspend fun webSearch(
        keyword: String,
        offset: Int,
        pageSize: Int,
        revision: Long,
    ): CloudPage<CloudTrack> {
        val response = api.call(
            "/api/search/get/web",
            linkedMapOf(
                "s" to keyword,
                "type" to "1",
                "limit" to pageSize.toString(),
                "offset" to offset.toString(),
            ),
            revision,
        )
        if (response.optInt("code", 200) != 200) throw CloudException(CloudError.InvalidResponse)
        val result = response.optJSONObject("result") ?: throw CloudException(CloudError.InvalidResponse)
        val total = result.optLong("songCount", -1L).takeIf { it >= 0L }
        val rows = result.optJSONArray("songs")
        if (rows == null && total != 0L) throw CloudException(CloudError.InvalidResponse)
        val tracks = parseTracks(rows).distinctBy(CloudTrack::id)
        if (tracks.isEmpty() && (rows?.length() ?: 0) > 0) {
            throw CloudException(CloudError.InvalidResponse)
        }
        val end = offset.toLong() + pageSize
        val hasMore = tracks.isNotEmpty() && (
            total?.let { end < it } ?: (tracks.size >= pageSize)
            )
        val next = if (hasMore) nextOffset(offset, pageSize) else null
        return CloudPage(tracks, next)
    }

    private suspend fun legacySearch(
        keyword: String,
        offset: Int,
        pageSize: Int,
        revision: Long,
    ): CloudPage<CloudTrack> {
        val response = api.call(
            "/api/v1/search/get",
            linkedMapOf(
                "s" to keyword,
                "type" to "1",
                "limit" to pageSize.toString(),
                "offset" to offset.toString(),
            ),
            revision,
        )
        if (response.optInt("code", 200) != 200) throw CloudException(CloudError.InvalidResponse)
        val result = response.optJSONObject("result") ?: throw CloudException(CloudError.InvalidResponse)
        val total = result.optLong("songCount", -1L).takeIf { it >= 0L }
        val rows = result.optJSONArray("songs")
        if (rows == null && total != 0L) throw CloudException(CloudError.InvalidResponse)
        val tracks = parseTracks(rows).distinctBy(CloudTrack::id)
        val end = offset.toLong() + pageSize
        val hasMore = tracks.isNotEmpty() && (
            total?.let { end < it } ?: result.optBoolean("hasMore", tracks.size >= pageSize)
            )
        val next = if (hasMore) nextOffset(offset, pageSize) else null
        return CloudPage(tracks, next)
    }

    private suspend fun mobileSearch(
        keyword: String,
        offset: Int,
        pageSize: Int,
        revision: Long,
    ): CloudPage<CloudTrack> {
        val response = api.call(
            "/api/search/song/list/page",
            linkedMapOf(
                "keyword" to keyword,
                "needCorrect" to "1",
                "channel" to "typing",
                "limit" to pageSize.toString(),
                "offset" to offset.toString(),
                "scene" to "normal",
                "total" to if (offset == 0) "true" else "false",
            ),
            revision,
        )
        if (response.optInt("code", 200) != 200) throw CloudException(CloudError.InvalidResponse)
        val data = response.optJSONObject("data") ?: throw CloudException(CloudError.InvalidResponse)
        val resources = data.optJSONArray("resources") ?: JSONArray()
        val tracks = buildList {
            for (index in 0 until resources.length()) {
                val simple = resources.optJSONObject(index)
                    ?.optJSONObject("baseInfo")
                    ?.optJSONObject("simpleSongData") ?: continue
                parseTrack(simple)?.let(::add)
            }
        }.distinctBy(CloudTrack::id)
        val total = data.optLong("totalCount", -1L).takeIf { it >= 0L }
        val hasMoreByCount = total?.let { offset.toLong() + pageSize < it }
            ?: (resources.length() >= pageSize)
        val hasMore = resources.length() > 0 && data.optBoolean("hasMore", hasMoreByCount)
        val next = if (hasMore) nextOffset(offset, pageSize) else null
        return CloudPage(tracks, next)
    }

    private suspend fun songDetails(ids: List<Long>, revision: Long): List<CloudTrack> {
        if (ids.isEmpty()) return emptyList()
        if (ids.size > SONG_DETAIL_PAGE_SIZE) {
            return ids.chunked(SONG_DETAIL_PAGE_SIZE).flatMap { songDetails(it, revision) }
        }
        val descriptors = JSONArray().apply {
            ids.forEach { put(JSONObject().put("id", it)) }
        }
        val songs = try {
            val response = api.call(
                "/api/v3/song/detail",
                linkedMapOf("c" to descriptors.toString()),
                revision,
            )
            response.optJSONArray("songs") ?: JSONArray()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: CloudException) {
            if (error.error == CloudError.StaleSession) throw error
            legacySongDetails(ids, revision)
        } catch (_: JSONException) {
            legacySongDetails(ids, revision)
        }
        if (isTruncatedSongDetailResponse(requested = ids.size, returned = songs.length())) {
            val midpoint = ids.size / 2
            return songDetails(ids.take(midpoint), revision) +
                songDetails(ids.drop(midpoint), revision)
        }
        return buildList {
            for (index in 0 until songs.length()) {
                parseTrack(songs.optJSONObject(index))?.let(::add)
            }
        }
    }

    private suspend fun legacySongDetails(ids: List<Long>, revision: Long): JSONArray {
        val response = api.call(
            "/api/song/detail",
            linkedMapOf(
                "id" to ids.first().toString(),
                "ids" to JSONArray(ids).toString(),
            ),
            revision,
        )
        return response.optJSONArray("songs") ?: JSONArray()
    }

    private fun parseTracks(values: JSONArray?): List<CloudTrack> {
        if (values == null) return emptyList()
        return buildList {
            for (index in 0 until values.length()) {
                parseTrack(values.optJSONObject(index))?.let(::add)
            }
        }
    }

    private fun parseTrack(value: JSONObject?): CloudTrack? {
        value ?: return null
        val id = value.optLong("id", -1L)
        if (id <= 0L) return null

        val artistsJson = value.optJSONArray("ar") ?: value.optJSONArray("artists") ?: JSONArray()
        val artists = mutableListOf<String>()
        val artistIds = mutableListOf<Long>()
        for (index in 0 until artistsJson.length()) {
            val artist = artistsJson.optJSONObject(index) ?: continue
            artist.optCleanString("name")?.let(artists::add)
            artist.optLong("id", -1L).takeIf { it > 0L }?.let(artistIds::add)
        }

        val album = value.optJSONObject("al") ?: value.optJSONObject("album")
        val duration = value.optLong("dt", value.optLong("duration", 0L)).coerceAtLeast(0L)
        return CloudTrack(
            id = id,
            title = value.optCleanString("name") ?: "未知歌曲",
            artists = artists.ifEmpty { listOf("未知歌手") },
            album = album?.optCleanString("name").orEmpty(),
            durationMs = duration,
            artwork = artworkFromAlbum(album)?.also { artwork.remember(id, it) },
            albumId = album?.optLong("id", -1L)?.takeIf { it > 0L },
            artistIds = artistIds,
        )
    }

    private fun artworkFromAlbum(album: JSONObject?): String? {
        album ?: return null
        return sequenceOf("picUrl", "blurPicUrl")
            .mapNotNull { album.optCleanString(it) }
            .firstOrNull()
            ?.let(::secureUrl)
    }

    private fun currentKey(): AccountKey? {
        val state: CloudAccountState = auth.state.value
        return state.active?.let { AccountKey(it.id, state.revision) }
    }

    private fun trackIdOf(value: Any?): Long? = when (value) {
        is JSONObject -> value.optLong("id", -1L).takeIf { it > 0L }
        is Number -> value.toLong().takeIf { it > 0L }
        is String -> value.toLongOrNull()?.takeIf { it > 0L }
        else -> null
    }

    private data class AccountKey(val accountId: Long, val revision: Long)

    private companion object {
        const val SEARCH_PAGE_CAP = 20
        const val ARTIST_SONGS_PAGE_CAP = 100
        const val ARTIST_ALBUMS_PAGE_CAP = 50
        const val RECENT_SONGS_LIMIT = 200
        const val EXPLORE_PLAYLIST_LIMIT = 100
        const val STYLE_SONG_PAGE_CAP = 100
        const val SIMILAR_SONG_LIMIT = 50
        const val HOME_SONG_LIMIT = 30
        const val GUEST_NEW_SONG_LIMIT = 30
        const val DAILY_RECOMMEND_LIMIT = 100
        const val SONG_DETAIL_PAGE_SIZE = 100
        const val SONG_DETAIL_RESPONSE_CAP = 100
        const val LIKED_IDS_MAX_PAGES = 200
        val FIXED_EXPLORE_CATEGORIES = setOf("推荐歌单", "排行榜", "精品歌单")

        fun isTruncatedSongDetailResponse(
            requested: Int,
            returned: Int,
            cap: Int = SONG_DETAIL_RESPONSE_CAP,
        ): Boolean = requested > 1 && returned >= cap && returned < requested

        fun nextOffset(offset: Int, step: Int): Int? {
            val next = offset.toLong() + step.toLong()
            return if (next >= 0L && next <= Int.MAX_VALUE) next.toInt() else null
        }
    }
}

private fun JSONObject.optCleanString(key: String): String? =
    if (!has(key) || isNull(key)) {
        null
    } else {
        optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }
    }

private fun secureUrl(url: String): String {
    val value = url.trim()
    return if (value.startsWith("http://", ignoreCase = true)) {
        "https://${value.substringAfter("://")}"
    } else {
        value
    }
}
