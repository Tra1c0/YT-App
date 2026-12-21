package com.github.libretube.services

import androidx.media3.common.PlaybackException
import kotlin.math.abs

/**
 * YT: what the service does when a video (not a live stream, see [YtLiveRecovery]) fails with an
 * error the player can get over by itself.
 *
 * Two kinds of errors:
 * - The player's own: playing quickly with speed and pitch could end in "Unexpected runtime
 *   error" (a RuntimeException on the playback thread, e.g. from the audio processors or a
 *   decoder that refused a new operating rate). A fresh prepare() at the same position rebuilds
 *   the renderers and the audio sink and plays on.
 * - The source's (online only): a lost connection, a timeout, a refused or expired url. These
 *   used to end the service while the page stayed open: a still picture, no progress bar, and
 *   only closing the video helped. The same streams are tried again first (the connection may be
 *   back), then the streams are loaded anew at the same position.
 *
 * After [MAX_ATTEMPTS] tries at the same place the service gives up: the page then shows the
 * reason with "Erneut versuchen" (YtStreamFailure), and the player stays where it was.
 */
object YtPlayRecovery {
    enum class Action {
        /** The same streams once more, at the same position. */
        PREPARE_AGAIN,

        /** New streams, at the same position. */
        RELOAD,

        GIVE_UP
    }

    const val MAX_ATTEMPTS = 3

    /** Failures closer together than this count as the same place (a part is 2 to 10 s long). */
    const val SAME_PLACE_MS = 10_000L

    /**
     * What to do about [errorCode] after [attempts] tries at the same place. [online]: the video
     * comes from the network (a download's missing file does not get better by asking again).
     * [staleStreams]: the source says its streams are no longer valid (SabrException).
     */
    fun decide(errorCode: Int, attempts: Int, online: Boolean, staleStreams: Boolean): Action {
        if (attempts >= MAX_ATTEMPTS) return Action.GIVE_UP
        if (errorCode in PLAYER_ERRORS) return if (staleStreams && online) Action.RELOAD else Action.PREPARE_AGAIN
        if (!online) return Action.GIVE_UP
        return when (errorCode) {
            // a cleartext url or a missing permission does not get better by asking again
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> Action.GIVE_UP

            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> Action.RELOAD

            in IO_ERRORS, PlaybackException.ERROR_CODE_TIMEOUT ->
                if (staleStreams || attempts >= MAX_ATTEMPTS - 1) Action.RELOAD else Action.PREPARE_AGAIN

            else -> Action.GIVE_UP
        }
    }

    /**
     * The wait before the next attempt: short for the player's own errors (it only has to set
     * itself up anew), longer for the source's (a connection needs a moment to come back).
     */
    fun delayMs(errorCode: Int, attempts: Int): Long =
        if (errorCode in PLAYER_ERRORS) 300L + 700L * attempts else 1_000L + 3_000L * attempts

    /**
     * How many of [attempts] still count for a failure at [failedAtMs], the one before being at
     * [lastFailedAtMs]. Only failures at the same place add up: a part that never loads must end
     * in the error card even if the player plays a second in between, while a video that got past
     * the place (or was sought elsewhere) starts anew.
     */
    fun attemptsAt(attempts: Int, lastFailedAtMs: Long?, failedAtMs: Long): Int =
        if (lastFailedAtMs != null && abs(failedAtMs - lastFailedAtMs) <= SAME_PLACE_MS) attempts else 0

    // the IO error codes of PlaybackException (2000 to 2999)
    private val IO_ERRORS = 2000..2999

    private val PLAYER_ERRORS = setOf(
        PlaybackException.ERROR_CODE_UNSPECIFIED,
        PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
    )
}
