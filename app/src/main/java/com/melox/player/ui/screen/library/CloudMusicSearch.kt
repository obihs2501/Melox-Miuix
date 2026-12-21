package com.melox.player.ui.screen.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melox.cloud.api.CloudArtist
import com.melox.cloud.api.CloudMv
import com.melox.cloud.api.CloudMusicRepository
import com.melox.cloud.api.CloudPage
import com.melox.cloud.api.CloudPlaylist
import com.melox.player.MeloxApplication
import com.melox.player.R
import com.melox.player.cloud.cloudSongId
import com.melox.player.cloud.toMusicTrack
import com.melox.player.data.playlist.nextCloudOffset
import com.melox.player.model.MusicTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal const val CLOUD_SEARCH_PAGE_SIZE = 20

internal fun cloudSearchIdentityKey(track: MusicTrack): String {
    val cloudId = track.contentUri.cloudSongId()
    return if (cloudId != null) "cloud:$cloudId" else "uri:${track.contentUri}"
}

internal fun cloudSearchTrackKey(track: MusicTrack): String =
    track.contentUri.cloudSongId()?.let { "cloud:$it" } ?: "local:${track.id}"

private fun normalizeSearchMeta(value: String?): String =
    value.orEmpty().lowercase().filter { it.isLetterOrDigit() }

private fun cloudSearchMetaKey(track: MusicTrack): String? {
    val title = normalizeSearchMeta(track.title)
    if (title.isEmpty()) return null
    return "meta:$title|${normalizeSearchMeta(track.artist)}"
}

private fun MusicTrack.cloudSearchKeys(): List<String> = buildList {
    add(cloudSearchIdentityKey(this@cloudSearchKeys))
    cloudSearchMetaKey(this@cloudSearchKeys)?.let(::add)
}

/**
 * Local matches stay first; online matches are skipped when they repeat a local song or an
 * already accepted online song.
 */
internal fun mergeCloudSearchTracks(
    localTracks: List<MusicTrack>,
    cloudTracks: List<MusicTrack>,
): List<MusicTrack> {
    if (localTracks.isEmpty() && cloudTracks.isEmpty()) return emptyList()
    val result = ArrayList<MusicTrack>(localTracks.size + cloudTracks.size)
    val seen = HashSet<String>()
    for (track in localTracks) {
        result += track
        seen += track.cloudSearchKeys()
    }
    for (track in cloudTracks) {
        val keys = track.cloudSearchKeys()
        if (keys.any { it in seen }) continue
        seen += keys
        result += track
    }
    return result
}

internal fun appendCloudSearchTracks(
    existing: List<MusicTrack>,
    incoming: List<MusicTrack>,
): List<MusicTrack> {
    if (incoming.isEmpty()) return existing
    val result = ArrayList<MusicTrack>(existing.size + incoming.size)
    val seen = HashSet<String>()
    for (track in existing) {
        result += track
        seen += track.cloudSearchKeys()
    }
    var changed = false
    for (track in incoming) {
        val keys = track.cloudSearchKeys()
        if (keys.any { it in seen }) continue
        seen += keys
        result += track
        changed = true
    }
    return if (changed) result else existing
}

internal object CloudSearchHistory {
    private const val MAX_ENTRIES = 10
    private val entries = mutableStateListOf<String>()

    val queries: List<String> get() = entries

    fun record(rawQuery: String) {
        val query = rawQuery.trim()
        if (query.isEmpty()) return
        val existingIndex = entries.indexOfFirst { it.equals(query, ignoreCase = true) }
        if (existingIndex >= 0) entries.removeAt(existingIndex)
        entries.add(0, query)
        while (entries.size > MAX_ENTRIES) entries.removeAt(entries.lastIndex)
    }

    fun clear() {
        entries.clear()
    }
}

