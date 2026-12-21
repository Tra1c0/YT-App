package com.github.libretube.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YtStreamsCacheTest {
    private var time = 0L
    private val cache = YtStreamsCache<String>(limit = 2, ttlMs = 1000) { time }

    @Test
    fun theSameVideoIsNotAskedForTwice() {
        cache.put("a", "wifi", "A")
        time = 999
        assertEquals("A", cache.get("a", "wifi"))
    }

    @Test
    fun oldStreamsAreNotUsed() {
        cache.put("a", "wifi", "A")
        time = 1001
        assertNull(cache.get("a", "wifi"))
    }

    @Test
    fun streamsBelongToTheAddressTheyWereAskedFrom() {
        cache.put("a", "wifi", "A")
        assertNull(cache.get("a", "mobile"))
    }

    @Test
    fun refusedStreamsAreForgotten() {
        cache.put("a", "wifi", "A")
        cache.forget("a")
        assertNull(cache.get("a", "wifi"))
    }

    @Test
    fun onlyTheLastOnesAreKept() {
        cache.put("a", "wifi", "A")
        cache.put("b", "wifi", "B")
        cache.get("a", "wifi")
        cache.put("c", "wifi", "C")
        assertEquals("used last", "A", cache.get("a", "wifi"))
        assertNull(cache.get("b", "wifi"))
        assertEquals("C", cache.get("c", "wifi"))
    }
}
