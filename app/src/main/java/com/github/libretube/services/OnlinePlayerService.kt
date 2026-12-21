package com.github.libretube.services

import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaItem.SubtitleConfiguration
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import com.github.libretube.R
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.SubscriptionHelper
import com.github.libretube.api.obj.Segment
import com.github.libretube.api.obj.Streams
import com.github.libretube.constants.IntentData
import com.github.libretube.db.DatabaseHelper
import com.github.libretube.extensions.TAG
import com.github.libretube.extensions.parcelable
import com.github.libretube.extensions.setMetadata
import com.github.libretube.extensions.toastFromMainThread
import com.github.libretube.extensions.updateParameters
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.helpers.PlayerHelper.getSubtitleRoleFlags
import com.github.libretube.helpers.ProxyHelper
import com.github.libretube.helpers.YtChannelPause
import com.github.libretube.helpers.YtChannelSpeed
import com.github.libretube.helpers.YtSpeedRules
import com.github.libretube.parcelable.PlayerData
import com.github.libretube.player.SabrMediaSource
import com.github.libretube.player.manifest.SabrManifest
import com.github.libretube.repo.UserDataRepositoryHelper
import com.github.libretube.ui.yt.YtTestHooks
import com.github.libretube.util.DeArrowUtil
import com.github.libretube.util.PlayingQueue
import com.github.libretube.util.YoutubeHlsPlaylistParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Loads the selected videos audio in background mode with a notification area.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
open class OnlinePlayerService : AbstractPlayerService() {
    override val isOfflinePlayer: Boolean = false

    // PlaylistId/ChannelId for autoplay
    private var playlistId: String? = null
    private var channelId: String? = null
    private var startTimestampSeconds: Long? = null

    /**
     * The response that gets when called the Api.
     */
    private var streams: Streams? = null

    private val scope = CoroutineScope(Dispatchers.Main)

    /*
    Current job that's loading a new video (the value is null if no video is loading at the moment).
     */
    private var fetchVideoInfoJob: Job? = null

    // YT: attempts to bring a failed live stream back, in a row (see YtLiveRecovery)
    private var liveAttempts = 0

    // YT: the queue a fresh start cleared, until its first video loaded (see YtStreamFailure)
    private var ytQueueBefore: YtStreamFailure.QueueBefore? = null

    // YT: whether the video before started with its channel's own speed (see applyChannelSpeed)
    private var lastWasChannelSpeed = false

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // the stream plays again: a later error gets its attempts anew
            if (isPlaying) liveAttempts = 0
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_ENDED -> {
                    if (isRealEnd()) playNextVideo(relatedStreams = streams?.relatedStreams)
                }

                Player.STATE_IDLE -> {
                    // YT: an error also ends in IDLE: the service recovers or shows it on the
                    // page (handlePlaybackError); only a player stopped on purpose ends it
                    exoPlayer?.playerError?.let {
                        handlePlaybackError(it)
                        return
                    }
                    onDestroy()
                }

