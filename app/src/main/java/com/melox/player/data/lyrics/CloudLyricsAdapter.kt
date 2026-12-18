package com.melox.player.data.lyrics

import com.melox.cloud.api.CloudLine
import com.melox.cloud.api.CloudLyrics
import com.melox.player.model.LyricAuxiliaryText
import com.melox.player.model.LyricLine
import com.melox.player.model.LyricWord
import com.melox.player.model.LyricsDocument
import com.melox.player.model.LyricsFormat
import com.melox.player.model.LyricsSource
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException

private const val MAX_CLOUD_LYRIC_LINES = 10_000
private const val MAX_CLOUD_LYRIC_CHARS = 2 * 1024 * 1024
private const val DEFAULT_LINE_DURATION_MS = 5_000L
private const val DEFAULT_AGENT = "main"
private const val ANNOTATION_TOLERANCE_MS = 1_500L

/** Tracks the currently requested cloud song so late responses can be discarded by id. */
internal class LatestCloudSongGuard {
    private val latest = AtomicReference<Long?>(null)

    fun begin(songId: Long?): Long? {
        latest.set(songId)
        return songId
    }

    fun isCurrent(songId: Long): Boolean = latest.get() == songId
}

/**
 * Fetches cloud lyrics and only publishes them if [songId] is still the active request.
 * Network failures become "no lyrics"; cancellation is always preserved.
 */
internal suspend fun loadCloudLyricsDocument(
    songId: Long,
    durationMs: Long,
    guard: LatestCloudSongGuard,
    fetch: suspend (Long) -> CloudLyrics,
): LyricsDocument? {
    if (!guard.isCurrent(songId)) return null
    val lyrics = try {
        fetch(songId)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        return null
    }
    if (!guard.isCurrent(songId)) return null
    return lyrics.toLyricsDocument(durationMs)
}

/** Maps the cloud provider's native model directly onto the app's [LyricsDocument]. */
internal fun CloudLyrics.toLyricsDocument(durationMs: Long = 0L): LyricsDocument? {
    val sourceLines = lines.asSequence()
        .filter { line -> line.text.isNotBlank() || line.words.any { it.text.isNotBlank() } }
        .take(MAX_CLOUD_LYRIC_LINES)
        .toList()
    if (sourceLines.isEmpty()) return null
    val ordered = if (sourceLines.any { it.startMs != null }) {
        sourceLines.sortedWith(compareBy<CloudLine> { it.startMs ?: Long.MAX_VALUE })
    } else {
        sourceLines
    }
    val translations = alignAuxiliary(ordered, translation)
    val romanizations = alignAuxiliary(ordered, romanization)
    var remainingChars = MAX_CLOUD_LYRIC_CHARS
    val builtLines = ordered.mapIndexedNotNull { index, cloudLine ->
        val lineStartMs = cloudLine.startMs?.coerceAtLeast(0L)
        if (lineStartMs == null) {
            val text = cloudLine.text.trim().ifEmpty {
                cloudLine.words.joinToString(separator = "") { it.text }.trim()
            }
            if (text.isEmpty()) return@mapIndexedNotNull null
            if (text.length > remainingChars) return@mapIndexedNotNull null
            remainingChars -= text.length
            LyricLine(
                agent = DEFAULT_AGENT,
                startTimeMs = 0L,
                endTimeMs = 0L,
                text = text,
                words = emptyList(),
                translation = translations[index]?.text,
                translations = translations[index]?.let { listOf(LyricAuxiliaryText(it.text)) }.orEmpty(),
                romanizations = romanizations[index]?.let { listOf(LyricAuxiliaryText(it.text)) }.orEmpty(),
                hasWordTiming = false,
            )
        } else {
            val nextStartMs = ordered.getOrNull(index + 1)?.startMs?.takeIf { it > lineStartMs }
            val explicitEndMs = cloudLine.durationMs
                ?.takeIf { it > 0L }
                ?.let { lineStartMs + it }
            val provisionalWordEndMs = cloudLine.words.maxOfOrNull { word ->
                maxOf(lineStartMs, word.startMs) + word.durationMs.coerceAtLeast(1L)
            }
            val lineEndMs = when {
                explicitEndMs != null && explicitEndMs > lineStartMs -> explicitEndMs
                nextStartMs != null -> nextStartMs
                provisionalWordEndMs != null && provisionalWordEndMs > lineStartMs -> provisionalWordEndMs
                durationMs > lineStartMs -> durationMs
                else -> lineStartMs + DEFAULT_LINE_DURATION_MS
            }
            val words = buildCloudWords(cloudLine, lineStartMs, lineEndMs)
            val rawText = cloudLine.text.trim()
            val text = if (words.isEmpty()) rawText.takeIf { it.isNotEmpty() } else null
            if (text == null && words.isEmpty()) return@mapIndexedNotNull null
            val charCount = (text?.length ?: 0) + words.sumOf { it.text.length }
            if (charCount > remainingChars) return@mapIndexedNotNull null
            remainingChars -= charCount
            val translationLine = translations[index]
            val romanizationLine = romanizations[index]
            LyricLine(
                agent = DEFAULT_AGENT,
                startTimeMs = lineStartMs,
                endTimeMs = lineEndMs,
                text = text,
                words = words,
                translation = translationLine?.text,
                translations = translationLine?.let {
                    listOf(
                        LyricAuxiliaryText(
                            text = it.text,
                            words = buildCloudWords(it, lineStartMs, lineEndMs),
                        ),
                    )
                }.orEmpty(),
                romanizations = romanizationLine?.let {
                    listOf(
                        LyricAuxiliaryText(
                            text = it.text,
                            words = buildCloudWords(it, lineStartMs, lineEndMs),
                        ),
                    )
                }.orEmpty(),
                hasWordTiming = words.isNotEmpty(),
            )
        }
    }
    if (builtLines.isEmpty()) return null
    val format = if (builtLines.any { it.words.isNotEmpty() }) {
        LyricsFormat.TTML
    } else {
        LyricsFormat.LRC
    }
    return LyricsDocument(
        lines = builtLines,
        format = format,
        source = LyricsSource.SIDECAR,
    )
}

