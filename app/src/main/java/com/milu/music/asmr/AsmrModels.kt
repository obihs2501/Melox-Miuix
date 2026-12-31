package com.milu.music.asmr

import com.milu.music.cloud.cloudSongId
import com.milu.music.model.MusicTrack
import com.milu.music.providers.playback.isProviderMediaUri
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.math.absoluteValue

internal data class AsmrTrackRef(
    val workId: Long,
    val hash: String,
) {
    val stableTrackId: Long
        get() {
            val combined = (workId * 1_000_003L) xor hash.hashCode().toLong()
            val positive = (combined.absoluteValue % 800_000_000_000L) + 100_000_000_000L
            return -positive
        }

    val cacheKey: String
        get() = "asmr:$workId:$hash"
}

internal fun asmrTrackUri(workId: Long, hash: String): String {
    val encodedHash = URLEncoder.encode(hash, "UTF-8")
    return "asmr://track/$workId/$encodedHash"
}

internal fun String.asmrTrackRef(): AsmrTrackRef? {
    if (!startsWith("asmr://track/")) return null
    val rest = removePrefix("asmr://track/")
    val slash = rest.indexOf('/')
    if (slash <= 0 || slash >= rest.lastIndex) return null
    val workId = rest.substring(0, slash).toLongOrNull()?.takeIf { it > 0L } ?: return null
    val rawHash = rest.substring(slash + 1)
    if (rawHash.isBlank()) return null
    val hash = runCatching { URLDecoder.decode(rawHash, "UTF-8") }.getOrDefault(rawHash)
    return AsmrTrackRef(workId, hash)
}

internal fun alistTrackUri(path: String): String {
    val normalized = if (path.startsWith('/')) path else "/$path"
    val encoded = URLEncoder.encode(normalized, "UTF-8")
    return "asmr://alist/$encoded"
}

internal fun String.alistTrackPath(): String? {
    if (!startsWith("asmr://alist/")) return null
    val raw = removePrefix("asmr://alist/")
    if (raw.isBlank()) return null
    return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        .takeIf { it.isNotBlank() }
}

internal fun String.isAsmrSpaceTrack(): Boolean =
    asmrTrackRef() != null || alistTrackPath() != null

/** True for any remote track playable by the unified ExoPlayer pipeline (NetEase, ASMR, or provider media). */
internal fun String.isPlayableRemoteTrack(): Boolean =
    cloudSongId() != null || isAsmrSpaceTrack() || isProviderMediaUri()

internal fun alistStableId(path: String): Long {
    val h1 = path.hashCode().toLong()
    val h2 = path.reversed().hashCode().toLong()
    val combined = (h1 * 1_000_003L) xor h2
    val positive = (combined.absoluteValue % 700_000_000_000L) + 900_000_000_000L
    return -positive
}

internal data class AlistEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val sizeBytes: Long = 0L,
    val modified: String = "",
    val sign: String = "",
    val thumb: String = "",
) {
    val isAudio: Boolean
        get() = !isDir && name.substringAfterLast('.', "").lowercase() in ALIST_AUDIO_EXTS

    val isSubtitle: Boolean
        get() = !isDir && AsmrSubtitleMatcher.isSubtitleFileName(name)

    val isImage: Boolean
        get() = !isDir && name.substringAfterLast('.', "").lowercase() in ALIST_IMAGE_EXTS

    val isPdf: Boolean
        get() = !isDir && name.substringAfterLast('.', "").lowercase() == "pdf"

    val isPlainTextScript: Boolean
        get() = !isDir && name.substringAfterLast('.', "").lowercase() in ALIST_SCRIPT_TEXT_EXTS

    val isScriptDocument: Boolean
        get() = isPdf || isPlainTextScript
}

internal enum class AlistSortOption {
    MODIFIED_DESC,
    NAME_ASC,
    NAME_DESC,
    SIZE_DESC,
}

