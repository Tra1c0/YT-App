package com.github.libretube.services

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent.FLAG_CANCEL_CURRENT
import android.app.PendingIntent.FLAG_UPDATE_CURRENT
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.Builder
import androidx.core.app.PendingIntentCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.util.contains
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.github.libretube.LibreTubeApp.Companion.DOWNLOAD_CHANNEL_NAME
import com.github.libretube.R
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.YtDislikes
import com.github.libretube.api.obj.PipedStream
import com.github.libretube.api.obj.Streams
import com.github.libretube.constants.IntentData
import com.github.libretube.db.DatabaseHolder.Database
import com.github.libretube.db.obj.Download
import com.github.libretube.db.obj.DownloadChapter
import com.github.libretube.db.obj.DownloadItem
import com.github.libretube.enums.FileType
import com.github.libretube.enums.NotificationId
import com.github.libretube.extensions.TAG
import com.github.libretube.extensions.formatAsFileSize
import com.github.libretube.extensions.parcelableExtra
import com.github.libretube.extensions.toLocalDate
import com.github.libretube.extensions.toastFromMainDispatcher
import com.github.libretube.extensions.toastFromMainThread
import com.github.libretube.helpers.DownloadHelper
import com.github.libretube.helpers.DownloadHelper.getNotificationId
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.NetworkHelper
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.helpers.ProxyHelper
import com.github.libretube.obj.DownloadStatus
import com.github.libretube.parcelable.DownloadData
import com.github.libretube.receivers.NotificationReceiver
import com.github.libretube.receivers.NotificationReceiver.Companion.ACTION_DOWNLOAD_PAUSE
import com.github.libretube.receivers.NotificationReceiver.Companion.ACTION_DOWNLOAD_RESUME
import com.github.libretube.receivers.NotificationReceiver.Companion.ACTION_DOWNLOAD_STOP
import com.github.libretube.repo.DownloadProgressResult
import com.github.libretube.repo.DownloadProvider
import com.github.libretube.repo.RawByteStreamDownloadProvider
import com.github.libretube.repo.SabrDownloadProvider
import com.github.libretube.ui.activities.MainActivity
import java.net.HttpURLConnection
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.path.createFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.div
import kotlin.io.path.fileSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.buffer
import okio.sink

/**
 * Download service with custom implementation of downloading using [HttpURLConnection].
 */
class DownloadService : LifecycleService() {
    private val binder = LocalBinder()

