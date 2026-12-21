package com.melox.player.ui.component.library

import java.net.URI
import java.util.Locale

internal const val MAX_CLOUD_ARTWORK_BYTES = 5L * 1024L * 1024L
internal const val MAX_CLOUD_ARTWORK_DIMENSION = 8_192
internal const val MAX_CLOUD_ARTWORK_PIXELS = 40_000_000L
internal const val MAX_CLOUD_ARTWORK_REDIRECTS = 3

/** Accepts only HTTPS artwork URLs on the NetEase music CDN hosts. */
internal fun parseCloudArtworkUrl(raw: String, base: URI? = null): URI? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
    val candidate = runCatching {
        if (base != null) base.resolve(trimmed) else URI(trimmed)
    }.getOrNull() ?: return null
    if (!candidate.isAbsolute) return null
    if (!candidate.scheme.equals("https", ignoreCase = true)) return null
    if (candidate.rawUserInfo != null) return null
    if (candidate.port != -1 && candidate.port != 443) return null
    val host = candidate.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
    if (!isAllowedCloudArtworkHost(host)) return null
    return candidate
}

/**
 * Requests a CDN-resized NetEase image for [targetSizePx] so cards and rows do not download
 * full-resolution covers. URLs that already carry their own transform are left untouched.
 */
internal fun cloudArtworkUrlWithSize(rawUrl: String, targetSizePx: Int): String {
    val uri = parseCloudArtworkUrl(rawUrl) ?: return rawUrl
    val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
    if (!host.endsWith(".music.126.net")) return rawUrl
    val query = uri.rawQuery.orEmpty()
    if (query.split('&').any { it.startsWith("param=", ignoreCase = true) }) return rawUrl
    val size = targetSizePx.coerceIn(64, 2048)
    val separator = if (query.isEmpty()) "?" else "&"
    val base = uri.toString().substringBefore('#')
    return "$base${separator}param=${size}y${size}"
}

internal fun isAllowedCloudArtworkHost(host: String): Boolean {
    val normalized = host.lowercase(Locale.ROOT).trimEnd('.')
    if (normalized.isEmpty()) return false
    return normalized == "music.126.net" || normalized.endsWith(".music.126.net") ||
        normalized == "music.163.com" || normalized.endsWith(".music.163.com")
}
