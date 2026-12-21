package com.milu.music.lx

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.milu.cloud.api.AudioQuality
import com.milu.cloud.api.CloudAudioError
import com.milu.cloud.api.CloudAudioResolver
import com.milu.cloud.api.CloudAudioResult
import com.milu.cloud.api.CloudMusicRepository
import com.milu.cloud.api.CloudTrack
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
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

    @Volatile
    private var lastGoodSourceId: String? = null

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
        // Like LX/Q-music, try the source that worked last time first so the common case
        // resolves in one request instead of walking every imported script.
        val preferredId = lastGoodSourceId
        val orderedEntries = if (preferredId == null) {
            entries
        } else {
            entries.sortedByDescending { if (it.id == preferredId) 1 else 0 }
        }
        Log.i(TAG, "LX resolve track=$trackId quality=$quality sources=${entries.size} candidates=$candidates")
        val deadline = SystemClock.elapsedRealtime() + TOTAL_RESOLVE_TIMEOUT_MS
        var previewFallback: CloudAudioResult.Stream? = null
        for (entry in orderedEntries) {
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
            val stream = CloudAudioResult.Stream(url, mapResultQuality(type, quality), headersFor(url))
            val probe = probeStream(url, detail?.durationMs ?: 0L)
            if (probe.trial) {
                Log.w(TAG, "LX resolve: ${entry.name} returned preview (${probe.detail})")
                if (previewFallback == null) previewFallback = stream
                continue
            }
            lastGoodSourceId = entry.id
            Log.i(TAG, "LX resolve ok: track=$trackId via ${entry.name} type=$type")
            return stream
        }
        if (previewFallback != null) {
            Log.w(TAG, "LX resolve: only preview available for $trackId")
            return previewFallback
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

    /**
     * Checks one imported source by initializing it and resolving a sample track.
     * Runs a forced reload so a source that previously timed out can recover.
     */
    suspend fun testSource(entry: LxSourceEntry): LxSourceHealth {
        val started = SystemClock.elapsedRealtime()
        if (entry.code.isBlank()) {
            return healthFailed("脚本内容为空", started)
        }
        val load = engine.loadScriptWithResult(entry.id, entry.name, entry.code, force = true)
        if (load is LxScriptLoadResult.Failed) return healthFailed(load.reason, started)
        val info = (load as LxScriptLoadResult.Loaded).info
        val capability = info.sources[LX_SOURCE_WY]
            ?: return healthFailed("不支持网易云音源（wy）", started)
        if (capability.actions.isNotEmpty() && capability.actions.none { it == "musicUrl" }) {
            return healthFailed("未声明 musicUrl 动作", started)
        }
        val declared = capability.qualitys.map { it.lowercase() }
        // A source is healthy only when it returns a full (non-preview) stream for a VIP
        // track. Any supported quality is accepted; try each declared quality in turn.
        val testTypes = if (declared.isEmpty()) {
            TEST_QUALITY_ORDER
        } else {
            TEST_QUALITY_ORDER.filter { it in declared }
        }
        if (testTypes.isEmpty()) return healthFailed("不支持常见音质", started)
        val detail = trackDetail(SAMPLE_TRACK_ID)
        val musicInfo = buildMusicInfo(SAMPLE_TRACK_ID, detail)
        val deadline = started + TEST_TOTAL_TIMEOUT_MS
        var lastFailure = "解析失败"
        for (type in testTypes) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining < MIN_ATTEMPT_MS) break
            val url = engine.requestUrl(
                entry.id,
                LX_SOURCE_WY,
                type,
                musicInfo,
                minOf(remaining, TEST_REQUEST_TIMEOUT_MS),
            )?.trim().orEmpty()
            if (!url.startsWith("http://", ignoreCase = true) &&
                !url.startsWith("https://", ignoreCase = true)
            ) {
                lastFailure = "解析失败（$type 无可用链接）"
                continue
            }
            val probe = probeStream(url, detail?.durationMs ?: 0L)
            if (probe.unavailable) {
                Log.w(TAG, "LX health probe failed: ${entry.name} type=$type (${probe.detail})")
                lastFailure = "链接无法访问（$type）"
                continue
            }
            if (probe.trial) {
                Log.w(TAG, "LX health preview: ${entry.name} type=$type (${probe.detail})")
                lastFailure = "仅返回试听片段（$type）"
                continue
            }
            val elapsed = SystemClock.elapsedRealtime() - started
            Log.i(TAG, "LX health ok: ${entry.name} type=$type elapsed=${elapsed}ms")
            return LxSourceHealth(
                status = LxHealthStatus.Ok,
                detail = "网易云可用 · $type · ${elapsed}ms",
                checkedAt = System.currentTimeMillis(),
            )
        }
        return healthFailed(lastFailure, started)
    }

    private data class StreamProbe(
        val trial: Boolean,
        val detail: String = "",
        val unavailable: Boolean = false,
    )

    private data class ProbeHead(val url: String, val length: Long, val contentType: String)

    /**
     * Checks whether a resolved URL serves a short preview instead of the full track.
     * Some source gateways hand back 30-45 second VIP previews; those must not stop the
     * resolver from trying the remaining sources.
     */
    private suspend fun probeStream(url: String, durationMs: Long): StreamProbe {
        if (durationMs < MIN_PROBE_DURATION_MS) return StreamProbe(false)
        val expectedBytes = (durationMs / 1000.0) * MIN_FULL_BITRATE_KBPS * 1000.0 / 8.0
        return withContext(Dispatchers.IO) {
            try {
                var head = runCatching { rangeLength(URL(url)) }.getOrNull()
                if (head == null || head.length <= 0L) {
                    head = runCatching { headWithRedirects(URL(url)) }.getOrNull() ?: head
                }
                if (head == null) {
                    Log.w(TAG, "LX probe unavailable: ${safeUrl(url)}")
                    return@withContext StreamProbe(false, "no response", unavailable = true)
                }
                val finalUrl = head.url
                val length = head.length
                val contentType = head.contentType.lowercase()
                val looksLikeErrorPage = contentType.startsWith("text/") ||
                    contentType.contains("html") ||
                    contentType.contains("json") ||
                    finalUrl.substringBefore('?').endsWith("/404")
                if (looksLikeErrorPage) {
                    Log.w(TAG, "LX probe not audio: type=$contentType url=${safeUrl(finalUrl)}")
                    return@withContext StreamProbe(false, "not audio ($contentType)", unavailable = true)
                }
                val marker = finalUrl.contains("musicrep-ts", ignoreCase = true) ||
                    finalUrl.contains("trial", ignoreCase = true)
                val tooShort = length > 0L && expectedBytes > 0.0 &&
                    length < expectedBytes * MIN_FULL_RATIO
                if (marker || tooShort) {
                    StreamProbe(
                        trial = true,
                        detail = "len=$length expected=${expectedBytes.toLong()} url=${safeUrl(finalUrl)}",
                    )
                } else {
                    Log.i(
                        TAG,
                        "LX probe ok: len=$length type=$contentType url=${safeUrl(finalUrl)}",
                    )
                    StreamProbe(false)
                }
            } catch (error: Exception) {
                Log.w(TAG, "LX probe failed: ${error.javaClass.simpleName}")
                StreamProbe(false, error.javaClass.simpleName, unavailable = true)
            }
        }
    }

    private fun headWithRedirects(url: URL): ProbeHead? {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            val conn = current.openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.requestMethod = "HEAD"
                conn.connectTimeout = PROBE_TIMEOUT_MS
                conn.readTimeout = PROBE_TIMEOUT_MS
                conn.setRequestProperty("User-Agent", LxSourceEngine.DEFAULT_USER_AGENT)
                conn.setRequestProperty("Accept", "*/*")
                if (isNetEaseHost(current.host)) conn.setRequestProperty("Referer", "https://music.163.com/")
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")
                    if (location.isNullOrBlank()) return null
                    current = URL(current, location)
                    return@repeat
                }
                if (code !in 200..299) return rangeLength(current)
                val length = conn.contentLengthLong
                val contentType = conn.contentType.orEmpty()
                if (length > 0L) return ProbeHead(current.toString(), length, contentType)
                return rangeLength(current) ?: ProbeHead(current.toString(), length, contentType)
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun rangeLength(url: URL): ProbeHead? {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            val conn = current.openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.requestMethod = "GET"
                conn.setRequestProperty("Range", "bytes=0-0")
                conn.connectTimeout = PROBE_TIMEOUT_MS
                conn.readTimeout = PROBE_TIMEOUT_MS
                conn.setRequestProperty("User-Agent", LxSourceEngine.DEFAULT_USER_AGENT)
                conn.setRequestProperty("Accept", "*/*")
                if (isNetEaseHost(current.host)) conn.setRequestProperty("Referer", "https://music.163.com/")
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")
                    if (location.isNullOrBlank()) return null
                    current = URL(current, location)
                    return@repeat
                }
                if (code !in 200..299) return null
                val contentRange = conn.getHeaderField("Content-Range")
                val length = contentRange?.substringAfterLast('/')?.toLongOrNull()
                    ?: if (code == 200) conn.contentLengthLong else -1L
                return ProbeHead(current.toString(), length, conn.contentType.orEmpty())
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun safeUrl(url: String): String = runCatching {
        val parsed = URL(url)
        "${parsed.protocol}://${parsed.host}${parsed.path.take(80)}"
    }.getOrDefault(url.take(120))

    private fun healthFailed(reason: String, started: Long): LxSourceHealth {
        val elapsed = SystemClock.elapsedRealtime() - started
        return LxSourceHealth(
            status = LxHealthStatus.Failed,
            detail = "$reason · ${elapsed}ms",
            checkedAt = System.currentTimeMillis(),
        )
    }

    private fun buildMusicInfo(trackId: Long, detail: CloudTrack?): String {
        val id = trackId.toString()
        val intervalSeconds = (detail?.durationMs ?: 0L) / 1000L
        // Mirror the legacy LX Music musicInfo shape, including the quality
        // metadata maps that some aggregate source scripts inspect.
        val types = JSONArray()
        val typesMap = JSONObject()
        for (quality in WY_QUALITIES) {
            types.put(JSONObject().put("type", quality).put("size", JSONObject.NULL))
            typesMap.put(quality, JSONObject().put("size", JSONObject.NULL))
        }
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
            .put("types", types)
            .put("_types", typesMap)
            .put("typeUrl", JSONObject())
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

    private fun isNetEaseHost(host: String?): Boolean {
        val lower = host.orEmpty().lowercase()
        return lower.endsWith("music.126.net") || lower.endsWith("music.163.com")
    }

    private fun headersFor(url: String): Map<String, String> {
        val host = Uri.parse(url).host.orEmpty().lowercase()
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = LxSourceEngine.DEFAULT_USER_AGENT
        if (isNetEaseHost(host)) {
            headers["Referer"] = "https://music.163.com/"
        }
        return headers
    }

    private companion object {
        const val TAG = "MeloxLx"
        const val LX_SOURCE_WY = "wy"
        const val DETAIL_CACHE_LIMIT = 256
        const val MIN_ATTEMPT_MS = 800L
        const val SCRIPT_REQUEST_TIMEOUT_MS = 20_000L
        const val TEST_REQUEST_TIMEOUT_MS = 20_000L
        const val TEST_TOTAL_TIMEOUT_MS = 40_000L
        const val TOTAL_RESOLVE_TIMEOUT_MS = 40_000L
        const val SAMPLE_TRACK_ID = 287398L
        val WY_QUALITIES = listOf("128k", "320k", "flac", "flac24bit")
        val TEST_QUALITY_ORDER = listOf("128k", "320k", "flac", "flac24bit", "hires", "master")
        const val MIN_PROBE_DURATION_MS = 90_000L
        const val MIN_FULL_BITRATE_KBPS = 128.0
        const val MIN_FULL_RATIO = 0.5
        const val PROBE_TIMEOUT_MS = 8_000
        const val MAX_REDIRECTS = 4
    }
}
