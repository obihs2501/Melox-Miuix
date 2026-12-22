package com.milu.music.ui.screen.asmr

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.asmr.AsmrScriptDocumentRequest
import com.milu.music.asmr.AsmrSubtitleCandidate
import com.milu.music.asmr.AsmrSubtitleMatcher
import com.milu.music.asmr.AsmrTrackNode
import com.milu.music.asmr.AsmrTrackRecord
import com.milu.music.asmr.AsmrWork
import com.milu.music.asmr.asmrTrackUri
import com.milu.music.model.MusicTrack
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.IconButton
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.PageCard
import com.milu.music.ui.component.PageScaffold
import com.milu.music.ui.component.TopAppBar
import com.milu.music.ui.component.TopBarBackdrop
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.library.AsmrWorkArtwork
import com.milu.music.ui.component.navigationBackIcon
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.component.topBarIconSize
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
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
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
internal fun AsmrWorkDetailScreen(
    work: AsmrWork,
    currentTrackContentUri: String?,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onPlayTracks: (List<MusicTrack>, Int, Long) -> Unit,
    onSubtitleChanged: (String) -> Unit,
    onTagClick: (String) -> Unit,
    onOpenScript: (AsmrScriptDocumentRequest) -> Unit,
    onLocalBackChanged: (Boolean, (() -> Unit)?) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as MeloxApplication }
    val favorites by app.asmrStore.favorites.collectAsStateWithLifecycle()
    val isFav = favorites.any { it.id == work.id }
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()

    var tree by remember(work.id) { mutableStateOf<List<AsmrTrackNode>>(emptyList()) }
    var subtitles by remember(work.id) { mutableStateOf<List<AsmrSubtitleCandidate>>(emptyList()) }
    var matchedSubtitles by remember(work.id) { mutableStateOf<Map<String, AsmrSubtitleCandidate>>(emptyMap()) }
    var folderStack by remember(work.id) { mutableStateOf<List<AsmrTrackNode.Folder>>(emptyList()) }
    var loading by remember(work.id) { mutableStateOf(true) }
    var failed by remember(work.id) { mutableStateOf(false) }
    var retryToken by remember(work.id) { mutableStateOf(0) }

    LaunchedEffect(work.id, retryToken) {
        loading = true
        failed = false
        app.asmrStore.recordRecentWork(work)
        try {
            val nodes = app.asmrApi.fetchTracks(work.id)
            val allAudios = AsmrSubtitleMatcher.collectAudios(nodes)
            val allSubs = AsmrSubtitleMatcher.collectSubtitles(nodes)
            val matched = AsmrSubtitleMatcher.matchSubtitles(allAudios, allSubs)
            val records = allAudios.map { audio ->
                val sub = matched[audio.hash]
                val existing = app.asmrStore.trackRecord(asmrTrackUri(work.id, audio.hash))
                AsmrTrackRecord(
                    workId = work.id,
                    hash = audio.hash,
                    title = audio.title,
                    artist = work.artistSummary.ifBlank { work.rjCode },
                    album = work.title,
                    coverUrl = work.coverUrl,
                    streamUrl = audio.streamUrl,
                    subtitleUrl = existing?.subtitleUrl ?: sub?.streamUrl,
                    subtitleTitle = existing?.subtitleTitle ?: sub?.title,
                    durationMs = audio.durationSeconds * 1000L,
                )
            }
            app.asmrStore.registerTracks(records)
            tree = nodes
            subtitles = allSubs
            matchedSubtitles = matched
            // Auto-enter single top-level folder so users see tracks immediately.
            val singleFolder = nodes.singleOrNull() as? AsmrTrackNode.Folder
            folderStack = if (singleFolder != null) listOf(singleFolder) else emptyList()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }

    LaunchedEffect(folderStack) {
        if (folderStack.isNotEmpty()) {
            onLocalBackChanged(true) {
                folderStack = folderStack.dropLast(1)
            }
        } else {
            onLocalBackChanged(false, null)
        }
    }
    DisposableEffect(Unit) {
        onDispose { onLocalBackChanged(false, null) }
    }

    val currentNodes = folderStack.lastOrNull()?.children ?: tree
    val folders = currentNodes.filterIsInstance<AsmrTrackNode.Folder>()
    val audios = currentNodes.filterIsInstance<AsmrTrackNode.Audio>()
    val scriptDocs = remember(tree) { collectScriptDocs(tree) }

    fun buildMusicTracks(audioList: List<AsmrTrackNode.Audio>): List<MusicTrack> =
        audioList.map { audio ->
            val uri = asmrTrackUri(work.id, audio.hash)
            val rec = app.asmrStore.trackRecord(uri) ?: AsmrTrackRecord(
                workId = work.id,
                hash = audio.hash,
                title = audio.title,
                artist = work.artistSummary.ifBlank { work.rjCode },
                album = work.title,
                coverUrl = work.coverUrl,
                streamUrl = audio.streamUrl,
                subtitleUrl = matchedSubtitles[audio.hash]?.streamUrl,
                subtitleTitle = matchedSubtitles[audio.hash]?.title,
                durationMs = audio.durationSeconds * 1000L,
            )
            rec.toMusicTrack()
        }

    val backIcon = navigationBackIcon()
    val folderIcon = remember { MiuixIcons.Symbol.Folder.toImageVector() }
    val audioIcon = remember { MiuixIcons.Symbol.Music1.toImageVector() }
    val playIcon = remember { MiuixIcons.Symbol.Play.toImageVector() }
    val favIcon = remember { MiuixIcons.Symbol.Favorites.toImageVector() }
    val favFillIcon = remember { MiuixIcons.Symbol.FavoritesFill.toImageVector() }
    val subIcon = remember { MiuixIcons.Symbol.Translate.toImageVector() }
    val docIcon = remember { MiuixIcons.Symbol.Notes.toImageVector() }
    val upIcon = remember { MiuixIcons.Symbol.ChevronBackward.toImageVector() }
    val boundFormat = stringResource(R.string.asmr_detail_subtitle_bound)

    PageScaffold(
        topBar = {
            TopBarBackdrop {
                TopAppBar(
                    title = work.rjCode,
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                if (folderStack.isNotEmpty()) {
                                    folderStack = folderStack.dropLast(1)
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
                    actions = {
                        IconButton(onClick = { app.asmrStore.toggleFavorite(work) }) {
                            Icon(
                                imageVector = if (isFav) favFillIcon else favIcon,
                                contentDescription = stringResource(
                                    if (isFav) R.string.asmr_detail_favorite_remove else R.string.asmr_detail_favorite_add,
                                ),
                                modifier = Modifier.topBarIconSize(),
                                tint = if (isFav) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior = scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = padding.adjustPadding(
                top = { it + 12.dp },
                bottom = { maxOf(it, bottomContentPadding) + 20.dp },
            ),
            overscrollEffect = null,
        ) {
            item(key = "asmr_detail_header") {
                PageCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                    insideMargin = PaddingValues(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(116.dp)
                                .aspectRatio(4f / 3f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MiuixTheme.colorScheme.secondaryContainer),
                        ) {
                            AsmrWorkArtwork(
                                workId = work.id,
                                coverUrl = work.coverUrl,
                                modifier = Modifier.fillMaxSize(),
                                cornerRadius = 12.dp,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = work.title,
                                style = MiuixTheme.textStyles.body1,
                                fontWeight = FontWeight.SemiBold,
                                color = MiuixTheme.colorScheme.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (work.artistSummary.isNotBlank()) {
                                Text(
                                    text = work.artistSummary,
                                    modifier = Modifier.padding(top = 4.dp),
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = buildList {
                                    add(work.rjCode)
                                    if (work.release.isNotBlank()) add(work.release)
                                    if (work.rating > 0.0) add("★ %.2f".format(work.rating))
                                    if (work.hasSubtitle) add(stringResource(R.string.asmr_subtitle_badge))
                                }.joinToString(" · "),
                                modifier = Modifier.padding(top = 4.dp),
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (work.tags.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(work.tags.take(12), key = { "${it.id}_${it.name}" }) { tag ->
                                PageCard(
                                    cornerRadius = 14.dp,
                                    insideMargin = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                    colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.secondaryContainer),
                                    onClick = { onTagClick("\$tag:${tag.name}\$") },
                                ) {
                                    Text(
                                        text = tag.name,
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = MiuixTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    val allPlayable = remember(audios, tree) {
                        if (audios.isNotEmpty()) audios else AsmrSubtitleMatcher.collectAudios(tree)
                    }
                    if (allPlayable.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                val tracks = buildMusicTracks(allPlayable)
                                val resumeMs = app.asmrStore.resumePositionMs(tracks.first().contentUri)
                                onPlayTracks(
                                    tracks,
                                    0,
                                    if (resumeMs > 0L) resumeMs else androidx.media3.common.C.TIME_UNSET,
                                )
                            },
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            modifier = Modifier.fillMaxWidth(),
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
                                    text = stringResource(R.string.asmr_detail_play_all),
                                    style = MiuixTheme.textStyles.button,
                                    color = MiuixTheme.colorScheme.onPrimary,
                                )
                            }
                        }
                    }
                }
            }

            item(key = "asmr_tracks_title") {
                val pathTitle = if (folderStack.isEmpty()) {
                    stringResource(R.string.asmr_detail_tracks_title)
                } else {
                    folderStack.joinToString(" / ") { it.title }
                }
                SmallTitle(text = pathTitle)
            }

            when {
                loading -> item(key = "asmr_tracks_loading") {
                    PageCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(80.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurface)
                        }
                    }
                }

                failed -> item(key = "asmr_tracks_failed") {
                    PageCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp),
                    ) {
                        BasicComponent(
                            title = stringResource(R.string.asmr_load_failed),
                            summary = stringResource(R.string.cloud_library_retry),
                            onClick = { retryToken++ },
                        )
                    }
                }

                folders.isEmpty() && audios.isEmpty() -> item(key = "asmr_tracks_empty") {
                    PageCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp),
                    ) {
                        BasicComponent(title = stringResource(R.string.asmr_detail_no_tracks))
                    }
                }

                else -> {
                    item(key = "asmr_tracks_card") {
                        PageCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .padding(bottom = 12.dp),
                        ) {
                            if (folderStack.isNotEmpty()) {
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
                                    onClick = { folderStack = folderStack.dropLast(1) },
                                )
                            }
                            folders.forEach { folder ->
                                val innerAudioCount = AsmrSubtitleMatcher.collectAudios(folder.children).size
                                val innerSubCount = AsmrSubtitleMatcher.collectSubtitles(folder.children).size
                                ArrowPreference(
                                    title = folder.title,
                                    summary = buildList {
                                        if (innerAudioCount > 0) add("$innerAudioCount 条音频")
                                        if (innerSubCount > 0) add("$innerSubCount 个字幕")
                                    }.joinToString(" · ").ifBlank { null },
                                    startAction = {
                                        Icon(
                                            imageVector = folderIcon,
                                            contentDescription = null,
                                            modifier = Modifier.size(22.dp),
                                            tint = MiuixTheme.colorScheme.primary,
                                        )
                                    },
                                    onClick = { folderStack = folderStack + folder },
                                )
                            }
                            audios.forEachIndexed { index, audio ->
                                val uri = asmrTrackUri(work.id, audio.hash)
                                val isPlayingThis = uri == currentTrackContentUri
                                val sub = matchedSubtitles[audio.hash]
                                val resumeMs = app.asmrStore.resumePositionMs(uri)
                                val summary = buildList {
                                    if (audio.durationSeconds > 0L) add(formatAsmrTime(audio.durationSeconds))
                                    if (sub != null) add(stringResource(R.string.asmr_detail_subtitle_matched))
                                    if (resumeMs > 0L) add("续播 ${formatAsmrTime(resumeMs / 1000L)}")
                                }.joinToString(" · ").ifBlank { null }
                                BasicComponent(
                                    title = audio.title,
                                    summary = summary,
                                    startAction = {
                                        Icon(
                                            imageVector = if (isPlayingThis) playIcon else audioIcon,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = if (isPlayingThis) {
                                                MiuixTheme.colorScheme.primary
                                            } else {
                                                MiuixTheme.colorScheme.onSurfaceVariantActions
                                            },
                                        )
                                    },
                                    onClick = {
                                        val queueTracks = buildMusicTracks(audios)
                                        val startPos = if (resumeMs > 0L) resumeMs else androidx.media3.common.C.TIME_UNSET
                                        onPlayTracks(queueTracks, index, startPos)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (scriptDocs.isNotEmpty()) {
                item(key = "asmr_scripts_title") {
                    SmallTitle(text = stringResource(R.string.asmr_alist_scripts_title))
                }
                item(key = "asmr_scripts_card") {
                    PageCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp),
                    ) {
                        scriptDocs.forEach { doc ->
                            val isPdf = doc.title.endsWith(".pdf", ignoreCase = true)
                            ArrowPreference(
                                title = doc.title,
                                summary = listOfNotNull(
                                    if (isPdf) "PDF 台本" else "文本台本",
                                    doc.folderPath.takeIf { it.isNotBlank() },
                                ).joinToString(" · "),
                                startAction = {
                                    Icon(
                                        imageVector = docIcon,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                        tint = MiuixTheme.colorScheme.primary,
                                    )
                                },
                                onClick = {
                                    val targetUri = currentTrackContentUri?.takeIf { it.startsWith("asmr://track/${work.id}/") }
                                        ?: audios.firstOrNull()?.let { asmrTrackUri(work.id, it.hash) }
                                    onOpenScript(
                                        AsmrScriptDocumentRequest(
                                            title = doc.title,
                                            isPdf = isPdf,
                                            directUrl = doc.streamUrl,
                                            bindTargetUri = targetUri,
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }
            }

            if (subtitles.isNotEmpty()) {
                item(key = "asmr_subs_title") {
                    SmallTitle(text = stringResource(R.string.asmr_detail_subtitles_title))
                }
                item(key = "asmr_subs_card") {
                    PageCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp),
                    ) {
                        subtitles.forEach { sub ->
                            BasicComponent(
                                title = sub.title,
                                summary = sub.folderPath.takeIf { it.isNotBlank() },
                                startAction = {
                                    Icon(
                                        imageVector = subIcon,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                        tint = MiuixTheme.colorScheme.primary,
                                    )
                                },
                                onClick = {
                                    val targetUri = currentTrackContentUri?.takeIf { it.startsWith("asmr://track/${work.id}/") }
                                        ?: audios.firstOrNull()?.let { asmrTrackUri(work.id, it.hash) }
                                    if (targetUri != null) {
                                        app.asmrStore.updateTrackSubtitle(targetUri, sub.streamUrl, sub.title)
                                        onSubtitleChanged(targetUri)
                                        Toast.makeText(context, boundFormat.format(sub.title), Toast.LENGTH_SHORT).show()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun collectScriptDocs(nodes: List<AsmrTrackNode>): List<AsmrTrackNode.OtherFile> {
    val out = mutableListOf<AsmrTrackNode.OtherFile>()
    fun walk(list: List<AsmrTrackNode>) {
        for (node in list) {
            when (node) {
                is AsmrTrackNode.Folder -> walk(node.children)
                is AsmrTrackNode.OtherFile -> out.add(node)
                is AsmrTrackNode.Text -> {
                    if (!AsmrSubtitleMatcher.isSubtitleFileName(node.title)) {
                        out.add(AsmrTrackNode.OtherFile(node.title, node.hash, node.streamUrl, node.folderPath))
                    }
                }
                else -> Unit
            }
        }
    }
    walk(nodes)
    return out
}
