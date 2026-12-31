// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.account

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.MusicProviderRegistry
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Snapshot of a signed-in platform account. Never log [cookie] or [token]. */
data class ProviderAccount(
    val userId: String = "",
    val nickname: String = "",
    val cookie: String = "",
    val token: String = "",
    val extra: String = "",
    val avatarUrl: String? = null,
)

data class ProviderQrSession(
    val token: String,
    val content: String,
    val imageBase64: String? = null,
)

enum class ProviderQrStatus { Waiting, Scanned, Expired, Confirmed, Failed }

data class ProviderQrPoll(
    val status: ProviderQrStatus,
    val account: ProviderAccount? = null,
    val message: String = "",
)

data class ProviderAccountState(
    val provider: MusicProviderId,
    val account: ProviderAccount? = null,
)

/**
 * Process-wide persistent credentials for non-NetEase providers. Cookies stay inside private
 * SharedPreferences and are only sent as HTTP request headers; logs and errors must never contain them.
 */
object ProviderAccounts {
    private const val PREFS = "provider_accounts_v1"
    private val accounts = ConcurrentHashMap<MusicProviderId, ProviderAccount>()
    private val states = ConcurrentHashMap<MusicProviderId, MutableStateFlow<ProviderAccountState>>()
    @Volatile private var appContext: Context? = null

    fun init(context: Context) {
        if (appContext != null) return
        synchronized(this) {
            if (appContext != null) return
            appContext = context.applicationContext
            val shared = prefs() ?: return@synchronized
            MusicProviderRegistry.order.forEach { id ->
                val raw = shared.getString(key(id), null) ?: return@forEach
                val saved = runCatching { fromJson(JSONObject(raw)) }.getOrNull() ?: return@forEach
                accounts[id] = saved
                stateFlow(id).value = ProviderAccountState(id, saved)
            }
        }
    }

    private fun prefs(): SharedPreferences? =
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    internal fun prefsForDevices(): SharedPreferences =
        appContext?.getSharedPreferences("provider_device_ids", Context.MODE_PRIVATE)
            ?: throw IllegalStateException("ProviderAccounts not initialized")

    private fun key(id: MusicProviderId) = "account." + id.wireName

    private fun stateFlow(id: MusicProviderId) =
        states.getOrPut(id) { MutableStateFlow(ProviderAccountState(id, accounts[id])) }

    fun accountFlow(id: MusicProviderId): StateFlow<ProviderAccountState> =
        stateFlow(id).asStateFlow()

    fun account(id: MusicProviderId): ProviderAccount? = accounts[id]

    fun cookie(id: MusicProviderId): String = accounts[id]?.cookie.orEmpty()

    fun save(id: MusicProviderId, account: ProviderAccount) {
        accounts[id] = account
        stateFlow(id).value = ProviderAccountState(id, account)
        prefs()?.edit()?.putString(key(id), toJson(account).toString())?.apply()
    }

    fun clear(id: MusicProviderId) {
        accounts.remove(id)
        stateFlow(id).value = ProviderAccountState(id, null)
        prefs()?.edit()?.remove(key(id))?.apply()
    }

    fun parseCookieMap(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        raw.replace('\n', ';').split(';').forEach { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) return@forEach
            val name = part.substring(0, idx).trim()
            val value = part.substring(idx + 1).trim()
            if (name.isNotEmpty() && value.isNotEmpty() && !out.containsKey(name)) {
                out[name] = value
            }
        }
        return out
    }

    fun cleanCookieInput(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("Cookie:", ignoreCase = true) -> trimmed.drop(7).trim()
            else -> trimmed
        }
    }

    private fun toJson(account: ProviderAccount): JSONObject = JSONObject()
        .put("userId", account.userId)
        .put("nickname", account.nickname)
        .put("cookie", account.cookie)
        .put("token", account.token)
        .put("extra", account.extra)
        .put("avatarUrl", account.avatarUrl)

    private fun fromJson(json: JSONObject): ProviderAccount = ProviderAccount(
        userId = json.optString("userId"),
        nickname = json.optString("nickname"),
        cookie = json.optString("cookie"),
        token = json.optString("token"),
        extra = json.optString("extra"),
        avatarUrl = json.optString("avatarUrl").takeIf { it.isNotBlank() && it != "null" },
    )
}

fun decodeQrImageBitmap(imageBase64: String?): Bitmap? {
    val encoded = imageBase64 ?: return null
    val bytes = runCatching {
        Base64.getDecoder().decode(encoded.substringAfter("base64,", encoded))
    }.getOrNull() ?: return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}
