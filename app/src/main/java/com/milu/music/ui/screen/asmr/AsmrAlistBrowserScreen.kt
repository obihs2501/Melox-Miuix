package com.milu.music.ui.screen.asmr

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.asmr.AlistApiClient
import com.milu.music.asmr.AlistEntry
import com.milu.music.asmr.AlistNotFoundException
import com.milu.music.asmr.AlistSortOption
import com.milu.music.asmr.AlistTrackRecord
import com.milu.music.asmr.AsmrScriptDocumentRequest
import com.milu.music.asmr.AsmrSubtitleCandidate
import com.milu.music.asmr.AsmrSubtitleMatcher
import com.milu.music.asmr.AsmrTrackNode
import com.milu.music.asmr.alistTrackUri
import com.milu.music.asmr.formatAlistDate
import com.milu.music.asmr.pickPreferredCoverImage
import com.milu.music.asmr.sortAlistEntries
import com.milu.music.cloud.formatCacheBytes
import com.milu.music.model.MusicTrack
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.IconButton
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.OverlayIconDropdownMenu
import com.milu.music.ui.component.PageCard
import com.milu.music.ui.component.PageScaffold
import com.milu.music.ui.component.SmallTopAppBar
import com.milu.music.ui.component.TopBarBackdrop
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.navigationBackIcon
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.component.topBarIconSize
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Favorites
import top.yukonga.miuix.kmp.icon.symbol.FavoritesFill
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Music1
import top.yukonga.miuix.kmp.icon.symbol.Notes
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.icon.symbol.Translate
import top.yukonga.miuix.kmp.icon.symbol.Tune
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
internal fun AsmrAlistDirectoryContent(
    currentPath: String,
    onPathChange: (String) -> Unit,
    currentTrackContentUri: String?,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    activeScrollBehavior: ScrollBehavior?,
    contentPadding: PaddingValues,
    onPlayTracks: (List<MusicTrack>, Int, Long) -> Unit,
    onSubtitleChanged: (String) -> Unit,
    onOpenScript: (AsmrScriptDocumentRequest) -> Unit,
    modifier: Modifier = Modifier,
    handleBackToParent: Boolean = true,
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as MeloxApplication }
    val favDirs by app.asmrStore.alistFavoriteDirs.collectAsStateWithLifecycle()
    val sortOption by app.asmrStore.alistSortOption.collectAsStateWithLifecycle()

    val normalizedPath = AlistApiClient.normalizePath(currentPath)
    val scrollPositions = remember { mutableMapOf<String, Pair<Int, Int>>() }
    var lastObservedPath by remember { mutableStateOf(normalizedPath) }
    var entries by remember { mutableStateOf(app.alistApi.cachedDir(normalizedPath)?.entries.orEmpty()) }
    var loading by remember { mutableStateOf(app.alistApi.cachedDir(normalizedPath) == null) }
    var failed by remember { mutableStateOf(false) }
    var notFoundParentPath by remember { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(normalizedPath, retryToken) {
        val isRetry = retryToken > 0
        if (lastObservedPath != normalizedPath) {
            scrollPositions[lastObservedPath] =
                listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
            lastObservedPath = normalizedPath
        }
        val cached = if (!isRetry) app.alistApi.cachedDir(normalizedPath) else null
        failed = false
        notFoundParentPath = null
        if (cached != null) {
            entries = cached.entries
            loading = false
            val saved = scrollPositions[normalizedPath] ?: (0 to 0)
            listState.scrollToItem(saved.first, saved.second)
            return@LaunchedEffect
        }
        loading = true
        try {
            val page = app.alistApi.listDir(normalizedPath, page = 1, perPage = 200, forceRefresh = isRetry)
            entries = page.entries
            registerDirectoryTracks(app, page.path, page.entries)
            if (page.path != normalizedPath) {
                lastObservedPath = page.path
                onPathChange(page.path)
            }
            val saved = scrollPositions[page.path] ?: (0 to 0)
            listState.scrollToItem(saved.first, saved.second)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (notFound: AlistNotFoundException) {
            failed = true
            notFoundParentPath = notFound.parentPath
            entries = emptyList()
        } catch (_: Exception) {
            failed = true
            entries = emptyList()
        } finally {
            loading = false
        }
    }

    val canGoUp = normalizedPath != "/"

    val dirs = remember(entries, sortOption) { sortAlistEntries(entries.filter { it.isDir }, sortOption) }
    val audios = remember(entries, sortOption) { sortAlistEntries(entries.filter { it.isAudio }, sortOption) }
    val scripts = remember(entries, sortOption) { sortAlistEntries(entries.filter { it.isScriptDocument }, sortOption) }
    val subtitles = remember(entries) { entries.filter { it.isSubtitle } }
    val matchedSubMap = remember(audios, subtitles, normalizedPath) {
        matchAlistSubtitles(normalizedPath, audios, subtitles)
    }
    val folderCoverUrl = remember(entries, normalizedPath) {
        val local = pickPreferredCoverImage(entries)?.let { img ->
            img.thumb.takeIf { it.startsWith("http", true) }
                ?: app.alistApi.directDownloadUrl(img.path, img.sign)
        }
        if (!local.isNullOrBlank()) {
            app.asmrStore.rememberAlistDirCover(normalizedPath, local)
            local
        } else {
            app.asmrStore.findInheritedAlistCover(normalizedPath).orEmpty()
        }
    }
    val isCurrentFav = favDirs.any { it.path == normalizedPath }

    val folderIcon = remember { MiuixIcons.Symbol.Folder.toImageVector() }
    val audioIcon = remember { MiuixIcons.Symbol.Music1.toImageVector() }
    val playIcon = remember { MiuixIcons.Symbol.Play.toImageVector() }
    val upIcon = remember { MiuixIcons.Symbol.ChevronBackward.toImageVector() }
    val subIcon = remember { MiuixIcons.Symbol.Translate.toImageVector() }
    val docIcon = remember { MiuixIcons.Symbol.Notes.toImageVector() }
    val sortIcon = remember { MiuixIcons.Symbol.Tune.toImageVector() }
    val favIcon = remember { MiuixIcons.Symbol.Favorites.toImageVector() }
    val favFillIcon = remember { MiuixIcons.Symbol.FavoritesFill.toImageVector() }
    val boundFormat = stringResource(R.string.asmr_detail_subtitle_bound)
    val favAddedMsg = stringResource(R.string.asmr_alist_dir_favorite_added)
    val favRemovedMsg = stringResource(R.string.asmr_alist_dir_favorite_removed)
    val sortLabels = mapOf(
        AlistSortOption.MODIFIED_DESC to stringResource(R.string.asmr_alist_sort_modified),
        AlistSortOption.NAME_ASC to stringResource(R.string.asmr_alist_sort_name_asc),
        AlistSortOption.NAME_DESC to stringResource(R.string.asmr_alist_sort_name_desc),
        AlistSortOption.SIZE_DESC to stringResource(R.string.asmr_alist_sort_size),
    )

    fun buildTracks(list: List<AlistEntry>): List<MusicTrack> {
        val records = buildAlistTrackRecords(app, normalizedPath, list, matchedSubMap, folderCoverUrl)
        app.asmrStore.registerAlistTracks(records)
        return records.map(AlistTrackRecord::toMusicTrack)
    }

    LazyColumn(
        state = listState,
        contentPadding = contentPadding.adjustPadding(
            top = { it + 4.dp },
            bottom = { it + 20.dp },
        ),
        modifier = modifier
            .fillMaxSize()
            .scrollEndHaptic()
            .overScrollVertical(scrollBehavior = activeScrollBehavior)
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        overscrollEffect = null,
    ) {
        item(key = "alist_path_header") {
            PageCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 10.dp),
                insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "$normalizedPath · ${sortLabels[sortOption].orEmpty()}",
                        modifier = Modifier.weight(1f),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    OverlayIconDropdownMenu(
                        entries = listOf(
                            DropdownEntry(
                                AlistSortOption.entries.map { option ->
                                    DropdownItem(
                                        text = sortLabels.getValue(option),
                                        selected = option == sortOption,
                                        onClick = { app.asmrStore.setAlistSortOption(option) },
                                    )
                                },
                            ),
                        ),
                        collapseOnSelection = true,
                    ) {
                        Icon(
                            imageVector = sortIcon,
                            contentDescription = stringResource(R.string.asmr_alist_sort_title),
                            modifier = Modifier.size(20.dp),
                            tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                        )
                    }
                    if (normalizedPath != "/") {
                        IconButton(
                            onClick = {
                                val title = normalizedPath.substringAfterLast('/')
                                val added = app.asmrStore.toggleAlistFavorite(title, normalizedPath, folderCoverUrl)
                                Toast.makeText(
                                    context,
                                    if (added) favAddedMsg else favRemovedMsg,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            },
                            glassEnabled = false,
                        ) {
                            Icon(
                                imageVector = if (isCurrentFav) favFillIcon else favIcon,
                                contentDescription = stringResource(R.string.asmr_detail_favorite_add),
                                modifier = Modifier.size(20.dp),
                                tint = if (isCurrentFav) {
                                    MiuixTheme.colorScheme.primary
                                } else {
                                    MiuixTheme.colorScheme.onSurfaceVariantActions
                                },
                            )
                        }
                    }
                }
                if (audios.isNotEmpty()) {
                    Button(
                        onClick = {
                            val tracks = buildTracks(audios)
                            val resumeMs = app.asmrStore.resumePositionMs(tracks.first().contentUri)
                            onPlayTracks(
                                tracks,
                                0,
                                if (resumeMs > 0L) resumeMs else androidx.media3.common.C.TIME_UNSET,
                            )
                        },
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = playIcon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MiuixTheme.colorScheme.onPrimary,
                            )
                            Text(
                                text = "${stringResource(R.string.asmr_detail_play_all)}（${audios.size}）",
                                style = MiuixTheme.textStyles.button,
                                color = MiuixTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                }
            }
        }

        when {
            loading -> item(key = "alist_loading") {
                PageCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(84.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurface)
                    }
                }
            }

            failed -> item(key = "alist_failed") {
                val fallbackParent = notFoundParentPath
                PageCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    if (fallbackParent != null) {
                        BasicComponent(
                            title = stringResource(R.string.asmr_alist_dir_moved),
                            summary = normalizedPath,
                        )
                        ArrowPreference(
                            title = stringResource(R.string.asmr_alist_open_parent),
                            summary = fallbackParent,
                            startAction = {
                                Icon(
                                    imageVector = upIcon,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = MiuixTheme.colorScheme.primary,
                                )
                            },
                            onClick = { onPathChange(fallbackParent) },
                        )
                    } else {
                        BasicComponent(
                            title = stringResource(R.string.asmr_load_failed),
                            summary = stringResource(R.string.cloud_library_retry),
                            onClick = { retryToken++ },
                        )
                    }
                }
            }

            dirs.isEmpty() && audios.isEmpty() && scripts.isEmpty() -> item(key = "alist_empty") {
                PageCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    if (canGoUp) {
                        BasicComponent(
                            title = stringResource(R.string.asmr_detail_folder_up),
                            startAction = {
                                Icon(
                                    imageVector = upIcon,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                )
                            },
                            onClick = { onPathChange(AlistApiClient.parentPathOf(normalizedPath)) },
                        )
                    }
                    BasicComponent(title = stringResource(R.string.asmr_alist_empty_dir))
                }
            }

            else -> {
                if (canGoUp || dirs.isNotEmpty() || audios.isNotEmpty()) {
                    item(key = "alist_entries_card") {
                        PageCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .padding(bottom = 12.dp),
                        ) {
                            if (canGoUp) {
                                BasicComponent(
                                    title = stringResource(R.string.asmr_detail_folder_up),
                                    startAction = {
                                        Icon(
                                            imageVector = upIcon,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                        )
                                    },
                                    onClick = { onPathChange(AlistApiClient.parentPathOf(normalizedPath)) },
                                )
                            }
                            dirs.forEach { dir ->
                                val date = formatAlistDate(dir.modified)
                                ArrowPreference(
                                    title = dir.name,
                                    summary = date.takeIf { it.isNotEmpty() }?.let { "更新于 $it" },
                                    startAction = {
                                        Icon(
                                            imageVector = folderIcon,
                                            contentDescription = null,
                                            modifier = Modifier.size(22.dp),
                                            tint = MiuixTheme.colorScheme.primary,
                                        )
                                    },
                                    onClick = { onPathChange(dir.path) },
                                )
                            }
                            audios.forEachIndexed { index, audio ->
                                val uri = alistTrackUri(audio.path)
                                val isPlaying = uri == currentTrackContentUri
                                val matchedSub = matchedSubMap[audio.path]
                                val resumeMs = app.asmrStore.resumePositionMs(uri)
                                val date = formatAlistDate(audio.modified)
                                val summary = buildList {
                                    if (audio.sizeBytes > 0L) add(formatCacheBytes(audio.sizeBytes))
                                    if (date.isNotEmpty()) add(date)
                                    if (matchedSub != null) add(stringResource(R.string.asmr_detail_subtitle_matched))
                                    if (resumeMs > 0L) add("续播 ${formatAsmrTime(resumeMs / 1000L)}")
                                }.joinToString(" · ").ifBlank { null }
                                BasicComponent(
                                    title = audio.name,
                                    summary = summary,
                                    startAction = {
                                        Icon(
                                            imageVector = if (isPlaying) playIcon else audioIcon,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = if (isPlaying) {
                                                MiuixTheme.colorScheme.primary
                                            } else {
                                                MiuixTheme.colorScheme.onSurfaceVariantActions
                                            },
                                        )
                                    },
                                    onClick = {
                                        val tracks = buildTracks(audios)
                                        val startPos = if (resumeMs > 0L) resumeMs else androidx.media3.common.C.TIME_UNSET
                                        onPlayTracks(tracks, index, startPos)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (scripts.isNotEmpty()) {
            item(key = "alist_scripts_title") {
                SmallTitle(text = stringResource(R.string.asmr_alist_scripts_title))
            }
            item(key = "alist_scripts_card") {
                PageCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    scripts.forEach { doc ->
                        val date = formatAlistDate(doc.modified)
                        val typeLabel = if (doc.isPdf) "PDF 台本" else "文本台本"
                        val summary = buildList {
                            add(typeLabel)
                            if (doc.sizeBytes > 0L) add(formatCacheBytes(doc.sizeBytes))
                            if (date.isNotEmpty()) add(date)
                        }.joinToString(" · ")
                        ArrowPreference(
                            title = doc.name,
                            summary = summary,
                            startAction = {
                                Icon(
                                    imageVector = docIcon,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = MiuixTheme.colorScheme.primary,
                                )
                            },
                            onClick = {
                                val bindUri = currentTrackContentUri?.takeIf { it.startsWith("asmr://alist/") }
                                    ?: audios.firstOrNull()?.let { alistTrackUri(it.path) }
                                onOpenScript(
                                    AsmrScriptDocumentRequest(
                                        title = doc.name,
                                        isPdf = doc.isPdf,
                                        alistPath = doc.path,
                                        alistSign = doc.sign,
                                        bindTargetUri = bindUri,
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        }

        if (subtitles.isNotEmpty()) {
            item(key = "alist_subs_title") {
                SmallTitle(text = stringResource(R.string.asmr_detail_subtitles_title))
            }
            item(key = "alist_subs_card") {
                PageCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    subtitles.forEach { sub ->
                        BasicComponent(
                            title = sub.name,
                            startAction = {
                                Icon(
                                    imageVector = subIcon,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = MiuixTheme.colorScheme.primary,
                                )
                            },
                            onClick = {
                                val targetUri = currentTrackContentUri?.takeIf { it.startsWith("asmr://alist/") }
                                    ?: audios.firstOrNull()?.let { alistTrackUri(it.path) }
                                if (targetUri != null) {
                                    app.asmrStore.updateAlistTrackSubtitle(targetUri, sub.path, sub.sign, sub.name)
                                    onSubtitleChanged(targetUri)
                                    Toast.makeText(context, boundFormat.format(sub.name), Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AsmrAlistBrowserScreen(
    initialPath: String,
    currentTrackContentUri: String?,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onPlayTracks: (List<MusicTrack>, Int, Long) -> Unit,
    onSubtitleChanged: (String) -> Unit,
    onOpenScript: (AsmrScriptDocumentRequest) -> Unit,
    onLocalBackChanged: (Boolean, (() -> Unit)?) -> Unit = { _, _ -> },
) {
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val rootPath = remember(initialPath) { AlistApiClient.normalizePath(initialPath) }
    var activePath by rememberSaveable(initialPath) { mutableStateOf(rootPath) }
    val title = activePath.substringAfterLast('/').ifBlank { "ASMR.gay" }
    val backIcon = navigationBackIcon()
    val canPopInsideBrowser = activePath != rootPath && activePath != "/"

    LaunchedEffect(canPopInsideBrowser, activePath) {
        if (canPopInsideBrowser) {
            onLocalBackChanged(true) {
                activePath = AlistApiClient.parentPathOf(activePath)
            }
        } else {
            onLocalBackChanged(false, null)
        }
    }
    DisposableEffect(Unit) {
        onDispose { onLocalBackChanged(false, null) }
    }

    PageScaffold(
        topBar = {
            TopBarBackdrop {
                SmallTopAppBar(
                    title = title,
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                if (canPopInsideBrowser) {
                                    activePath = AlistApiClient.parentPathOf(activePath)
                                } else {
                                    onBack()
                                }
                            },
                        ) {
                            Icon(
                                imageVector = backIcon,
                                contentDescription = stringResource(R.string.back),
                                modifier = Modifier.topBarIconSize(),
                            )
                        }
                    },
                )
            }
        },
    ) { padding ->
        AsmrAlistDirectoryContent(
            currentPath = activePath,
            onPathChange = { activePath = it },
            currentTrackContentUri = currentTrackContentUri,
            listState = listState,
            scrollBehavior = scrollBehavior,
            activeScrollBehavior = scrollBehavior,
            contentPadding = padding.adjustPadding(bottom = { maxOf(it, bottomContentPadding) }),
            onPlayTracks = onPlayTracks,
            onSubtitleChanged = onSubtitleChanged,
            onOpenScript = onOpenScript,
            handleBackToParent = false,
        )
    }
}

private fun matchAlistSubtitles(
    folderPath: String,
    audios: List<AlistEntry>,
    subtitles: List<AlistEntry>,
): Map<String, AlistEntry> {
    if (audios.isEmpty() || subtitles.isEmpty()) return emptyMap()
    val audioNodes = audios.map { AsmrTrackNode.Audio(it.name, it.path, "", 0L, folderPath) }
    val subCandidates = subtitles.map { AsmrSubtitleCandidate(it.name, it.path, it.path, folderPath) }
    val subByPath = subtitles.associateBy { it.path }
    return AsmrSubtitleMatcher.matchSubtitles(audioNodes, subCandidates)
        .mapNotNull { (audioPath, sub) -> subByPath[sub.hash]?.let { audioPath to it } }
        .toMap()
}

private fun buildAlistTrackRecords(
    app: MeloxApplication,
    folderPath: String,
    audios: List<AlistEntry>,
    matchedSubs: Map<String, AlistEntry>,
    folderCoverUrl: String,
): List<AlistTrackRecord> {
    val album = folderPath.substringAfterLast('/').ifBlank { "ASMR.gay" }
    val parent = AlistApiClient.parentPathOf(folderPath).substringAfterLast('/').ifBlank { "ASMR.gay" }
    return audios.map { audio ->
        val uri = alistTrackUri(audio.path)
        val existing = app.asmrStore.alistTrackRecord(uri)
        val matched = matchedSubs[audio.path]
        AlistTrackRecord(
            path = audio.path,
            title = audio.name,
            artist = parent,
            album = album,
            coverUrl = audio.thumb.takeIf { it.startsWith("http", true) } ?: folderCoverUrl,
            rawUrl = existing?.rawUrl.orEmpty(),
            sign = audio.sign,
            subtitlePath = existing?.subtitlePath ?: matched?.path,
            subtitleSign = existing?.subtitleSign?.ifBlank { matched?.sign.orEmpty() } ?: matched?.sign.orEmpty(),
            subtitleTitle = existing?.subtitleTitle ?: matched?.name,
            durationMs = existing?.durationMs ?: 0L,
        )
    }
}

private fun registerDirectoryTracks(
    app: MeloxApplication,
    folderPath: String,
    entries: List<AlistEntry>,
) {
    val localCover = pickPreferredCoverImage(entries)?.let { img ->
        img.thumb.takeIf { it.startsWith("http", true) }
            ?: app.alistApi.directDownloadUrl(img.path, img.sign)
    }.orEmpty()
    if (localCover.isNotBlank()) {
        app.asmrStore.rememberAlistDirCover(folderPath, localCover)
    }
    val audios = entries.filter { it.isAudio }
    if (audios.isEmpty()) return
    val subs = entries.filter { it.isSubtitle }
    val matched = matchAlistSubtitles(folderPath, audios, subs)
    val cover = localCover.ifBlank { app.asmrStore.findInheritedAlistCover(folderPath).orEmpty() }
    val records = buildAlistTrackRecords(app, folderPath, audios, matched, cover)
    app.asmrStore.registerAlistTracks(records)
}
