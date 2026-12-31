// SPDX-License-Identifier: AGPL-3.0-or-later
// Metadata mapping adapted from AliveSmusic's BilibiliApi.kt:
// https://github.com/1989930042-pixel/AliveSmusic
// Upstream Aura Player copyright belongs to ColdP and contributors.
package com.milu.music.providers.bilibili

import java.io.IOException
import java.net.URI
import java.net.URISyntaxException

const val BILIBILI_PROVIDER_ID = "bilibili"

private val BV_ID = Regex("[Bb][Vv][0-9A-Za-z]{10}")
private val AV_ID = Regex("[Aa][Vv]([0-9]+)")
private val DIGITS = Regex("[0-9]+")
private const val VIDEO_WEB = "https://www.bilibili.com/video/"
private const val TRACK_PREFIX = "bilibili://video/"

/** BV payload letters are case-sensitive; only the BV/av prefix is normalized. */
data class BilibiliVideoId(val value: String) {
    init { require(normalize(value) == value) { "Expected a canonical Bilibili video ID" } }

    companion object {
        fun parse(input: String): BilibiliVideoId? = normalize(input.trim())?.let(::BilibiliVideoId)

        private fun normalize(value: String): String? {
            if (BV_ID.matches(value)) return "BV" + value.drop(2)
            val aid = AV_ID.matchEntire(value)?.groupValues?.get(1)?.toLongOrNull()
            return aid?.takeIf { it > 0L }?.let { "av$it" }
        }
    }
}

sealed interface BilibiliLink {
    /** Open this official HTTPS link in the platform's app or the browser. */
    val handoffUri: String
}

/** Part numbers are 1-based. CDN URLs and session data are never part of identity. */
data class BilibiliRef(val videoId: BilibiliVideoId, val page: Int = 1) : BilibiliLink {
    init { require(page > 0) { "Part must be positive" } }

    val stableKey: String get() = "$TRACK_PREFIX${videoId.value}/$page"
    override val handoffUri: String
        get() = "$VIDEO_WEB${videoId.value}" + if (page == 1) "" else "?p=$page"

    companion object {
        fun fromStableKey(key: String): BilibiliRef? {
            if (!key.startsWith(TRACK_PREFIX)) return null
            val value = key.removePrefix(TRACK_PREFIX)
            val id = BilibiliVideoId.parse(value.substringBefore('/')) ?: return null
            val page = value.substringAfter('/', "").toIntOrNull()?.takeIf { it > 0 } ?: return null
            return BilibiliRef(id, page).takeIf { it.stableKey == key }
        }
    }
}

/** Opaque short links are handed to Bilibili, never followed by this adapter. */
data class BilibiliShortLink(val slug: String) : BilibiliLink {
    init { require(SLUG.matches(slug)) { "Invalid Bilibili short-link slug" } }
    override val handoffUri: String get() = "https://b23.tv/$slug"

    companion object {
        internal val SLUG = Regex("[A-Za-z0-9]{1,64}")
    }
}

object BilibiliLinkParser {
    private val videoHosts = setOf("bilibili.com", "www.bilibili.com", "m.bilibili.com")
    private val schemeLessHosts = Regex("(?i)^(?:(?:www\\.|m\\.)?bilibili\\.com|b23\\.tv)/")
    private val shareUrls = Regex("(?i)https?://[^\\s<>\"'，。！？；【】]+")

    /** Accepts a bare ID, an official video/short URL, or share text containing one URL. */
    fun parse(input: String): BilibiliLink? {
        val text = input.trim()
        BilibiliVideoId.parse(text)?.let { return BilibiliRef(it) }
        parseUrl(text)?.let { return it }
        // Don't extract a valid video ID from an unrelated URL, or pick between several URLs.
        val embedded = shareUrls.findAll(text).take(2).toList().singleOrNull() ?: return null
        if (embedded.range.first == 0 && embedded.range.last == text.lastIndex) return null
        return parseUrl(embedded.value)
    }