internal class CloudSearchStateHolder(
    private val music: CloudMusicRepository,
    private val scope: CoroutineScope,
) {
    var query by mutableStateOf("")
        private set
    var tracks by mutableStateOf<List<MusicTrack>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var loadMoreFailed by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(false)
        private set
    private var activeRevision = 0L
    private var nextOffset: Int? = null
    private var generation = 0
    private var job: Job? = null

    fun clear() {
        generation++
        job?.cancel()
        job = null
        query = ""
        activeRevision = 0L
        tracks = emptyList()
        loading = false
        loaded = false
        failed = false
        loadingMore = false
        loadMoreFailed = false
        hasMore = false
        nextOffset = null
    }

    fun search(newQuery: String, revision: Long) {
        val normalized = newQuery.trim()
        if (normalized == query && revision == activeRevision && (loading || loaded)) return
        generation++
        job?.cancel()
        query = normalized
        activeRevision = revision
        tracks = emptyList()
        loading = normalized.isNotEmpty()
        loaded = normalized.isEmpty()
        failed = false
        loadingMore = false
        loadMoreFailed = false
        hasMore = false
        nextOffset = null
        if (normalized.isNotEmpty()) request(offset = 0, initial = true)
    }

    fun retry() {
        if (query.isEmpty()) return
        if (tracks.isEmpty()) {
            generation++
            job?.cancel()
            loading = true
            loaded = false
            failed = false
            loadingMore = false
            loadMoreFailed = false
            hasMore = false
            nextOffset = null
            request(offset = 0, initial = true)
        } else {
            loadMore()
        }
    }

    fun loadMore() {
        if (loading || loadingMore || !hasMore) return
        val offset = nextOffset ?: return
        loadMoreFailed = false
        request(offset = offset, initial = false)
    }

    private fun request(offset: Int, initial: Boolean) {
        val requestGeneration = generation
        val requestQuery = query
        if (initial) loading = true else loadingMore = true
        job = scope.launch {
            try {
                val page = music.search(query = requestQuery, offset = offset, limit = CLOUD_SEARCH_PAGE_SIZE)
                if (requestGeneration != generation) return@launch
                val incoming = page.items.map { it.toMusicTrack() }
                tracks = if (initial) {
                    appendCloudSearchTracks(emptyList(), incoming)
                } else {
                    appendCloudSearchTracks(tracks, incoming)
                }
                val next = nextCloudOffset(offset, page.nextOffset)?.takeIf { page.items.isNotEmpty() }
                nextOffset = next
                hasMore = next != null
                loaded = true
                failed = false
                loadMoreFailed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requestGeneration != generation) return@launch
                if (initial) {
                    failed = true
                    loaded = true
                } else {
                    loadMoreFailed = true
                }
            } finally {
                if (requestGeneration == generation) {
                    loading = false
                    loadingMore = false
                }
            }
        }
    }
}

@Composable
internal fun rememberCloudSearchState(
    enabled: Boolean,
    query: String,
    active: Boolean = true,
): CloudSearchStateHolder? {
    if (!enabled) return null
    val context = LocalContext.current.applicationContext
    val cloud = remember(context) {
        (context as MeloxApplication).cloud
    }
    val authState by cloud.auth.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val holder = remember(cloud, authState.revision) { CloudSearchStateHolder(cloud.music, scope) }
    LaunchedEffect(query, authState.revision, authState.active?.id, active) {
        if (!active) return@LaunchedEffect
        kotlinx.coroutines.delay(300)
        holder.search(query, authState.revision)
    }
    DisposableEffect(holder) {
        onDispose { holder.clear() }
    }
    return holder
}

internal enum class CloudSearchKind { ARTISTS, PLAYLISTS, MVS }

