package com.github.libretube.repo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtFeedStampTest {
    @Test
    fun aRefreshWithoutAConnectionLeavesTheFeedDue() {
        assertFalse(YtFeedStamp.isFresh(all = true, channels = 80, failed = 80))
        assertFalse(YtFeedStamp.isFresh(all = true, channels = 1, failed = 1))
    }

    @Test
    fun aRefreshThatBrokeOffLeavesTheFeedDue() {
        assertFalse(YtFeedStamp.isFresh(all = true, channels = 80, failed = 40))
    }

    @Test
    fun aFewDeadChannelsDoNotKeepItDueForEver() {
        assertTrue(YtFeedStamp.isFresh(all = true, channels = 80, failed = 6))
        assertTrue(YtFeedStamp.isFresh(all = true, channels = 3, failed = 1))
        assertTrue(YtFeedStamp.isFresh(all = true, channels = 80, failed = 0))
        assertTrue("nothing subscribed", YtFeedStamp.isFresh(all = true, channels = 0, failed = 0))
    }

    @Test
    fun oneGroupIsNotTheWholeFeed() {
        assertFalse(YtFeedStamp.isFresh(all = false, channels = 5, failed = 0))
    }
}
