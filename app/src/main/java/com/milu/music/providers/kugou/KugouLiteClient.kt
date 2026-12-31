// SPDX-License-Identifier: AGPL-3.0-or-later
/*
 * Kugou Concept (酷狗概念版 / KuGou Lite, appid 3116) protocol client.
 * Derived from upstream MeloX KugouLiteApiClient.kt / KugouRequestClient.kt (GPL-3.0/AGPL-3.0,
 * compatible with this repository's AGPL-3.0 license) and MakcRe/KuGouMusicApi (MIT).
 * Uses only Kugou's official Concept endpoints with the user's own session; no DRM or
 * membership circumvention, and paid/trial preview clips are never returned as full tracks.
 */
package com.milu.music.providers.kugou

import android.util.Base64
import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.ProviderPage
import com.milu.music.providers.account.ProviderAccount
import com.milu.music.providers.account.ProviderAccounts
import com.milu.music.providers.playback.ProviderHttp
import com.milu.music.providers.playback.ProviderMediaRef
import com.milu.music.providers.playback.normalizeProviderImageUrl
import com.milu.music.providers.playback.providerTrack
import java.io.IOException
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

internal class KugouLiteClient {

    data class VipInfo(val isVip: Boolean, val superVip: Boolean, val expiresEpochSec: Long)

    private data class DeviceIdentity(
        val guid: String,
        val mid: String,
        val dev: String,
        val mac: String,
        val webGl: String,
    )

    private data class SongMeta(
        val hash: String,
        val albumId: String,
        val audioId: String,
        val durationMs: Long,
    )

    private class SongAuth(val auth: String, val openTime: Long)

    private val prefs by lazy { ProviderAccounts.prefsForDevices() }
    private val vipLock = Any()
    private val authLock = Any()
    @Volatile private var vipCache: Pair<VipInfo, Long>? = null
    @Volatile private var userAuthCache: String = ""
    @Volatile private var userAuthToken: String = ""
    private val songMeta = ConcurrentHashMap<String, SongMeta>()

    fun identityMid(): String = identity().mid
    fun identityGuid(): String = identity().guid
    fun identityDev(): String = identity().dev

    fun invalidateSessionCaches() {
        vipCache = null
        userAuthCache = ""
        userAuthToken = ""
    }

    private fun identity(): DeviceIdentity {
        val savedGuid = prefs.getString("kugou.lite.guid", null)?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString().also {
                prefs.edit().putString("kugou.lite.guid", it).apply()
            }
        val savedMid = prefs.getString("kugou.lite.mid", null)?.takeIf { it.isNotBlank() }
            ?: BigInteger(ProviderHttp.md5Hex(savedGuid), 16).toString(10).also {
                prefs.edit().putString("kugou.lite.mid", it).apply()
            }
        val savedDev = prefs.getString("kugou.lite.dev", null)?.takeIf { it.isNotBlank() }
            ?: randomUppercase(10).also {
                prefs.edit().putString("kugou.lite.dev", it).apply()
            }
        val savedMac = prefs.getString("kugou.lite.mac", null) ?: "02:00:00:00:00:00"
        val savedWebGl = prefs.getString("kugou.lite.webgl", null) ?: "0"
        return DeviceIdentity(savedGuid, savedMid, savedDev, savedMac, savedWebGl)
    }

