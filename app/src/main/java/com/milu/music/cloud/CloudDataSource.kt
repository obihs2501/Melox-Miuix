package com.milu.music.cloud

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.milu.cloud.api.AudioQuality
import com.milu.cloud.api.CloudAudioError
import com.milu.cloud.api.CloudAudioResult
import com.milu.music.MeloxApplication
import androidx.media3.common.C
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking

internal class CloudPlaybackFailure(val id: Long, val reason: CloudAudioError) : IOException(reason.name)

/** One resolution per attempt. The active deck alone decides when to advance or retry. */
@UnstableApi
internal class CloudLoadErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (loadErrorInfo.exception is CloudPlaybackFailure) C.TIME_UNSET
        else super.getRetryDelayMsFor(loadErrorInfo)
}

/** Only this loader sees expiring URLs. Media3 and its listeners receive the stable URI. */
@UnstableApi
internal class CloudDataSourceFactory(context: Context) : DataSource.Factory {
    private val app = context.applicationContext as MeloxApplication
    private val http = DefaultHttpDataSource.Factory().setConnectTimeoutMs(12_000).setReadTimeoutMs(20_000)
    private val preferences = CloudPlaybackPreferences(app)
    // Seeking re-opens the progressive stream at a new byte offset. Reusing the already
    // resolved URL avoids running the official/LX resolver (and its probe) on every drag.
    private val streams = ConcurrentHashMap<Long, CachedStream>()

    private data class CachedStream(
        val url: String,
        val headers: Map<String, String>,
        val quality: AudioQuality,
        val autoSwitch: Boolean,
        val revision: Long,
        val expiresAtMs: Long,
    )

    override fun createDataSource(): DataSource = object : DataSource {
        private val network = http.createDataSource()
        private var original: Uri? = null
        private var songId: Long? = null

        override fun addTransferListener(transferListener: TransferListener) {
            // Do not expose signed request URIs to external transfer listeners.
        }

        override fun open(dataSpec: DataSpec): Long {
            val id = dataSpec.uri.toString().cloudSongId() ?: throw IOException("Unsupported media source")
            original = dataSpec.uri
            songId = id
            val quality = preferences.quality
            val autoSwitch = preferences.autoSwitch
            val revision = app.cloud.auth.state.value.revision
            val cached = streams[id]?.takeIf {
                it.quality == quality && it.autoSwitch == autoSwitch &&
                    it.revision == revision && it.expiresAtMs > System.currentTimeMillis()
            }
            var fromCache = cached != null
            var stream: CloudAudioResult.Stream = if (cached != null) {
                CloudAudioResult.Stream(cached.url, quality, cached.headers)
            } else {
                resolveStream(id, quality, autoSwitch).also {
                    rememberStream(id, it, quality, autoSwitch, revision)
                }
            }
            var retried = false
            while (true) {
                try {
                    return network.open(dataSpec.withUri(Uri.parse(stream.url)).withRequestHeaders(stream.headers))
                } catch (e: HttpDataSource.InvalidResponseCodeException) {
                    if (!retried && fromCache && e.responseCode in setOf(401, 403, 404)) {
                        // Signed URLs can expire while a track is paused. Resolve once more.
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
                } catch (_: Exception) { throw CloudPlaybackFailure(id, CloudAudioError.NetworkError) }
            }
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
            val resolved = try {
                runBlocking { app.cloud.audio.resolve(id, quality, autoSwitch) }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException()
            } catch (_: Exception) {
                throw CloudPlaybackFailure(id, CloudAudioError.NetworkError)
            }
            if (resolved is CloudAudioResult.Failure) throw CloudPlaybackFailure(id, resolved.error)
            return resolved as CloudAudioResult.Stream
        }

        override fun getUri(): Uri? = original
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val id = songId ?: throw IOException("Stream is closed")
            return try { network.read(buffer, offset, length) }
            catch (_: IOException) { throw CloudPlaybackFailure(id, CloudAudioError.NetworkError) }
        }
        override fun close() {
            val id = songId ?: return
            try { network.close() }
            catch (_: IOException) { throw CloudPlaybackFailure(id, CloudAudioError.NetworkError) }
            finally { songId = null; original = null }
        }
    }

    private companion object {
        const val STREAM_CACHE_MS = 5 * 60 * 1000L
    }
}