/** Paged online search holder shared by artists, playlists and MVs. */
internal class CloudPagedSearchState<T>(
    private val music: CloudMusicRepository,
    private val kind: CloudSearchKind,
    private val scope: CoroutineScope,
) {
    var query by mutableStateOf("")
        private set
    var items by mutableStateOf<List<T>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var loadMoreFailed by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(false)
        private set
    private var activeRevision = 0L
    private var nextOffset: Int? = null
    private var generation = 0
    private var job: Job? = null

    fun clear() {
        generation++
        job?.cancel()
        job = null
        query = ""
        activeRevision = 0L
        items = emptyList()
        loading = false
        loaded = false
        failed = false
        loadingMore = false
        loadMoreFailed = false
        hasMore = false
        nextOffset = null
    }

    fun search(newQuery: String, revision: Long) {
        val normalized = newQuery.trim()
        if (normalized == query && revision == activeRevision && (loading || loaded)) return
        generation++
        job?.cancel()
        query = normalized
        activeRevision = revision
        items = emptyList()
        loading = normalized.isNotEmpty()
        loaded = normalized.isEmpty()
        failed = false
        loadingMore = false
        loadMoreFailed = false
        hasMore = false
        nextOffset = null
        if (normalized.isNotEmpty()) request(offset = 0, initial = true)
    }

    fun retry() {
        if (query.isEmpty()) return
        if (items.isEmpty()) {
            generation++
            job?.cancel()
            loading = true
            loaded = false
            failed = false
            loadingMore = false
            loadMoreFailed = false
            hasMore = false
            nextOffset = null
            request(offset = 0, initial = true)
        } else {
            loadMore()
        }
    }

    fun loadMore() {
        if (loading || loadingMore || !hasMore) return
        val offset = nextOffset ?: return
        loadMoreFailed = false
        request(offset = offset, initial = false)
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun fetch(requestQuery: String, offset: Int): CloudPage<T> {
        val page: CloudPage<*> = when (kind) {
            CloudSearchKind.ARTISTS -> music.searchArtists(requestQuery, offset, CLOUD_SEARCH_PAGE_SIZE)
            CloudSearchKind.PLAYLISTS -> music.searchPlaylists(requestQuery, offset, CLOUD_SEARCH_PAGE_SIZE)
            CloudSearchKind.MVS -> music.searchMvs(requestQuery, offset, CLOUD_SEARCH_PAGE_SIZE)
        }
        return page as CloudPage<T>
    }

    private fun request(offset: Int, initial: Boolean) {
        val requestGeneration = generation
        val requestQuery = query
        if (initial) loading = true else loadingMore = true
        job = scope.launch {
            try {
                val page = fetch(requestQuery, offset)
                if (requestGeneration != generation) return@launch
                val incoming = page.items
                items = if (initial) {
                    incoming.distinctBy { cloudSearchItemKey(it) }
                } else {
                    (items + incoming).distinctBy { cloudSearchItemKey(it) }
                }
                val next = nextCloudOffset(offset, page.nextOffset)?.takeIf { incoming.isNotEmpty() }
                nextOffset = next
                hasMore = next != null
                loaded = true
                failed = false
                loadMoreFailed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requestGeneration != generation) return@launch
                if (initial) {
                    failed = true
                    loaded = true
                } else {
                    loadMoreFailed = true
                }
            } finally {
                if (requestGeneration == generation) {
                    loading = false
                    loadingMore = false
                }
            }
        }
    }
}

internal fun cloudSearchItemKey(item: Any?): Long = when (item) {
    is com.melox.cloud.api.CloudArtist -> item.id
    is com.melox.cloud.api.CloudPlaylist -> item.id
    is com.melox.cloud.api.CloudMv -> item.id
    else -> 0L
}

@Composable
internal fun <T> rememberCloudPagedSearchState(
    kind: CloudSearchKind,
    enabled: Boolean,
    active: Boolean,
    query: String,
): CloudPagedSearchState<T>? {
    if (!enabled) return null
    val context = LocalContext.current.applicationContext
    val cloud = remember(context) {
        (context as MeloxApplication).cloud
    }
    val authState by cloud.auth.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val holder = remember(cloud, kind, authState.revision) {
        CloudPagedSearchState<T>(cloud.music, kind, scope)
    }
    LaunchedEffect(query, authState.revision, authState.active?.id, active) {
        if (!active) return@LaunchedEffect
        kotlinx.coroutines.delay(300)
        holder.search(query, authState.revision)
    }
    DisposableEffect(holder) {
        onDispose { holder.clear() }
    }
    return holder
}