internal fun sortAlistEntries(
    entries: List<AlistEntry>,
    option: AlistSortOption,
): List<AlistEntry> {
    val comparator = when (option) {
        AlistSortOption.MODIFIED_DESC -> compareByDescending<AlistEntry> { it.modified }
            .thenBy { it.name.lowercase() }
        AlistSortOption.NAME_ASC -> compareBy<AlistEntry> { it.name.lowercase() }
        AlistSortOption.NAME_DESC -> compareByDescending<AlistEntry> { it.name.lowercase() }
        AlistSortOption.SIZE_DESC -> compareByDescending<AlistEntry> { it.sizeBytes }
            .thenBy { it.name.lowercase() }
    }
    return entries.sortedWith(comparator)
}

internal fun formatAlistDate(iso: String): String {
    val trimmed = iso.trim()
    if (trimmed.length < 10) return ""
    // Format `2026-09-22T15:20:17.316Z` -> `2026-09-22`
    return trimmed.substring(0, 10).takeIf { it[4] == '-' && it[7] == '-' }.orEmpty()
}

internal data class AsmrScriptDocumentRequest(
    val title: String,
    val isPdf: Boolean,
    val directUrl: String? = null,
    val alistPath: String? = null,
    val alistSign: String = "",
    val bindTargetUri: String? = null,
)

internal data class AlistFavoriteDir(
    val name: String,
    val path: String,
    val coverUrl: String = "",
)

internal data class AlistTrackRecord(
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String = "",
    val rawUrl: String = "",
    val sign: String = "",
    val subtitlePath: String? = null,
    val subtitleSign: String = "",
    val subtitleTitle: String? = null,
    val durationMs: Long = 0L,
) {
    val contentUri: String
        get() = alistTrackUri(path)

    fun toMusicTrack(): MusicTrack = MusicTrack(
        id = alistStableId(path),
        title = title,
        artist = artist.ifBlank { album }.ifBlank { null },
        album = album.ifBlank { null },
        durationMs = durationMs.coerceAtLeast(0L),
        dateAddedEpochSeconds = 0L,
        dateModifiedEpochSeconds = 0L,
        fileName = title,
        fileSizeBytes = 0L,
        contentUri = contentUri,
        titleSectionKey = "#",
        titleSortKey = title.lowercase(),
        audioPropertiesScanned = true,
    )
}

internal fun extractRjWorkId(text: String): Long? {
    val match = RJ_CODE_REGEX.find(text) ?: return null
    val digits = match.groupValues.getOrNull(1)?.trimStart('0').orEmpty()
    return digits.toLongOrNull()?.takeIf { it > 0L }
}

internal fun pickPreferredCoverImage(entries: List<AlistEntry>): AlistEntry? {
    val images = entries.filter { it.isImage }
    if (images.isEmpty()) return null
    return images.firstOrNull { img ->
        val lower = img.name.lowercase()
        "cover" in lower || "main" in lower || "folder" in lower || "封面" in lower || "thumb" in lower
    } ?: images.first()
}

internal enum class ScriptTextEncoding {
    AUTO,
    UTF8,
    SHIFT_JIS,
    GB18030,
}

/**
 * Decodes subtitle / script bytes without misidentifying Shift_JIS Japanese text as GB18030.
 * GB18030 accepts almost every two-byte sequence without throwing, so Shift_JIS must be scored
 * against GB18030 whenever valid UTF-8 decoding fails.
 */
