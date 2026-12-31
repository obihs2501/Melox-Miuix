// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.ui.screen.home

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.model.MusicTrack
import com.milu.music.providers.playback.ProviderCrossSource
import top.yukonga.miuix.kmp.basic.SmallTitle
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.MusicProviderRegistry
import com.milu.music.providers.playback.ProviderPlayback
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.library.MusicTrackDescriptionMode
import com.milu.music.ui.component.library.MusicTrackRow
import com.milu.music.ui.component.overScrollVertical
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private const val PROVIDER_PAGE_SIZE = 30
private const val SEARCH_DEBOUNCE_MS = 450L


/**
 * Library-tab search surface for a non-NetEase platform: a search field plus results backed by
 * the unified ExoPlayer pipeline and the provider's in-app stream resolver.
 */
@Composable
internal fun ProviderScreen(
    provider: MusicProviderId,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    currentTrackContentUri: String?,
    onPlayTracks: (List<MusicTrack>, Int) -> Unit,
) {
    key(provider) {
        ProviderSearchContent(
            provider = provider,
            contentPadding = contentPadding,
            scrollBehavior = scrollBehavior,
            currentTrackContentUri = currentTrackContentUri,
            onPlayTracks = onPlayTracks,
        )
    }
}

/**
 * Results-only search surface for the Home tab search bar of a non-NetEase platform. The query
 * comes from the shared glass search field; results use the same debounce and paging as
 * [ProviderScreen].
 */
@Composable
internal fun ProviderSearchResultsScreen(
    provider: MusicProviderId,
    query: String,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    currentTrackContentUri: String?,
    onPlayTracks: (List<MusicTrack>, Int) -> Unit,
) {
    key(provider) {
        ProviderSearchResults(
            provider = provider,
            query = query,
            modifier = Modifier.fillMaxSize(),
            listContentPadding = contentPadding.adjustPadding(
                start = { it + 16.dp },
                end = { it + 16.dp },
                top = { it + 8.dp },
                bottom = { it + 24.dp },
            ),
            scrollBehavior = scrollBehavior,
            currentTrackContentUri = currentTrackContentUri,
            onPlayTracks = onPlayTracks,
        )
    }
}

