// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import com.milu.cloud.api.AudioQuality
import com.milu.music.providers.MusicProvider
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.bilibili.BilibiliWebClient
import com.milu.music.providers.bodian.BodianWebClient
import com.milu.music.providers.kugou.KugouWebClient
import com.milu.music.providers.kuwo.KuwoWebClient
import com.milu.music.providers.qq.QqWebClient
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

data class ResolvedProviderStream(val url: String, val headers: Map<String, String>)

/** Query passed to the LX custom-source fallback after native provider resolution failed. */
data class ProviderLxRequest(
    val stableId: Long,
    val title: String,
    val artists: List<String>,
    val album: String,
    val durationMs: Long,
    val nativePlatform: String?,
    val nativeMusicInfoJson: String?,
    val quality: AudioQuality,
)

/**
 * Resolves stable provider media URIs into short-lived signed stream URLs at playback time.
 * Results are cached in memory only; signed URLs never enter queue snapshots.
 * When a non-Bilibili provider cannot resolve a track, the optional LX custom-source fallback is
 * consulted using the track metadata registered for the URI.
 */
class ProviderPlaybackResolver(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val lxFallback: (suspend (ProviderLxRequest) -> ResolvedProviderStream?)? = null,
    private val crossPlatformEnabled: () -> Boolean = { ProviderPlayback.crossPlatformFallbackEnabled },
) {
    private val bilibili by lazy { BilibiliWebClient() }
    private val qq by lazy { QqWebClient() }
    private val kugou by lazy { KugouWebClient() }
    private val kuwo by lazy { KuwoWebClient() }
    private val bodian by lazy { BodianWebClient() }

    private val providers: Map<MusicProviderId, MusicProvider> by lazy {
        mapOf(
            MusicProviderId.BILIBILI to bilibili,
            MusicProviderId.QQ to qq,
            MusicProviderId.KUGOU to kugou,
            MusicProviderId.KUWO to kuwo,
            MusicProviderId.BODIAN to bodian,
        )
    }

    private data class Cached(val stream: ResolvedProviderStream, val expiresAtMs: Long)
    private val cache = ConcurrentHashMap<String, Cached>()

    fun provider(id: MusicProviderId): MusicProvider? = providers[id]

    @Throws(IOException::class)
    fun resolve(
        uri: String,
        forceRefresh: Boolean = false,
        quality: AudioQuality = AudioQuality.High,
    ): ResolvedProviderStream {
        val ref = parseProviderMediaUri(uri) ?: throw IOException("Unsupported provider media source")
        val now = nowMs()
        if (!forceRefresh) {
            cache[ref.cacheKey]?.takeIf { it.expiresAtMs > now }?.let { return it.stream }
        }
        val stream = try {
            resolveNative(ref)
        } catch (failure: Exception) {
            val cross = if (crossPlatformEnabled() && ref !is ProviderMediaRef.Bilibili) {
                val meta = ProviderTrackRegistry.find(uri)
                if (meta != null && meta.title.isNotBlank()) {
                    runBlocking {
                        ProviderCrossSource.resolveCrossNative(
                            query = com.milu.music.lx.LxTrackQuery(
                                trackId = providerMediaStableId(uri),
                                title = meta.title,
                                artists = meta.artists,
                                album = meta.album,
                                durationMs = meta.durationMs,
                            ),
                            exclude = ref.providerId(),
                            forceRefresh = forceRefresh,
                            resolveTrack = { matched ->
                                val matchedRef = parseProviderMediaUri(matched.contentUri)
                                    ?: throw IOException("Unsupported cross match")
                                resolveNative(matchedRef)
                            },
                        )
                    }
                } else {
                    null
                }
            } else {
                null
            }
            cross ?: resolveViaLx(uri, ref, quality) ?: throw failure
        }
        if (cache.size > 128) cache.clear()
        cache[ref.cacheKey] = Cached(stream, now + STREAM_TTL_MS)
        return stream
    }

    private fun ProviderMediaRef.providerId(): MusicProviderId = when (this) {
        is ProviderMediaRef.Bilibili -> MusicProviderId.BILIBILI
        is ProviderMediaRef.Qq -> MusicProviderId.QQ
        is ProviderMediaRef.Kugou -> MusicProviderId.KUGOU
        is ProviderMediaRef.Kuwo -> MusicProviderId.KUWO
        is ProviderMediaRef.Bodian -> MusicProviderId.BODIAN
    }

    private fun resolveNative(ref: ProviderMediaRef): ResolvedProviderStream = when (ref) {
        is ProviderMediaRef.Bilibili -> ResolvedProviderStream(
            url = bilibili.resolveAudio(ref.ref).url,
            headers = mapOf(
                "User-Agent" to ProviderHttp.USER_AGENT,
                "Referer" to "https://www.bilibili.com/",
                "Origin" to "https://www.bilibili.com",
            ),
        )
        is ProviderMediaRef.Qq -> ResolvedProviderStream(
            url = qq.resolveAudio(ref.id.mid),
            headers = mapOf(
                "User-Agent" to ProviderHttp.USER_AGENT,
                "Referer" to "https://y.qq.com/",
            ),
        )
        is ProviderMediaRef.Kugou -> ResolvedProviderStream(
            url = kugou.resolveAudio(ref.id.hash),
            headers = mapOf(
                "User-Agent" to "Android15-1070-11440-46-0-DiscoveryDRADProtocol-wifi",
                "Referer" to "https://www.kugou.com/",
            ),
        )
        is ProviderMediaRef.Kuwo -> ResolvedProviderStream(
            url = kuwo.resolveAudio(ref.id.id),
            headers = mapOf(
                "User-Agent" to ProviderHttp.USER_AGENT,
                "Referer" to "https://www.kuwo.cn/",
            ),
        )
        is ProviderMediaRef.Bodian -> ResolvedProviderStream(
            url = bodian.resolveAudio(ref.id.id),
            headers = mapOf("User-Agent" to ProviderHttp.USER_AGENT),
        )
    }

    private fun resolveViaLx(
        uri: String,
        ref: ProviderMediaRef,
        quality: AudioQuality,
    ): ResolvedProviderStream? {
        val fallback = lxFallback ?: return null
        if (ref is ProviderMediaRef.Bilibili) return null
        val meta = ProviderTrackRegistry.find(uri) ?: return null
        if (meta.title.isBlank() || meta.artists.isEmpty()) return null
        val (platform, infoJson) = lxNativeInfo(ref, meta)
        val request = ProviderLxRequest(
            stableId = providerMediaStableId(uri),
            title = meta.title,
            artists = meta.artists,
            album = meta.album,
            durationMs = meta.durationMs,
            nativePlatform = platform,
            nativeMusicInfoJson = infoJson,
            quality = quality,
        )
        return try {
            runBlocking { fallback(request) }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun lxNativeInfo(ref: ProviderMediaRef, meta: ProviderTrackMetadata): Pair<String?, String?> =
        when (ref) {
            is ProviderMediaRef.Qq -> {
                val track = runCatching { qq.lxTrack(ref.id.mid) }.getOrNull()
                val seconds = track?.durationSeconds?.takeIf { it > 0L } ?: (meta.durationMs / 1000L)
                "tx" to buildLxMusicInfo(
                    source = "tx",
                    id = ref.id.mid,
                    title = track?.name?.takeIf { it.isNotBlank() } ?: meta.title,
                    artist = track?.singer?.takeIf { it.isNotBlank() } ?: meta.artists.joinToString(" / "),
                    album = track?.album?.takeIf { it.isNotBlank() } ?: meta.album,
                    durationSeconds = seconds,
                ) {
                    put("strMediaMid", track?.mediaMid?.takeIf { it.isNotBlank() } ?: ref.id.mid)
                    put("albumMid", track?.albumMid.orEmpty())
                }
            }
            is ProviderMediaRef.Kugou -> "kg" to buildLxMusicInfo(
                source = "kg",
                id = ref.id.hash,
                title = meta.title,
                artist = meta.artists.joinToString(" / "),
                album = meta.album,
                durationSeconds = meta.durationMs / 1000L,
            ) {
                put("hash", ref.id.hash)
                put("strMediaMid", ref.id.hash)
            }
            is ProviderMediaRef.Kuwo -> "kw" to buildLxMusicInfo(
                source = "kw",
                id = ref.id.id,
                title = meta.title,
                artist = meta.artists.joinToString(" / "),
                album = meta.album,
                durationSeconds = meta.durationMs / 1000L,
            ) {
                put("rid", ref.id.id)
            }
            is ProviderMediaRef.Bodian -> "kw" to buildLxMusicInfo(
                source = "kw",
                id = ref.id.id,
                title = meta.title,
                artist = meta.artists.joinToString(" / "),
                album = meta.album,
                durationSeconds = meta.durationMs / 1000L,
            ) {
                put("rid", ref.id.id)
            }
            is ProviderMediaRef.Bilibili -> null to null
        }

    private fun buildLxMusicInfo(
        source: String,
        id: String,
        title: String,
        artist: String,
        album: String,
        durationSeconds: Long,
        extra: JSONObject.() -> Unit,
    ): String {
        val seconds = durationSeconds.coerceAtLeast(0L)
        val types = JSONArray()
        val typesMap = JSONObject()
        for (quality in LX_QUALITIES) {
            types.put(JSONObject().put("type", quality).put("size", JSONObject.NULL))
            typesMap.put(quality, JSONObject().put("size", JSONObject.NULL))
        }
        return JSONObject()
            .put("songmid", id)
            .put("songId", id)
            .put("id", id)
            .put("name", title)
            .put("title", title)
            .put("singer", artist)
            .put("artist", artist)
            .put("albumName", album)
            .put("album", album)
            .put("interval", "%02d:%02d".format(seconds / 60L, seconds % 60L))
            .put("duration", seconds)
            .put("img", "")
            .put("source", source)
            .put("types", types)
            .put("_types", typesMap)
            .put("typeUrl", JSONObject())
            .apply(extra)
            .toString()
    }

    fun invalidate(uri: String) {
        parseProviderMediaUri(uri)?.let { cache.remove(it.cacheKey) }
    }

    private companion object {
        const val STREAM_TTL_MS = 10 * 60 * 1000L
        val LX_QUALITIES = listOf("128k", "320k", "flac", "flac24bit")
    }
}

object ProviderPlayback {
    @Volatile
    var crossPlatformFallbackEnabled: Boolean = true

    @Volatile
    private var lxFallback: (suspend (ProviderLxRequest) -> ResolvedProviderStream?)? = null

    /** Installs the LX custom-source resolver used when native provider playback fails. */
    fun installLxFallback(fallback: suspend (ProviderLxRequest) -> ResolvedProviderStream?) {
        lxFallback = fallback
    }

    val resolver: ProviderPlaybackResolver by lazy {
        ProviderPlaybackResolver(lxFallback = { request -> lxFallback?.invoke(request) })
    }

    fun provider(id: MusicProviderId): MusicProvider? = resolver.provider(id)
}
