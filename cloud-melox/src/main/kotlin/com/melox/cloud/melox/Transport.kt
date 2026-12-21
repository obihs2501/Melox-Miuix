package com.melox.cloud.melox

import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import java.io.IOException
import java.math.BigInteger
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.TreeMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
// Official web sign-in page UA; browser UAs without it are rejected with risk-control 8821.
private const val LOGIN_USER_AGENT =
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 " +
        "(KHTML, like Gecko) NeteaseMusicDesktop/2.3.17.1034"
private const val APP_USER_AGENT = "NeteaseMusic 9.0.90/5038 (iPhone; iOS 16.2; zh_CN)"
private const val EAPI_ENDPOINT = "https://interface.music.163.com/eapi/"
private const val EAPI_KEY = "e82ckenh8dichen8"
private const val EAPI_OS_VERSION = "16.2"
private const val EAPI_APP_VERSION = "9.0.90"
private const val EAPI_BUILD_VERSION = "5038"
private const val EAPI_CHANNEL = "distribution"
private const val EAPI_RESOLUTION = "1920x1080"
private val LOGIN_PATHS = setOf("/api/login/qrcode/unikey", "/api/login/qrcode/client/login")

internal fun interface NeteaseApi {
    suspend fun call(path: String, params: Map<String, String>, revision: Long): JSONObject
}

internal class Reply(val body: JSONObject, val cookie: String = "")
internal fun interface Transport {
    suspend fun post(path: String, params: Map<String, String>, cookie: String): Reply

    suspend fun post(path: String, params: Map<String, String>, cookie: String, headers: Map<String, String>): Reply =
        post(path, params, cookie)

    // App-protocol EAPI request used for phone sign-in (same approach as upstream MeloX-Android).
    suspend fun eapi(path: String, params: Map<String, String>, cookie: String): Reply = post(path, params, cookie)
}

internal class AccountApi(private val sessions: Sessions, private val transport: Transport) : NeteaseApi {
    override suspend fun call(path: String, params: Map<String, String>, revision: Long): JSONObject {
        val reply = transport.post(path, params, sessions.cookie(revision))
        sessions.checkRevision(revision)
        return reply.body.checked()
    }
}

internal fun JSONObject.checked(): JSONObject {
    val code = optInt("code", -1)
    if (code == 200) return this
    if (optString("redirectUrl").isNotBlank() || optString("checkToken").isNotBlank()) {
        throw CloudException(CloudError.SecurityBlocked)
    }
    val error = when (code) {
        301, 401, 302 -> CloudError.LoginExpired
        // -462 is NetEase risk control asking for an interactive captcha (verifyUrl).
        -462 -> CloudError.VerificationRequired
        400, 502, 503, 504 -> CloudError.VerificationFailed
        405, 415, 429, 509 -> CloudError.RateLimited
        403, 404, 451 -> CloudError.Unavailable
        // Platform risk-control refusals that require a different sign-in route.
        702, 8821, 8810, 8820, 8830, 8860, 10004, 10001, 10002, 10003 -> CloudError.SecurityBlocked
        else -> CloudError.InvalidResponse
    }
    throw CloudException(error)
}

// Retain only the login and CSRF values from an official authorization response.
internal fun sessionFields(raw: String): Map<String, String> = raw.split(';').mapNotNull { pair ->
    val key = pair.substringBefore('=').trim()
    val value = pair.substringAfter('=', "").trim()
    if (key in setOf("MUSIC_U", "__csrf", "NMTID", "MUSIC_A", "MUSIC_R_T", "__remember_me") &&
        value.isNotEmpty() && value.all { it.code in 33..126 }) key to value else null
}.toMap()

internal fun String.normalized() = sessionFields(this).entries.joinToString("; ") { "${it.key}=${it.value}" }

