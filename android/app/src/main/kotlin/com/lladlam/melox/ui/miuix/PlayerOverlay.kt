package com.lladlam.melox.ui.miuix

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lladlam.melox.ui.player.AlternativeLyricsState
import com.lladlam.melox.ui.player.MeloXPlaybackUiState
import com.lladlam.melox.ui.player.rememberAlternativeLyrics
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val muted = Color.White.copy(alpha = .62f)

@Composable
internal fun PlayerOverlay(state: MeloXPlaybackUiState, visible: Boolean, queue: Boolean,
    catalog: CloudCatalog, login: () -> Unit, onQueue: (Boolean) -> Unit, onClose: () -> Unit) {
    var lyrics by rememberSaveable { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    fun back() {
        when {
            queue -> onQueue(false)
            options -> options = false
            lyrics -> lyrics = false
            else -> onClose()
        }
    }
    BackHandler(visible) { back() }
    AnimatedVisibility(visible, enter = slideInVertically(spring(1f, 300f)) { it } + fadeIn(),
        exit = slideOutVertically(spring(1f, 300f)) { it } + fadeOut()) {
        val threshold = with(androidx.compose.ui.platform.LocalDensity.current) { 100.dp.toPx() }
        var drag by remember { mutableFloatStateOf(0f) }
        var dragging by remember { mutableStateOf(false) }
        val offset by animateFloatAsState(drag, spring(1f, 300f), label = "return")
        val words = rememberAlternativeLyrics(state, active = visible && !queue)
        Box(Modifier.fillMaxSize().graphicsLayer {
            translationY = if (dragging) drag else offset
            scaleX = 1f - (translationY / size.height).coerceIn(0f, 1f) * .12f
        }.background(Color(0xff19191d)).draggable(
            state = rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) },
            orientation = Orientation.Vertical, enabled = !queue && !lyrics,
            onDragStarted = { dragging = true }, onDragStopped = { velocity ->
                dragging = false
                if (velocity > threshold * 8 || drag > threshold) { options = false; onClose() }
                drag = 0f
            },
        )) {
            Crossfade(state.artworkUrl, label = "cover-tint") { url ->
                AsyncImage(url, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.25f; scaleY = 1.25f }.blur(80.dp))
            }
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Black.copy(.47f), Color.Black.copy(.76f)))))
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp, vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { back() }) {
                        Icon(rememberSymbolPainter(if (queue) MiuixIcons.Symbol.Close1 else MiuixIcons.Symbol.ChevronBackward),
                            contentDescription = "返回", tint = Color.White, modifier = Modifier.graphicsLayer { if (!queue) rotationZ = -90f })
                    }
                    TrackInfo(if (queue) "播放队列" else state.title.ifBlank { "暂无歌曲" },
                        if (queue) "${(state.currentIndex + 1).coerceAtLeast(0)} / ${state.queue.size}" else state.artist,
                        Modifier.weight(1f).padding(horizontal = 8.dp), Color.White)
                    val id = state.mediaId?.toLongOrNull()
                    if (id != null && !queue) IconButton(onClick = { catalog.toggleLike(id, login) }) {
                        val liked = catalog.liked(id) == true
                        Text(if (liked) "♥" else "♡", color = if (liked) Color(0xffff8096) else Color.White, style = MiuixTheme.textStyles.title2)
                    }
                }
                if (queue) {
                    QueueList(state) { onQueue(false) }
                } else if (!state.hasMedia) {
                    Text("还没有正在播放的歌曲", color = muted)
                } else {
                    Crossfade(lyrics, modifier = Modifier.weight(1f), label = "lyrics") { expanded ->
                        if (expanded) LyricsList(state, words) else Artwork(state, words) { lyrics = true }
                    }
                    if (!lyrics) Transport(state)
                    if (options) {
                        Text("音量", color = muted)
                        Slider(value = state.volume.coerceIn(0f, 1f), onValueChange = { state.changeVolume(it) }, modifier = Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            listOf(15, 30, 60, 0).forEach { minutes ->
                                Action(if (minutes == 0) "取消定时" else "$minutes 分") {
                                    if (minutes == 0) state.cancelSleepTimer() else state.setSleepTimer(minutes)
                                    options = false
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Action(if (state.shuffleEnabled) "随机开" else "随机", state::toggleShuffle)
                        Action(state.repeatModeTitle, state::cycleRepeatMode)
                        Action(if (lyrics) "封面" else "歌词") { lyrics = !lyrics; options = false }
                        IconButton(onClick = { onQueue(true) }) { Icon(rememberSymbolPainter(MiuixIcons.Symbol.Playlist), "播放队列", tint = Color.White) }
                        IconButton(onClick = { options = !options }) { Icon(rememberSymbolPainter(MiuixIcons.Symbol.More), "音量与定时", tint = Color.White) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Action(label: String, action: () -> Unit) {
    Text(label, color = Color.White, style = MiuixTheme.textStyles.body2, modifier = Modifier.clickable(onClick = action).padding(vertical = 15.dp, horizontal = 5.dp))
}

@Composable
private fun Artwork(state: MeloXPlaybackUiState, words: AlternativeLyricsState, expand: () -> Unit) {
    val scale by animateFloatAsState(if (state.isPlaying) 1f else .91f, spring(1f, 300f), label = "cover-size")
    Column(Modifier.fillMaxSize().clickable(onClick = expand), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            AnimatedContent(state.artworkUrl, label = "artwork") { url ->
                Cover(url, Modifier.padding(8.dp).aspectRatio(1f).graphicsLayer { scaleX = scale; scaleY = scale }, 16)
            }
        }
        AnimatedContent(words.index, label = "preview-lyric") { index ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp)) {
                if (words.lines.isEmpty()) Text(if (words.loading) "加载歌词…" else "暂无歌词", color = muted)
                else for (line in index - 1..index + 1) Text(words.lines.getOrNull(line)?.text.orEmpty(), color = if (line == index) Color.White else muted,
                    style = MiuixTheme.textStyles.body1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun LyricsList(state: MeloXPlaybackUiState, words: AlternativeLyricsState) {
    val list = rememberLazyListState()
    LaunchedEffect(words.index, words.lines) {
        if (!words.isUnsynchronized && words.lines.isNotEmpty()) list.animateScrollToItem(words.index)
    }
    if (words.lines.isEmpty()) Text(if (words.loading) "加载歌词…" else "暂无歌词", color = muted)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = maxHeight * .35f, bottom = maxHeight * .55f)) {
            itemsIndexed(words.lines) { index, line ->
                val active = index == words.index || words.isUnsynchronized
                val alpha by animateFloatAsState(if (active) 1f else .44f, spring(1f, 300f), label = "lyric-focus")
                Column(Modifier.fillMaxWidth().clickable(enabled = !words.isUnsynchronized) { state.seekTo(line.timeMs) }
                    .graphicsLayer { this.alpha = alpha }.padding(vertical = 14.dp)) {
                    Text(line.text, style = MiuixTheme.textStyles.title2.copy(fontSize = 23.sp), color = Color.White, fontWeight = FontWeight.SemiBold)
                    line.translation?.takeIf { it.isNotBlank() }?.let { Text(it, color = muted, style = MiuixTheme.textStyles.body1) }
                }
            }
        }
    }
}

@Composable
private fun QueueList(state: MeloXPlaybackUiState, close: () -> Unit) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (state.currentIndex - 2).coerceAtLeast(0))
    LazyColumn(Modifier.fillMaxSize(), state = list) {
        itemsIndexed(state.queue) { index, entry ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (index == state.currentIndex) Color.White.copy(.14f) else Color.Transparent)
                .clickable { state.playQueueIndex(entry.index); close() }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(entry.artworkUrl, Modifier.size(48.dp), 8)
                TrackInfo(entry.title, entry.artist, Modifier.padding(start = 12.dp).weight(1f), Color.White)
                if (entry.durationMs > 0) Text(formatTime(entry.durationMs), color = muted, style = MiuixTheme.textStyles.footnote1)
            }
        }
    }
}

@Composable
private fun Transport(state: MeloXPlaybackUiState) {
    val duration = state.durationMs.coerceAtLeast(1L)
    var scrub by remember(state.mediaId) { mutableStateOf<Float?>(null) }
    val ratio = scrub ?: (state.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    Slider(value = ratio, enabled = state.durationMs > 0, onValueChange = { scrub = it }, onValueChangeFinished = {
        scrub?.let { state.seekTo((duration * it).toLong()) }; scrub = null
    }, modifier = Modifier.fillMaxWidth(), height = 8.dp, colors = SliderDefaults.sliderColors(foregroundColor = Color.White, backgroundColor = Color.White.copy(.3f)))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatTime((ratio * duration).toLong()), style = MiuixTheme.textStyles.footnote1, color = muted)
        Text(formatTime(state.durationMs), style = MiuixTheme.textStyles.footnote1, color = muted)
    }
    Row(Modifier.fillMaxWidth().height(84.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = state::previous, enabled = state.hasPrevious) { Icon(rememberSymbolPainter(MiuixIcons.Symbol.JumpPrevious), "上一首", tint = if (state.hasPrevious) Color.White else muted, modifier = Modifier.size(32.dp)) }
        IconButton(onClick = state::togglePlayPause, modifier = Modifier.size(62.dp)) {
            Icon(rememberSymbolPainter(if (state.isPlaying) MiuixIcons.Symbol.Pause else MiuixIcons.Symbol.Play), if (state.isPlaying) "暂停" else "播放", tint = Color.White, modifier = Modifier.size(46.dp))
        }
        IconButton(onClick = state::next, enabled = state.hasNext) { Icon(rememberSymbolPainter(MiuixIcons.Symbol.JumpNext), "下一首", tint = if (state.hasNext) Color.White else muted, modifier = Modifier.size(32.dp)) }
    }
}
