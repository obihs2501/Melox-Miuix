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
    private val audioProviders = listOf(
        MusicProviderId.QQ,
        MusicProviderId.KUWO,
        MusicProviderId.BODIAN,
        MusicProviderId.KUGOU,
    )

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
        val candidatesByProvider: Map<MusicProviderId, List<MusicTrack>> = coroutineScope {
            providers.map { providerId ->
                async(Dispatchers.IO) {
                    val tracks = withTimeoutOrNull(CROSS_SEARCH_TIMEOUT_MS) {
                        runCatching {
                            ProviderPlayback.provider(providerId)?.search(query.title, 0, 10)?.items.orEmpty()
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                    providerId to tracks
                }
            }.awaitAll().toMap()
        }
        // Pick at most one best-matching track per sibling provider and try them in order.
        val rankedCandidates = ArrayList<MusicTrack>()
        for (providerId in providers) {
            val tracks = candidatesByProvider[providerId].orEmpty().filter { !it.title.isNullOrBlank() }
            if (tracks.isEmpty()) continue
            val best = if (query.artists.any { it.isNotBlank() }) {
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
                tracks.firstOrNull { it.contentUri == matched?.songmid }
            } else {
                null
            } ?: pickFallbackByTitleAndDuration(query, tracks)
            if (best != null) rankedCandidates += best
        }

        var resolved: Pair<MusicTrack, ResolvedProviderStream>? = null
        for (candidate in rankedCandidates.take(4)) {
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

    private fun pickFallbackByTitleAndDuration(
        query: LxTrackQuery,
        candidates: List<MusicTrack>,
    ): MusicTrack? {
        val target = normalizeTitle(query.title)
        if (target.isEmpty()) return null
        return candidates
            .filter { track ->
                val cand = normalizeTitle(track.title.orEmpty())
                (cand == target || (cand.isNotEmpty() && (cand.contains(target) || target.contains(cand)))) &&
                    (query.durationMs <= 0L || track.durationMs <= 0L || abs(track.durationMs - query.durationMs) <= 6_000L)
            }
            .minByOrNull { track ->
                val durationDiff = if (query.durationMs > 0L && track.durationMs > 0L) {
                    abs(track.durationMs - query.durationMs)
                } else {
                    0L
                }
                durationDiff + (if (normalizeTitle(track.title.orEmpty()) == target) 0L else 100_000L)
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
    ): List<Pair<MusicProviderId, List<MusicTrack>>> = coroutineScope {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@coroutineScope emptyList()
        val deferred = ArrayList<Pair<MusicProviderId, Deferred<List<MusicTrack>>>>()
        if (includeNetease && neteaseSearch != null) {
            deferred += MusicProviderId.NETEASE to async(Dispatchers.IO) {
                withTimeoutOrNull(CROSS_SEARCH_TIMEOUT_MS) {
                    runCatching { neteaseSearch() }.getOrDefault(emptyList())
                }.orEmpty()
            }
        }
        for (providerId in MusicProviderRegistry.order) {
            if (providerId == exclude) continue
            if (providerId == MusicProviderId.BILIBILI || providerId == MusicProviderId.NETEASE) continue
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
