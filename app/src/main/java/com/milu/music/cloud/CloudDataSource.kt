package com.milu.music.cloud

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheKeyFactory
import com.milu.cloud.api.AudioQuality
import com.milu.cloud.api.CloudAudioError
import com.milu.cloud.api.CloudAudioResult
import com.milu.music.MeloxApplication
import com.milu.music.asmr.alistStableId
import com.milu.music.asmr.alistTrackPath
import com.milu.music.asmr.asmrTrackRef
import com.milu.music.providers.playback.ProviderPlayback
import com.milu.music.providers.playback.isProviderMediaUri
import com.milu.music.providers.playback.providerMediaCacheKey
import com.milu.music.providers.playback.providerMediaStableId
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

internal class CloudPlaybackFailure(val id: Long, val reason: CloudAudioError) : IOException(reason.name)

/** One resolution per attempt. The active deck alone decides when to advance or retry. */
@UnstableApi
internal class CloudLoadErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (loadErrorInfo.exception is CloudPlaybackFailure) C.TIME_UNSET
        else super.getRetryDelayMsFor(loadErrorInfo)
}

/**
 * Unified ExoPlayer DataSource factory for NetEase (`melox://song/{id}`) and ASMR.one
 * (`asmr://track/{workId}/{hash}`), backed by Media3's LRU [AudioDiskCache].
 */
@UnstableApi
internal class CloudDataSourceFactory(context: Context) : DataSource.Factory {
    private val app = context.applicationContext as MeloxApplication
    private val http = DefaultHttpDataSource.Factory()
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(12_000)
        .setReadTimeoutMs(20_000)
    private val preferences = CloudPlaybackPreferences(app)
    private val streams = ConcurrentHashMap<Long, CachedStream>()
    private val prefetchJobs = ConcurrentHashMap<Long, Job>()
    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private data class CachedStream(
        val url: String,
        val headers: Map<String, String>,
        val quality: AudioQuality,
        val autoSwitch: Boolean,
        val revision: Long,
        val expiresAtMs: Long,
    )

    private fun cachedStream(
        id: Long,
        quality: AudioQuality,
        autoSwitch: Boolean,
        revision: Long,
    ): CachedStream? = streams[id]?.takeIf {
        it.quality == quality && it.autoSwitch == autoSwitch &&
            it.revision == revision && it.expiresAtMs > System.currentTimeMillis()
    }

    /** Resolves [songId] in the background so the next track starts without waiting. */
    fun prefetch(songId: Long) {
        if (songId <= 0L) return
        val quality = preferences.quality
        val autoSwitch = preferences.autoSwitch
        val revision = app.cloud.auth.state.value.revision
        if (cachedStream(songId, quality, autoSwitch, revision) != null) return
        val job = prefetchScope.launch(start = CoroutineStart.LAZY) {
            try {
                val stream = resolveStream(songId, quality, autoSwitch)
                rememberStream(songId, stream, quality, autoSwitch, revision)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // If prefetching fails, playback resolves again on demand.
            }
        }
        if (prefetchJobs.putIfAbsent(songId, job) != null) {
            job.cancel()
            return
        }
        job.invokeOnCompletion { prefetchJobs.remove(songId, job) }
        job.start()
    }

    private fun rememberStream(
        id: Long,
        stream: CloudAudioResult.Stream,
        quality: AudioQuality,
        autoSwitch: Boolean,
        revision: Long,
    ) {
        streams[id] = CachedStream(
            url = stream.url,
            headers = stream.headers,
            quality = quality,
            autoSwitch = autoSwitch,
            revision = revision,
            expiresAtMs = System.currentTimeMillis() + STREAM_CACHE_MS,
        )
    }

    private fun resolveStream(id: Long, quality: AudioQuality, autoSwitch: Boolean): CloudAudioResult.Stream {
        // 1) Official NetEase with the user's own account (no LX yet).
        val official = runCatching { runBlocking { app.cloud.audio.resolve(id, quality, false) } }
            .getOrElse { throw CloudPlaybackFailure(id, CloudAudioError.NetworkError) }
        if (official is CloudAudioResult.Stream) return official
        val officialFailure = (official as? CloudAudioResult.Failure)?.error ?: CloudAudioError.NoMatch
        if (officialFailure == CloudAudioError.LoginExpired) {
            throw CloudPlaybackFailure(id, officialFailure)
        }
        // 2) Same recording on another platform's native client (account first there), then LX.
        val crossEnabled = runCatching {
            runBlocking { app.settingsRepository.getCrossPlatformSearchEnabledOnce() }
        }.getOrDefault(ProviderPlayback.crossPlatformFallbackEnabled)
        if (crossEnabled) {
            val detail = runCatching { runBlocking { app.cloud.music.trackDetails(id) } }.getOrNull()
            if (detail != null) {
                val cross = runCatching {
                    runBlocking {
                        com.milu.music.providers.playback.ProviderCrossSource.resolveCrossNative(
                            query = com.milu.music.lx.LxTrackQuery(
                                trackId = id,
                                title = detail.title,
                                artists = detail.artists,
                                album = detail.album,
                                durationMs = detail.durationMs,
                            ),
                            exclude = com.milu.music.providers.MusicProviderId.NETEASE,
                            forceRefresh = false,
                            resolveTrack = { matched ->
                                ProviderPlayback.resolver.resolve(matched.contentUri, false, quality)
                            },
                        )
                    }
                }.getOrNull()
                if (cross != null) {
                    return CloudAudioResult.Stream(cross.url, quality, cross.headers)
                }
            }
        }
        if (autoSwitch) {
            val lx = runCatching {
                runBlocking { app.lxAudioResolver.resolve(id, quality, false) }
            }.getOrNull()
            if (lx is CloudAudioResult.Stream) return lx
        }
        throw CloudPlaybackFailure(id, officialFailure)
    }

