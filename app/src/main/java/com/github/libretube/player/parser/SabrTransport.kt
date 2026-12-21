package com.github.libretube.player.parser

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.PlaceholderDataSource
import androidx.media3.datasource.TransferListener
import com.github.libretube.ui.dialogs.ShareDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import okio.buffer
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * YT: one SABR request; the parts of the answer are handed over in their order, while the rest
 * is still on its way. Cancelling the coroutine ends the request; an HTTP error is a
 * [SabrException].
 */
interface SabrTransport {
    suspend fun post(url: String, body: ByteArray, onPart: (UmpParser.Part) -> Unit)
}

/** YT: told what really came over the network, and when. */
interface SabrMeter {
    fun started()
    fun bytes(count: Int)
    fun ended()
}

/**
 * YT: tells ExoPlayer's bandwidth estimate about an answer. The data source cannot do that: it
 * hands out segments that are in memory already (nearly no time, so far too fast) or waits for an
 * answer that also carries the other track (far too slow).
 */
@OptIn(UnstableApi::class)
class BandwidthSabrMeter(
    private val listener: TransferListener,
    private val spec: DataSpec = DataSpec(Uri.EMPTY),
) : SabrMeter {
    override fun started() = listener.onTransferStart(PlaceholderDataSource.INSTANCE, spec, true)
    override fun bytes(count: Int) = listener.onBytesTransferred(PlaceholderDataSource.INSTANCE, spec, true, count)
    override fun ended() = listener.onTransferEnd(PlaceholderDataSource.INSTANCE, spec, true)
}

class OkHttpSabrTransport(
    private val client: OkHttpClient = shared,
    private val meter: SabrMeter? = null,
) : SabrTransport {
    override suspend fun post(url: String, body: ByteArray, onPart: (UmpParser.Part) -> Unit) {
        // ideally we would use HTTP3 here, like the official, however okhttp does not support it
        val request = Request.Builder()
            .url(url)
            .addHeader("Content-Type", CONTENT_TYPE)
            .addHeader("Accept-Encoding", ENCODING)
            .addHeader("Accept", ACCEPT)
            .addHeader("Origin", ShareDialog.YOUTUBE_FRONTEND_URL)
            .addHeader("Referer", "${ShareDialog.YOUTUBE_FRONTEND_URL}/")
            .addHeader("User-Agent", USER_AGENT)
            .post(body.toRequestBody(CONTENT_TYPE.toMediaType()))
            .build()

        val call = client.newCall(request)
        coroutineScope {
            // the reading below blocks its thread: only ending the call from outside ends it, e.g.
            // after a seek. Unconfined, so it needs no thread that may be blocked itself.
            val ender = launch(Dispatchers.Unconfined) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                withContext(Dispatchers.IO) { read(call, onPart) }
            } catch (e: IOException) {
                // a cancelled call fails with "Canceled": that is no error of the connection
                currentCoroutineContext().ensureActive()
                throw e
            } finally {
                ender.cancel()
            }
        }
    }

    private fun read(call: Call, onPart: (UmpParser.Part) -> Unit) = call.execute().use { response ->
        if (!response.isSuccessful) throw SabrException.http(response.code)
        val source = metered(response.body.source()).buffer()
        meter?.started()
        try {
            while (true) onPart(UmpParser.readPart(source) ?: break)
        } finally {
            meter?.ended()
        }
    }

    private fun metered(source: Source) = object : ForwardingSource(source) {
        override fun read(sink: Buffer, byteCount: Long): Long =
            super.read(sink, byteCount).also { if (it > 0) meter?.bytes(it.toInt()) }
    }

    companion object {
        /** One client for all videos: they share its connections and threads. */
        private val shared by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(2, TimeUnit.MINUTES)
                .build()
        }

        private const val CONTENT_TYPE = "application/x-protobuf"
        private const val ENCODING = "identity"
        private const val ACCEPT = "application/vnd.yt-ump"
        private const val USER_AGENT = "com.google.visionos.youtube/1.02(RealityDevice14,1; U; CPU visionOS 25_6_0 like Mac OS X; GB)"
    }
}
