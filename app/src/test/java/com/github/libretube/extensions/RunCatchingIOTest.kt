package com.github.libretube.extensions

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.io.IOException

class RunCatchingIOTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(5)

    @Test
    fun anErrorIsReportedAndEndsNothingElse() = runBlocking {
        val seen = mutableListOf<Throwable>()
        val job = runCatchingIO(onError = { seen += it }) { throw IOException("offline") }
        job.join()
        assertEquals(listOf("offline"), seen.map { it.message })
        assertTrue(!job.isCancelled)
    }

    @Test
    fun beingCancelledIsNoError() = runBlocking {
        val seen = mutableListOf<Throwable>()
        val job = runCatchingIO(onError = { seen += it }) { awaitCancellation() }
        job.cancelAndJoin()
        assertEquals(emptyList<Throwable>(), seen)
        assertTrue(job.isCancelled)
    }
}
