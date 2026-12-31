package com.milu.music.providers.playback

import com.milu.music.model.MusicTrack
import com.milu.music.providers.MusicProviderId
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchRelevanceRankerTest {
    private fun track(title: String, artist: String, uri: String) = MusicTrack(
        id = uri.hashCode().toLong(),
        title = title,
        artist = artist,
        album = "",
        durationMs = 223_000L,
        dateAddedEpochSeconds = 0L,
        dateModifiedEpochSeconds = 0L,
        fileName = null,
        fileSizeBytes = 0L,
        contentUri = uri,
        titleSectionKey = title,
        titleSortKey = title,
    )

    @Test
    fun ranksOriginalJayChouAboveCoverSingers() {
        val netease = listOf(
            track("稻香 (女声版)", "用户12345", "cloud://1"),
            track("稻香 (钢琴版)", "轻音乐", "cloud://2"),
        )
        val qq = listOf(
            track("稻香", "周杰伦", "qq://track/003abc"),
            track("稻香 (Live)", "周杰伦", "qq://track/live1"),
        )
        val kw = listOf(track("稻香", "周杰伦", "kuwo://track/88"))
        val ranked = SearchRelevanceRanker.rank(
            "稻香",
            listOf(MusicProviderId.NETEASE to netease, MusicProviderId.QQ to qq, MusicProviderId.KUWO to kw),
        )
        assertEquals("qq://track/003abc", ranked.first().second.contentUri)
        assertEquals(MusicProviderId.KUWO, ranked[1].first)
    }
}
