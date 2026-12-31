package com.milu.music.providers.kugou

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouMusicProviderTest {
    @Test fun parsesOfficialSongFragmentAndCollectionLink() {
        val track = KugouLinkParser.track("https://www.kugou.com/song/#hash=abcdef123456&album_audio_id=9988")
        assertEquals("abcdef123456", track?.hash)
        assertEquals("9988", track?.albumAudioId)
        assertEquals("collection_3_123_4", KugouLinkParser.playlist("https://www.kugou.com/playlist/collection_3_123_4")?.globalCollectionId)
    }

    @Test fun parsesCollectionQueryAndHandlesMalformedInput() {
        assertEquals("new_collection_9_1000_2000", KugouLinkParser.playlist("https://www.kugou.com/yy/?global_collection_id=new_collection_9_1000_2000")?.globalCollectionId)
        assertNull(KugouLinkParser.track("https://m.kugou.com/song/#hash=abcdef123456"))
        assertNull(KugouLinkParser.track("https://evil.example/song/#hash=abcdef123456"))
        assertNull(KugouLinkParser.track("http://www.kugou.com/song/#hash=abcdef123456"))
        assertNull(KugouLinkParser.playlist("https://kugou.com/playlist/bad%2Fpath"))
        assertNull(KugouLinkParser.track("https://www.kugou.com/song/#hash=bad"))
    }

    @Test fun stableIdsPreserveHashAndCollectionIdentity() {
        assertEquals("kugou:track:abcdef123456:9988", KugouTrackId("abcdef123456", "9988").stableId)
        assertEquals("kugou:playlist:collection_3_123_4", KugouPlaylistId("collection_3_123_4").stableId)
        assertTrue(KugouTrackId("abcdef123456").officialUri().contains("hash=abcdef123456"))
    }

    @Test fun injectedHandoffIsDistinctFromCatalogPlayback() {
        val provider = KugouMusicProvider(object : KugouMusicHandoff {
            override fun searchUri(query: String) = "search:$query"
            override fun accountUri() = "account"
        })
        assertEquals("search:test", provider.searchUri(" test "))
        assertEquals("account", provider.accountUri())
        assertFalse(provider.capabilities.search)
        assertFalse(provider.capabilities.pastedLinks)
        assertFalse(provider.capabilities.account)
        assertTrue(provider.unavailableSearch().items.isEmpty())
        assertTrue(provider.unavailablePlaylists().items.isEmpty())
    }
}
