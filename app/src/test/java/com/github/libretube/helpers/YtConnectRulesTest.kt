package com.github.libretube.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtConnectRulesTest {
    private val waits = generateSequence(0) { it + 1 }.map { YtConnectRules.retryDelayMs(it) }.takeWhile { it != null }.take(1000).map { it!! }.toList()

    @Test
    fun theFirstTriesComeQuickly() {
        assertEquals(200L, YtConnectRules.retryDelayMs(0))
        assertEquals(200L, YtConnectRules.retryDelayMs(4))
    }

    @Test
    fun theTriesEndAfterAboutHalfAMinute() {
        assertTrue("${waits.size} tries", waits.size in 10..60)
        assertTrue("${waits.sum()} ms", waits.sum() in 15_000..45_000)
        assertNull(YtConnectRules.retryDelayMs(waits.size))
    }
}