    private fun parseUrl(text: String): BilibiliLink? {
        val withScheme = when {
            text.startsWith("//") -> "https:$text"
            schemeLessHosts.containsMatchIn(text) -> "https://$text"
            else -> text
        }
        val uri = parseUri(withScheme) ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.rawUserInfo != null || uri.port != -1) return null
        val host = uri.host?.lowercase() ?: return null
        val path = uri.rawPath.removeSuffix("/")
        if (host == "b23.tv") {
            val slug = path.removePrefix("/")
            return slug.takeIf(BilibiliShortLink.SLUG::matches)?.let(::BilibiliShortLink)
        }
        if (host !in videoHosts || !path.startsWith("/video/")) return null
        val pathId = path.removePrefix("/video/")
        if ('/' in pathId || '%' in pathId) return null
        val id = BilibiliVideoId.parse(pathId) ?: return null
        val pageParams = uri.rawQuery.orEmpty().split('&').filter { it.substringBefore('=') == "p" }
        val page = when (pageParams.size) {
            0 -> 1
            1 -> pageParams.single().substringAfter('=', "").takeIf(DIGITS::matches)
                ?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            else -> return null
        }
        return BilibiliRef(id, page)
    }
}

data class BilibiliPart(val cid: Long, val page: Int, val title: String, val durationMs: Long)

data class BilibiliVideo(
    val id: BilibiliVideoId,
    val aid: Long?,
    val title: String,
    val uploader: String,
    val uploaderId: Long?,
    val coverUrl: String?,
    val durationMs: Long,
    val description: String,
    val parts: List<BilibiliPart>,
) {
    val ref: BilibiliRef get() = BilibiliRef(id)
}

data class BilibiliSearchPage(val items: List<BilibiliVideo>, val page: Int, val total: Int?, val hasMore: Boolean)

/** Only metadata from an authorized Bilibili API/connector belongs on this boundary. */
interface BilibiliMetadataTransport {
    @Throws(IOException::class)
    fun searchVideos(keyword: String, page: Int, pageSize: Int): BilibiliMetadataPage

    @Throws(IOException::class)
    fun videoDetail(videoId: BilibiliVideoId): BilibiliMetadataVideo
}

data class BilibiliMetadataPage(
    val items: List<BilibiliMetadataVideo>,
    val totalPages: Int? = null,
    val totalResults: Int? = null,
)

data class BilibiliMetadataVideo(
    val bvid: String,
    val title: String,
    val aid: Long? = null,
    val cid: Long? = null,
    val uploader: String = "",
    val uploaderId: Long? = null,
    val coverUrl: String? = null,
    val durationSeconds: Long? = null,
    val durationText: String? = null,
    val description: String = "",
    val parts: List<BilibiliMetadataPart> = emptyList(),
)

data class BilibiliMetadataPart(val cid: Long, val page: Int, val title: String, val durationSeconds: Long)

