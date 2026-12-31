// SPDX-License-Identifier: AGPL-3.0-or-later
// Bodian metadata field mapping and API naming adapted from AliveSmusic's ExtraMusicApi.kt:
// https://github.com/1989930042-pixel/AliveSmusic
// Original Aura Player copyright belongs to ColdP and contributors.
package com.milu.music.providers.bodian

import java.io.IOException
import java.net.URI

private const val TRACK_PREFIX = "bodian://track/"
data class BodianTrackRef(val id: String) {
    init { require(ID.matches(id) && id.toLongOrNull()?.let { it > 0 } == true) }
    val stableKey: String get() = "$TRACK_PREFIX$id"
    val handoffUri: String get() = "https://bd.kuwo.cn/play_detail/$id"
    companion object {
        internal val ID = Regex("[0-9]{1,20}")
        fun parse(value: String) = value.takeIf(ID::matches)?.takeIf { it.toLongOrNull()?.let { n -> n > 0 } == true }?.let(::BodianTrackRef)
        fun fromStableKey(key: String): BodianTrackRef? = key.takeIf { it.startsWith(TRACK_PREFIX) }
            ?.removePrefix(TRACK_PREFIX)?.let(::parse)?.takeIf { it.stableKey == key }
    }
}

object BodianLinkParser {
    fun parse(input: String): BodianTrackRef? {
        BodianTrackRef.parse(input.trim())?.let { return it }
        val uri = runCatching { URI(input.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", true) || uri.host?.lowercase() !in setOf("bd.kuwo.cn", "www.kuwo.cn") || uri.rawUserInfo != null || uri.port != -1) return null
        val pathId = Regex("^/(?:play_detail|song)/([0-9]{1,20})$").matchEntire(uri.rawPath)?.groupValues?.get(1)
        return pathId?.let(BodianTrackRef::parse)
    }
}

data class BodianTrackMetadata(val ref: BodianTrackRef, val title: String, val artist: String = "", val album: String? = null,
                               val durationMs: Long = 0, val artworkUrl: String? = null)
data class BodianMetadataPage(val items: List<BodianTrackMetadata>, val total: Int? = null)
/** Metadata-only connector. No credentials, login, or media endpoints are defined here. */
fun interface BodianMetadataTransport {
    @Throws(IOException::class) fun searchTracks(query: String, offset: Int, limit: Int): BodianMetadataPage
}
class BodianApiClient(private val transport: BodianMetadataTransport) {
    @Throws(IOException::class)
    fun search(query: String, offset: Int = 0, limit: Int = 30): BodianMetadataPage {
        val q = query.trim(); val start = offset.coerceAtLeast(0); val size = limit.coerceIn(1, 100)
        if (q.isEmpty()) return BodianMetadataPage(emptyList(), 0)
        val page = transport.searchTracks(q, start, size)
        return BodianMetadataPage(page.items.filter { it.title.isNotBlank() }.distinctBy { it.ref.id }, page.total?.takeIf { it >= 0 })
    }
}
fun bodianTrackFromFields(fields: Map<String, String?>): BodianTrackMetadata? {
    val ref = BodianTrackRef.parse(fields["musicId"] ?: fields["music_id"] ?: fields["rid"] ?: fields["id"] ?: "") ?: return null
    val title = (fields["originalName"] ?: fields["name"] ?: fields["songName"] ?: fields["title"]).orEmpty().trim().takeIf(String::isNotEmpty) ?: return null
    val raw = fields["durationMs"]?.toLongOrNull()?.takeIf { it > 0 } ?: fields["duration"]?.toDoubleOrNull()
        ?.takeIf { it.isFinite() && it > 0 && it < 10000 }?.let { (it * 1000).toLong() } ?: 0L
    return BodianTrackMetadata(ref, title, fields["artist"]?.trim().orEmpty(), fields["album"]?.trim()?.takeIf(String::isNotEmpty), raw,
        fields["albumPic"]?.trim()?.takeIf(String::isNotEmpty))
}
