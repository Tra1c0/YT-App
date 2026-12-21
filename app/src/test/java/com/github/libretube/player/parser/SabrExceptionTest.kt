package com.github.libretube.player.parser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SabrExceptionTest {
    @Test
    fun staleStreamsAreFoundThroughTheWrappers() {
        val stale = RuntimeException("Source error", IOException("segment", SabrException("reload", staleStreams = true)))
        assertTrue(SabrException.needsNewStreams(stale))
        assertFalse(SabrException.needsNewStreams(RuntimeException("Source error", SabrException("HTTP 503"))))
        assertFalse(SabrException.needsNewStreams(IOException("timeout")))
        assertFalse(SabrException.needsNewStreams(null))
    }

    @Test
    fun aRefusedUrlIsStaleAServerErrorIsNot() {
        assertTrue(SabrException.http(403).staleStreams)
        assertTrue(SabrException.http(410).staleStreams)
        assertFalse(SabrException.http(503).staleStreams)
        assertFalse(SabrException.http(429).staleStreams)
    }
}
