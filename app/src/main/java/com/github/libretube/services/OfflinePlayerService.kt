package com.github.libretube.services

import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaItem.SubtitleConfiguration
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import com.github.libretube.constants.IntentData
import com.github.libretube.db.DatabaseHelper
import com.github.libretube.db.DatabaseHolder.Database
import com.github.libretube.db.obj.DownloadWithItems
import com.github.libretube.db.obj.filterByTab
import com.github.libretube.enums.FileType
import com.github.libretube.extensions.parcelable
import com.github.libretube.extensions.setMetadata
import com.github.libretube.extensions.toAndroidUri
import com.github.libretube.extensions.updateParameters
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.parcelable.PlayerData
import com.github.libretube.repo.UserDataRepositoryHelper
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.activities.NoInternetActivity
import com.github.libretube.ui.fragments.DownloadTab
import com.github.libretube.ui.fragments.DownloadsFragmentPage.Companion.sortDownloadList
import com.github.libretube.ui.yt.YtTestHooks
import com.github.libretube.util.PlayingQueue
import kotlin.io.path.exists
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A service to play downloaded audio in the background
 */
@OptIn(UnstableApi::class)
open class OfflinePlayerService : AbstractPlayerService() {
    override val isOfflinePlayer: Boolean = true
    private var noInternetService: Boolean = false

    private var downloadWithItems: DownloadWithItems? = null

    // YT: deleted downloads skipped in a row (see startPlayback)
    private var ytMissingSkips = 0
    private lateinit var playerData: PlayerData

    private val scope = CoroutineScope(Dispatchers.Main)

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            // YT: not when the player is only emptied for the next video
            if (playbackState == Player.STATE_ENDED && isRealEnd()) {
                playNextVideo()
            }

