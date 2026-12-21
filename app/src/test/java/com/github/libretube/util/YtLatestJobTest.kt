package com.github.libretube.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class YtLatestJobTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(10)

    // the player service starts and ends its loads on one thread
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(main)
    private val jobs = YtLatestJob(scope)
    private val shown = CopyOnWriteArrayList<Int>()

    @After
    fun close() = main.close()

    /** A load that cannot be interrupted, as the extractor's requests. */
    private suspend fun load(video: Int, ms: Long) {
        withContext(Dispatchers.IO) { Thread.sleep(ms) }
        shown += video
    }

    private suspend fun settled() = scope.coroutineContext.job.children.forEach { it.join() }

    @Test
    fun tenFastSwitchesShowTheLastVideoOnly() = runBlocking {
        // the earlier ones answer later than the last one
        for (video in 1..10) withContext(main) { jobs.start { load(video, ms = 300L - video * 25) } }
        settled()
        assertEquals(listOf(10), shown.toList())
    }

    @Test
    fun anEndedServiceShowsNothingAnymore() = runBlocking {
        withContext(main) { jobs.start { load(1, 100) } }
        withContext(main) { jobs.cancel() }
        settled()
        assertEquals(emptyList<Int>(), shown.toList())
    }

    @Test
    fun aLoadMayStartTheNextOneItself() = runBlocking {
        // a deleted download is skipped by its own load
        withContext(main) { jobs.start { load(1, 10); jobs.start { load(2, 10) } } }
        while (shown.size < 2) Thread.sleep(5)
        settled()
        assertEquals(listOf(1, 2), shown.toList())
    }
}
