package com.milu.music

import android.app.Application
import android.content.ComponentCallbacks2
import com.milu.music.asmr.AlistApiClient
import com.milu.music.asmr.AsmrApiClient
import com.milu.music.asmr.AsmrStore
import com.milu.music.cloud.AudioDiskCache
import com.milu.music.data.playback.ListeningStatisticsStore
import com.milu.music.data.repository.PlaylistRepository
import com.milu.music.data.repository.LyricsRepository
import com.milu.music.data.repository.SettingsRepository
import com.milu.music.memory.FairMemoryManager
import com.milu.music.ui.component.library.trimArtworkMemoryCache
import com.milu.music.ui.component.playback.trimBlurredArtworkMemoryCache
import kotlinx.coroutines.launch

class MeloxApplication : Application() {
    internal val lxSourceStore by lazy { com.milu.music.lx.LxSourceStore(this) }
    internal val lxSourceEngine by lazy { com.milu.music.lx.LxSourceEngine(this) }
    internal val lxAudioResolver by lazy {
        com.milu.music.lx.LxAudioResolver(lxSourceStore, lxSourceEngine) { cloud.music }
    }
    internal val cloud: com.milu.cloud.api.CloudServices by lazy {
        com.milu.cloud.music.createCloudServices(this, lxAudioResolver)
    }
    internal val cloudLoginRequest = kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)
    internal val cloudLikes by lazy {
        com.milu.music.cloud.CloudLikes(
            cloud.auth.state, cloud.music, kotlinx.coroutines.MainScope(),
            onFailure = { _, signIn ->
                val message = if (signIn) R.string.cloud_like_sign_in else R.string.cloud_like_failed
                android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
            },
        )
    }
    internal val listeningStatistics by lazy { ListeningStatisticsStore(this) }
    internal val playlistRepository by lazy { PlaylistRepository(this) }
    internal val lyricsRepository by lazy { LyricsRepository(this) }
    internal val settingsRepository by lazy { SettingsRepository(this) }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal val audioDiskCache by lazy { AudioDiskCache(this) }
    internal val asmrStore by lazy { AsmrStore(this) }
    internal val asmrApi by lazy {
        AsmrApiClient(
            baseUrlProvider = { asmrStore.mirrorUrl.value },
            tokenProvider = { asmrStore.account.value?.token },
        )
    }
    internal val alistApi by lazy {
        AlistApiClient(
            baseUrlProvider = { asmrStore.alistMirrorUrl.value },
        )
    }

    internal lateinit var fairMemoryManager: FairMemoryManager
        private set

    override fun onCreate() {
        super.onCreate()
        com.milu.music.providers.account.ProviderAccounts.init(this)
        com.milu.music.providers.playback.ProviderPlayback.installLxFallback { request ->
            val result = lxAudioResolver.resolveExternal(request)
            (result as? com.milu.cloud.api.CloudAudioResult.Stream)?.let {
                com.milu.music.providers.playback.ResolvedProviderStream(it.url, it.headers)
            }
        }
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            settingsRepository.settings.collect { appSettings ->
                com.milu.music.providers.playback.ProviderPlayback.crossPlatformFallbackEnabled =
                    appSettings.crossPlatformSearchEnabled
            }
        }
        fairMemoryManager = FairMemoryManager(::trimImageCaches)
        fairMemoryManager.register(this)
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when (level) {
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                trimArtworkMemoryCache(severe = false)
                trimBlurredArtworkMemoryCache()
            }
            else -> trimImageCaches()
        }
    }

    @Suppress("DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        trimImageCaches()
    }

    private fun trimImageCaches() {
        trimArtworkMemoryCache()
        trimBlurredArtworkMemoryCache()
    }
}
