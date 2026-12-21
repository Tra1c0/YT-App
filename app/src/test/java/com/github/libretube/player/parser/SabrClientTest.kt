package com.github.libretube.player.parser

import androidx.media3.common.Format
import com.github.libretube.api.obj.PipedStream
import com.github.libretube.player.manifest.Representation
import com.google.protobuf.ByteString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import video_streaming.VideoPlaybackAbrRequestOuterClass.VideoPlaybackAbrRequest
import java.util.concurrent.CopyOnWriteArrayList

class SabrClientTest {
    /** A hanging test must fail, not hang the whole run. */
    @get:Rule
    val limit: Timeout = Timeout.seconds(10)

    private class Asked(val url: String, val body: VideoPlaybackAbrRequest)

    private val asked = CopyOnWriteArrayList<Asked>()
    private val waits = CopyOnWriteArrayList<Long>()

    /** One list of parts per request; the last one is given again for every request after it. */
    private var answers: List<List<UmpParser.Part>> = emptyList()

    private val transport = object : SabrTransport {
        override suspend fun post(url: String, body: ByteArray, onPart: (UmpParser.Part) -> Unit) {
            asked += Asked(url, VideoPlaybackAbrRequest.parseFrom(body))
            check(asked.size <= 50) { "asks for ever" }
            answers[minOf(asked.size, answers.size) - 1].forEach(onPart)
        }
    }

    private var makeToken: suspend () -> ByteArray? = { null }
    private var cachedToken: ByteArray? = null
    private val tokens = object : SabrTokens {
        override fun cached(videoId: String) = cachedToken
        override suspend fun create(videoId: String) = makeToken()
        override fun forget(videoId: String) {
            cachedToken = null
        }
    }

    private val client by lazy {
        SabrClient(
            "v", "https://one.example/videoplayback?x=1", ByteString.EMPTY, transport, tokens,
            SabrDevice(supportsHdr = { false }, bitrate = { 1L }, wait = { waits += it }),
        ).apply {
            val stream = PipedStream(mimeType = "audio/mp4", itag = 140, lastModified = 1)
            selectFormat(Representation(Format.Builder().setContainerMimeType("audio/mp4").build(), stream))
        }
    }

    private fun request(number: Long) =
        PlaybackRequest(SabrAnswers.AUDIO, 0, 1f, number, maxOf(0, number - 1) * 5000, emptyList())

    private fun next(number: Long): Segment? = runBlocking { withTimeout(5000) { client.nextSegment(request(number)) } }

    private fun sentToken(at: Int) = asked[at].body.streamerContext.poToken.toByteArray()

    @Test
    fun afterARedirectAndAnEmptyAnswerItAsksAgain() {
        answers = listOf(
            listOf(SabrAnswers.redirect("https://two.example/videoplayback?x=2")),
            emptyList(),
            listOf(SabrAnswers.init()) + SabrAnswers.segment(0),
        )
        assertEquals(10, next(0)?.length())
        assertEquals(3, asked.size)
        assertTrue(asked[1].url, asked[1].url.startsWith("https://two.example/"))
    }

    @Test
    fun emptyAnswersEndAfterAFewRequests() {
        answers = listOf(emptyList())
        assertNull(next(0))
        assertTrue("${asked.size}", asked.size in 3..8)
    }

    @Test
    fun theServersBackoffIsWaitedForBeforeTheNextRequest() {
        answers = listOf(listOf(SabrAnswers.backoff(1500)), listOf(SabrAnswers.init()) + SabrAnswers.segment(0))
        assertNotNull(next(0))
        assertEquals(listOf(1500L), waits.toList())
    }

    @Test
    fun aSegmentPastTheEndIsNotAskedFor() {
        answers = listOf(listOf(SabrAnswers.init(end = 1)) + SabrAnswers.segment(0) + SabrAnswers.segment(1))
        next(0)
        next(1)
        assertNull(next(2))
        assertEquals(1, asked.size)
    }

    @Test
    fun anAnswerCutOffInASegmentDoesNotSpoilTheNextOne() {
        val whole = ByteArray(20) { it.toByte() }
        answers = listOf(
            listOf(SabrAnswers.init(), SabrAnswers.header(0, 0, 20), SabrAnswers.media(0, whole.copyOf(5))),
            listOf(SabrAnswers.media(0, whole.copyOf(5)), SabrAnswers.end(0)) + SabrAnswers.segment(0, whole),
        )
        assertArrayEquals(whole, next(0)!!.data.single())
    }

