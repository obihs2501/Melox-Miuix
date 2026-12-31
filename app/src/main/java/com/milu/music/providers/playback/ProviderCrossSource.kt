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
    private val matcher = LxCrossPlatformMatcher()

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
        val allTracks = candidatesByProvider.values.flatten()
        val platformTracks = ArrayList<LxPlatformTrack>(allTracks.size)
        for ((_, tracks) in candidatesByProvider) {
            for (track in tracks) {
                if (track.title.isBlank()) continue
                platformTracks += LxPlatformTrack(
                    source = MusicProviderId.QQ.wireName,
                    songmid = track.contentUri,
                    name = track.title,
                    singer = track.artist.orEmpty(),
                    albumName = track.album.orEmpty(),
                    durationSeconds = track.durationMs / 1000L,
                )
            }
        }
        val matchedTrack = if (query.artists.any { it.isNotBlank() }) {
            val best = matcher.pickBestMatch(query, platformTracks)
            allTracks.firstOrNull { it.contentUri == best?.songmid }
        } else {
            null
        } ?: pickFallbackByTitleAndDuration(query, allTracks)

        val stream = if (matchedTrack != null) {
            withTimeoutOrNull(CROSS_RESOLVE_TIMEOUT_MS) {
                runCatching { resolveTrack(matchedTrack) }.getOrNull()
            }
        } else {
            null
        }
        matchCache[cacheKey] = MatchEntry(
            track = if (stream != null) matchedTrack else null,
            expiresAtMs = System.currentTimeMillis() + (if (stream != null) POSITIVE_TTL_MS else NEGATIVE_TTL_MS),
        )
        return stream
    }

    private fun pickFallbackByTitleAndDuration(
        query: LxTrackQuery,
        candidates: List<MusicTrack>,
    ): MusicTrack? {
        val target = normalizeTitle(query.title)
        if (target.isEmpty()) return null
        return candidates
            .filter { track ->
                val cand = normalizeTitle(track.title)
                (cand == target || (cand.isNotEmpty() && (cand.contains(target) || target.contains(cand)))) &&
                    (query.durationMs <= 0L || track.durationMs <= 0L || abs(track.durationMs - query.durationMs) <= 6_000L)
            }
            .minByOrNull { track ->
                val durationDiff = if (query.durationMs > 0L && track.durationMs > 0L) {
                    abs(track.durationMs - query.durationMs)
                } else {
                    0L
                }
                durationDiff + (if (normalizeTitle(track.title) == target) 0L else 100_000L)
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

    private const val CROSS_SEARCH_TIMEOUT_MS = 9_000L
    private const val CROSS_RESOLVE_TIMEOUT_MS = 12_000L
    private const val NEGATIVE_TTL_MS = 2 * 60 * 1000L
    private const val POSITIVE_TTL_MS = 30 * 60 * 1000L
}