@Composable
private fun ProviderSearchContent(
    provider: MusicProviderId,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    currentTrackContentUri: String?,
    onPlayTracks: (List<MusicTrack>, Int) -> Unit,
) {
    val queryState = rememberTextFieldState()
    val providerName = remember(provider) { MusicProviderRegistry.displayName(provider) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(queryState) {
        snapshotFlow { queryState.text.toString() }.collect { query = it }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextField(
            state = queryState,
            modifier = Modifier.fillMaxWidth(),
            label = stringResource(R.string.provider_search_hint, providerName),
            useLabelAsPlaceholder = true,
            lineLimits = TextFieldLineLimits.SingleLine,
        )
        ProviderSearchResults(
            provider = provider,
            query = query,
            modifier = Modifier.fillMaxSize(),
            listContentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
            scrollBehavior = scrollBehavior,
            currentTrackContentUri = currentTrackContentUri,
            onPlayTracks = onPlayTracks,
        )
    }
}

@Composable
private fun ProviderSearchResults(
    provider: MusicProviderId,
    query: String,
    listContentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    currentTrackContentUri: String?,
    onPlayTracks: (List<MusicTrack>, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.applicationContext as MeloxApplication
    val crossSettings by remember(app) { app.settingsRepository.settings }.collectAsState(initial = null)
    val crossEnabled = crossSettings?.crossPlatformSearchEnabled ?: true
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val providerName = remember(provider) { MusicProviderRegistry.displayName(provider) }
    var crossResults by remember { mutableStateOf<List<Pair<MusicProviderId, List<MusicTrack>>>>(emptyList()) }
    var crossLoading by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var nextOffset by remember { mutableStateOf<Int?>(null) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var retryToken by remember { mutableIntStateOf(0) }
    val errorMessage = stringResource(R.string.provider_search_error)

    LaunchedEffect(query, provider, retryToken) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            results = emptyList()
            nextOffset = null
            failed = false
            searched = false
            loading = false
            return@LaunchedEffect
        }
        delay(SEARCH_DEBOUNCE_MS)
        loading = true
        failed = false
        searched = true
        val outcome = withContext(Dispatchers.IO) {
            runCatching { ProviderPlayback.provider(provider)?.search(trimmed, 0, PROVIDER_PAGE_SIZE) }
        }
        val page = outcome.getOrNull()
        if (page != null) {
            results = page.items
            nextOffset = page.nextOffset
        } else {
            results = emptyList()
            nextOffset = null
            failed = true
        }
        loading = false
    }

    LaunchedEffect(query, provider, crossEnabled, retryToken) {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || !crossEnabled) {
            crossResults = emptyList()
            crossLoading = false
            return@LaunchedEffect
        }
        crossLoading = true
        delay(SEARCH_DEBOUNCE_MS + 350L)
        val sections = withContext(Dispatchers.IO) {
            runCatching {
                ProviderCrossSource.searchOtherProviders(
                    query = trimmed,
                    exclude = provider,
                    includeNetease = provider != MusicProviderId.NETEASE,
                    neteaseSearch = {
                        app.cloud.music.search(trimmed, 0, 10).items.let(ProviderCrossSource::neteaseTracksToMusic)
                    },
                    perProvider = 10,
                )
            }.getOrDefault(emptyList())
        }
        crossResults = sections
        crossLoading = false
    }

    val loadMore: () -> Unit = {
        val offset = nextOffset
        val trimmed = query.trim()
        if (offset != null && trimmed.isNotEmpty() && !loadingMore) {
            loadingMore = true
            scope.launch {
                val outcome = withContext(Dispatchers.IO) {
                    runCatching { ProviderPlayback.provider(provider)?.search(trimmed, offset, PROVIDER_PAGE_SIZE) }
                }
                val page = outcome.getOrNull()
                if (page != null) {
                    val existing = results.mapTo(HashSet()) { it.contentUri }
                    results = results + page.items.filter { it.contentUri !in existing }
                    nextOffset = page.nextOffset
                } else {
                    Toast.makeText(context, errorMessage, Toast.LENGTH_SHORT).show()
                }
                loadingMore = false
            }
        }
    }

    val crossFlatTracks = remember(crossResults) { crossResults.flatMap { it.second } }
    val crossIndexOf = remember(crossFlatTracks) {
        HashMap<String, Int>().apply {
            crossFlatTracks.forEachIndexed { index, track -> put(track.contentUri, index) }
        }
    }
    Box(modifier = modifier) {
        when {
            loading && results.isEmpty() && crossResults.isEmpty() ->
                CenteredHint(stringResource(R.string.provider_search_loading))
            failed && results.isEmpty() && crossResults.isEmpty() && !crossLoading -> CenteredHint(
                text = stringResource(R.string.provider_search_error),
                actionText = stringResource(R.string.provider_search_retry),
                onAction = { retryToken += 1 },
            )
            searched && results.isEmpty() && crossResults.isEmpty() && !crossLoading ->
                CenteredHint(stringResource(R.string.provider_search_empty))
            results.isEmpty() && crossResults.isEmpty() -> CenteredHint(stringResource(R.string.provider_search_idle, providerName))
            else -> LazyColumn(
                state = listState,
                contentPadding = listContentPadding,
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical(scrollBehavior = scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                overscrollEffect = null,
            ) {
                if (results.isNotEmpty()) {
                    item(key = "provider_native_header") {
                        SmallTitle(text = providerName)
                    }
                    itemsIndexed(results, key = { _, track -> track.contentUri }) { index, track ->
                        MusicTrackRow(
                            track = track,
                            isCurrent = track.contentUri == currentTrackContentUri,
                            onClick = { onPlayTracks(results, index) },
                            onMoreClick = null,
                            descriptionMode = MusicTrackDescriptionMode.ArtistAndAlbum,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                        )
                    }
                }
                if (crossResults.isNotEmpty()) {
                    item(key = "provider_cross_header") {
                        SmallTitle(text = stringResource(R.string.cross_search_section_title))
                    }
                    crossResults.forEach { (sourceProvider, tracks) ->
                        item(key = "provider_cross_sub_${sourceProvider.wireName}") {
                            Text(
                                text = MusicProviderRegistry.displayName(sourceProvider),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
                            )
                        }
                        itemsIndexed(
                            items = tracks,
                            key = { _, track -> "cross_${track.contentUri}" },
                        ) { _, track ->
                            val flatIndex = crossIndexOf[track.contentUri] ?: 0
                            MusicTrackRow(
                                track = track,
                                isCurrent = track.contentUri == currentTrackContentUri,
                                onClick = { onPlayTracks(crossFlatTracks, flatIndex) },
                                onMoreClick = null,
                                descriptionMode = MusicTrackDescriptionMode.ArtistAndAlbum,
                                descriptionOverride = MusicProviderRegistry.displayName(sourceProvider),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                item(key = "provider_load_more") {
                    if (nextOffset != null) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Button(onClick = loadMore, enabled = !loadingMore) {
                                Text(
                                    stringResource(
                                        if (loadingMore) R.string.provider_search_loading_more
                                        else R.string.provider_search_load_more,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CenteredHint(
    text: String,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        if (actionText != null && onAction != null) {
            Button(onClick = onAction) {
                Text(actionText)
            }
        }
    }
}