internal fun decodeSmartTextBytes(
    bytes: ByteArray,
    hintName: String = "",
    forced: ScriptTextEncoding = ScriptTextEncoding.AUTO,
): String {
    if (bytes.isEmpty()) return ""
    when (forced) {
        ScriptTextEncoding.UTF8 -> return stripBom(String(bytes, Charsets.UTF_8))
        ScriptTextEncoding.SHIFT_JIS -> {
            val cs = runCatching { Charset.forName("MS932") }.getOrNull()
                ?: runCatching { Charset.forName("Shift_JIS") }.getOrNull()
                ?: Charsets.UTF_8
            return stripBom(String(bytes, cs))
        }
        ScriptTextEncoding.GB18030 -> {
            val cs = runCatching { Charset.forName("GB18030") }.getOrNull() ?: Charsets.UTF_8
            return stripBom(String(bytes, cs))
        }
        ScriptTextEncoding.AUTO -> Unit
    }

    // 1. Explicit BOM checks.
    if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
        return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    }
    if (bytes.size >= 2) {
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
    }

    // 2. Strict UTF-8 check first (UTF-8 multi-byte grammar is very tight).
    decodeStrict(bytes, Charsets.UTF_8)?.let { return stripBom(it) }

    // 3. Score Shift_JIS (MS932) vs GB18030 based on natural CJK/Kana readability.
    val sjisCharset = runCatching { Charset.forName("MS932") }.getOrNull()
        ?: runCatching { Charset.forName("Shift_JIS") }.getOrNull()
    val gbCharset = runCatching { Charset.forName("GB18030") }.getOrNull()

    val sjisStrict = sjisCharset?.let { decodeStrict(bytes, it) }
    val gbStrict = gbCharset?.let { decodeStrict(bytes, it) }

    if (sjisStrict != null && gbStrict == null) return stripBom(sjisStrict)
    if (gbStrict != null && sjisStrict == null) return stripBom(gbStrict)

    val sjisText = sjisStrict ?: sjisCharset?.let { String(bytes, it) }
    val gbText = gbStrict ?: gbCharset?.let { String(bytes, it) }

    if (sjisText != null && gbText != null) {
        val hintJapanese = hasKana(hintName) || extractRjWorkId(hintName) != null
        val sjisScore = scoreDecodedText(sjisText, preferJapanese = true) + (if (hintJapanese) 80 else 0)
        val gbScore = scoreDecodedText(gbText, preferJapanese = false)
        return stripBom(if (sjisScore >= gbScore) sjisText else gbText)
    }
    return stripBom(sjisText ?: gbText ?: String(bytes, Charsets.UTF_8))
}

private fun stripBom(s: String): String = s.removePrefix("\uFEFF")

private fun decodeStrict(bytes: ByteArray, charset: Charset): String? = runCatching {
    charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
}.getOrNull()

private fun hasKana(text: String): Boolean = text.any { ch ->
    ch in '\u3040'..'\u309F' || ch in '\u30A0'..'\u30FF'
}

private fun scoreDecodedText(text: String, preferJapanese: Boolean): Int {
    val sample = if (text.length > 4000) text.substring(0, 4000) else text
    var score = 0
    var kanaCount = 0
    var commonZhCount = 0
    var suspiciousCount = 0
    for (ch in sample) {
        when {
            ch == '\uFFFD' -> score -= 40
            ch.code in 0x00..0x08 || ch.code in 0x0E..0x1F -> score -= 25
            ch in '\u3041'..'\u3096' || ch in '\u30A1'..'\u30FA' || ch == 'ー' -> {
                kanaCount++
                score += if (preferJapanese) 9 else 3
            }
            ch in "。、！？「」『』（）…♪～，．：" -> score += 5
            ch in COMMON_ZH_CHARS -> {
                commonZhCount++
                score += if (preferJapanese) 2 else 6
            }
            ch in '\u4E00'..'\u9FFF' -> {
                score += 1
            }
            ch in '\uFF61'..'\uFF9F' -> {
                // Half-width katakana in decoded GB18030 or corrupted SJIS is less common in clean scripts.
                suspiciousCount++
                score -= 2
            }
            ch.code in 0x0020..0x007E || ch == '\n' || ch == '\r' || ch == '\t' -> Unit
            else -> {
                suspiciousCount++
                score -= 3
            }
        }
    }
    if (preferJapanese && kanaCount >= 6) score += 200
    if (!preferJapanese && kanaCount == 0 && commonZhCount >= 8) score += 160
    if (suspiciousCount > sample.length / 6) score -= 200
    return score
}

private const val COMMON_ZH_CHARS =
    "的一是不了在人有我他这个们中来上大为和国地到以说时要就出会可也你对生能而子那得于着下自之年过发后作里用道行所然家种事成方多经么去法学如都同现当没动面起看定天分还进好小部其些主样理心她本前开但因只从想实日军者意无力它与长把机十民第公此已工使情明性知全三又关点正业外将两高间由问很最重并物手应战向头文体政美相见被利什二等产或新己制身果加西斯月话合回特代内信表化老给世位次度门任常先海通教儿原东声提立及比员解水名真论处走义各入几口认条平系气题活尔更别打女变四神总何电数安少报才结反受目太量再感建务做接必场件计管期市直德资命山金指克许统区保至队形社便空决治展马科司五基眼书非则听白却界达光放强即像难且权思王象完设式色路记南品住告类求据程北边死张该交规万取拉格望觉术领共确传师观清今切院让识候带导争运笑飞风步改收根干造言联持组每济车亲极林服快办议往元英士证近失转夫令准布始怎呢存未远叫台单影具罗字爱击流备兵连调深商算质团红细夜学"

