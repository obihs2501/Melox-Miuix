// SPDX-License-Identifier: AGPL-3.0-or-later
// QR login flows adapted from AliveSmusic (ExtraMusicApi.kt, BilibiliApi.kt, OfficialLoginActivity.kt)
// and AuraPlayer (KugouDirectApi.kt, KugouAccountApi.kt).
package com.milu.music.providers.account

import android.util.Base64
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.playback.ProviderHttp
import java.io.IOException
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** QR login and cookie-import flows for non-NetEase providers. */
object ProviderLogin {
    private val kuwoDevIds = ConcurrentHashMap<String, String>()

    suspend fun startQr(provider: MusicProviderId): ProviderQrSession = withContext(Dispatchers.IO) {
        when (provider) {
            MusicProviderId.BILIBILI -> biliStartQr()
            MusicProviderId.KUGOU -> kugouStartQr()
            MusicProviderId.BODIAN -> bodianStartQr()
            MusicProviderId.KUWO -> kuwoStartQr()
            MusicProviderId.QQ, MusicProviderId.NETEASE -> throw IOException("Use web or cookie login")
        }
    }

    suspend fun pollQr(provider: MusicProviderId, session: ProviderQrSession): ProviderQrPoll =
        withContext(Dispatchers.IO) {
            runCatching {
                when (provider) {
                    MusicProviderId.BILIBILI -> biliPollQr(session.token)
                    MusicProviderId.KUGOU -> kugouPollQr(session.token)
                    MusicProviderId.BODIAN -> bodianPollQr(session.token)
                    MusicProviderId.KUWO -> kuwoPollQr(session.token)
                    MusicProviderId.QQ, MusicProviderId.NETEASE ->
                        ProviderQrPoll(ProviderQrStatus.Waiting)
                }
            }.getOrElse { error ->
                val msg = error.message.orEmpty()
                if (msg.startsWith("LOGIN_EXPIRED")) ProviderQrPoll(ProviderQrStatus.Expired)
                else ProviderQrPoll(ProviderQrStatus.Failed, message = safeMessage(error))
            }
        }


    private fun safeMessage(error: Throwable): String {
        val raw = error.message.orEmpty()
        // Never surface URLs or cookie values inside transport errors.
        return when {
            raw.startsWith("HTTP_") -> raw
            raw.matches(Regex("[A-Z][A-Z0-9_]{2,40}")) -> raw
            raw.isBlank() -> "NETWORK_ERROR"
            else -> raw.take(80)
        }
    }

    /** Validates an imported cookie string, returning the account profile or throwing. */
    suspend fun importCookie(provider: MusicProviderId, rawCookie: String): ProviderAccount =
        withContext(Dispatchers.IO) {
            val cleaned = ProviderAccounts.cleanCookieInput(rawCookie)
            when (provider) {
                MusicProviderId.BILIBILI -> {
                    val map = ProviderAccounts.parseCookieMap(cleaned)
                    if (map["SESSDATA"].isNullOrBlank()) throw IOException("MISSING_SESSDATA")
                    biliAccountFromCookie(cleaned)
                }
                MusicProviderId.QQ -> {
                    val map = qqSessionCookies(cleaned)
                    if (qqUin(map).isEmpty() || !qqHasKey(map)) throw IOException("MISSING_QQ_CREDENTIALS")
                    qqAccountFromCookie(map.entries.joinToString("; ") { "${it.key}=${it.value}" })
                }
                MusicProviderId.KUGOU -> {
                    val map = ProviderAccounts.parseCookieMap(cleaned)
                    val uid = (map["userid"] ?: cleaned.substringBefore(':').takeIf { ':' in cleaned }).orEmpty().trim()
                    val token = (map["token"] ?: cleaned.substringAfter(':', "").trim()).orEmpty()
                    if (uid.toLongOrNull() == null || token.isBlank()) throw IOException("MISSING_KUGOU_CREDENTIALS")
                    kugouAccount(uid, token)
                }
                MusicProviderId.BODIAN -> {
                    val map = ProviderAccounts.parseCookieMap(cleaned)
                    val uid = (map["uid"] ?: cleaned.substringBefore(':').takeIf { ':' in cleaned }).orEmpty().trim()
                    val token = (map["token"] ?: cleaned.substringAfter(':', "").trim()).orEmpty()
                    if (uid.isBlank() || token.isBlank()) throw IOException("MISSING_BODIAN_CREDENTIALS")
                    ProviderAccount(
                        userId = uid,
                        nickname = "波点用户 $uid",
                        cookie = "uid=$uid; token=$token",
                        token = token,
                    )
                }
                MusicProviderId.KUWO -> {
                    val map = ProviderAccounts.parseCookieMap(cleaned)
                    val uid = (map["uid"] ?: map["kd_userId"]).orEmpty()
                    val sid = map["sid"].orEmpty()
                    if (uid.isBlank() || sid.isBlank()) throw IOException("MISSING_KUWO_CREDENTIALS")
                    ProviderAccount(userId = uid, nickname = "酷我用户 $uid", cookie = "uid=$uid; sid=$sid")
                }
                MusicProviderId.NETEASE -> throw IOException("UNSUPPORTED_PROVIDER")
            }
        }

