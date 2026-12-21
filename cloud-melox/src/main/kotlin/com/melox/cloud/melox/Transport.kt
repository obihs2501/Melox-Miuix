package com.melox.cloud.melox

import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import java.io.IOException
import java.math.BigInteger
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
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

internal fun interface NeteaseApi {
    suspend fun call(path: String, params: Map<String, String>, revision: Long): JSONObject
}

internal class Reply(val body: JSONObject, val cookie: String = "")
internal fun interface Transport {
    suspend fun post(path: String, params: Map<String, String>, cookie: String): Reply
}

internal class AccountApi(private val sessions: Sessions, private val transport: Transport) : NeteaseApi {
    override suspend fun call(path: String, params: Map<String, String>, revision: Long): JSONObject {
        val reply = transport.post(path, params, sessions.cookie(revision))
        sessions.checkRevision(revision)
        return reply.body.checked()
    }
}

internal fun JSONObject.checked(): JSONObject {
    val error = when (optInt("code", -1)) {
        200 -> return this
        301, 401, 302 -> CloudError.LoginExpired
        // -462 is NetEase risk control asking for an interactive captcha (verifyUrl).
        -462 -> CloudError.VerificationRequired
        400, 502, 503, 504 -> CloudError.VerificationFailed
        405, 415, 429, 509 -> CloudError.RateLimited
        403, 404, 451 -> CloudError.Unavailable
        else -> CloudError.InvalidResponse
    }
    throw CloudException(error)
}

// Retain only the login and CSRF values from an official authorization response.
internal fun sessionFields(raw: String): Map<String, String> = raw.split(';').mapNotNull { pair ->
    val key = pair.substringBefore('=').trim()
    val value = pair.substringAfter('=', "").trim()
    if (key in setOf("MUSIC_U", "__csrf", "NMTID", "MUSIC_A", "MUSIC_R_T") &&
        value.isNotEmpty() && value.all { it.code in 33..126 }) key to value else null
}.toMap()

internal fun String.normalized() = sessionFields(this).entries.joinToString("; ") { "${it.key}=${it.value}" }

/** WEAPI envelope adapted from MeloX-Third/MeloX-Android NeteaseAuthenticatedWeapi (GPLv3). */
internal class WebTransport : Transport {
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(20, TimeUnit.SECONDS).build()
    private val random = SecureRandom()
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

    override suspend fun post(path: String, params: Map<String, String>, cookie: String): Reply = withContext(Dispatchers.IO) {
        try {
            require(path.matches(Regex("/api/[a-zA-Z0-9_./-]+")) && ".." !in path)
            val payload = JSONObject(params).put("csrf_token", sessionFields(cookie)["__csrf"].orEmpty())
            val request = Request.Builder().url("https://music.163.com/weapi/" + path.removePrefix("/api/"))
                .header("Referer", "https://music.163.com/")
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", "*/*")
                .apply { if (cookie.isNotEmpty()) header("Cookie", cookie.normalized()) }
                .post(envelope(payload)).build()
            client.newCall(request).execute().use { response ->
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
        } catch (e: CancellationException) { throw e }
        catch (e: CloudException) { throw e }
        catch (_: IOException) { throw CloudException(CloudError.NetworkError) }
        catch (_: Exception) { throw CloudException(CloudError.InvalidResponse) }
    }
}
