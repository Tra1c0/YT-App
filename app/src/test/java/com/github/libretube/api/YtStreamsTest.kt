package com.github.libretube.api

import com.github.libretube.api.obj.StreamItem
import com.github.libretube.api.obj.Streams
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException

class YtStreamsTest {
    private val asked = mutableListOf<String>()
    private var blocks = 0
    private var time = 0L
    private var error: Exception? = null

    private val streams = YtStreams({ "wifi" }, { time }, { blocks++ }) { id ->
        asked += id
        error?.let { throw it }
        Streams(
            title = id, description = "", uploader = "", uploaderUrl = null, thumbnailUrl = "", category = "",
            uploaderVerified = false, duration = if (id == "live") 0 else 60, relatedStreams = listOf(StreamItem(url = "to-$id")),
        )
    }

    private fun load(id: String) = runBlocking { runCatching { streams.load(id) } }
    private fun related(id: String) = runBlocking { runCatching { streams.related(id).map { it.url } } }

    @Test
    fun theSameVideoIsAskedForOnce() {
        load("a")
        assertEquals("a", load("a").getOrThrow().title)
        assertEquals(listOf("a"), asked)
    }

    @Test
    fun aChangedTitleStaysWithTheOneWhoChangedIt() {
        // DeArrow writes its title into the streams it gets
        load("a").getOrThrow().title = "other"
        load("a").getOrThrow().title = "other"
        assertEquals("a", load("a").getOrThrow().title)
    }

    @Test
    fun refusedStreamsAreAskedForAgain() {
        load("a")
        streams.forget("a")
        load("a")
        assertEquals(listOf("a", "a"), asked)
    }

    @Test
    fun aLiveStreamMovesOnSoItIsAlwaysAskedFor() {
        load("live")
        load("live")
        assertEquals(2, asked.size)
    }

    @Test
    fun theRelatedVideosOfAWatchedOneNeedNoRequest() {
        load("a")
        streams.forget("a")
        time = 3_600_000
        assertEquals(listOf("to-a"), related("a").getOrThrow())
        assertEquals(listOf("a"), asked)
    }

    @Test
    fun aBotCheckPausesWhatTheUserDidNotAskFor() {
        error = SignInConfirmNotBotException("not a bot")
        assertTrue(load("a").isFailure)
        assertEquals("the background has to pause", 1, blocks)
        error = null
        assertEquals(emptyList<String>(), related("b").getOrThrow())
        assertEquals("nothing for the home feed while blocked", listOf("a"), asked)

        // the user's own video is always tried, and once it loads the block is over
        load("a")
        assertEquals(listOf("to-b"), related("b").getOrThrow())
    }

    @Test
    fun theBlockIsForgottenAfterAWhile() {
        error = SignInConfirmNotBotException("not a bot")
        load("a")
        error = null
        time = 3_600_000
        assertEquals(listOf("to-b"), related("b").getOrThrow())
    }

    @Test
    fun aVideoThatIsGoneIsNoBlock() {
        error = PrivateContentException("private")
        load("a")
        assertEquals(0, blocks)
    }
}
