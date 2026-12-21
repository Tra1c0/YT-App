package com.github.libretube.api

import android.os.SystemClock
import com.github.libretube.LibreTubeApp
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.api.obj.Streams
import com.github.libretube.util.YtFetchGate
import com.github.libretube.util.YtNetworkChanges
import com.github.libretube.util.YtStreamError
import com.github.libretube.util.YtStreamsCache

/**
 * YT: the streams of a video for what the user sees (player, dialogs, home). Every load is a
 * player request to YouTube, and many of them from one address end in its bot check
 * ("Sign in to confirm you're not a bot"). So a video just loaded is not asked for again, and
 * after a bot check nothing is loaded that the user did not ask for: the background fetchers
 * pause ([onBlock]) and [related] stays with what is known.
 *
 * Downloads and the archive need fresh urls and go to [MediaServiceRepository] themselves.
 */
class YtStreams(
    /** The connection in use; stream urls only work from the address that asked for them. */
    private val network: () -> Any?,
    private val now: () -> Long,
    private val onBlock: () -> Unit,
    private val fetch: suspend (String) -> Streams,
) {
    private val streams = YtStreamsCache<Streams>(limit = 4, ttlMs = 5 * MINUTE, now)
    private val related = YtStreamsCache<List<StreamItem>>(limit = 30, ttlMs = 120 * MINUTE, now)

    @Volatile
    private var blockedAt: Long? = null

    suspend fun load(videoId: String): Streams {
        val from = network()
        // DeArrow writes into what it gets: everyone has their own copy
        streams.get(videoId, from)?.let { return it.copy() }
        val loaded = try {
            fetch(videoId)
        } catch (e: Exception) {
            if (YtStreamError.classify(e) == YtStreamError.Kind.BOT_CHECK) {
                blockedAt = now()
                onBlock()
            }
            throw e
        }
        blockedAt = null
        related.put(videoId, null, loaded.relatedStreams)
        // a live stream's manifest moves on
        if (!loaded.isLive) streams.put(videoId, from, loaded.copy())
        return loaded
    }

    /** The videos next to [videoId], for the home feed: nothing new while YouTube blocks. */
    suspend fun related(videoId: String): List<StreamItem> {
        related.get(videoId, null)?.let { return it }
        if (blockedAt?.let { now() - it < BLOCK_MS } == true) return emptyList()
        return load(videoId).relatedStreams
    }

    /** The streams of [videoId] failed while playing: the next [load] asks for new ones. */
    fun forget(videoId: String) = streams.forget(videoId)

    companion object {
        private const val MINUTE = 60_000L
        private const val BLOCK_MS = 30 * MINUTE

        val instance by lazy {
            YtStreams(
                network = { YtNetworkChanges.current(LibreTubeApp.instance) },
                now = SystemClock::elapsedRealtime,
                onBlock = {
                    val context = LibreTubeApp.instance
                    // one pause per block: each further report would double it
                    if (YtFetchGate.pausedUntil(context) == null) YtFetchGate.reportBlock(context, "bot check while loading a video")
                },
            ) { MediaServiceRepository.instance.getStreams(it) }
        }
    }
}
