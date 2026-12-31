// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.ui.component.library

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.data.repository.LyricsRequest
import com.milu.music.model.MusicTrack
import com.milu.music.model.QueueInsertion
import com.milu.music.providers.MusicProviderRegistry
import com.milu.music.providers.account.ProviderAccountFeatures
import com.milu.music.providers.playback.ProviderMediaRef
import com.milu.music.providers.playback.ProviderPlayback
import com.milu.music.providers.playback.TrackDownloadHelper
import com.milu.music.providers.playback.parseProviderMediaUri
import com.milu.music.ui.component.BottomSheetHeaderButton
import com.milu.music.ui.component.OverlayBottomSheet
import com.milu.music.ui.component.OverlayDialog
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.viewmodel.MeloxViewModel
import kotlinx.coroutines.launch
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import com.milu.music.ui.component.OverlayDialogActions
import top.yukonga.miuix.kmp.glass.GlassCard as Card
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd

/**
 * Rich action sheet for any online provider track (QQ / Kugou Concept / Kuwo / Bodian / Bilibili).
 * Ported from AliveSmusic SongActionsSheet and AuraPlayer PlayerActionsSheet patterns.
 */
@Composable
fun OnlineTrackActionsSheet(
    track: MusicTrack?,
    onDismiss: () -> Unit,
    onAddToQueue: ((List<MusicTrack>, QueueInsertion, () -> Unit) -> Unit)? = null,
    onAddToPlaylist: ((MusicTrack) -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as? MeloxApplication
    val viewModel: MeloxViewModel = viewModel()
    val effectiveAddToQueue: (List<MusicTrack>, QueueInsertion, () -> Unit) -> Unit = onAddToQueue ?: viewModel::insertIntoQueue
    val scope = rememberCoroutineScope()
    var retained by remember { mutableStateOf<MusicTrack?>(null) }
    LaunchedEffect(track) { if (track != null) retained = track }
    val current = track ?: retained
    val ref = current?.let { parseProviderMediaUri(it.contentUri) }

    val isQq = ref is ProviderMediaRef.Qq
    val isKugou = ref is ProviderMediaRef.Kugou
    val isBili = ref is ProviderMediaRef.Bilibili
    val supportsLike = current?.let { ProviderAccountFeatures.supportsCloudFavorite(it.contentUri) } ?: false
    val supportsCloudPl = current?.let { ProviderAccountFeatures.supportsCloudPlaylists(it.contentUri) } ?: false

    var liked by remember { mutableStateOf(false) }
    var likedBusy by remember { mutableStateOf(false) }
    var infoOpen by remember { mutableStateOf(false) }
    var offsetOpen by remember { mutableStateOf(false) }
    var cloudListOpen by remember { mutableStateOf(false) }
    var cloudLists by remember { mutableStateOf<List<com.milu.music.providers.account.PlatformPlaylistOption>>(emptyList()) }
    var cloudListsLoading by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var catalog by remember { mutableStateOf<CatalogDialogState?>(null) }
    var offsetMs by remember { mutableIntStateOf(0) }
    var lyricTextCache by remember { mutableStateOf<String?>(null) }
    var localPickerOpen by remember { mutableStateOf(false) }
    var localCreateOpen by remember { mutableStateOf(false) }
    val playlistUiState by viewModel.playlistState.collectAsStateWithLifecycle()

    LaunchedEffect(current?.contentUri, track != null) {
        val selected = current ?: return@LaunchedEffect
        if (track != null) {
            if (supportsLike) {
                liked = runCatching { ProviderAccountFeatures.isCloudLiked(selected.contentUri) }.getOrDefault(false)
            }
            offsetMs = app?.lyricsRepository?.getOffsetMs(selected.contentUri)?.toInt() ?: 0
            lyricTextCache = null
        }
    }

    val toast: (String) -> Unit = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    val failText = stringResource(R.string.cloud_details_failed)
    val noLoginText = stringResource(R.string.provider_menu_not_logged_in)
    val shareTitle = stringResource(R.string.music_share)

    OverlayBottomSheet(
        show = track != null,
        enableWindowDim = true,
        progressiveBlur = true,
        headerBottomContent = {
            current?.let { selected ->
                Card(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                    MusicTrackSummary(
                        track = selected,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        artworkSize = 56.dp,
                        artworkCornerRadius = 8.dp,
                    )
                }
            }
        },
        onDismissRequest = onDismiss,
        onDismissFinished = { retained = null },
    ) { headerPadding ->
        current?.let { selected ->
            val bottomNav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .overScrollVertical(isEnabled = { true })
                    .verticalScroll(rememberScrollState())
                    .padding(headerPadding)
                    .padding(bottom = bottomNav + 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    if (supportsLike) {
                        OnlineActionRow(
                            title = stringResource(if (liked) R.string.provider_menu_unlike else R.string.provider_menu_like),
                            summary = MusicProviderRegistry.displayName(ref!!.provider),
                            onClick = {
                                if (likedBusy) return@OnlineActionRow
                                likedBusy = true
                                scope.launch {
                                    val target = !liked
                                    val result = ProviderAccountFeatures.setCloudLiked(selected.contentUri, target)
                                    likedBusy = false
                                    result.onSuccess { liked = target }.onFailure {
                                        toast(if (it.message?.contains("LOGIN") == true) noLoginText else failText)
                                    }
                                }
                            },
                        )
                    }
                    OnlineActionRow(
                        title = stringResource(R.string.music_add_to_queue),
                        onClick = {
                            effectiveAddToQueue(listOf(selected), QueueInsertion.END, {})
                            onDismiss()
                        },
                    )
                    OnlineActionRow(
                        title = stringResource(R.string.queue_play_next),
                        onClick = {
                            effectiveAddToQueue(listOf(selected), QueueInsertion.AFTER_CURRENT, {})
                            onDismiss()
                        },
                    )
                    OnlineActionRow(
                        title = stringResource(R.string.provider_menu_add_local_playlist),
                        onClick = {
                            if (onAddToPlaylist != null) {
                                onAddToPlaylist.invoke(selected)
                                onDismiss()
                            } else {
                                localPickerOpen = true
                            }
                        },
                    )
                    if (supportsCloudPl) {
                        OnlineActionRow(
                            title = if (isBili) stringResource(R.string.provider_menu_fav_bili_folder)
                            else stringResource(R.string.provider_menu_add_cloud_playlist),
                            summary = MusicProviderRegistry.displayName(ref!!.provider),
                            onClick = {
                                cloudListOpen = true
                                if (cloudLists.isEmpty()) {
                                    cloudListsLoading = true
                                    scope.launch {
                                        cloudLists = runCatching {
                                            ProviderAccountFeatures.cloudPlaylistOptions(selected.contentUri)
                                        }.getOrDefault(emptyList())
                                        cloudListsLoading = false
                                    }
                                }
                            },
                        )
                    }
                    if (!isBili) {
                        OnlineActionRow(
                            title = stringResource(
                                if (downloading) R.string.provider_menu_downloading else R.string.provider_menu_download,
                            ),
                            onClick = {
                                if (downloading) return@OnlineActionRow
                                downloading = true
                                toast(context.getString(R.string.provider_menu_downloading))
                                scope.launch {
                                    val result = TrackDownloadHelper.downloadTrack(context, selected)
                                    downloading = false
                                    result.onSuccess { name ->
                                        toast(context.getString(R.string.provider_menu_download_done, name))
                                    }.onFailure {
                                        toast(context.getString(R.string.provider_menu_download_failed))
                                    }
                                }
                            },
                        )
                    }
                }

                Card(modifier = Modifier.fillMaxWidth()) {
                    val albumText = selected.album?.takeIf { it.isNotBlank() }
                    OnlineActionRow(
                        title = stringResource(R.string.provider_menu_open_album),
                        summary = albumText,
                        onClick = {
                            if (isQq) {
                                scope.launch {
                                    val pair = runCatching { ProviderAccountFeatures.resolveQqAlbumMid(selected.contentUri) }.getOrNull()
                                    if (pair != null) {
                                        val qq = ProviderPlayback.provider(com.milu.music.providers.MusicProviderId.QQ) as? com.milu.music.providers.qq.QqWebClient
                                        val page = qq?.albumTracks(pair.first)
                                        catalog = CatalogDialogState(pair.second.ifBlank { albumText.orEmpty() }, page?.items.orEmpty())
                                    } else {
                                        openWebUrl(context, "https://www.google.com/search?q=${ProviderHttpEncode.encode(albumText.orEmpty() + " site:y.qq.com")}")
                                    }
                                }
                            } else {
                                val target = if (albumText.isNullOrBlank()) selected.title else albumText
                                openWebUrl(context, "https://www.bing.com/search?q=${ProviderHttpEncode.encode("$target ${selected.artist.orEmpty()}")}")
                            }
                        },
                    )
                    OnlineActionRow(
                        title = stringResource(R.string.provider_menu_open_artist),
                        summary = selected.artist,
                        onClick = {
                            when {
                                isQq -> scope.launch {
                                    val pair = runCatching { ProviderAccountFeatures.resolveQqSingerMid(selected.contentUri) }.getOrNull()
                                    if (pair != null) {
                                        val qq = ProviderPlayback.provider(com.milu.music.providers.MusicProviderId.QQ) as? com.milu.music.providers.qq.QqWebClient
                                        val page = qq?.singerTracks(pair.first)
                                        catalog = CatalogDialogState(pair.second, page?.items.orEmpty())
                                    } else {
                                        catalog = loadCatalogBySearch(ref?.provider, selected.artist.orEmpty(), selected.artist.orEmpty())
                                    }
                                }
                                isBili -> scope.launch {
                                    catalog = loadCatalogBySearch(ref?.provider, selected.artist.orEmpty(), selected.artist.orEmpty())
                                }
                                else -> scope.launch {
                                    catalog = loadCatalogBySearch(ref?.provider, selected.artist.orEmpty(), selected.artist.orEmpty())
                                }
                            }
                        },
                    )
                    OnlineActionRow(
                        title = stringResource(R.string.provider_menu_lyric_offset),
                        summary = stringResource(R.string.provider_menu_lyric_offset_summary, offsetMs),
                        onClick = { offsetOpen = true },
                    )
                    OnlineActionRow(
                        title = stringResource(R.string.provider_menu_copy_lyrics),
                        onClick = {
                            scope.launch {
                                val text = lyricTextCache ?: loadPlainLyrics(app, selected)?.also { lyricTextCache = it }
                                if (text.isNullOrBlank()) {
                                    toast(context.getString(R.string.provider_menu_lyrics_none))
                                } else {
                                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                                        ClipData.newPlainText("lyrics", text),
                                    )
                                    toast(context.getString(R.string.provider_menu_lyrics_copied))
                                }
                            }
                        },
                    )
                }

                Card(modifier = Modifier.fillMaxWidth()) {
                    OnlineActionRow(
                        title = stringResource(R.string.provider_menu_open_web),
                        onClick = {
                            val url = ProviderAccountFeatures.shareUrl(selected.contentUri)
                            if (url != null) openWebUrl(context, url) else toast(failText)
                        },
                    )
                    OnlineActionRow(
                        title = shareTitle,
                        onClick = {
                            val url = ProviderAccountFeatures.shareUrl(selected.contentUri)
                            if (url != null) {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, "${selected.title} - ${selected.artist.orEmpty()}\n$url")
                                }
                                runCatching { context.startActivity(Intent.createChooser(send, shareTitle)) }
                            }
                            onDismiss()
                        },
                    )
                    OnlineActionRow(
                        title = stringResource(R.string.music_song_info),
                        onClick = { infoOpen = true },
                    )
                }
            }
        }
    }

    // Info dialog
    if (infoOpen && current != null) {
        val info = ProviderAccountFeatures.shareUrl(current.contentUri)
        OverlayDialog(
            show = true,
            title = stringResource(R.string.music_song_info),
            summary = buildString {
                appendLine(current.title)
                appendLine(current.artist.orEmpty())
                appendLine(current.album.orEmpty())
                val sec = current.durationMs / 1000L
                appendLine(android.text.format.DateUtils.formatElapsedTime(sec))
                append(info.orEmpty())
            },
            onDismissRequest = { infoOpen = false },
        ) {}
    }

    // Lyric offset calibration dialog
    if (offsetOpen && current != null) {
        val offsetLabel = stringResource(R.string.provider_menu_lyric_offset_summary, offsetMs)
        OverlayDialog(
            show = true,
            title = stringResource(R.string.provider_menu_lyric_offset),
            summary = offsetLabel,
            onDismissRequest = { offsetOpen = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(-500L, -100L, 100L, 500L).forEach { delta ->
                        Button(
                            onClick = {
                                val next = (offsetMs + delta).coerceIn(-30_000L, 30_000L).toInt()
                                offsetMs = next
                                app?.lyricsRepository?.setOffsetMs(current.contentUri, next.toLong())
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(if (delta > 0) "+${delta}ms" else "${delta}ms") }
                    }
                }
                Button(
                    onClick = {
                        offsetMs = 0
                        app?.lyricsRepository?.setOffsetMs(current.contentUri, 0L)
                        offsetOpen = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) { Text(stringResource(R.string.music_reset_zero)) }
            }
        }
    }

    // Cloud playlist picker dialog
    if (cloudListOpen && current != null) {
        OverlayDialog(
            show = true,
            title = stringResource(R.string.provider_menu_add_cloud_playlist),
            summary = if (cloudListsLoading) stringResource(R.string.provider_feed_loading) else null,
            onDismissRequest = { cloudListOpen = false },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                cloudLists.forEach { option ->
                    BasicComponent(
                        title = option.title,
                        summary = option.subtitle,
                        onClick = {
                            cloudListOpen = false
                            scope.launch {
                                val res = ProviderAccountFeatures.addToCloudPlaylist(current.contentUri, option.key)
                                toast(if (res.isSuccess) context.getString(R.string.playlist_added_to, option.title) else failText)
                            }
                        },
                    )
                }
            }
        }
    }

    // Album / artist tracks dialog
    catalog?.let { state ->
        val list = state.tracks
        OverlayDialog(
            show = true,
            title = state.title,
            onDismissRequest = { catalog = null },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (list.isNotEmpty()) {
                    Button(
                        onClick = {
                            catalog = null
                            onDismiss()
                            viewModel.playTracks(list, 0)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { Text(stringResource(R.string.play_all) + " (${list.size})") }
                }
                list.forEachIndexed { index, item ->
                    BasicComponent(
                        title = item.title,
                        summary = listOf(item.artist.orEmpty(), formatShortDuration(item.durationMs)).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = {
                            catalog = null
                            onDismiss()
                            viewModel.playTracks(list, index)
                        },
                    )
                }
            }
        }
    }

    // Built-in local playlist picker when host did not supply one
    if (localPickerOpen && current != null) {
        OverlayDialog(
            show = true,
            title = stringResource(R.string.provider_menu_add_local_playlist),
            onDismissRequest = { localPickerOpen = false },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                playlistUiState.playlists.forEach { pl ->
                    BasicComponent(
                        title = pl.name,
                        summary = pl.entries.size.toString(),
                        onClick = {
                            localPickerOpen = false
                            val ok = viewModel.addTracksToPlaylist(pl.id, listOf(current))
                            toast(if (ok) context.getString(R.string.playlist_added_to, pl.name) else failText)
                        },
                    )
                }
                Button(
                    onClick = {
                        localPickerOpen = false
                        localCreateOpen = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) { Text(stringResource(R.string.provider_menu_new_playlist_title)) }
            }
        }
    }
    if (localCreateOpen && current != null) {
        val fieldState = rememberTextFieldState()
        OverlayDialog(
            show = true,
            title = stringResource(R.string.provider_menu_new_playlist_title),
            onDismissRequest = { localCreateOpen = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(
                    state = fieldState,
                    label = stringResource(R.string.provider_menu_playlist_name_label),
                    useLabelAsPlaceholder = true,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    modifier = Modifier.fillMaxWidth(),
                )
                OverlayDialogActions(
                    dismissText = stringResource(R.string.clear_queue_confirm_cancel),
                    confirmText = stringResource(R.string.clear_queue_confirm_confirm),
                    onDismiss = { localCreateOpen = false },
                    onConfirm = {
                        val name = fieldState.text.toString().trim()
                        if (name.isNotBlank()) {
                            viewModel.createPlaylist(name, listOf(current))
                            localCreateOpen = false
                            toast(context.getString(R.string.playlist_added_to, name))
                        }
                    },
                )
            }
        }
    }
}

