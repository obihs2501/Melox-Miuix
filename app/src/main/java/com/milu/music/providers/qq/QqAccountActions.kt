// SPDX-License-Identifier: AGPL-3.0-or-later
// Ported from MeloX-Third QQMusicFavoriteClient and AuraPlayer OfficialQqClient
// (AGPL-3.0-or-later). Cookie values and tokens are never logged or embedded in errors.
package com.milu.music.providers.qq

import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.account.ProviderAccounts
import com.milu.music.providers.account.ProviderLogin
import com.milu.music.providers.playback.ProviderHttp
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

data class QqCloudDirectory(val dirId: Int, val tid: Long, val title: String)

/** QQ account-level read/write features: green-diamond VIP badge and liked-song / playlist write. */
internal object QqAccountActions {
    private const val MUSICU_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg"
    private const val LIKE_DIR_ID = 201

    private data class CachedVip(val label: String, val expiresAtMs: Long)
    private val vipCache = ConcurrentHashMap<String, CachedVip>()

    private fun cookie(): String = ProviderAccounts.cookie(MusicProviderId.QQ)
    private fun sessionMap(): Map<String, String> =
        ProviderLogin.qqSessionCookies(cookie()).let { session ->
            if (session.isNotEmpty()) session else ProviderAccounts.parseCookieMap(cookie())
        }

    private fun uin(): String = ProviderLogin.qqUin(sessionMap()).ifBlank { "0" }

    private fun authKey(map: Map<String, String> = sessionMap()): String =
        listOf("qm_keyst", "qqmusic_key", "skey")
            .firstNotNullOfOrNull { map[it]?.takeIf { value -> value.isNotBlank() } }
            .orEmpty()

    private fun gtk(): Long {
        var h = 5381L
        for (ch in authKey()) h += (h shl 5) + ch.code
        return h and 0x7fffffffL
    }

    private fun headers(): Map<String, String> = mapOf(
        "User-Agent" to "QQMusic 140900008(android 15)",
        "Referer" to "https://y.qq.com/",
        "Origin" to "https://y.qq.com",
        "Cookie" to cookie(),
    )

    private fun musicu(
        module: String,
        method: String,
        param: JSONObject,
        androidAuth: Boolean = false,
        strictDataCode: Boolean = true,
    ): JSONObject {
        val ck = cookie()
        if (ck.isBlank() || uin() == "0") throw IOException("QQ_LOGIN_REQUIRED")
        val comm = if (androidAuth) {
            JSONObject()
                .put("ct", 11)
                .put("cv", 14090008)
                .put("v", 14090008)
                .put("chid", "10003505")
                .put("qq", uin())
                .put("authst", authKey())
                .put("tmeAppID", "qqmusic")
                .put("tmeLoginType", if (authKey().startsWith("W_X")) 1 else 2)
        } else {
            JSONObject().put("ct", 24).put("cv", 0).put("format", "json")
                .put("uin", uin()).put("g_tk", gtk()).put("g_tk_new_20200303", gtk())
        }
        val body = JSONObject()
            .put("comm", comm)
            .put("req_0", JSONObject().put("module", module).put("method", method).put("param", param))
        val root = ProviderHttp.postJson(MUSICU_URL, body, headers())
        if (root.optInt("code", -1) != 0) throw IOException("QQ_COMM_${root.optInt("code")}")
        val req = root.optJSONObject("req_0") ?: throw IOException("QQ_REQ_MISSING")
        val code = req.optInt("code", -1)
        if (code != 0) throw IOException("QQ_REQ_$code")
        val data = req.optJSONObject("data") ?: JSONObject()
        if (strictDataCode) {
            val inner = data.optInt("retCode", data.optInt("retcode", data.optInt("code", 0)))
            if (inner != 0 && (data.has("retCode") || data.has("retcode"))) {
                throw IOException("QQ_DATA_$inner")
            }
        }
        return data
    }

    /** Resolves a QQ mid into numeric (songId, songType) via UniformRuleCtrl with web fallback. */
    fun resolveSongRef(mid: String): Pair<Long, Int> {
        require(mid.matches(Regex("[A-Za-z0-9]{10,20}"))) { "Invalid QQ mid" }
        runCatching {
            val data = musicu(
                "music.trackInfo.UniformRuleCtrl",
                "CgiGetTrackInfo",
                JSONObject()
                    .put("ctx", 0).put("client", 1)
                    .put("types", JSONArray().put(0))
                    .put("modify_stamp", JSONArray().put(0))
                    .put("mids", JSONArray().put(mid)),
                strictDataCode = false,
            )
            val tracks = data.optJSONArray("tracks") ?: data.optJSONArray("track_list")
            if (tracks != null) {
                for (i in 0 until tracks.length()) {
                    val item = tracks.optJSONObject(i) ?: continue
                    val rowMid = item.optString("mid").ifBlank { item.optString("songmid") }
                    val id = item.optLong("id", item.optLong("songid", 0L))
                    if (id > 0L && (rowMid == mid || rowMid.isBlank())) {
                        return Pair(id, item.optInt("type", item.optInt("songtype", 0)))
                    }
                }
            }
        }
        val json = ProviderHttp.getJson(
            "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg",
            mapOf(
                "songmid" to mid, "tpl" to "yqq_song_detail", "format" to "json",
                "g_tk" to gtk().toString(), "loginUin" to uin(), "hostUin" to "0",
                "outCharset" to "utf8", "notice" to "0", "platform" to "yqq", "needNewCode" to "0",
            ),
            mapOf("Cookie" to cookie(), "Referer" to "https://y.qq.com/", "User-Agent" to ProviderHttp.USER_AGENT),
        )
        val arr = json.optJSONArray("data") ?: throw IOException("QQ_TRACK_REF_MISSING")
        val first = arr.optJSONObject(0) ?: throw IOException("QQ_TRACK_REF_MISSING")
        val id = first.optLong("id", 0L)
        if (id <= 0L) throw IOException("QQ_TRACK_REF_MISSING")
        return Pair(id, first.optInt("type", 0))
    }

