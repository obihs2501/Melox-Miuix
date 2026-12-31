// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderHttpTest {
    @Test fun buildsEncodedQueryStrings() {
        assertEquals("https://e.invalid/p?k=a+b&x=1%262", ProviderHttp.buildUrl("https://e.invalid/p", mapOf("k" to "a b", "x" to "1&2")))
        assertEquals("https://e.invalid/p?k=v", ProviderHttp.buildUrl("https://e.invalid/p", mapOf("k" to "v")))
        assertEquals("https://e.invalid/p", ProviderHttp.buildUrl("https://e.invalid/p", emptyMap()))
        assertEquals("https://e.invalid/p?a=1&q=%7B%7D", ProviderHttp.buildUrl("https://e.invalid/p?a=1", mapOf("q" to "{}")))
    }

    @Test fun decodesHtmlEntities() {
        assertEquals("A & B <C> \"D\" 'E'", ProviderHttp.htmlDecode("A &amp; B &lt;C&gt; &quot;D&quot; &#39;E&#39;"))
        assertEquals("晴天 (Live)", ProviderHttp.htmlDecode("晴天&nbsp;(Live)"))
    }

    @Test fun md5MatchesKnownVector() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", ProviderHttp.md5Hex("abc"))
    }
}
