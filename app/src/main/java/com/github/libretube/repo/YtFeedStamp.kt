package com.github.libretube.repo

/**
 * YT: whether a refresh made the feed fresh, so that the next one waits for its time. A refresh
 * without a connection, one YouTube blocked halfway and one of a single channel group used to
 * count as fresh too: the feed then stayed old without saying so.
 */
object YtFeedStamp {
    /** [all]: every channel was asked for. A few channels always fail (deleted ones); more are no refresh. */
    fun isFresh(all: Boolean, channels: Int, failed: Int): Boolean =
        all && (failed == 0 || (failed < channels && failed <= maxOf(1, channels / 4)))
}