/** Synchronous metadata adapter. No default service, authentication, or media requests. */
class BilibiliProviderClient(private val transport: BilibiliMetadataTransport) {
    @Throws(IOException::class)
    fun search(keyword: String, page: Int = 1, pageSize: Int = 20): BilibiliSearchPage {
        val query = keyword.trim()
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 50)
        if (query.isEmpty()) return BilibiliSearchPage(emptyList(), safePage, 0, false)
        val result = transport.searchVideos(query, safePage, safeSize)
        val items = result.items.mapNotNull { item ->
            mapVideo(item)?.takeIf { cleanTitle(item.title).isNotBlank() }
        }.distinctBy { it.id }
        val total = result.totalResults?.takeIf { it >= 0 }
        val hasMore = when {
            result.totalPages != null && result.totalPages >= 0 -> safePage < result.totalPages
            total != null -> safePage.toLong() * safeSize < total
            else -> result.items.size >= safeSize
        }
        return BilibiliSearchPage(items, safePage, total, hasMore)
    }

    /** AV aliases are canonicalized using the BV ID in the authorized metadata response. */
    @Throws(IOException::class)
    fun detail(ref: BilibiliRef): BilibiliVideo {
        val video = mapVideo(transport.videoDetail(ref.videoId)) ?: throw IOException("BILIBILI_BAD_METADATA")
        val matches = if (ref.videoId.value.startsWith("BV")) video.id == ref.videoId
            else video.aid?.let { "av$it" } == ref.videoId.value
        if (!matches) throw IOException("BILIBILI_METADATA_ID_MISMATCH")
        return video
    }

    @Throws(IOException::class)
    fun resolvePart(ref: BilibiliRef): BilibiliPart = detail(ref).parts.firstOrNull { it.page == ref.page }
        ?: throw IOException("BILIBILI_PART_NOT_FOUND")

    @Throws(IOException::class)
    fun resolveCid(ref: BilibiliRef): Long = resolvePart(ref).cid

    private fun mapVideo(raw: BilibiliMetadataVideo): BilibiliVideo? {
        val id = BilibiliVideoId.parse(raw.bvid)?.takeIf { it.value.startsWith("BV") } ?: return null
        val title = cleanTitle(raw.title).ifBlank { id.value }
        val duration = raw.durationSeconds?.let(::secondsMs) ?: durationTextMs(raw.durationText.orEmpty())
        val parts = raw.parts.asSequence().filter { it.cid > 0L && it.page > 0 }.map {
            BilibiliPart(it.cid, it.page, cleanTitle(it.title).ifBlank { "P${it.page}" }, secondsMs(it.durationSeconds))
        }.distinctBy { it.page }.sortedBy { it.page }.toMutableList()
        val topCid = raw.cid?.takeIf { it > 0L }
        // The top-level CID describes the first part; don't invent a part in multipart data.
        if (parts.isEmpty() && topCid != null) parts += BilibiliPart(topCid, 1, title, duration)
        return BilibiliVideo(
            id, raw.aid?.takeIf { it > 0L }, title, raw.uploader.trim(), raw.uploaderId?.takeIf { it > 0L },
            normalizeCover(raw.coverUrl), duration.takeIf { it > 0L } ?: parts.firstOrNull()?.durationMs ?: 0L,
            cleanTitle(raw.description).takeUnless { it == "-" }.orEmpty(), parts.toList(),
        )
    }
}

private fun parseUri(value: String): URI? = try {
    URI(value)
} catch (_: URISyntaxException) {
    null
}

private fun normalizeCover(raw: String?): String? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val https = when {
        text.startsWith("//") -> "https:$text"
        text.startsWith("http://", ignoreCase = true) -> "https://${text.drop(7)}"
        else -> text
    }
    val uri = parseUri(https) ?: return null
    return https.takeIf { uri.scheme.equals("https", true) && uri.host != null && uri.rawUserInfo == null }
}

private val HTML_TAG = Regex("<[^>]*>")
private val HTML_ENTITY = Regex("&(?:amp|lt|gt|quot|apos|nbsp|#39|#x27);")
private val HTML_ENTITIES = mapOf(
    "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&apos;" to "'",
    "&#39;" to "'", "&#x27;" to "'", "&nbsp;" to " ",
)

private fun cleanTitle(raw: String): String = HTML_ENTITY.replace(HTML_TAG.replace(raw, "")) {
    HTML_ENTITIES.getValue(it.value)
}.replace("​", "").trim()

private fun secondsMs(seconds: Long): Long = seconds.coerceIn(0L, Long.MAX_VALUE / 1000L) * 1000L

private fun durationTextMs(raw: String): Long {
    val parts = raw.trim().split(':')
    if (parts.size > 3) return 0L
    var seconds = 0L
    for ((index, part) in parts.withIndex()) {
        val value = part.trim().takeIf(DIGITS::matches)?.toLongOrNull() ?: return 0L
        if (index > 0 && value >= 60L) return 0L
        if (seconds > (Long.MAX_VALUE - value) / 60L) return 0L
        seconds = seconds * 60L + value
    }
    return secondsMs(seconds)
}
