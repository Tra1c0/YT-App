package com.github.libretube.player.parser

import java.io.IOException

/**
 * YT: a SABR answer the client cannot go on with. An IOException, so ExoPlayer's loader treats it
 * as a load error (retry, then a playback error with this as the cause) instead of a crash.
 *
 * [staleStreams]: asking again with the same streams cannot help (the url was refused or ran
 * out, or the server asked for a new player response); the service loads the streams anew then
 * (see YtPlayRecovery).
 */
class SabrException(
    message: String,
    cause: Throwable? = null,
    val staleStreams: Boolean = false,
) : IOException(message, cause) {
    companion object {
        /** How deep the cause chain is followed (it may loop). */
        private const val MAX_DEPTH = 12

        /** A 4xx refuses this url for good (expired, wrong signature); 408 and 429 only for now. */
        fun http(code: Int) =
            SabrException("HTTP $code", staleStreams = code in 400..499 && code != 408 && code != 429)

        /** True if [error] was caused by streams that have to be loaded anew. */
        fun needsNewStreams(error: Throwable?): Boolean =
            generateSequence(error) { it.cause }.take(MAX_DEPTH).any { it is SabrException && it.staleStreams }
    }
}
