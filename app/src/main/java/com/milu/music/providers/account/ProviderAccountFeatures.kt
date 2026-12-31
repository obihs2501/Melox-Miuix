// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.account

import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.bilibili.BilibiliFavoriteClient
import com.milu.music.providers.bilibili.BilibiliRef
import com.milu.music.providers.bilibili.BilibiliVideoId
import com.milu.music.providers.bilibili.BilibiliWebClient
import com.milu.music.providers.kugou.KugouLiteRuntime
import com.milu.music.providers.playback.ProviderMediaRef
import com.milu.music.providers.playback.ProviderTrackRegistry
import com.milu.music.providers.playback.parseProviderMediaUri
import com.milu.music.providers.qq.QqAccountActions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class PlatformPlaylistOption(
    val key: String,
    val title: String,
    val subtitle: String? = null,
)

/**
 * Unified non-playback account capabilities surfaced in settings and track action menus.
 * All network work runs on IO; cookies/tokens never appear in thrown error messages.
 */
object ProviderAccountFeatures {
    private const val EXTRA_BILIBILI_UPI = "uploaderId="

    fun qqAccountActionsAvailable(): Boolean = ProviderAccounts.cookie(MusicProviderId.QQ).isNotBlank()

    suspend fun vipBadge(provider: MusicProviderId): String? = withContext(Dispatchers.IO) {
        runCatching {
            when (provider) {
                MusicProviderId.QQ -> QqAccountActions.vipLabel().takeIf { it.isNotBlank() }
                MusicProviderId.BILIBILI -> biliVipLabel()
                MusicProviderId.KUGOU -> {
                    val info = KugouLiteRuntime.client.vipStatus(force = false)
                    val date = if (info.expiresEpochSec > 0L) {
                        runCatching {
                            SimpleDateFormat("MM-dd", Locale.getDefault())
                                .format(Date(info.expiresEpochSec * 1000L))
                        }.getOrNull()
                    } else null
                    when {
                        info.superVip -> "SVIP" + (date?.let { d -> " · ${d}到期" } ?: "")
                        info.isVip -> "VIP" + (date?.let { d -> " · ${d}到期" } ?: "")
                        else -> null
                    }
                }
                MusicProviderId.KUWO -> {
                    val acc = ProviderAccounts.account(MusicProviderId.KUWO) ?: return@runCatching null
                    if (acc.extra.contains("vip=1")) "VIP" else null
                }
                MusicProviderId.BODIAN -> null
                MusicProviderId.NETEASE -> null
            }
        }.getOrNull()
    }

    private fun biliVipLabel(): String? {
        val cookie = ProviderAccounts.cookie(MusicProviderId.BILIBILI)
        if (cookie.isBlank()) return null
        val json = runCatching {
            com.milu.music.providers.playback.ProviderHttp.getJson(
                "https://api.bilibili.com/x/web-interface/nav",
                emptyMap(),
                mapOf(
                    "Cookie" to cookie,
                    "Referer" to "https://www.bilibili.com/",
                    "User-Agent" to com.milu.music.providers.playback.ProviderHttp.USER_AGENT,
                ),
            )
        }.getOrNull() ?: return null
        val data = json.optJSONObject("data") ?: return null
        if (!data.optBoolean("isLogin", false) && data.optLong("mid", 0L) <= 0L) return null
        if (data.optInt("vipStatus", 0) != 1) return null
        return data.optJSONObject("vip_label")?.optString("text").orEmpty().ifBlank {
            if (data.optInt("vipType", 0) == 2) "年度大会员" else "大会员"
        }
    }

    /** Whether a platform-level "like / favorite" action makes sense for this track. */
    fun supportsCloudFavorite(trackUri: String): Boolean {
        val ref = parseProviderMediaUri(trackUri) ?: return false
        return when (ref) {
            is ProviderMediaRef.Qq -> qqAccountActionsAvailable()
            is ProviderMediaRef.Kugou -> ProviderAccounts.account(MusicProviderId.KUGOU) != null
            is ProviderMediaRef.Bilibili -> false // Bilibili offers favorite-folder picker instead
            else -> false
        }
    }

    fun supportsCloudPlaylists(trackUri: String): Boolean {
        val ref = parseProviderMediaUri(trackUri) ?: return false
        return when (ref) {
            is ProviderMediaRef.Qq -> qqAccountActionsAvailable()
            is ProviderMediaRef.Kugou -> ProviderAccounts.account(MusicProviderId.KUGOU) != null
            is ProviderMediaRef.Bilibili -> BilibiliFavoriteClient.isLogin()
            else -> false
        }
    }

    suspend fun isCloudLiked(trackUri: String): Boolean = withContext(Dispatchers.IO) {
        when (val ref = parseProviderMediaUri(trackUri)) {
            is ProviderMediaRef.Qq -> runCatching { QqAccountActions.isLikedStrict(ref.id.mid) }.getOrDefault(false)
            is ProviderMediaRef.Kugou -> runCatching { KugouLiteRuntime.client.isLiked(ref.id.hash) }.getOrDefault(false)
            else -> false
        }
    }

