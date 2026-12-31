// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers

import com.milu.music.providers.bilibili.parseBilibiliVideoTracks
import com.milu.music.providers.bodian.parseBodianTrack
import com.milu.music.providers.kugou.parseKugouTracks
import com.milu.music.providers.kuwo.normalizeKuwoImage
import com.milu.music.providers.kuwo.parseKuwoTrack
import com.milu.music.providers.playback.ProviderArtworkRegistry
import com.milu.music.providers.playback.ProviderTrackRegistry
import com.milu.music.providers.playback.providerPlaylist
import com.milu.music.providers.playback.providerPlaylistArtworkKey
import com.milu.music.providers.qq.parseQqChartGroups
import com.milu.music.providers.qq.parseQqRecommendedPlaylists
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure parser tests for the provider home/discover feeds ported from AliveSmusic / AuraPlayer. */
class ProviderFeedParsersTest {
    @Test fun stripsTranslatedChineseTitleSuffix() {
        assertEquals("Shape of You", stripTranslatedTitleSuffix("Shape of You (你的形状)"))
        assertEquals("Shape of You", stripTranslatedTitleSuffix("Shape of You（你的形状）"))
        assertEquals("Hello (Live)", stripTranslatedTitleSuffix("Hello (Live)"))
        assertEquals("夜曲 (周杰伦)", stripTranslatedTitleSuffix("夜曲 (周杰伦)"))
        assertEquals("晴天 (Live)", stripTranslatedTitleSuffix("晴天 (Live)"))
        assertEquals("Hi", stripTranslatedTitleSuffix("Hi"))
    }

    @Test fun picksOriginalTitleBeforeLocalizedName() {
        val row = JSONObject("""{"ORINAME":"Shape of You","SONGNAME":"Shape of You (你的形状)","name":"Shape of You (你的形状)"}""")
        assertEquals("Shape of You", pickOriginalTitle(row))
        val fallback = JSONObject("""{"ORINAME":"","name":"夜曲"}""")
        assertEquals("夜曲", pickOriginalTitle(fallback))
    }

    @Test fun parsesBilibiliVideoFeed() {
        val json = JSONObject(
            """
            {"list":[
              {"bvid":"BV1aa411c7mA","title":"<em>标题</em>&amp;测试","owner":{"name":"UP"},"pic":"//i0.hdslb.com/bfs/archive/x.jpg","duration":125,"tname":"音乐"},
              {"bvid":"not-a-bv","title":"ignored"},
              {"bvid":"BV1bb411c7mB","title":"第二","owner":{"name":"UP2"},"pic":"http://i0.hdslb.com/bfs/archive/y.jpg","duration":60,"typename":"知识"}
            ]}
            """.trimIndent(),
        )
        val tracks = parseBilibiliVideoTracks(json)
        assertEquals(2, tracks.size)
        assertEquals("bilibili://video/BV1aa411c7mA/1", tracks[0].contentUri)
        assertEquals("标题&测试", tracks[0].title)
        assertEquals("UP", tracks[0].artist)
        assertEquals(125_000L, tracks[0].durationMs)
        assertEquals("音乐", ProviderTrackRegistry.find(tracks[0].contentUri)?.category)
        assertEquals(
            "https://i0.hdslb.com/bfs/archive/x.jpg@960w_540h_1c.webp",
            ProviderArtworkRegistry.find(tracks[0].contentUri)?.url,
        )
        assertEquals("bilibili://video/BV1bb411c7mB/1", tracks[1].contentUri)
        assertEquals("知识", ProviderTrackRegistry.find(tracks[1].contentUri)?.category)
        assertEquals(
            "https://i0.hdslb.com/bfs/archive/y.jpg@960w_540h_1c.webp",
            ProviderArtworkRegistry.find(tracks[1].contentUri)?.url,
        )
    }

    @Test fun parsesQqChartGroupsAndPlaylists() {
        val groupsJson = JSONObject(
            """
            {"group":[
              {"groupName":"巅峰榜","toplist":[
                {"topId":4,"period":"2026-12-31","title":"巅峰热歌榜","headPicUrl":"http://y.qq.com/x.jpg","totalNum":100,"updateTips":"刚刚更新","song":[{"title":"A","singerName":"B"}]},
                {"topId":0,"period":"2026-12-31","title":"bad"}
              ]},
              {"groupName":"空","toplist":[]}
            ]}
            """.trimIndent(),
        )
        val groups = parseQqChartGroups(groupsJson)
        assertEquals(1, groups.size)
        assertEquals("巅峰榜", groups[0].name)
        val chart = groups[0].charts.single()
        assertEquals("chart:4:2026-12-31", chart.playlist.stableId)
        assertEquals("巅峰热歌榜", chart.playlist.title)
        assertEquals("https://y.qq.com/x.jpg", chart.playlist.artworkUrl)
        assertEquals(100, chart.playlist.trackCount)
        assertEquals("刚刚更新", chart.playlist.subtitle)
        assertEquals(
            "https://y.qq.com/x.jpg",
            ProviderArtworkRegistry.find(
                providerPlaylistArtworkKey(MusicProviderId.QQ, "chart:4:2026-12-31"),
            )?.url,
        )

        val playlistsJson = JSONObject(
            """
            {"code":0,"data":{"list":[
              {"dissid":"12345","dissname":"歌单A","songnum":20,"imgurl":"http://qpic.y.qq.com/a.jpg"},
              {"dissid":"0","dissname":"bad"}
            ]}}
            """.trimIndent(),
        )
        val playlists = parseQqRecommendedPlaylists(playlistsJson)
        assertEquals(1, playlists.size)
        assertEquals("diss:12345", playlists[0].stableId)
        assertEquals("歌单A", playlists[0].title)
        assertEquals(20, playlists[0].trackCount)
        assertEquals("https://qpic.y.qq.com/a.jpg", playlists[0].artworkUrl)
    }

