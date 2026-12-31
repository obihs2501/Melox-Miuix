// SPDX-License-Identifier: AGPL-3.0-or-later
// WBI signing adapted from AliveSmusic's BilibiliApi.kt (BilibiliWbi):
// https://github.com/1989930042-pixel/AliveSmusic
package com.milu.music.providers.bilibili

import java.net.URLEncoder
import java.security.MessageDigest

/** Standard Bilibili WBI signing (wts + mixin-key MD5). */
internal object BilibiliWbi {
    private val mixinKeyEncTab = intArrayOf(
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
        27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
    )
    private val chrFilter = Regex("[!'()*]")

    fun fileName(url: String): String =
        url.substringAfterLast('/').substringBeforeLast('.', url.substringAfterLast('/'))

    fun mixinKey(imgUrl: String, subUrl: String): String {
        val orig = fileName(imgUrl) + fileName(subUrl)
        if (orig.length < 64) return ""
        return buildString(32) { mixinKeyEncTab.forEach { append(orig[it]) } }
    }

    fun encode(value: String): String =
        URLEncoder.encode(value.replace(chrFilter, ""), "UTF-8")
            .replace("+", "%20")
            .replace("*", "%2A")
            .replace("%7E", "~")

    fun sign(params: Map<String, String>, mixinKey: String, wts: Long): Map<String, String> {
        val signed = LinkedHashMap<String, String>(params.size + 2)
        signed.putAll(params)
        signed["wts"] = wts.toString()
        if (mixinKey.length != 32) return signed
        val query = signed.keys.sorted().joinToString("&") { key ->
            "${encode(key)}=${encode(signed.getValue(key))}"
        }
        signed["w_rid"] = md5(query + mixinKey)
        return signed
    }

    fun md5(value: String): String =
        MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
