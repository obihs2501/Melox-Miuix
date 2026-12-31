// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import com.milu.music.cloud.toMusicTrack
import com.milu.music.lx.LxCrossPlatformMatcher
import com.milu.music.lx.LxPlatformTrack
import com.milu.music.lx.LxTrackQuery
import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.MusicProviderRegistry
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Cross-platform supplement for playback and search.
 *
 * Order of precedence everywhere is: the current platform's own account first, then the same
 * recording on another platform's official client (using that platform's own logged-in account
 * when present), and only after those fail an LX custom source. When every source fails the
 * caller throws and playback advances to the next track.
 */
internal object ProviderCrossSource {
    private val defaultAudioProviders = listOf(
        MusicProviderId.QQ,
        MusicProviderId.KUWO,
        MusicProviderId.BODIAN,
        MusicProviderId.KUGOU,
    )

    /** Platforms the user enabled in settings; synced from the app settings flow. */
    @Volatile
    var enabledProviders: Set<MusicProviderId> = MusicProviderRegistry.order.toSet()

    fun isProviderEnabled(id: MusicProviderId): Boolean = id in enabledProviders

    private val audioProviders: List<MusicProviderId>
        get() = defaultAudioProviders.filter { it in enabledProviders }

    private data class MatchEntry(val track: MusicTrack?, val expiresAtMs: Long)
    private val matchCache = ConcurrentHashMap<String, MatchEntry>()

