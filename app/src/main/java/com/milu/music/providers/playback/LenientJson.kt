// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import java.io.IOException
import org.json.JSONObject

/**
 * Converts the single-quoted, JavaScript-style objects returned by some legacy music APIs
 * (for example Kuwo's `search.kuwo.cn/r.s`) into strict JSON that [JSONObject] can parse.
 */
internal object LenientJson {
    fun toStrict(raw: String): String {
        val out = StringBuilder(raw.length + 16)
        var inString = false
        var index = 0
        while (index < raw.length) {
            val ch = raw[index]
            if (!inString) {
                if (ch == '\'') {
                    out.append('"')
                    inString = true
                } else {
                    out.append(ch)
                }
                index++
                continue
            }
            when (ch) {
                '\\' -> {
                    val next = raw.getOrNull(index + 1)
                    if (next == null) {
                        out.append('\\')
                        index++
                    } else {
                        if (next == '\'') out.append('\'') else out.append('\\').append(next)
                        index += 2
                    }
                }
                '"' -> {
                    out.append("\\\"")
                    index++
                }
                '\'' -> {
                    var look = index + 1
                    while (look < raw.length && raw[look].isWhitespace()) look++
                    val next = raw.getOrNull(look)
                    if (next == null || next == ',' || next == '}' || next == ']' || next == ':') {
                        out.append('"')
                        inString = false
                    } else {
                        out.append('\'')
                    }
                    index++
                }
                else -> {
                    out.append(ch)
                    index++
                }
            }
        }
        return out.toString()
    }

    fun parseObject(raw: String): JSONObject {
        if (raw.isBlank()) throw IOException("EMPTY_RESPONSE")
        return try {
            JSONObject(toStrict(raw))
        } catch (_: Exception) {
            throw IOException("INVALID_RESPONSE")
        }
    }
}