    suspend fun setCloudLiked(trackUri: String, liked: Boolean): Result<Unit> = runCatching {
        withContext(Dispatchers.IO) {
            when (val ref = parseProviderMediaUri(trackUri)) {
                is ProviderMediaRef.Qq -> QqAccountActions.setLiked(ref.id.mid, liked)
                is ProviderMediaRef.Kugou -> KugouLiteRuntime.client.setLiked(ref.id.hash, liked)
                else -> throw IllegalArgumentException("Unsupported provider")
            }
        }
    }

    suspend fun cloudPlaylistOptions(trackUri: String): List<PlatformPlaylistOption> = withContext(Dispatchers.IO) {
        when (val ref = parseProviderMediaUri(trackUri)) {
            is ProviderMediaRef.Qq -> QqAccountActions.writableDirectories()
                .filter { it.dirId != 201 }
                .map { PlatformPlaylistOption("dir:${it.dirId}", it.title, "QQ音乐歌单") }
            is ProviderMediaRef.Kugou -> KugouLiteRuntime.client.cloudLists()
                .map { PlatformPlaylistOption("kglist:${it.listId}", it.title, "酷狗云歌单") }
            is ProviderMediaRef.Bilibili -> BilibiliFavoriteClient.folders()
                .map { PlatformPlaylistOption("bifav:${it.id}", it.title, "B站收藏夹") }
            else -> emptyList()
        }
    }

    suspend fun addToCloudPlaylist(trackUri: String, optionKey: String): Result<Unit> = runCatching {
        withContext(Dispatchers.IO) {
            val ref = parseProviderMediaUri(trackUri) ?: throw IllegalArgumentException("Unsupported URI")
            when {
                optionKey.startsWith("dir:") && ref is ProviderMediaRef.Qq -> {
                    val dirId = optionKey.removePrefix("dir:").toInt()
                    QqAccountActions.addToDirectory(ref.id.mid, dirId)
                }
                optionKey.startsWith("kglist:") && ref is ProviderMediaRef.Kugou -> {
                    val listId = optionKey.removePrefix("kglist:").toLong()
                    KugouLiteRuntime.client.addToList(listId, ref.id.hash, true)
                }
                optionKey.startsWith("bifav:") && ref is ProviderMediaRef.Bilibili -> {
                    val folderId = optionKey.removePrefix("bifav:").toLong()
                    val bvid = ref.ref.videoId.value
                    BilibiliFavoriteClient.setFavorited(bvid, folderId, true)
                }
                else -> throw IllegalArgumentException("Mismatched playlist option")
            }
        }
    }

    /** For Bilibili tracks, returns a label for the UP主 so callers can search by UP主 name. */
    fun bilibiliUploaderLabel(trackUri: String): String? {
        val ref = parseProviderMediaUri(trackUri) as? ProviderMediaRef.Bilibili ?: return null
        val cached = ProviderTrackRegistry.find(trackUri)?.artists?.firstOrNull { it.isNotBlank() }
        return cached
    }

    suspend fun resolveQqAlbumMid(trackUri: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        val ref = parseProviderMediaUri(trackUri) as? ProviderMediaRef.Qq ?: return@withContext null
        val qq = com.milu.music.providers.playback.ProviderPlayback.provider(MusicProviderId.QQ)
        if (qq is com.milu.music.providers.qq.QqWebClient) {
            val cached = qq.catalogIdsFor(ref.id.mid)
            if (cached != null && cached.first.isNotBlank()) {
                val info = runCatching { qq.albumInfo(cached.first) }.getOrNull()
                return@withContext cached.first to (info?.first ?: cached.first)
            }
            // Fallback: fetch detail for album mid.
            val infoJson = runCatching { qq.lxTrack(ref.id.mid) }.getOrNull()
            val albumMid = infoJson?.albumMid.orEmpty()
            if (albumMid.isNotBlank()) {
                val info = runCatching { qq.albumInfo(albumMid) }.getOrNull()
                return@withContext albumMid to (info?.first ?: infoJson?.album.orEmpty())
            }
        }
        null
    }

    suspend fun resolveQqSingerMid(trackUri: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        val ref = parseProviderMediaUri(trackUri) as? ProviderMediaRef.Qq ?: return@withContext null
        val qq = com.milu.music.providers.playback.ProviderPlayback.provider(MusicProviderId.QQ) as? com.milu.music.providers.qq.QqWebClient
            ?: return@withContext null
        val cached = qq.catalogIdsFor(ref.id.mid)
        if (cached != null && cached.second.isNotBlank()) {
            val name = runCatching { qq.singerName(cached.second) }.getOrNull().orEmpty()
                .ifBlank { cached.second }
            return@withContext cached.second to name
        }
        null
    }

    /** Web URL for sharing an online track on its origin platform. */
    fun shareUrl(trackUri: String): String? {
        val ref = parseProviderMediaUri(trackUri) ?: return null
        return when (ref) {
            is ProviderMediaRef.Qq -> "https://y.qq.com/n/ryqq/songDetail/${ref.id.mid}"
            is ProviderMediaRef.Kugou -> "https://www.kugou.com/song/#hash=${ref.id.hash}"
            is ProviderMediaRef.Kuwo -> "https://www.kuwo.cn/play_detail/${ref.id.id}"
            is ProviderMediaRef.Bodian -> "https://www.kuwo.cn/play_detail/${ref.id.id}"
            is ProviderMediaRef.Bilibili -> "https://www.bilibili.com/video/${ref.ref.videoId.value}?p=${ref.ref.page}"
        }
    }
}
