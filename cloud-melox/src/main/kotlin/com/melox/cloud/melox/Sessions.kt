package com.melox.cloud.melox

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.melox.cloud.api.*
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal class Session(val account: CloudAccount, val cookie: String)
internal interface SessionStore {
    fun read(): List<Session>
    fun write(sessions: List<Session>)
}

/** First entry is the active account. The encrypted file is outside Android backups. */
internal class PrivateStore(context: Context) : SessionStore {
    private val file = AtomicFile(context.noBackupFilesDir.resolve("cloud-accounts.bin"))
    private val key by lazy {
        val alias = "cloud-accounts-v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    override fun read(): List<Session> {
        val bytes = try { file.readFully() } catch (_: FileNotFoundException) { return emptyList() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        val rows = JSONArray(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString())
        return List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            Session(CloudAccount(row.getLong("id"), row.getString("name"),
                row.optString("avatar").takeIf { it.isNotEmpty() }), row.getString("session"))
        }
    }

    override fun write(sessions: List<Session>) {
        val data = JSONArray()
        for (s in sessions) data.put(JSONObject().put("id", s.account.id).put("name", s.account.nickname)
            .put("avatar", s.account.avatar).put("session", s.cookie))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        check(cipher.iv.size == 12)
        val ciphertext = cipher.doFinal(data.toString().encodeToByteArray())
        val out = file.startWrite()
        try {
            out.write(cipher.iv)
            out.write(ciphertext)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
}

internal class Sessions(private val store: SessionStore) {
    private val lock = Mutex()
    private var sessions = try { store.read() } catch (_: Exception) { emptyList() }
    private fun snapshot(revision: Long) = CloudAccountState(sessions.map { it.account }, sessions.firstOrNull()?.account, revision)
    private val current = MutableStateFlow(snapshot(0))
    val state = current.asStateFlow()

    fun checkRevision(revision: Long) {
        if (state.value.revision != revision) throw CloudException(CloudError.StaleSession)
    }

    suspend fun cookie(revision: Long): String = lock.withLock {
        checkRevision(revision)
        sessions.firstOrNull()?.cookie.orEmpty()
    }

    suspend fun update(revision: Long, change: (List<Session>) -> List<Session>) = withContext(Dispatchers.IO) {
        lock.withLock {
            checkRevision(revision)
            val next = change(sessions)
            try { store.write(next) } catch (e: CancellationException) { throw e }
            catch (_: Exception) { throw CloudException(CloudError.Unavailable) }
            sessions = next
            current.value = snapshot(revision + 1)
        }
    }
}
