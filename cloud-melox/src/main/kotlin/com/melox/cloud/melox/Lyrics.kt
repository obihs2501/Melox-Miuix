package com.melox.cloud.melox

import com.melox.cloud.api.CloudAuthRepository
import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import com.melox.cloud.api.CloudLine
import com.melox.cloud.api.CloudLyricProvider
import com.melox.cloud.api.CloudLyrics
import com.melox.cloud.api.CloudWord
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/** Public cover hints are process-local and never become queue attributes. */
internal class ArtworkHints {
    private val covers = LinkedHashMap<Long, String>()

    @Synchronized fun remember(id: Long, url: String) {
        if (id <= 0 || !url.startsWith("https://") || url.length > 2048 || '?' in url) return
        covers[id] = url
        if (covers.size > 512) covers.remove(covers.keys.first())
    }

    @Synchronized operator fun get(id: Long): String? = covers[id]
}

internal class Lyrics(
    private val api: NeteaseApi,
    private val auth: CloudAuthRepository,
    private val artworkHints: ArtworkHints = ArtworkHints(),
) : CloudLyricProvider {

    override suspend fun lyrics(trackId: Long): CloudLyrics {
        val response = api.call(
            path = LYRIC_PATH,
            params = mapOf(
                "id" to trackId.toString(),
                "cp" to "false",
                "tv" to "0",
                "lv" to "0",
                "rv" to "0",
                "kv" to "0",
                "yv" to "0",
                "ytv" to "0",
                "yrv" to "0",
            ),
            revision = auth.state.value.revision,
        )
        ensureOk(response)
        return parseLyricsResponse(response)
    }

    override suspend fun artwork(trackId: Long): String? {
        artworkHints[trackId]?.let { return it }
        val descriptors = JSONArray().put(JSONObject().put("id", trackId)).toString()
        val response = api.call(
            path = SONG_DETAIL_PATH,
            params = mapOf("c" to descriptors),
            revision = auth.state.value.revision,
        )
        ensureOk(response)
        return parseArtwork(response, trackId)?.also { artworkHints.remember(trackId, it) }
    }

    private fun parseLyricsResponse(response: JSONObject): CloudLyrics {
        val yrc = section(response, "yrc")
        val lrc = section(response, "lrc")
        val translatedYrc = section(response, "ytlrc")
        val translatedLrc = section(response, "tlyric")
        val romanizedYrc = section(response, "yromalrc")
        val romanizedLrc = section(response, "romalrc")

        val yrcLines = parseYrc(yrc)
        val lrcLines = parseLrc(lrc)
        val primary = if (yrcLines.isNotEmpty()) yrcLines else lrcLines
        if (primary.isEmpty()) {
            // Some responses put plain, untimed text in the field named "lyric".
            // Keep the words, but never manufacture a playback timeline for them.
            val plain = lrc.lineSequence()
                .map(String::trim)
                .filter { it.isNotBlank() && !it.startsWith('[') && !it.startsWith('<') }
                .filterNot { isPlaceholder(it) }
                .map { CloudLine(startMs = null, text = it) }
                .toList()
            return CloudLyrics(lines = plain)
        }

        val hasYrc = yrcLines.isNotEmpty()
        val alignedTranslations = alignTranslations(
            primary = primary,
            lrcLines = lrcLines,
            translatedYrc = translatedYrc,
            translatedLrc = translatedLrc,
            hasYrc = hasYrc,
        )
        val alignedRomanizations = alignSecondary(
            primary,
            selectSecondary(romanizedYrc, romanizedLrc, hasYrc),
        )

        val keptIndices = primary.indices.filterNot { isPlaceholder(primary[it].text) }
        val lines = keptIndices.map { primary[it] }
        val translation = keptIndices.mapNotNull { index ->
            alignedTranslations.getOrNull(index)?.let { annotation(primary[index], it) }
        }
        val romanization = keptIndices.mapNotNull { index ->
            alignedRomanizations.getOrNull(index)?.let { annotation(primary[index], it) }
        }
        return CloudLyrics(
            lines = lines,
            translation = translation,
            romanization = romanization,
        )
    }

    private fun parseLrc(source: String): List<CloudLine> {
        if (source.isBlank()) return emptyList()
        val result = mutableListOf<CloudLine>()
        for (raw in source.lineSequence()) {
            val matches = lrcTimestamp.findAll(raw).toList()
            if (matches.isEmpty()) continue
            val text = raw.substring(matches.last().range.last + 1).trim()
            if (text.isBlank()) continue

            for (match in matches) {
                val minutes = match.groupValues[1].toLongOrNull() ?: continue
                val timeMs = parseTimestampMs(minutes, match.groupValues[2]) ?: continue
                result += CloudLine(startMs = timeMs, text = text)
            }
        }
        return inferDurations(result.sortedBy { it.startMs })
    }

    private fun parseTimestampMs(minutes: Long, secondsField: String): Long? {
        val secondsText = secondsField.replace(':', '.')
        val dot = secondsText.indexOf('.')
        val wholeText = if (dot >= 0) secondsText.substring(0, dot) else secondsText
        val whole = wholeText.toLongOrNull() ?: return null
        val fractionText = if (dot >= 0) secondsText.substring(dot + 1) else ""
        val millis = when {
            fractionText.isEmpty() -> 0L
            fractionText.length <= 3 -> fractionText.padEnd(3, '0').toLongOrNull() ?: return null
            else -> fractionText.substring(0, 3).toLongOrNull() ?: return null
        }
        return minutes * 60_000L + whole * 1_000L + millis
    }

    private fun parseYrc(source: String): List<CloudLine> {
        if (source.isBlank()) return emptyList()
        val result = mutableListOf<CloudLine>()
        for (raw in source.lineSequence()) {
            val line = raw.trim()
            if (!line.startsWith('[')) continue
            if (line.startsWith("[bg:", ignoreCase = true)) continue
            val close = line.indexOf(']')
            if (close <= 1) continue

            val timing = line.substring(1, close).split(',')
            val startMs = timing.getOrNull(0)?.trim()?.toLongOrNull() ?: continue
            val durationMs = timing.getOrNull(1)?.trim()?.toLongOrNull()
            val content = line.substring(close + 1)
            val matches = yrcSyllableTiming.findAll(content).toList()

            if (matches.isEmpty()) {
                val text = content.trim()
                if (text.isBlank()) continue
                result += CloudLine(
                    startMs = startMs,
                    text = text,
                    durationMs = durationMs,
                )
                continue
            }

            val words = buildList {
                for ((index, match) in matches.withIndex()) {
                    val wordStart = match.groupValues[1].toLongOrNull() ?: continue
                    val wordDuration = match.groupValues[2].toLongOrNull() ?: continue
                    val textStart = match.range.last + 1
                    val textEnd = matches.getOrNull(index + 1)?.range?.first ?: content.length
                    if (textEnd < textStart) continue
                    val wordText = content.substring(textStart, textEnd)
                    if (wordText.isEmpty()) continue
                    add(
                        CloudWord(
                            startMs = wordStart,
                            durationMs = wordDuration.coerceAtLeast(1L),
                            text = wordText,
                        ),
                    )
                }
            }

            val text = words.joinToString("") { it.text }.trim()
            if (text.isBlank()) continue
            result += CloudLine(
                startMs = startMs,
                text = text,
                words = words,
                durationMs = durationMs,
            )
        }
        return result.sortedBy { it.startMs }
    }

    private fun alignTranslations(
        primary: List<CloudLine>,
        lrcLines: List<CloudLine>,
        translatedYrc: String,
        translatedLrc: String,
        hasYrc: Boolean,
    ): List<CloudLine?> {
        val lineTranslations = parseLrc(translatedLrc)
        if (!hasYrc) return alignTranslationTrack(primary, lineTranslations)

        val wordTranslations = parseYrc(translatedYrc).ifEmpty { parseLrc(translatedYrc) }
        val preferred = alignTranslationTrack(primary, wordTranslations)
        if (lrcLines.isEmpty()) {
            val fallback = alignTranslationTrack(primary, lineTranslations)
            return preferred.mapIndexed { index, match -> match ?: fallback.getOrNull(index) }
        }

        // Match ordinary translations against their own original timestamps first.
        val ordinary = alignTranslationTrack(lrcLines, lineTranslations)
        val indices = lrcLines.withIndex().associate { (index, line) -> line.ms() to index }
        val offset = estimateSecondaryOffset(primary, lrcLines)
        val originals = alignSecondary(primary, lrcLines)
        // When both originals have the same structure, small transcription
        // differences (e.g. "at time" vs "at times") can still share a line.
        val sameStructure = primary.size == lrcLines.size &&
            primary.indices.count { originalKey(primary[it]) == originalKey(lrcLines[it]) } * 5 >= primary.size * 4
        return preferred.mapIndexed { index, match ->
            if (match != null) return@mapIndexed match
            val original = originals.getOrNull(index) ?: return@mapIndexed null
            val partnerIndex = indices[original.ms() + offset] ?: return@mapIndexed null
            if (originalKey(primary[index]) == originalKey(original) ||
                (sameStructure && index == partnerIndex)
            ) {
                ordinary.getOrNull(partnerIndex)
            } else {
                null
            }
        }
    }

    private fun originalKey(line: CloudLine): String =
        line.text.lowercase().filter(Char::isLetterOrDigit)

    private fun alignTranslationTrack(
        primary: List<CloudLine>,
        translations: List<CloudLine>,
    ): List<CloudLine?> {
        if (translations.isEmpty()) return List(primary.size) { null }
        val byTime = translations.associateBy { it.ms() }
        val exact = primary.map { byTime[it.ms()] }
        // A shared timestamp grid is stronger evidence than a nearby line.
        if (exact.count { it != null } * 2 >= translations.size) return exact
        return alignSecondary(primary, translations)
    }

    private fun selectSecondary(yrc: String, lrc: String, hasYrc: Boolean): List<CloudLine> {
        // ytlrc and yromalrc can use LRC syntax while following the YRC timeline.
        val wordTimeline = if (hasYrc) parseYrc(yrc).ifEmpty { parseLrc(yrc) } else emptyList()
        return wordTimeline.ifEmpty { parseLrc(lrc) }
    }

    private fun alignSecondary(
        primary: List<CloudLine>,
        candidates: List<CloudLine>,
    ): List<CloudLine?> {
        if (primary.isEmpty() || candidates.isEmpty()) return List(primary.size) { null }
        val offset = estimateSecondaryOffset(primary, candidates)
        val adjusted = candidates.map { it.shiftBy(-offset) }
        val result = MutableList<CloudLine?>(primary.size) { null }
        // Merge the two time-ordered tracks. Either side can contain lines the
        // other does not (credit headers, instrumentals, untranslated verses),
        // so advance only the side that is behind.
        var target = 0
        var candidate = 0
        while (target < primary.size && candidate < adjusted.size) {
            val delta = adjusted[candidate].ms() - primary[target].ms()
            when {
                delta > ANNOTATION_TOLERANCE_MS -> target++
                delta < -ANNOTATION_TOLERANCE_MS -> candidate++
                else -> {
                    result[target] = adjusted[candidate]
                    target++
                    candidate++
                }
            }
        }
        return result
    }

    private fun estimateSecondaryOffset(
        primary: List<CloudLine>,
        candidates: List<CloudLine>,
    ): Long {
        val differences = if (primary.size == candidates.size) {
            primary.indices.map { candidates[it].ms() - primary[it].ms() }
        } else {
            // Only mutually-nearest pairs count. A leading header line without a
            // translation would otherwise pair with the first real annotation
            // and skew the median away from the true offset.
            primary.mapIndexedNotNull { targetIndex, target ->
                val candidateIndex = candidates.indices.minByOrNull {
                    abs(candidates[it].ms() - target.ms())
                } ?: return@mapIndexedNotNull null
                val reciprocalIndex = primary.indices.minByOrNull {
                    abs(primary[it].ms() - candidates[candidateIndex].ms())
                } ?: return@mapIndexedNotNull null
                if (reciprocalIndex != targetIndex) return@mapIndexedNotNull null
                (candidates[candidateIndex].ms() - target.ms())
                    .takeIf { abs(it) <= 5_000L }
            }
        }.sorted()
        return differences.getOrNull(differences.size / 2) ?: 0L
    }

    private fun CloudLine.shiftBy(deltaMs: Long): CloudLine = copy(
        startMs = startMs?.plus(deltaMs),
        words = words.map { it.copy(startMs = it.startMs + deltaMs) },
    )

    private fun annotation(primary: CloudLine, candidate: CloudLine): CloudLine? {
        val text = candidate.text.trim()
        if (text.isBlank() || text == primary.text.trim()) return null
        val primaryStart = primary.startMs
        val candidateStart = candidate.startMs
        val delta = if (primaryStart != null && candidateStart != null) {
            primaryStart - candidateStart
        } else {
            0L
        }
        return CloudLine(
            startMs = primaryStart ?: candidateStart,
            text = text,
            words = if (delta == 0L) {
                candidate.words
            } else {
                candidate.words.map { it.copy(startMs = it.startMs + delta) }
            },
            durationMs = candidate.durationMs ?: primary.durationMs,
        )
    }

    private fun inferDurations(lines: List<CloudLine>): List<CloudLine> =
        lines.mapIndexed { index, line ->
            if (line.durationMs != null) return@mapIndexed line
            val next = lines.getOrNull(index + 1)?.startMs
            val start = line.startMs ?: 0L
            val duration = next
                ?.let { (it - start).coerceAtLeast(100L) }
                ?: (line.text.length * 320L).coerceIn(2_000L, 8_000L)
            line.copy(durationMs = duration)
        }

    private fun parseArtwork(response: JSONObject, trackId: Long): String? {
        val songs = response.optJSONArray("songs") ?: return null
        for (index in 0 until songs.length()) {
            val song = songs.optJSONObject(index) ?: continue
            if (song.optLong("id", -1L) == trackId) return artworkFromSong(song)
        }
        return null
    }

    private fun artworkFromSong(song: JSONObject): String? {
        val album = song.optJSONObject("al") ?: song.optJSONObject("album")
        return sequenceOf(
            optNonBlank(album, "picUrl"),
            optNonBlank(album, "blurPicUrl"),
        )
            .mapNotNull { it }
            .map(::secureUrl)
            .firstOrNull()
    }

    private fun optNonBlank(obj: JSONObject?, key: String): String? {
        if (obj == null || obj.isNull(key)) return null
        return obj.optString(key).trim().takeIf { it.isNotEmpty() }
    }

    private fun secureUrl(url: String): String =
        if (url.startsWith("http://", ignoreCase = true)) {
            "https://" + url.substringAfter("://")
        } else {
            url
        }

    private fun section(response: JSONObject, key: String): String {
        val raw = response.opt(key) ?: return ""
        return when (raw) {
            is JSONObject -> if (raw.isNull("lyric")) "" else raw.optString("lyric").orEmpty()
            is String -> raw
            else -> ""
        }
    }

    private fun ensureOk(response: JSONObject) {
        val code = if (response.has("code") && !response.isNull("code")) {
            response.optInt("code")
        } else {
            200
        }
        if (code != 200) throw CloudException(CloudError.InvalidResponse)
    }

    private fun isPlaceholder(text: String): Boolean {
        val normalized = text.filter { it.isLetterOrDigit() }.lowercase()
        return normalized in placeholderTexts
    }

    private fun CloudLine.ms(): Long = startMs ?: 0L

    companion object {
        private const val LYRIC_PATH = "/api/song/lyric/v1"
        private const val SONG_DETAIL_PATH = "/api/v3/song/detail"
        private const val ANNOTATION_TOLERANCE_MS = 1_500L

        private val lrcTimestamp = Regex("\\[(\\d+):(\\d+(?:[.:]\\d+)?)\\]")
        private val yrcSyllableTiming = Regex("\\((\\d+),(\\d+),(\\d+)\\)")

        private val placeholderTexts = setOf(
            "此歌曲为没有填词的纯音乐请您欣赏",
            "此歌曲为没有填词的纯音乐请欣赏",
            "此歌曲為沒有填詞的純音樂請您欣賞",
            "此歌曲為沒有填詞的純音樂請欣賞",
            "此歌曲为dj舞曲请您欣赏",
            "此歌曲为没有填词的dj舞曲请您欣赏",
            "纯音乐请欣赏",
            "纯音乐请您欣赏",
            "纯音乐",
            "純音樂請欣賞",
            "純音樂請您欣賞",
            "純音樂",
            "暂无歌词",
            "暫無歌詞",
            "此歌曲暂无歌词",
            "此歌曲暫無歌詞",
        )
    }
}
