package com.melox.player

import com.melox.player.ui.component.library.MAX_CLOUD_ARTWORK_BYTES
import com.melox.player.ui.component.library.MAX_CLOUD_ARTWORK_DIMENSION
import com.melox.player.ui.component.library.isAllowedCloudArtworkHost
import com.melox.player.ui.component.library.parseCloudArtworkUrl
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudArtworkUrlTest {
    @Test
    fun allowedCloudArtworkHostsAreLimitedToNetEaseMusicDomains() {
        assertTrue(isAllowedCloudArtworkHost("p1.music.126.net"))
        assertTrue(isAllowedCloudArtworkHost("P2.MUSIC.126.NET"))
        assertTrue(isAllowedCloudArtworkHost("music.126.net"))
        assertTrue(isAllowedCloudArtworkHost("m7.music.126.net"))
        assertTrue(isAllowedCloudArtworkHost("music.163.com"))
        assertTrue(isAllowedCloudArtworkHost("p1.music.163.com"))
        assertEquals(false, isAllowedCloudArtworkHost("evilmusic.126.net"))
        assertEquals(false, isAllowedCloudArtworkHost("p1.music.126.net.evil.com"))
        assertEquals(false, isAllowedCloudArtworkHost("127.0.0.1"))
        assertEquals(false, isAllowedCloudArtworkHost("localhost"))
        assertEquals(false, isAllowedCloudArtworkHost(""))
    }

    @Test
    fun cloudArtworkUrlsRequireHttpsAndAnAllowedHost() {
        assertNotNull(parseCloudArtworkUrl("https://p1.music.126.net/a.jpg?param=300y300"))
        assertNotNull(parseCloudArtworkUrl("https://P2.MUSIC.126.NET/b.png"))
        assertNotNull(parseCloudArtworkUrl("https://music.163.com/c.jpg"))
        assertNotNull(parseCloudArtworkUrl("https://p1.music.126.net:443/c.jpg"))
        assertNull(parseCloudArtworkUrl("http://p1.music.126.net/a.jpg"))
        assertNull(parseCloudArtworkUrl("https://p1.music.126.net.evil.com/a.jpg"))
        assertNull(parseCloudArtworkUrl("https://evilmusic.126.net/a.jpg"))
        assertNull(parseCloudArtworkUrl("https://evil.com/a.jpg"))
        assertNull(parseCloudArtworkUrl("https://user:pw@p1.music.126.net/a.jpg"))
        assertNull(parseCloudArtworkUrl("https://p1.music.126.net:8443/a.jpg"))
        assertNull(parseCloudArtworkUrl("https://127.0.0.1/a.jpg"))
        assertNull(parseCloudArtworkUrl("/relative.jpg"))
        assertNull(parseCloudArtworkUrl("https://p1.music.126.net/a b.jpg"))
        assertNull(parseCloudArtworkUrl(""))
    }

    @Test
    fun redirectLocationsAreRevalidatedAgainstTheSameRules() {
        val base = URI("https://p1.music.126.net/a.jpg")
        assertEquals(
            "https://p2.music.126.net/b.jpg",
            parseCloudArtworkUrl("https://p2.music.126.net/b.jpg", base)?.toString(),
        )
        assertEquals(
            "https://p1.music.126.net/b.jpg",
            parseCloudArtworkUrl("/b.jpg", base)?.toString(),
        )
        assertNull(parseCloudArtworkUrl("http://p2.music.126.net/b.jpg", base))
        assertNull(parseCloudArtworkUrl("//evil.com/b.jpg", base))
        assertNull(parseCloudArtworkUrl("https://p1.music.126.net.evil.com/b.jpg", base))
    }

    @Test
    fun cloudArtworkLimitsAreBounded() {
        assertTrue(MAX_CLOUD_ARTWORK_BYTES in 1L..(10L * 1024L * 1024L))
        assertTrue(MAX_CLOUD_ARTWORK_DIMENSION in 1..16_384)
    }
}
