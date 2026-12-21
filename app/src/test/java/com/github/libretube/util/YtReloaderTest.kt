package com.github.libretube.util

import com.github.libretube.util.YtStreamError.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.IOException

class YtReloaderTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(10)

    private val network = MutableSharedFlow<Unit>()
    private val inSight = MutableStateFlow(true)
    private var asked = 0

    private fun reloader(waits: List<Long>, answers: List<Exception?>, sight: Flow<Boolean> = inSight) = YtReloader(
        network, sight, { kind, tries -> if (kind == Kind.BOT_CHECK) waits.getOrNull(tries) else null }, settleMs = 1
    ) { answers.getOrNull(asked++)?.let { throw it } }

    private val bot = SignInConfirmNotBotException("not a bot")

    @Test
    fun itAsksAgainUntilTheVideoLoads() = runBlocking {
        assertNull(reloader(listOf(10, 10, 10), listOf(bot, bot, null)).run(Kind.BOT_CHECK))
        assertEquals(3, asked)
    }

    @Test
    fun anotherNetworkIsTriedAtOnce() = runBlocking {
        val run = async(Dispatchers.Default) { reloader(listOf(60_000), listOf(null)).run(Kind.BOT_CHECK); true }
        val done = withTimeoutOrNull(3000) {
            while (!run.isCompleted) { network.emit(Unit); delay(10) }
            run.await()
        }
        run.cancel()
        assertEquals("waited for its turn", true, done)
        assertEquals(1, asked)
    }

    @Test
    fun withoutAPageInSightItWaits() = runBlocking {
        // nobody wants a video that starts by itself while they are in another app
        inSight.value = false
        val run = async(Dispatchers.Default) { reloader(listOf(1), listOf(null)).run(Kind.BOT_CHECK) }
        delay(200)
        assertEquals(0, asked)
        inSight.value = true
        run.await()
        assertEquals(1, asked)
    }

    @Test
    fun anotherReasonEndsIt() = runBlocking {
        val end = reloader(listOf(1, 1, 1), listOf(bot, PrivateContentException("private"))).run(Kind.BOT_CHECK)
        assertTrue("$end", end is PrivateContentException)
        assertEquals(2, asked)
    }

    @Test
    fun withoutAConnectionItWaitsForOne() = runBlocking {
        val run = async(Dispatchers.Default) { reloader(emptyList(), listOf(IOException("offline"), null)).run(Kind.NETWORK); true }
        delay(100)
        assertEquals(0, asked)
        val done = withTimeoutOrNull(3000) {
            while (!run.isCompleted) { network.emit(Unit); delay(10) }
            run.await()
        }
        run.cancel()
        assertEquals(true, done)
        assertEquals(2, asked)
    }

    @Test
    fun aVideoThatIsGoneIsNotAskedForAgain() = runBlocking {
        assertNull(reloader(listOf(1), emptyList()).run(Kind.PRIVATE))
        assertEquals(0, asked)
    }
}