    fun setLiked(mid: String, liked: Boolean) {
        val (songId, songType) = resolveSongRef(mid)
        setSongInDirectory(songId, songType, mid, LIKE_DIR_ID, liked)
    }

    fun addToDirectory(mid: String, dirId: Int) {
        val (songId, songType) = resolveSongRef(mid)
        setSongInDirectory(songId, songType, mid, dirId, true)
    }

    private fun setSongInDirectory(songId: Long, songType: Int, mid: String, dirId: Int, add: Boolean) {
        val param = JSONObject()
            .put("dirId", dirId)
            .put("tid", 0)
            .put("bFmtUtf8", true)
            .put("v_songInfo", JSONArray().put(JSONObject().put("songId", songId).put("songType", songType)))
        val written = runCatching {
            musicu(
                "music.musicasset.PlaylistDetailWrite",
                if (add) "AddSonglist" else "DelSonglist",
                param,
                androidAuth = true,
            )
        }.getOrNull()
        if (written != null) return
        // Legacy web fallback when the mobile write module rejects the session.
        if (add) {
            val res = ProviderHttp.getJson(
                "https://c.y.qq.com/splcloud/fcgi-bin/fcg_music_add2songdir.fcg",
                mapOf(
                    "g_tk" to gtk().toString(), "midlist" to mid, "typelist" to "13",
                    "dirid" to dirId.toString(), "addtype" to "", "sender" to "4",
                    "formsender" to "4", "r2" to "0", "r3" to "1", "utf8" to "1",
                ),
                mapOf("Cookie" to cookie(), "Referer" to "https://y.qq.com/n/ryqq/playlist/$dirId"),
            )
            if (res.optInt("code", -1) == 0) return
        } else {
            val res = ProviderHttp.getJson(
                "https://c.y.qq.com/qzone/fcg-bin/fcg_music_delbatchsong.fcg",
                mapOf(
                    "g_tk" to gtk().toString(), "loginUin" to uin(), "hostUin" to "0",
                    "format" to "json", "inCharset" to "utf8", "outCharset" to "utf-8",
                    "notice" to "0", "platform" to "yqq.post", "needNewCode" to "0",
                    "uin" to uin(), "dirid" to dirId.toString(), "ids" to songId.toString(),
                    "source" to "103", "types" to "3", "formsender" to "4",
                    "flag" to "2", "utf8" to "1", "from" to "3",
                ),
                mapOf("Cookie" to cookie(), "Referer" to "https://y.qq.com/n/ryqq/playlist/$dirId"),
            )
            if (res.optInt("code", -1) == 0) return
        }
        throw IOException("QQ_FAVORITE_WRITE_FAILED")
    }

