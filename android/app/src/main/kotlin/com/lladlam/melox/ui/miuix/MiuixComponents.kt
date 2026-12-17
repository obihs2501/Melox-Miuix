package com.lladlam.melox.ui.miuix

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.playback.PlaybackCommands
import com.lladlam.melox.ui.player.MeloXPlaybackUiState
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val DockPadding = PaddingValues(bottom = 152.dp)
internal fun formatTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1000L
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

@Composable
internal fun Cover(url: String?, modifier: Modifier, radius: Int = 10) {
    Box(modifier.clip(RoundedCornerShape(radius.dp)).background(MiuixTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
        Icon(rememberSymbolPainter(MiuixIcons.Symbol.Music1), contentDescription = null,
            tint = MiuixTheme.colorScheme.onSecondaryContainer.copy(alpha = .45f), modifier = Modifier.size(24.dp))
        if (!url.isNullOrBlank()) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}

@Composable
internal fun PageTitle(title: String, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 22.dp, top = 32.dp, bottom = 12.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.title1, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        action()
    }
}

@Composable
internal fun Section(title: String, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MiuixTheme.textStyles.title4, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
        if (onClick != null) Text("›", style = MiuixTheme.textStyles.title3, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
internal fun Hint(message: String, action: (() -> Unit)? = null) {
    Text(message, modifier = Modifier.fillMaxWidth().then(if (action != null) Modifier.clickable(onClick = action) else Modifier).padding(horizontal = 24.dp, vertical = 18.dp),
        color = if (action == null) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.primary)
}

@Composable
internal fun TrackInfo(name: String, subtitle: String, modifier: Modifier, color: Color = MiuixTheme.colorScheme.onSurface) {
    Column(modifier) {
        Text(name, color = color, style = MiuixTheme.textStyles.main, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
        Text(subtitle, color = color.copy(alpha = .58f), style = MiuixTheme.textStyles.body2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal fun LazyListScope.trackRows(songs: List<SearchSong>, catalog: CloudCatalog, login: () -> Unit, playlistId: Long? = null) {
    itemsIndexed(songs, key = { index, song -> "track-$index-${song.id}" }) { index, song ->
        val context = LocalContext.current
        var actions by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().animateContentSize(spring(1f, 300f))) {
            Row(Modifier.fillMaxWidth().clickable {
                PlaybackCommands.playQueue(context, songs, song.id, playlistId = playlistId, selectedOccurrence = index)
            }.padding(start = 18.dp, end = 8.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(song.artworkUrl, Modifier.size(48.dp), 8)
                Spacer(Modifier.width(12.dp))
                TrackInfo(song.name, listOf(song.artists, song.album).filter(String::isNotBlank).joinToString(" · "), Modifier.weight(1f))
                if (song.durationMs > 0) Text(formatTime(song.durationMs), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                IconButton(onClick = { actions = !actions }) { Text("⋮", style = MiuixTheme.textStyles.title3) }
            }
            if (actions) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                Text(if (catalog.liked(song.id) == true) "取消喜欢" else "喜欢", modifier = Modifier.clickable { catalog.toggleLike(song.id, login); actions = false }.padding(12.dp))
                Text("下一首播放", modifier = Modifier.clickable { PlaybackCommands.playNext(context, song); actions = false }.padding(12.dp))
                Text("加入队列", modifier = Modifier.clickable { PlaybackCommands.addToQueue(context, song); actions = false }.padding(12.dp))
            }
        }
    }
}

@Composable
internal fun MiuixMiniPlayer(state: MeloXPlaybackUiState, sheet: PlayerSheetMotion, onOpenPlayer: () -> Unit, onQueue: () -> Unit) {
    Row(sheet.miniBar().dock().height(64.dp).draggable(
        state = rememberDraggableState(sheet::drag), orientation = Orientation.Vertical, enabled = state.hasMedia,
        onDragStopped = { if (sheet.release(it)) onOpenPlayer() },
    ).clickable(onClick = onOpenPlayer).padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        AnimatedContent(Triple(state.artworkUrl, state.title, state.artist), modifier = Modifier.weight(1f).pointerInput(state) {
            var drag = 0f
            detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragEnd = {
                if (drag < -42.dp.toPx()) state.nextFromMiniPlayer()
                if (drag > 42.dp.toPx()) state.previousFromMiniPlayer()
            }) { change, delta -> change.consume(); drag += delta }
        }, label = "mini-track") { (artwork, title, artist) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Cover(artwork, Modifier.size(38.dp), 9)
                Spacer(Modifier.width(10.dp))
                TrackInfo(title.ifBlank { "弥乐" }, artist.ifBlank { if (title.isBlank()) "搜索网易云音乐" else "" }, Modifier.weight(1f))
            }
        }
        IconButton(onClick = { if (state.hasMedia) state.togglePlayPause() else onOpenPlayer() }) {
            Icon(rememberSymbolPainter(if (state.isPlaying) MiuixIcons.Symbol.Pause else MiuixIcons.Symbol.Play),
                contentDescription = if (state.isPlaying) "暂停" else "播放", modifier = Modifier.size(24.dp))
        }
        IconButton(onClick = onQueue, enabled = state.hasMedia) {
            Icon(rememberSymbolPainter(MiuixIcons.Symbol.Playlist), contentDescription = "播放队列", modifier = Modifier.size(24.dp))
        }
    }
}
