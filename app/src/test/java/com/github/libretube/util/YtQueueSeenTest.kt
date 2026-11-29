package com.github.libretube.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtQueueSeenTest {
    private val seen = setOf("a", "c")
    private val key: (String) -> String? = { it }

    @Test fun playedVideoLeavesWhenThePlayerGoesOn() {
        val list = mutableListOf("a", "b", "c")
        assertTrue(YtQueueEdit.dropPlayed(list, "a", "b", { it in seen }, key))
        assertEquals(listOf("b", "c"), list)
    }

    @Test fun unfinishedOrSameVideoStays() {
        val list = mutableListOf("a", "b", "c")
        assertFalse(YtQueueEdit.dropPlayed(list, "b", "c", { it in seen }, key))
        assertFalse(YtQueueEdit.dropPlayed(list, "a", "a", { it in seen }, key))
        assertFalse(YtQueueEdit.dropPlayed(list, null, "a", { it in seen }, key))
        assertEquals(listOf("a", "b", "c"), list)
    }

    @Test fun restoredQueueComesBackWithoutSeenVideos() {
        assertEquals(listOf("b", "d"), YtQueueEdit.withoutSeen(listOf("a", "b", "c", "d"), "b", { it in seen }, key))
        // the video to go on with stays even when it is seen
        assertEquals(listOf("a", "b"), YtQueueEdit.withoutSeen(listOf("a", "b", "c"), "a", { it in seen }, key))
    }
}