    fun accountFromCookieHeader(provider: MusicProviderId, cookie: String): ProviderAccount? {
        val map = ProviderAccounts.parseCookieMap(cookie)
        return when (provider) {
            MusicProviderId.BILIBILI -> {
                if (map["SESSDATA"].isNullOrBlank()) return null
                ProviderAccount(nickname = "", cookie = cookie)
            }
            MusicProviderId.QQ -> {
                val clean = qqSessionCookies(cookie)
                val uin = qqUin(clean)
                if (uin.isEmpty() || !qqHasKey(clean)) return null
                ProviderAccount(userId = uin, nickname = "QQ用户 $uin", cookie = cookie)
            }
            else -> null
        }
    }

    fun qqSessionCookies(cookie: String): Map<String, String> {
        val keys = setOf(
            "uin", "p_uin", "qqmusic_uin", "qqmusic_key", "qm_keyst", "skey", "p_skey", "p_lskey", "lskey",
            "wxuin", "wxopenid", "euin", "musickey", "login_type", "tmeLoginType", "pgv_pvid", "qqmusic_guid",
        )
        return ProviderAccounts.parseCookieMap(cookie).filterKeys { it in keys }
    }

    fun qqUin(map: Map<String, String>): String {
        val wechat = map["login_type"] == "2" || !map["wxopenid"].isNullOrBlank()
        val keys = if (wechat) listOf("wxuin", "uin", "p_uin", "qqmusic_uin")
        else listOf("uin", "p_uin", "qqmusic_uin", "wxuin")
        return keys.firstNotNullOfOrNull { normalizeUin(map[it].orEmpty()) }.orEmpty()
    }

    private fun normalizeUin(value: String): String? =
        value.trim().trim('o').ifBlank { null }?.takeIf { it.all { ch -> ch in '0'..'9' } }?.trimStart('0')

    private fun qqHasKey(map: Map<String, String>): Boolean =
        !map["qqmusic_key"].isNullOrBlank() || !map["qm_keyst"].isNullOrBlank()

    private fun qqGtk(cookie: String, modern: Boolean = false): Long {
        val map = ProviderAccounts.parseCookieMap(cookie)
        val keys = if (modern) listOf("qqmusic_key", "qm_keyst", "p_skey", "skey")
        else listOf("skey", "qqmusic_key", "qm_keyst")
        val key = keys.firstNotNullOfOrNull { map[it]?.takeIf { v -> v.isNotBlank() } }.orEmpty()
        var hash = 5381L
        for (ch in key) hash += (hash shl 5) + ch.code
        return hash and 0x7fffffffL
    }

    // ------------------------------------------------------------------
    // Bilibili (AliveSmusic BilibiliApi)
    // ------------------------------------------------------------------

    private const val BILI_PASSPORT = "https://passport.bilibili.com"
    private const val BILI_API = "https://api.bilibili.com"