    private fun randomUppercase(length: Int): String {
        val alphabet = "1234567890ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val random = SecureRandom()
        return buildString(length) { repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) } }
    }

    private fun session(): ProviderAccount? = ProviderAccounts.account(MusicProviderId.KUGOU)

    private fun isLoggedIn(account: ProviderAccount?): Boolean =
        account != null && (account.userId.toLongOrNull() ?: 0L) > 0L && account.token.isNotBlank()

    private fun accountExtra(account: ProviderAccount?): Map<String, String> {
        if (account == null || account.extra.isBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(account.extra)
            obj.keys().asSequence().associateWith { obj.optString(it) }
        }.getOrDefault(emptyMap())
    }

    private fun currentDfid(): String =
        prefs.getString("kugou.lite.dfid", null).orEmpty().ifBlank { "-" }

    private fun saveDfid(dfid: String) {
        prefs.edit().putString("kugou.lite.dfid", dfid).apply()
    }

    private fun cookieHeader(account: ProviderAccount?): String {
        val dev = identity()
        val parts = linkedMapOf(
            "KUGOU_API_MID" to dev.mid,
            "KUGOU_API_GUID" to dev.guid,
            "KUGOU_API_DEV" to dev.dev,
            "KUGOU_API_MAC" to dev.mac,
            "KUGOU_API_WEBGL" to dev.webGl,
        )
        val dfid = currentDfid()
        if (dfid.isNotBlank() && dfid != "-") parts["dfid"] = dfid
        if (account != null) {
            if (account.token.isNotBlank()) parts["token"] = account.token
            if (account.userId.isNotBlank()) parts["userid"] = account.userId
            val extra = accountExtra(account)
            extra["vip_token"]?.takeIf { it.isNotBlank() }?.let { parts["vip_token"] = it }
            parts["vip_type"] = extra["vip_type"]?.takeIf { it.isNotBlank() } ?: "0"
            if (userAuthCache.isNotBlank()) parts["auth"] = userAuthCache
        }
        return parts.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun liteSignature(params: Map<String, String>, body: String = ""): String {
        val sorted = params.keys.sorted().joinToString("") { "$it=${params[it].orEmpty()}" }
        return ProviderHttp.md5Hex("$ANDROID_SALT$sorted$body$ANDROID_SALT")
    }

    private fun webSignature(params: Map<String, String>): String {
        val sorted = params.keys.sorted().joinToString("") { "$it=${params[it].orEmpty()}" }
        return ProviderHttp.md5Hex("$WEB_SALT$sorted$WEB_SALT")
    }

    private fun signKey(hash: String, userId: String): String {
        val uid = userId.ifBlank { "0" }
        return ProviderHttp.md5Hex(hash + KEY_SALT + APP_ID + identity().mid + uid)
    }

    private class HttpResult(val code: Int, val bytes: ByteArray) {
        fun text(): String = String(bytes, Charsets.UTF_8)
    }

    private fun http(
        base: String,
        path: String,
        params: Map<String, String> = emptyMap(),
        body: String? = null,
        method: String = "GET",
        router: String? = null,
        includeCookie: Boolean = true,
        includeSession: Boolean = true,
        webSign: Boolean = false,
        overrideDfid: String? = null,
        contentType: String = "application/json; charset=utf-8",
    ): HttpResult {
        val account = if (includeSession) session() else null
        val clientTime = (System.currentTimeMillis() / 1000L).toString()
        val dev = identity()
        val dfid = overrideDfid ?: currentDfid()
        val p = linkedMapOf<String, String>()
        p["dfid"] = dfid
        p["mid"] = dev.mid
        p["uuid"] = "-"
        p["appid"] = if (webSign) LOGIN_QR_APP_ID else APP_ID
        p["clientver"] = if (webSign) "201" else CLIENT_VER
        p["clienttime"] = clientTime
        if (account != null) {
            if (account.token.isNotBlank()) p["token"] = account.token
            if (account.userId.isNotBlank()) p["userid"] = account.userId
        }
        p.putAll(params)
        p["signature"] = if (webSign) webSignature(p) else liteSignature(p, body.orEmpty())
        val url = ProviderHttp.buildUrl(base + path, p)
        val headers = mutableMapOf(
            "User-Agent" to if (webSign) WEB_UA else USER_AGENT,
            "Accept" to "application/json, text/plain, */*",
            "dfid" to dfid,
            "mid" to dev.mid,
            "clienttime" to clientTime,
        )
        if (!webSign) {
            headers["kg-rc"] = "1"
            headers["kg-thash"] = "5d816a0"
            headers["kg-rec"] = "1"
            headers["kg-rf"] = "B9EDA08A64250DEFFBCADDEE00F8F25F"
        }
        if (router != null) headers["x-router"] = router
        if (includeCookie) headers["Cookie"] = cookieHeader(account)

        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.requestMethod = method
            conn.instanceFollowRedirects = true
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            if (method == "POST") {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", contentType)
                val bytes = body.orEmpty().toByteArray(Charsets.UTF_8)
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 4 * 1024 * 1024) break
                }
                out.toByteArray()
            } ?: ByteArray(0)
            return HttpResult(code, bytes)
        } finally {
            conn.disconnect()
        }
    }

    private fun checkJsonErrors(json: JSONObject) {
        val status = json.optInt("status", 1)
        val err = json.optInt("error_code", 0)
        if (status == 0 || err != 0) {
            val msg = json.optString("error_msg").ifBlank { json.optString("error") }.lowercase()
            if (status == 401 || err == 35005 || "token" in msg || "登录" in msg) {
                throw IOException("KUGOU_TOKEN_EXPIRED")
            }
            throw IOException(if ("验证" in msg) "KUGOU_VERIFY_REQUIRED" else "KUGOU_API_ERROR")
        }
    }

    private fun getJson(
        base: String = GATEWAY,
        path: String,
        params: Map<String, String> = emptyMap(),
        router: String? = null,
        allowStatusError: Boolean = false,
        webSign: Boolean = false,
    ): JSONObject {
        val result = http(base, path, params = params, method = "GET", router = router, webSign = webSign)
        if (result.code !in 200..299) throw IOException("HTTP_${result.code}")
        val json = ProviderHttp.parseJson(result.text())
        if (!allowStatusError) checkJsonErrors(json)
        return json
    }

    // ------------------------------------------------------------------
    // Login (Concept appid 3116 via web-signed QR endpoints)
    // ------------------------------------------------------------------

    fun startQr(): Pair<String, String> {
        val params = mapOf(
            "appid" to LOGIN_QR_APP_ID,
            "type" to "1",
            "plat" to "4",
            "srcappid" to SRC_APP_ID,
            "qrcode_txt" to "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=$APP_ID&",
        )
        val result = http(
            LOGIN_BASE, "/v2/qrcode", params = params, method = "GET",
            includeCookie = false, includeSession = false, webSign = true,
            overrideDfid = currentDfid().takeIf { it != "-" }.orEmpty(),
        )
        val json = ProviderHttp.parseJson(result.text())
        val data = json.optJSONObject("data") ?: json
        val key = data.optString("qrcode").ifBlank { data.optString("key") }
        if (key.isBlank()) throw IOException("KUGOU_QR_EMPTY")
        return key to "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=$APP_ID&qrcode=$key"
    }

    /** Returns (kugou qr status, confirmed account or null). */
    fun pollQr(key: String): Pair<Int, ProviderAccount?> {
        val result = http(
            LOGIN_BASE, "/v2/get_userinfo_qrcode",
            params = mapOf(
                "appid" to APP_ID,
                "plat" to "4",
                "srcappid" to SRC_APP_ID,
                "qrcode" to key,
                "dev" to identityDev(),
                "clientver" to CLIENT_VER,
            ),
            method = "GET", includeCookie = false, includeSession = false, webSign = true,
        )
        val json = ProviderHttp.parseJson(result.text())
        val data = json.optJSONObject("data") ?: json
        return when (val st = data.optInt("status", 1)) {
            3 -> throw IOException("LOGIN_EXPIRED")
            4 -> {
                val uid = data.optLong("userid", 0L).takeIf { it > 0L }?.toString()
                    ?: throw IOException("KUGOU_NO_USER")
                val token = data.optString("token").ifBlank { throw IOException("KUGOU_NO_TOKEN") }
                val extra = JSONObject()
                    .put("vip_token", data.optString("vip_token"))
                    .put("vip_type", data.optInt("vip_type", 0))
                    .toString()
                val account = ProviderAccount(
                    userId = uid,
                    nickname = "酷狗用户 $uid",
                    cookie = "userid=$uid; token=$token",
                    token = token,
                    extra = extra,
                )
                ProviderAccounts.save(MusicProviderId.KUGOU, account)
                invalidateSessionCaches()
                val nick = runCatching { fetchNickname(account) }.getOrNull()?.takeIf { it.isNotBlank() }
                val result = if (nick != null) {
                    val updated = account.copy(nickname = nick)
                    ProviderAccounts.save(MusicProviderId.KUGOU, updated)
                    updated
                } else {
                    account
                }
                4 to result
            }
            else -> st to null
        }
    }

    fun buildImportedAccount(uid: String, token: String): ProviderAccount {
        val extra = JSONObject().put("vip_type", 0).toString()
        val account = ProviderAccount(
            userId = uid,
            nickname = "酷狗用户 $uid",
            cookie = "userid=$uid; token=$token",
            token = token,
            extra = extra,
        )
        val nick = runCatching { fetchNickname(account) }.getOrNull().orEmpty()
        return if (nick.isNotBlank()) account.copy(nickname = nick) else account
    }

    private fun fetchNickname(account: ProviderAccount): String? {
        val timeSec = System.currentTimeMillis() / 1000L
        val proof = JSONObject().put("token", account.token).put("clienttime", timeSec)
            .toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            KeyFactory.getInstance("RSA").generatePublic(
                X509EncodedKeySpec(Base64.decode(PROFILE_PUB, Base64.NO_WRAP)),
            ),
        )
        val encrypted = cipher.doFinal(proof.copyOf(128))
            .joinToString("") { "%02X".format(it.toInt() and 255) }
        val body = JSONObject()
            .put("visit_time", timeSec)
            .put("usertype", 1)
            .put("p", encrypted)
            .put("userid", account.userId.toLongOrNull() ?: 0L)
            .toString()
        val clientTime = timeSec.toString()
        val dev = identity()
        val params = linkedMapOf(
            "dfid" to currentDfid(), "mid" to dev.mid, "uuid" to "-",
            "appid" to APP_ID, "clientver" to "11430", "clienttime" to clientTime,
            "token" to account.token, "userid" to account.userId, "plat" to "1",
        )
        params["signature"] = liteSignature(params, body)
        val url = ProviderHttp.buildUrl("$GATEWAY/v3/get_my_info", params)
        val text = ProviderHttp.postText(
            url, body,
            mapOf(
                "User-Agent" to USER_AGENT, "mid" to dev.mid, "clienttime" to clientTime,
                "dfid" to currentDfid(), "kg-rc" to "1", "kg-thash" to "5d816a0",
                "kg-rec" to "1", "kg-rf" to "B9EDA08A64250DEFFBCADDEE00F8F25F",
                "x-router" to "usercenter.kugou.com", "Cookie" to cookieHeader(account),
            ),
        )
        val result = HttpResult(200, text.toByteArray(Charsets.UTF_8))
        val json = ProviderHttp.parseJson(result.text())
        val data = json.optJSONObject("data") ?: return null
        return data.optString("nickname").ifBlank { data.optString("username") }.ifBlank { null }
    }

    fun refreshProfile(): ProviderAccount? {
        val account = session() ?: return null
        if (!isLoggedIn(account)) return null
        val nick = runCatching { fetchNickname(account) }.getOrNull().orEmpty()
        if (nick.isBlank() || nick == account.nickname) return account
        val updated = account.copy(nickname = nick)
        ProviderAccounts.save(MusicProviderId.KUGOU, updated)
        return updated
    }

    // ------------------------------------------------------------------
    // Device registration (AES-CBC body + RSA params, binary response)
    // ------------------------------------------------------------------

    @Synchronized
    fun ensureDfid(force: Boolean = false): String {
        val current = currentDfid()
        if (!force && current.isNotBlank() && current != "-") return current
        return registerDevice()
    }

    private fun registerDevice(): String {
        val account = session()
        val uid = account?.userId?.toLongOrNull() ?: 0L
        val token = account?.token.orEmpty()
        val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
        val rnd = SecureRandom()
        val nonce = buildString(6) { repeat(6) { append(alphabet[rnd.nextInt(alphabet.length)]) } }
        val digest = ProviderHttp.md5Hex(nonce)
        val keyBytes = digest.take(16).toByteArray(Charsets.UTF_8)
        val ivBytes = digest.drop(16).take(16).toByteArray(Charsets.UTF_8)
        val guid = identity().guid
        val deviceJson = JSONObject()
            .put("availableRamSize", 4_983_533_568L)
            .put("availableRomSize", 48_114_719L)
            .put("availableSDSize", 48_114_717L)
            .put("basebandVer", "")
            .put("batteryLevel", 100)
            .put("batteryStatus", 3)
            .put("brand", "Redmi")
            .put("buildSerial", "unknown")
            .put("device", "marble")
            .put("imei", guid)
            .put("imsi", "")
            .put("manufacturer", "Xiaomi")
            .put("uuid", guid)
            .put("accelerometer", false)
            .put("accelerometerValue", "")
            .put("gravity", false)
            .put("gravityValue", "")
            .put("gyroscope", false)
            .put("gyroscopeValue", "")
            .put("light", false)
            .put("lightValue", "")
            .put("magnetic", false)
            .put("magneticValue", "")
            .put("orientation", false)
            .put("orientationValue", "")
            .put("pressure", false)
            .put("pressureValue", "")
            .put("step_counter", false)
            .put("step_counterValue", "")
            .put("temperature", false)
            .put("temperatureValue", "")
        val plain = deviceJson.toString().toByteArray(Charsets.UTF_8)
        val encrypted = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(ivBytes))
            doFinal(plain)
        }
        val encoded = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        val rsaPayload = JSONObject()
            .put("aes", nonce)
            .put("uid", uid)
            .put("token", token)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
            init(
                Cipher.ENCRYPT_MODE,
                KeyFactory.getInstance("RSA").generatePublic(
                    X509EncodedKeySpec(Base64.decode(REGISTER_PUB, Base64.NO_WRAP)),
                ),
            )
            doFinal(rsaPayload)
        }
        val p = rsa.joinToString("") { "%02x".format(it) }
        val result = http(
            USERSERVICE_BASE, "/risk/v2/r_register_dev",
            params = mapOf("part" to "1", "platid" to "1", "p" to p, "dfid" to ""),
            body = encoded, method = "POST", includeCookie = false, includeSession = false,
            overrideDfid = "",
        )
        if (result.code !in 200..299) throw IOException("HTTP_${result.code}")
        val decrypted = runCatching {
            Cipher.getInstance("AES/CBC/PKCS5Padding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(ivBytes))
                doFinal(result.bytes)
            }
        }.getOrElse { throw IOException("KUGOU_REGISTER_DECRYPT_FAILED") }
        val json = runCatching { JSONObject(String(decrypted, Charsets.UTF_8)) }
            .getOrElse { throw IOException("KUGOU_REGISTER_PARSE_FAILED") }
        if (json.optInt("status", 0) != 1) {
            val msg = json.optString("error_msg").lowercase()
            throw IOException(if ("验证" in msg) "KUGOU_VERIFY_REQUIRED" else "KUGOU_REGISTER_FAILED")
        }
        val dfid = json.optJSONObject("data")?.optString("dfid").orEmpty()
        if (dfid.isBlank()) throw IOException("KUGOU_REGISTER_FAILED")
        saveDfid(dfid)
        return dfid
    }

    // ------------------------------------------------------------------
    // Lite search
    // ------------------------------------------------------------------

    fun search(query: String, offset: Int, limit: Int): ProviderPage<MusicTrack> {
        val q = query.trim()
        if (q.isEmpty()) return ProviderPage(emptyList())
        val size = limit.coerceIn(1, 50)
        val safeOffset = offset.coerceAtLeast(0)
        val page = safeOffset / size + 1
        runCatching { ensureDfid(false) }
        val params = mapOf(
            "keyword" to q,
            "page" to page.toString(),
            "pagesize" to size.toString(),
            "platform" to "AndroidFilter",
            "iscorrection" to "1",
            "privilegefilter" to "0",
            "area_code" to "1",
            "dopicfull" to "1",
            "clientver" to "201",
        )
        val json = getJson(path = "/v2/search/song", params = params, router = "complexsearch.kugou.com")
        val data = json.optJSONObject("data") ?: json
        val list = data.optJSONArray("lists") ?: data.optJSONArray("list")
            ?: data.optJSONArray("info") ?: JSONArray()
        val tracks = ArrayList<MusicTrack>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            parseLiteRow(item)?.let { tracks += it }
            val grp = item.optJSONArray("Grp") ?: item.optJSONArray("grp")
            if (grp != null) {
                for (g in 0 until grp.length()) {
                    grp.optJSONObject(g)?.let { sub ->
                        parseLiteRow(sub)?.let { t -> tracks += t }
                    }
                }
            }
        }
        val distinct = tracks.distinctBy { it.contentUri }
        val total = data.optLong("total", 0L)
        val hasMore = distinct.size >= size && (total <= 0L || safeOffset + size < total)
        return ProviderPage(distinct, if (hasMore) safeOffset + size else null)
    }

    private fun parseLiteRow(item: JSONObject): MusicTrack? {
        val audio = item.optJSONObject("audio_info")
        val rawHash = firstNonBlank(item, "FileHash", "Hash", "hash", "filehash")
            .ifBlank { audio?.optString("hash").orEmpty() }
            .lowercase(Locale.ROOT)
        if (rawHash.length !in 8..64 || !rawHash.all { it in '0'..'9' || it in 'a'..'f' }) return null
        val rawTitle = firstNonBlank(item, "SongName", "songname", "AudioName", "audio_name", "name")
        val singerRaw = firstNonBlank(item, "SingerName", "singername", "author_name")
        val (titleRaw, singer) = splitArtistTitle(rawTitle, singerRaw)
        val title = ProviderHttp.htmlDecode(titleRaw).ifBlank { return null }
        val artist = ProviderHttp.htmlDecode(singer)
        val album = ProviderHttp.htmlDecode(
            firstNonBlank(item, "AlbumName", "album_name").ifBlank {
                item.optJSONObject("album_info")?.optString("album_name").orEmpty()
            },
        )
        val albumId = firstNonBlank(item, "AlbumID", "album_id")
        val audioId = firstLong(item, "MixSongID", "album_audio_id", "mixsongid", "AlbumAudioID")
        val durRaw = firstLong(item, "Duration", "duration", "timelen")
        val durationMs = if (durRaw > 10_000L) durRaw else durRaw * 1000L
        val cover = firstNonBlank(item, "Image", "cover", "img").replace("{size}", "400")
            .let { normalizeProviderImageUrl(it) }
        rememberMeta(rawHash, albumId, audioId.toString(), durationMs)
        return providerTrack(
            contentUri = ProviderMediaRef.Kugou(
                KugouTrackId(rawHash, audioId.takeIf { it > 0L }?.toString()),
            ).uri,
            title = title,
            artist = artist.ifBlank { null },
            album = album.ifBlank { null },
            durationMs = durationMs,
            artworkUrl = cover,
        )
    }

    private fun rememberMeta(hash: String, albumId: String, audioId: String, durationMs: Long) {
        if (songMeta.size > 1024) songMeta.clear()
        val cleanAlbum = albumId.filter(Char::isDigit)
        val cleanAudio = audioId.filter(Char::isDigit)
        songMeta[hash] = SongMeta(hash, cleanAlbum, cleanAudio, durationMs)
    }

    fun recordMeta(hash: String, albumId: String, audioId: String, durationMs: Long) {
        rememberMeta(hash.lowercase(Locale.ROOT), albumId, audioId, durationMs)
    }

    // ------------------------------------------------------------------
    // Cloud playlists / favorites (appid 3116 signed gateway)
    // ------------------------------------------------------------------

    private fun cloudPost(
        path: String,
        body: JSONObject,
        router: String? = null,
        extraQuery: Map<String, String> = emptyMap(),
    ): JSONObject {
        val account = session() ?: throw IOException("KUGOU_LOGIN_REQUIRED")
        if (!isLoggedIn(account)) throw IOException("KUGOU_LOGIN_REQUIRED")
        runCatching { ensureDfid(false) }
        val result = http(
            base = GATEWAY,
            path = path,
            params = extraQuery,
            body = body.toString(),
            method = "POST",
            router = router,
        )
        if (result.code !in 200..299) throw IOException("HTTP_${result.code}")
        val json = ProviderHttp.parseJson(result.text())
        val status = json.optInt("status", 1)
        val err = json.optInt("error_code", 0)
        if (err != 0 || status == 0 || status == 401) {
            if (status == 401 || err == 35005) throw IOException("KUGOU_TOKEN_EXPIRED")
            throw IOException("KUGOU_CLOUD_FAILED")
        }
        return json
    }

    data class KugouCloudList(val listId: Long, val title: String, val isLikedList: Boolean)

    private data class CachedLists(val lists: List<KugouCloudList>, val expiresAtMs: Long)
    @Volatile private var cachedCloudLists: CachedLists? = null

    fun cloudLists(force: Boolean = false): List<KugouCloudList> {
        val now = System.currentTimeMillis()
        if (!force) cachedCloudLists?.takeIf { it.expiresAtMs > now }?.let { return it.lists }
        val account = session() ?: throw IOException("KUGOU_LOGIN_REQUIRED")
        val uid = account.userId.toLongOrNull() ?: throw IOException("KUGOU_LOGIN_REQUIRED")
        val body = JSONObject()
            .put("userid", uid)
            .put("token", account.token)
            .put("total_ver", 979)
            .put("type", 2)
            .put("page", 1)
            .put("pagesize", 100)
        val json = cloudPost("/v7/get_all_list", body, router = "cloudlist.service.kugou.com")
        val data = json.optJSONObject("data") ?: return emptyList()
        val rows = data.optJSONArray("info") ?: data.optJSONArray("list") ?: data.optJSONArray("lists") ?: return emptyList()
        val out = ArrayList<KugouCloudList>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (row.optInt("type", 0) != 0) continue
            val listId = row.optLong("listid", row.optLong("list_id", 0L))
            if (listId <= 0L) continue
            val name = row.optString("name").ifBlank { row.optString("specialname") }.ifBlank { row.optString("listname") }
            if (name.isBlank()) continue
            val liked = row.optInt("is_def", 0) == 2 || name == "我喜欢"
            out += KugouCloudList(listId, name, liked)
        }
        cachedCloudLists = CachedLists(out, now + 120_000L)
        return out
    }

    private fun likedListId(): Long {
        val list = cloudLists(force = false)
        return list.firstOrNull { it.isLikedList }?.listId
            ?: cloudLists(force = true).firstOrNull { it.isLikedList }?.listId
            ?: throw IOException("KUGOU_NO_LIKED_LIST")
    }

    private fun fileIdForHash(listId: Long, hash: String): Long {
        val account = session() ?: throw IOException("KUGOU_LOGIN_REQUIRED")
        val uid = account.userId.toLongOrNull() ?: return 0L
        for (page in 1..5) {
            val body = JSONObject()
                .put("listid", listId)
                .put("userid", uid)
                .put("token", account.token)
                .put("area_code", 1)
                .put("show_relate_goods", 0)
                .put("pagesize", 100)
                .put("allplatform", 1)
                .put("show_cover", 1)
                .put("type", 0)
                .put("page", page)
            val json = runCatching {
                cloudPost("/v4/get_list_all_file", body, router = "cloudlist.service.kugou.com")
            }.getOrNull() ?: return 0L
            val info = json.optJSONObject("data")?.optJSONArray("info") ?: return 0L
            for (i in 0 until info.length()) {
                val row = info.optJSONObject(i) ?: continue
                val rowHash = (row.optString("hash").ifBlank { row.optString("filehash") }).lowercase(Locale.ROOT)
                if (rowHash == hash.lowercase(Locale.ROOT)) {
                    return row.optLong("fileid", 0L)
                }
            }
            if (info.length() < 100) break
        }
        return 0L
    }

    fun isLiked(hash: String): Boolean {
        val listId = runCatching { likedListId() }.getOrNull() ?: return false
        val cachedHashes = cachedLikedHashes(listId)
        return hash.lowercase(Locale.ROOT) in cachedHashes
    }

    private fun cachedLikedHashes(listId: Long): Set<String> {
        val now = System.currentTimeMillis()
        likedHashesCache[listId]?.takeIf { now - it.second < 120_000L }?.let { return it.first }
        val account = session() ?: return emptySet()
        val uid = account.userId.toLongOrNull() ?: return emptySet()
        val hashes = HashSet<String>()
        for (page in 1..5) {
            val body = JSONObject()
                .put("listid", listId).put("userid", uid).put("token", account.token)
                .put("area_code", 1).put("pagesize", 100).put("allplatform", 1)
                .put("show_cover", 1).put("type", 0).put("page", page)
            val info = runCatching {
                cloudPost("/v4/get_list_all_file", body, router = "cloudlist.service.kugou.com")
                    .optJSONObject("data")?.optJSONArray("info")
            }.getOrNull() ?: break
            for (i in 0 until info.length()) {
                val row = info.optJSONObject(i) ?: continue
                val h = row.optString("hash").ifBlank { row.optString("filehash") }.lowercase(Locale.ROOT)
                if (h.isNotBlank()) hashes += h
            }
            if (info.length() < 100) break
        }
        likedHashesCache[listId] = hashes to now
        return hashes
    }

    private val likedHashesCache = ConcurrentHashMap<Long, Pair<Set<String>, Long>>()

    fun setLiked(hash: String, liked: Boolean) {
        addToList(likedListId(), hash, liked)
        likedHashesCache.clear()
    }

    fun addToList(listId: Long, hash: String, add: Boolean) {
        val account = session() ?: throw IOException("KUGOU_LOGIN_REQUIRED")
        val uid = account.userId.toLongOrNull() ?: throw IOException("KUGOU_LOGIN_REQUIRED")
        val lowerHash = hash.lowercase(Locale.ROOT)
        val extraQuery = mapOf(
            "last_time" to (System.currentTimeMillis() / 1000L).toString(),
            "last_area" to "gztx",
        )
        if (add) {
            val meta = songMeta[lowerHash]
            val body = JSONObject()
                .put("listid", listId)
                .put("userid", uid)
                .put("token", account.token)
                .put("list_ver", 0)
                .put("type", 0)
                .put("slow_upload", 1)
                .put("scene", "false;null")
                .put(
                    "data",
                    org.json.JSONArray().put(
                        JSONObject()
                            .put("number", 1)
                            .put("name", (com.milu.music.providers.playback.ProviderTrackRegistry.find("kugou://track/$lowerHash")?.title ?: "").ifBlank { lowerHash }.replace("|", " "))
                            .put("hash", lowerHash.uppercase(Locale.ROOT))
                            .put("size", 0)
                            .put("sort", 0)
                            .put("timelen", meta?.durationMs ?: 0L)
                            .put("bitrate", 0)
                            .put("album_id", meta?.albumId?.toLongOrNull() ?: 0L)
                            .put("mixsongid", meta?.audioId?.toLongOrNull() ?: 0L),
                    ),
                )
            cloudPost("/cloudlist.service/v6/add_song", body, extraQuery = extraQuery)
        } else {
            val fileId = fileIdForHash(listId, lowerHash)
            if (fileId <= 0L) return
            val body = JSONObject()
                .put("listid", listId)
                .put("userid", uid)
                .put("token", account.token)
                .put("list_ver", 0)
                .put("type", 0)
                .put("data", org.json.JSONArray().put(JSONObject().put("fileid", fileId)))
            cloudPost("/cloudlist.service/v4/delete_songs", body, extraQuery = extraQuery)
        }
        likedHashesCache.remove(listId)
    }

    // ------------------------------------------------------------------
    // Playback: Concept account Auth chain first, then public anonymous tracker
    // ------------------------------------------------------------------

    @Throws(IOException::class)
    fun resolveAudio(hashInput: String): String {
        val hash = hashInput.lowercase(Locale.ROOT)
        val account = session()
        if (isLoggedIn(account)) {
            try {
                resolveAccountStream(hash)?.let { return it }
            } catch (e: IOException) {
                if (e.message == "KUGOU_TOKEN_EXPIRED") throw e
            }
        }
        resolvePublicAnonymous(hash)?.let { return it }
        throw IOException("KUGOU_UNAVAILABLE")
    }

    private fun resolveAccountStream(hash: String): String? {
        val meta = songMeta[hash]
        val albumId = meta?.albumId?.takeIf { it.isNotBlank() } ?: "0"
        val audioId = meta?.audioId?.takeIf { it.isNotBlank() && it != "0" } ?: "0"
        val expectedMs = meta?.durationMs ?: 0L

        runCatching { ensureDfid(false) }

        val userAuth = runCatching { ensureUserAuth(force = false) }.getOrElse {
            runCatching { ensureDfid(force = true) }
            runCatching { ensureUserAuth(force = true) }.getOrNull()
        } ?: return null

        val songAuth = fetchSongAuth(hash, audioId, userAuth) ?: return null
        for (quality in listOf("flac", "320", "128")) {
            val parsed = runCatching {
                requestAuthorizedUrl(hash, albumId, audioId, quality, songAuth)
            }.getOrNull()
            if (parsed != null && isFullCandidate(parsed, expectedMs)) {
                return normalizeCdnUrl(parsed.first)
            }
        }
        // Verification / dfid refresh retry once when nothing resolved above.
        if (runCatching { ensureDfid(force = true) }.isSuccess &&
            runCatching { ensureUserAuth(force = true) }.isSuccess
        ) {
            val freshAuth = fetchSongAuth(hash, audioId, userAuthCache)
            if (freshAuth != null) {
                for (quality in listOf("flac", "320", "128")) {
                    val parsed = runCatching {
                        requestAuthorizedUrl(hash, albumId, audioId, quality, freshAuth)
                    }.getOrNull()
                    if (parsed != null && isFullCandidate(parsed, expectedMs)) {
                        return normalizeCdnUrl(parsed.first)
                    }
                }
            }
        }
        return null
    }

    private fun isFullCandidate(pair: Pair<String, JSONObject>, expectedMs: Long): Boolean {
        val url = pair.first
        val data = pair.second
        if (url.isBlank() || !url.startsWith("http")) return false
        if ("/p_0_" in url) return false
        val fullFlag = data.opt("is_full_audio")
        val explicitlyNotFull = when (fullFlag) {
            is Boolean -> !fullFlag
            is Number -> fullFlag.toInt() == 0
            is String -> fullFlag == "0"
            else -> false
        }
        if (explicitlyNotFull) return false
        if (isTrueFlag(data.opt("is_trial")) || isTrueFlag(data.opt("is_preview"))) return false
        if (isTrueFlag(data.opt("is_free_part"))) return false
        if (data.optString("fail_process").contains("buy", ignoreCase = true)) return false
        val timeSec = data.optLong("timeLength", data.optLong("timelength", 0L))
        if (expectedMs > 15_000L && timeSec > 0L && timeSec * 1000L < expectedMs * 0.8) return false
        return true
    }

    private fun isTrueFlag(v: Any?): Boolean = when (v) {
        is Boolean -> v
        is Number -> v.toInt() == 1
        is String -> v == "1" || v.equals("true", ignoreCase = true)
        else -> false
    }

    private fun ensureUserAuth(force: Boolean): String {
        synchronized(authLock) {
            val token = session()?.token.orEmpty()
            if (!force && userAuthCache.isNotBlank() && userAuthToken == token) return userAuthCache
            val json = getJson(
                path = "/v1/user_verify",
                params = mapOf("module_id" to "51"),
                router = "trackercdngz.kugou.com",
                allowStatusError = true,
            )
            val status = json.optInt("status", 1)
            val auth = json.optJSONObject("data")?.optString("auth").orEmpty()
            if (status != 1 || auth.isBlank()) {
                val msg = json.optString("error_msg").lowercase()
                if (status == 401 || "token" in msg || "登录" in msg) throw IOException("KUGOU_TOKEN_EXPIRED")
                throw IOException("KUGOU_AUTH_UNAVAILABLE")
            }
            userAuthCache = auth
            userAuthToken = token
            return auth
        }
    }

    private fun fetchSongAuth(hash: String, audioId: String, userAuth: String): SongAuth? {
        val json = getJson(
            path = "/v1/authorization",
            params = mapOf(
                "authorization" to userAuth,
                "module_id" to "51",
                "album_audio_id" to audioId,
                "clientver" to "11561",
                "hash" to hash,
            ),
            router = "trackercdngz.kugou.com",
            allowStatusError = true,
        )
        if (json.optInt("status", 1) != 1 && json.optJSONObject("data") == null) return null
        val data = json.optJSONObject("data") ?: json
        val songAuthVal = data.optString("auth")
            .ifBlank { data.optJSONObject("data")?.optString("auth").orEmpty() }
            .ifBlank { userAuth }
        val openTime = data.optLong("open_time", data.optLong("openTime", 0L))
        if (songAuthVal.isBlank()) return null
        return SongAuth(songAuthVal, openTime)
    }

    private fun requestAuthorizedUrl(
        hash: String,
        albumId: String,
        audioId: String,
        quality: String,
        songAuth: SongAuth,
    ): Pair<String, JSONObject>? {
        val params = mapOf(
            "album_id" to albumId,
            "area_code" to "1",
            "module" to "",
            "hash" to hash,
            "need_m" to "0",
            "ssa_flag" to "is_fromtrack",
            "version" to "11430",
            "open_time" to songAuth.openTime.toString(),
            "ptype" to "0",
            "need_ogg" to "1",
            "page_id" to "967177915",
            "auth" to songAuth.auth,
            "mtype" to "0",
            "quality" to quality,
            "album_audio_id" to audioId,
            "behavior" to "play",
            "pid" to "411",
            "module_id" to "51",
            "cmd" to "26",
            "ppage_id" to "356753938,823673182,967485191",
            "clientver" to "11561",
            "pidversion" to "3001",
            "cdnBackup" to "1",
            "key" to signKey(hash, session()?.userId.orEmpty()),
        )
        val result = http(
            GATEWAY, "/v5/url", params = params, method = "GET",
            router = "trackercdn.kugou.com",
        )
        if (result.code !in 200..299) return null
        val root = runCatching { ProviderHttp.parseJson(result.text()) }.getOrNull() ?: return null
        val url = extractPlaybackUrl(root) ?: return null
        val data = root.optJSONObject("data")
            ?: root.optJSONArray("data")?.optJSONObject(0)
            ?: root
        return url to data
    }

    private fun resolvePublicAnonymous(hash: String): String? {
        for (br in listOf("sq", "hq", "128")) {
            val key = ProviderHttp.md5Hex(hash + "kgcloudv2")
            val url = ProviderHttp.buildUrl(
                "https://trackercdn.kugou.com/i/v2/",
                mapOf(
                    "key" to key, "hash" to hash, "br" to br, "appid" to "1005",
                    "pid" to "2", "cmd" to "25", "behavior" to "play",
                ),
            )
            val root = runCatching {
                ProviderHttp.parseJson(ProviderHttp.getText(url, mapOf("User-Agent" to USER_AGENT)))
            }.getOrNull() ?: continue
            if (root.optInt("status", 0) != 1) continue
            val arr = root.optJSONArray("url")
            val rawUrl = (0 until (arr?.length() ?: 0))
                .mapNotNull { arr?.optString(it) }
                .firstOrNull { it.isNotBlank() }
                ?: root.optString("url").takeIf { it.isNotBlank() && it.startsWith("http") }
            if (rawUrl != null) {
                val size = root.optLong("fileSize", 0L)
                val bitRate = root.optInt("bitRate", 0)
                val expectedMs = songMeta[hash]?.durationMs ?: 0L
                if (expectedMs > 15_000L && size > 0L) {
                    val bps = if (bitRate > 0) bitRate / 8.0 else 16_000.0
                    if (size / bps < (expectedMs / 1000.0) * 0.8) continue
                }
                return normalizeCdnUrl(rawUrl)
            }
        }
        return null
    }

    private fun normalizeCdnUrl(url: String): String {
        val trimmed = url.trim()
        return if (trimmed.startsWith("http://", ignoreCase = true) &&
            ("sharefs.kugou.com" in trimmed || "fs.android.kugou.com" in trimmed)
        ) {
            "https://${trimmed.drop(7)}"
        } else trimmed
    }

    private fun extractPlaybackUrl(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                for (k in listOf("url", "play_url", "playUrl", "backupUrl", "backup_url")) {
                    val found = extractPlaybackUrl(node.opt(k))
                    if (found != null) return found
                }
                return null
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = extractPlaybackUrl(node.opt(i))
                    if (found != null) return found
                }
                return null
            }
            is String -> {
                val s = node.trim()
                if (s.startsWith("http://") || s.startsWith("https://")) return s
                return null
            }
        }
        return null
    }

    // ------------------------------------------------------------------
    // VIP status & daily VIP claim
    // ------------------------------------------------------------------

    fun vipStatus(force: Boolean = false): VipInfo {
        val account = session() ?: return VipInfo(false, false, 0L)
        if (!isLoggedIn(account)) return VipInfo(false, false, 0L)
        synchronized(vipLock) {
            val cached = vipCache
            val now = System.currentTimeMillis()
            if (!force && cached != null && now - cached.second < 10 * 60 * 1000L) return cached.first
            val info = runCatching { fetchVipStatus() }.getOrDefault(VipInfo(false, false, 0L))
            vipCache = info to now
            return info
        }
    }

    private fun fetchVipStatus(): VipInfo {
        val json = getJson(
            base = "https://kugouvip.kugou.com",
            path = "/v1/get_union_vip",
            params = mapOf(
                "busi_type" to "concept",
                "opt_product_types" to "dvip,qvip",
                "product_type" to "svip",
            ),
            allowStatusError = true,
        )
        var isVip = false
        var superVip = false
        var expires = 0L
        val nowSec = System.currentTimeMillis() / 1000L
        fun visit(obj: JSONObject) {
            val end = obj.optLong("vip_end_time", obj.optLong("vip_expire_time", 0L))
            val endSec = if (end > 10_000_000_000L) end / 1000L else end
            val iv = obj.optInt("is_vip", 0) == 1 || obj.opt("is_vip") == true ||
                (obj.optInt("vip_type", 0) > 0 && endSec > nowSec) ||
                (endSec > nowSec)
            if (iv) isVip = true
            if (iv && endSec > expires) expires = endSec
            if (obj.optString("product_type").contains("svip", ignoreCase = true) && iv) superVip = true
        }
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    visit(node)
                    for (k in node.keys()) walk(node.opt(k))
                }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
            }
        }
        walk(json.opt("data") ?: json)
        val active = isVip || expires > nowSec
        return VipInfo(active, superVip, expires)
    }

    /** Claims today's Concept free-listen VIP and requests the VIP upgrade reward. */
    fun claimDailyVip(): Pair<Boolean, String> {
        val account = session() ?: throw IOException("KUGOU_LOGIN_REQUIRED")
        if (!isLoggedIn(account)) throw IOException("KUGOU_LOGIN_REQUIRED")
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
        val first = postForm(
            path = "/youth/v1/recharge/receive_vip_listen_song",
            params = mapOf("source_id" to "90139", "receive_day" to today),
        )
        val firstCode = first.optInt("error_code", 0)
        val firstStatus = first.optInt("status", 0) == 1
        val already = firstCode in setOf(131001, 20028)
        val second = postForm(
            path = "/youth/v1/listen_song/upgrade_vip_reward",
            params = mapOf("kugouid" to account.userId, "ad_type" to "1"),
        )
        val secondOk = second.optInt("status", 0) == 1 || second.optInt("error_code", 0) in setOf(131001, 20028)
        invalidateSessionCaches()
        val ok = firstStatus || already || secondOk
        val message = if (!ok) {
            first.optString("error_msg").ifBlank { second.optString("error_msg") }.ifBlank { "KUGOU_CLAIM_FAILED" }
        } else ""
        return ok to message
    }

    private fun postForm(path: String, params: Map<String, String>): JSONObject {
        val result = http(
            GATEWAY, path, params = params, body = null, method = "POST",
            contentType = "application/x-www-form-urlencoded",
        )
        return ProviderHttp.parseJson(result.text())
    }

    companion object {
        const val APP_ID = "3116"
        const val CLIENT_VER = "11440"
        const val PLAYBACK_USER_AGENT = "Android15-1070-11440-46-0-DiscoveryDRADProtocol-wifi"
        private const val LOGIN_QR_APP_ID = "1001"
        private const val SRC_APP_ID = "2919"
        private const val GATEWAY = "https://gateway.kugou.com"
        private const val LOGIN_BASE = "https://login-user.kugou.com"
        private const val USERSERVICE_BASE = "https://userservice.kugou.com"
        private const val ANDROID_SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        private const val WEB_SALT = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"
        private const val KEY_SALT = "185672dd44712f60bb1736df5a377e82"
        private const val USER_AGENT = PLAYBACK_USER_AGENT
        private const val WEB_UA = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Mobile Safari/537.36"
        private const val PROFILE_PUB = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB"
        private const val REGISTER_PUB = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB"
    }
}

private fun firstNonBlank(obj: JSONObject, vararg keys: String): String =
    keys.asSequence().map { obj.optString(it) }.firstOrNull { it.isNotBlank() }.orEmpty()

private fun firstLong(obj: JSONObject, vararg keys: String): Long {
    for (k in keys) {
        when (val v = obj.opt(k)) {
            is Number -> return v.toLong()
            is String -> v.toLongOrNull()?.let { return it }
        }
    }
    return 0L
}

private fun splitArtistTitle(rawTitle: String, rawSinger: String): Pair<String, String> {
    val title = rawTitle.trim()
    val singer = rawSinger.trim()
    if (singer.isNotBlank()) {
        return title.removePrefix("$singer - ") to singer
    }
    val idx = title.indexOf(" - ")
    return if (idx > 0 && idx < title.length - 3) {
        title.substring(idx + 3) to title.substring(0, idx)
    } else {
        title to singer
    }
}