    private val cacheKeyFactory = CacheKeyFactory { spec ->
        val raw = spec.uri.toString()
        raw.cloudSongId()?.let { id ->
            return@CacheKeyFactory "wy:$id:${preferences.quality.name}"
        }
        raw.asmrTrackRef()?.let { ref ->
            return@CacheKeyFactory ref.cacheKey
        }
        raw.alistTrackPath()?.let { path ->
            return@CacheKeyFactory "alist:${alistStableId(path)}"
        }
        providerMediaCacheKey(raw)?.let { key ->
            return@CacheKeyFactory "provider:$key"
        }
        spec.key ?: raw
    }

    override fun createDataSource(): DataSource {
        val upstream = createUpstreamDataSource()
        return object : DataSource {
            private var delegate: DataSource = upstream
            private var original: Uri? = null

            override fun addTransferListener(transferListener: TransferListener) {
                // Do not expose signed request URIs to external transfer listeners.
            }

            override fun open(dataSpec: DataSpec): Long {
                original = dataSpec.uri
                delegate = if (app.audioDiskCache.isEnabled) {
                    app.audioDiskCache.buildDataSource(upstream, cacheKeyFactory)
                } else {
                    upstream
                }
                return delegate.open(dataSpec)
            }

            override fun getUri(): Uri? = original

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                delegate.read(buffer, offset, length)

            override fun close() {
                try {
                    delegate.close()
                } finally {
                    original = null
                }
            }
        }
    }

