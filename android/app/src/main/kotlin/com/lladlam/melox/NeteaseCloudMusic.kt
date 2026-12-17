package com.lladlam.melox

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.lladlam.melox.core.account.NeteaseSessionStore
import com.lladlam.melox.core.audio.MusicQualityRuntime
import com.lladlam.melox.core.library.NeteaseLibraryClient
import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.provider.PlaybackAccountStore
import com.lladlam.melox.core.network.MeloXHttpClient
import com.lladlam.melox.core.network.NeteaseFavoriteSync
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.lladlam.melox.core.network.NeteaseSearchClient
import com.lladlam.melox.playback.*
import com.lladlam.melox.ui.miuix.CloudAccounts
import com.melox.player.CloudAccount
import com.melox.player.CloudMusic
import com.melox.player.SongPage
import com.melox.player.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

@OptIn(UnstableApi::class)
internal class NeteaseCloudMusic(private val app: Context) : CloudMusic {
    private val cookie = { NeteaseSessionStore.readCookie(app) }
    private val search = NeteaseSearchClient(cookieProvider = cookie)
    private val library = NeteaseLibraryClient(cookie)
    private val resolver by lazy {
        ProviderPlaybackRuntime.initialize(app)
        NeteasePlaybackResolver(
            cookieProvider = { PlaybackAccountStore.neteaseCookie(app) },
            crossProviderFallback = CrossProviderPlaybackFallbackResolver(
                enabledProvider = { CrossProviderPlaybackPreferences.enabled(app) },
                registryProvider = ProviderPlaybackRuntime::registryOrNull,
                cacheIdentityProvider = { ProviderPlaybackRuntime.authKey(MusicSource.KugouLite) },
            ),
            thirdPartySourcesEnabled = { false },
        )
    }

    override fun dataSource(context: Context): DataSource.Factory {
        val http = OkHttpDataSource.Factory(MeloXHttpClient.shared)
            .setDefaultRequestProperties(mapOf("Referer" to "https://music.163.com/"))
        return ResolvingDataSource.Factory(DefaultDataSource.Factory(context, http)) { spec ->
            val uri = spec.uri
            if (uri.scheme != "melox" || uri.host != "song") spec else {
                val id = uri.lastPathSegment?.toLongOrNull() ?: throw java.io.IOException("歌曲编号无效")
                val target = NeteasePlaybackResolver.uriForSong(id, MusicQualityRuntime.selected,
                    uri.getQueryParameter("title"), uri.getQueryParameter("artist"), uri.getQueryParameter("durationMs")?.toLongOrNull())
                resolver.resolveDataSpec(spec.withUri(target))
            }
        }
    }

    private fun SearchSong.track(): MusicTrack {
        val uri = Uri.Builder().scheme("melox").authority("song").appendPath(id.toString())
            .appendQueryParameter("title", name).appendQueryParameter("artist", artists)
            .appendQueryParameter("durationMs", durationMs.toString()).apply {
                artworkUrl?.let { appendQueryParameter("cover", it) }
            }.build()
        return MusicTrack(id = -id, title = name, artist = artists, album = album,
            durationMs = durationMs, dateAddedEpochSeconds = 0L, dateModifiedEpochSeconds = 0L,
            fileName = null, fileSizeBytes = 0L, contentUri = uri.toString(), titleSectionKey = "#", titleSortKey = name)
    }

    override val sessionRevision = NeteaseSessionStore.sessionRevision
    private val favoriteLock = Mutex()
    private var favoriteCache: Pair<Long, Set<Long>>? = null

    override suspend fun favorites(): Set<Long>? = favoriteLock.withLock {
        val revision = sessionRevision.value
        favoriteCache?.takeIf { it.first == revision }?.let { return@withLock it.second }
        val user = account() ?: return@withLock null
        val ids = withContext(Dispatchers.IO) { library.likedSongIdsBlocking(user.id).toSet() }
        check(revision == sessionRevision.value)
        favoriteCache = revision to ids
        ids
    }

    override suspend fun setFavorite(songId: Long, liked: Boolean, revision: Long) = favoriteLock.withLock {
        val requestedCookie = cookie()
        check(revision == sessionRevision.value)
        NeteaseFavoriteSync.submitAndWait(app, songId, liked, requestedCookie).getOrThrow()
        check(revision == sessionRevision.value)
        val ids = favoriteCache?.takeIf { it.first == revision }?.second
        if (ids != null) favoriteCache = revision to (if (liked) ids + songId else ids - songId)
    }

    override suspend fun account(): CloudAccount? {
        if (cookie().isBlank()) return null
        val profile = search.accountProfile()
        return CloudAccount(profile.userId, profile.nickname)
    }

    override suspend fun recommendations(account: CloudAccount?): List<MusicTrack> {
        val songs = if (account != null) library.dailyRecommendedSongs() else library.topSongs("华语", 30)
        return songs.distinctBy { it.id }.map { it.track() }
    }

    override suspend fun playlists(account: CloudAccount) = withContext(Dispatchers.IO) {
        library.userPlaylistsBlocking(account.id).distinctBy { it.id }.map {
            LocalPlaylist("netease:${it.id}", it.name, 0, 0, cloudCount = it.trackCount,
                cloudCover = it.coverUrl?.let { url -> Uri.Builder().scheme("melox").authority("song")
                    .appendPath("cover").appendQueryParameter("cover", url).toString() })
        }
    }

    override suspend fun playlist(id: Long) = library.playlistDetail(id).songs.map { it.track() }

    override suspend fun search(query: String, page: Int): SongPage {
        val result = search.searchSongPage(query, page, 20)
        return SongPage(result.items.map { it.track() }, result.hasMore) {
            search.ensureArtwork(result.items, authenticated = false).map { it.track() }
        }
    }

    override fun artwork(uri: String): ByteArray? {
        val url = Uri.parse(uri).getQueryParameter("cover")?.toHttpUrlOrNull() ?: return null
        if (!url.host.endsWith(".music.126.net") && !url.host.endsWith(".music.163.com")) return null
        val request = Request.Builder().url(url.newBuilder().scheme("https").setQueryParameter("param", "900y900").build()).build()
        return try {
            MeloXHttpClient.shared.newCall(request).execute().use { response ->
                val source = response.body.source()
                if (!response.isSuccessful || source.request(6L * 1024 * 1024 + 1)) null else source.readByteArray()
            }
        } catch (_: java.io.IOException) { null }
    }

    override suspend fun lyrics(uri: String): LyricsDocument? {
        val id = Uri.parse(uri).lastPathSegment?.toLongOrNull() ?: return null
        val lines = try { search.lyrics(id).lines } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { return null }
        if (lines.isEmpty()) return null
        return LyricsDocument(lines.mapIndexed { index, line ->
            val end = line.durationMs?.let { line.timeMs + it } ?: lines.getOrNull(index + 1)?.timeMs ?: (line.timeMs + 5000)
            LyricLine(agent = "v1", startTimeMs = line.timeMs, endTimeMs = maxOf(end, line.timeMs + 1),
                text = line.text, translation = line.translation,
                translations = listOfNotNull(line.translation?.let { LyricAuxiliaryText(it) }),
                romanizations = listOfNotNull(line.romanization?.let { LyricAuxiliaryText(it) }),
                words = line.syllables.map { LyricWord(it.startTimeMs, it.endTimeMs, it.text.trimEnd(), it.text.endsWith(' ')) })
        }, LyricsFormat.LRC, LyricsSource.SIDECAR)
    }

    @Composable override fun AccountPreferences() { CloudAccounts() }
}
