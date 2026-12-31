// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.bilibili

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliProviderTest {
    @Test fun stableRefsNormalizePrefixButPreserveBvPayloadCaseAndPart() {
        val first = BilibiliRef(id("bV1aa411c7mA"))
        val second = first.copy(page = 2)
        assertEquals("bilibili://video/BV1aa411c7mA/1", first.stableKey)
        assertEquals(first, BilibiliRef.fromStableKey(first.stableKey))
        assertEquals(second, BilibiliRef.fromStableKey(second.stableKey))
        assertNotEquals(first.stableKey, second.stableKey)
        assertNotEquals(first.stableKey, BilibiliRef(id("BV1aa411c7ma")).stableKey)
        assertEquals("bilibili://video/av42/1", BilibiliRef(id("AV00042")).stableKey)
        for (bad in listOf(
            "bilibili://video/av0042/1", "bilibili://video/av42/01", "bilibili://video/av42/0",
            "bilibili://video/av42/1?x=y", "bilibili://video/av42/1/2", "https://www.bilibili.com/video/av42",
        )) assertNull(bad, BilibiliRef.fromStableKey(bad))
    }

    @Test fun parsesVideoLinksAndEmitsOnlyOfficialHandoffUris() {
        val ref = BilibiliRef(id(), 2)
        assertEquals(ref.copy(page = 1), BilibiliLinkParser.parse("  $BV  "))
        assertEquals(ref, BilibiliLinkParser.parse("http://m.bilibili.com/video/$BV/?p=2&share_source=x#other"))
        assertEquals(ref, BilibiliLinkParser.parse("www.bilibili.com/video/$BV?p=2"))
        assertEquals(ref, BilibiliLinkParser.parse("//www.bilibili.com/video/$BV?p=2"))
        assertEquals(ref, BilibiliLinkParser.parse("【合成样本】 https://www.bilibili.com/video/$BV?p=2。"))
        assertEquals("https://www.bilibili.com/video/$BV?p=2", ref.handoffUri)
        assertEquals("https://www.bilibili.com/video/av42", BilibiliLinkParser.parse("AV00042")?.handoffUri)
        assertEquals(BilibiliRef(id("av42"), 3), BilibiliLinkParser.parse("https://www.bilibili.com/video/av42?p=3"))
        assertEquals(BilibiliShortLink("FixtureA"), BilibiliLinkParser.parse("https://b23.tv/FixtureA?from=share"))
        assertEquals("https://b23.tv/FixtureA", BilibiliShortLink("FixtureA").handoffUri)
    }

    @Test fun rejectsSpoofedUnrelatedOrAmbiguousLinks() {
        val inputs = listOf(
            "https://example.invalid/video/$BV", "https://www.bilibili.com.example.invalid/video/$BV",
            "https://www.bilibili.com@example.invalid/video/$BV", "https://user@www.bilibili.com/video/$BV",
            "https://www.bilibili.com:443/video/$BV", "https://www.bilibili.com/other/$BV",
            "https://www.bilibili.com/video/$BV/extra", "ftp://www.bilibili.com/video/$BV",
            "https://www.bilibili.com/video/$BV?p=0", "https://www.bilibili.com/video/$BV?p=9999999999999999",
            "https://www.bilibili.com/video/$BV?p=2&p=3", "https://b23.tv/FixtureA/more",
            "https://example.invalid/ https://www.bilibili.com/video/$BV", "prefix${BV}suffix",
            "BV12345678", "av0", "av9223372036854775808",
        )
        for (input in inputs) assertNull(input, BilibiliLinkParser.parse(input))
    }

    @Test fun searchMapsAndDeduplicatesSyntheticMetadata() {
        val client = BilibiliProviderClient(object : BilibiliMetadataTransport {
            override fun searchVideos(keyword: String, page: Int, pageSize: Int): BilibiliMetadataPage {
                assertEquals("合成 & test", keyword)
                assertEquals(1, page)
                assertEquals(50, pageSize)
                val valid = fixture().copy(
                    title = "<em class=\"keyword\">合成</em> &amp; &lt;test&gt;​",
                    uploader = " Example ", uploaderId = 99, coverUrl = "//covers.example.invalid/test.jpg",
                    durationText = "1:02:03", description = "-",
                )
                return BilibiliMetadataPage(listOf(valid, valid, fixture("not-bv")), 2, 55)
            }
            override fun videoDetail(videoId: BilibiliVideoId): BilibiliMetadataVideo = error("Unexpected detail")
        })
        val page = client.search("  合成 & test  ", 0, 100)
        assertEquals(1, page.page)
        assertEquals(55, page.total)
        assertTrue(page.hasMore)
        val item = page.items.single()
        assertEquals(BilibiliRef(id()), item.ref)
        assertEquals("合成 & <test>", item.title)
        assertEquals("Example", item.uploader)
        assertEquals(99L, item.uploaderId)
        assertEquals("https://covers.example.invalid/test.jpg", item.coverUrl)
        assertEquals(3_723_000L, item.durationMs)
        assertEquals("", item.description)
        assertEquals(emptyList<BilibiliPart>(), item.parts)
    }

    @Test fun detailMapsExactPartAndCanonicalizesAvAlias() {
        val ref = BilibiliRef(id("av42"), 2)
        val client = detailClient {
            assertEquals(ref.videoId, it)
            fixture().copy(aid = 42, cid = 100, durationSeconds = 155, parts = listOf(
                BilibiliMetadataPart(102, 2, "Second &amp; last", 95),
                BilibiliMetadataPart(100, 1, "First", 60),
                BilibiliMetadataPart(0, 3, "Invalid CID", 0),
            ))
        }
        val detail = client.detail(ref)
        assertEquals(id(), detail.id)
        assertEquals(155_000L, detail.durationMs)
        assertEquals(listOf(1, 2), detail.parts.map { it.page })
        assertEquals(BilibiliPart(102, 2, "Second & last", 95_000), client.resolvePart(ref))
        assertEquals(102L, client.resolveCid(ref))
        assertEquals("https://www.bilibili.com/video/$BV?p=2", detail.ref.copy(page = ref.page).handoffUri)
        expectIo("BILIBILI_PART_NOT_FOUND") { client.resolvePart(ref.copy(page = 3)) }
    }

    @Test fun firstPartCanUseTopLevelCidButNeverFallbackForMissingPart() {
        val client = detailClient { fixture().copy(cid = 100, title = "", durationText = "1:xx:02", coverUrl = "file:///x") }
        val ref = BilibiliRef(id())
        val video = client.detail(ref)
        assertEquals(BV, video.title)
        assertEquals(0L, video.durationMs)
        assertNull(video.coverUrl)
        assertEquals(100L, client.resolveCid(ref))
        expectIo("BILIBILI_PART_NOT_FOUND") { client.resolveCid(ref.copy(page = 2)) }
        expectIo("BILIBILI_PART_NOT_FOUND") { detailClient { fixture() }.resolveCid(ref) }
    }

    @Test fun metadataErrorsPropagateAndBlankSearchDoesNotCallTransport() {
        val ref = BilibiliRef(id())
        expectIo("BILIBILI_BAD_METADATA") { detailClient { fixture("not-bv") }.detail(ref) }
        expectIo("BILIBILI_METADATA_ID_MISMATCH") { detailClient { fixture("BV1bb411c7mB") }.detail(ref) }
        expectIo("BILIBILI_METADATA_ID_MISMATCH") { detailClient { fixture() }.detail(BilibiliRef(id("av42"))) }
        val failure = IOException("authorized connector unavailable")
        val client = detailClient { throw failure }
        assertSame(failure, expectIo(failure.message.orEmpty()) { client.detail(ref) })
        val empty = client.search("  ", 0)
        assertEquals(1, empty.page)
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
    }

    private fun detailClient(detail: (BilibiliVideoId) -> BilibiliMetadataVideo): BilibiliProviderClient =
        BilibiliProviderClient(object : BilibiliMetadataTransport {
            override fun searchVideos(keyword: String, page: Int, pageSize: Int): BilibiliMetadataPage =
                error("Unexpected search")
            override fun videoDetail(videoId: BilibiliVideoId): BilibiliMetadataVideo = detail(videoId)
        })

    private fun expectIo(message: String, block: () -> Unit): IOException {
        try {
            block()
        } catch (error: IOException) {
            assertEquals(message, error.message)
            return error
        }
        throw AssertionError("Expected IOException: $message")
    }

    private fun id(input: String = BV): BilibiliVideoId = requireNotNull(BilibiliVideoId.parse(input))
    private fun fixture(bvid: String = BV) = BilibiliMetadataVideo(bvid, "Synthetic test video")

    private companion object {
        const val BV = "BV1aa411c7mA"
    }
}