private data class CatalogDialogState(val title: String, val tracks: List<MusicTrack>)

private object ProviderHttpEncode {
    fun encode(value: String): String = java.net.URLEncoder.encode(value, Charsets.UTF_8.name())
}

private suspend fun loadCatalogBySearch(
    provider: com.milu.music.providers.MusicProviderId?,
    query: String,
    title: String,
): CatalogDialogState {
    val target = provider ?: return CatalogDialogState(query, emptyList())
    val page = runCatching { ProviderPlayback.provider(target)?.search(query, 0, 30) }.getOrNull()
    return CatalogDialogState("$query · ${MusicProviderRegistry.displayName(target)}", page?.items.orEmpty())
}

private fun formatShortDuration(ms: Long): String {
    val sec = ms / 1000L
    return "%d:%02d".format(sec / 60L, sec % 60L)
}

@Composable
private fun OnlineActionRow(
    title: String,
    summary: String? = null,
    onClick: () -> Unit,
) {
    BasicComponent(
        title = title,
        summary = summary?.takeIf { it.isNotBlank() },
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun openWebUrl(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}

private suspend fun loadPlainLyrics(app: MeloxApplication?, track: MusicTrack): String? {
    if (app == null) return null
    val doc = runCatching {
        app.lyricsRepository.load(
            LyricsRequest(
                mediaId = track.id.toString(),
                contentUri = track.contentUri,
                fileName = null,
                folderPath = null,
                durationMs = track.durationMs,
            ),
        )
    }.getOrNull() ?: return null
    return doc.lines.mapNotNull { it.displayText.takeIf(String::isNotBlank) }.joinToString("\n").takeIf { it.isNotBlank() }
}