private val RJ_CODE_REGEX = Regex("(?i)RJ(\\d{6,9})")
private val ALIST_AUDIO_EXTS = setOf("mp3", "wav", "flac", "m4a", "aac", "ogg", "opus", "wma", "alac")
private val ALIST_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "bmp")
private val ALIST_SCRIPT_TEXT_EXTS = setOf("txt", "md")

internal data class AsmrTag(
    val id: Long,
    val name: String,
)

internal data class AsmrWork(
    val id: Long,
    val title: String,
    val circleName: String,
    val vas: List<String>,
    val tags: List<AsmrTag>,
    val coverUrl: String,
    val hasSubtitle: Boolean,
    val durationSeconds: Long,
    val release: String,
    val rating: Double,
    val dlCount: Int,
) {
    val rjCode: String
        get() = if (id >= 1_000_000L) "RJ%08d".format(id) else "RJ%06d".format(id)

    val artistSummary: String
        get() = vas.takeIf { it.isNotEmpty() }?.joinToString(" / ") ?: circleName
}

internal data class AsmrWorkPage(
    val works: List<AsmrWork>,
    val totalCount: Int,
    val page: Int,
    val pageSize: Int,
) {
    val hasMore: Boolean
        get() = page * pageSize < totalCount && works.isNotEmpty()
}

internal sealed interface AsmrTrackNode {
    val title: String

    data class Folder(
        override val title: String,
        val children: List<AsmrTrackNode>,
    ) : AsmrTrackNode

    data class Audio(
        override val title: String,
        val hash: String,
        val streamUrl: String,
        val durationSeconds: Long,
        val folderPath: String,
    ) : AsmrTrackNode

    data class Text(
        override val title: String,
        val hash: String,
        val streamUrl: String,
        val folderPath: String,
    ) : AsmrTrackNode

    data class Image(
        override val title: String,
        val hash: String,
        val streamUrl: String,
        val folderPath: String,
    ) : AsmrTrackNode

    data class OtherFile(
        override val title: String,
        val hash: String,
        val streamUrl: String,
        val folderPath: String,
    ) : AsmrTrackNode
}

internal data class AsmrSubtitleCandidate(
    val title: String,
    val hash: String,
    val streamUrl: String,
    val folderPath: String,
)

internal data class AsmrTrackRecord(
    val workId: Long,
    val hash: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String,
    val streamUrl: String,
    val subtitleUrl: String? = null,
    val subtitleTitle: String? = null,
    val durationMs: Long = 0L,
) {
    val contentUri: String
        get() = asmrTrackUri(workId, hash)

    fun toMusicTrack(): MusicTrack {
        val ref = AsmrTrackRef(workId, hash)
        return MusicTrack(
            id = ref.stableTrackId,
            title = title,
            artist = artist.ifBlank { album }.ifBlank { null },
            album = album.ifBlank { null },
            durationMs = durationMs.coerceAtLeast(0L),
            dateAddedEpochSeconds = 0L,
            dateModifiedEpochSeconds = 0L,
            fileName = title,
            fileSizeBytes = 0L,
            contentUri = contentUri,
            titleSectionKey = "#",
            titleSortKey = title.lowercase(),
            audioPropertiesScanned = true,
        )
    }
}

internal data class AsmrAccount(
    val username: String,
    val token: String,
)

internal data class AsmrResumeEntry(
    val contentUri: String,
    val workId: Long,
    val trackTitle: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long,
)

internal object AsmrSubtitleMatcher {
    private val SUBTITLE_EXTS = setOf("vtt", "srt", "lrc", "ass", "ssa")
    private val AUDIO_EXTS = setOf("mp3", "wav", "flac", "m4a", "aac", "ogg", "opus", "wma", "alac")
    private val LANG_SUFFIX_REGEX = Regex("""(?i)(?:[._\-](?:zh|chs|cht|cn|jp|ja|en|ko|bilingual|sub|cc|ai|whisper))+$""")
    private val NON_ALNUM_REGEX = Regex("""[\s\-_()（）\[\]【】'".,，、!！?？:：;；]+""")
    private val LEADING_NUMBER_REGEX = Regex("""^(?:track\s*|tr\.?\s*|no\.?\s*)?0*(\d{1,3})\b""", RegexOption.IGNORE_CASE)

