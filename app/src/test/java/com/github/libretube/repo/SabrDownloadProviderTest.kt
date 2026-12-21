package com.github.libretube.repo

import com.github.libretube.db.obj.DownloadItem
import com.github.libretube.enums.FileType
import com.github.libretube.player.parser.PlaybackRequest
import com.github.libretube.player.parser.Segment
import kotlinx.coroutines.runBlocking
import misc.Common.FormatId
import okio.buffer
import okio.sink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import video_streaming.MediaHeaderOuterClass.MediaHeader
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

class SabrDownloadProviderTest {
    private val format = FormatId.newBuilder().setItag(140).build()
    private val dir: Path = Files.createTempDirectory("sabr")

    /** Segment 0 is the init segment, 1..[last] are media of 5 s each. */
    private class Server(val last: Long) : SabrSegments {
        val asked = mutableListOf<Pair<Long, Long>>()

        fun bytes(number: Long) = ByteArray(1000 + number.toInt()) { (number * 31 + it).toByte() }

        override suspend fun nextSegment(request: PlaybackRequest): Segment? {
            val number = request.segment
            asked += number to request.segmentStartTimeMs
            if (number > last) return null
            val header = MediaHeader.newBuilder().setIsInitSeg(number == 0L)
                .setStartMs(if (number == 0L) 0 else (number - 1) * 5000).build()
            return Segment(header, number, mutableListOf(bytes(number)), if (number == 0L) 0 else 5000)
        }

        override fun getEndSegmentNumber(formatId: FormatId): Long? = last.takeIf { asked.isNotEmpty() }
    }

    private val server = Server(last = 6)
    private val whole = (0..6L).map { server.bytes(it) }.reduce { a, b -> a + b }

    /** What the database holds: a copy, as the item in memory is gone after a restart. */
    private var saved: DownloadItem? = null

    @After
    fun cleanUp() {
        dir.toFile().deleteRecursively()
    }

    private fun newItem() = DownloadItem(
        id = 1, type = FileType.AUDIO, videoId = "v", fileName = "f",
        path = Files.createFile(dir.resolve("f")), downloadSize = whole.size.toLong(),
    ).also { saved = it.copy() }

    /** One run of the service's loop with a new provider; pauses after [chunks]. */
    private fun run(item: DownloadItem, chunks: Int = Int.MAX_VALUE): DownloadProgressResult? = runBlocking {
        val provider = SabrDownloadProvider(format, server) { saved = it.copy() }
        var result: DownloadProgressResult? = null
        item.path.sink(StandardOpenOption.APPEND).buffer().use { sink ->
            var n = 0
            while (n++ < chunks && result !is DownloadProgressResult.DownloadComplete && result !is DownloadProgressResult.Failed) {
                result = provider.downloadNextChunk(item, sink)
            }
        }
        result
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun fileSha() = sha(Files.readAllBytes(saved!!.path))

    @Test
    fun theLastSegmentIsInTheFile() {
        assertEquals(DownloadProgressResult.DownloadComplete, run(newItem()))
        assertEquals(whole.size.toLong(), Files.size(saved!!.path))
        assertEquals(sha(whole), fileSha())
    }

    @Test
    fun pausedAndResumedTheFileIsTheSame() {
        run(newItem(), chunks = 3)
        server.asked.clear()
        assertEquals(DownloadProgressResult.DownloadComplete, run(saved!!.copy()))
        assertEquals(sha(whole), fileSha())
        assertEquals("goes on where it stopped", 4L to 15_000L, server.asked.first())
    }

    @Test
    fun pausedAfterEveryChunkTheFileIsTheSame() {
        run(newItem(), chunks = 1)
        repeat(5) { run(saved!!.copy(), chunks = 1) }
        assertEquals(sha(whole), fileSha())
    }

    @Test
    fun bytesWrittenAfterTheLastSavedStateAreCutOff() {
        run(newItem(), chunks = 2)
        Files.write(saved!!.path, ByteArray(700), StandardOpenOption.APPEND)
        run(saved!!.copy())
        assertEquals(sha(whole), fileSha())
    }

    @Test
    fun aHalfFileFromAnOldVersionStartsOver() {
        val item = newItem()
        Files.write(item.path, ByteArray(5000), StandardOpenOption.APPEND)
        item.currentDownloadPositionMillis = 15_000
        assertEquals(DownloadProgressResult.DownloadComplete, run(item))
        assertEquals(sha(whole), fileSha())
    }

    @Test
    fun aCompleteDownloadCountsAsFinishedEvenIfTheSizeWasWrong() {
        val item = newItem().also { it.downloadSize = whole.size + 50L }
        run(item)
        assertTrue(saved!!.isFinished)
        assertEquals(DownloadProgressResult.DownloadComplete, run(saved!!.copy()))
        assertEquals(sha(whole), fileSha())
    }
}
