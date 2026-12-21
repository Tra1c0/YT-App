package com.github.libretube.util

import com.github.libretube.util.YtStreamError.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtAutoRetryTest {
    private fun all(delay: (Int) -> Long?) = generateSequence(0) { it + 1 }.map(delay).takeWhile { it != null }.take(100).map { it!! }.toList()

    @Test
    fun aBotCheckIsAskedAgainBeforeTheCardShows() {
        val quick = all { YtAutoRetry.quickDelayMs(Kind.BOT_CHECK, it) }
        assertEquals(2, quick.size)
        assertTrue("$quick", quick.sum() in 2_000..8_000)
    }

    @Test
    fun behindTheCardItGoesOnWithGrowingPausesAndEnds() {
        val later = all { YtAutoRetry.laterDelayMs(Kind.BOT_CHECK, it) }
        assertEquals(3, later.size)
        assertEquals(later.sorted().distinct(), later)
        assertTrue("too close for a blocked address: $later", later.first() >= 20_000)
    }

    @Test
    fun anotherNetworkIsAnotherAddress() {
        assertTrue(YtAutoRetry.onNetworkChange(Kind.BOT_CHECK))
        assertTrue(YtAutoRetry.onNetworkChange(Kind.NETWORK))
    }

    @Test
    fun aVideoThatIsGoneIsNotTriedAgain() {
        for (kind in listOf(Kind.PRIVATE, Kind.TERMINATED, Kind.MEMBERS_ONLY, Kind.PAID, Kind.AGE_RESTRICTED, Kind.SIGN_IN_REQUIRED)) {
            assertNull("$kind", YtAutoRetry.quickDelayMs(kind, 0))
            assertNull("$kind", YtAutoRetry.laterDelayMs(kind, 0))
            assertFalse("$kind", YtAutoRetry.onNetworkChange(kind))
        }
    }

    @Test
    fun aLostConnectionIsTriedAgainToo() {
        // a server that does not answer is no change of the network
        assertNull(YtAutoRetry.quickDelayMs(Kind.NETWORK, 0))
        val later = all { YtAutoRetry.laterDelayMs(Kind.NETWORK, it) }
        assertEquals(3, later.size)
        assertEquals(later.sorted().distinct(), later)
    }
}
