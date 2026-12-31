// SPDX-License-Identifier: AGPL-3.0-or-later
// Title normalization helpers ported from AliveSmusic's OriginalTitle.kt:
// https://github.com/1989930042-pixel/AliveSmusic
package com.milu.music.providers

import org.json.JSONArray
import org.json.JSONObject

/** First non-blank string among [keys]; treats JSON null and the literal "null" as absent. */
internal fun JSONObject.firstString(vararg keys: String): String =
    keys.firstNotNullOfOrNull { key ->
        optString(key).trim().takeUnless { it.isEmpty() || it == "null" }
    }.orEmpty()

internal fun JSONArray?.objects(): List<JSONObject> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optJSONObject(it) }
}

/**
 * Removes a trailing Chinese translated-title suffix such as "Shape of You (你的形状)".
 * Only applies when the original title is non-Chinese and the trailing bracket is Chinese, so
 * version markers like (Live) after a Chinese title stay untouched.
 */
internal fun stripTranslatedTitleSuffix(title: String): String {
    val raw = title.trim()
    if (raw.length < 4) return title
    val close = raw.last()
    val open = when (close) {
        ')' -> '('
        '）' -> '（'
        else -> return title
    }
    val at = raw.lastIndexOf(open)
    if (at <= 0) return title
    val base = raw.substring(0, at).trim()
    val alias = raw.substring(at + 1, raw.length - 1).trim()
    if (base.isEmpty() || alias.isEmpty() || alias.indexOf(close) >= 0) return title
    if (!allHan(alias) || allHan(base)) return title
    return base
}

private fun allHan(text: String): Boolean {
    var any = false
    var index = 0
    while (index < text.length) {
        val codePoint = text.codePointAt(index)
        index += Character.charCount(codePoint)
        if (Character.isLetter(codePoint)) {
            if (Character.UnicodeScript.of(codePoint) != Character.UnicodeScript.HAN) return false
            any = true
        }
    }
    return any
}

/** Original song title across Kuwo/Bodian rows: ORINAME wins over the localized SONGNAME/NAME. */
internal fun pickOriginalTitle(row: JSONObject): String {
    val raw = TITLE_KEYS.firstNotNullOfOrNull { key ->
        row.optString(key).takeIf { it.isNotBlank() && it != "null" }
    }.orEmpty()
    return stripTranslatedTitleSuffix(raw)
}

private val TITLE_KEYS = listOf(
    "ORINAME", "oriName", "originalName", "original_name", "name_original", "originalSongName",
    "NAME", "name", "SONGNAME", "songname", "title",
)