    fun isSubtitleFileName(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in SUBTITLE_EXTS
    }

    fun collectSubtitles(nodes: List<AsmrTrackNode>): List<AsmrSubtitleCandidate> {
        val out = ArrayList<AsmrSubtitleCandidate>()
        fun walk(list: List<AsmrTrackNode>) {
            for (node in list) {
                when (node) {
                    is AsmrTrackNode.Folder -> walk(node.children)
                    is AsmrTrackNode.Text -> if (isSubtitleFileName(node.title)) {
                        out.add(AsmrSubtitleCandidate(node.title, node.hash, node.streamUrl, node.folderPath))
                    }
                    else -> Unit
                }
            }
        }
        walk(nodes)
        return out
    }

    fun collectAudios(nodes: List<AsmrTrackNode>): List<AsmrTrackNode.Audio> {
        val out = ArrayList<AsmrTrackNode.Audio>()
        fun walk(list: List<AsmrTrackNode>) {
            for (node in list) {
                when (node) {
                    is AsmrTrackNode.Folder -> walk(node.children)
                    is AsmrTrackNode.Audio -> out.add(node)
                    else -> Unit
                }
            }
        }
        walk(nodes)
        return out
    }

    /** Strips subtitle and embedded audio extensions (e.g. `01_intro.mp3.vtt` -> `01_intro`). */
    internal fun normalizedStem(fileName: String): String {
        var stem = fileName.trim()
        // Peel up to 2 extensions: `.vtt` then `.wav` / `.mp3`
        repeat(2) {
            val dot = stem.lastIndexOf('.')
            if (dot > 0) {
                val ext = stem.substring(dot + 1).lowercase()
                if (ext in SUBTITLE_EXTS || ext in AUDIO_EXTS) {
                    stem = stem.substring(0, dot)
                }
            }
        }
        stem = LANG_SUFFIX_REGEX.replace(stem, "")
        return NON_ALNUM_REGEX.replace(stem.lowercase(), "")
    }

    private fun leadingTrackNumber(fileName: String): Int? =
        LEADING_NUMBER_REGEX.find(fileName.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()

    private fun formatPriority(fileName: String): Int = when (fileName.substringAfterLast('.', "").lowercase()) {
        "vtt" -> 4
        "lrc" -> 3
        "srt" -> 2
        else -> 1
    }

    /**
     * Automatically matches the best subtitle candidate for each audio track in a work.
     * Returns a map of `audio.hash -> AsmrSubtitleCandidate`.
     */
    fun matchSubtitles(
        audios: List<AsmrTrackNode.Audio>,
        subtitles: List<AsmrSubtitleCandidate>,
    ): Map<String, AsmrSubtitleCandidate> {
        if (audios.isEmpty() || subtitles.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, AsmrSubtitleCandidate>()
        for (audio in audios) {
            val audioStem = normalizedStem(audio.title)
            val audioNum = leadingTrackNumber(audio.title)
            var best: AsmrSubtitleCandidate? = null
            var bestScore = 0
            for (sub in subtitles) {
                val subStem = normalizedStem(sub.title)
                val sameFolder = audio.folderPath == sub.folderPath
                var score = 0
                if (audioStem.isNotEmpty() && subStem == audioStem) {
                    score = if (sameFolder) 120 else 100
                } else if (audioStem.length >= 4 && subStem.length >= 4 &&
                    (subStem.contains(audioStem) || audioStem.contains(subStem))
                ) {
                    score = if (sameFolder) 85 else 70
                } else if (audioNum != null && leadingTrackNumber(sub.title) == audioNum) {
                    score = if (sameFolder) 60 else 45
                }
                if (score > 0) {
                    score += formatPriority(sub.title)
                    if (score > bestScore) {
                        bestScore = score
                        best = sub
                    }
                }
            }
            if (best != null) result[audio.hash] = best
        }
        return result
    }
}
