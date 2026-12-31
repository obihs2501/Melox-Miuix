// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProviderId

/**
 * Orders a unified multi-provider search result list so the original recording rises to the
 * top while keeping songs from every platform visible in one list.
 *
 * Ranking signals (ported in spirit from Aura/AliveSmusic unified-search heuristics):
 * - exact normalized title match beats cover-version suffixes;
 * - candidate titles carrying version markers absent from the query (钢琴版, 童声, Live, DJ, 翻唱...) are demoted;
 * - cross-provider artist consensus: when QQ / Kuwo / Kugou all return 周杰伦 for 稻香 while NetEase's
 *   copyright-limited catalogue returns cover singers, the consensus artist wins;
 * - tie-break by provider native order.
 */
internal object SearchRelevanceRanker {
    private val NON_WORD_REGEX = Regex("""[\s\p{Punct}（）【】《》「」『』·—_~…]+""")
    private val BRACKET_REGEX = Regex("""[\(（\[【][^\)）\]】]*[\)）\]】]""")

    private val COVER_VERSION_MARKERS = listOf(
        "钢琴", "童声", "翻唱", "cover", "live", "现场", "dj", "remix", "伴奏", "纯音乐",
        "吉他", "女声", "男声", "女声版", "男生版", "女生版", "合唱", "治愈", "弹唱", "车载",
        "dj版", "慢摇", "串烧", "剪辑", "片段", "铃声", "karaoke", "instrumental", "piano",
        "古典", "指弹", "尤克里里", "八音盒", "助眠", "古风版", "戏腔", "粤语版", "英语版", "日语版",
    )

    private val CANDIDATE_MARKERS = listOf("用户", "翻唱", "翻自")

    fun rank(
        query: String,
        groups: List<Pair<MusicProviderId, List<MusicTrack>>>,
    ): List<Pair<MusicProviderId, MusicTrack>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || groups.all { it.second.isEmpty() }) {
            return groups.flatMap { (p, list) -> list.map { p to it } }
        }
        val target = normalize(trimmed)
        val targetBase = normalize(BRACKET_REGEX.replace(trimmed, " "))

        // Count artists per top-ranked native/cross slots (higher weight for top slots on music platforms).
        val artistVotes = HashMap<String, Int>()
        val artistDisplay = HashMap<String, String>()
        for ((provider, list) in groups) {
            list.take(10).forEachIndexed { index, track ->
                val weight = when {
                    index == 0 -> 6
                    index in 1..2 -> 4
                    index in 3..5 -> 2
                    else -> 1
                } * (if (provider == MusicProviderId.NETEASE) 1 else 2)
                val rawArtist = track.artist.orEmpty()
                for (name in splitArtists(rawArtist)) {
                    val key = normalize(name)
                    if (key.isEmpty()) continue
                    artistVotes[key] = (artistVotes[key] ?: 0) + weight
                    artistDisplay.putIfAbsent(key, name)
                }
            }
        }
        val consensusArtistKey = artistVotes.maxByOrNull { it.value }?.takeIf { it.value >= 12 }?.key
        val consensusArtistName = consensusArtistKey?.let { artistDisplay[it] }.orEmpty()

        val scored = ArrayList<Scored>()
        groups.forEach { (provider, list) ->
            list.forEachIndexed { index, track ->
                val title = track.title.orEmpty()
                val titleNorm = normalize(title)
                val titleBase = normalize(BRACKET_REGEX.replace(title, " "))
                val exactTitle = titleNorm.isNotEmpty() && titleNorm == target
                val baseMatch = targetBase.isNotEmpty() && titleBase == targetBase
                val containsTarget = target.isNotEmpty() && (titleNorm.contains(target) || (targetBase.isNotEmpty() && titleNorm.contains(targetBase)))

                var score = when {
                    exactTitle -> 200
                    baseMatch -> 130
                    containsTarget -> 40
                    else -> -20
                }

                val lowerTitle = title.lowercase()
                val queryLower = trimmed.lowercase()
                val hasUnwantedVersion = COVER_VERSION_MARKERS.any { marker ->
                    marker in lowerTitle && marker !in queryLower
                }
                if (hasUnwantedVersion) score -= 90
                // Bracketed tags like "（童声版）" / "(Live)" that the base title check strips.
                val tagText = BRACKET_REGEX.findAll(title).joinToString(" ") { it.value }.lowercase()
                if (COVER_VERSION_MARKERS.any { it in tagText && it !in queryLower }) score -= 60

                val trackArtistKey = normalize(track.artist.orEmpty().substringBefore(" / ").substringBefore("、"))
                val artistScore = artistVotes[trackArtistKey] ?: 0
                score += artistScore.coerceAtMost(30) * 2
                if (consensusArtistKey != null && consensusArtistName.isNotEmpty()) {
                    val fullArtistNorm = normalize(track.artist.orEmpty())
                    val consensusNorm = normalize(consensusArtistName)
                    if (consensusNorm.isNotEmpty() && (fullArtistNorm == consensusNorm || fullArtistNorm.contains(consensusNorm))) {
                        score += 70
                    }
                }
                // Cover-farm singer names (e.g. 用户123456) are rarely the original artist.
                val rawArtist = track.artist.orEmpty()
                if (CANDIDATE_MARKERS.first().let { rawArtist.contains(it) } && rawArtist.any { it.isDigit() }) score -= 35

                // Prefer native platform's top hits slightly, and original music platforms over UGC compilations for exact matches.
                score -= index.coerceAtMost(10) * 2
                if (provider != MusicProviderId.BILIBILI && !track.isBilibiliVideo()) score += 8
                scored += Scored(provider, track, score, index)
            }
        }

        val sorted = scored.sortedWith(
            compareByDescending<Scored> { it.score }
                .thenBy { if (it.provider == MusicProviderId.NETEASE) 0 else 1 }
                .thenBy { it.index },
        )
        // Deduplicate identical contentUri only (same recording on different platforms is intentionally
        // shown once per platform label so the user can pick their source account).
        val seen = HashSet<String>()
        val out = ArrayList<Pair<MusicProviderId, MusicTrack>>(sorted.size)
        for (entry in sorted) {
            val key = "${entry.provider.wireName}:${entry.track.contentUri}"
            if (seen.add(key)) out += entry.provider to entry.track
        }
        return out
    }

    private data class Scored(
        val provider: MusicProviderId,
        val track: MusicTrack,
        val score: Int,
        val index: Int,
    )

    private fun MusicTrack.isBilibiliVideo(): Boolean =
        contentUri.startsWith("bilibili://") || (categoryLabel().contains("B站"))

    private fun MusicTrack.categoryLabel(): String = album.orEmpty() + " " + artist.orEmpty()

    private fun splitArtists(raw: String): List<String> =
        raw.split(Regex("""\s*(?:/|、|&|，|,|;|；|\||\\)\s*"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun normalize(value: String): String =
        NON_WORD_REGEX.replace(value.lowercase(), "")
}
