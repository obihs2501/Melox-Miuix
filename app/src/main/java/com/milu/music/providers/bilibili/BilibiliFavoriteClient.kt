// SPDX-License-Identifier: AGPL-3.0-or-later
// Ported from AliveSmusic BilibiliApi (https://github.com/1989930042-pixel/AliveSmusic), AGPL-3.0-or-later.
package com.milu.music.providers.bilibili

import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.account.ProviderAccounts
import com.milu.music.providers.playback.ProviderHttp
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class BiliFavFolder(val id: Long, val title: String, val mediaCount: Long)

/** Bilibili favorite-folder read/write via `x/v3/fav` endpoints. */
internal object BilibiliFavoriteClient {
    private data class CachedFolders(val list: List<BiliFavFolder>, val expiresAtMs: Long)
    private val folderCache = ConcurrentHashMap<Long, CachedFolders>()

    private fun cookie(): String = ProviderAccounts.cookie(MusicProviderId.BILIBILI)

    private fun csrf(): String {
        val map = ProviderAccounts.parseCookieMap(cookie())
        return map["bili_jct"].orEmpty()
    }

    private fun headers(form: Boolean = false): Map<String, String> = buildMap {
        put("User-Agent", ProviderHttp.USER_AGENT)
        put("Referer", "https://www.bilibili.com/")
        put("Cookie", cookie())
        if (form) put("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
    }

    fun folders(force: Boolean = false): List<BiliFavFolder> {
        val uid = ProviderAccounts.account(MusicProviderId.BILIBILI)?.userId?.toLongOrNull() ?: return emptyList()
        if (uid <= 0L) return emptyList()
        val now = System.currentTimeMillis()
        if (!force) folderCache[uid]?.takeIf { it.expiresAtMs > now }?.let { return it.list }
        val json = ProviderHttp.getJson(
            "https://api.bilibili.com/x/v3/fav/folder/created/list-all",
            mapOf("up_mid" to uid.toString(), "ps" to "50"),
            headers(),
        )
        if (json.optInt("code", -1) != 0) return emptyList()
        val arr = json.optJSONObject("data")?.optJSONArray("list") ?: return emptyList()
        val out = ArrayList<BiliFavFolder>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optLong("id", 0L)
            if (id <= 0L) continue
            out += BiliFavFolder(id, item.optString("title").ifBlank { "收藏夹 $id" }, item.optLong("media_count", 0L))
        }
        folderCache[uid] = CachedFolders(out, now + 120_000L)
        return out
    }

    fun setFavorited(bvid: String, folderId: Long, favorite: Boolean) {
        val meta = runCatching { BilibiliWebClient().videoDetail(BilibiliVideoId(bvid)) }.getOrNull()
        val aid = meta?.aid ?: throw IOException("BILI_AID_MISSING")
        val csrfToken = csrf()
        if (csrfToken.isBlank()) throw IOException("BILI_LOGIN_REQUIRED")
        val formBody = buildString {
            append("resources=").append(ProviderHttp.encode("$aid:2"))
            if (favorite) {
                append("&add_media_ids=").append(ProviderHttp.encode(folderId.toString()))
            } else {
                append("&del_media_ids=").append(ProviderHttp.encode(folderId.toString()))
            }
            append("&platform=web&csrf=").append(ProviderHttp.encode(csrfToken))
        }
        val conn = (URL("https://api.bilibili.com/x/v3/fav/resource/batch-deal").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            headers(form = true).forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            val bytes = formBody.toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes() }?.toString(Charsets.UTF_8).orEmpty()
            if (code !in 200..299) throw IOException("HTTP_$code")
            val json = ProviderHttp.parseJson(text)
            if (json.optInt("code", -1) != 0) throw IOException("BILI_FAV_FAILED_${json.optInt("code")}")
        } finally {
            conn.disconnect()
        }
    }

    fun isFavoritedInDefault(bvid: String): Boolean {
        val list = runCatching { folders() }.getOrDefault(emptyList())
        val first = list.firstOrNull { it.title == "默认收藏夹" } ?: list.firstOrNull() ?: return false
        val listJson = runCatching {
            ProviderHttp.getJson(
                "https://api.bilibili.com/x/v3/fav/resource/list",
                mapOf("media_id" to first.id.toString(), "ps" to "40", "pn" to "1"),
                headers(),
            )
        }.getOrNull() ?: return false
        val medias = listJson.optJSONObject("data")?.optJSONArray("medias") ?: return false
        for (i in 0 until medias.length()) {
            val m = medias.optJSONObject(i) ?: continue
            if (m.optString("bvid") == bvid) return true
        }
        return false
    }

    fun isLogin(): Boolean {
        val ck = cookie()
        if (ck.isBlank()) return false
        val json = runCatching {
            ProviderHttp.getJson(
                "https://api.bilibili.com/x/web-interface/nav",
                emptyMap(),
                mapOf("Cookie" to ck, "Referer" to "https://www.bilibili.com/", "User-Agent" to ProviderHttp.USER_AGENT),
            )
        }.getOrNull() ?: return false
        val data = json.optJSONObject("data") ?: return false
        return data.optBoolean("isLogin", false) || data.optLong("mid", 0L) > 0L
    }
}
