package com.melox.cloud.melox

import com.melox.cloud.api.*
import kotlin.random.Random
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class Auth(private val sessions: Sessions, private val transport: Transport) : CloudAuthRepository {
    override val state = sessions.state
    private val authLock = Mutex()
    private var smsCookie = ""
    private var lastSent: Long? = null
    private var pending: QrChallenge? = null
    private var qrCookie = ""
    private var qrChainId = ""
    private var qrRevision = -1L
    private var qrConfirmed = false

    private fun validatePhone(phone: String) {
        if (!Regex("1[3-9][0-9]{9}").matches(phone)) throw CloudException(CloudError.InvalidInput)
    }

    private fun newLoginChainId() =
        "v1_unknown-${Random.nextInt(1_000_000)}_web_login_${System.currentTimeMillis()}"

    override suspend fun sendCode(phone: String) = authLock.withLock {
        validatePhone(phone)
        if (lastSent?.let { System.nanoTime() - it < 60_000_000_000L } == true) throw CloudException(CloudError.RateLimited)
        val revision = state.value.revision
        val reply = transport.eapi("/api/sms/captcha/sent", mapOf("cellphone" to phone, "ctcode" to "86"), "")
        sessions.checkRevision(revision)
        reply.body.checked()
        smsCookie = reply.cookie
        lastSent = System.nanoTime()
    }

    override suspend fun login(phone: String, code: String) = authLock.withLock {
        validatePhone(phone)
        if (!Regex("[0-9]{4,6}").matches(code)) throw CloudException(CloudError.InvalidInput)
        val revision = state.value.revision
        val reply = transport.eapi("/api/w/login/cellphone", mapOf("phone" to phone, "countrycode" to "86",
            "captcha" to code, "remember" to "true", "type" to "1"), smsCookie)
        reply.body.checked()
        accept(reply.cookie, revision)
        smsCookie = ""
    }

    override suspend fun createQr() = authLock.withLock {
        val revision = state.value.revision
        val reply = transport.post("/api/login/qrcode/unikey",
            mapOf("type" to "1", "noCheckToken" to "true"), "")
        sessions.checkRevision(revision)
        val key = reply.body.checked().optString("unikey")
        if (!key.matches(Regex("[a-zA-Z0-9_-]+"))) throw CloudException(CloudError.InvalidResponse)
        qrCookie = reply.cookie
        qrChainId = newLoginChainId()
        qrConfirmed = false
        qrRevision = revision
        // Match the official web sign-in QR payload (new scanlogin protocol). Never open it as a URL.
        // Creation, polling and profile validation all use the HTTPS transport.
        val url = "https://music.163.com/st/platform/scanlogin?codekey=$key&chainId=$qrChainId" +
            "&hdw_device=web&hdw_appid=web&hitExp=1"
        QrChallenge(key, url).also { pending = it }
    }

    override suspend fun pollQr(challenge: QrChallenge) = authLock.withLock {
        if (pending !== challenge || state.value.revision != qrRevision) return@withLock QrStatus.Expired
        if (!qrConfirmed) {
            val reply = transport.post("/api/login/qrcode/client/login",
                mapOf("key" to challenge.key, "type" to "1", "noCheckToken" to "true"), qrCookie,
                mapOf("x-login-chain-id" to qrChainId, "X-loginMethod" to "QrCode", "Origin" to "https://music.163.com"))
            sessions.checkRevision(qrRevision)
            qrCookie = reply.cookie
            when (reply.body.optInt("code")) {
                800 -> return@withLock QrStatus.Expired.also { pending = null; qrCookie = ""; qrChainId = "" }
                801 -> return@withLock QrStatus.WaitingForScan
                802 -> return@withLock QrStatus.WaitingForConfirmation
                803 -> qrConfirmed = true
                -462 -> throw CloudException(CloudError.VerificationRequired)
                702, 8821, 8810, 8820, 8830, 8860, 10001, 10002, 10003, 10004 -> {
                    pending = null; qrCookie = ""; qrChainId = ""
                    throw CloudException(CloudError.SecurityBlocked)
                }
                else -> throw CloudException(CloudError.InvalidResponse)
            }
        }
        // A confirmed challenge is single-use. Retry only profile validation after a network failure.
        accept(qrCookie, qrRevision)
        pending = null
        qrCookie = ""
        qrChainId = ""
        qrConfirmed = false
        QrStatus.Success
    }

    override suspend fun authorizeWeb(cookie: String) = accept(cookie, state.value.revision)

    private suspend fun accept(candidate: String, revision: Long) {
        val cookie = candidate.normalized()
        if ("MUSIC_U" !in sessionFields(cookie)) throw CloudException(CloudError.VerificationFailed)
        val account = profile(cookie)
        sessions.update(revision) { old -> listOf(Session(account, cookie)) + old.filterNot { it.account.id == account.id } }
    }

    private suspend fun profile(cookie: String): CloudAccount {
        // The legacy account route is not risk-controlled on restricted networks.
        val response = transport.post("/api/nuser/account/get", emptyMap(), cookie).body.checked()
        val user = response.optJSONObject("profile") ?: throw CloudException(CloudError.LoginExpired)
        val id = user.optLong("userId")
        if (id <= 0) throw CloudException(CloudError.InvalidResponse)
        return CloudAccount(id, user.optString("nickname"), user.optString("avatarUrl").takeIf { it.startsWith("https://") })
    }

    override suspend fun switchAccount(accountId: Long) {
        val snapshot = state.value
        if (snapshot.active?.id == accountId) return
        sessions.update(snapshot.revision) { old ->
            val target = old.firstOrNull { it.account.id == accountId } ?: throw CloudException(CloudError.InvalidInput)
            listOf(target) + old.filterNot { it === target }
        }
    }

    override suspend fun logout() {
        val revision = state.value.revision
        sessions.update(revision) { it.drop(1) }
        authLock.withLock {
            if (state.value.revision == revision + 1) {
                pending = null
                qrCookie = ""
                qrChainId = ""
                smsCookie = ""
            }
        }
    }
}
