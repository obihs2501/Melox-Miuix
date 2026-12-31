package com.milu.music.cloud

import android.content.Context
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import java.util.TreeSet
import java.util.concurrent.atomic.AtomicLong

internal const val AUDIO_CACHE_LIMIT_UNLIMITED = -1
internal val AUDIO_CACHE_LIMIT_MB_OPTIONS = listOf(0, 256, 512, 1024, 2048, AUDIO_CACHE_LIMIT_UNLIMITED)
internal const val DEFAULT_AUDIO_CACHE_LIMIT_MB = 512

internal fun normalizeAudioCacheLimitMb(raw: Int): Int =
    if (raw in AUDIO_CACHE_LIMIT_MB_OPTIONS) raw else DEFAULT_AUDIO_CACHE_LIMIT_MB

internal fun audioCacheLimitToBytes(limitMb: Int): Long = when (limitMb) {
    AUDIO_CACHE_LIMIT_UNLIMITED -> Long.MAX_VALUE
    else -> limitMb.coerceAtLeast(0).toLong() * (1024L * 1024L)
}

internal fun formatCacheBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> "%.1f KB".format(safe / 1024.0)
        safe < 1024L * 1024L * 1024L -> "%.1f MB".format(safe / (1024.0 * 1024.0))
        else -> "%.2f GB".format(safe / (1024.0 * 1024.0 * 1024.0))
    }
}

/**
 * Dynamic LRU cache evictor for Media3 [SimpleCache].
 * Allows changing the disk cap at runtime and evicts least-recently-used spans immediately
 * when the total cached audio exceeds the configured limit.
 */
@UnstableApi
internal class DynamicLruCacheEvictor(initialMaxBytes: Long) : CacheEvictor {
    private val maxBytesRef = AtomicLong(initialMaxBytes.coerceAtLeast(0L))
    private val leastRecentlyUsed = TreeSet<CacheSpan> { lhs, rhs ->
        val diff = lhs.lastTouchTimestamp - rhs.lastTouchTimestamp
        if (diff == 0L) lhs.compareTo(rhs) else if (diff < 0L) -1 else 1
    }
    private var currentSize = 0L

    val maxBytes: Long
        get() = maxBytesRef.get()

    fun setMaxBytes(newMaxBytes: Long) {
        maxBytesRef.set(newMaxBytes.coerceAtLeast(0L))
    }

    override fun requiresCacheSpanTouches(): Boolean = true

    override fun onCacheInitialized() = Unit

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != androidx.media3.common.C.LENGTH_UNSET.toLong()) {
            evictCache(cache, length)
        }
    }

    @Synchronized
    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        leastRecentlyUsed.add(span)
        currentSize += span.length
        evictCache(cache, 0L)
    }

    @Synchronized
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        if (leastRecentlyUsed.remove(span)) {
            currentSize = (currentSize - span.length).coerceAtLeast(0L)
        }
    }

    @Synchronized
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        onSpanRemoved(cache, oldSpan)
        onSpanAdded(cache, newSpan)
    }

    @Synchronized
    fun trim(cache: Cache) {
        evictCache(cache, 0L)
    }

    private fun evictCache(cache: Cache, requiredSpace: Long) {
        val cap = maxBytesRef.get()
        if (cap == Long.MAX_VALUE) return
        while (currentSize + requiredSpace > cap && leastRecentlyUsed.isNotEmpty()) {
            val victim = leastRecentlyUsed.first()
            try {
                cache.removeSpan(victim)
            } catch (_: Throwable) {
                // Span may be locked by an active player; drop from local tracking to avoid spin.
                leastRecentlyUsed.remove(victim)
                currentSize = (currentSize - victim.length).coerceAtLeast(0L)
            }
        }
    }
}

/**
 * Process-wide Media3 disk cache for streamed cloud and ASMR audio.
 * Cached tracks survive app restarts and are automatically evicted LRU when exceeding [maxBytes].
 */
@UnstableApi
internal class AudioDiskCache(context: Context) {
    private val appContext = context.applicationContext
    private val cacheDir = File(appContext.cacheDir, CACHE_DIR_NAME)
    private val evictor = DynamicLruCacheEvictor(DEFAULT_AUDIO_CACHE_LIMIT_MB * BYTES_PER_MB)
    private val lock = Any()

    @Volatile
    private var cacheInstance: SimpleCache? = null

    @Volatile
    private var unavailable = false

    val maxBytes: Long
        get() = evictor.maxBytes

    val isEnabled: Boolean
        get() = evictor.maxBytes > 0L && !unavailable

    fun updateLimitMb(limitMb: Int) {
        val sanitized = normalizeAudioCacheLimitMb(limitMb)
        val bytes = audioCacheLimitToBytes(sanitized)
        evictor.setMaxBytes(bytes)
        val existing = cacheInstance ?: return
        try {
            if (bytes <= 0L) {
                clearAllSpans(existing)
            } else {
                evictor.trim(existing)
            }
        } catch (failure: Throwable) {
            Log.w(TAG, "Failed to trim audio disk cache", failure)
        }
    }

    fun usedBytes(): Long {
        val existing = cacheInstance
        if (existing != null) return existing.cacheSpace.coerceAtLeast(0L)
        return directoryBytes(cacheDir)
    }

    fun clear(): Long {
        val existing = cacheInstance
        if (existing != null) {
            try {
                clearAllSpans(existing)
            } catch (failure: Throwable) {
                Log.w(TAG, "Failed to clear active audio disk cache", failure)
            }
            return existing.cacheSpace.coerceAtLeast(0L)
        }
        synchronized(lock) {
            cacheDir.deleteRecursively()
        }
        return 0L
    }

    fun getOrCreateCache(): SimpleCache? {
        if (unavailable || evictor.maxBytes <= 0L) return null
        cacheInstance?.let { return it }
        return synchronized(lock) {
            if (unavailable || evictor.maxBytes <= 0L) return null
            cacheInstance?.let { return it }
            try {
                if (!cacheDir.exists()) cacheDir.mkdirs()
                val dbProvider = StandaloneDatabaseProvider(appContext)
                SimpleCache(cacheDir, evictor, dbProvider).also {
                    cacheInstance = it
                    evictor.trim(it)
                }
            } catch (failure: Throwable) {
                Log.e(TAG, "Unable to initialize Media3 audio disk cache", failure)
                unavailable = true
                null
            }
        }
    }

    fun buildDataSource(
        upstream: DataSource,
        cacheKeyFactory: CacheKeyFactory,
    ): DataSource {
        val activeCache = getOrCreateCache() ?: return upstream
        return CacheDataSource.Factory()
            .setCache(activeCache)
            .setUpstreamDataSourceFactory { upstream }
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory()
                    .setCache(activeCache)
                    .setFragmentSize(FRAGMENT_BYTES),
            )
            .setCacheKeyFactory(cacheKeyFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
    }

    private fun clearAllSpans(cache: SimpleCache) {
        val keys = ArrayList(cache.keys)
        for (key in keys) {
            try {
                cache.removeResource(key)
            } catch (_: Throwable) {
                // Skip locked active key.
            }
        }
    }

    private fun directoryBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { file ->
            if (file.isFile) total += file.length()
        }
        return total
    }

    companion object {
        private const val TAG = "AudioDiskCache"
        private const val CACHE_DIR_NAME = "audio_stream_cache"
        private const val BYTES_PER_MB = 1024L * 1024L
        private const val FRAGMENT_BYTES = 2L * 1024L * 1024L
    }
}
