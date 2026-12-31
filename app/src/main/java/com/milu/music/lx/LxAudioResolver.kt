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
 *
 * Mirrors Q-music's resolution strategy: tries the native NetEase (`wy`) route first across
 * candidate qualities, and when a script's `wy` upstream fails or is absent, matches the same
 * recording on Kuwo (`kw`) / QQ Music (`tx`) and resolves through those routes instead.
 */
internal class LxAudioResolver(
    private val store: LxSourceStore,
    private val engine: LxSourceEngine,
    private val music: () -> CloudMusicRepository,
) : CloudAudioResolver {
    private val matcher = LxCrossPlatformMatcher()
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
        val durationMs = detail?.durationMs ?: 0L
        val wyMusicInfo = buildMusicInfo(trackId, detail)
        val query = detail?.let {
            LxTrackQuery(
                trackId = trackId,
                title = it.title,
                artists = it.artists,
                album = it.album,
                durationMs = it.durationMs,
            )
        }
        val candidates = qualityCandidates(quality)
        val perRequestCap = if (entries.size > 1) MULTI_SCRIPT_REQUEST_TIMEOUT_MS else SCRIPT_REQUEST_TIMEOUT_MS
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
        var crossPlatformMatches: Map<String, LxPlatformTrack>? = null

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

            // 1. Try direct NetEase (`wy`) route first across candidate qualities.
            val wyCapability = info.sources[LX_SOURCE_WY]
            if (wyCapability != null && wyCapability.supportsMusicUrl()) {
                val wyTypes = selectQualities(wyCapability, candidates, MAX_RESOLVE_QUALITIES_PER_PLATFORM)
                when (
                    val outcome = tryPlatformQualities(
                        entry = entry,
                        platform = LX_SOURCE_WY,
                        types = wyTypes,
                        musicInfoJson = wyMusicInfo,
                        durationMs = durationMs,
                        requestedQuality = quality,
                        deadline = deadline,
                        perRequestCap = perRequestCap,
                    )
                ) {
                    is PlatformAttempt.Full -> {
                        lastGoodSourceId = entry.id
                        Log.i(TAG, "LX resolve ok: track=$trackId via ${entry.name} platform=wy type=${outcome.type}")
                        return outcome.stream
                    }
                    is PlatformAttempt.Preview -> {
                        if (previewFallback == null) previewFallback = outcome.stream
                    }
                    is PlatformAttempt.Failed -> Unit
                }
            }

            // 2. Fallback to cross-platform same-song matching (`kw`, `tx`) when `wy` failed.
            val altPlatforms = LxCrossPlatformMatcher.SUPPORTED_PLATFORMS.filter { platform ->
                info.sources[platform]?.supportsMusicUrl() == true
            }
            if (query != null && altPlatforms.isNotEmpty() && deadline - SystemClock.elapsedRealtime() > MIN_ATTEMPT_MS) {
                val matches = crossPlatformMatches ?: run {
                    matcher.findMatches(query, LxCrossPlatformMatcher.SUPPORTED_PLATFORMS)
                        .also { crossPlatformMatches = it }
                }
                for (platform in altPlatforms) {
                    if (deadline - SystemClock.elapsedRealtime() <= MIN_ATTEMPT_MS) break
                    val matchedTrack = matches[platform] ?: continue
                    val capability = info.sources[platform] ?: continue
                    val altTypes = selectQualities(capability, candidates, MAX_RESOLVE_QUALITIES_PER_PLATFORM)
                    if (altTypes.isEmpty()) continue
                    val altInfoJson = LxCrossPlatformMatcher.buildPlatformMusicInfoJson(matchedTrack)
                    when (
                        val outcome = tryPlatformQualities(
                            entry = entry,
                            platform = platform,
                            types = altTypes,
                            musicInfoJson = altInfoJson,
                            durationMs = durationMs,
                            requestedQuality = quality,
                            deadline = deadline,
                            perRequestCap = perRequestCap,
                        )
                    ) {
                        is PlatformAttempt.Full -> {
                            lastGoodSourceId = entry.id
                            Log.i(
                                TAG,
                                "LX resolve ok: track=$trackId via ${entry.name} platform=$platform type=${outcome.type}",
                            )
                            return outcome.stream
                        }
                        is PlatformAttempt.Preview -> {
                            if (previewFallback == null) previewFallback = outcome.stream
                        }
                        is PlatformAttempt.Failed -> Unit
                    }
                }
            }
        }
        if (previewFallback != null) {
            Log.w(TAG, "LX resolve: only preview available for $trackId")
            return previewFallback
        }
        Log.w(TAG, "LX resolve failed for $trackId")
        return CloudAudioResult.Failure(CloudAudioError.NoMatch)
    }

    /**
     * Resolves a non-NetEase provider track through imported LX scripts after the provider's own
     * resolver failed: first the script's native platform route (`tx`/`kg`/`kw`) using the
     * provider's own track ids, then cross-platform same-song matching (`kw`/`tx`).
     */
    suspend fun resolveExternal(request: com.milu.music.providers.playback.ProviderLxRequest): CloudAudioResult {
        val entries = store.enabledSources()
        if (entries.isEmpty()) {
            Log.i(TAG, "LX external resolve skipped: no enabled sources")
            return CloudAudioResult.Failure(CloudAudioError.NoMatch)
        }
        val artists = request.artists.filter { it.isNotBlank() }
        val query = LxTrackQuery(
            trackId = request.stableId,
            title = request.title,
            artists = artists,
            album = request.album,
            durationMs = request.durationMs,
        )
        val candidates = qualityCandidates(request.quality)
        val perRequestCap = if (entries.size > 1) MULTI_SCRIPT_REQUEST_TIMEOUT_MS else SCRIPT_REQUEST_TIMEOUT_MS
        val preferredId = lastGoodSourceId
        val orderedEntries = if (preferredId == null) {
            entries
        } else {
            entries.sortedByDescending { if (it.id == preferredId) 1 else 0 }
        }
        Log.i(
            TAG,
            "LX external resolve provider=${request.nativePlatform ?: "?"} quality=${request.quality} " +
                "sources=${entries.size} candidates=$candidates",
        )
        val deadline = SystemClock.elapsedRealtime() + TOTAL_RESOLVE_TIMEOUT_MS
        var previewFallback: CloudAudioResult.Stream? = null
        var crossPlatformMatches: Map<String, LxPlatformTrack>? = null

        for (entry in orderedEntries) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= MIN_ATTEMPT_MS) break
            val info = withTimeoutOrNull(remaining) {
                engine.loadScript(entry.id, entry.name, entry.code)
            }
            if (info == null) {
                Log.w(TAG, "LX external resolve: script ${entry.name} unavailable or timed out")
                continue
            }

            // 1. Native route when the script supports the provider's own catalog.
            val nativePlatform = request.nativePlatform
            val nativeInfoJson = request.nativeMusicInfoJson
            if (nativePlatform != null && nativeInfoJson != null) {
                val capability = info.sources[nativePlatform]
                if (capability != null && capability.supportsMusicUrl()) {
                    val nativeTypes = selectQualities(capability, candidates, MAX_RESOLVE_QUALITIES_PER_PLATFORM)
                    if (nativeTypes.isNotEmpty()) {
                        when (
                            val outcome = tryPlatformQualities(
                                entry = entry,
                                platform = nativePlatform,
                                types = nativeTypes,
                                musicInfoJson = nativeInfoJson,
                                durationMs = request.durationMs,
                                requestedQuality = request.quality,
                                deadline = deadline,
                                perRequestCap = perRequestCap,
                            )
                        ) {
                            is PlatformAttempt.Full -> {
                                lastGoodSourceId = entry.id
                                Log.i(
                                    TAG,
                                    "LX external resolve ok: ${request.title} via ${entry.name} " +
                                        "platform=$nativePlatform type=${outcome.type}",
                                )
                                return outcome.stream
                            }
                            is PlatformAttempt.Preview -> {
                                if (previewFallback == null) previewFallback = outcome.stream
                            }
                            is PlatformAttempt.Failed -> Unit
                        }
                    }
                }
            }

            // 2. Cross-platform same-song matching through `kw`/`tx`.
            val altPlatforms = LxCrossPlatformMatcher.SUPPORTED_PLATFORMS.filter { platform ->
                info.sources[platform]?.supportsMusicUrl() == true
            }
            if (artists.isNotEmpty() && altPlatforms.isNotEmpty() &&
                deadline - SystemClock.elapsedRealtime() > MIN_ATTEMPT_MS
            ) {
                val matches = crossPlatformMatches ?: run {
                    matcher.findMatches(query, LxCrossPlatformMatcher.SUPPORTED_PLATFORMS)
                        .also { crossPlatformMatches = it }
                }
                for (platform in altPlatforms) {
                    if (deadline - SystemClock.elapsedRealtime() <= MIN_ATTEMPT_MS) break
                    val matchedTrack = matches[platform] ?: continue
                    val capability = info.sources[platform] ?: continue
                    val altTypes = selectQualities(capability, candidates, MAX_RESOLVE_QUALITIES_PER_PLATFORM)
                    if (altTypes.isEmpty()) continue
                    val altInfoJson = LxCrossPlatformMatcher.buildPlatformMusicInfoJson(matchedTrack)
                    when (
                        val outcome = tryPlatformQualities(
                            entry = entry,
                            platform = platform,
                            types = altTypes,
                            musicInfoJson = altInfoJson,
                            durationMs = request.durationMs,
                            requestedQuality = request.quality,
                            deadline = deadline,
                            perRequestCap = perRequestCap,
                        )
                    ) {
                        is PlatformAttempt.Full -> {
                            lastGoodSourceId = entry.id
                            Log.i(
                                TAG,
                                "LX external resolve ok: ${request.title} via ${entry.name} " +
                                    "platform=$platform type=${outcome.type}",
                            )
                            return outcome.stream
                        }
                        is PlatformAttempt.Preview -> {
                            if (previewFallback == null) previewFallback = outcome.stream
                        }
                        is PlatformAttempt.Failed -> Unit
                    }
                }
            }
        }
        if (previewFallback != null) {
            Log.w(TAG, "LX external resolve: only preview available for ${request.title}")
            return previewFallback
        }
        Log.w(TAG, "LX external resolve failed for ${request.title}")
        return CloudAudioResult.Failure(CloudAudioError.NoMatch)
    }

    private sealed interface PlatformAttempt {
        data class Full(val stream: CloudAudioResult.Stream, val type: String) : PlatformAttempt
        data class Preview(val stream: CloudAudioResult.Stream, val type: String) : PlatformAttempt
        data class Failed(val reason: String) : PlatformAttempt
    }

    private suspend fun tryPlatformQualities(
        entry: LxSourceEntry,
        platform: String,
        types: List<String>,
        musicInfoJson: String,
        durationMs: Long,
        requestedQuality: AudioQuality,
        deadline: Long,
        perRequestCap: Long,
    ): PlatformAttempt {
        var preview: PlatformAttempt.Preview? = null
        var lastFailure = "解析失败"
        for (type in types) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= MIN_ATTEMPT_MS) break
            val url = engine.requestUrl(
                entry.id,
                platform,
                type,
                musicInfoJson,
                minOf(remaining, perRequestCap),
            )?.trim().orEmpty()
            if (!url.startsWith("http://", ignoreCase = true) &&
                !url.startsWith("https://", ignoreCase = true)
            ) {
                lastFailure = "解析失败（$type 无可用链接）"
                Log.w(TAG, "LX attempt: ${entry.name} platform=$platform type=$type returned no usable url")
                continue
            }
            val probe = probeStream(url, durationMs)
            if (probe.unavailable) {
                lastFailure = "链接无法访问（$type）"
                Log.w(TAG, "LX probe unavailable: ${entry.name} platform=$platform type=$type (${probe.detail})")
                continue
            }
            val stream = CloudAudioResult.Stream(url, mapResultQuality(type, requestedQuality), headersFor(url))
            if (probe.trial) {
                lastFailure = "仅返回试听片段（$type）"
                Log.w(TAG, "LX probe preview: ${entry.name} platform=$platform type=$type (${probe.detail})")
                if (preview == null) preview = PlatformAttempt.Preview(stream, type)
                continue
            }
            return PlatformAttempt.Full(stream, type)
        }
        return preview ?: PlatformAttempt.Failed(lastFailure)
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
     * Checks one imported source by initializing it and resolving a sample VIP track.
     * Runs a forced reload so a source that previously timed out can recover, and checks
     * both native `wy` and cross-platform (`kw`/`tx`) fallback routes just like playback does.
     */
    suspend fun testSource(entry: LxSourceEntry): LxSourceHealth {
        val started = SystemClock.elapsedRealtime()
        if (entry.code.isBlank()) {
            return healthFailed("脚本内容为空", started)
        }
        val load = engine.loadScriptWithResult(entry.id, entry.name, entry.code, force = true)
        if (load is LxScriptLoadResult.Failed) return healthFailed(load.reason, started)
        val info = (load as LxScriptLoadResult.Loaded).info
        val usablePlatforms = ALL_RESOLVE_PLATFORMS.filter { info.sources[it]?.supportsMusicUrl() == true }
        if (usablePlatforms.isEmpty()) {
            val hasAnySupportedSource = ALL_RESOLVE_PLATFORMS.any { info.sources.containsKey(it) }
            val reason = if (hasAnySupportedSource) "未声明 musicUrl 动作" else "不支持网易云/酷我/QQ音源"
            return healthFailed(reason, started)
        }

        val detail = trackDetail(SAMPLE_TRACK_ID) ?: SAMPLE_TRACK_FALLBACK
        val durationMs = detail.durationMs
        val wyMusicInfo = buildMusicInfo(SAMPLE_TRACK_ID, detail)
        val query = LxTrackQuery(
            trackId = SAMPLE_TRACK_ID,
            title = detail.title,
            artists = detail.artists,
            album = detail.album,
            durationMs = durationMs,
        )
        val deadline = started + TEST_TOTAL_TIMEOUT_MS
        var lastFailure = "解析失败"

        // 1. Try NetEase (`wy`) route first.
        val wyCapability = info.sources[LX_SOURCE_WY]
        if (wyCapability != null && wyCapability.supportsMusicUrl()) {
            val testTypes = selectQualities(wyCapability, TEST_QUALITY_ORDER, MAX_TEST_QUALITIES_PER_PLATFORM)
            if (testTypes.isEmpty()) {
                lastFailure = "不支持常见音质"
            } else {
                when (
                    val outcome = tryPlatformQualities(
                        entry = entry,
                        platform = LX_SOURCE_WY,
                        types = testTypes,
                        musicInfoJson = wyMusicInfo,
                        durationMs = durationMs,
                        requestedQuality = AudioQuality.High,
                        deadline = deadline,
                        perRequestCap = TEST_REQUEST_TIMEOUT_MS,
                    )
                ) {
                    is PlatformAttempt.Full -> {
                        val elapsed = SystemClock.elapsedRealtime() - started
                        Log.i(TAG, "LX health ok: ${entry.name} platform=wy type=${outcome.type} elapsed=${elapsed}ms")
                        return LxSourceHealth(
                            status = LxHealthStatus.Ok,
                            detail = "网易云可用 · ${outcome.type} · ${elapsed}ms",
                            checkedAt = System.currentTimeMillis(),
                        )
                    }
                    is PlatformAttempt.Preview -> lastFailure = "仅返回试听片段（${outcome.type}）"
                    is PlatformAttempt.Failed -> lastFailure = outcome.reason
                }
            }
        }

        // 2. Fallback to cross-platform same-song matching (`kw`, `tx`).
        val altPlatforms = LxCrossPlatformMatcher.SUPPORTED_PLATFORMS.filter {
            info.sources[it]?.supportsMusicUrl() == true
        }
        if (altPlatforms.isNotEmpty() && deadline - SystemClock.elapsedRealtime() > MIN_ATTEMPT_MS) {
            val matches = matcher.findMatches(query, altPlatforms)
            for (platform in altPlatforms) {
                if (deadline - SystemClock.elapsedRealtime() <= MIN_ATTEMPT_MS) break
                val matchedTrack = matches[platform] ?: continue
                val capability = info.sources[platform] ?: continue
                val testTypes = selectQualities(capability, TEST_QUALITY_ORDER, MAX_TEST_QUALITIES_PER_PLATFORM)
                if (testTypes.isEmpty()) continue
                val altInfoJson = LxCrossPlatformMatcher.buildPlatformMusicInfoJson(matchedTrack)
                when (
                    val outcome = tryPlatformQualities(
                        entry = entry,
                        platform = platform,
                        types = testTypes,
                        musicInfoJson = altInfoJson,
                        durationMs = durationMs,
                        requestedQuality = AudioQuality.High,
                        deadline = deadline,
                        perRequestCap = TEST_REQUEST_TIMEOUT_MS,
                    )
                ) {
                    is PlatformAttempt.Full -> {
                        val elapsed = SystemClock.elapsedRealtime() - started
                        val label = platformLabel(platform)
                        Log.i(
                            TAG,
                            "LX health ok: ${entry.name} platform=$platform type=${outcome.type} elapsed=${elapsed}ms",
                        )
                        return LxSourceHealth(
                            status = LxHealthStatus.Ok,
                            detail = "${label}换源可用 · ${outcome.type} · ${elapsed}ms",
                            checkedAt = System.currentTimeMillis(),
                        )
                    }
                    is PlatformAttempt.Preview -> lastFailure = "仅返回试听片段（${outcome.type}）"
                    is PlatformAttempt.Failed -> lastFailure = outcome.reason
                }
            }
        }
        return healthFailed(lastFailure, started)
    }

    private fun LxSourceCapability.supportsMusicUrl(): Boolean =
        actions.isEmpty() || actions.any { it == "musicUrl" }

    private fun selectQualities(
        capability: LxSourceCapability,
        preferredOrder: List<String>,
        limit: Int,
    ): List<String> {
        val declared = capability.qualitys.map { it.lowercase() }
        val matched = if (declared.isEmpty()) {
            preferredOrder
        } else {
            preferredOrder.filter { it in declared }
        }
        return matched.take(limit)
    }

    private fun platformLabel(platform: String): String = when (platform) {
        LxCrossPlatformMatcher.SOURCE_KW -> "酷我"
        LxCrossPlatformMatcher.SOURCE_TX -> "QQ"
        else -> "网易云"
    }

    private data class StreamProbe(
        val trial: Boolean,
        val detail: String = "",
        val unavailable: Boolean = false,
    )

    private data class ProbeHead(val url: String, val length: Long, val contentType: String)

    /**
     * Checks whether a resolved URL is reachable audio and not a short VIP preview.
     * Reachability and content-type checks always run even when track duration is unknown.
     */
    private suspend fun probeStream(url: String, durationMs: Long): StreamProbe {
        val expectedBytes = if (durationMs >= MIN_PROBE_DURATION_MS) {
            (durationMs / 1000.0) * MIN_FULL_BITRATE_KBPS * 1000.0 / 8.0
        } else {
            0.0
        }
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
                applyPlaybackHeaders(conn, current.host)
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
                applyPlaybackHeaders(conn, current.host)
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

    private fun applyPlaybackHeaders(conn: HttpURLConnection, host: String?) {
        conn.setRequestProperty("User-Agent", LxSourceEngine.DEFAULT_USER_AGENT)
        conn.setRequestProperty("Accept", "*/*")
        refererForHost(host)?.let { conn.setRequestProperty("Referer", it) }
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

    private fun refererForHost(host: String?): String? {
        val lower = host.orEmpty().lowercase()
        return when {
            lower.endsWith("music.126.net") || lower.endsWith("music.163.com") -> "https://music.163.com/"
            lower.endsWith("qqmusic.qq.com") || lower.endsWith("y.qq.com") -> "https://y.qq.com/"
            else -> null
        }
    }

    private fun headersFor(url: String): Map<String, String> {
        val host = Uri.parse(url).host.orEmpty().lowercase()
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = LxSourceEngine.DEFAULT_USER_AGENT
        refererForHost(host)?.let { headers["Referer"] = it }
        return headers
    }

    private companion object {
        const val TAG = "MeloxLx"
        const val LX_SOURCE_WY = "wy"
        val ALL_RESOLVE_PLATFORMS = listOf(
            LX_SOURCE_WY,
            LxCrossPlatformMatcher.SOURCE_KW,
            LxCrossPlatformMatcher.SOURCE_TX,
        )
        const val DETAIL_CACHE_LIMIT = 256
        const val MIN_ATTEMPT_MS = 800L
        const val SCRIPT_REQUEST_TIMEOUT_MS = 16_000L
        const val MULTI_SCRIPT_REQUEST_TIMEOUT_MS = 10_000L
        const val TEST_REQUEST_TIMEOUT_MS = 12_000L
        const val TEST_TOTAL_TIMEOUT_MS = 40_000L
        const val TOTAL_RESOLVE_TIMEOUT_MS = 40_000L
        const val MAX_RESOLVE_QUALITIES_PER_PLATFORM = 4
        const val MAX_TEST_QUALITIES_PER_PLATFORM = 3
        const val SAMPLE_TRACK_ID = 287398L
        val SAMPLE_TRACK_FALLBACK = CloudTrack(
            id = SAMPLE_TRACK_ID,
            title = "我不难过",
            artists = listOf("孙燕姿"),
            album = "未完成",
            durationMs = 320_400L,
            artwork = null,
            albumId = 28519L,
        )
        val WY_QUALITIES = listOf("128k", "320k", "flac", "flac24bit")
        val TEST_QUALITY_ORDER = listOf("320k", "128k", "flac", "flac24bit", "hires", "master")
        const val MIN_PROBE_DURATION_MS = 90_000L
        const val MIN_FULL_BITRATE_KBPS = 128.0
        const val MIN_FULL_RATIO = 0.5
        const val PROBE_TIMEOUT_MS = 8_000
        const val MAX_REDIRECTS = 4
    }
}