    private fun biliStartQr(): ProviderQrSession {
        val json = ProviderHttp.getJson(
            "$BILI_PASSPORT/x/passport-login/web/qrcode/generate",
            headers = mapOf("User-Agent" to ProviderHttp.USER_AGENT, "Referer" to "$BILI_PASSPORT/login"),
        )
        val data = json.optJSONObject("data") ?: throw IOException("BILI_QR_EMPTY")
        val url = data.optString("url")
        val key = data.optString("qrcode_key")
        if (url.isBlank() || key.isBlank()) throw IOException("BILI_QR_EMPTY")
        return ProviderQrSession(token = key, content = url)
    }

    private fun biliPollQr(key: String): ProviderQrPoll {
        val response = ProviderHttp.getRaw(
            "$BILI_PASSPORT/x/passport-login/web/qrcode/poll?qrcode_key=${ProviderHttp.encode(key)}",
            headers = mapOf(
                "User-Agent" to "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36",
            ),
        )
        if (response.code !in 200..299) throw IOException("HTTP_${response.code}")
        val data = ProviderHttp.parseJson(response.bodyText()).optJSONObject("data") ?: JSONObject()
        return when (data.optInt("code", -1)) {
            86101 -> ProviderQrPoll(ProviderQrStatus.Waiting)
            86090 -> ProviderQrPoll(ProviderQrStatus.Scanned)
            86038 -> ProviderQrPoll(ProviderQrStatus.Expired)
            0 -> {
                val cookies = LinkedHashMap<String, String>()
                response.setCookies.forEach { raw ->
                    val pair = raw.substringBefore(';').trim()
                    val name = pair.substringBefore('=', "")
                    val value = pair.substringAfter('=', "")
                    if (name.isNotBlank() && value.isNotBlank()) cookies[name] = value
                }
                data.optString("url").substringAfter('?', "").split('&').forEach { part ->
                    val name = part.substringBefore('=', "")
                    val value = part.substringAfter('=', "")
                    if (name.isNotBlank() && value.isNotBlank() && name !in cookies) cookies[name] = value
                }
                val cookie = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                if (cookie.isBlank()) throw IOException("BILI_NO_COOKIE")
                val account = biliAccountFromCookie(cookie)
                ProviderQrPoll(ProviderQrStatus.Confirmed, account)
            }
            else -> ProviderQrPoll(ProviderQrStatus.Waiting)
        }
    }

    private fun biliAccountFromCookie(cookie: String): ProviderAccount {
        val json = ProviderHttp.getJson(
            "$BILI_API/x/web-interface/nav",
            headers = mapOf(
                "User-Agent" to ProviderHttp.USER_AGENT,
                "Referer" to "https://www.bilibili.com/",
                "Cookie" to cookie,
            ),
        )
        val data = json.optJSONObject("data") ?: JSONObject()
        val mid = data.optLong("mid", 0L)
        if (mid <= 0L && !data.optBoolean("isLogin", false)) throw IOException("BILI_COOKIE_INVALID")
        return ProviderAccount(
            userId = if (mid > 0L) mid.toString() else "",
            nickname = data.optString("uname").ifBlank { "Bilibili 用户" },
            cookie = cookie,
            avatarUrl = data.optString("face").takeIf { it.startsWith("http") },
        )
    }

    // ------------------------------------------------------------------
    // KuGou pure-HTTP QR (AuraPlayer KugouDirectApi / KugouAccountApi)
    // ------------------------------------------------------------------

    private const val KG_APP_ID_WEB = "1001"
    private const val KG_WEB_SALT = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"
    private const val KG_APP_SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
    private const val KG_PROFILE_PUB = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB"

    private fun kugouMid(): String {
        // Stable per-device mid persisted in its own preference.
        val prefs = com.milu.music.providers.account.ProviderAccounts.prefsForDevices()
        val saved = prefs.getString("kugou.device_mid", null)
        if (saved != null && saved.length == 32) return saved
        val created = md5Hex(UUID.randomUUID().toString().replace("-", ""))
        prefs.edit().putString("kugou.device_mid", created).apply()
        return created
    }