/** WEAPI envelope adapted from MeloX-Third/MeloX-Android NeteaseAuthenticatedWeapi (GPLv3). */
internal class WebTransport : Transport {
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(20, TimeUnit.SECONDS).build()
    private val random = SecureRandom()
    // Stable per-process device identity for EAPI headers (mirrors the official app install).
    private val deviceId by lazy {
        ByteArray(26).also(random::nextBytes).joinToString("") { "%02X".format(it) }
    }
    // Anonymous web cookies the official sign-in page sets before requesting a QR code.
    private val webSession by lazy {
        val now = System.currentTimeMillis()
        val nuid = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val wnmc = (1..6).map { ('a' + random.nextInt(26)) }.joinToString("")
        "WNMCID=$wnmc.$now.01.0; WEVNSM=1.0.0; _ntes_nuid=$nuid; _ntes_nnid=$nuid%2C$now; _iuqxldmzr_=33; ntes_kaola_ad=1"
    }
    private val publicKey by lazy {
        val encoded = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDgtQn2JZ34ZC28NWYpAUd98iZ37BUrX/aKzmFbt7clFSs6sXqHauqKWqdtLkF2KexO40H1YTX8z2lSgBBOAxLsvaklV8k4cBFK9snQXE9/DDaFt6Rr7iVZMldczhC0JNgTz+SHXT6CBHuX3e9SdB1Ua44oncaTWz7OBGLbCiK45wIDAQAB"
        KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(encoded))) as RSAPublicKey
    }

    private fun encrypt(text: String, key: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.toByteArray(), "AES"),
            IvParameterSpec("0102030405060708".toByteArray()))
        return Base64.getEncoder().encodeToString(cipher.doFinal(text.toByteArray()))
    }

    private fun envelope(data: JSONObject): FormBody {
        val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val key = buildString { repeat(16) { append(chars[random.nextInt(chars.length)]) } }
        val payload = encrypt(encrypt(data.toString(), "0CoJUm6Qyw8W8jud"), key)
        val wrappedKey = BigInteger(1, key.reversed().toByteArray()).modPow(publicKey.publicExponent, publicKey.modulus)
        return FormBody.Builder().add("params", payload)
            .add("encSecKey", wrappedKey.toString(16).padStart((publicKey.modulus.bitLength() + 3) / 4, '0')).build()
    }

    private fun md5Hex(value: String) = MessageDigest.getInstance("MD5")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun eapiEnvelope(path: String, data: JSONObject, header: JSONObject): FormBody {
        val json = JSONObject(data.toString()).put("header", header).put("e_r", false).toString()
        val digest = md5Hex("nobody${path}use${json}md5forencrypt")
        val encrypted = "$path-36cd479b6b5-$json-36cd479b6b5-$digest"
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(EAPI_KEY.toByteArray(), "AES"))
        val params = cipher.doFinal(encrypted.toByteArray()).joinToString("") { "%02X".format(it) }
        return FormBody.Builder().add("params", params).build()
    }

    private fun encodeCookie(value: String) =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun eapiRequest(path: String, params: Map<String, String>, cookie: String): Request {
        val session = sessionFields(cookie)
        val header = JSONObject()
            .put("osver", EAPI_OS_VERSION)
            .put("deviceId", deviceId)
            .put("os", "iPhone OS")
            .put("appver", EAPI_APP_VERSION)
            .put("versioncode", "140")
            .put("mobilename", "")
            .put("buildver", EAPI_BUILD_VERSION)
            .put("resolution", EAPI_RESOLUTION)
            .put("__csrf", session["__csrf"].orEmpty())
            .put("channel", EAPI_CHANNEL)
            .put("requestId", "${System.currentTimeMillis()}_${"%04d".format(random.nextInt(10000))}")
        session["MUSIC_U"]?.let { header.put("MUSIC_U", it) }
        val cookies = TreeMap<String, String>()
        val keys = header.keys()
        while (keys.hasNext()) { val key = keys.next(); cookies[key] = header.optString(key) }
        session.forEach { (key, value) -> if (key != "__csrf" && key != "MUSIC_U") cookies[key] = value }
        val cookieHeader = cookies.entries.joinToString("; ") { "${encodeCookie(it.key)}=${encodeCookie(it.value)}" }
        return Request.Builder().url(EAPI_ENDPOINT + path.removePrefix("/api/"))
            .header("Accept", "*/*")
            .header("User-Agent", APP_USER_AGENT)
            .header("Cookie", cookieHeader)
            .post(eapiEnvelope(path, JSONObject(params), header)).build()
    }

    override suspend fun post(path: String, params: Map<String, String>, cookie: String): Reply =
        post(path, params, cookie, emptyMap())

    override suspend fun post(
        path: String, params: Map<String, String>, cookie: String, headers: Map<String, String>,
    ): Reply = withContext(Dispatchers.IO) {
        try {
            require(path.matches(Regex("/api/[a-zA-Z0-9_./-]+")) && ".." !in path)
            val login = path in LOGIN_PATHS
            val baseCookie = when {
                !login -> cookie
                "WNMCID=" in cookie -> cookie
                cookie.isBlank() -> webSession
                else -> "$webSession; $cookie"
            }
            val payload = JSONObject(params).put("csrf_token", sessionFields(cookie)["__csrf"].orEmpty())
            val builder = Request.Builder().url("https://music.163.com/weapi/" + path.removePrefix("/api/"))
                .header("Referer", "https://music.163.com/")
                .header("User-Agent", if (login) LOGIN_USER_AGENT else DESKTOP_USER_AGENT)
                .header("Accept", "*/*")
                .apply { if (baseCookie.isNotEmpty()) header("Cookie", baseCookie) }
            headers.forEach { (name, value) -> builder.header(name, value) }
            val request = builder.post(envelope(payload)).build()
            execute(request, cookie)
        } catch (e: CancellationException) { throw e }
        catch (e: CloudException) { throw e }
        catch (_: IOException) { throw CloudException(CloudError.NetworkError) }
        catch (_: Exception) { throw CloudException(CloudError.InvalidResponse) }
    }

    override suspend fun eapi(path: String, params: Map<String, String>, cookie: String): Reply = withContext(Dispatchers.IO) {
        try {
            require(path.matches(Regex("/api/[a-zA-Z0-9_./-]+")) && ".." !in path)
            execute(eapiRequest(path, params, cookie), cookie)
        } catch (e: CancellationException) { throw e }
        catch (e: CloudException) { throw e }
        catch (_: IOException) { throw CloudException(CloudError.NetworkError) }
        catch (_: Exception) { throw CloudException(CloudError.InvalidResponse) }
    }

    private fun execute(request: Request, cookie: String): Reply = client.newCall(request).execute().use { response ->
        when (response.code) {
            401 -> throw CloudException(CloudError.LoginExpired)
            429 -> throw CloudException(CloudError.RateLimited)
            in 500..599 -> throw CloudException(CloudError.NetworkError)
        }
        if (!response.isSuccessful) throw CloudException(CloudError.Unavailable)
        val json = JSONObject(response.body?.string().orEmpty())
        val updates = response.headers("Set-Cookie").joinToString(";") { it.substringBefore(';') }
        val merged = "$cookie;${json.optString("cookie")};$updates".normalized()
        json.remove("cookie")
        Reply(json, merged)
    }
}
