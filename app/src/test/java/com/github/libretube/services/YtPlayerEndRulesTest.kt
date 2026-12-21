package com.github.libretube.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtPlayerEndRulesTest {
    @Test
    fun aVideoPlayedToItsEndGoesOn() {
        assertTrue(YtPlayerEndRules.isRealEnd(timelineEmpty = false, transitioning = false))
    }

    @Test
    fun anEmptiedPlayerIsNoEnd() {
        // clearMediaItems() during a switch reports STATE_ENDED with an empty timeline: going on
        // there started a second video load over the one the user picked
        assertFalse(YtPlayerEndRules.isRealEnd(timelineEmpty = true, transitioning = false))
        assertFalse(YtPlayerEndRules.isRealEnd(timelineEmpty = false, transitioning = true))
        assertFalse(YtPlayerEndRules.isRealEnd(timelineEmpty = true, transitioning = true))
    }
}

class YtResumePointTest {
    @Test
    fun aFailedVideoGoesOnWhereItStopped() {
        val point = YtResumePoint()
        point.remember("a", 61_000, play = false)
        assertEquals(YtResumePoint.At("a", 61_000, false), point.take("a"))
        // used once: a later start of the video goes by its saved position again
        assertNull(point.take("a"))
    }

    @Test
    fun anotherVideoDoesNotTakeItAndEndsIt() {
        val point = YtResumePoint()
        point.remember("a", 61_000, play = true)
        assertNull(point.take("b"))
        assertNull(point.take("a"))
    }
}
