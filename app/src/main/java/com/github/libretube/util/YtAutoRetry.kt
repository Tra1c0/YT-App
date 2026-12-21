package com.github.libretube.util

import com.github.libretube.util.YtStreamError.Kind

/**
 * YT: when a video that could not be loaded is tried again without the user.
 *
 * YouTube's bot check is tied to the internet address, not to the video or the user, and is often
 * over after seconds: it is asked again before anything shows ([quickDelayMs]), then a few times
 * behind the card with growing pauses ([laterDelayMs]), since asking a lot keeps a block alive.
 * Another network is another address, so that is tried at once ([onNetworkChange]). A lost
 * connection waits for a network in the same way, and is tried now and then: a server that does
 * not answer is no change of the network.
 */
object YtAutoRetry {
    private val QUICK = longArrayOf(1_500, 4_000)
    private val LATER = longArrayOf(30_000, 90_000, 240_000)
    private val LATER_NETWORK = longArrayOf(15_000, 45_000, 120_000)

    /** The wait before the next try while the page still loads, after [tries] of them; null shows the error. */
    fun quickDelayMs(kind: Kind, tries: Int): Long? = if (kind == Kind.BOT_CHECK) QUICK.getOrNull(tries) else null

    /** The wait before the next try behind the shown error, after [tries] of them; null ends them. */
    fun laterDelayMs(kind: Kind, tries: Int): Long? = when (kind) {
        Kind.BOT_CHECK -> LATER.getOrNull(tries)
        Kind.NETWORK -> LATER_NETWORK.getOrNull(tries)
        else -> null
    }

    /** Whether another network (or one again) is worth a try. */
    fun onNetworkChange(kind: Kind): Boolean = kind == Kind.BOT_CHECK || kind == Kind.NETWORK
}
