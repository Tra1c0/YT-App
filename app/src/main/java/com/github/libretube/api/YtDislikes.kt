package com.github.libretube.api

import com.github.libretube.helpers.PlayerHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections

/**
 * YT: the dislikes of a video from Return YouTube Dislike, asked for by what shows or stores them
 * (the page, a download). They used to be part of loading the streams, so every video waited for
 * that server too.
 */
class YtDislikes(
    private val limitMs: Long,
    private val enabled: () -> Boolean,
    private val fetch: suspend (String) -> Long,
) {
    private val known = Collections.synchronizedMap(object : LinkedHashMap<String, Long>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, Long>) = size > 50
    })

    /** The dislikes, or -1: switched off, no answer in time, or an error. */
    suspend fun of(videoId: String): Long {
        if (!enabled()) return -1
        known[videoId]?.let { return it }
        val dislikes = try {
            withTimeoutOrNull(limitMs) { fetch(videoId) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return -1
        known[videoId] = dislikes
        return dislikes
    }

    companion object {
        val instance by lazy {
            YtDislikes(limitMs = 8_000, { PlayerHelper.localRYD }) { RetrofitInstance.externalApi.getVotes(it).dislikes }
        }
    }
}
