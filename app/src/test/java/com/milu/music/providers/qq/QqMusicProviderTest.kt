package com.milu.music.providers.qq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QqMusicProviderTest {
    @Test fun parsesOfficialTrackAndPlaylistUrls() {
        assertEquals("001Abc_9", QqLinkParser.track("https://y.qq.com/n/ryqq/songDetail/001Abc_9")?.mid)
        assertEquals("123456", QqLinkParser.playlist("https://y.qq.com/n/ryqq/playlist/123456")?.dissId)
        assertEquals("4567", QqLinkParser.playlist("https://c.y.qq.com/base/fcgi-bin/u?dissid=4567")?.dissId)
    }

    @Test fun rejectsNonOfficialOrAmbiguousLinks() {
        assertNull(QqLinkParser.track("http://y.qq.com/n/ryqq/songDetail/abc"))
        assertNull(QqLinkParser.track("https://evil.example/n/ryqq/songDetail/abc"))
        assertNull(QqLinkParser.playlist("https://y.qq.com.evil.example/playlist/12"))
        assertNull(QqLinkParser.track("https://y.qq.com/n/ryqq/songDetail/a%2Fb"))
        assertNull(QqLinkParser.track("https://u.y.qq.com/cgi-bin/mid=abc"))
    }

    @Test fun stableIdsPreserveOpaqueProviderIdentity() {
        assertEquals("qq:track:001Abc", QqTrackId("001Abc").stableId)
        assertEquals("qq:playlist:000123", QqPlaylistId("000123").stableId)
        assertTrue(QqTrackId("001Abc").officialUri().endsWith("/001Abc"))
    }

    @Test fun injectedHandoffBuildsNoNetworkRequests() {
        val provider = QqMusicProvider(object : QqMusicHandoff {
            override fun searchUri(query: String) = "search:$query"
            override fun accountUri() = "account"
        })
        assertEquals("search:a b", provider.searchUri(" a b "))
        assertEquals("account", provider.accountUri())
        assertFalse(provider.capabilities.search)
        assertFalse(provider.capabilities.pastedLinks)
        assertFalse(provider.capabilities.account)
        assertTrue(provider.unavailableSearch().items.isEmpty())
    }
}
