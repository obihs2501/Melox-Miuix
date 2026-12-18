package com.melox.player.playback

import com.melox.player.model.LyricAuxiliaryText
import com.melox.player.model.LyricLine
import com.melox.player.model.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyriconOutputTest {
    private val line = LyricLine(
        agent = "", startTimeMs = 1000, endTimeMs = 2000, text = null,
        words = listOf(LyricWord(1000, 1500, "a", true), LyricWord(1500, 2000, "b", false)),
        translation = "译文", romanizations = listOf(LyricAuxiliaryText("roma")),
    )

    @Test fun preservesWordTimingSpacesAndAuxiliaryText() {
        val rich = checkNotNull(line.lyriconLine())
        assertEquals("a b", rich.text)
        assertEquals("译文", rich.translation)
        assertEquals("roma", rich.roma)
        assertEquals("a ", rich.words?.first()?.text)
        assertEquals(1500L, rich.words?.last()?.begin)
    }

    @Test fun skipsUntimedAndBlankLines() {
        assertNull(line.copy(startTimeMs = 0, endTimeMs = 0).lyriconLine())
        assertNull(line.copy(text = " ").lyriconLine())
    }
}