    private fun createUpstreamDataSource(): DataSource = object : DataSource {
        private val network = http.createDataSource()
        private var original: Uri? = null
        private var activeId: Long? = null

        override fun addTransferListener(transferListener: TransferListener) {
            // Do not expose signed request URIs to external transfer listeners.
        }

        override fun open(dataSpec: DataSpec): Long {
            val rawUri = dataSpec.uri.toString()
            original = dataSpec.uri
            val alistPath = rawUri.alistTrackPath()
            if (alistPath != null) {
                val stableId = alistStableId(alistPath)
                activeId = stableId
                val record = app.asmrStore.alistTrackRecord(rawUri)
                val cachedRaw = record?.rawUrl?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                val sign = record?.sign.orEmpty()
                val streamUrl = cachedRaw ?: try {
                    runBlocking { app.alistApi.resolveRawUrl(alistPath, sign) }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException()
                } catch (_: Exception) {
                    app.alistApi.directDownloadUrl(alistPath, sign)
                }
                val headers = mapOf("User-Agent" to ASMR_USER_AGENT)
                return try {
                    network.open(dataSpec.withUri(Uri.parse(streamUrl)).withRequestHeaders(headers))
                } catch (e: HttpDataSource.InvalidResponseCodeException) {
                    if (cachedRaw != null && e.responseCode in setOf(401, 403, 404)) {
                        val fresh = runCatching { runBlocking { app.alistApi.resolveRawUrl(alistPath, sign) } }
                            .getOrElse { app.alistApi.directDownloadUrl(alistPath, sign) }
                        return runCatching {
                            network.open(dataSpec.withUri(Uri.parse(fresh)).withRequestHeaders(headers))
                        }.getOrElse {
                            throw CloudPlaybackFailure(stableId, CloudAudioError.NetworkError)
                        }
                    }
                    val reason = when (e.responseCode) {
                        403, 404 -> CloudAudioError.NoMatch
                        else -> CloudAudioError.NetworkError
                    }
                    throw CloudPlaybackFailure(stableId, reason)
                } catch (_: Exception) {
                    throw CloudPlaybackFailure(stableId, CloudAudioError.NetworkError)
                }
            }

            val asmrRef = rawUri.asmrTrackRef()
            if (asmrRef != null) {
                activeId = asmrRef.workId
                val streamUrl = app.asmrStore.resolveStreamUrl(rawUri)
                    ?: throw CloudPlaybackFailure(asmrRef.workId, CloudAudioError.NoMatch)
                val headers = buildMap {
                    put("User-Agent", ASMR_USER_AGENT)
                    put("Referer", "https://asmr.one/")
                    app.asmrStore.account.value?.token?.takeIf { it.isNotBlank() }?.let { token ->
                        put("Authorization", "Bearer $token")
                    }
                }
                return try {
                    network.open(dataSpec.withUri(Uri.parse(streamUrl)).withRequestHeaders(headers))
                } catch (e: HttpDataSource.InvalidResponseCodeException) {
                    val reason = when (e.responseCode) {
                        401 -> CloudAudioError.LoginExpired
                        403, 404 -> CloudAudioError.NoMatch
                        else -> CloudAudioError.NetworkError
                    }
                    throw CloudPlaybackFailure(asmrRef.workId, reason)
                } catch (_: Exception) {
                    throw CloudPlaybackFailure(asmrRef.workId, CloudAudioError.NetworkError)
                }
            }

            if (rawUri.isProviderMediaUri()) {
                val stableId = providerMediaStableId(rawUri)
                activeId = stableId
                return openProviderStream(dataSpec, rawUri, stableId)
            }

            val id = rawUri.cloudSongId() ?: throw IOException("Unsupported media source")
            activeId = id
            val quality = preferences.quality
            val autoSwitch = preferences.autoSwitch
            val revision = app.cloud.auth.state.value.revision
            val cached = cachedStream(id, quality, autoSwitch, revision)
            var fromCache = cached != null
            var stream: CloudAudioResult.Stream = if (cached != null) {
                CloudAudioResult.Stream(cached.url, quality, cached.headers)
            } else {
                val pending = prefetchJobs[id]
                if (pending != null && pending.isActive) {
                    try {
                        runBlocking { pending.join() }
                    } catch (_: Exception) {
                        // Fall through and resolve synchronously.
                    }
                }
                val ready = cachedStream(id, quality, autoSwitch, revision)
                if (ready != null) {
                    fromCache = true
                    CloudAudioResult.Stream(ready.url, quality, ready.headers)
                } else {
                    resolveStream(id, quality, autoSwitch).also {
                        rememberStream(id, it, quality, autoSwitch, revision)
                    }
                }
            }
            var retried = false
            while (true) {
                try {
                    return network.open(dataSpec.withUri(Uri.parse(stream.url)).withRequestHeaders(stream.headers))
                } catch (e: HttpDataSource.InvalidResponseCodeException) {
                    if (!retried && fromCache && e.responseCode in setOf(401, 403, 404)) {
                        streams.remove(id)
                        fromCache = false
                        retried = true
                        stream = resolveStream(id, quality, autoSwitch).also {
                            rememberStream(id, it, quality, autoSwitch, revision)
                        }
                        continue
                    }
                    val reason = when (e.responseCode) {
                        401 -> CloudAudioError.LoginExpired
                        403, 404 -> CloudAudioError.NoMatch
                        else -> CloudAudioError.NetworkError
                    }
                    throw CloudPlaybackFailure(id, reason)
                } catch (_: Exception) {
                    throw CloudPlaybackFailure(id, CloudAudioError.NetworkError)
                }
            }
        }

        private fun openProviderStream(dataSpec: DataSpec, rawUri: String, stableId: Long): Long {
            fun resolve(forceRefresh: Boolean): CloudAudioResult.Stream = try {
                val resolved = ProviderPlayback.resolver.resolve(rawUri, forceRefresh, preferences.quality)
                CloudAudioResult.Stream(resolved.url, preferences.quality, resolved.headers)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException()
            } catch (failure: Exception) {
                val reason = if (failure.message?.startsWith("HTTP_") == true) {
                    CloudAudioError.NetworkError
                } else {
                    CloudAudioError.NoMatch
                }
                throw CloudPlaybackFailure(stableId, reason)
            }

            var stream = resolve(false)
            var retried = false
            while (true) {
                try {
                    return network.open(dataSpec.withUri(Uri.parse(stream.url)).withRequestHeaders(stream.headers))
                } catch (e: HttpDataSource.InvalidResponseCodeException) {
                    if (!retried && e.responseCode in setOf(401, 403, 404)) {
                        retried = true
                        ProviderPlayback.resolver.invalidate(rawUri)
                        stream = resolve(true)
                        continue
                    }
                    val reason = when (e.responseCode) {
                        403, 404 -> CloudAudioError.NoMatch
                        else -> CloudAudioError.NetworkError
                    }
                    throw CloudPlaybackFailure(stableId, reason)
                } catch (_: Exception) {
                    throw CloudPlaybackFailure(stableId, CloudAudioError.NetworkError)
                }
            }
        }

        override fun getUri(): Uri? = original

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val id = activeId ?: throw IOException("Stream is closed")
            return try {
                network.read(buffer, offset, length)
            } catch (_: IOException) {
                throw CloudPlaybackFailure(id, CloudAudioError.NetworkError)
            }
        }

        override fun close() {
            val id = activeId ?: return
            try {
                network.close()
            } catch (_: IOException) {
                throw CloudPlaybackFailure(id, CloudAudioError.NetworkError)
            } finally {
                activeId = null
                original = null
            }
        }
    }

    private companion object {
        const val STREAM_CACHE_MS = 30 * 60 * 1000L
        const val ASMR_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
