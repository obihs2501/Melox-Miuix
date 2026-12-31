// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class LenientJsonTest {
    @Test fun convertsSingleQuotedObjectToStrictJson() {
        val raw = "{'ARTISTPIC':'','TOTAL':'2','abslist':[{'MUSICRID':'MUSIC_1','SONGNAME':'Don't Stop&nbsp;Now','ARTIST':'A','DURATION':'243'}]}"
        val json = LenientJson.parseObject(raw)
        assertEquals("2", json.optString("TOTAL"))
        val row = json.getJSONArray("abslist").getJSONObject(0)
        assertEquals("MUSIC_1", row.optString("MUSICRID"))
        assertEquals("Don't Stop&nbsp;Now", row.optString("SONGNAME"))
        assertEquals("A", row.optString("ARTIST"))
        assertEquals("243", row.optString("DURATION"))
    }

    @Test fun keepsEscapedQuotesAndBackslashes() {
        val raw = "{'name':'a\\'b','path':'c:\\\\d','quote':'say \\\"hi\\\"'}"
        val json = LenientJson.parseObject(raw)
        assertEquals("a'b", json.optString("name"))
        assertEquals("c:\\d", json.optString("path"))
        assertEquals("say \"hi\"", json.optString("quote"))
    }
}
