package com.github.libretube.helpers

/**
 * YT: how often BackgroundHelper.startMediaService tries again to connect to a player service.
 * The first tries come quickly (two services handing over need a moment, see
 * https://github.com/androidx/media/issues/1096), later ones further apart, and they end.
 */
object YtConnectRules {
    /** The wait before the try after [attempt] failed ones, or null to give up. */
    fun retryDelayMs(attempt: Int): Long? = when {
        attempt < FAST_TRIES -> 200L
        attempt < FAST_TRIES + SLOW_TRIES -> 1_000L
        else -> null
    }

    private const val FAST_TRIES = 10
    private const val SLOW_TRIES = 25
}
