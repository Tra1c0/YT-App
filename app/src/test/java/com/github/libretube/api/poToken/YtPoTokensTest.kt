package com.github.libretube.api.poToken

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.concurrent.atomic.AtomicInteger

class YtPoTokensTest {
    /** A hanging test must fail, not hang the whole run. */
    @get:Rule
    val limit: Timeout = Timeout.seconds(10)

    private val starts = AtomicInteger()
    private val made = AtomicInteger()
    private val closed = AtomicInteger()

    private inner class Engine(val make: suspend (String) -> String = { "-_8=" }, val expired: () -> Boolean = { false }) : PoTokenEngine {
        override suspend fun generatePoToken(identifier: String): String {
            made.incrementAndGet()
            return make(identifier)
        }

        override fun isExpired() = expired()
        override fun close() {
            closed.incrementAndGet()
        }
    }

    private fun tokens(start: suspend (Int) -> PoTokenEngine) = YtPoTokens(startMs = 200, createMs = 200) { start(starts.incrementAndGet()) }

    private fun <T> run(block: suspend () -> T): T = runBlocking { withTimeout(5000) { block() } }

    @Test
    fun theTokenIsSentAsTheBytesBehindTheText() {
        // "-_8=" is the url form of "+/8=", i.e. 0xFB 0xFF
        val tokens = tokens { Engine() }
        assertArrayEquals(byteArrayOf(0xFB.toByte(), 0xFF.toByte()), run { tokens.create("v") })
    }

    @Test
    fun aMissingPaddingIsFine() {
        val tokens = tokens { Engine({ "-_8" }) }
        assertArrayEquals(byteArrayOf(0xFB.toByte(), 0xFF.toByte()), run { tokens.create("v") })
    }

    @Test
    fun aTokenIsKeptPerVideo() {
        val tokens = tokens { Engine() }
        assertNull(tokens.cached("v"))
        run { tokens.create("v") }
        assertNotNull(tokens.cached("v"))
        assertNull(tokens.cached("other"))
    }

    @Test
    fun oneEngineServesAllVideos() {
        val tokens = tokens { delay(30); Engine() }
        run { (1..5).map { n -> kotlinx.coroutines.GlobalScope.async(Dispatchers.IO) { tokens.create("v$n") } }.awaitAll() }
        assertEquals(1, starts.get())
        assertEquals(5, made.get())
    }

    @Test
    fun aHangingStartDoesNotBlockTheNextVideo() {
        val tokens = tokens { if (it == 1) awaitCancellation() else Engine() }
        val first = run { runCatching { tokens.create("a") } }
        assertTrue(first.isFailure)
        assertNotNull(run { tokens.create("b") })
    }

    @Test
    fun aDeadEngineIsReplacedOnce() {
        val tokens = tokens { n -> Engine({ if (n == 1) error("render process gone") else "-_8=" }) }
        run { runCatching { tokens.create("a") } }
        assertNotNull(run { tokens.create("b") })
        assertEquals(2, starts.get())
        assertEquals(1, closed.get())
    }

    @Test
    fun anExpiredEngineIsReplaced() {
        var expired = false
        val tokens = tokens { Engine(expired = { expired.also { expired = false } }) }
        run { tokens.create("a") }
        expired = true
        run { tokens.create("b") }
        assertEquals(2, starts.get())
    }
}
