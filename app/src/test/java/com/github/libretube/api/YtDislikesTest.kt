package com.github.libretube.api

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.io.IOException

class YtDislikesTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(5)

    private var asked = 0

    private fun dislikes(enabled: Boolean = true, answer: suspend () -> Long) = YtDislikes(100, { enabled }) { asked++; answer() }

    @Test
    fun theyAreAskedForOnce() = runBlocking {
        val dislikes = dislikes { 7 }
        assertEquals(7, dislikes.of("a"))
        assertEquals(7, dislikes.of("a"))
        assertEquals(1, asked)
    }

    @Test
    fun aServerThatNeverAnswersIsLeft() = runBlocking {
        assertEquals(-1, dislikes { awaitCancellation() }.of("a"))
    }

    @Test
    fun aServerThatFailsIsAskedAgainLater() = runBlocking {
        val dislikes = dislikes { throw IOException("blocked") }
        assertEquals(-1, dislikes.of("a"))
        dislikes.of("a")
        assertEquals(2, asked)
    }

    @Test
    fun switchedOffNobodyIsAsked() = runBlocking {
        assertEquals(-1, dislikes(enabled = false) { 7 }.of("a"))
        assertEquals(0, asked)
    }
}
