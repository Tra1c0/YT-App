package com.github.libretube.api.poToken

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.decodeBase64

/** YT: what makes PoTokens (the WebView with BotGuard); a seam for the tests. */
interface PoTokenEngine {
    /** The token for [identifier] in the base64 form YouTube uses in urls. */
    suspend fun generatePoToken(identifier: String): String
    fun isExpired(): Boolean
    fun close()
}

/**
 * YT: one engine and its tokens for the whole app. Every video used to start a WebView of its
 * own, under a lock without a time limit: one that hung kept every later video waiting.
 */
class YtPoTokens(
    private val startMs: Long = 20_000L,
    private val createMs: Long = 10_000L,
    private val startEngine: suspend () -> PoTokenEngine,
) {
    private val mutex = Mutex()
    private var engine: PoTokenEngine? = null

    /** The last tokens by video id. */
    private val made = object : LinkedHashMap<String, ByteArray>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>) = size > KEPT
    }

    fun cached(videoId: String): ByteArray? = synchronized(made) { made[videoId] }

    /** The server refused the token of [videoId]. */
    fun forget(videoId: String) {
        synchronized(made) { made.remove(videoId) }
    }

    /** Makes the token for [videoId]; throws a [PoTokenException] if that fails or takes too long. */
    suspend fun create(videoId: String): ByteArray {
        val token = try {
            withTimeout(createMs + startMs) { generate(videoId) }
        } catch (e: TimeoutCancellationException) {
            throw PoTokenException("no token in time: ${e.message}")
        }
        // the text form is only for urls; the player request takes the bytes behind it
        val bytes = token.replace('-', '+').replace('_', '/').decodeBase64()?.toByteArray()
            ?: throw PoTokenException("token is no base64")
        synchronized(made) { made[videoId] = bytes }
        return bytes
    }

    private suspend fun generate(videoId: String): String {
        val used = mutex.withLock {
            engine?.takeUnless { it.isExpired() } ?: withTimeout(startMs) {
                engine?.close()
                engine = null
                startEngine()
            }.also { engine = it }
        }
        return try {
            withTimeout(createMs) { used.generatePoToken(videoId) }
        } catch (e: Exception) {
            // e.g. the app was in the background and the WebView lost its content: the next video
            // starts a new one. A caller that was cancelled says nothing about the engine.
            if (e !is CancellationException || e is TimeoutCancellationException) drop(used)
            throw e
        }
    }

    private suspend fun drop(broken: PoTokenEngine) = mutex.withLock {
        if (engine === broken) {
            engine = null
            broken.close()
        }
    }

    private companion object {
        const val KEPT = 20
    }
}
