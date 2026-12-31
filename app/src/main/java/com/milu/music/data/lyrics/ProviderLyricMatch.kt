// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.data.lyrics

import com.milu.cloud.api.CloudTrack
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** Search query derived from a provider track's metadata for cross-catalogue lyric matching. */
internal data class ProviderLyricQuery(
    val title: String,
    val artist: String?,
    val searchTexts: List<String>,
)

internal const val MIN_PROVIDER_LYRIC_MATCH_SCORE = 85

private val LEADING_TAGS = Regex("^\\s*(?:【[^】]*】|\\[[^\\]]*]|（[^）]*）|\\([^)]*\\))\\s*")
private val TITLE_BOOK_MARKS = Regex("[《》「」『』]")
private val TITLE_SPLIT = Regex("\\s+[-–—]\\s+|\\s*[—–]\\s*")
private val TRAILING_BRACKETS = Regex("\\s*(?:\\([^)]*\\)|（[^）]*）|\\[[^\\]]*]|【[^】]*】)\\s*$")
private val EDGE_SEPARATORS = Regex("^[\\s\\-_/|·:：,，.。~～]+|[\\s\\-_/|·:：,，.。~～]+$")

/** Trailing decorations that describe a video version rather than the song itself. */
private val TRAILING_KEYWORDS = listOf(
    "official music video", "official lyric video", "official video", "official audio",
    "official mv", "music video", "lyric video", "full version", "live version",
    "remastered", "remaster", "visualizer", "中文字幕", "双语字幕", "动态歌词",
    "演唱会版", "完整版", "官方版", "现场版", "纯享版", "歌词版", "字幕版", "修复版",
    "重制版", "高音质", "1080p", "720p", "official", "version", "lyrics", "audio",
    "cover", "中字", "字幕", "歌词", "高清", "超清", "官方", "无损", "音质", "音频",
    "翻唱", "live", "full", "m/v", "mv", "4k", "hd", "ver.", "ver",
).sortedByDescending { it.length }

/**
 * Derives a song title and artist hint from a provider track (typically a Bilibili video title
 * such as `【官方 MV】Never Gonna Give You Up - Rick Astley`). Returns null for a blank title.
 */
internal fun buildProviderLyricQuery(rawTitle: String, artists: List<String>): ProviderLyricQuery? {
    val original = rawTitle.trim()
    if (original.isEmpty()) return null
    var working = original
    while (true) {
        val stripped = LEADING_TAGS.replace(working, "").trim()
        if (stripped == working || stripped.isEmpty()) break
        working = stripped
    }
    working = TITLE_BOOK_MARKS.replace(working, " ").replace(Regex("\\s+"), " ").trim()
    var title = working
    var artistHint: String? = null
    val parts = TITLE_SPLIT.split(working, limit = 2)
    if (parts.size == 2) {
        val first = cleanTitleSegment(parts[0])
        val second = cleanTitleSegment(parts[1])
        if (first.isNotEmpty() && second.isNotEmpty()) {
            title = first
            artistHint = second
        }
    }
    title = cleanTitleSegment(title)
    if (title.isEmpty()) title = cleanTitleSegment(TITLE_BOOK_MARKS.replace(original, " "))
    if (title.isEmpty()) return null
    val artist = artistHint ?: artists.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    val searchTexts = buildList {
        if (artist != null) add("$title $artist")
        add(title)
    }.distinct()
    return ProviderLyricQuery(title = title, artist = artist, searchTexts = searchTexts)
}

private fun cleanTitleSegment(raw: String): String {
    var text = raw.trim()
    var changed = true
    var guard = 0
    while (changed && guard++ < 8) {
        changed = false
        val noBracket = TRAILING_BRACKETS.replace(text, "").trim()
        if (noBracket.isNotEmpty() && noBracket != text) {
            text = noBracket
            changed = true
        }
        val noEdges = EDGE_SEPARATORS.replace(text, "").trim()
        if (noEdges != text) {
            text = noEdges
            changed = true
        }
        val lower = text.lowercase(Locale.ROOT)
        for (keyword in TRAILING_KEYWORDS) {
            if (!lower.endsWith(keyword) || lower.length <= keyword.length) continue
            val cut = text.substring(0, text.length - keyword.length)
            val boundary = cut.last().isWhitespace() || !cut.last().isLetterOrDigit() ||
                keyword.first().code >= 0x2E80
            if (!boundary) continue
            val trimmed = EDGE_SEPARATORS.replace(cut, "").trim()
            if (trimmed.isNotEmpty()) {
                text = trimmed
                changed = true
                break
            }
        }
    }
    return text.trim()
}

/** Case-, width- and punctuation-insensitive form used to compare song titles. */
internal fun normalizeLyricTitle(raw: String): String {
    val folded = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    val out = StringBuilder(folded.length)
    for (ch in folded) {
        if (ch.isLetterOrDigit()) out.append(ch)
    }
    return out.toString()
}

/**
 * Picks the best lyric catalogue candidate for [query], or null when nothing matches closely
 * enough. An exact title alone passes; a partial title needs artist or duration agreement.
 */
internal fun pickProviderLyricMatch(
    candidates: List<CloudTrack>,
    query: ProviderLyricQuery,
    durationMs: Long,
): CloudTrack? {
    val qTitle = normalizeLyricTitle(query.title)
    if (qTitle.isEmpty()) return null
    val qArtist = query.artist?.let(::normalizeLyricTitle)?.takeIf { it.isNotEmpty() }
    var best: CloudTrack? = null
    var bestScore = Int.MIN_VALUE
    var bestDiff = Long.MAX_VALUE
    for (candidate in candidates) {
        val cTitle = normalizeLyricTitle(candidate.title)
        if (cTitle.isEmpty()) continue
        val titleScore = when {
            cTitle == qTitle -> 100
            minOf(cTitle.length, qTitle.length) >= 2 && (cTitle.contains(qTitle) || qTitle.contains(cTitle)) -> 70
            else -> 0
        }
        if (titleScore == 0) continue
        val artistScore = if (qArtist != null) {
            val names = candidate.artists.map(::normalizeLyricTitle).filter { it.isNotEmpty() }
            val matched = names.any { name ->
                name == qArtist ||
                    (minOf(name.length, qArtist.length) >= 2 && (name.contains(qArtist) || qArtist.contains(name)))
            }
            if (matched) 25 else 0
        } else 0
        val hasDuration = durationMs > 0L && candidate.durationMs > 0L
        val diff = if (hasDuration) abs(candidate.durationMs - durationMs) else 0L
        val durationScore = when {
            !hasDuration -> 0
            diff <= 3_000L -> 25
            diff <= 10_000L -> 15
            diff <= 25_000L -> 5
            diff <= 45_000L -> -10
            else -> -30
        }
        val score = titleScore + artistScore + durationScore
        if (score < MIN_PROVIDER_LYRIC_MATCH_SCORE) continue
        if (score > bestScore || (score == bestScore && diff < bestDiff)) {
            best = candidate
            bestScore = score
            bestDiff = diff
        }
    }
    return best
}
