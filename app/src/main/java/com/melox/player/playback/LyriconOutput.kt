package com.melox.player.playback

import android.content.Context
import androidx.media3.common.Player
import com.melox.player.model.LyricLine
import com.melox.player.model.PlaybackQueueItem
import io.github.proify.lyricon.lyric.model.LyricWord
import io.github.proify.lyricon.lyric.model.RichLyricLine
import io.github.proify.lyricon.lyric.model.Song
import io.github.proify.lyricon.provider.LyriconFactory
import io.github.proify.lyricon.provider.LyriconProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Optional Lyricon Central output, driven by the same deck as the media session. */
internal class LyriconOutput(private val context: Context, private val scope: CoroutineScope) {
    private var provider: LyriconProvider? = null
    private var ticker: Job? = null
    private var owner: Player? = null
    private var unavailable = false

    private inline fun send(block: (LyriconProvider) -> Unit) {
        if (unavailable) return
        try {
            val current = provider ?: LyriconFactory.createProvider(context.applicationContext).also {
                provider = it
                it.autoSync = true
                it.register()
            }
            block(current)
        } catch (_: Exception) {
            unavailable = true
            release()
        } catch (_: LinkageError) {
            unavailable = true
            release()
        }
    }

    fun publish(item: PlaybackQueueItem?, lines: List<LyricLine>?) {
        if (item == null && provider == null) return
        send { output ->
            val timeline = lines.orEmpty().mapNotNull { it.lyriconLine() }
            output.player.setSong(item?.let {
                Song(id = it.mediaId, name = it.title, artist = it.artist,
                    duration = it.durationMs.coerceAtLeast(0L), lyrics = timeline)
            })
            output.player.setDisplayTranslation(lines.orEmpty().any { !it.translation.isNullOrBlank() })
            output.player.setDisplayRoma(lines.orEmpty().any { !it.romanization.isNullOrBlank() })
        }
    }

    fun sync(player: Player) {
        if (unavailable || provider == null) return
        owner = player
        send {
            it.player.setPlaybackState(player.isPlaying)
            it.player.setPosition(player.currentPosition.coerceAtLeast(0L))
        }
        if (!player.isPlaying || unavailable) {
            ticker?.cancel()
            ticker = null
        } else if (ticker?.isActive != true) {
            ticker = scope.launch {
                while (isActive) {
                    delay(500)
                    val current = owner ?: break
                    if (!current.isPlaying) break
                    send { it.player.setPosition(current.currentPosition.coerceAtLeast(0L)) }
                }
            }
        }
    }

    fun release() {
        ticker?.cancel()
        owner = null
        val output = provider ?: return
        provider = null
        runCatching { output.player.setPlaybackState(false) }
        runCatching { output.player.setSong(null) }
        runCatching { output.unregister() }
        runCatching { output.destroy() }
    }
}

internal fun LyricLine.lyriconLine(): RichLyricLine? {
    val start = startTimeMs.coerceAtLeast(0L)
    if (endTimeMs <= start || displayText.isBlank()) return null
    val syllables = words.takeIf { hasWordTiming }?.mapNotNull { word ->
        if (word.text.isEmpty()) return@mapNotNull null
        val begin = word.startTimeMs.coerceAtLeast(0L)
        val end = word.endTimeMs.coerceAtLeast(begin + 1)
        LyricWord(begin = begin, end = end, duration = end - begin,
            text = word.text + if (word.hasTrailingSpace) " " else "")
    }?.takeIf { it.isNotEmpty() }
    return RichLyricLine(begin = start, end = endTimeMs, duration = endTimeMs - start,
        text = displayText, words = syllables, translation = translation, roma = romanization)
}
