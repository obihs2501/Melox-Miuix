package com.melox.cloud.melox

import android.content.Context
import com.melox.cloud.api.*
import com.melox.cloud.api.CloudAudioError.*
import com.melox.cloud.api.CloudAudioResult.Failure
import com.melox.cloud.api.CloudAudioResult.Stream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Official levels from MeloX MusicQuality. A preview is never treated as a full track.
private val levels = mapOf(
    AudioQuality.Standard to "standard", AudioQuality.High to "exhigh",
    AudioQuality.Lossless to "lossless", AudioQuality.HiRes to "hires",
    AudioQuality.Surround to "jyeffect", AudioQuality.Immersive to "sky",
    AudioQuality.Master to "jymaster", AudioQuality.Dolby to "dolby",
)

internal class Audio(
    private val api: NeteaseApi,
    private val sessions: Sessions,
    private val backup: CloudAudioResolver? = null,
) : CloudAudioResolver {
    override suspend fun resolve(trackId: Long, quality: AudioQuality, autoSwitch: Boolean): CloudAudioResult {
        if (trackId <= 0) return Failure(NoMatch)
        val revision = sessions.state.value.revision
        val primary = try {
            official(trackId, quality, revision)
        } catch (e: CloudException) {
            Failure(when (e.error) {
                CloudError.LoginExpired -> LoginExpired
                CloudError.NetworkError, CloudError.RateLimited -> NetworkError
                else -> NoMatch
            })
        }
        if (sessions.state.value.revision != revision) return Failure(NoMatch)
        if (!autoSwitch || backup == null || primary !is Failure) return primary
        // Keep sign-in and connectivity errors: the backup script uses the same network.
        if (primary.error == LoginExpired || primary.error == NetworkError) return primary
        // Any other official failure (copyright/VIP, risk control, missing match) may still
        // be resolvable by an imported LX Music source.
        val other = backup.resolve(trackId, quality, false)
        if (sessions.state.value.revision != revision) return Failure(NoMatch)
        return if (other is Stream) other else primary
    }

    private suspend fun official(id: Long, quality: AudioQuality, revision: Long): CloudAudioResult {
        val params = mutableMapOf("ids" to "[$id]", "level" to levels.getValue(quality), "encodeType" to "flac")
        if (quality == AudioQuality.Immersive) params["immerseType"] = "c51"
        val body = api.call("/api/song/enhance/player/url/v1", params, revision)
        val item = body.optJSONArray("data")?.optJSONObject(0) ?: return Failure(NoMatch)
        if (item.optLong("id") != id) return Failure(NoMatch)
        when (item.optInt("code")) {
            301, 401 -> return Failure(LoginExpired)
            403, 404, -110, -103 -> return Failure(NoCopyrightOrVip)
            200 -> Unit
            else -> return Failure(NoMatch)
        }
        if (item.optString("freeTrialInfo") !in setOf("", "null", "{}", "[]")) return Failure(NoCopyrightOrVip)
        val url = item.optString("url").toHttpUrlOrNull()
            ?: return Failure(if (item.optInt("fee") != 0) NoCopyrightOrVip else NoMatch)
        if (url.toUri().rawUserInfo != null ||
            !(url.host.endsWith(".music.126.net") || url.host.endsWith(".music.163.com"))) return Failure(NoMatch)
        val actual = levels.entries.firstOrNull { it.value == item.optString("level") }?.key ?: quality
        return Stream(url.newBuilder().scheme("https").build().toString(), actual,
            mapOf("Referer" to "https://music.163.com/"))
    }
}

/** The host may supply a separately authorized resolver. None is configured by default. */
fun createCloudServices(context: Context, backup: CloudAudioResolver? = null): CloudServices {
    val sessions = Sessions(PrivateStore(context.applicationContext))
    val transport = WebTransport()
    val api = AccountApi(sessions, transport)
    val artwork = ArtworkHints()
    return object : CloudServices {
        override val auth: CloudAuthRepository = Auth(sessions, transport)
        override val music: CloudMusicRepository = Music(api, auth, CoroutineScope(SupervisorJob() + Dispatchers.IO), artwork)
        override val audio: CloudAudioResolver = Audio(api, sessions, backup)
        override val lyrics: CloudLyricProvider = Lyrics(api, auth, artwork)
    }
}
