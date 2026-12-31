// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.milu.music.data.repository.LyricsRequest
import com.milu.music.model.MusicTrack
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Downloads an online provider track into Music/Melox via MediaStore and saves a sibling .lrc. */
object TrackDownloadHelper {
    suspend fun downloadTrack(context: Context, track: MusicTrack): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val stream = ProviderPlayback.resolver.resolve(track.contentUri, false)
            val url = stream.url
            val extension = guessExtension(url)
            val baseName = sanitizeFileName(
                listOfNotNull(
                    track.artist?.takeIf { a -> a.isNotBlank() },
                    track.title?.takeIf { s -> s.isNotBlank() },
                ).joinToString(" - ").ifBlank { track.title.orEmpty() },
            )
            val mime = mimeFor(extension)

            val displayName = "$baseName.$extension"
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.TITLE, track.title)
                put(MediaStore.MediaColumns.ARTIST, track.artist.orEmpty())
                put(MediaStore.MediaColumns.ALBUM, track.album.orEmpty())
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Melox")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri: Uri = resolver.insert(collection, values) ?: throw IOException("MEDIA_STORE_INSERT_FAILED")
            try {
                downloadInto(url, stream.headers) { output ->
                    resolver.openOutputStream(uri)?.use { target -> output.copyTo(target) }
                        ?: throw IOException("MEDIA_STORE_OPEN_FAILED")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                }
            } catch (failure: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw failure
            }

            // Best-effort sidecar .lrc so local lyric readers pick it up too.
            runCatching { saveSidecarLyric(context, track, baseName) }
            displayName
        }
    }

    private suspend fun saveSidecarLyric(context: Context, track: MusicTrack, baseName: String) {
        val app = context.applicationContext as? com.milu.music.MeloxApplication ?: return
        val doc = app.lyricsRepository.load(
            LyricsRequest(
                mediaId = track.id.toString(),
                contentUri = track.contentUri,
                fileName = null,
                folderPath = null,
                durationMs = track.durationMs,
            ),
        ) ?: return
        val lines = doc.lines.filter { it.startTimeMs >= 0L && it.displayText.isNotBlank() }
        if (lines.isEmpty()) return
        val lrc = lines.joinToString("\n") { line ->
            val totalSec = (line.startTimeMs / 1000L).coerceAtLeast(0L)
            val cs = ((line.startTimeMs % 1000L) / 10L).toInt()
            String.format(java.util.Locale.ROOT, "[%02d:%02d.%02d]%s", totalSec / 60L, totalSec % 60L, cs, line.displayText)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$baseName.lrc")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Melox")
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Downloads.EXTERNAL_CONTENT_URI
        }
        val uri = context.contentResolver.insert(collection, values) ?: return
        context.contentResolver.openOutputStream(uri)?.use { it.write(lrc.toByteArray(Charsets.UTF_8)) }
    }

    private inline fun downloadInto(url: String, headers: Map<String, String>, block: (java.io.InputStream) -> Unit) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("DOWNLOAD_HTTP_$code")
            conn.inputStream.use(block)
        } finally {
            conn.disconnect()
        }
    }

    private fun guessExtension(url: String): String {
        val clean = url.substringBefore('?').lowercase()
        return when {
            clean.endsWith(".flac") -> "flac"
            clean.endsWith(".m4a") -> "m4a"
            clean.endsWith(".ogg") -> "ogg"
            else -> "mp3"
        }
    }

    private fun mimeFor(ext: String): String = when (ext) {
        "flac" -> "audio/flac"
        "m4a" -> "audio/mp4"
        "ogg" -> "audio/ogg"
        else -> "audio/mpeg"
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(Regex("""[\\/:*?"<>|\r\n]+"""), "_").trim().trim('.')
        return cleaned.take(120).ifBlank { "Melox" }
    }
}
