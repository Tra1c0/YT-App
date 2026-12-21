package com.github.libretube.player.parser

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.github.libretube.LibreTubeApp
import com.github.libretube.api.poToken.PoTokenGenerator
import com.github.libretube.helpers.DisplayHelper
import com.github.libretube.player.manifest.Representation
import com.github.libretube.player.manifest.SabrManifest
import com.github.libretube.repo.SabrSegments
import com.google.protobuf.ByteString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import misc.Common.FormatId
import video_streaming.BufferedRangeOuterClass.BufferedRange
import video_streaming.ClientAbrStateOuterClass.ClientAbrState
import video_streaming.FormatInitializationMetadataOuterClass.FormatInitializationMetadata
import video_streaming.MediaCapabilitiesOuterClass.MediaCapabilities
import video_streaming.MediaCapabilitiesOuterClass.MediaCapabilities.VideoFormatCapability
import video_streaming.MediaHeaderOuterClass.MediaHeader
import video_streaming.NextRequestPolicyOuterClass.NextRequestPolicy
import video_streaming.PlaybackCookieOuterClass.PlaybackCookie
import video_streaming.SabrContextSendingPolicyOuterClass.SabrContextSendingPolicy
import video_streaming.SabrContextUpdateOuterClass.SabrContextUpdate
import video_streaming.SabrContextUpdateOuterClass.SabrContextUpdate.SabrContextWritePolicy
import video_streaming.SabrErrorOuterClass.SabrError
import video_streaming.SabrRedirectOuterClass.SabrRedirect
import video_streaming.StreamProtectionStatusOuterClass.StreamProtectionStatus
import video_streaming.StreamerContextOuterClass.StreamerContext
import video_streaming.StreamerContextOuterClass.StreamerContext.SabrContext
import video_streaming.UmpPartId.UMPPartId
import video_streaming.VideoPlaybackAbrRequestOuterClass.VideoPlaybackAbrRequest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

class PlaybackRequest(
    /* Format for which new media data is being requested */
    val format: FormatId,
    /* Position of the player in milliseconds */
    val playerPosition: Long,
    /* Multiplier applied to the speed at which content is played. */
    val playbackSpeed: Float,
    /* Sequence number of which segment is loaded */
    val segment: Long,
    /* List of segments which are buffered for the format */
    val segmentStartTimeMs: Long,
    /* List of segments which are buffered for the format */
    val bufferedSegments: List<Long>,
) {
    companion object {
        /**
         * YT: the format's start (init segment). The answer also brings the first media, so it
         * names where playback starts: asked for 0:00, that media was loaded for nothing.
         */
        fun initRequest(
            format: FormatId, playerPosition: Long, playbackSpeed: Float,
        ): PlaybackRequest = PlaybackRequest(
            format, playerPosition, playbackSpeed, 0, playerPosition, emptyList()
        )
    }
}

/**
 * A segment of a media stream.
 *
 * Contains metadata, such as the position in the stream, its own duration, as well the raw
 * media data.
 */
data class Segment(
    /** Header of the media segment containing metadata. */
    val header: MediaHeader,
    /** Sequence number indicating the position of the segment in the media stream. */
    val sequenceNumber: Long,
    /** Raw media data for the segment. */
    val data: MutableList<ByteArray>,
    /** Duration of the segment in milliseconds. */
    val duration: Long,
) {
    /**
     * Length of the media data.
     */
    fun length(): Int = data.sumOf { it.size }
}

/**
 * An initialized format within a video stream.
 */
