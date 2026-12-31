// SPDX-License-Identifier: AGPL-3.0-or-later
// Kuwo metadata field mapping and search conventions adapted from AliveSmusic's ExtraMusicApi.kt:
// https://github.com/1989930042-pixel/AliveSmusic
// Original Aura Player copyright belongs to ColdP and contributors.
package com.milu.music.providers.kuwo

import java.io.IOException
import java.net.URI

private const val TRACK_PREFIX = "kuwo://track/"
private const val KUWO_WEB = "https://www.kuwo.cn/"

data class KuwoTrackRef(val id: String) {
    init { require(ID.matches(id) && id.toLongOrNull()?.let { it > 0 } == true) }
    val stableKey: String get() = "$TRACK_PREFIX$id"
    val handoffUri: String get() = "${KUWO_WEB}play_detail/$id"
    companion object {
        internal val ID = Regex("[0-9]{1,20}")
        fun parse(value: String) = value.removePrefix("MUSIC_").takeIf(ID::matches)?.takeIf { it.toLongOrNull()?.let { n -> n > 0 } == true }?.let(::KuwoTrackRef)
        fun fromStableKey(key: String): KuwoTrackRef? = key.takeIf { it.startsWith(TRACK_PREFIX) }
            ?.removePrefix(TRACK_PREFIX)?.let(::parse)?.takeIf { it.stableKey == key }
    }
}
object KuwoLinkParser {
    fun parse(input: String): KuwoTrackRef? {
        KuwoTrackRef.parse(input.trim())?.let { return it }
        val uri = runCatching { URI(input.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", true) || uri.host?.lowercase() !in setOf("kuwo.cn", "www.kuwo.cn") || uri.rawUserInfo != null || uri.port != -1) return null
        val path = Regex("^/(?:play_detail|song)/([0-9]{1,20})$").matchEntire(uri.rawPath)?.groupValues?.get(1)
        if (path != null) return KuwoTrackRef.parse(path)
        val ids = uri.rawQuery.orEmpty().split('&').mapNotNull { part ->
            val p = part.split('=', limit = 2); if (p[0] == "musicId" || p[0] == "rid") p.getOrNull(1) else null
        }
        return ids.singleOrNull()?.let(KuwoTrackRef::parse)
    }
}

data class KuwoTrackMetadata(val ref: KuwoTrackRef, val title: String, val artist: String = "", val album: String? = null,
                             val durationMs: Long = 0, val artworkUrl: String? = null)
data class KuwoMetadataPage(val items: List<KuwoTrackMetadata>, val total: Int? = null)
/** Metadata-only connector. No authentication or media resolution is part of this contract. */
fun interface KuwoMetadataTransport {
    @Throws(IOException::class) fun searchTracks(query: String, offset: Int, limit: Int): KuwoMetadataPage
}
class KuwoApiClient(private val transport: KuwoMetadataTransport) {
    @Throws(IOException::class)
    fun search(query: String, offset: Int = 0, limit: Int = 30): KuwoMetadataPage {
        val q = query.trim(); val start = offset.coerceAtLeast(0); val size = limit.coerceIn(1, 100)
        if (q.isEmpty()) return KuwoMetadataPage(emptyList(), 0)
        val page = transport.searchTracks(q, start, size)
        return KuwoMetadataPage(page.items.filter { it.title.isNotBlank() }.distinctBy { it.ref.id }, page.total?.takeIf { it >= 0 })
    }
}
fun kuwoTrackFromFields(fields: Map<String, String?>): KuwoTrackMetadata? {
    val rawId = fields["MUSICRID"] ?: fields["rid"] ?: fields["musicId"] ?: fields["id"] ?: return null
    val ref = KuwoTrackRef.parse(rawId) ?: return null
    val title = (fields["NAME"] ?: fields["name"] ?: fields["SONGNAME"] ?: fields["title"]).orEmpty().trim().takeIf(String::isNotEmpty) ?: return null
    val seconds = (fields["DURATION"] ?: fields["duration"] ?: fields["song_duration"])?.toLongOrNull()
        ?.takeIf { it in 1..86400 } ?: 0L
    return KuwoTrackMetadata(ref, title, (fields["ARTIST"] ?: fields["artist"]).orEmpty().trim(),
        (fields["ALBUM"] ?: fields["album"])?.trim()?.takeIf(String::isNotEmpty), seconds * 1000,
        (fields["web_albumpic_short"] ?: fields["album_pic"] ?: fields["pic"])?.trim()?.takeIf(String::isNotEmpty))
}
