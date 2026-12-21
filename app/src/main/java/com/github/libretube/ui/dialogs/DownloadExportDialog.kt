package com.github.libretube.ui.dialogs

import android.app.Dialog
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.github.libretube.R
import com.github.libretube.constants.IntentData
import com.github.libretube.db.DatabaseHolder
import com.github.libretube.enums.FileType
import com.github.libretube.extensions.toAndroidUri
import com.github.libretube.extensions.toastFromMainThread
import com.github.libretube.util.MediaExporter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.loadingindicator.LoadingIndicator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Writes a download into a file the user picked.
 *
 * YT: the export runs on its own ([exports]), the dialog only waits for it: a rotation used to
 * start a second one into the same file. Every end reaches the dialog; a file that cannot be
 * written used to end the app or to leave a dialog that could not be closed.
 */
class DownloadExportDialog : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val videoId = requireArguments().getString(IntentData.videoId)!!
        val outputUri = requireArguments().getString(IntentData.outputUri)!!

        // prevent user from closing dialog
        isCancelable = false

        val loadingIndicator = LoadingIndicator(requireContext())
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.exporting)
            .setView(loadingIndicator)
            .setPositiveButton(R.string.okay) { _, _ -> exports.remove(outputUri) }
            .setCancelable(false)
            .show()
            .also {
                it.getButton(Dialog.BUTTON_POSITIVE)?.isGone = true
            }

        val context = requireContext().applicationContext
        val export = exports.computeIfAbsent(outputUri) {
            scope.async {
                runCatching { exportDownload(context, videoId, outputUri.toUri()) }
                    .onFailure { Log.e("DownloadExport", "export failed", it) }
                    .isSuccess
            }
        }
        lifecycleScope.launch {
            if (export.await()) {
                dialog.setTitle(R.string.exportsuccess)
                // remove loading indicator and show button to close dialog
                loadingIndicator.isGone = true
                dialog.getButton(Dialog.BUTTON_POSITIVE)?.isVisible = true
            } else {
                exports.remove(outputUri)
                context.toastFromMainThread(R.string.yt_export_failed)
                dismissAllowingStateLoss()
            }
        }

        return dialog
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** The exports by their output file, until the user closed the dialog; true: written. */
        private val exports = ConcurrentHashMap<String, Deferred<Boolean>>()

        private suspend fun exportDownload(context: Context, videoId: String, outputUri: Uri) {
            val items = DatabaseHolder.Database.downloadDao().getDownloadById(videoId)?.downloadItems.orEmpty()
            val video = items.firstOrNull { it.type == FileType.VIDEO }
            val audio = items.firstOrNull { it.type == FileType.AUDIO }

            // output stream has to be opened shortly after the file picker was shown, otherwise
            // the URI gets invalid
            val output = context.contentResolver.openOutputStream(outputUri)
                ?: throw IOException("no access to $outputUri")
            output.use {
                if (audio == null || video == null) {
                    val single = video ?: audio ?: throw IOException("nothing downloaded of $videoId")
                    val input = context.contentResolver.openInputStream(single.path.toAndroidUri())
                        ?: throw IOException("no access to ${single.path}")
                    MediaExporter.copyFileContents(input, output)
                    return
                }

                // we write everything to a temporary file first because the `MediaExporter`
                // can't write to URIs directly, only to paths
                val tempFile = File.createTempFile("mux", ".mp4", context.cacheDir)
                try {
                    mux(context, audio.path.toAndroidUri(), video.path.toAndroidUri(), tempFile.path)
                    MediaExporter.copyFileContents(tempFile.inputStream(), output)
                } finally {
                    tempFile.delete()
                }
            }
        }

        @OptIn(UnstableApi::class)
        private suspend fun mux(context: Context, audio: Uri, video: Uri, outputPath: String) =
            suspendCancellableCoroutine { continuation ->
                MediaExporter.muxMedia(
                    context, audio, video, outputPath,
                    onCompletion = { if (continuation.isActive) continuation.resume(Unit) },
                    onError = { if (continuation.isActive) continuation.resumeWithException(it) },
                )
            }
    }
}
