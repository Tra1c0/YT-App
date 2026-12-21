package com.github.libretube.services

import androidx.media3.common.PlaybackException
import com.github.libretube.services.YtPlayRecovery.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YtPlayRecoveryTest {
    private fun online(code: Int, attempts: Int, stale: Boolean = false) =
        YtPlayRecovery.decide(code, attempts, online = true, staleStreams = stale)

    private fun offline(code: Int, attempts: Int) =
        YtPlayRecovery.decide(code, attempts, online = false, staleStreams = false)

    @Test
    fun anUnexpectedRuntimeErrorIsPreparedAgain() {
        assertEquals(Action.PREPARE_AGAIN, online(PlaybackException.ERROR_CODE_UNSPECIFIED, 0))
        assertEquals(Action.PREPARE_AGAIN, online(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED, 1))
        assertEquals(Action.PREPARE_AGAIN, offline(PlaybackException.ERROR_CODE_DECODING_FAILED, 2))
    }

    @Test
    fun aNetworkErrorIsTriedAgainFirstWithTheSameStreamsThenWithNewOnes() {
        assertEquals(Action.PREPARE_AGAIN, online(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, 0))
        assertEquals(Action.PREPARE_AGAIN, online(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, 1))
        assertEquals(Action.RELOAD, online(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, 2))
        assertEquals(Action.PREPARE_AGAIN, online(PlaybackException.ERROR_CODE_TIMEOUT, 0))
    }

    @Test
    fun aRefusedUrlGetsNewStreamsAtOnce() {
        assertEquals(Action.RELOAD, online(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 0))
        assertEquals(Action.RELOAD, online(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, 0, stale = true))
    }

    @Test
    fun aMissingFileOfADownloadGivesUp() {
        assertEquals(Action.GIVE_UP, offline(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, 0))
        assertEquals(Action.GIVE_UP, offline(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, 0))
    }

    @Test
    fun whatDoesNotGetBetterGivesUp() {
        assertEquals(Action.GIVE_UP, online(PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED, 0))
        assertEquals(Action.GIVE_UP, online(PlaybackException.ERROR_CODE_IO_NO_PERMISSION, 0))
        assertEquals(Action.GIVE_UP, online(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, 0))
    }

    @Test
    fun everyErrorGivesUpAfterTheLastAttempt() {
        assertEquals(Action.GIVE_UP, online(PlaybackException.ERROR_CODE_UNSPECIFIED, YtPlayRecovery.MAX_ATTEMPTS))
        assertEquals(Action.GIVE_UP, online(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, YtPlayRecovery.MAX_ATTEMPTS))
        assertEquals(Action.GIVE_UP, online(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, YtPlayRecovery.MAX_ATTEMPTS))
    }

    @Test
    fun eachAttemptWaitsLonger() {
        val network = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        val runtime = PlaybackException.ERROR_CODE_UNSPECIFIED
        assertTrue(YtPlayRecovery.delayMs(network, 1) > YtPlayRecovery.delayMs(network, 0))
        assertTrue(YtPlayRecovery.delayMs(runtime, 1) > YtPlayRecovery.delayMs(runtime, 0))
        // the network needs time to come back, the player's own errors do not
        assertTrue(YtPlayRecovery.delayMs(network, 0) > YtPlayRecovery.delayMs(runtime, 0))
    }

    @Test
    fun attemptsCountOnlyAtTheSamePlace() {
        // a part that can never be loaded plays a moment and fails again: that must end
        assertEquals(2, YtPlayRecovery.attemptsAt(2, lastFailedAtMs = 60_000, failedAtMs = 61_500))
        assertEquals(2, YtPlayRecovery.attemptsAt(2, lastFailedAtMs = 60_000, failedAtMs = 60_000))
        // it played on well past the place, or the user went elsewhere: a new error
        assertEquals(0, YtPlayRecovery.attemptsAt(2, lastFailedAtMs = 60_000, failedAtMs = 90_000))
        assertEquals(0, YtPlayRecovery.attemptsAt(2, lastFailedAtMs = 60_000, failedAtMs = 5_000))
        assertEquals(0, YtPlayRecovery.attemptsAt(2, lastFailedAtMs = null, failedAtMs = 5_000))
    }
}
