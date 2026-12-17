package com.melox.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melox.player.cloudMusic
import com.melox.player.model.LocalPlaylist
import com.melox.player.model.MusicTrack
import com.melox.player.model.PlaylistTrackEntry
import com.melox.player.ui.screen.home.HomeRecommendations
import kotlinx.coroutines.*
import top.yukonga.miuix.kmp.basic.Text

internal class OnlineLibrary {
    var playlists by mutableStateOf(emptyList<LocalPlaylist>())
    var daily by mutableStateOf<HomeRecommendations?>(null)
    var loading by mutableStateOf(true)
    var failed by mutableStateOf(false)
    var revision by mutableIntStateOf(0)
}

@Composable
internal fun rememberOnlineLibrary(): OnlineLibrary {
    val cloud = LocalContext.current.cloudMusic
    val session by cloud.sessionRevision.collectAsStateWithLifecycle()
    val online = remember(cloud, session) { OnlineLibrary() }
    LaunchedEffect(online, online.revision) {
        online.failed = false
        online.loading = true
        try {
            val account = cloud.account()
            supervisorScope {
                launch {
                    try {
                        val tracks = cloud.recommendations(account)
                        if (tracks.isNotEmpty()) online.daily = HomeRecommendations(tracks, tracks.mapTo(hashSetOf()) { it.id })
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { online.failed = true }
                }
                if (account != null) launch {
                    try { online.playlists = cloud.playlists(account) }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { online.failed = true }
                }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) {
            online.playlists = emptyList()
            online.daily = null
            online.failed = true
        } finally { online.loading = false }
    }
    return online
}

internal class OnlineSearch {
    var tracks by mutableStateOf(emptyList<MusicTrack>())
    var page by mutableIntStateOf(1)
    var loading by mutableStateOf(true)
    var more by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var retry by mutableIntStateOf(0)

    @Composable fun Footer() {
        val title = when {
            loading -> "正在搜索网易云音乐…"
            failed -> "搜索失败，点击重试"
            tracks.isEmpty() -> "网易云未找到匹配歌曲"
            more -> "加载更多"
            else -> return
        }
        Text(title, modifier = Modifier.fillMaxWidth().clickable(enabled = !loading && (more || failed)) {
            if (loading) return@clickable
            loading = true
            if (failed) retry++ else page++
        }.padding(20.dp))
    }
}

@Composable
internal fun rememberOnlineSearch(query: String): OnlineSearch {
    val cloud = LocalContext.current.cloudMusic
    val session by cloud.sessionRevision.collectAsStateWithLifecycle()
    val results = remember(query, session) { OnlineSearch() }
    val artworkScope = rememberCoroutineScope()
    LaunchedEffect(results, results.page, results.retry) {
        if (query.isBlank()) return@LaunchedEffect
        results.loading = true
        results.failed = false
        try {
            if (results.page == 1) delay(350)
            val response = cloud.search(query, results.page)
            ensureActive()
            val combined = (results.tracks + response.songs).distinctBy { it.id }
            results.more = response.hasMore && combined.size > results.tracks.size
            results.tracks = combined
            response.withArtwork?.let { enrich ->
                artworkScope.launch {
                    try {
                        val covers = enrich().associateBy { it.id }
                        ensureActive()
                        results.tracks = results.tracks.map { covers[it.id] ?: it }
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { /* Search remains usable without artwork. */ }
                }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { results.failed = true }
        finally { results.loading = false }
    }
    return results
}

internal data class PlaylistDetail(
    val playlist: LocalPlaylist,
    val loading: Boolean = false,
    val retry: (() -> Unit)? = null,
)

@Composable
internal fun rememberOnlinePlaylist(playlist: LocalPlaylist): PlaylistDetail {
    val cloudId = playlist.id.takeIf { it.startsWith("netease:") }?.substringAfter(':')?.toLongOrNull()
        ?: return PlaylistDetail(playlist)
    val cloud = LocalContext.current.cloudMusic
    val session by cloud.sessionRevision.collectAsStateWithLifecycle()
    var retry by remember(playlist, session) { mutableIntStateOf(0) }
    var detail by remember(playlist, session, retry) { mutableStateOf(PlaylistDetail(playlist, loading = true)) }
    LaunchedEffect(playlist, session, retry) {
        try {
            val entries = cloud.playlist(cloudId).mapIndexed { index, track ->
                PlaylistTrackEntry("$cloudId:$index", 0, track)
            }
            detail = PlaylistDetail(playlist.copy(entries = entries))
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { detail = PlaylistDetail(playlist, retry = { retry++ }) }
    }
    return detail
}
