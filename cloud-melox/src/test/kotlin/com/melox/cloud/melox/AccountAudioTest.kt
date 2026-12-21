package com.melox.cloud.melox

import com.melox.cloud.api.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AccountAudioTest {
    private class Memory : SessionStore {
        var saved = emptyList<Session>()
        override fun read() = saved
        override fun write(sessions: List<Session>) { saved = sessions }
    }
    private fun profile(id: Long) = Reply(JSONObject().put("code", 200).put("profile",
        JSONObject().put("userId", id).put("nickname", "user-$id")))

    @Test fun accountsPersistAndLogoutDoesNotRemoveAnotherAccount() = runBlocking {
        val store = Memory()
        val sessions = Sessions(store)
        val auth = Auth(sessions) { _, _, cookie ->
            assertFalse(cookie.contains("other"))
            profile(if (cookie.endsWith("first")) 1L else 2L)
        }
        auth.authorizeWeb("other=unused; MUSIC_U=first")
        auth.authorizeWeb("MUSIC_U=second")
        assertEquals(2L, Sessions(store).state.value.active?.id)
        auth.switchAccount(1L)
        assertEquals(1L, auth.state.value.active?.id)
        auth.logout()
        assertEquals(listOf(2L), auth.state.value.accounts.map { it.id })
        assertEquals(4L, auth.state.value.revision)
        auth.logout()
        assertNull(Sessions(store).state.value.active)
    }

    @Test fun staleRequestsCannotCommitOrExposeCookies() = runBlocking {
        val sessions = Sessions(Memory())
        val api = AccountApi(sessions) { _, _, _ ->
            sessions.update(0) { emptyList() }
            Reply(JSONObject().put("code", 200))
        }
        try {
            api.call("/api/ignored", emptyMap(), 0)
            fail("Old response must be discarded")
        } catch (e: CloudException) { assertEquals(CloudError.StaleSession, e.error) }
        assertFalse(QrChallenge("sensitive", "sensitive").toString().contains("sensitive"))
        assertFalse(CloudAudioResult.Stream("sensitive", AudioQuality.High).toString().contains("sensitive"))
        assertTrue("MUSIC_U=value\r\nextra".normalized().isEmpty())
    }

    @Test fun qrInvalidatesPreviousKeyAndValidatesProfileOnSuccess() = runBlocking {
        var code = 801
        val auth = Auth(Sessions(Memory())) { path, _, _ ->
            when {
                path.endsWith("unikey") -> Reply(JSONObject().put("code", 200).put("unikey", "test"))
                path.endsWith("client/login") -> Reply(JSONObject().put("code", code), "MUSIC_U=fixture")
                else -> profile(3L)
            }
        }
        val previous = auth.createQr()
        val active = auth.createQr()
        assertTrue(active.url.startsWith("https://music.163.com/st/platform/scanlogin?codekey=test&chainId=v1_unknown-"))
        assertTrue(active.url.endsWith("&hdw_device=web&hdw_appid=web&hitExp=1"))
        assertEquals(QrStatus.Expired, auth.pollQr(previous))
        assertEquals(QrStatus.WaitingForScan, auth.pollQr(active))
        code = 802
        assertEquals(QrStatus.WaitingForConfirmation, auth.pollQr(active))
        code = 803
        assertEquals(QrStatus.Success, auth.pollQr(active))
        assertEquals(3L, auth.state.value.active?.id)
        assertEquals(QrStatus.Expired, auth.pollQr(active))
    }

    @Test fun qrRiskControlRefusalIsReportedAsSecurityBlocked() = runBlocking {
        val auth = Auth(Sessions(Memory())) { path, _, _ ->
            when {
                path.endsWith("unikey") -> Reply(JSONObject().put("code", 200).put("unikey", "test"))
                else -> Reply(JSONObject().put("code", 8821).put("message", "risk"))
            }
        }
        val challenge = auth.createQr()
        try { auth.pollQr(challenge); fail() }
        catch (e: CloudException) { assertEquals(CloudError.SecurityBlocked, e.error) }
        assertEquals(QrStatus.Expired, auth.pollQr(challenge))
    }

    @Test fun qrProfileRetryDoesNotPollConsumedChallenge() = runBlocking {
        var polls = 0
        var profiles = 0
        val auth = Auth(Sessions(Memory())) { path, _, _ ->
            when {
                path.endsWith("unikey") -> Reply(JSONObject().put("code", 200).put("unikey", "test"))
                path.endsWith("client/login") -> Reply(JSONObject().put("code", if (++polls == 1) 803 else 800), "MUSIC_U=fixture")
                ++profiles == 1 -> throw CloudException(CloudError.NetworkError)
                else -> profile(7)
            }
        }
        val challenge = auth.createQr()
        try { auth.pollQr(challenge); fail() }
        catch (e: CloudException) { assertEquals(CloudError.NetworkError, e.error) }
        assertNull(auth.state.value.active)
        assertEquals(QrStatus.Success, auth.pollQr(challenge))
        assertEquals(1, polls)
        assertEquals(7L, auth.state.value.active?.id)
    }

    @Test fun failedPersistenceLeavesActiveAccountUnchanged() = runBlocking {
        val sessions = Sessions(object : SessionStore {
            override fun read() = emptyList<Session>()
            override fun write(sessions: List<Session>) { error("storage") }
        })
        val auth = Auth(sessions) { _, _, _ -> profile(8) }
        try { auth.authorizeWeb("MUSIC_U=fixture"); fail() }
        catch (e: CloudException) { assertEquals(CloudError.Unavailable, e.error) }
        assertEquals(CloudAccountState(), auth.state.value)
    }

    @Test fun backupOnlyRunsWhenOptedInAndRestricted() = runBlocking {
        val item = JSONObject().put("id", 5).put("code", 200).put("url", "https://m.music.126.net/test")
        var error: CloudError? = null
        val api = NeteaseApi { _, params, _ ->
            assertEquals("sky", params["level"])
            assertEquals("c51", params["immerseType"])
            error?.let { throw CloudException(it) }
            JSONObject().put("data", JSONArray().put(item))
        }
        var calls = 0
        val audio = Audio(api, Sessions(Memory())) { _, _, again ->
            assertFalse(again)
            calls++
            CloudAudioResult.Failure(CloudAudioError.NoMatch)
        }
        suspend fun resolve(enabled: Boolean) = audio.resolve(5, AudioQuality.Immersive, enabled)
        assertTrue(resolve(true) is CloudAudioResult.Stream)
        item.put("freeTrialInfo", JSONObject().put("end", 30))
        assertEquals(CloudAudioResult.Failure(CloudAudioError.NoCopyrightOrVip), resolve(false))
        assertEquals(0, calls)
        resolve(true)
        assertEquals(1, calls)
        error = CloudError.NetworkError
        assertEquals(CloudAudioResult.Failure(CloudAudioError.NetworkError), resolve(true))
        error = CloudError.LoginExpired
        assertEquals(CloudAudioResult.Failure(CloudAudioError.LoginExpired), resolve(true))
        assertEquals(1, calls)
    }
}
