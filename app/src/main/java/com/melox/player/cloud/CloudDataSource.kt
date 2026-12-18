package com.melox.player.cloud

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.melox.cloud.api.CloudAudioError
import com.melox.cloud.api.CloudAudioResult
import com.melox.player.MeloxApplication
import androidx.media3.common.C
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.IOException
import java.io.InterruptedIOException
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
    private val local = DefaultDataSource.Factory(app)
    private val http = DefaultHttpDataSource.Factory().setConnectTimeoutMs(12_000).setReadTimeoutMs(20_000)
    private val preferences = CloudPlaybackPreferences(app)

    override fun createDataSource(): DataSource = object : DataSource {
        private val disk = local.createDataSource()
        private val network = http.createDataSource()
        private var original: Uri? = null
        private var songId: Long? = null

        override fun addTransferListener(transferListener: TransferListener) {
            disk.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val id = dataSpec.uri.toString().cloudSongId() ?: return disk.open(dataSpec)
            original = dataSpec.uri
            songId = id
            val resolved = try {
                runBlocking { app.cloud.audio.resolve(id, preferences.quality, preferences.autoSwitch) }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException()
            } catch (_: Exception) {
                throw CloudPlaybackFailure(id, CloudAudioError.NetworkError)
            }
            if (resolved is CloudAudioResult.Failure) throw CloudPlaybackFailure(id, resolved.error)
            val stream = resolved as CloudAudioResult.Stream
            return try {
                network.open(dataSpec.withUri(Uri.parse(stream.url)).withRequestHeaders(stream.headers))
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                val reason = when (e.responseCode) {
                    401 -> CloudAudioError.LoginExpired
                    403, 404 -> CloudAudioError.NoMatch
                    else -> CloudAudioError.NetworkError
                }
                throw CloudPlaybackFailure(id, reason)
            } catch (_: Exception) { throw CloudPlaybackFailure(id, CloudAudioError.NetworkError) }
        }

        override fun getUri(): Uri? = original ?: disk.uri
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val id = songId ?: return disk.read(buffer, offset, length)
            return try { network.read(buffer, offset, length) }
            catch (_: IOException) { throw CloudPlaybackFailure(id, CloudAudioError.NetworkError) }
        }
        override fun close() {
            val id = songId ?: return disk.close()
            try { network.close() }
            catch (_: IOException) { throw CloudPlaybackFailure(id, CloudAudioError.NetworkError) }
            finally { songId = null; original = null }
        }
    }
}
