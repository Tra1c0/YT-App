package com.github.libretube.repo

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.github.libretube.api.obj.PipedStream
import com.github.libretube.api.obj.Streams
import com.github.libretube.db.DatabaseHolder
import com.github.libretube.db.obj.DownloadItem
import com.github.libretube.player.manifest.Representation
import com.github.libretube.player.manifest.SabrManifest
import com.github.libretube.player.parser.PlaybackRequest
import com.github.libretube.player.parser.SabrClient
import com.github.libretube.player.parser.Segment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import misc.Common.FormatId
import okio.BufferedSink
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import kotlin.io.path.fileSize

/** Where the segments of a SABR download come from ([SabrClient], or a list in tests). */
interface SabrSegments {
    suspend fun nextSegment(request: PlaybackRequest): Segment?

    /** The number of the last segment, once the server told it. */
    fun getEndSegmentNumber(formatId: FormatId): Long?
}

class SabrDownloadProvider(
    private val format: FormatId,
    private val segments: SabrSegments,
    private val save: suspend (DownloadItem) -> Unit,
) : DownloadProvider {
    private var restored = false

    override suspend fun downloadNextChunk(
        item: DownloadItem,
        sink: BufferedSink,
    ): DownloadProgressResult {
        if (!restored) {
            restore(item)
            restored = true
            if (item.isFinished) return DownloadProgressResult.DownloadComplete
        }

        // the init segment opens the file, once
        if (item.nextSegment == null) {
            val initRequest = PlaybackRequest.initRequest(
                format = format,
                playerPosition = 0L,
                playbackSpeed = 1f
            )
            val initSegment = segments.nextSegment(initRequest) ?: return DownloadProgressResult.Failed
            store(item, sink, initSegment, positionMillis = 0L)
        }

        val number = item.nextSegment!!
        val positionMillis = item.currentDownloadPositionMillis ?: 0L
        val request = PlaybackRequest(
            format = format,
            playerPosition = positionMillis,
            segment = number,
            segmentStartTimeMs = positionMillis,
            playbackSpeed = 1f,
            bufferedSegments = emptyList()
        )
        val segment = segments.nextSegment(request)
            ?: return if (item.isFinished) DownloadProgressResult.DownloadComplete else DownloadProgressResult.Failed

        val startMillis = if (segment.header.hasStartMs()) segment.header.startMs else positionMillis
        store(item, sink, segment, startMillis + segment.duration)

        // the end number is the number of the last segment, not the count
        val end = segments.getEndSegmentNumber(format)
        if (end == null || item.nextSegment!! <= end) {
            return DownloadProgressResult.Progressed(segment.length().toLong())
        }

        // the size named by the server is not always the size of what it sends: a complete file
        // whose size was missed would be offered for resuming for ever
        if (!item.isFinished) {
            item.downloadSize = item.savedBytes!!
            save(item)
        }
        return DownloadProgressResult.DownloadComplete
    }

    /**
     * Brings the file of a paused download back to the state stored with it: bytes written after
     * that (the app ended in between) are cut off. A file without a stored state starts over.
     */
    private suspend fun restore(item: DownloadItem) = withContext(Dispatchers.IO) {
        val size = item.path.fileSize()
        val savedBytes = item.savedBytes
        val known = item.nextSegment != null && savedBytes != null && savedBytes <= size
        if (!known) {
            item.nextSegment = null
            item.currentDownloadPositionMillis = null
            item.savedBytes = 0L
        }
        val keep = item.savedBytes!!
        if (size > keep) FileChannel.open(item.path, StandardOpenOption.WRITE).use { it.truncate(keep) }
    }

    /** Appends [segment] to the file, then stores where the download goes on, in this order. */
    private suspend fun store(item: DownloadItem, sink: BufferedSink, segment: Segment, positionMillis: Long) {
        withContext(Dispatchers.IO) {
            for (chunk in segment.data) {
                sink.write(chunk)
            }
            sink.flush()
        }
        item.nextSegment = segment.sequenceNumber + 1
        item.currentDownloadPositionMillis = positionMillis
        item.savedBytes = (item.savedBytes ?: 0L) + segment.length()
        save(item)
    }

    companion object {
        /** The provider for [stream] of [streams], fetched from the server and saved to the database. */
        @OptIn(UnstableApi::class)
        operator fun invoke(downloadItem: DownloadItem, streams: Streams, stream: PipedStream): SabrDownloadProvider {
            val client = SabrClient(SabrManifest(downloadItem.videoId, streams))
            val representation = Representation(stream)
            client.selectFormat(representation)
            return SabrDownloadProvider(representation.formatId(), client) {
                DatabaseHolder.Database.downloadDao().updateDownloadItem(it)
            }
        }
    }
}
