package com.melox.player.lx

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.melox.cloud.api.AudioQuality
import com.melox.cloud.api.CloudAudioError
import com.melox.cloud.api.CloudAudioResolver
import com.melox.cloud.api.CloudAudioResult
import com.melox.cloud.api.CloudMusicRepository
import com.melox.cloud.api.CloudTrack
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Resolves playback URLs through imported LX Music custom source scripts.
 * Used as the backup resolver when the official endpoint reports a restricted track.
 */
internal class LxAudioResolver(
    private val store: LxSourceStore,
    private val engine: LxSourceEngine,
    private val music: () -> CloudMusicRepository,
) : CloudAudioResolver {
    private val detailCache = ConcurrentHashMap<Long, CloudTrack>()

    override suspend fun resolve(trackId: Long, quality: AudioQuality, autoSwitch: Boolean): CloudAudioResult {
        if (trackId <= 0L) return CloudAudioResult.Failure(CloudAudioError.NoMatch)
        val entries = store.enabledSources()
        if (entries.isEmpty()) {
            Log.i(TAG, "LX resolve skipped for $trackId: no enabled sources")
            return CloudAudioResult.Failure(CloudAudioError.NoMatch)
        }
        val detail = trackDetail(trackId)
        if (detail == null) Log.w(TAG, "LX resolve for $trackId has no track metadata")
        val musicInfo = buildMusicInfo(trackId, detail)
        val candidates = qualityCandidates(quality)
        Log.i(TAG, "LX resolve track=$trackId quality=$quality sources=${entries.size} candidates=$candidates")
        val deadline = SystemClock.elapsedRealtime() + TOTAL_RESOLVE_TIMEOUT_MS
        for (entry in entries) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= MIN_ATTEMPT_MS) break
            val info = withTimeoutOrNull(remaining) {
                engine.loadScript(entry.id, entry.name, entry.code)
            }
            if (info == null) {
                Log.w(TAG, "LX resolve: script ${entry.name} unavailable or timed out")
                continue
            }
            val capability = info.sources[LX_SOURCE_WY]
            if (capability == null) {
                Log.w(TAG, "LX resolve: script ${entry.name} has no wy source (${info.sources.keys})")
                continue
            }
            if (capability.actions.isNotEmpty() && capability.actions.none { it == "musicUrl" }) {
                Log.w(TAG, "LX resolve: script ${entry.name} has no musicUrl action (${capability.actions})")
                continue
            }
            val declared = capability.qualitys.map { it.lowercase() }
            val type = if (declared.isEmpty()) {
                candidates.first()
            } else {
                candidates.firstOrNull { it in declared }
            }
            if (type == null) {
                Log.w(TAG, "LX resolve: script ${entry.name} lacks qualities $declared for $candidates")
                continue
            }
            val timeout = minOf(deadline - SystemClock.elapsedRealtime(), SCRIPT_REQUEST_TIMEOUT_MS)
            if (timeout <= MIN_ATTEMPT_MS) break
            val url = engine.requestUrl(entry.id, LX_SOURCE_WY, type, musicInfo, timeout)
                ?.trim()
                .orEmpty()
            if (!url.startsWith("http://", ignoreCase = true) &&
                !url.startsWith("https://", ignoreCase = true)
            ) {
                Log.w(TAG, "LX resolve: script ${entry.name} returned no usable url")
                continue
            }
            Log.i(TAG, "LX resolve ok: track=$trackId via ${entry.name} type=$type")
            return CloudAudioResult.Stream(url, mapResultQuality(type, quality), headersFor(url))
        }
        Log.w(TAG, "LX resolve failed for $trackId")
        return CloudAudioResult.Failure(CloudAudioError.NoMatch)
    }

    private suspend fun trackDetail(trackId: Long): CloudTrack? {
        detailCache[trackId]?.let { return it }
        val detail = try {
            music().trackDetails(trackId)
        } catch (error: Exception) {
            Log.w(TAG, "LX track detail failed for $trackId: ${error.javaClass.simpleName}")
            null
        } ?: return null
        if (detailCache.size >= DETAIL_CACHE_LIMIT) detailCache.clear()
        detailCache[trackId] = detail
        return detail
    }

    private fun buildMusicInfo(trackId: Long, detail: CloudTrack?): String {
        val id = trackId.toString()
        val intervalSeconds = (detail?.durationMs ?: 0L) / 1000L
        val info = JSONObject()
            .put("songmid", id)
            .put("songId", id)
            .put("id", id)
            .put("name", detail?.title.orEmpty())
            .put("title", detail?.title.orEmpty())
            .put("singer", detail?.artists?.joinToString(" / ").orEmpty())
            .put("artist", detail?.artists?.joinToString(" / ").orEmpty())
            .put("albumName", detail?.album.orEmpty())
            .put("album", detail?.album.orEmpty())
            .put("albumId", detail?.albumId?.toString().orEmpty())
            .put("interval", formatInterval(intervalSeconds))
            .put("duration", intervalSeconds)
            .put("img", detail?.artwork.orEmpty())
            .put("source", LX_SOURCE_WY)
        return info.toString()
    }

    private fun formatInterval(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0L)
        val minutes = safe / 60L
        val seconds = safe % 60L
        return "%02d:%02d".format(minutes, seconds)
    }

    private fun qualityCandidates(quality: AudioQuality): List<String> = when (quality) {
        AudioQuality.Standard -> listOf("128k", "320k", "flac")
        AudioQuality.High -> listOf("320k", "128k", "flac")
        AudioQuality.Lossless -> listOf("flac", "320k", "128k")
        AudioQuality.HiRes -> listOf("hires", "flac24bit", "flac", "320k", "128k")
        AudioQuality.Surround -> listOf("flac24bit", "hires", "flac", "320k", "128k")
        AudioQuality.Immersive -> listOf("flac24bit", "hires", "flac", "320k", "128k")
        AudioQuality.Master -> listOf("master", "hires", "flac24bit", "flac", "320k", "128k")
        AudioQuality.Dolby -> listOf("flac", "320k", "128k")
    }

    private fun mapResultQuality(type: String, requested: AudioQuality): AudioQuality = when (type.lowercase()) {
        "128k" -> AudioQuality.Standard
        "192k", "320k", "exhigh" -> AudioQuality.High
        "flac", "lossless" -> AudioQuality.Lossless
        "flac24bit", "hires", "24bit" -> AudioQuality.HiRes
        "master", "jymaster" -> AudioQuality.Master
        else -> requested
    }

    private fun headersFor(url: String): Map<String, String> {
        val host = Uri.parse(url).host.orEmpty().lowercase()
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = LxSourceEngine.DEFAULT_USER_AGENT
        if (host.endsWith("music.126.net") || host.endsWith("music.163.com") || host == "music.163.com") {
            headers["Referer"] = "https://music.163.com/"
        }
        return headers
    }

    private companion object {
        const val TAG = "MeloxLx"
        const val LX_SOURCE_WY = "wy"
        const val DETAIL_CACHE_LIMIT = 256
        const val MIN_ATTEMPT_MS = 800L
        const val SCRIPT_REQUEST_TIMEOUT_MS = 50_000L
        const val TOTAL_RESOLVE_TIMEOUT_MS = 65_000L
    }
}
