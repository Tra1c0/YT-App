package com.github.libretube.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtAccountCookiesTest {
    @Test fun youtubeHostsGetTheSession() {
        assertTrue(YtAccountCookies.wanted("https://www.youtube.com/watch?v=abc"))
        assertTrue(YtAccountCookies.wanted("https://m.youtube.com/youtubei/v1/player"))
    }

    @Test fun mediaAndOtherHostsDoNot() {
        assertFalse(YtAccountCookies.wanted("https://rr1---sn-abc.googlevideo.com/videoplayback"))
        assertFalse(YtAccountCookies.wanted("https://evil.example/youtube.com"))
        assertFalse(YtAccountCookies.wanted("https://youtube.com.evil.example/x"))
        assertFalse(YtAccountCookies.wanted("http://www.youtube.com/watch?v=abc"))
        assertFalse(YtAccountCookies.wanted("not a url"))
    }

    @Test fun consentCookieStaysAndSessionJoins() {
        assertEquals("SOCS=x; SID=a; HSID=b", YtAccountCookies.merge(listOf("SOCS=x;"), "SID=a; HSID=b"))
        assertEquals("SID=a", YtAccountCookies.merge(emptyList(), "SID=a"))
    }
}