    /** Lists user-owned QQ directories (including 我喜欢 dirId=201) via PlaylistBaseRead. */
    fun writableDirectories(): List<QqCloudDirectory> {
        val data = runCatching {
            musicu(
                "music.musicasset.PlaylistBaseRead",
                "GetPlaylistByUin",
                JSONObject().put("uin", uin()),
                strictDataCode = false,
            )
        }.getOrNull()
        val fromMusicu = parseDirectories(data?.optJSONArray("v_item") ?: data?.optJSONArray("vec_dir") ?: data?.optJSONArray("dirlist"))
        if (fromMusicu.isNotEmpty()) return fromMusicu
        // Web endpoint fallback: disslist entries expose dirid (201 = 我喜欢).
        val json = ProviderHttp.getJson(
            "https://c.y.qq.com/rsc/fcgi-bin/fcg_user_created_diss",
            mapOf(
                "hostuin" to uin(), "sin" to "0", "size" to "100",
                "g_tk" to gtk().toString(), "format" to "json", "inCharset" to "utf8",
                "outCharset" to "utf-8", "notice" to "0", "platform" to "yqq.json", "needNewCode" to "0",
            ),
            mapOf("Cookie" to cookie(), "Referer" to "https://y.qq.com/"),
        )
        val list = json.optJSONObject("data")?.optJSONArray("disslist") ?: return emptyList()
        val out = ArrayList<QqCloudDirectory>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val dirId = item.optInt("dirid", 0)
            val tid = item.optLong("tid", item.optLong("dissid", 0L))
            val name = item.optString("diss_name").ifBlank { item.optString("dissname") }
            if (name.isNotBlank() && (dirId > 0 || tid > 0L)) {
                out += QqCloudDirectory(if (dirId > 0) dirId else LIKE_DIR_ID, tid, name)
            }
        }
        return out
    }

    private fun parseDirectories(array: JSONArray?): List<QqCloudDirectory> {
        if (array == null) return emptyList()
        val out = ArrayList<QqCloudDirectory>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val source = item.optJSONObject("dirinfo") ?: item
            val dirId = source.optInt("dirid", source.optInt("dirId", -1))
            val tid = source.optLong("tid", source.optLong("disstid", 0L))
            val name = source.optString("dirname").ifBlank { source.optString("name") }
            if (name.isNotBlank() && dirId >= 0) out += QqCloudDirectory(dirId, tid, name)
        }
        return out
    }

    fun isLikedStrict(mid: String): Boolean {
        val dirs = writableDirectories()
        val likeDir = dirs.firstOrNull { it.dirId == LIKE_DIR_ID } ?: dirs.firstOrNull { it.title == "我喜欢" } ?: return false
        var begin = 0
        val disstid = likeDir.tid.takeIf { it > 0L } ?: return false
        while (begin < 1500) {
            val data = runCatching {
                musicu(
                    "music.srfDissInfo.DissInfo",
                    "CgiGetDiss",
                    JSONObject()
                        .put("disstid", disstid)
                        .put("dirid", likeDir.dirId)
                        .put("tag", true)
                        .put("song_begin", begin)
                        .put("song_num", 100)
                        .put("userinfo", false)
                        .put("orderlist", false)
                        .put("onlysonglist", false),
                    strictDataCode = false,
                )
            }.getOrNull() ?: return false
            val songlist = data.optJSONArray("songlist") ?: return false
            for (i in 0 until songlist.length()) {
                val row = songlist.optJSONObject(i) ?: continue
                val info = row.optJSONObject("songInfo") ?: row
                val rowMid = info.optString("songmid").ifBlank { info.optString("mid") }
                if (rowMid == mid) return true
            }
            if (songlist.length() < 100) return false
            begin += songlist.length()
        }
        return false
    }

    /** Green-diamond / Super-VIP label from QQ profile homepage (`lvinfo`). */
    fun vipLabel(force: Boolean = false): String {
        val cacheKey = uin() + ":" + cookie().hashCode()
        val now = System.currentTimeMillis()
        if (!force) vipCache[cacheKey]?.takeIf { it.expiresAtMs > now }?.let { return it.label }
        val ck = cookie()
        if (ck.isBlank() || uin() == "0") return ""
        val json = runCatching {
            ProviderHttp.getJson(
                "https://c.y.qq.com/rsc/fcgi-bin/fcg_get_profile_homepage.fcg",
                mapOf(
                    "cid" to "205360838", "ct" to "24", "cv" to "4747474", "format" to "json",
                    "inCharset" to "utf8", "outCharset" to "utf-8", "notice" to "0",
                    "platform" to "yqq.json", "needNewCode" to "0", "userid" to "0",
                    "reqfrom" to "1", "reqtype" to "0", "hostUin" to "0", "loginUin" to uin(),
                    "uin" to uin(), "g_tk" to gtk().toString(), "g_tk_new_20200303" to gtk().toString(),
                ),
                mapOf("Cookie" to ck, "Referer" to "https://y.qq.com/", "User-Agent" to ProviderHttp.USER_AGENT),
            )
        }.getOrNull() ?: return ""
        if (json.optInt("code", -1) !in listOf(0, 1)) {
            vipCache[cacheKey] = CachedVip("", now + 60_000L)
            return ""
        }
        val creator = json.optJSONObject("data")?.optJSONObject("creator") ?: return ""
        var label = ""
        val lv = creator.optJSONArray("lvinfo")
        if (lv != null) {
            for (i in 0 until lv.length()) {
                val row = lv.optJSONObject(i) ?: continue
                val text = (row.optString("name") + " " + row.optString("title") + " " + row.optString("iconurl")).lowercase()
                when {
                    "svip" in text || "super" in text || "超级会员" in text -> label = "超级会员"
                    ("year" in text || "luxury" in text || "豪华绿钻" in text || "g_vip" in text) && label != "超级会员" -> label = "豪华绿钻"
                    ("green" in text || "绿钻" in text || "vip" in text) && label.isEmpty() -> label = "绿钻"
                }
            }
        }
        if (label.isEmpty() && creator.optInt("isVip", creator.optInt("vip", 0)) > 0) label = "绿钻"
        vipCache[cacheKey] = CachedVip(label, now + 5 * 60_000L)
        return label
    }
}