    @Test
    fun aRequestForNewStreamsSaysSo() {
        answers = listOf(listOf(SabrAnswers.reload()))
        val error = assertThrows(SabrException::class.java) { next(0) }
        assertTrue(error.staleStreams)
    }

    @Test
    fun aPendingTokenNeverHoldsUpTheVideo() {
        makeToken = { CompletableDeferred<ByteArray?>().await() }
        answers = listOf(listOf(SabrAnswers.protection(2), SabrAnswers.init()) + SabrAnswers.segment(0))
        assertNotNull(next(0))
    }

    @Test
    fun aFailedTokenIsNotAnErrorOfTheVideo() {
        makeToken = { error("no WebView") }
        answers = listOf(listOf(SabrAnswers.protection(2), SabrAnswers.init()) + SabrAnswers.segment(0), SabrAnswers.segment(1))
        assertNotNull(next(0))
        assertNotNull(next(1))
    }

    @Test
    fun whenATokenIsRequiredTheVideoWaitsForItAndGoesOn() {
        val token = CompletableDeferred<ByteArray?>()
        makeToken = { token.await() }
        answers = listOf(
            listOf(SabrAnswers.protection(2), SabrAnswers.init()) + SabrAnswers.segment(0),
            listOf(SabrAnswers.protection(3)),
            SabrAnswers.segment(1),
        )
        next(0)
        assertEquals(0, sentToken(0).size)
        token.complete(byteArrayOf(1, -2, 3))
        assertNotNull(next(1))
        assertArrayEquals(byteArrayOf(1, -2, 3), sentToken(asked.size - 1))
    }

    @Test
    fun aRefusedTokenNeedsNewStreams() {
        cachedToken = byteArrayOf(1)
        makeToken = { byteArrayOf(1) }
        answers = listOf(listOf(SabrAnswers.protection(3)))
        val error = assertThrows(SabrException::class.java) { next(0) }
        assertTrue(error.staleStreams)
        assertTrue("${asked.size}", asked.size <= 3)
        assertNull("the next streams must not start with it", cachedToken)
    }

    @Test
    fun errorsOfTheTransportComeThrough() {
        val failing = SabrClient(
            "v", "https://x.example/?a", ByteString.EMPTY,
            object : SabrTransport {
                override suspend fun post(url: String, body: ByteArray, onPart: (UmpParser.Part) -> Unit) = throw SabrException.http(503)
            },
            tokens, SabrDevice({ false }, { 1L }, wait = { waits += it }),
        )
        val error = assertThrows(SabrException::class.java) { runBlocking { failing.nextSegment(request(0)) } }
        assertFalse(error.staleStreams)
    }

    @Test
    fun theFirstRequestAsksForThePlaceToStartAt() {
        answers = listOf(listOf(SabrAnswers.init(end = 200)) + SabrAnswers.segment(0) + SabrAnswers.segment(121))
        runBlocking { client.nextSegment(PlaybackRequest.initRequest(SabrAnswers.AUDIO, 600_000, 1f)) }
        assertEquals(600_000L, asked.single().body.clientAbrState.playerTimeMs)
    }

    @Test
    fun withTheVideoOffOnlySoundIsAskedFor() {
        val stream = PipedStream(mimeType = "video/mp4", itag = 137, lastModified = 1, height = 1080)
        client.selectFormat(Representation(Format.Builder().setContainerMimeType("video/mp4").build(), stream))
        answers = listOf(
            listOf(SabrAnswers.init(), SabrAnswers.init(format = SabrAnswers.VIDEO)) + SabrAnswers.segment(0),
            SabrAnswers.segment(1),
        )
        next(0)
        assertEquals(listOf(137), asked.last().body.preferredVideoFormatIdsList.map { it.itag })

        client.deselectVideo()
        next(1)
        val body = asked.last().body
        assertEquals("sound only", 1, body.clientAbrState.enabledTrackTypesBitfield)
        assertEquals(emptyList<Int>(), body.preferredVideoFormatIdsList.map { it.itag })
        assertEquals(listOf(140), body.selectedFormatIdsList.map { it.itag })
    }
}
