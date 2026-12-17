package com.melox.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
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
    val online = remember(cloud) { OnlineLibrary() }
    LifecycleResumeEffect(cloud) {
        online.revision++
        onPauseOrDispose { }
    }
    LaunchedEffect(cloud, online.revision) {
        online.failed = false
        online.loading = true
        try {
            val account = cloud.account()
            online.playlists = emptyList()
            online.daily = null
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
            if (failed) retry++ else page++
        }.padding(20.dp))
    }
}

@Composable
internal fun rememberOnlineSearch(query: String): OnlineSearch {
    val cloud = LocalContext.current.cloudMusic
    val results = remember(query) { OnlineSearch() }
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
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { results.failed = true }
        finally { results.loading = false }
    }
    return results
}

@Composable
internal fun rememberOnlinePlaylist(playlist: LocalPlaylist?): LocalPlaylist? {
    val cloud = LocalContext.current.cloudMusic
    val cloudId = playlist?.id?.takeIf { it.startsWith("netease:") }?.substringAfter(':')?.toLongOrNull() ?: return playlist
    var result by remember(playlist) { mutableStateOf<LocalPlaylist?>(null) }
    var retry by remember(playlist) { mutableIntStateOf(0) }
    var error by remember(playlist) { mutableStateOf(false) }
    LaunchedEffect(playlist, retry) {
        error = false
        try {
            val tracks = cloud.playlist(cloudId)
            result = playlist.copy(entries = tracks.mapIndexed { index, track -> PlaylistTrackEntry("$cloudId:$index", 0, track) })
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { error = true }
    }
    if (result == null) Text(if (error) "歌单加载失败，点击重试" else "正在加载歌单…",
        modifier = Modifier.padding(top = 84.dp).fillMaxWidth().clickable(enabled = error) { retry++ }.padding(24.dp))
    return result
}
