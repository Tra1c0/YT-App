package com.github.libretube.services

import com.github.libretube.services.YtDownloadQueue.Ask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDownloadQueueTest {
    private val queue = YtDownloadQueue(limit = 2)

    @Test
    fun aPausedDownloadStaysPausedWhenItsLoopEnds() {
        queue.ask(1)
        queue.pause(1)
        assertFalse(queue.isRunning(1))
        queue.ended(1, finished = false)
        assertNull(queue.next())
        assertTrue(queue.idle)
    }

    @Test
    fun aPausedDownloadStaysPausedWhenAnotherOneEnds() {
        queue.ask(1)
        queue.ask(2)
        queue.pause(1)
        queue.ended(1, finished = false)
        queue.ended(2, finished = true)
        assertNull(queue.next())
    }

    @Test
    fun aWaitingDownloadStartsWhenAPlaceIsFree() {
        queue.ask(1)
        queue.ask(2)
        assertEquals(Ask.WAITS, queue.ask(3))
        assertNull(queue.next())
        queue.ended(1, finished = true)
        assertEquals(3, queue.next())
        assertTrue(queue.isRunning(3))
        assertNull(queue.next())
    }

    @Test
    fun aFinishedDownloadIsNotStartedAgain() {
        queue.ask(1)
        queue.ended(1, finished = true)
        assertNull(queue.next())
        assertTrue(queue.idle)
    }

    @Test
    fun pauseAndResumeInOneChunkKeepsOneLoop() {
        assertEquals(Ask.START, queue.ask(1))
        queue.pause(1)
        assertEquals(Ask.RUNS_ALREADY, queue.ask(1))
        assertTrue(queue.isRunning(1))
    }

    @Test
    fun resumedWhileItsLoopWasEndingItStartsAgain() {
        queue.ask(1)
        queue.pause(1)
        // the loop has seen the pause and is closing its file
        queue.ask(1)
        queue.ended(1, finished = false)
        assertEquals(1, queue.next())
    }

    @Test
    fun aPausedDownloadHoldsItsPlaceUntilItsLoopHasEnded() {
        queue.ask(1)
        queue.ask(2)
        queue.pause(1)
        assertEquals(Ask.WAITS, queue.ask(3))
        assertFalse(queue.idle)
        queue.ended(1, finished = false)
        assertEquals(3, queue.next())
    }

    @Test
    fun pausingAllStopsTheWaitingOnesToo() {
        queue.ask(1)
        queue.ask(2)
        queue.ask(3)
        assertEquals(listOf(1, 2, 3), queue.pauseAll().sorted())
        queue.ended(1, finished = false)
        queue.ended(2, finished = false)
        assertNull(queue.next())
        assertEquals("already paused", emptyList<Int>(), queue.pauseAll())
    }

    @Test
    fun aRemovedDownloadIsGone() {
        queue.ask(1)
        queue.remove(1)
        assertFalse(queue.isRunning(1))
        queue.ended(1, finished = false)
        assertNull(queue.next())
        assertTrue(queue.idle)
    }

    @Test
    fun aDownloadInPreparationKeepsTheServiceBusy() {
        queue.hold()
        assertFalse(queue.idle)
        queue.release()
        assertTrue(queue.idle)
    }
}

class YtMeteredGuardTest {
    @Test
    fun theNetworkItStartedOnNeverPauses() {
        val guard = YtMeteredGuard("mobile")
        // the system reports the present network right after registering
        repeat(150) { assertFalse(guard.pauses("mobile", metered = true)) }
    }

    @Test
    fun aChangeToAMeteredNetworkPauses() {
        val guard = YtMeteredGuard("wifi")
        assertFalse(guard.pauses("wifi", metered = false))
        assertTrue(guard.pauses("mobile", metered = true))
        assertFalse("told once", guard.pauses("mobile", metered = true))
        assertFalse(guard.pauses("wifi", metered = false))
    }

    @Test
    fun startedWithoutNetworkTheFirstMeteredOnePauses() {
        assertTrue(YtMeteredGuard(null).pauses("mobile", metered = true))
    }
}
