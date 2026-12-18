package com.melox.player.cloud

import android.content.Context
import com.melox.cloud.api.AudioQuality

internal class CloudPlaybackPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("cloud-playback", Context.MODE_PRIVATE)
    var quality: AudioQuality
        get() = AudioQuality.entries.firstOrNull { it.name == prefs.getString("quality", null) } ?: AudioQuality.Standard
        set(value) { prefs.edit().putString("quality", value.name).apply() }
    var autoSwitch: Boolean
        get() = prefs.getBoolean("autoSwitch", false)
        set(value) { prefs.edit().putBoolean("autoSwitch", value).apply() }
}