    private fun kugouSignedUrl(
        base: String,
        path: String,
        query: Map<String, String>,
        body: String = "",
        web: Boolean = true,
        mid: String = kugouMid(),
        clienttime: String = (System.currentTimeMillis() / 1000L).toString(),
    ): String {
        val params = sortedMapOf(
            "appid" to (if (web) KG_APP_ID_WEB else "3116"),
            "clientver" to "11440",
            "clienttime" to clienttime,
            "mid" to mid,
            "dfid" to "-",
            "uuid" to "-",
        )
        params.putAll(query)
        val salt = if (web) KG_WEB_SALT else KG_APP_SALT
        val signature = md5Hex(salt + params.entries.joinToString("") { "${it.key}=${it.value}" } + body + salt)
        params["signature"] = signature
        return ProviderHttp.buildUrl(base + path, params)
    }

    private fun kugouLoginGet(path: String, query: Map<String, String>): JSONObject {
        val url = kugouSignedUrl("https://login-user.kugou.com", path, query)
        val text = ProviderHttp.getText(
            url,
            headers = mapOf("User-Agent" to ProviderHttp.USER_AGENT, "mid" to kugouMid(), "kg-rc" to "1"),
        )
        return ProviderHttp.parseJson(text)
    }

    private fun kugouStartQr(): ProviderQrSession {
        val keyJson = kugouLoginGet(
            "/v2/qrcode",
            mapOf(
                "appid" to KG_APP_ID_WEB,
                "type" to "1",
                "plat" to "4",
                "srcappid" to "2919",
                "qrcode_txt" to "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=3116&",
            ),
        )
        val data = keyJson.optJSONObject("data") ?: keyJson
        val key = data.optString("qrcode").ifBlank { data.optString("key") }
        if (key.isBlank()) throw IOException("KUGOU_QR_EMPTY")
        val qrUrl = "https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=$key"
        return ProviderQrSession(
            token = key,
            content = qrUrl,
            imageBase64 = data.optString("qrcode_img").ifBlank { null },
        )
    }

    private fun kugouPollQr(key: String): ProviderQrPoll {
        val json = kugouLoginGet(
            "/v2/get_userinfo_qrcode",
            mapOf("plat" to "4", "srcappid" to "2919", "qrcode" to key),
        )
        val data = json.optJSONObject("data") ?: JSONObject()
        return when (val status = data.optInt("status", -1)) {
            0, 1 -> ProviderQrPoll(ProviderQrStatus.Waiting)
            2 -> ProviderQrPoll(ProviderQrStatus.Scanned)
            3 -> ProviderQrPoll(ProviderQrStatus.Expired)
            4 -> {
                val uid = data.optLong("userid").takeIf { it > 0L }?.toString()
                    ?: throw IOException("KUGOU_NO_USER")
                val token = data.optString("token").ifBlank { throw IOException("KUGOU_NO_TOKEN") }
                ProviderQrPoll(ProviderQrStatus.Confirmed, kugouAccount(uid, token))
            }
            else -> ProviderQrPoll(ProviderQrStatus.Waiting)
        }
    }

    private fun kugouAccount(uid: String, token: String): ProviderAccount {
        val nickname = runCatching { kugouNickname(uid, token) }.getOrNull()
        return ProviderAccount(
            userId = uid,
            nickname = nickname?.takeIf { it.isNotBlank() } ?: "酷狗用户 $uid",
            cookie = "userid=$uid; token=$token",
            token = token,
        )
    }

