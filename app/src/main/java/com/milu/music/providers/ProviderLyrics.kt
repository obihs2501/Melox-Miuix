// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers

import java.util.Base64
import java.util.Locale

/** Builds a standard LRC timestamp (`[mm:ss.xx]`) for a millisecond offset. */
internal fun lrcTimestamp(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val minutes = safe / 60_000L
    val seconds = (safe % 60_000L) / 1_000L
    val centis = (safe % 1_000L) / 10L
    return String.format(Locale.US, "[%02d:%02d.%02d]", minutes, seconds, centis)
}

/** Joins timed lines into LRC text, sorted by start time and skipping blank lines. */
internal fun buildLrc(lines: List<Pair<Long, String>>): String? {
    val sorted = lines.asSequence()
        .filter { (time, text) -> time >= 0L && text.isNotBlank() }
        .sortedBy { it.first }
        .toList()
    if (sorted.isEmpty()) return null
    return sorted.joinToString(separator = "\n") { (time, text) -> lrcTimestamp(time) + text.trim() }
}

/**
 * Decodes a base64 payload (standard or URL-safe alphabet, ignoring whitespace) into UTF-8 text.
 * Returns null when [raw] is blank or not valid base64.
 */
internal fun decodeBase64Text(raw: String): String? {
    val compact = raw.filterNot { it.isWhitespace() }
    if (compact.isEmpty()) return null
    return try {
        String(Base64.getDecoder().decode(compact), Charsets.UTF_8).takeIf { it.isNotBlank() }
    } catch (_: IllegalArgumentException) {
        null
    }
}