    // YT: one thread at a time, as before; without a job of its own, so that nothing goes on
    // after the service ended
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)

    private lateinit var notificationManager: NotificationManager
    private lateinit var summaryNotificationBuilder: Builder

    private val queue = YtDownloadQueue(DownloadHelper.MAX_CONCURRENT_DOWNLOADS)

    /** YT: [stopServiceIfDone] ran; a page may still be bound and resume a download then. */
    @Volatile
    private var stopped = false
    private var lastStartId = 0
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val _downloadFlow = MutableSharedFlow<Pair<Int, DownloadStatus>>()
    val downloadFlow: SharedFlow<Pair<Int, DownloadStatus>> = _downloadFlow

    /**
     * Cache that contains all the already-loaded video info.
     */
    private val cachedStreamsInfo: MutableMap<String, Streams> = mutableMapOf()

    override fun onCreate() {
        super.onCreate()
        IS_DOWNLOAD_RUNNING = true
        notifyForeground()
        registerNetworkChangedCallback()
        sendBroadcast(Intent(ACTION_SERVICE_STARTED).setPackage(packageName))
    }

    /**
     * Listen for network changes and pause the download if the network connection becomes metered
     *
     * YT: once per service: every start command used to add a callback, and the system reports
     * the present network to each new one, which paused everything on mobile data.
     */
    private fun registerNetworkChangedCallback() {
        val connectivityManager = getSystemService<ConnectivityManager>() ?: return
        val guard = YtMeteredGuard(connectivityManager.activeNetwork)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                super.onAvailable(network)

                // pause all downloads when switching to a metered connection
                if (guard.pauses(network, NetworkHelper.isNetworkMetered(this@DownloadService))) {
                    queue.pauseAll().forEach(::emitPaused)
                }
            }
        }
        // the system limits the number of callbacks per app
        runCatching { connectivityManager.registerDefaultNetworkCallback(callback) }
            .onSuccess { networkCallback = callback }
            .onFailure { Log.e(TAG(), "network callback refused", it) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        lastStartId = startId
        // YT: started again while a page kept the stopped service bound: onCreate does not run then
        if (stopped) {
            stopped = false
            notifyForeground()
        }

        val downloadId = intent?.getIntExtra("id", -1)
        when (intent?.action) {
            ACTION_DOWNLOAD_RESUME -> (intent.getIntArrayExtra("ids") ?: intArrayOf(downloadId!!)).forEach(::resume)
            ACTION_DOWNLOAD_PAUSE -> pause(downloadId!!)
            ACTION_DOWNLOAD_STOP -> stop(downloadId!!)
            ACTION_RESUME_ALL -> resumeAll()
        }

        val downloadData = intent?.parcelableExtra<DownloadData>(IntentData.downloadData)
        if (downloadData == null) {
            // YT: nothing to do (e.g. "Pause" on an old notification) must not keep the service
            stopServiceIfDone()
            return START_NOT_STICKY
        }
        val videoId = downloadData.videoId

        prepare {
            val streams = loadStreamsInfo(videoId) ?: return@prepare

            storeVideoMetadata(videoId, streams)

            val downloadItems = streams.toDownloadItems(downloadData)
            for (downloadItem in downloadItems) {
                start(downloadItem)
            }
        }

        return START_NOT_STICKY
    }

    /** YT: runs [block] on the service's thread and keeps the service until it is through. */
    private fun prepare(block: suspend CoroutineScope.() -> Unit) {
        queue.hold()
        lifecycleScope.launch(dispatcher) {
            try {
                block()
            } finally {
                queue.release()
                stopServiceIfDone()
            }
        }
    }

    private suspend fun loadStreamsInfo(videoId: String): Streams? {
        if (cachedStreamsInfo.contains(videoId))
            return cachedStreamsInfo[videoId]

        val streams = try {
            withContext(Dispatchers.IO) {
                MediaServiceRepository.instance.getStreams(videoId)
            }
        } catch (e: Exception) {
            Log.e(TAG(), e.stackTraceToString())
            toastFromMainDispatcher(e.localizedMessage.orEmpty())
            return null
        }

        cachedStreamsInfo[videoId] = streams
        return streams
    }

    private suspend fun storeVideoMetadata(videoId: String, streams: Streams) {
        val thumbnailTargetPath = getDownloadPath(DownloadHelper.THUMBNAIL_DIR, videoId)

        val download = Download(
            videoId,
            streams.title,
            streams.description,
            streams.uploader,
            streams.duration,
            streams.uploadTimestamp?.toLocalDate(),
            thumbnailTargetPath,
            streams.uploaderUrl,
            streams.views,
            streams.likes,
            YtDislikes.instance.of(videoId),
        )
        Database.downloadDao().insertDownload(download)

        for (chapter in streams.chapters) {
            val downloadChapter = DownloadChapter(
                videoId = videoId,
                name = chapter.title,
                start = chapter.start,
                thumbnailUrl = chapter.image
            )
            Database.downloadDao().insertDownloadChapter(downloadChapter)
        }

        // asynchronously load the remaining metadata
        // this allows the main thread to already start the actual download items (i.e. video/audio)
        // while the thumbnail and SponsorBlock segments are loaded in the background
        coroutineScope {
            launch(Dispatchers.IO) {
                downloadExtraVideoMetadata(videoId, streams.thumbnailUrl, thumbnailTargetPath)
            }
        }
    }

    /**
     * Download the thumbnail and SponsorBlock segments for the given [videoId].
     */
    private suspend fun downloadExtraVideoMetadata(
        videoId: String,
        thumbnailUrl: String,
        thumbnailTargetPath: Path
    ) {
        coroutineScope {
            launch {
                val segmentData = try {
                    val categories = PlayerHelper.getSponsorBlockCategories()
                    MediaServiceRepository.instance.getSegments(videoId, categories.map { it.key })
                } catch (e: Exception) {
                    Log.e(TAG(), "failed to download SponsorBlock segments for $videoId")
                    Log.e(TAG(), e.stackTraceToString())
                    return@launch
                }

                Database.downloadDao().insertSponsorBlockSegments(
                    segmentData.segments.map { it.toDownloadSegment(videoId) }
                )
            }

            launch {
                try {
                    ImageHelper.downloadImage(
                        this@DownloadService,
                        thumbnailUrl,
                        thumbnailTargetPath
                    )
                } catch (e: Exception) {
                    Log.e(TAG(), "failed to download image $thumbnailUrl")
                    Log.e(TAG(), e.stackTraceToString())
                }
            }
        }
    }

    /**
     * Download file and emit [DownloadStatus] to the collectors of [downloadFlow]
     * and notification.
     */
    @SuppressLint("UnsafeOptInUsageError")
    private suspend fun selectFormatAndDownloadFile(item: DownloadItem): Boolean {
        val streams = loadStreamsInfo(item.videoId) ?: return false.also { giveUp(item) }
        return if (item.type == FileType.SUBTITLE) {
            // subtitles are always plain files and don't use SABR
            val subtitle = streams.subtitles.firstOrNull { it.code == item.language } ?: return false.also { giveUp(item) }
            downloadFile(item, RawByteStreamDownloadProvider(subtitle.url!!.toHttpUrl()))
        } else {
            val selectedStream = selectMatchingStream(streams, item) ?: return false.also { giveUp(item) }
            if (selectedStream.url?.startsWith("http") == true) {
                downloadFile(item, RawByteStreamDownloadProvider(selectedStream.url!!.toHttpUrl()))
            } else {
                val sabrDownloader = SabrDownloadProvider(item, streams, selectedStream)
                downloadFile(item, sabrDownloader)
            }
        }
    }

    /**
     * Starts and progresses until the download is canceled or finished; true if it is complete.
     *
     * You should probably not call this directly, call [selectFormatAndDownloadFile].
     */
    private suspend fun downloadFile(
        item: DownloadItem,
        downloadProvider: DownloadProvider,
    ): Boolean {
        val notificationBuilder = getNotificationBuilder(item)
        setResumeNotification(notificationBuilder, item)

        var finished = item.isFinished
        val sink = item.path.sink(StandardOpenOption.APPEND).buffer()
        try {
            var numberOfTries = 0
            while (queue.isRunning(item.id) && !finished) {
                when (val result = downloadProvider.downloadNextChunk(item, sink)) {
                    DownloadProgressResult.DownloadComplete -> finished = true
                    DownloadProgressResult.Failed -> {
                        if (numberOfTries < MAX_SEGMENT_RETRIES) {
                            // try to download segment again after a short delay
                            delay(200)
                            numberOfTries++
                        } else {
                            giveUp(item)
                        }
                    }
                    is DownloadProgressResult.Progressed -> {
                        numberOfTries = 0
                        val totalRead = item.path.fileSize()
                        _downloadFlow.emit(
                            item.id to DownloadStatus.Progress(
                                result.bytes,
                                totalRead,
                                item.downloadSize
                            )
                        )
                        updateNotification(notificationBuilder, item, totalRead.toInt())
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toastFromMainThread("${getString(R.string.download)}: ${e.message}")
            Log.e(this@DownloadService::class.java.name, e.stackTraceToString())
            giveUp(item)
            _downloadFlow.emit(item.id to DownloadStatus.Error(e.message.toString(), e))
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { sink.close() }.onFailure { Log.e(this@DownloadService.TAG(), "closing ${item.fileName}", it) }
            }
        }

        if (finished) {
            setPauseNotification(notificationBuilder, item, true)
            _downloadFlow.emit(item.id to DownloadStatus.Completed)
        } else if (queue.isPaused(item.id)) {
            setPauseNotification(notificationBuilder, item, false)
        }
        return finished
    }

    /** YT: pauses [item] after an error; a new try asks for its streams anew (urls run out). */
    private fun giveUp(item: DownloadItem) {
        queue.pause(item.id)
        cachedStreamsInfo.remove(item.videoId)
    }

    /** YT: the one loop of the download [id], which already has its place in the [queue]. */
    private fun launchDownload(id: Int) {
        lifecycleScope.launch(dispatcher) {
            val item = Database.downloadDao().findDownloadItemById(id)
            // each way out without a finished file has to leave the state "running": what still
            // runs when its loop ends was resumed in between and is started again (see ended)
            if (item == null) queue.remove(id)
            val finished = try {
                item != null && selectFormatAndDownloadFile(item)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // e.g. the file is gone or cannot be opened
                Log.e(this@DownloadService.TAG(), "download $id failed", e)
                queue.pause(id)
                toastFromMainThread("${getString(R.string.download)}: ${e.message}")
                false
            }
            if (!finished) _downloadFlow.emit(id to DownloadStatus.Paused)

            queue.ended(id, finished)
            startWaitingDownloads()
            stopServiceIfDone()
        }
    }

    /** Starts the downloads that wait for a free place, as many as there are places. */
    private fun startWaitingDownloads() {
        while (true) launchDownload(queue.next() ?: return)
    }

    private fun updateNotification(
        notificationBuilder: Builder,
        item: DownloadItem,
        totalRead: Int
    ) {
        notificationBuilder
            .setContentText(
                totalRead.formatAsFileSize() + " / " +
                        item.downloadSize.formatAsFileSize()
            )
            .setProgress(
                item.downloadSize.toInt(),
                totalRead,
                false
            )
        notificationManager.notify(
            item.getNotificationId(),
            notificationBuilder.build()
        )
    }

    /**
     * Initiate a download using [DownloadItem] by creating file according to [FileType]
     * for the requested file.
     */
    private fun start(item: DownloadItem) {
        item.path = when (item.type) {
            FileType.AUDIO -> getDownloadPath(DownloadHelper.AUDIO_DIR, item.fileName)
            FileType.VIDEO -> getDownloadPath(DownloadHelper.VIDEO_DIR, item.fileName)
            FileType.SUBTITLE -> getDownloadPath(DownloadHelper.SUBTITLE_DIR, item.fileName)
        }.apply { deleteIfExists() }.createFile()

        prepare {
            item.id = Database.downloadDao().insertDownloadItem(item).toInt()

            when (queue.ask(item.id)) {
                YtDownloadQueue.Ask.START -> launchDownload(item.id)
                YtDownloadQueue.Ask.WAITS -> _downloadFlow.emit(item.id to DownloadStatus.Paused)
                YtDownloadQueue.Ask.RUNS_ALREADY -> Unit
            }
        }
    }

    /**
     * Resume download which may have been paused. Without a free place it waits for one.
     */
    fun resume(id: Int) {
        when (queue.ask(id)) {
            YtDownloadQueue.Ask.START -> {
                if (stopped) {
                    // YT: only a bound page keeps this service: it has to be started again, or it
                    // ends with that page, in the middle of the download
                    ContextCompat.startForegroundService(this, Intent(this, DownloadService::class.java))
                }
                launchDownload(id)
            }

            YtDownloadQueue.Ask.WAITS -> {
                toastFromMainThread(getString(R.string.concurrent_downloads_limit_reached))
                emitPaused(id)
            }

            // If file is already downloading then avoid new download job.
            YtDownloadQueue.Ask.RUNS_ALREADY -> Unit
        }
    }

    /**
     * Pause downloading job for given [id]. If no downloads are active, stop the service.
     */
    fun pause(id: Int) {
        queue.pause(id)
        emitPaused(id)
        stopServiceIfDone()
    }

    private fun emitPaused(id: Int) {
        lifecycleScope.launch(dispatcher) {
            _downloadFlow.emit(id to DownloadStatus.Paused)
        }
    }

    /**
     * Resume all downloads: Queue them all, then fill empty slots.
     */
    private fun resumeAll() = prepare {
        Database.downloadDao().getAll()
            .flatMap { it.downloadItems }
            .filter { !it.isFinished }
            .forEach { if (queue.ask(it.id) == YtDownloadQueue.Ask.START) launchDownload(it.id) }
    }

    /**
     * Stop downloading job for given [id]. If no downloads are active, stop the service.
     */
    private fun stop(id: Int) {
        queue.remove(id)
        prepare {
            _downloadFlow.emit(id to DownloadStatus.Stopped)

            val item = Database.downloadDao().findDownloadItemById(id) ?: return@prepare
            notificationManager.cancel(item.getNotificationId())
            Database.downloadDao().deleteDownloadItemById(id)
        }
    }

    /**
     * Stop service if no downloads are active
     */
    private fun stopServiceIfDone() {
        // YT: on the main thread like onStartCommand, so a new start cannot slip in between
        lifecycleScope.launch {
            if (!queue.idle || stopped) return@launch
            stopped = true
            ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_DETACH)
            sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
            // not if another start is on its way: onStartCommand goes on with this service then
            stopSelfResult(lastStartId)
        }
    }

    private fun selectMatchingStream(streams: Streams, item: DownloadItem): PipedStream? {
        val stream = when (item.type) {
            FileType.AUDIO -> streams.audioStreams
            FileType.VIDEO -> streams.videoStreams
            FileType.SUBTITLE -> null
        }
        return stream?.find {
            it.format == item.format && it.quality == item.quality && it.audioTrackLocale == item.language
        }
    }

    /**
     * Check whether the file downloading or not.
     */
    fun isDownloading(id: Int): Boolean {
        return queue.isRunning(id)
    }

    private fun notifyForeground() {
        notificationManager = getSystemService()!!

        summaryNotificationBuilder = Builder(this, DOWNLOAD_CHANNEL_NAME)
            .setSmallIcon(R.drawable.ic_launcher_lockscreen)
            .setContentTitle(getString(R.string.downloading))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setGroup(DOWNLOAD_NOTIFICATION_GROUP)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setGroupSummary(true)

        ServiceCompat.startForeground(
            this, NotificationId.DOWNLOAD_IN_PROGRESS.id, summaryNotificationBuilder.build(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
        )
    }

    private fun getNotificationBuilder(item: DownloadItem): Builder {
        val intent = Intent(this@DownloadService, MainActivity::class.java)
            .putExtra(IntentData.OPEN_DOWNLOADS, true)
        val activityIntent = PendingIntentCompat
            .getActivity(this@DownloadService, 0, intent, FLAG_CANCEL_CURRENT, false)

        return Builder(this, DOWNLOAD_CHANNEL_NAME)
            .setContentTitle("[${item.type}] ${item.fileName}")
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setContentIntent(activityIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .setGroup(DOWNLOAD_NOTIFICATION_GROUP)
    }

    private fun setResumeNotification(
        notificationBuilder: Builder,
        item: DownloadItem
    ) {
        notificationBuilder
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setWhen(System.currentTimeMillis())
            .setOngoing(true)
            .clearActions()
            .addAction(getPauseAction(item.id))
            .addAction(getStopAction(item.id))

        notificationManager.notify(item.getNotificationId(), notificationBuilder.build())
    }

    private fun setPauseNotification(
        notificationBuilder: Builder,
        item: DownloadItem,
        isCompleted: Boolean = false
    ) {
        notificationBuilder
            .setProgress(0, 0, false)
            .setOngoing(false)
            .clearActions()

        if (isCompleted) {
            notificationBuilder
                .setSmallIcon(R.drawable.ic_done)
                .setContentText(getString(R.string.download_completed))
        } else {
            notificationBuilder
                .setSmallIcon(R.drawable.ic_pause)
                .setContentText(getString(R.string.download_paused))
                .addAction(getResumeAction(item.id))
                .addAction(getStopAction(item.id))
        }
        notificationManager.notify(item.getNotificationId(), notificationBuilder.build())
    }

    private fun getResumeAction(id: Int): NotificationCompat.Action {
        val intent = Intent(this, NotificationReceiver::class.java)
            .setAction(ACTION_DOWNLOAD_RESUME)
            .putExtra("id", id)

        return NotificationCompat.Action.Builder(
            R.drawable.ic_play,
            getString(R.string.resume),
            PendingIntentCompat.getBroadcast(this, id, intent, FLAG_UPDATE_CURRENT, false)
        ).build()
    }

    private fun getPauseAction(id: Int): NotificationCompat.Action {
        val intent = Intent(this, NotificationReceiver::class.java)
            .setAction(ACTION_DOWNLOAD_PAUSE)
            .putExtra("id", id)

        return NotificationCompat.Action.Builder(
            R.drawable.ic_pause,
            getString(R.string.pause),
            PendingIntentCompat.getBroadcast(this, id, intent, FLAG_UPDATE_CURRENT, false)
        ).build()
    }

    private fun getStopAction(id: Int): NotificationCompat.Action {
        val intent = Intent(this, NotificationReceiver::class.java).apply {
            action = ACTION_DOWNLOAD_STOP
            putExtra("id", id)
        }

        // the request code must differ from the one of the pause/resume action
        val requestCode = Int.MAX_VALUE / 2 - id
        return NotificationCompat.Action.Builder(
            R.drawable.ic_stop,
            getString(R.string.stop),
            PendingIntentCompat.getBroadcast(this, requestCode, intent, FLAG_UPDATE_CURRENT, false)
        ).build()
    }

    /**
     * Get a [Path] from the corresponding download directory and the file name
     */
    private fun getDownloadPath(directory: String, fileName: String): Path {
        // YT: a name built from outside data can never point out of the download folder
        val dir = DownloadHelper.getDownloadDir(this, directory)
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.').ifEmpty { "download" }
        val path = (dir / safeName).normalize()
        require(path.startsWith(dir.normalize())) { "invalid download name" }
        return path
    }

    override fun onDestroy() {
        networkCallback?.let { runCatching { getSystemService<ConnectivityManager>()?.unregisterNetworkCallback(it) } }
        IS_DOWNLOAD_RUNNING = false
        sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return binder
    }

    inner class LocalBinder : Binder() {
        fun getService(): DownloadService = this@DownloadService
    }

    companion object {
        private const val DOWNLOAD_NOTIFICATION_GROUP = "download_notification_group"
        const val ACTION_SERVICE_STARTED =
            "com.github.libretube.services.DownloadService.ACTION_SERVICE_STARTED"
        const val ACTION_SERVICE_STOPPED =
            "com.github.libretube.services.DownloadService.ACTION_SERVICE_STOPPED"
        const val ACTION_RESUME_ALL =
            "com.github.libretube.services.DownloadService.ACTION_RESUME_ALL"

        private const val MAX_SEGMENT_RETRIES = 3
        var IS_DOWNLOAD_RUNNING = false
    }
}