private fun buildCloudWords(
    line: CloudLine,
    lineStartMs: Long,
    lineEndMs: Long,
): List<LyricWord> {
    if (line.words.isEmpty()) return emptyList()
    val result = ArrayList<LyricWord>(line.words.size)
    line.words.forEach { word ->
        val rawText = word.text
        val visible = rawText.trim()
        if (visible.isEmpty()) {
            if (rawText.isNotEmpty() && result.isNotEmpty()) {
                val last = result.last()
                if (!last.hasTrailingSpace) {
                    result[result.lastIndex] = last.copy(hasTrailingSpace = true)
                }
            }
            return@forEach
        }
        if (rawText.firstOrNull()?.isWhitespace() == true && result.isNotEmpty()) {
            val last = result.last()
            if (!last.hasTrailingSpace) {
                result[result.lastIndex] = last.copy(hasTrailingSpace = true)
            }
        }
        val start = maxOf(lineStartMs, word.startMs)
        val duration = word.durationMs.coerceAtLeast(1L)
        val rawEnd = start + duration
        val end = if (lineEndMs > start) {
            rawEnd.coerceAtMost(lineEndMs)
        } else {
            rawEnd
        }.coerceAtLeast(start + 1L)
        result += LyricWord(
            startTimeMs = start,
            endTimeMs = end,
            text = visible,
            hasTrailingSpace = rawText.lastOrNull()?.isWhitespace() == true,
        )
    }
    return result
}

private fun alignAuxiliary(
    primary: List<CloudLine>,
    auxiliary: List<CloudLine>,
): List<CloudLine?> {
    if (primary.isEmpty() || auxiliary.isEmpty()) return List(primary.size) { null }
    val cleaned = auxiliary.mapNotNull { line ->
        val text = line.text.trim()
        if (text.isEmpty()) null else line.copy(text = text)
    }
    if (cleaned.isEmpty()) return List(primary.size) { null }
    val result = MutableList<CloudLine?>(primary.size) { null }
    val primaryTimed = primary.all { it.startMs != null }
    val auxiliaryTimed = cleaned.all { it.startMs != null }
    if (primaryTimed && auxiliaryTimed) {
        val queues = HashMap<Long, ArrayDeque<CloudLine>>()
        cleaned.forEach { line ->
            queues.getOrPut(line.startMs!!) { ArrayDeque() }.addLast(line)
        }
        var matched = 0
        primary.forEachIndexed { index, line ->
            val next = queues[line.startMs!!]?.pollFirst()
            if (next != null) {
                result[index] = next
                matched++
            }
        }
        if (matched == primary.size) return result
        if (matched > 0) {
            // Fill any remaining slots from the still-unmatched auxiliary lines in time order.
            val remaining = cleaned.filter { line ->
                result.none { it === line }
            }.sortedBy { it.startMs }
            var cursor = 0
            primary.forEachIndexed { index, line ->
                if (result[index] != null) return@forEachIndexed
                val start = line.startMs ?: return@forEachIndexed
                while (cursor < remaining.size &&
                    remaining[cursor].startMs!! < start - ANNOTATION_TOLERANCE_MS
                ) {
                    cursor++
                }
                val candidate = remaining.getOrNull(cursor)
                if (candidate != null &&
                    kotlin.math.abs(candidate.startMs!! - start) <= ANNOTATION_TOLERANCE_MS
                ) {
                    result[index] = candidate
                    cursor++
                }
            }
            return result
        }
    }
    if (primary.none { it.startMs != null } && cleaned.none { it.startMs != null }) {
        cleaned.forEachIndexed { index, line ->
            if (index < result.size) result[index] = line
        }
        return result
    }
    if (cleaned.size == primary.size) {
        cleaned.forEachIndexed { index, line -> result[index] = line }
        return result
    }
    if (primaryTimed && auxiliaryTimed) {
        val sorted = cleaned.sortedBy { it.startMs }
        var cursor = 0
        primary.forEachIndexed { index, line ->
            val start = line.startMs ?: return@forEachIndexed
            while (cursor < sorted.size && sorted[cursor].startMs!! < start - ANNOTATION_TOLERANCE_MS) {
                cursor++
            }
            val candidate = sorted.getOrNull(cursor)
            if (candidate != null &&
                kotlin.math.abs(candidate.startMs!! - start) <= ANNOTATION_TOLERANCE_MS
            ) {
                result[index] = candidate
                cursor++
            }
        }
    }
    return result
}