    /**
     * Finds the same recording on another provider (excluding [exclude]) and resolves it via
     * that provider's native resolver. Returns null when no confident match can be resolved.
     */
    suspend fun resolveCrossNative(
        query: LxTrackQuery,
        exclude: MusicProviderId?,
        forceRefresh: Boolean,
        resolveTrack: suspend (MusicTrack) -> ResolvedProviderStream?,
    ): ResolvedProviderStream? {
        val cacheKey = buildString {
            append(exclude?.wireName.orEmpty()).append('|').append(normalizeTitle(query.title)).append('|')
            append(query.artists.joinToString(",").lowercase()).append('|').append(query.durationMs / 1000L)
        }
        val now = System.currentTimeMillis()
        val cached = matchCache[cacheKey]?.takeIf { it.expiresAtMs > now }
        if (!forceRefresh && cached != null) {
            val cachedTrack = cached.track ?: return null
            return withTimeoutOrNull(CROSS_RESOLVE_TIMEOUT_MS) {
                runCatching { resolveTrack(cachedTrack) }.getOrNull()
            }
        }
        val providers = audioProviders.filter { it != exclude }
        val artistQuery = query.artists.firstOrNull { it.isNotBlank() }?.let { "${query.title} $it" } ?: query.title
        val candidatesByProvider: Map<MusicProviderId, List<MusicTrack>> = coroutineScope {
            providers.map { providerId ->
                async(Dispatchers.IO) {
                    val primary = withTimeoutOrNull(CROSS_SEARCH_TIMEOUT_MS) {
                        runCatching {
                            ProviderPlayback.provider(providerId)?.search(artistQuery, 0, 12)?.items.orEmpty()
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                    val merged = LinkedHashMap<String, MusicTrack>()
                    primary.forEach { merged[it.contentUri] = it }
                    if (artistQuery != query.title) {
                        val fallback = withTimeoutOrNull(CROSS_SEARCH_TIMEOUT_MS) {
                            runCatching {
                                ProviderPlayback.provider(providerId)?.search(query.title, 0, 10)?.items.orEmpty()
                            }.getOrDefault(emptyList())
                        }.orEmpty()
                        fallback.forEach { if (merged.size < 20) merged.putIfAbsent(it.contentUri, it) }
                    }
                    providerId to merged.values.toList()
                }
            }.awaitAll().toMap()
        }
        // Never substitute another singer or a cover version: only accept strict recording matches.
        val rankedCandidates = ArrayList<Pair<Long, MusicTrack>>()
        for (providerId in providers) {
            val tracks = candidatesByProvider[providerId].orEmpty().filter { !it.title.isNullOrBlank() }
            if (tracks.isEmpty()) continue
            val best: MusicTrack?
            val bestScore: Long
            if (query.artists.any { it.isNotBlank() }) {
                val mapped = tracks.map { track ->
                    LxPlatformTrack(
                        source = providerId.wireName,
                        songmid = track.contentUri,
                        name = track.title.orEmpty(),
                        singer = track.artist.orEmpty(),
                        albumName = track.album.orEmpty(),
                        durationSeconds = track.durationMs / 1000L,
                    )
                }
                val matched = LxCrossPlatformMatcher.pickBestMatch(query, mapped)
                best = tracks.firstOrNull { it.contentUri == matched?.songmid }
                bestScore = 1000L
            } else {
                best = null
                bestScore = 0L
            }
            val resolvedBest = best ?: pickStrictTitleDurationMatch(query, tracks)
            if (resolvedBest != null) {
                val durationDiff = if (query.durationMs > 0L && resolvedBest.durationMs > 0L) {
                    abs(resolvedBest.durationMs - query.durationMs)
                } else 0L
                val exactTitleBonus = if (normalizeTitle(resolvedBest.title.orEmpty()) == normalizeTitle(query.title)) 50_000L else 0L
                val priorityBias = when (providerId) {
                    MusicProviderId.KUWO -> 20_000L
                    MusicProviderId.BODIAN -> 15_000L
                    MusicProviderId.QQ -> 10_000L
                    else -> 0L
                }
                rankedCandidates += (priorityBias + exactTitleBonus - durationDiff) to resolvedBest
            }
        }
        rankedCandidates.sortByDescending { it.first }

        var resolved: Pair<MusicTrack, ResolvedProviderStream>? = null
        for ((_, candidate) in rankedCandidates.take(4)) {
            val stream = withTimeoutOrNull(CROSS_RESOLVE_TIMEOUT_MS) {
                runCatching { resolveTrack(candidate) }.getOrNull()
            }
            if (stream != null) {
                resolved = candidate to stream
                break
            }
        }
        matchCache[cacheKey] = MatchEntry(
            track = resolved?.first,
            expiresAtMs = System.currentTimeMillis() + (if (resolved != null) POSITIVE_TTL_MS else NEGATIVE_TTL_MS),
        )
        return resolved?.second
    }

    /**
     * Only used when the source track itself carries no artist metadata: require identical base
     * title, no extra version markers (karaoke/piano/children's/live/etc.) and close duration.
     */
    private fun pickStrictTitleDurationMatch(
        query: LxTrackQuery,
        candidates: List<MusicTrack>,
    ): MusicTrack? {
        if (query.artists.any { it.isNotBlank() }) return null
        val target = normalizeTitle(query.title)
        if (target.isEmpty()) return null
        return candidates
            .filter { track ->
                val rawTitle = track.title.orEmpty()
                val cand = normalizeTitle(rawTitle)
                cand == target &&
                    !LxCrossPlatformMatcher.hasUnwantedVersionMarker(query.title, rawTitle) &&
                    (query.durationMs <= 0L || track.durationMs <= 0L ||
                        abs(track.durationMs - query.durationMs) <= 3_000L)
            }
            .minByOrNull { track ->
                if (query.durationMs > 0L && track.durationMs > 0L) abs(track.durationMs - query.durationMs) else 0L
            }
    }

    private fun normalizeTitle(value: String): String =
        value.lowercase().replace(Regex("""[\s\p{Punct}（）【】《》「」『』·—_~]+"""), "")

    /** Cross-catalog search for the UI: queries sibling providers concurrently. */
    suspend fun searchOtherProviders(
        query: String,
        exclude: MusicProviderId?,
        includeNetease: Boolean = false,
        neteaseSearch: (suspend () -> List<MusicTrack>)? = null,
        perProvider: Int = 12,
        includeBilibili: Boolean = true,
    ): List<Pair<MusicProviderId, List<MusicTrack>>> = coroutineScope {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@coroutineScope emptyList()
        val deferred = ArrayList<Pair<MusicProviderId, Deferred<List<MusicTrack>>>>()
        if (includeNetease && neteaseSearch != null && isProviderEnabled(MusicProviderId.NETEASE)) {
            deferred += MusicProviderId.NETEASE to async(Dispatchers.IO) {
                withTimeoutOrNull(CROSS_SEARCH_TIMEOUT_MS) {
                    runCatching { neteaseSearch() }.getOrDefault(emptyList())
                }.orEmpty()
            }
        }
        for (providerId in MusicProviderRegistry.order) {
            if (providerId == exclude || providerId !in enabledProviders) continue
            if (providerId == MusicProviderId.BILIBILI && !includeBilibili) continue
            if (providerId == MusicProviderId.NETEASE) continue
            deferred += providerId to async(Dispatchers.IO) {
                withTimeoutOrNull(CROSS_SEARCH_TIMEOUT_MS) {
                    runCatching {
                        ProviderPlayback.provider(providerId)?.search(trimmed, 0, perProvider)?.items.orEmpty()
                    }.getOrDefault(emptyList())
                }.orEmpty()
            }
        }
        val results = deferred.map { (providerId, job) ->
            async { providerId to job.await() }
        }.awaitAll()
        results.filter { it.second.isNotEmpty() }
    }

    fun neteaseTracksToMusic(tracks: List<com.milu.cloud.api.CloudTrack>): List<MusicTrack> =
        tracks.filter { it.id > 0L }.map { it.toMusicTrack() }

    private const val CROSS_SEARCH_TIMEOUT_MS = 7_000L
    private const val CROSS_RESOLVE_TIMEOUT_MS = 8_000L
    private const val NEGATIVE_TTL_MS = 2 * 60 * 1000L
    private const val POSITIVE_TTL_MS = 30 * 60 * 1000L
}
