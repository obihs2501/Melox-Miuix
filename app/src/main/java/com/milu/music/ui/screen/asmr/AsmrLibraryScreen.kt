package com.milu.music.ui.screen.asmr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.milu.music.MeloxApplication
import com.milu.music.R
import androidx.compose.foundation.layout.size
import com.milu.music.asmr.AsmrResumeEntry
import com.milu.music.asmr.AsmrWork
import com.milu.music.ui.component.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import com.milu.music.ui.adaptiveWindowSize
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.PageCard
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.library.PlaylistGridHorizontalPadding
import com.milu.music.ui.component.library.gridViewportWidth
import com.milu.music.ui.component.library.playlistGridColumnCount
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.screen.playlist.CloudPlaylistsMessageCard
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private enum class AsmrLibraryTab { FAVORITES, RECENT, RESUME }

@Composable
internal fun AsmrLibraryScreen(
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    onWorkClick: (AsmrWork) -> Unit,
    onAlistDirClick: (String) -> Unit,
    onResumeTrackClick: (AsmrResumeEntry) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val context = LocalContext.current
    val store = remember(context) { (context.applicationContext as MeloxApplication).asmrStore }
    val favorites by store.favorites.collectAsStateWithLifecycle()
    val alistFavDirs by store.alistFavoriteDirs.collectAsStateWithLifecycle()
    val recentWorks by store.recentWorks.collectAsStateWithLifecycle()
    val resumeEntries by store.resumeEntries.collectAsStateWithLifecycle()
    val folderIcon = remember { MiuixIcons.Symbol.Folder.toImageVector() }
    var selectedIndex by rememberSaveable { mutableIntStateOf(AsmrLibraryTab.FAVORITES.ordinal) }
    val selected = AsmrLibraryTab.entries.getOrElse(selectedIndex) { AsmrLibraryTab.FAVORITES }
    val window = adaptiveWindowSize()
    val landscape = window.width > window.height
    val direction = LocalLayoutDirection.current

    BoxWithConstraints(modifier.fillMaxSize()) {
        val columns = playlistGridColumnCount(
            landscape = landscape,
            availableWidth = contentPadding.gridViewportWidth(maxWidth, direction),
        )
        LazyColumn(
            state = listState,
            contentPadding = contentPadding.adjustPadding(
                top = { it + 12.dp },
                bottom = { it + 16.dp },
            ),
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior = scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            overscrollEffect = null,
        ) {
            item(key = "asmr_lib_tabs") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val tabs = listOf(
                        Triple(AsmrLibraryTab.FAVORITES, stringResource(R.string.asmr_library_favorites), favorites.size + alistFavDirs.size),
                        Triple(AsmrLibraryTab.RECENT, stringResource(R.string.asmr_library_recent), recentWorks.size),
                        Triple(AsmrLibraryTab.RESUME, stringResource(R.string.asmr_library_resume), resumeEntries.size),
                    )
                    tabs.forEach { (tab, label, count) ->
                        val active = tab == selected
                        val colors = if (active) {
                            CardDefaults.defaultColors(
                                color = MiuixTheme.colorScheme.primaryContainer,
                                contentColor = MiuixTheme.colorScheme.onPrimaryContainer,
                            )
                        } else {
                            CardDefaults.defaultColors()
                        }
                        PageCard(
                            modifier = Modifier.weight(1f),
                            cornerRadius = CardDefaults.CornerRadius,
                            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                            colors = colors,
                            pressFeedbackType = PressFeedbackType.Sink,
                            onClick = { selectedIndex = tab.ordinal },
                        ) {
                            Text(
                                text = label,
                                style = MiuixTheme.textStyles.body2,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) MiuixTheme.colorScheme.onPrimaryContainer else MiuixTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "$count",
                                modifier = Modifier.padding(top = 2.dp),
                                style = MiuixTheme.textStyles.footnote1,
                                color = if (active) {
                                    MiuixTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                                } else {
                                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                                },
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            when (selected) {
                AsmrLibraryTab.FAVORITES -> {
                    if (favorites.isEmpty() && alistFavDirs.isEmpty()) {
                        item(key = "asmr_fav_empty") {
                            CloudPlaylistsMessageCard(message = stringResource(R.string.asmr_library_favorites_empty))
                        }
                    } else {
                        if (alistFavDirs.isNotEmpty()) {
                            item(key = "asmr_alist_fav_title") {
                                SmallTitle(text = stringResource(R.string.asmr_alist_favorite_dirs_title))
                            }
                            item(key = "asmr_alist_fav_card") {
                                PageCard(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp)
                                        .padding(bottom = 12.dp),
                                ) {
                                    alistFavDirs.forEach { dir ->
                                        ArrowPreference(
                                            title = dir.name,
                                            summary = dir.path,
                                            startAction = {
                                                Icon(
                                                    imageVector = folderIcon,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(22.dp),
                                                    tint = MiuixTheme.colorScheme.primary,
                                                )
                                            },
                                            onClick = { onAlistDirClick(dir.path) },
                                        )
                                    }
                                }
                            }
                        }
                        if (favorites.isNotEmpty()) {
                            items(favorites.chunked(columns), key = { "fav_${it.first().id}" }) { row ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = PlaylistGridHorizontalPadding)
                                        .padding(bottom = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    row.forEach { work ->
                                        AsmrWorkCard(work = work, onClick = { onWorkClick(work) }, modifier = Modifier.weight(1f))
                                    }
                                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }

                AsmrLibraryTab.RECENT -> {
                    if (recentWorks.isEmpty()) {
                        item(key = "asmr_recent_empty") {
                            CloudPlaylistsMessageCard(message = stringResource(R.string.asmr_library_recent_empty))
                        }
                    } else {
                        items(recentWorks.chunked(columns), key = { "rec_${it.first().id}" }) { row ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = PlaylistGridHorizontalPadding)
                                    .padding(bottom = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                row.forEach { work ->
                                    AsmrWorkCard(work = work, onClick = { onWorkClick(work) }, modifier = Modifier.weight(1f))
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }

                AsmrLibraryTab.RESUME -> {
                    if (resumeEntries.isEmpty()) {
                        item(key = "asmr_resume_empty") {
                            CloudPlaylistsMessageCard(message = stringResource(R.string.asmr_library_resume_empty))
                        }
                    } else {
                        items(resumeEntries, key = { it.contentUri }) { entry ->
                            val prefix = if (entry.workId > 0L) {
                                if (entry.workId >= 1_000_000L) "RJ%08d".format(entry.workId) else "RJ%06d".format(entry.workId)
                            } else {
                                "ASMR.gay"
                            }
                            val posText = formatAsmrTime(entry.positionMs / 1000L)
                            val durText = if (entry.durationMs > 0L) " / ${formatAsmrTime(entry.durationMs / 1000L)}" else ""
                            PageCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp)
                                    .padding(bottom = 10.dp),
                            ) {
                                BasicComponent(
                                    title = entry.trackTitle.ifBlank { prefix },
                                    summary = "$prefix · 上次播至 $posText$durText",
                                    onClick = { onResumeTrackClick(entry) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun formatAsmrTime(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val hours = safe / 3600L
    val minutes = (safe % 3600L) / 60L
    val seconds = safe % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}