            // add video to watch history when playback starts
            if (playbackState == Player.STATE_READY && PlayerHelper.watchHistoryEnabled) {
                val watchHistoryEntry = downloadWithItems?.download?.toStreamItem()
                    ?.toWatchHistoryEntry(exoPlayer?.currentPosition)?: return

                scope.launch(Dispatchers.IO) {
                    runCatching {
                        UserDataRepositoryHelper.userDataRepository.addToWatchHistory(watchHistoryEntry)
                    }
                }
            }
        }
    }

    override suspend fun onServiceCreated(args: Bundle) {
        if (args.isEmpty) return

        playerData = args.parcelable(IntentData.playerData)!!
        noInternetService = args.getBoolean(IntentData.noInternet, false)
        isAudioOnlyPlayer = args.getBoolean(IntentData.audioOnly, false)

        // YT: a queue put back after a restart (YtQueueResume) is kept as it is
        if (!playerData.keepQueue) PlayingQueue.clear()

        this.videoId = if (playerData.shuffle) {
            withContext(Dispatchers.IO) {
                if (playerData.downloadTab == DownloadTab.PLAYLIST) {
                    Database.downloadDao()
                        .getDownloadPlaylistById(playerData.playlistId!!).downloadVideos.randomOrNull()
                } else {
                    Database.downloadDao().getAll().filterByTab(playerData.downloadTab!!)
                        .randomOrNull()?.download
                }
            }?.videoId
        } else {
            playerData.videoId
        } ?: return

        exoPlayer?.addListener(playerListener)
        trackSelector?.updateParameters {
            setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, isAudioOnlyPlayer)
        }

        if (!playerData.keepQueue) fillQueue()
    }

    override fun getIntentActivity(): Class<*> {
        return if (noInternetService) NoInternetActivity::class.java else MainActivity::class.java
    }

    /**
     * Attempt to start an audio player with the given download items
     */
    override suspend fun startPlayback() {
        super.startPlayback()

        val downloadWithItems = withContext(Dispatchers.IO) {
            Database.downloadDao().findById(videoId)
        }
        if (downloadWithItems == null) {
            // YT: a download deleted since the queue was put together (a queue kept over a
            // restart): its item is skipped instead of the queue stopping there; at most once per
            // item in a row, so a queue of deleted downloads cannot go round under repeat-all
            if (ytMissingSkips++ < PlayingQueue.size()) playNextVideo()
            return
        }
        ytMissingSkips = 0
        this.downloadWithItems = downloadWithItems

        PlayingQueue.updateCurrent(downloadWithItems.download.toStreamItem())

        // YT: loaded anew after a playback error: on where it failed; else where it was left.
        // Known before the player prepares, so it starts there instead of jumping
        val resume = ytResume.take(videoId)
        val position = resume?.positionMs ?: if (watchPositionsEnabled) {
            withContext(Dispatchers.IO) { DatabaseHelper.getWatchPosition(videoId) }
                ?.takeUnless { DatabaseHelper.isVideoWatched(it, downloadWithItems.download.duration) }
        } else null

        setSponsorBlockSegments(
            downloadWithItems.downloadSponsorBlockSegments.map { it.toSegment() }
        )

        setMediaItem(downloadWithItems)
        position?.let { exoPlayer?.seekTo(it) }

        // automatically start playback when using the audio player
        exoPlayer?.playWhenReady = resume?.play ?: (PlayerHelper.playAutomatically || isAudioOnlyPlayer)
        exoPlayer?.prepare()
    }

    private fun setMediaItem(downloadWithItems: DownloadWithItems) {
        val downloadFiles = downloadWithItems.downloadItems.filter { it.path.exists() }

        val videoUri = downloadFiles.firstOrNull { it.type == FileType.VIDEO }?.path?.toAndroidUri()
        val audioUri = downloadFiles.firstOrNull { it.type == FileType.AUDIO }?.path?.toAndroidUri()
        val subtitleInfo = downloadFiles.firstOrNull { it.type == FileType.SUBTITLE }

        val videoSource = videoUri?.let { videoUri ->
            val videoItem = MediaItem.Builder()
                .setUri(videoUri)
                .setMetadata(downloadWithItems)
                .build()

            ProgressiveMediaSource.Factory(FileDataSource.Factory())
                .createMediaSource(videoItem)
        }

        val audioSource = audioUri?.let { audioUri ->
            val audioItem = MediaItem.Builder()
                .setUri(audioUri)
                .setMetadata(downloadWithItems)
                .build()

            ProgressiveMediaSource.Factory(FileDataSource.Factory())
                .createMediaSource(audioItem)
        }

        val subtitleSource = subtitleInfo?.let { subtitleInfo ->
            val subtitle = SubtitleConfiguration.Builder(subtitleInfo.path.toAndroidUri())
                .setMimeType(MimeTypes.APPLICATION_TTML)
                .setLanguage(subtitleInfo.language ?: "en")
                .build()

            SingleSampleMediaSource.Factory(FileDataSource.Factory())
                .createMediaSource(subtitle, C.TIME_UNSET)
        }

        var mediaSource: MediaSource? = null
        listOfNotNull(videoSource, audioSource, subtitleSource).forEach { source ->
            mediaSource =
                if (mediaSource == null) source else MergingMediaSource(mediaSource!!, source)
        }

        // YT: in audio-only mode a download without its own audio file plays its video file's
        // sound (the video track is off); stopping here ended the whole queue at such a video
        val playable = YtOfflineAudio.playable(
            hasVideo = videoSource != null,
            hasAudio = audioSource != null,
            hasAny = mediaSource != null,
            audioOnly = isAudioOnlyPlayer
        )
        if (mediaSource == null || !playable) {
            stopSelf()
            return
        }
        if (YtOfflineAudio.soundFromVideo(videoSource != null, audioSource != null, isAudioOnlyPlayer)) {
            YtTestHooks.log("YtQueue") { "audio only from the video file id=${downloadWithItems.download.videoId}" }
        }

        exoPlayer?.setMediaSource(mediaSource!!)

        trackSelector?.updateParameters {
            setPreferredTextRoleFlags(C.ROLE_FLAG_CAPTION)
            setPreferredTextLanguage(subtitleInfo?.language ?: "en")
        }
    }

    private suspend fun fillQueue() {
        if (playerData.downloadTab == DownloadTab.PLAYLIST) {
            var videos = withContext(Dispatchers.IO) {
                Database.downloadDao().getDownloadPlaylistById(playerData.playlistId!!)
            }.downloadVideos

            if (playerData.shuffle) videos = listOf(videos.first { it.videoId == videoId }) +
                    videos.filter { it.videoId != videoId }.shuffled()
            else if (playerData.downloadSortingOrder != null) videos =
                sortDownloadList(videos, playerData.downloadSortingOrder!!)
            PlayingQueue.setStreams(videos.map { it.toStreamItem() })
        } else {
            var downloads = withContext(Dispatchers.IO) {
                Database.downloadDao().getAll()
            }
                .filterByTab(playerData.downloadTab!!)
                .map { it.download }

            if (playerData.shuffle) downloads = downloads.shuffled()
            else if (playerData.downloadSortingOrder != null) downloads =
                sortDownloadList(downloads, playerData.downloadSortingOrder!!)

            PlayingQueue.add(*downloads.map { it.toStreamItem() }.toTypedArray())
        }
    }

    /**
     * Stop the service when app is removed from the task manager.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        onDestroy()
    }
}