    private fun kugouNickname(uid: String, token: String): String? {
        val time = (System.currentTimeMillis() / 1000L).toString()
        val timeSec = time.toLong()
        val proof = JSONObject().put("token", token).put("clienttime", timeSec).toString().toByteArray(Charsets.UTF_8)
        val key = KeyFactory.getInstance("RSA").generatePublic(
            X509EncodedKeySpec(Base64.decode(KG_PROFILE_PUB, Base64.DEFAULT)),
        )
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.doFinal(proof.copyOf(128)).joinToString("") { "%02X".format(it.toInt() and 255) }
        val body = JSONObject().put("visit_time", timeSec).put("usertype", 1).put("p", encrypted)
            .put("userid", uid.toLongOrNull() ?: 0L).toString()
        val mid = kugouMid()
        val url = kugouSignedUrl(
            "https://gateway.kugou.com",
            "/v3/get_my_info",
            mapOf("plat" to "1", "userid" to uid, "token" to token),
            body,
            web = false,
            mid = mid,
            clienttime = time,
        )
        val text = ProviderHttp.postText(
            url, body,
            mapOf(
                "Accept" to "application/json",
                "User-Agent" to "AuraPlayer/1.0",
                "mid" to mid, "clienttime" to time, "dfid" to "-", "kg-rc" to "1", "kg-thash" to "5d816a0",
                "kg-rec" to "1",
                "x-router" to "usercenter.kugou.com",
                "Cookie" to "userid=$uid; token=$token",
            ),
        )
        val data = ProviderHttp.parseJson(text).optJSONObject("data") ?: return null
        return data.optString("nickname").ifBlank { data.optString("username") }
    }

