package com.github.libretube.player.parser

import com.google.protobuf.MessageLite
import misc.Common.FormatId
import video_streaming.FormatInitializationMetadataOuterClass.FormatInitializationMetadata
import video_streaming.MediaHeaderOuterClass.MediaHeader
import video_streaming.NextRequestPolicyOuterClass.NextRequestPolicy
import video_streaming.SabrRedirectOuterClass.SabrRedirect
import video_streaming.StreamProtectionStatusOuterClass.StreamProtectionStatus
import video_streaming.UmpPartId.UMPPartId

/** Builds the parts of SABR answers for the tests. */
object SabrAnswers {
    val AUDIO: FormatId = FormatId.newBuilder().setItag(140).setLastModified(1).setXtags("").build()

    val VIDEO: FormatId = FormatId.newBuilder().setItag(137).setLastModified(1).setXtags("").build()

    private fun part(type: UMPPartId, message: MessageLite) = UmpParser.Part(type, message.toByteArray())

    fun init(end: Long = 9, format: FormatId = AUDIO) = part(
        UMPPartId.FORMAT_INITIALIZATION_METADATA,
        FormatInitializationMetadata.newBuilder().setVideoId("v").setFormatId(format)
            .setEndSegmentNumber(end).setEndTimeMs(end * 5000).build()
    )

    fun redirect(url: String) = part(UMPPartId.SABR_REDIRECT, SabrRedirect.newBuilder().setUrl(url).build())

    fun backoff(ms: Int) = part(UMPPartId.NEXT_REQUEST_POLICY, NextRequestPolicy.newBuilder().setBackoffTimeMs(ms).build())

    fun protection(status: Int) =
        part(UMPPartId.STREAM_PROTECTION_STATUS, StreamProtectionStatus.newBuilder().setStatus(status).build())

    fun reload() = UmpParser.Part(UMPPartId.RELOAD_PLAYER_RESPONSE, ByteArray(0))

    fun header(number: Long, headerId: Int, size: Int) = part(
        UMPPartId.MEDIA_HEADER,
        MediaHeader.newBuilder().setHeaderId(headerId).setVideoId("v").setItag(140).setFormatId(AUDIO)
            .setSequenceNumber(number).setIsInitSeg(number == 0L).setStartMs(maxOf(0, number - 1) * 5000)
            .setDurationMs(if (number == 0L) 0 else 5000).setContentLength(size.toLong()).build()
    )

    fun media(headerId: Int, bytes: ByteArray) = UmpParser.Part(UMPPartId.MEDIA, byteArrayOf(headerId.toByte()) + bytes)

    fun end(headerId: Int) = UmpParser.Part(UMPPartId.MEDIA_END, byteArrayOf(headerId.toByte()))

    fun segment(number: Long, bytes: ByteArray = ByteArray(10) { number.toByte() }, headerId: Int = 0) =
        listOf(header(number, headerId, bytes.size), media(headerId, bytes), end(headerId))

    /** [parts] as the server writes them: varint type, varint size, data (all below 128 bytes here). */
    fun ump(vararg parts: UmpParser.Part): ByteArray = parts.fold(ByteArray(0)) { all, part ->
        check(part.data.size < 128)
        all + part.type.number.toByte() + part.data.size.toByte() + part.data
    }
}
