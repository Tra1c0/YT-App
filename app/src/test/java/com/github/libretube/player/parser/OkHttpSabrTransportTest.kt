package com.github.libretube.player.parser

import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import androidx.media3.common.util.Clock
import androidx.media3.common.util.HandlerWrapper
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.experimental.or
import kotlin.concurrent.thread

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class OkHttpSabrTransportTest {
    /** A hanging test must fail, not hang the whole run. */
    @get:Rule
    val limit: Timeout = Timeout.seconds(15)

    private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    private val url = "http://127.0.0.1:${server.localPort}/videoplayback"

    @After
    fun close() = server.close()

    /** Answers one request with [head] and lets [body] write; the request is read up to its end. */
    private fun answer(head: String, body: (Socket) -> Unit) = thread {
        runCatching {
            server.accept().use { socket ->
                val input = socket.getInputStream()
                val text = StringBuilder()
                while (!text.endsWith("\r\n\r\n")) text.append(input.read().toChar())
                val length = Regex("content-length: (\\d+)", RegexOption.IGNORE_CASE).find(text)!!.groupValues[1].toInt()
                repeat(length) { input.read() }
                socket.getOutputStream().apply { write("HTTP/1.1 $head\r\n\r\n".toByteArray()); flush() }
                body(socket)
            }
        }
    }

    @Test
    fun partsArriveWhileTheAnswerIsStillRunning() {
        val first = CompletableDeferred<UmpParser.Part>()
        val finish = java.util.concurrent.CountDownLatch(1)
        answer("200 OK\r\nConnection: close") {
            it.getOutputStream().apply { write(SabrAnswers.ump(SabrAnswers.protection(1))); flush() }
            finish.await()
        }
        runBlocking {
            val job = launch(Dispatchers.IO) { OkHttpSabrTransport().post(url, byteArrayOf(1)) { first.complete(it) } }
            val part = withTimeoutOrNull(3000) { first.await() }
            finish.countDown()
            job.join()
            assertNotNull("only after the end", part)
        }
    }

    @Test
    fun aCancelledRequestIsClosedAtOnce() {
        val started = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        answer("200 OK\r\nConnection: close") {
            it.getOutputStream().apply { write(SabrAnswers.ump(SabrAnswers.protection(1))); flush() }
            started.complete(Unit)
            it.soTimeout = 6000
            runCatching { while (it.getInputStream().read() != -1) Unit }.onSuccess { closed.complete(Unit) }.onFailure { e ->
                if (e !is java.net.SocketTimeoutException) closed.complete(Unit)
            }
        }
        runBlocking {
            val job = launch(Dispatchers.IO) { OkHttpSabrTransport().post(url, byteArrayOf(1)) {} }
            started.await()
            val done = withTimeoutOrNull(3000) { job.cancelAndJoin(); closed.await() }
            server.close()
            assertNotNull("still reading", done)
        }
    }

    @Test
    fun aRefusedUrlNeedsNewStreams() {
        answer("403 Forbidden\r\nContent-Length: 0") {}
        val error = runBlocking { runCatching { OkHttpSabrTransport().post(url, byteArrayOf(1)) {} }.exceptionOrNull() }
        assertTrue("$error", SabrException.needsNewStreams(error))
    }

    @Test
    fun aServerErrorMayPass() {
        answer("503 Unavailable\r\nContent-Length: 0") {}
        val error = runBlocking { runCatching { OkHttpSabrTransport().post(url, byteArrayOf(1)) {} }.exceptionOrNull() }
        assertTrue("$error", error is SabrException)
        assertFalse(SabrException.needsNewStreams(error))
    }

    @Test
    fun allPartsComeInOrder() {
        answer("200 OK\r\nConnection: close") {
            it.getOutputStream().apply { write(SabrAnswers.ump(SabrAnswers.protection(1), SabrAnswers.backoff(5), SabrAnswers.reload())); flush() }
        }
        val types = mutableListOf<Int>()
        runBlocking { withTimeout(5000) { async { OkHttpSabrTransport().post(url, byteArrayOf(1)) { types += it.type.number } }.await() } }
        assertEquals(listOf(58, 35, 46), types)
    }

    @Test
    fun theBandwidthIsThatOfTheNetwork() {
        // 250 KB a second are 2 Mbit/s; the server also thinks for a while before it answers
        answer("200 OK\r\nConnection: close") {
            val part = byteArrayOf(21, 0x80.toByte() or 0x00, 0x64) + ByteArray(6400)
            val out = it.getOutputStream()
            val start = System.nanoTime()
            var sent = 0
            while (sent < 600_000) {
                out.write(part)
                out.flush()
                sent += part.size
                val due = sent / 250_000.0 * 1000 - (System.nanoTime() - start) / 1_000_000
                if (due > 0) Thread.sleep(due.toLong())
            }
        }
        val meter = DefaultBandwidthMeter.Builder(ContextWrapper(null)).setClock(SystemTime).build()
        val initial = meter.bitrateEstimate
        // android.net.Uri is a stub in plain JVM tests, and a DataSpec insists on one
        val spec = unsafe.allocateInstance(DataSpec::class.java) as DataSpec
        runBlocking { OkHttpSabrTransport(meter = BandwidthSabrMeter(meter, spec)).post(url, byteArrayOf(1)) {} }
        assertTrue("${meter.bitrateEstimate} (initial $initial)", meter.bitrateEstimate in 1_500_000..2_500_000)
    }

    private val unsafe = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as sun.misc.Unsafe

    /** android.os.SystemClock stands still in plain JVM tests. */
    private object SystemTime : Clock {
        override fun currentTimeMillis() = System.currentTimeMillis()
        override fun elapsedRealtime() = System.nanoTime() / 1_000_000
        override fun uptimeMillis() = elapsedRealtime()
        override fun nanoTime() = System.nanoTime()
        override fun createHandler(looper: Looper, callback: Handler.Callback?): HandlerWrapper = throw UnsupportedOperationException()
        override fun onThreadBlocked() = Unit
    }
}
