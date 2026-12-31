// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.bilibili.BilibiliRef
import com.milu.music.providers.bodian.BodianTrackRef
import com.milu.music.providers.kugou.KugouTrackId
import com.milu.music.providers.kuwo.KuwoTrackRef
import com.milu.music.providers.qq.QqTrackId
import java.util.Locale
import kotlin.math.absoluteValue

/**
 * Stable, signed-URL-free identity of a provider track that the in-app player resolves on demand.
 */
sealed interface ProviderMediaRef {
    val provider: MusicProviderId
    val uri: String
    val cacheKey: String

    data class Bilibili(val ref: BilibiliRef) : ProviderMediaRef {
        override val provider: MusicProviderId get() = MusicProviderId.BILIBILI
        override val uri: String get() = ref.stableKey
        override val cacheKey: String get() = "bilibili:${ref.videoId.value}:${ref.page}"
    }

    data class Qq(val id: QqTrackId) : ProviderMediaRef {
        override val provider: MusicProviderId get() = MusicProviderId.QQ
        override val uri: String get() = "$QQ_TRACK_PREFIX${id.mid}"
        override val cacheKey: String get() = "qq:${id.mid}"
    }

    data class Kugou(val id: KugouTrackId) : ProviderMediaRef {
        override val provider: MusicProviderId get() = MusicProviderId.KUGOU
        override val uri: String get() = "$KUGOU_TRACK_PREFIX${id.hash.lowercase(Locale.ROOT)}"
        override val cacheKey: String get() = "kugou:${id.hash.lowercase(Locale.ROOT)}"

        // Kugou hashes are hex and case-insensitive; the canonical URI is lowercase.
        override fun equals(other: Any?): Boolean =
            other is Kugou && id.hash.equals(other.id.hash, ignoreCase = true) &&
                id.albumAudioId == other.id.albumAudioId

        override fun hashCode(): Int = 31 * id.hash.lowercase(Locale.ROOT).hashCode() +
            id.albumAudioId.hashCode()
    }

    data class Kuwo(val id: KuwoTrackRef) : ProviderMediaRef {
        override val provider: MusicProviderId get() = MusicProviderId.KUWO
        override val uri: String get() = id.stableKey
        override val cacheKey: String get() = "kuwo:${id.id}"
    }

    data class Bodian(val id: BodianTrackRef) : ProviderMediaRef {
        override val provider: MusicProviderId get() = MusicProviderId.BODIAN
        override val uri: String get() = id.stableKey
        override val cacheKey: String get() = "bodian:${id.id}"
    }
}

private const val QQ_TRACK_PREFIX = "qq://track/"
private const val KUGOU_TRACK_PREFIX = "kugou://track/"
private val QQ_MID = Regex("[A-Za-z0-9_-]{1,128}")
private val KUGOU_HASH = Regex("[A-Fa-f0-9]{8,64}")

/** Parses only canonical provider media URIs; unknown schemes and malformed payloads return null. */
internal fun parseProviderMediaUri(raw: String): ProviderMediaRef? {
    if (raw.isEmpty()) return null
    BilibiliRef.fromStableKey(raw)?.let { return ProviderMediaRef.Bilibili(it) }
    KuwoTrackRef.fromStableKey(raw)?.let { return ProviderMediaRef.Kuwo(it) }
    BodianTrackRef.fromStableKey(raw)?.let { return ProviderMediaRef.Bodian(it) }
    if (raw.startsWith(QQ_TRACK_PREFIX)) {
        val mid = raw.removePrefix(QQ_TRACK_PREFIX)
        if (QQ_MID.matches(mid)) return ProviderMediaRef.Qq(QqTrackId(mid))
    }
    if (raw.startsWith(KUGOU_TRACK_PREFIX)) {
        val hash = raw.removePrefix(KUGOU_TRACK_PREFIX)
        if (KUGOU_HASH.matches(hash)) {
            return ProviderMediaRef.Kugou(KugouTrackId(hash.lowercase(Locale.ROOT)))
        }
    }
    return null
}

internal fun String.isProviderMediaUri(): Boolean = parseProviderMediaUri(this) != null

fun isProviderUriString(raw: String): Boolean = parseProviderMediaUri(raw) != null

internal fun providerMediaCacheKey(raw: String): String? = parseProviderMediaUri(raw)?.cacheKey

/** Stable negative id used by [com.milu.music.cloud.CloudPlaybackFailure] to correlate errors. */
internal fun providerMediaStableId(raw: String): Long {
    val h1 = raw.hashCode().toLong()
    val h2 = raw.reversed().hashCode().toLong()
    val combined = (h1 * 1_000_003L) xor h2
    val positive = (combined.absoluteValue % 700_000_000_000L) + 1_000_000_000_000L
    return -positive
}
