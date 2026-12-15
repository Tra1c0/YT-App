package com.github.libretube.util

import okhttp3.Call
import okhttp3.Connection
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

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

    @Test fun networkInterceptorAttachesSessionOnlyOnYoutubeHops() {
        val interceptor = YtAccountCookies.networkInterceptor { "SID=secret" }

        val ytReq = Request.Builder()
            .url("https://www.youtube.com/watch?v=abc")
            .addHeader("Cookie", "SOCS=consent")
            .build()
        val ytChain = FakeChain(ytReq)
        interceptor.intercept(ytChain)
        assertEquals("SOCS=consent; SID=secret", ytChain.proceeded?.header("Cookie"))

        val redirectTargetReq = Request.Builder()
            .url("https://rr1---sn-abc.googlevideo.com/videoplayback")
            .build()
        val redirectChain = FakeChain(redirectTargetReq)
        interceptor.intercept(redirectChain)
        assertNull(redirectChain.proceeded?.header("Cookie"))
    }

    private class FakeChain(private val req: Request) : Interceptor.Chain {
        var proceeded: Request? = null
        override fun request(): Request = req
        override fun proceed(request: Request): Response {
            proceeded = request
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("".toResponseBody())
                .build()
        }
        override fun connection(): Connection? = null
        override fun call(): Call = error("unused")
        override fun connectTimeoutMillis(): Int = 0
        override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun readTimeoutMillis(): Int = 0
        override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun writeTimeoutMillis(): Int = 0
        override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
    }
}