    /** Queries concept membership status for a signed-in Kugou Concept session. */
    internal fun kugouMembershipIsVip(): Boolean {
        val account = com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.KUGOU) ?: return false
        val uid = account.userId
        val token = account.token.ifBlank { return false }
        val mid = kugouMid()
        val url = kugouSignedUrl(
            "https://kugouvip.kugou.com",
            "/v1/get_union_vip",
            mapOf("busi_type" to "concept", "userid" to uid, "token" to token),
            body = "",
            web = false,
            mid = mid,
        )
        return runCatching {
            val json = ProviderHttp.parseJson(
                ProviderHttp.getText(
                    url,
                    mapOf(
                        "Accept" to "application/json",
                        "User-Agent" to "AuraPlayer/1.0",
                        "mid" to mid,
                        "kg-rc" to "1",
                        "kg-thash" to "5d816a0",
                        "kg-rec" to "1",
                        "Cookie" to "userid=$uid; token=$token",
                    ),
                ),
            )
            val data = json.optJSONObject("data") ?: return@runCatching false
            if (data.optInt("is_vip", 0) == 1) return@runCatching true
            val busi = data.optJSONArray("busi_vip")
            if (busi != null) {
                for (i in 0 until busi.length()) {
                    if (busi.optJSONObject(i)?.optInt("is_vip", 0) == 1) return@runCatching true
                }
            }
            false
        }.getOrDefault(false)
    }

    /** Re-fetches Kugou nickname for sessions that only stored the placeholder nickname. */
    suspend fun refreshKugouNicknameIfPlaceholder(): ProviderAccount? = withContext(Dispatchers.IO) {
        val current = com.milu.music.providers.account.ProviderAccounts.account(MusicProviderId.KUGOU) ?: return@withContext null
        val isPlaceholder = current.nickname.isBlank() || current.nickname.startsWith("酷狗用户 ")
        if (!isPlaceholder) return@withContext current
        val fresh = runCatching { kugouNickname(current.userId, current.token) }.getOrNull()?.takeIf { it.isNotBlank() }
        if (fresh != null && fresh != current.nickname) {
            val updated = current.copy(nickname = fresh)
            com.milu.music.providers.account.ProviderAccounts.save(MusicProviderId.KUGOU, updated)
            updated
        } else {
            current
        }
    }


    // ------------------------------------------------------------------
    // Bodian QR (AliveSmusic ExtraMusicApi)
    // ------------------------------------------------------------------

    private fun bodianHeaders(): Map<String, String> = mapOf(
        "User-Agent" to "Dart/3.3 (dart:io)",
        "plat" to "win", "channel" to "W1", "ver" to "1.1.7", "svrver" to "13",
        "api-ver" to "application/json", "brand" to "Windows", "net" to "wifi",
        "devid" to bodianDeviceId(), "qimei36" to bodianDeviceId(),
    )

    private fun bodianDeviceId(): String {
        val prefs = com.milu.music.providers.account.ProviderAccounts.prefsForDevices()
        prefs.getString("bodian.devid", null)?.takeIf { it.length == 32 }?.let { return it }
        val created = UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString("bodian.devid", created).apply()
        return created
    }

    private fun bodianGetRaw(path: String, query: Map<String, String> = emptyMap()): JSONObject {
        val text = ProviderHttp.getText(
            ProviderHttp.buildUrl("https://bd-api.kuwo.cn/api/$path", query),
            bodianHeaders(),
        )
        return ProviderHttp.parseJson(text)
    }

    private fun bodianStartQr(): ProviderQrSession {
        val json = bodianGetRaw("ucenter/login/qrCode")
        val id = json.optJSONObject("data")?.optString("qrCode").orEmpty()
        if (id.isBlank()) throw IOException("BODIAN_QR_EMPTY")
        return ProviderQrSession(
            token = id,
            content = "https://bodian-oia.kuwo.cn/bodian/download.html?pageName=login_pc&pt=3&id=$id",
        )
    }

    private fun bodianPollQr(id: String): ProviderQrPoll {
        val statusJson = bodianGetRaw("ucenter/login/qrCodeStatus", mapOf("qrCode" to id))
        val code = statusJson.optInt("code", 200)
        if (code == 11027) return ProviderQrPoll(ProviderQrStatus.Scanned)
        if (code == 11028 || code == 11029) return ProviderQrPoll(ProviderQrStatus.Expired)
        val status = statusJson.optJSONObject("data")?.optInt("status", -1) ?: -1
        return when (status) {
            1 -> ProviderQrPoll(ProviderQrStatus.Waiting)
            2 -> ProviderQrPoll(ProviderQrStatus.Expired)
            3 -> {
                val login = ProviderHttp.postJson(
                    "https://bd-api.kuwo.cn/api/ucenter/users/login",
                    JSONObject().put("authType", 10).put("qrCode", id),
                    bodianHeaders() + ("Content-Type" to "application/json; charset=utf-8"),
                )
                val data = login.optJSONObject("data") ?: JSONObject()
                val token = data.optString("token")
                val uid = data.optString("id")
                if (token.isBlank() || uid.isBlank()) throw IOException("BODIAN_NO_TOKEN")
                val info = data.optJSONObject("userInfo") ?: JSONObject()
                val nickname = listOf("nickname", "nickName", "name", "userName")
                    .firstNotNullOfOrNull { info.optString(it).takeIf { v -> v.isNotBlank() && v != "null" } }
                ProviderQrPoll(
                    ProviderQrStatus.Confirmed,
                    ProviderAccount(
                        userId = uid,
                        nickname = nickname ?: "波点用户",
                        cookie = "uid=$uid; token=$token",
                        token = token,
                    ),
                )
            }
            else -> ProviderQrPoll(ProviderQrStatus.Waiting)
        }
    }

    // ------------------------------------------------------------------
    // Kuwo QR (AliveSmusic ExtraMusicApi)
    // ------------------------------------------------------------------

    private fun kuwoDevId(): String {
        val prefs = com.milu.music.providers.account.ProviderAccounts.prefsForDevices()
        prefs.getString("kuwo.devid", null)?.takeIf { it.length == 16 }?.let { return it }
        val created = UUID.randomUUID().toString().replace("-", "").take(16)
        prefs.edit().putString("kuwo.devid", created).apply()
        return created
    }

    private fun kuwoStartQr(): ProviderQrSession {
        val devId = kuwoDevId()
        val tokenJson = ProviderHttp.parseJson(
            ProviderHttp.getText(
                "https://i.kuwo.cn/qrlogin/token?devId=$devId&devName=PC&src=mbox&from=pc&devType=pc&version=1.0.0",
                headers = mapOf("User-Agent" to "Mozilla/5.0"),
            ),
        )
        val token = tokenJson.optString("token")
        if (tokenJson.optInt("ret", -1) != 0 || token.isBlank()) throw IOException("KUWO_QR_EMPTY")
        kuwoDevIds[token] = devId
        val image = ProviderHttp.getRaw(
            "https://i.kuwo.cn/qrlogin/qrcode/unionPC/$token",
            headers = mapOf("User-Agent" to "Mozilla/5.0"),
        ).body
        if (image.isEmpty() || image.size > 2_000_000) throw IOException("KUWO_QR_SIZE")
        return ProviderQrSession(
            token = token,
            content = "",
            imageBase64 = java.util.Base64.getEncoder().encodeToString(image),
        )
    }

    private fun kuwoPollQr(token: String): ProviderQrPoll {
        val raw = ProviderHttp.getText(
            "https://i.kuwo.cn/qrlogin/check/$token",
            headers = mapOf("User-Agent" to "Mozilla/5.0"),
        )
        val json = ProviderHttp.parseJson(raw)
        val payload = json.optJSONObject("data") ?: json
        fun JSONObject.strAny(vararg keys: String) = keys.firstNotNullOfOrNull { optString(it).takeIf { s -> s.isNotBlank() && s != "0" } }.orEmpty()
        val uid = payload.strAny("uid", "userid").ifBlank { json.strAny("uid", "userid") }
        val sid = payload.strAny("sid").ifBlank { json.strAny("sid") }
        if (uid.isNotBlank() && sid.isNotBlank()) {
            val info = json.optJSONObject("userInfo") ?: payload.optJSONObject("userInfo")
                ?: json.optJSONObject("userinfo") ?: payload.optJSONObject("userinfo") ?: JSONObject()
            val nickname = info.optString("nickName").ifBlank {
                info.optString("nickname").ifBlank { json.optString("nickname") }
            }.ifBlank { "酷我用户" }
            kuwoDevIds.remove(token)
            return ProviderQrPoll(
                ProviderQrStatus.Confirmed,
                ProviderAccount(userId = uid, nickname = nickname, cookie = "uid=$uid; sid=$sid"),
            )
        }
        return when (json.optInt("ret", Int.MIN_VALUE)) {
            1001 -> ProviderQrPoll(ProviderQrStatus.Waiting)
            1002 -> ProviderQrPoll(ProviderQrStatus.Scanned)
            1003, 1004, -1 -> ProviderQrPoll(ProviderQrStatus.Expired)
            else -> ProviderQrPoll(ProviderQrStatus.Waiting)
        }
    }

    // ------------------------------------------------------------------
    // QQ cookie profile lookup via musicu BaseUserInfoServer
    // ------------------------------------------------------------------

    fun accountFromQqCookie(rawCookie: String): ProviderAccount = qqAccountFromCookie(ProviderAccounts.cleanCookieInput(rawCookie))

    private fun qqAccountFromCookie(cookie: String): ProviderAccount {
        val session = qqSessionCookies(cookie)
        val uin = qqUin(session)
        if (uin.isBlank() || !qqHasKey(session)) throw IOException("MISSING_QQ_CREDENTIALS")
        val cleanCookie = session.entries.joinToString("; ") { "${it.key}=${it.value}" }
        val payload = JSONObject()
            .put("comm", JSONObject().put("ct", 24).put("cv", 0).put("uin", uin).put("g_tk", qqGtk(cleanCookie)))
            .put(
                "req",
                JSONObject()
                    .put("module", "userInfo.BaseUserInfoServer")
                    .put("method", "get_user_baseinfo_v2")
                    .put("param", JSONObject().put("vec_uin", org.json.JSONArray().put(uin))),
            )
        val json = runCatching {
            ProviderHttp.postJson(
                "https://u.y.qq.com/cgi-bin/musicu.fcg",
                payload,
                mapOf(
                    "User-Agent" to ProviderHttp.USER_AGENT,
                    "Referer" to "https://y.qq.com/",
                    "Origin" to "https://y.qq.com",
                    "Cookie" to cleanCookie,
                ),
            )
        }.getOrNull()
        val info = json?.optJSONObject("req")?.optJSONObject("data")?.optJSONObject("map_userinfo")
            ?.optJSONObject(uin)
        return ProviderAccount(
            userId = uin,
            nickname = info?.optString("nick")?.takeIf { it.isNotBlank() } ?: "QQ用户 $uin",
            cookie = cleanCookie,
            avatarUrl = info?.optString("headurl")?.replace("http://", "https://")?.takeIf { it.isNotBlank() },
        )
    }

    private fun md5Hex(value: String): String = MessageDigest.getInstance("MD5")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
