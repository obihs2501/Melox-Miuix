package com.milu.music.providers

/** Deterministic platform ordering for the switcher and settings. */
object MusicProviderRegistry {
    val order: List<MusicProviderId> = listOf(
        MusicProviderId.NETEASE,
        MusicProviderId.BILIBILI,
        MusicProviderId.QQ,
        MusicProviderId.KUGOU,
        MusicProviderId.BODIAN,
        MusicProviderId.KUWO,
    )

    fun displayName(id: MusicProviderId): String = when (id) {
        MusicProviderId.NETEASE -> "网易云音乐"
        MusicProviderId.BILIBILI -> "哔哩哔哩"
        MusicProviderId.QQ -> "QQ音乐"
        MusicProviderId.KUGOU -> "酷狗概念版"
        MusicProviderId.BODIAN -> "波点音乐"
        MusicProviderId.KUWO -> "酷我音乐"
    }

    /** Every listed provider can be searched and resolved into streams inside the app. */
    fun supportsInAppPlayback(id: MusicProviderId): Boolean = when (id) {
        MusicProviderId.NETEASE,
        MusicProviderId.BILIBILI,
        MusicProviderId.QQ,
        MusicProviderId.KUGOU,
        MusicProviderId.KUWO,
        MusicProviderId.BODIAN,
        -> true
    }

    fun parse(wireName: String): MusicProviderId? = order.firstOrNull { it.wireName == wireName }
}
