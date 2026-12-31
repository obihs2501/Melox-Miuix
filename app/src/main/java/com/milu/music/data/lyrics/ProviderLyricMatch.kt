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
    /** True when [artist] came from an explicit `Title - Artist` split rather than the uploader name. */
    val explicitArtist: Boolean = false,
    val variants: Set<String> = emptySet(),
)

internal const val MIN_PROVIDER_LYRIC_MATCH_SCORE = 85
internal const val MAX_PROVIDER_DURATION_DIFF_MS = 12_000L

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
        // Only prepend an explicit artist name; uploader names (UP主) pollute catalogue search.
        if (artistHint != null && artist != null) add("$title $artist")
        add(title)
    }.distinct()
    return ProviderLyricQuery(
        title = title,
        artist = artist,
        searchTexts = searchTexts,
        explicitArtist = artistHint != null,
        variants = detectVariants(original + " " + title),
    )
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

/** Version markers that change timing (Live/伴奏/翻唱/变速/DJ). */
internal fun detectVariants(raw: String): Set<String> {
    val lower = raw.lowercase(Locale.ROOT)
    val out = LinkedHashSet<String>()
    if (Regex("(?:live|现场|演唱會|演唱会| unplugged )").containsMatchIn(lower)) out += "live"
    if (Regex("(?:伴奏|纯音乐|純音樂|instrumental|karaoke|off vocal|offvocal|backing)").containsMatchIn(lower)) out += "inst"
    if (Regex("(?:翻唱|cover|原声|原聲)").containsMatchIn(lower)) out += "cover"
    if (Regex("(?:dj版|dj版| remix|remix版|慢摇|慢搖)").containsMatchIn(lower)) out += "remix"
    if (Regex("(?:变速|變速|加速|减速|減速|0\.\d+x|1\.\d+x|sped ?up|slowed)").containsMatchIn(lower)) out += "speed"
    return out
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
    val queryVariants = query.variants.ifEmpty { detectVariants(query.title) }
    var best: CloudTrack? = null
    var bestScore = Int.MIN_VALUE
    var bestDiff = Long.MAX_VALUE
    for (candidate in candidates) {
        val cTitle = normalizeLyricTitle(candidate.title)
        if (cTitle.isEmpty()) continue
        val exact = cTitle == qTitle
        val partial = !exact &&
            minOf(cTitle.length, qTitle.length) >= 2 &&
            (cTitle.contains(qTitle) || qTitle.contains(cTitle))
        if (!exact && !partial) continue

        // Candidate version must not introduce Live/伴奏/翻唱/remix variants absent from the source.
        val candidateVariants = detectVariants(candidate.title)
        if ((candidateVariants - queryVariants).isNotEmpty()) continue

        val hasDuration = durationMs > 0L && candidate.durationMs > 0L
        val diff = if (hasDuration) abs(candidate.durationMs - durationMs) else 0L
        // Strict duration window: video intros/edits make anything further than ~12s out of sync.
        if (hasDuration && diff > MAX_PROVIDER_DURATION_DIFF_MS) continue

        val names = candidate.artists.map(::normalizeLyricTitle).filter { it.isNotEmpty() }
        val artistMatched = if (qArtist != null) {
            names.any { name ->
                name == qArtist ||
                    (minOf(name.length, qArtist.length) >= 2 &&
                        (name.contains(qArtist) || qArtist.contains(name)))
            }
        } else false

        if (partial) {
            // Partial titles are only safe with exact duration agreement and matching artist.
            if (!artistMatched || (hasDuration && diff > 5_000L)) continue
        }
        if (query.explicitArtist && qArtist != null && !artistMatched) {
            // When the artist is explicitly named, require artist agreement unless duration is exact.
            if (!hasDuration || diff > 2_000L) continue
        }

        val titleScore = if (exact) 100 else 70
        val artistScore = if (artistMatched) 25 else 0
        val durationScore = when {
            !hasDuration -> 0
            diff <= 3_000L -> 25
            diff <= 6_000L -> 18
            diff <= 10_000L -> 10
            else -> 4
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