    @Test fun parsesKugouMobileTracks() {
        val items = JSONArray(
            """
            [
              {"hash":"B3A52A7A958BF0AED0EBFBA2E9A818B7","filename":"歌手 - 歌曲","duration":240,"album_sizable_cover":"http://imge.kugou.com/{size}/x.jpg","album_name":"专辑"},
              {"hash":"nothex","filename":"ignored"},
              {"audio_info":{"hash":"0123456789abcdef0123456789abcdef"},"songname":"单曲","singername":"歌手B","timelen":180000,"trans_param":{"union_cover":"http://x/{size}.jpg"}}
            ]
            """.trimIndent(),
        )
        val tracks = parseKugouTracks(items)
        assertEquals(2, tracks.size)
        assertEquals("kugou://track/b3a52a7a958bf0aed0ebfba2e9a818b7", tracks[0].contentUri)
        assertEquals("歌曲", tracks[0].title)
        assertEquals("歌手", tracks[0].artist)
        assertEquals("专辑", tracks[0].album)
        assertEquals(240_000L, tracks[0].durationMs)
        assertEquals(
            "https://imge.kugou.com/400/x.jpg",
            ProviderArtworkRegistry.find(tracks[0].contentUri)?.url,
        )
        assertEquals("kugou://track/0123456789abcdef0123456789abcdef", tracks[1].contentUri)
        assertEquals("单曲", tracks[1].title)
        assertEquals("歌手B", tracks[1].artist)
        assertEquals(180_000L, tracks[1].durationMs)
        assertEquals(
            "https://x/400.jpg",
            ProviderArtworkRegistry.find(tracks[1].contentUri)?.url,
        )
    }

    @Test fun parsesKuwoTrackAndNormalizesImages() {
        val row = JSONObject(
            """
            {"MUSICRID":"MUSIC_350122583","ORINAME":"Shape of You","SONGNAME":"Shape of You (你的形状)","ARTIST":"Ed Sheeran","ALBUM":"Divide","DURATION":"233","web_albumpic_short":"120/abc.jpg"}
            """.trimIndent(),
        )
        val track = parseKuwoTrack(row)
        assertNotNull(track)
        track!!
        assertEquals("kuwo://track/350122583", track.contentUri)
        assertEquals("Shape of You", track.title)
        assertEquals("Ed Sheeran", track.artist)
        assertEquals("Divide", track.album)
        assertEquals(233_000L, track.durationMs)
        assertEquals(
            "https://img1.kuwo.cn/star/albumcover/500/abc.jpg",
            ProviderArtworkRegistry.find(track.contentUri)?.url,
        )

        val fallback = parseKuwoTrack(JSONObject("""{"rid":"350122584","name":"夜曲","DURATION":"225"}"""))
        assertNotNull(fallback)
        assertEquals(
            "https://artistpicserver.kuwo.cn/pic.web?corp=kuwo&type=rid_pic&pictype=500&size=500&rid=350122584",
            ProviderArtworkRegistry.find(fallback!!.contentUri)?.url,
        )
        assertNull(parseKuwoTrack(JSONObject("""{"MUSICRID":"MUSIC_0","name":"bad"}""")))

        assertEquals(
            "https://img1.kuwo.cn/star/albumcover/500/a/b.jpg",
            normalizeKuwoImage("//img1.kwcdn.kuwo.cn/star/albumcover/{size}/a/b.jpg"),
        )
        assertEquals("https://img1.kuwo.cn/star/albumcover/500/c.jpg", normalizeKuwoImage("300/c.jpg"))
        assertEquals("", normalizeKuwoImage("  "))
    }

    @Test fun parsesBodianTracks() {
        val row = JSONObject(
            """
            {"musicId":"228908","originalName":"Shape of You","name":"Shape of You (你的形状)","artist":"Ed Sheeran","albumPic":"http://img.example/a.jpg","duration":233000,"album":"Divide"}
            """.trimIndent(),
        )
        val track = parseBodianTrack(row)
        assertNotNull(track)
        track!!
        assertEquals("bodian://track/228908", track.contentUri)
        assertEquals("Shape of You", track.title)
        assertEquals("Ed Sheeran", track.artist)
        assertEquals(233_000L, track.durationMs)
        assertEquals("Divide", track.album)
        assertEquals("https://img.example/a.jpg", ProviderArtworkRegistry.find(track.contentUri)?.url)

        val second = parseBodianTrack(
            JSONObject("""{"musicId":42,"name":"歌曲","artists":[{"name":"甲"},{"name":"乙"}],"duration":180}"""),
        )
        assertNotNull(second)
        assertEquals("bodian://track/42", second!!.contentUri)
        assertEquals("甲 / 乙", second.artist)
        assertEquals(180_000L, second.durationMs)
        assertNull(parseBodianTrack(JSONObject("""{"musicId":"0","name":"bad"}""")))
    }

    @Test fun buildsPlaylistCardAndRegistersArtwork() {
        val playlist = providerPlaylist(
            provider = MusicProviderId.KUWO,
            stableId = "pl:987654",
            title = " 歌单 ",
            artworkUrl = "//img.example/p.jpg",
            trackCount = 0,
            subtitle = " ",
        )
        assertEquals("歌单", playlist.title)
        assertEquals("https://img.example/p.jpg", playlist.artworkUrl)
        assertNull(playlist.trackCount)
        assertNull(playlist.subtitle)
        assertEquals(
            "https://img.example/p.jpg",
            ProviderArtworkRegistry.find(
                providerPlaylistArtworkKey(MusicProviderId.KUWO, "pl:987654"),
            )?.url,
        )
    }
}