private data class InitializedFormat(
    /** Identifier of the format. */
    val id: FormatId,
    /** Segments that have been downloaded for this format. */
    val downloadedSegments: MutableMap<Long, Segment> = mutableMapOf(),
    /** Segments that have been downloaded for this format. */
    val bufferedSegments: MutableMap<Long, Segment> = mutableMapOf(),
    /** Sequence number of the last segment in the format. */
    val endSegmentNumber: Long,
    /** Initial segment containing metadata about the stream,
     *  such as the position of the other segments.
     **/
    var initSegment: Segment? = null,
    /** Duration of the format in milliseconds. */
    val duration: Long,
) {
    /** Returns a list of all downloaded segments for the format. */
    fun getSegment(sequenceNumber: Long): Segment? {
        val segment = downloadedSegments.remove(sequenceNumber)
            ?: initSegment?.takeIf { it.sequenceNumber == sequenceNumber }
            ?: return null
        // mark retrieved segment as buffered
        bufferedSegments[sequenceNumber] = segment.copy(data = mutableListOf())
        return segment
    }

    /** Returns a list of all downloaded segments for the format. */
    fun buildBufferedRanges(): List<BufferedRange> =
        bufferedSegments.entries.union(downloadedSegments.entries).sortedBy { it.key }
        .fold(mutableListOf<MutableList<Pair<Long, Segment>>>()) { acc, (id, segment) ->
            val previousId = acc.lastOrNull()?.lastOrNull()?.first
            if (previousId?.plus(1) != id) {
                //we found a discontinuity, create a new partition
                acc.add(mutableListOf())
            }
            acc.lastOrNull()!!.add(Pair(id, segment))
            acc
        }.map { partition ->
            val duration = partition.sumOf { it.second.duration }
            val (firstId, firstSegment) = partition.first()
            BufferedRange.newBuilder().setFormatId(id).setStartTimeMs(firstSegment.header.startMs)
                .setDurationMs(duration).setStartSegmentIndex(firstId.toInt())
                .setEndSegmentIndex(partition.last().first.toInt()).build()
        }

    /**
     * Whether the format has non-retrieved data.
     */
    fun hasSegment(segmentNumber: Long): Boolean =
        downloadedSegments.containsKey(segmentNumber) || initSegment?.sequenceNumber == segmentNumber
}

/**
 * A SABR/UMP streaming client.
 *
 * Handles the fetching and processing of streaming media data using the UMP protocol.
 */
