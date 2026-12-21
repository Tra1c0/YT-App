package com.github.libretube.player.parser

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
import kotlin.concurrent.thread

class OkHttpSabrTransportTest {
    /** A hanging test must fail, not hang the whole run. */
    @get:Rule
    val limit: Timeout = Timeout.seconds(10)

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
}