@Composable
internal fun CloudSearchHistoryHeader(
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 28.dp, top = 4.dp, end = 20.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.cloud_search_history_title),
            modifier = Modifier.weight(1f),
            style = MiuixTheme.textStyles.title4,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.cloud_search_history_clear),
            modifier = Modifier
                .clickable(onClick = onClear)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun CloudSearchHistoryRow(
    query: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BasicComponent(
        modifier = modifier,
        title = query,
        onClick = onClick,
        insideMargin = PaddingValues(horizontal = 20.dp),
    )
}

@Composable
internal fun CloudSearchLoadingItem(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurface)
    }
}

@Composable
internal fun CloudSearchErrorItem(
    message: String,
    retryLabel: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = retryLabel,
            modifier = Modifier
                .padding(top = 12.dp)
                .clickable(onClick = onRetry)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.primary,
        )
    }
}

internal const val CLOUD_ARTIST_SONGS_PAGE_SIZE = 50

/** Paged hot-song list for one artist, backed by the official artist songs endpoint. */
internal class CloudArtistSongsState(
    private val music: CloudMusicRepository,
    private val scope: CoroutineScope,
) {
    var artistId by mutableStateOf(0L)
        private set
    var tracks by mutableStateOf<List<MusicTrack>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var loadMoreFailed by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(false)
        private set
    private var nextOffset: Int? = null
    private var generation = 0
    private var job: Job? = null

    fun clear() {
        generation++
        job?.cancel()
        job = null
        artistId = 0L
        tracks = emptyList()
        loading = false
        loaded = false
        failed = false
        loadingMore = false
        loadMoreFailed = false
        hasMore = false
        nextOffset = null
    }

    fun load(id: Long) {
        if (id <= 0L) {
            clear()
            return
        }
        if (id == artistId && (loading || loaded)) return
        generation++
        job?.cancel()
        artistId = id
        tracks = emptyList()
        loading = true
        loaded = false
        failed = false
        loadingMore = false
        loadMoreFailed = false
        hasMore = false
        nextOffset = null
        request(id, offset = 0, initial = true)
    }

    fun retry() {
        if (artistId <= 0L) return
        if (tracks.isEmpty()) {
            generation++
            job?.cancel()
            loading = true
            loaded = false
            failed = false
            loadingMore = false
            loadMoreFailed = false
            hasMore = false
            nextOffset = null
            request(artistId, offset = 0, initial = true)
        } else {
            loadMore()
        }
    }

    fun loadMore() {
        if (loading || loadingMore || !hasMore) return
        val offset = nextOffset ?: return
        loadMoreFailed = false
        request(artistId, offset, initial = false)
    }

    private fun request(id: Long, offset: Int, initial: Boolean) {
        val requestGeneration = generation
        if (initial) loading = true else loadingMore = true
        job = scope.launch {
            try {
                val page = music.artistSongs(id, offset, CLOUD_ARTIST_SONGS_PAGE_SIZE)
                if (requestGeneration != generation) return@launch
                val incoming = page.items.map { it.toMusicTrack() }
                tracks = if (initial) {
                    appendCloudSearchTracks(emptyList(), incoming)
                } else {
                    appendCloudSearchTracks(tracks, incoming)
                }
                val next = nextCloudOffset(offset, page.nextOffset)?.takeIf { page.items.isNotEmpty() }
                nextOffset = next
                hasMore = next != null
                loaded = true
                failed = false
                loadMoreFailed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requestGeneration != generation) return@launch
                if (initial) failed = true else loadMoreFailed = true
            } finally {
                if (requestGeneration == generation) {
                    loading = false
                    loadingMore = false
                }
            }
        }
    }
}
