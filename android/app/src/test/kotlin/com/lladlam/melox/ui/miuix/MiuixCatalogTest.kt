package com.lladlam.melox.ui.miuix

import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.network.parseNeteaseWebSongs
import com.lladlam.melox.core.remoteconfig.MeloXRemoteConfigDefaults
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class MiuixCatalogTest {
    @Test fun webSongsAcceptMissingCoversAndLongIds() {
        val response = JSONObject("""{"code":200,"result":{"songCount":335,"songs":[
            {"id":2668397359,"name":"晴天","artists":[{"id":42,"name":"甲"},{"name":"乙"}],
             "album":{"id":17,"name":"专辑","picId":900},"duration":245000},
            {"id":2668397359,"name":"重复"},{"id":0}]}}""")
        val page = parseNeteaseWebSongs(response, 1, 20)
        val song = page.items.single()
        assertEquals(2668397359L, song.id)
        assertEquals("甲 / 乙", song.artists)
        assertEquals("专辑", song.album)
        assertEquals(245000L, song.durationMs)
        assertNull(song.artworkUrl)
        assertTrue(page.hasMore)
        assertFalse(parseNeteaseWebSongs(response, 17, 20).hasMore)
    }

    @Test fun compactSongsWorkWithoutTotal() {
        val response = JSONObject("""{"code":200,"result":{"songs":[{"id":7,"name":"歌曲","dt":2468,
            "ar":[{"name":"歌手"}],"al":{"picUrl":"http://p1.music.126.net/a.jpg"}}]}}""")
        val page = parseNeteaseWebSongs(response, 2, 1)
        assertEquals("歌手", page.items.single().artists)
        assertEquals(2468L, page.items.single().durationMs)
        assertEquals("https://p1.music.126.net/a.jpg", page.items.single().artworkUrl)
        assertTrue(page.hasMore)
        assertFalse(parseNeteaseWebSongs(response, 2, 20).hasMore)
    }

    @Test fun emptyResponseIsDistinctFromFailure() {
        val empty = parseNeteaseWebSongs(JSONObject("""{"code":200,"result":{"songCount":0}}"""), 1, 20)
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
        for (json in listOf("""{"code":403}""", """{"code":200}""", """{"code":200,"result":{"songs":[{}]}}""")) {
            assertThrows(IOException::class.java) { parseNeteaseWebSongs(JSONObject(json), 1, 20) }
        }
    }

    @Test fun kugouLiteIsFirstAlternativeToNetease() {
        val fallback = MeloXRemoteConfigDefaults.FallbackOrder.first { it != MusicSource.Netease.storageValue }
        assertEquals(MusicSource.KugouLite.storageValue, fallback)
    }
}