@OptIn(UnstableApi::class)
class SabrClient internal constructor(
    /** Unique identifier for the SABR stream resource. */
    private val videoId: String,
    /** The URL pointing to the SABR/UMP stream. */
    var url: String,
    /** UStreamer configuration data. */
    private val ustreamerConfig: ByteString,
    private val transport: SabrTransport,
    private val tokens: SabrTokens,
    private val device: SabrDevice,
) : SabrSegments {
    /** Po (Proof of Origin) Token. */
    private var poToken: ByteString? = null


    /** YT: the token on its way since the server first asked for one. */
    private var tokenRequest: Deferred<ByteString?>? = null

    /** YT: the server sends no more media without a (valid) token. */
    private var tokenRequired = false

    private var fatalError: SabrException? = null

    /** YT: audio and video share this client: one request at a time, each waits for the other's. */
    private val mutex = Mutex()

    /** Audio format video format */
    private var audioFormat: Representation? = null
    /** Optional video format */
    private var videoFormat: Representation? = null

    constructor(manifest: SabrManifest) : this(
        manifest.videoId,
        manifest.serverAbrStreamingUri.toString(),
        ByteString.copyFrom(manifest.videoPlaybackUstreamerConfig),
        OkHttpSabrTransport(meter = BandwidthSabrMeter(DefaultBandwidthMeter.getSingletonInstance(LibreTubeApp.instance))),
        WebViewTokens,
        SabrDevice(
            supportsHdr = { DisplayHelper.supportsHdr(LibreTubeApp.instance) },
            bitrate = { DefaultBandwidthMeter.getSingletonInstance(LibreTubeApp.instance).bitrateEstimate },
        ),
    )

    init {
        poToken = tokens.cached(videoId)?.let { ByteString.copyFrom(it) }
    }

    /**
     * Initialized formats.
     *
     * A format is initialized when the stream sends a [UMPPartId.FORMAT_INITIALIZATION_METADATA] part,
     * containing the metadata of the format.
     *
     * Each format is identified by its `itag`.
     */
    private val initializedFormats = mutableMapOf<Int, InitializedFormat>()

    /**
     * Partial segments that are being processed.
     *
     * Segments are stored here temporarily until they are fully processed.
     */
    private val partialSegments = mutableMapOf<Int, Segment>()

    /** Sequence number of the request. */
    private var requestNumber = 1

    /**
     * PlaybackCookie
     *
     * This cookie needs to be passed to subsequent requests.
     */
    private var playbackCookie: PlaybackCookie? = null

    /**
     * Back off time until the server accepts the next request in milliseconds.
     *
     * When set, the client should wait the specified amount of time before making another
     * request. The server will not send any further data during this period.
     */
    private var backoffTime: Int? = null

    /** SABR contexts for the stream. */
    private val sabrContexts = mutableMapOf<Int, SabrContext>()

    /** Active SABR contexts that should be sent with requests. */
    private val activeSabrContexts = mutableSetOf<Int>()

    /** Timestamp of the last seek */
    var lastSeekMs: Long? = null

    /** Timestamp when the last request was made  */
    private var lastRequestMs: Long? = null

    /**
     * Timestamp when the user/player last selected a format.
     *
     * For us, all format selections are manual, as we do not let the server decide the format.
     **/
    var lastManualFormatSelectionMs: Long? = null

    /**
     * Timestamp when the user last made an action.
     *
     * This is likely the same as [lastManualFormatSelectionMs] for us,
     * as we handle no other actions.
     **/
    var lastActionMs: Long? = null

    /** YT: the player takes no video anymore (audio only): the server must not send it. */
    fun deselectVideo() {
        videoFormat?.let { dropped += it.stream.itag!! }
        videoFormat = null
    }

    /** YT: formats the player no longer takes; only [nextSegment] touches what is known of them. */
    private val dropped = ConcurrentHashMap.newKeySet<Int>()

    @OptIn(UnstableApi::class)
    fun selectFormat(representation: Representation) {
        if (videoFormat == representation || audioFormat == representation) {
            return
        }

        if (MimeTypes.isAudio(representation.format.containerMimeType)) {
            audioFormat = representation
        } else if (MimeTypes.isVideo(representation.format.containerMimeType)) {
            videoFormat = representation
        }
    }

    /**
     * Get the number of the last segment.
     *
     * Calling [getNextSegment] with [PlaybackRequest.segment] set to a value larger than the last
     * segment number will crash the client.
     */
    override fun getEndSegmentNumber(formatId: FormatId): Long? = initializedFormats[formatId.itag]?.endSegmentNumber

    /**
     * Returns the segment specified in [request], or null if the server does not send it.
     * Segments are usually of a length between 2 and 10 seconds.
     *
     * Cancelling the coroutine ends the running request.
     */
    override suspend fun nextSegment(request: PlaybackRequest): Segment? = mutex.withLock {
        fatalError?.let { throw it }
        val itag = request.format.itag

        Log.d(TAG, "nextSegment: loading media data for $itag at position ${request.playerPosition}")

        dropped.toList().forEach {
            initializedFormats.remove(it)
            dropped.remove(it)
        }

        // synchronize buffered segments with the actually buffered segments from the player
        initializedFormats[itag]?.bufferedSegments?.keys?.retainAll(request.bufferedSegments)

        var format = initializedFormats[itag]
        if (format == null || !format.hasSegment(request.segment)) {
            // the server has nothing past the end of the stream
            if (format != null && format.endSegmentNumber > 0 && request.segment > format.endSegmentNumber) return null

            // remove segments that where downloaded, but never requested by the player
            // (e.g. due to seeking), to avoid keeping them around forever and thus leaking memory
            format?.downloadedSegments?.clear()

            // fetch new data
            askUntilSent(request)

            // the metadata may have come with this answer, and the format may not be selected
            format = format ?: initializedFormats[itag]

            // clear previous formats to prevent advertising stale data to the server/buffering them
            // we only dio this after requesting new data, to avoid accidentally clearing to the currently selected format,
            // e.g. killing the current buffer
            initializedFormats.keys.retainAll { audioFormat?.stream?.itag == it || videoFormat?.stream?.itag == it }
        }
        return format?.getSegment(request.segment)
    }

    /** [nextSegment] for a caller that blocks; interrupting its thread cancels the request. */
    fun getNextSegment(playbackRequest: PlaybackRequest): Segment? = runBlocking { nextSegment(playbackRequest) }

    /**
     * YT: asks for the segment of [request] until it is there. An answer without media is normal:
     * the server redirects, names a pause or waits for a token, and expects the same question
     * again. After [MAX_ROUNDS] answers it is left to the caller (retry, new streams).
     */
    private suspend fun askUntilSent(request: PlaybackRequest) {
        for (round in 1..MAX_ROUNDS) {
            val urlBefore = url
            val tokenSent = poToken != null
            tokenRequired = false
            // a segment cut off with the last answer is not continued by the next one
            partialSegments.clear()

            fetchStreamData(request, audioFormat, videoFormat)
            if (initializedFormats[request.format.itag]?.hasSegment(request.segment) == true) return

            when {
                tokenRequired -> awaitToken(tokenSent)
                url != urlBefore || (backoffTime ?: 0) > 0 -> Unit
                round < MAX_ROUNDS -> device.wait(EMPTY_WAIT_MS * round)
            }
        }
        Log.w(TAG, "askUntilSent: no segment ${request.segment} after $MAX_ROUNDS answers")
    }

    /** The server insists on a token: waits for it, or gives up on these streams. */
    private suspend fun awaitToken(tokenSent: Boolean) {
        if (tokenSent && tokenRequest == null) {
            // the client for the new streams must not start with it again
            tokens.forget(videoId)
            throw SabrException("Attestation required", staleStreams = true)
        }
        poToken = requestToken().await()
        tokenRequest = null
        if (poToken == null) throw SabrException("Attestation required, no token", staleStreams = true)
    }

    /**
     * Has a token made in the background: until the server insists on it, the video plays without,
     * so neither a slow nor a broken WebView may hold it up.
     */
    private fun requestToken(): Deferred<ByteString?> = tokenRequest ?: tokenScope.async {
        try {
            tokens.create(videoId)?.let { ByteString.copyFrom(it) }
        } catch (e: Exception) {
            Log.w(TAG, "no PoToken for $videoId", e)
            null
        }
    }.also { tokenRequest = it }

    /**
     * Fetches streaming data from the URL.
     */
    private suspend fun fetchStreamData(
        playbackRequest: PlaybackRequest,
        audioFormat: Representation?,
        videoFormat: Representation?,
    ) {
        backoffTime?.takeIf { it > 0 }?.let { backoff ->
            Log.i(TAG, "fetchStreamData: Waiting for ${backoff}ms before making a request")
            device.wait(backoff.toLong().coerceAtMost(MAX_BACKOFF_MS))
        }
        backoffTime = null
        // a token made in the background goes with the next request
        tokenRequest?.takeIf { it.isCompleted }?.let {
            poToken = it.await() ?: poToken
            tokenRequest = null
        }

        val now = device.now()
        val xtags = audioFormat?.formatId()?.xtags?.ifEmpty { null }?.let { Xtags(it) }

        val playerTimeMs = playbackRequest.segmentStartTimeMs
        val clientState = ClientAbrState.newBuilder()
            .setPlayerTimeMs(playerTimeMs)
            // only set for mobile clients
            .setMediaCapabilities(
                MediaCapabilities.newBuilder()
                    .setHdrModeBitmask(if (device.supportsHdr()) 3 else 0)
                    .addAllVideoFormatCapabilities(
                        VideoFormatCapability.VideoCodec.entries.map {
                            VideoFormatCapability.newBuilder()
                                .setVideoCodec(it.ordinal)
                                .setIs10BitSupported(true)
                                .setEfficient(true)
                                .build()
                        }
                    )
                    .build()
            )
            .setEnabledTrackTypesBitfield(if (videoFormat == null) 1 else 0)
            .setPlaybackRate(playbackRequest.playbackSpeed)
            .setElapsedWallTimeMs(lastRequestMs?.let { now -  it } ?: 0 )
            .setTimeSinceLastSeek(lastSeekMs?.let { now - it } ?: 0)
            .setTimeSinceLastManualFormatSelectionMs(lastManualFormatSelectionMs?.let { now - it } ?: 0)
            .setTimeSinceLastActionMs(lastActionMs?.let { now - it } ?: 0)
            .setAudioTrackId(audioFormat?.stream?.audioTrackId.orEmpty())
            .setDrcEnabled(audioFormat?.stream?.isDrc ?: false || xtags?.isDrcAudio() ?: false)
            .setEnableVoiceBoost(xtags?.isVoiceBoosted() ?: false)
            .setClientViewportIsFlexible(false)
            .setBandwidthEstimate(device.bitrate())
            .setStickyResolution(max(videoFormat?.stream?.height ?: 0, 360))
            .setClientViewportHeight(max(videoFormat?.stream?.height ?: 0, 360))
            .setClientViewportWidth(max(videoFormat?.stream?.width ?: 0, 640))
            .setLastManualSelectedResolution(max(videoFormat?.stream?.height ?: 0, 360))
            .setVisibility(1)
            .build()

        val playbackRequest = VideoPlaybackAbrRequest.newBuilder().setClientAbrState(clientState)
            .setPlayerTimeMs(playerTimeMs)
            .setVideoPlaybackUstreamerConfig(ustreamerConfig)
            .addAllPreferredAudioFormatIds(listOfNotNull(audioFormat?.formatId()))
            .addAllPreferredVideoFormatIds(listOfNotNull(videoFormat?.formatId()))
            .addAllSelectedFormatIds(initializedFormats.values.map { it.id }.toList())
            .addAllBufferedRanges(initializedFormats.values.flatMap { it.buildBufferedRanges() })
            .setStreamerContext(
                StreamerContext.newBuilder()
                    .setPoToken(poToken ?: ByteString.empty())
                    .setClientInfo(
                        StreamerContext.ClientInfo.newBuilder()
                            .setClientName(101)
                            .setClientVersion("1.02")
                            .setDeviceMake("Apple")
                            .setDeviceModel("RealityDevice14,1")
                            .setOsName("visionOS")
                            .setOsVersion("25.6.0.23O471")
                            .build()
                    )
                    .addAllSabrContexts(activeSabrContexts.mapNotNull { sabrContexts[it] })
                    .addAllUnsentSabrContexts(
                        sabrContexts.keys.filter { it !in activeSabrContexts })
                    .setPlaybackCookie(playbackCookie?.toByteString() ?: ByteString.empty())
                    .build()
            )
            .build()

        lastRequestMs = device.now()
        transport.post("$url&rn=${requestNumber++}", playbackRequest.toByteArray(), ::processPart)
    }

    /**
     * Parse a UMP Part, handling its contents as appropriate.
     *
     * @throws Exception if parsing fails or the part is invalid
     */
    private fun processPart(part: UmpParser.Part) {
        when (part.type) {
            UMPPartId.MEDIA_HEADER -> {
                val header = MediaHeader.parseFrom(part.data)
                val videoId = header.videoId
                val headerId = header.headerId
                val sequenceNumber = header.sequenceNumber
                val duration = if (header.hasDurationMs()) header.durationMs else {
                    ((header.timeRange.durationTicks.toDouble() / header.timeRange.timescale.toDouble()) * 1000).toLong()
                }

                if (videoId != this.videoId) {
                    Log.e(TAG, "processPart: Received unexpected media header for $videoId")
                    throw SabrException("Header mismatch")
                }

                // its media is skipped then, as for a repeated segment
                val format = initializedFormats[header.formatId.itag]
                    ?: return Unit.also { Log.w(TAG, "processPart: media of an unknown format ${header.formatId.itag}") }

                if (format.downloadedSegments.containsKey(sequenceNumber)) {
                    Log.w(TAG, "processPart: Segment $sequenceNumber is already downloaded. Ignoring.")
                    return
                }

                Log.v(TAG, "processPart: Enqueuing partial segment $headerId")
                partialSegments[headerId] = Segment(
                    header = header,
                    sequenceNumber = sequenceNumber,
                    data = mutableListOf(),
                    duration = duration
                )
            }

            UMPPartId.MEDIA -> {
                val parser = UmpParser(part.data)
                val headerId = parser.readVarint()?.toInt()!!

                // repeated segment are skipped, when their header is found and their not added
                // to the partial segment queue
                val segment = partialSegments[headerId] ?: return
                //TODO: decompress gzipped data (not send for the WEB client)
                segment.data.add(parser.data())
            }

            UMPPartId.MEDIA_END -> {
                val parser = UmpParser(part.data)
                val headerId = parser.readVarint()?.toInt()!!
                val segment = partialSegments.remove(headerId) ?: return
                Log.v(TAG, "processPart: Dequeuing partial segment $headerId")

                val segmentLength = segment.length()
                if (segmentLength != segment.header.contentLength.toInt()) {
                    Log.w(
                        TAG,
                        "processPart: Content length mismatch for segment $headerId: expected ${segment.header.contentLength}, got $segmentLength"
                    )
                    // YT: dropped and asked for again
                    return
                }

                val format = initializedFormats[segment.header.formatId.itag] ?: return
                format.downloadedSegments[segment.sequenceNumber] = segment

                if (segment.header.isInitSeg) {
                    format.initSegment = segment
                }
            }

            UMPPartId.NEXT_REQUEST_POLICY -> {
                val policy = NextRequestPolicy.parseFrom(part.data)
                backoffTime = policy.backoffTimeMs
                playbackCookie = policy.playbackCookie
            }

            UMPPartId.FORMAT_INITIALIZATION_METADATA -> {
                val metadata = FormatInitializationMetadata.parseFrom(part.data)

                val duration = metadata.endTimeMs
                val endSegmentNumber = metadata.endSegmentNumber
                val formatId = metadata.formatId
                val itag = formatId.itag

                if (initializedFormats.containsKey(itag)) {
                    Log.w(TAG, "processPart: Skipping already initialized format `$itag`")
                    return
                }

                val format = InitializedFormat(
                    id = formatId,
                    endSegmentNumber = endSegmentNumber,
                    duration = duration
                )
                initializedFormats[itag] = format
            }

            UMPPartId.SABR_REDIRECT -> {
                val redirect = SabrRedirect.parseFrom(part.data)
                url = redirect.url
            }

            UMPPartId.SABR_CONTEXT_UPDATE -> {
                val contextUpdate = SabrContextUpdate.parseFrom(part.data)

                if (contextUpdate.writePolicy == SabrContextWritePolicy.KEEP_EXISTING &&
                    sabrContexts.containsKey(contextUpdate.type)) {
                    return
                }

                if (contextUpdate.sendByDefault) {
                    activeSabrContexts.add(contextUpdate.type)
                }

                sabrContexts[contextUpdate.type] =
                    SabrContext.newBuilder().setType(contextUpdate.type)
                        .setValue(contextUpdate.value).build()
            }

            UMPPartId.SABR_CONTEXT_SENDING_POLICY -> {
                val policy = SabrContextSendingPolicy.parseFrom(part.data)

                policy.startPolicyList.forEach { startPolicy ->
                    if (!activeSabrContexts.contains(startPolicy)) {
                        Log.v(TAG, "processPart: Server requested to enable SABR Context Update ($startPolicy)")
                        activeSabrContexts.add(startPolicy)
                    }
                }

                policy.stopPolicyList.forEach { stopPolicy ->
                    if (activeSabrContexts.contains(stopPolicy)) {
                        Log.v(TAG, "processPart: Server requested to disable SABR Context Update ($stopPolicy)")
                        activeSabrContexts.remove(stopPolicy)
                    }
                }

                policy.discardPolicyList.forEach { discardPolicy ->
                    if (activeSabrContexts.contains(discardPolicy)) {
                        Log.v(TAG, "processPart: Server requested to discard SABR Context Update ($discardPolicy)")
                        sabrContexts.remove(discardPolicy)
                    }
                }
            }

            UMPPartId.RELOAD_PLAYER_RESPONSE -> {
                // this is called if the streams are expired or a new configuration feature needs to be set
                // YT: the player service loads the streams anew and goes on at the same place
                throw fail(SabrException("Server requested player reload", staleStreams = true))
            }

            UMPPartId.STREAM_PROTECTION_STATUS -> {
                val status = StreamProtectionStatus.parseFrom(part.data)
                // https://github.com/coletdjnz/yt-dlp-dev/blob/5c0c2963396009a92101bc6e038b61844368409d/yt_dlp/extractor/youtube/_streaming/sabr/part.py
                when (status.status) {
                    1 -> Log.i(TAG, "processPart: [StreamProtectionStatus] OK")
                    2 -> {
                        Log.i(TAG, "processPart: [StreamProtectionStatus] Attestation pending.")
                        // YT: the token goes with a later request
                        if (poToken == null) requestToken()
                    }
                    3 -> tokenRequired = true
                    else -> Log.e(TAG, "processPart: Unknown StreamProtectionStatus (${status.status})")
                }
            }

            UMPPartId.SABR_ERROR -> {
                val error = SabrError.parseFrom(part.data)
                Log.e(TAG, "processPart: Received SABR error: ${error.type} (${error.code})")
                throw fail(SabrException("SABR error: ${error.type} (${error.code})", staleStreams = true))
            }

            else -> {
                Log.w(TAG, "processPart: Unhandled UMP part ${part.type}")
            }
        }
    }

    /** Keeps [error] for every request after this one: these streams are used up. */
    private fun fail(error: SabrException) = error.also { fatalError = it }

    companion object {
        private const val TAG = "SabrStream"

        /** So many answers without the wanted segment are followed up before it is an error. */
        private const val MAX_ROUNDS = 6
        private const val EMPTY_WAIT_MS = 250L

        /** The longest pause the server can impose; the loader would seem to hang. */
        private const val MAX_BACKOFF_MS = 30_000L

        /** Tokens outlive the video they were asked for: the next start of it finds them. */
        private val tokenScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

/** YT: where [SabrClient] gets its PoTokens (raw bytes) from. */
interface SabrTokens {
    /** The token made for [videoId] before, if there is one. */
    fun cached(videoId: String): ByteArray?

    /** Makes a token; null if this device cannot. */
    suspend fun create(videoId: String): ByteArray?

    /** The server refused the token made for [videoId]. */
    fun forget(videoId: String)
}

/** YT: what [SabrClient] tells the server about the device, and its clock. */
class SabrDevice(
    val supportsHdr: () -> Boolean,
    val bitrate: () -> Long,
    val now: () -> Long = System::currentTimeMillis,
    val wait: suspend (Long) -> Unit = { delay(it) },
)

private object WebViewTokens : SabrTokens {
    override fun cached(videoId: String): ByteArray? = PoTokenGenerator.tokens.cached(videoId)
    override suspend fun create(videoId: String): ByteArray? =
        if (PoTokenGenerator.supportsWebView) PoTokenGenerator.tokens.create(videoId) else null
    override fun forget(videoId: String) = PoTokenGenerator.tokens.forget(videoId)
}
