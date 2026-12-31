// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import com.milu.music.asmr.isPlayableRemoteTrack
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.bilibili.BilibiliRef
import com.milu.music.providers.bilibili.BilibiliVideoId
import com.milu.music.providers.bodian.BodianTrackRef
import com.milu.music.providers.kugou.KugouTrackId
import com.milu.music.providers.kuwo.KuwoTrackRef
import com.milu.music.providers.qq.QqTrackId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderMediaTest {
    @Test fun providerUrisRoundTrip() {
        val bilibili = ProviderMediaRef.Bilibili(BilibiliRef(BilibiliVideoId.parse("BV1aa411c7mA")!!, 2))
        assertEquals("bilibili://video/BV1aa411c7mA/2", bilibili.uri)
        assertEquals(bilibili, parseProviderMediaUri(bilibili.uri))

        val qq = ProviderMediaRef.Qq(QqTrackId("0039MnYb0qxYhV"))
        assertEquals("qq://track/0039MnYb0qxYhV", qq.uri)
        assertEquals(qq, parseProviderMediaUri(qq.uri))

        val kugou = ProviderMediaRef.Kugou(KugouTrackId("B3A52A7A958BF0AED0EBFBA2E9A818B7"))
        assertEquals("kugou://track/b3a52a7a958bf0aed0ebfba2e9a818b7", kugou.uri)
        assertEquals(kugou, parseProviderMediaUri(kugou.uri))

        val kuwo = ProviderMediaRef.Kuwo(KuwoTrackRef("350122583"))
        assertEquals("kuwo://track/350122583", kuwo.uri)
        assertEquals(kuwo, parseProviderMediaUri(kuwo.uri))

        val bodian = ProviderMediaRef.Bodian(BodianTrackRef("228908"))
        assertEquals("bodian://track/228908", bodian.uri)
        assertEquals(bodian, parseProviderMediaUri(bodian.uri))
    }

    @Test fun rejectsMalformedAndUnsupportedUris() {
        val invalid = listOf(
            "", "unknown://track/123456789012", "melox://song/1", "asmr://track/1/x",
            "qq://track/", "qq://track/a b", "qq://track/a/b", "qq:track:abc",
            "kugou://track/xyz", "kugou://track/1234", "kugou://track/ABCDEF01?x=1",
            "kuwo://track/0", "kuwo://track/abc", "bodian://track/0",
            "bilibili://video/BV1aa411c7mA/0", "https://www.bilibili.com/video/BV1aa411c7mA",
        )
        for (uri in invalid) assertNull(uri, parseProviderMediaUri(uri))
    }

    @Test fun playableRemoteTrackIncludesAllProviders() {
        assertTrue("bilibili://video/BV1aa411c7mA/1".isPlayableRemoteTrack())
        assertTrue("qq://track/0039MnYb0qxYhV".isPlayableRemoteTrack())
        assertTrue("kugou://track/b3a52a7a958bf0aed0ebfba2e9a818b7".isPlayableRemoteTrack())
        assertTrue("kuwo://track/350122583".isPlayableRemoteTrack())
        assertTrue("bodian://track/228908".isPlayableRemoteTrack())
        assertTrue("melox://song/123".isPlayableRemoteTrack())
        assertFalse("unknown://track/123456789012".isPlayableRemoteTrack())
        assertFalse("content://media/external/audio/media/1".isPlayableRemoteTrack())
    }

    @Test fun cacheKeysAndStableIdsAreDeterministicAndDistinct() {
        val first = "kuwo://track/350122583"
        val second = "kuwo://track/350122584"
        assertEquals("kuwo:350122583", providerMediaCacheKey(first))
        assertNotEquals(providerMediaCacheKey(first), providerMediaCacheKey(second))
        assertNull(providerMediaCacheKey("unknown://track/123456789012"))
        val id = providerMediaStableId(first)
        assertEquals(id, providerMediaStableId(first))
        assertTrue(id < 0L)
        assertNotEquals(id, providerMediaStableId(second))
    }

    @Test fun providerTrackCarriesStableIdentityAndArtwork() {
        val uri = "qq://track/0042rlGx2WHBrG"
        val track = providerTrack(
            contentUri = uri,
            title = "  Sample Track  ",
            artist = " Artist ",
            album = "",
            durationMs = 123_000L,
            artworkUrl = "http://y.qq.com/cover.jpg",
            artworkHeaders = mapOf("Referer" to "https://y.qq.com/"),
        )
        assertEquals(providerMediaStableId(uri), track.id)
        assertEquals(uri, track.contentUri)
        assertEquals("Sample Track", track.title)
        assertEquals("Artist", track.artist)
        assertNull(track.album)
        assertEquals("sample track", track.titleSortKey)
        assertEquals("#", track.titleSectionKey)
        assertEquals(123_000L, track.durationMs)
        val artwork = ProviderArtworkRegistry.find(uri)
        assertNotNull(artwork)
        assertEquals("https://y.qq.com/cover.jpg", artwork?.url)
        assertEquals("https://y.qq.com/", artwork?.headers?.get("Referer"))
    }

    @Test fun imageUrlNormalizationOnlyAcceptsHttp() {
        assertEquals("https://a.example/x.jpg", normalizeProviderImageUrl("//a.example/x.jpg"))
        assertEquals("https://a.example/x.jpg", normalizeProviderImageUrl("http://a.example/x.jpg"))
        assertEquals("https://a.example/x.jpg", normalizeProviderImageUrl(" https://a.example/x.jpg "))
        assertNull(normalizeProviderImageUrl(""))
        assertNull(normalizeProviderImageUrl("file:///etc/passwd"))
        assertNull(normalizeProviderImageUrl("data:image/png;base64,AAAA"))
    }

    @Test fun registersTrackMetadataForLxFallback() {
        val uri = "kugou://track/abcdef0123456789"
        providerTrack(
            contentUri = uri,
            title = "Song",
            artist = "A / B",
            album = "Album",
            durationMs = 200_000L,
        )
        val meta = ProviderTrackRegistry.find(uri)
        assertNotNull(meta)
        assertEquals("Song", meta?.title)
        assertEquals(listOf("A", "B"), meta?.artists)
        assertEquals("Album", meta?.album)
        assertEquals(200_000L, meta?.durationMs)
        ProviderTrackRegistry.register("melox://song/1", "x", "y", null, 1L)
        assertNull(ProviderTrackRegistry.find("melox://song/1"))
    }

    @Test fun registryIgnoresUnsafeArtworkUrls() {
        val uri = "kugou://track/0123456789abcdef"
        ProviderArtworkRegistry.register(uri, "javascript:alert(1)")
        assertNull(ProviderArtworkRegistry.find(uri))
        ProviderArtworkRegistry.register(uri, "https://img.example/cover.jpg")
        assertEquals(MusicProviderId.KUGOU, parseProviderMediaUri(uri)?.provider)
    }
}
