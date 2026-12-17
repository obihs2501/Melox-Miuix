package com.lladlam.melox.ui.miuix

import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.music.model.MusicPage
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.remoteconfig.MeloXRemoteConfigDefaults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MiuixCatalogTest {
    private fun song(id: Long) = SearchSong(id, "song$id", "artist", "album", artworkUrl = null)

    @Test fun searchDeduplicatesOverlappingPagesWithoutLosingPosition() {
        val initial = SearchResults(listOf(song(1), song(2)), 1, true)
        val second = initial.append(MusicPage(listOf(song(2), song(3)), 2, 2))
        assertEquals(listOf(1L, 2L, 3L), second.items.map { it.id })
        assertTrue(second.more)
        assertSame(second, second.append(MusicPage(listOf(song(4)), 2, 2)))
        assertFalse(second.append(MusicPage(listOf(song(2), song(3)), 3, 2)).more)
    }

    @Test fun failedRefreshKeepsRowsAndCancellationIsNotAnError() = runBlocking {
        val state = LoadState<Int>()
        state.load { 42 }
        state.load { error("offline") }
        assertTrue(state.failed)
        assertEquals(42, state.value)
        try {
            state.load { throw CancellationException() }
            fail("cancellation must propagate")
        } catch (_: CancellationException) {
            assertFalse(state.failed)
            assertFalse(state.loading)
        }
    }

    @Test fun playerDragUsesTheMeasuredBarBeforeTheFirstExpansion() {
        val sheet = PlayerSheetMotion()
        sheet.updateBounds(androidx.compose.ui.geometry.Rect(16f, 968f, 500f, 1032f))
        sheet.drag(-150f)
        assertEquals(.15f, sheet.progress, .001f)
        assertFalse(sheet.release(0f))
        assertTrue(sheet.release(-3000f))
        sheet.drag(-2000f)
        assertEquals(1f, sheet.progress, .001f)
        sheet.drag(600f)
        assertFalse(sheet.release(0f))
        sheet.drag(1000f)
        assertEquals(0f, sheet.progress, .001f)
    }

    @Test fun kugouLiteIsFirstAlternativeToNetease() {
        val fallback = MeloXRemoteConfigDefaults.FallbackOrder.first { it != MusicSource.Netease.storageValue }
        assertEquals(MusicSource.KugouLite.storageValue, fallback)
    }
}
