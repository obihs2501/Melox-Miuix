package com.lladlam.melox.core.network

import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.music.model.MusicPage
import org.json.JSONObject
import java.io.IOException

internal fun parseNeteaseWebSongs(json: JSONObject, page: Int, size: Int): MusicPage<SearchSong> {
    if (json.optInt("code") != 200) throw IOException("网易云搜索失败")
    val result = json.optJSONObject("result") ?: throw IOException("网易云搜索结果格式异常")
    val total = result.optLong("songCount", -1).takeIf { it >= 0 }
    val rows = result.optJSONArray("songs")
    if (rows == null && total != 0L) throw IOException("网易云未返回歌曲列表")
    val songs = buildList {
        for (index in 0 until (rows?.length() ?: 0)) {
            val song = rows?.optJSONObject(index) ?: continue
            val id = song.optLong("id")
            if (id <= 0) continue
            val artists = song.optJSONArray("artists") ?: song.optJSONArray("ar")
            val album = song.optJSONObject("album") ?: song.optJSONObject("al")
            val names = (0 until (artists?.length() ?: 0)).mapNotNull {
                artists?.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank)
            }
            add(SearchSong(id = id, name = song.optString("name"), artists = names.joinToString(" / "),
                artistId = artists?.optJSONObject(0)?.optLong("id")?.takeIf { it > 0 },
                album = album?.optString("name").orEmpty(), albumId = album?.optLong("id")?.takeIf { it > 0 },
                artworkUrl = album?.optString("picUrl")?.takeIf { it.isNotBlank() && it != "null" }?.replaceFirst("http://", "https://"),
                durationMs = neteaseSearchDurationMs(song)))
        }
    }
    if (songs.isEmpty() && (rows?.length() ?: 0) > 0) throw IOException("网易云未返回有效歌曲")
    return MusicPage(songs.distinctBy { it.id }, page, size, total,
        songs.isNotEmpty() && (total?.let { page.toLong() * size < it } ?: (songs.size >= size)))
}
