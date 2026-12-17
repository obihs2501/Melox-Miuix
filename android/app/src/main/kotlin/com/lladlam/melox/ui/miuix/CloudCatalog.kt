package com.lladlam.melox.ui.miuix

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.lladlam.melox.core.account.NeteaseSessionStore
import com.lladlam.melox.core.library.NeteaseLibraryClient
import com.lladlam.melox.core.library.NeteasePlaylistSummary
import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.music.model.MusicPage
import com.lladlam.melox.core.network.NeteaseFavoriteSync
import com.lladlam.melox.core.network.NeteaseSearchClient
import kotlinx.coroutines.*

internal enum class Feed { Daily, Popular, Recent, Radio, Playlist }
internal data class CloudCollection(val name: String, val feed: Feed, val playlistId: Long? = null)

internal class LoadState<T> {
    var value by mutableStateOf<T?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var revision by mutableIntStateOf(0)
        private set
    fun retry() { revision++ }

    suspend fun load(block: suspend () -> T) {
        loading = true
        failed = false
        try {
            val result = block()
            currentCoroutineContext().ensureActive()
            value = result
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
}

internal data class SearchResults(val items: List<SearchSong>, val page: Int, val more: Boolean) {
    fun append(next: MusicPage<SearchSong>): SearchResults {
        if (next.page != page + 1) return this
        val combined = (items + next.items).distinctBy { it.id }
        return SearchResults(combined, next.page, next.hasMore && combined.size > items.size)
    }
}

internal class CloudCatalog(private val context: Context, private val session: NeteaseSessionStore) {
    // Bind one account to each catalog, including requests still completing during a switch.
    private val account = session.cookie
    val library = NeteaseLibraryClient({ account })
    private val client = NeteaseSearchClient(cookieProvider = { account })
    val recommendations = LoadState<List<SearchSong>>()
    val playlists = LoadState<List<NeteasePlaylistSummary>>()
    val favorites = LoadState<Set<Long>>()
    private val changes = mutableStateMapOf<Long, Boolean>()
    private val pending = mutableStateMapOf<Long, Boolean>()
    var query by mutableStateOf("")
    var requestedPage by mutableIntStateOf(1)
    var search by mutableStateOf(LoadState<SearchResults>())
        private set

    fun submit(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        query = text
        requestedPage = 1
        search = LoadState()
    }

    suspend fun loadPage(target: LoadState<SearchResults>, text: String, page: Int) {
        target.load {
            val response = client.searchSongPage(text, page, 20)
            (target.value ?: SearchResults(emptyList(), 0, true)).append(response)
        }
    }

    suspend fun songs(collection: CloudCollection): List<SearchSong> = when (collection.feed) {
        Feed.Daily -> recommendations.value ?: library.dailyRecommendedSongs()
        Feed.Popular -> library.topSongs("华语", 50)
        Feed.Recent -> withContext(Dispatchers.IO) { library.recentSongsBlocking() }
        Feed.Radio -> library.personalFm()
        Feed.Playlist -> library.playlistDetail(requireNotNull(collection.playlistId)).songs
    }

    fun liked(id: Long): Boolean? = changes[id] ?: favorites.value?.contains(id)

    fun toggleLike(id: Long, login: () -> Unit) {
        if (account.isBlank()) return login()
        if (account != session.cookie || id in pending) return
        val liked = liked(id)
        if (liked == null) {
            if (favorites.failed) favorites.retry()
            Toast.makeText(context, "正在同步网易云收藏，请稍后重试", Toast.LENGTH_SHORT).show()
            return
        }
        pending[id] = true
        NeteaseFavoriteSync.submit(context, id, !liked) { result ->
            pending.remove(id)
            if (account == session.cookie) {
                if (result.isSuccess) {
                    changes[id] = !liked
                    playlists.retry()
                } else Toast.makeText(context, "收藏尚未同步，请稍后检查", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
internal fun rememberCloudCatalog(session: NeteaseSessionStore, refresh: Int): CloudCatalog {
    val context = LocalContext.current.applicationContext
    val catalog = remember(session.cookie) { CloudCatalog(context, session) }
    val userId = session.profile?.userId
    val loggedIn = session.isLoggedIn
    LaunchedEffect(catalog, refresh, catalog.recommendations.revision) {
        catalog.recommendations.load {
            if (loggedIn) catalog.library.dailyRecommendedSongs() else catalog.library.topSongs("华语", 30)
        }
    }
    LaunchedEffect(catalog, userId, refresh, catalog.playlists.revision) {
        if (userId != null) catalog.playlists.load { withContext(Dispatchers.IO) { catalog.library.userPlaylistsBlocking(userId) } }
    }
    LaunchedEffect(catalog, userId, refresh, catalog.favorites.revision) {
        if (userId != null) catalog.favorites.load { withContext(Dispatchers.IO) { catalog.library.likedSongIdsBlocking(userId).toSet() } }
    }
    val search = catalog.search
    LaunchedEffect(search, catalog.requestedPage, search.revision) {
        if (catalog.query.isNotEmpty()) catalog.loadPage(search, catalog.query, catalog.requestedPage)
    }
    return catalog
}