                Player.STATE_BUFFERING -> {}
                Player.STATE_READY -> {
                    // save video to watch history when the video starts playing or is being resumed
                    // waiting for the player to be ready since the video can't be claimed to be watched
                    // while it did not yet start actually, but did buffer only so far
                    if (PlayerHelper.watchHistoryEnabled) {
                        val watchHistoryEntry = streams?.toStreamItem(videoId)
                            ?.toWatchHistoryEntry(exoPlayer?.currentPosition) ?: return

                        scope.launch(Dispatchers.IO) {
                            runCatching {
                                UserDataRepositoryHelper.userDataRepository.addToWatchHistory(watchHistoryEntry)
                            }
                        }
                    }
                }
            }
        }
    }

    override suspend fun onServiceCreated(args: Bundle) {
        val playerData = args.parcelable<PlayerData>(IntentData.playerData)
        if (playerData == null) {
            stopSelf()
            return
        }
        isAudioOnlyPlayer = args.getBoolean(IntentData.audioOnly)

        // get the intent arguments
        videoId = playerData.videoId!!
        playlistId = playerData.playlistId
        channelId = playerData.channelId
        startTimestampSeconds = playerData.timestamp

        // YT: the queue before is kept aside, put back if this first video fails to load
        if (!playerData.keepQueue) {
            ytQueueBefore = YtStreamFailure.QueueBefore.take()
            PlayingQueue.clear()
        }

        exoPlayer?.addListener(playerListener)
        trackSelector?.updateParameters {
            setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, isAudioOnlyPlayer)
        }
    }

    override suspend fun startPlayback() {
        super.startPlayback()

        val timestampMs = startTimestampSeconds?.times(1000) ?: 0L
        startTimestampSeconds = null

        // stop any previous task for loading video info
        fetchVideoInfoJob?.cancelAndJoin()

        // start loading the video info while keeping a reference to the job
        // so that it can be canceled once a different video is loaded
        val ytLoadingId = videoId
        fetchVideoInfoJob = scope.launch {
            streams = withContext(Dispatchers.IO) {
                try {
                    MediaServiceRepository.instance.getStreams(videoId).let {
                        DeArrowUtil.deArrowStreams(it, videoId)
                    }
                } catch (e: Exception) {
                    // YT: a newer video was picked: no error for this one
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    Log.e(TAG(), e.stackTraceToString())
                    // YT: the page shows why, with retry / open in YouTube / next (YtStreamFailure)
                    withContext(Dispatchers.Main) { ytLoadFailed(ytLoadingId, e) }
                    return@withContext null
                }
            } ?: return@launch
            ytQueueBefore = null

            streams?.toStreamItem(videoId)?.let {
                // save the current stream to the queue
                PlayingQueue.updateCurrent(it)

                if (!PlayingQueue.hasNext()) {
                    PlayingQueue.updateQueue(it, playlistId, channelId)
                }

                // update feed item with newer information, e.g. more up-to-date views
                SubscriptionHelper.submitFeedItemChange(it.toFeedItem())
            }

            launch {
                val segments = getSponsorBlockSegments()
                withContext(Dispatchers.Main) { setSponsorBlockSegments(segments) }
            }

            withContext(Dispatchers.Main) {
                setStreamSource()
                configurePlayer(timestampMs)
            }
        }

        fetchVideoInfoJob?.join()
        fetchVideoInfoJob = null
    }

    /** YT: tells the page (playlist metadata) that [id]'s streams failed; a toast if no page is in sight. */
    private fun ytLoadFailed(id: String, error: Exception) {
        if (id != videoId) return
        val extras = YtStreamFailure.failed(id, error, ytQueueBefore)
        ytQueueBefore = null
        extras.putString(IntentData.videoId, id)
        updatePlaylistMetadata { setExtras(extras) }
        val kind = YtStreamFailure.kindOf(extras) ?: return
        // a video made private or deleted disappears from the feed and the upcoming queue
        YtStreamFailure.forget(id, kind)
        if (!YtStreamFailure.pageShowing) toastFromMainThread(YtStreamFailure.titleRes(kind))
    }

    private fun isLive() = streams?.isLive == true || exoPlayer?.isCurrentMediaItemLive == true

    override fun recover(error: PlaybackException): Boolean =
        if (isLive()) recoverLive(error) else recoverPlayback(error)

    /** YT: starts the live stream anew after [error]; false if the service gives up (VOD, too many tries). */
    private fun recoverLive(error: PlaybackException): Boolean {
        val action = YtLiveRecovery.decide(isLive(), error.errorCode, liveAttempts)
        if (action == YtLiveRecovery.Action.GIVE_UP) return false
        val delay = YtLiveRecovery.delayMs(liveAttempts)
        liveAttempts++
        Log.w(TAG(), "live stream failed (${error.errorCodeName}), $action, attempt $liveAttempts")
        YtTestHooks.log("YtLive") { "error=${error.errorCodeName} action=$action attempt=$liveAttempts" }
        val id = videoId
        handler.postDelayed({
            // a different video was picked meanwhile
            if (id != videoId) return@postDelayed
            when (action) {
                YtLiveRecovery.Action.SEEK_TO_LIVE_EDGE -> exoPlayer?.apply {
                    seekToDefaultPosition()
                    prepare()
                }
                // fresh stream urls: the old ones may have expired or been refused
                else -> navigateVideo(id)
            }
        }, delay)
        return true
    }

    /**
     * YT: a channel with its own speed ("Für diesen Kanal merken") starts with it; the next video
     * of another channel goes back to the general speed.
     */
    private fun applyChannelSpeed() {
        val channelId = YtChannelPause.channelId(streams?.uploaderUrl)
        val stored = YtChannelSpeed.find(channelId)?.speed
        val speed = YtSpeedRules.startSpeed(stored, YtChannelSpeed.generalSpeed(), lastWasChannelSpeed)
        lastWasChannelSpeed = stored != null
        if (speed != null) exoPlayer?.setPlaybackSpeed(speed)
    }

    private fun configurePlayer(seekToPositionMs: Long) {
        // YT: a live stream starts at its live edge; a saved position or a link's time belongs
        // to a window that has moved on since (and a position outside the live window fails
        // with ERROR_CODE_BEHIND_LIVE_WINDOW)
        if (streams?.isLive == true) {
            ytResume.take(videoId)
            exoPlayer?.apply {
                playWhenReady = PlayerHelper.playAutomatically || isAudioOnlyPlayer
                prepare()
            }
            return
        }

        applyChannelSpeed()

        // YT: loaded anew after a playback error: on where it failed, playing or paused as before
        val resume = ytResume.take(videoId)
        // seek to the previous position if available
        if (resume != null) {
            exoPlayer?.seekTo(resume.positionMs)
        } else if (seekToPositionMs != 0L) {
            exoPlayer?.seekTo(seekToPositionMs)
        } else if (com.github.libretube.util.YtMusicRules.restoreSavedPosition(
                watchPositionsEnabled,
                com.github.libretube.helpers.YtMusicPlayback.isMusic(streams),
                com.github.libretube.helpers.YtMusicPlayback.fromStart,
            )
        ) {
            // YT: music starts at 0:00 instead of where it was left (setting "Musik von vorn")
            scope.launch(Dispatchers.IO) {
                UserDataRepositoryHelper.userDataRepository.getFromWatchHistory(videoId)?.metadata?.positionMillis?.let {
                    if (!DatabaseHelper.isVideoWatched(it, streams?.duration)) {
                        withContext(Dispatchers.Main) { exoPlayer?.seekTo(it) }
                    }
                }
            }
        }

        exoPlayer?.apply {
            // automatically start playback when using the audio player
            playWhenReady = resume?.play ?: (PlayerHelper.playAutomatically || isAudioOnlyPlayer)
            prepare()
        }
    }

    private suspend fun getSponsorBlockSegments(): List<Segment> {
        return runCatching {
            MediaServiceRepository.instance.getSegments(
                videoId,
                sponsorBlockConfig.keys.toList(),
                listOf("skip", "mute", "full", "poi", "chapter")
            ).segments
        }.getOrElse { emptyList() }
    }

    override fun navigateVideo(videoId: String) {
        this.streams = null
        // YT: another video starts with its own attempts; a retry of the same live stream keeps them
        if (!isVideoIdSet() || videoId != this.videoId) liveAttempts = 0
        // YT: a video that failed as gone for everyone leaves the queue once another one plays
        YtStreamFailure.leave(videoId)

        super.navigateVideo(videoId)
    }

    /**
     * Sets the [MediaItem] with the [streams] into the [exoPlayer]
     */
    private fun setStreamSource() {
        val streams = streams ?: return

        when {
            // SABR
            // skip SABR for livestreams, as the player impl has no support for it
            !streams.isLive && streams.serverAbrStreamingUrl != null && streams.videoPlaybackUstreamerConfig != null -> {
                val sabrMediaSourceFactory = SabrMediaSource.Factory(
                    SabrManifest(videoId, streams)
                )
                val mediaItem = createMediaItem(
                    streams.serverAbrStreamingUrl.toUri(),
                    "application/vnd.yt-ump",
                    streams
                )
                val mediaSource = sabrMediaSourceFactory.createMediaSource(mediaItem)
                val mediaSources = listOf<MediaSource>(mediaSource) + streams.subtitles.map {
                    val format = Format.Builder()
                        .setSampleMimeType(it.mimeType)
                        .setLanguage(it.code)
                        .setRoleFlags(getSubtitleRoleFlags(it))
                        .build()
                    val subtitleParserFactory = DefaultSubtitleParserFactory()
                    val extractorsFactory = ExtractorsFactory {
                        arrayOf(
                            SubtitleExtractor(
                                subtitleParserFactory.create(format), format
                            )
                        )
                    }
                    val progressiveMediaSourceFactory = ProgressiveMediaSource.Factory(
                        DefaultDataSource.Factory(this), extractorsFactory
                    ).setLoadOnlySelectedTracks(true)
                    try {
                        // `enableLazyLoadingWithSingleTrack` is private
                        val method =
                            ProgressiveMediaSource.Factory::class.java.getDeclaredMethod(
                                "enableLazyLoadingWithSingleTrack",
                                Int::class.java,
                                Format::class.java
                            )
                        method.isAccessible = true
                        method.invoke(
                            progressiveMediaSourceFactory, SubtitleExtractor.TRACK_ID,
                            format
                                .buildUpon()
                                .setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES)
                                .setCodecs(format.sampleMimeType)
                                .setCueReplacementBehavior(
                                    subtitleParserFactory.getCueReplacementBehavior(
                                        format
                                    )
                                )
                                .build()
                        )
                    } catch (e: Exception) {
                        Log.w(
                            this::class.simpleName,
                            "failed to set subtitle lazy-loading: ${e.stackTrace}"
                        )
                    }
                    progressiveMediaSourceFactory.createMediaSource(MediaItem.fromUri(it.url!!))
                }.toList()

                exoPlayer?.setMediaSource(MergingMediaSource(*mediaSources.toTypedArray()))
                return
            }
            // DASH
            !streams.isLive && streams.videoStreams.any { it.url?.startsWith("sabr://") != true } -> {
                // only use the dash manifest generated by YT if either it's a livestream or no other source is available
                val dashUri =
                    if (streams.isLive && !streams.dash.isNullOrBlank()) {
                            streams.dash.toUri()
                    } else {
                        PlayerHelper.createDashSource(streams.copy(videoStreams = streams.videoStreams.filter {
                            it.url?.startsWith("sabr://") != true
                        }), this)
                    }

                val mediaItem = createMediaItem(dashUri, MimeTypes.APPLICATION_MPD, streams)
                exoPlayer?.setMediaItem(mediaItem)
            }
            // HLS as last fallback
            streams.hls != null -> {
                val hlsMediaSourceFactory = HlsMediaSource.Factory(DefaultDataSource.Factory(this))
                    .setPlaylistParserFactory(YoutubeHlsPlaylistParser.Factory())

                val mediaItem = createMediaItem(
                    streams.hls.toUri(),
                    MimeTypes.APPLICATION_M3U8,
                    streams
                )
                val mediaSource = hlsMediaSourceFactory.createMediaSource(mediaItem)

                exoPlayer?.setMediaSource(mediaSource)
                return
            }
            // NO STREAM FOUND
            else -> {
                toastFromMainThread(R.string.unknown_error)
                return
            }
        }
    }

    private fun getSubtitleConfigs(): List<SubtitleConfiguration> = streams?.subtitles?.map {
        val roleFlags = getSubtitleRoleFlags(it)
        SubtitleConfiguration.Builder(it.url!!.toUri())
            .setRoleFlags(roleFlags)
            .setLanguage(it.code)
            .setMimeType(it.mimeType).build()
    }.orEmpty()

    private fun createMediaItem(uri: Uri, mimeType: String, streams: Streams) =
        MediaItem.Builder()
            .setUri(uri)
            .setMimeType(mimeType)
            .setSubtitleConfigurations(getSubtitleConfigs())
            .setMetadata(streams, videoId)
            .build()
}
