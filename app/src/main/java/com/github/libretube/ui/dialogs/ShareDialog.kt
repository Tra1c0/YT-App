package com.github.libretube.ui.dialogs

import android.app.Dialog
import android.content.Context
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.core.widget.addTextChangedListener
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.github.libretube.BuildConfig
import com.github.libretube.R
import com.github.libretube.constants.IntentData
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.databinding.DialogShareBinding
import com.github.libretube.enums.ShareObjectType
import com.github.libretube.extensions.parcelable
import com.github.libretube.extensions.serializable
import com.github.libretube.helpers.ClipboardHelper
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.obj.ShareData
import com.github.libretube.repo.UserDataRepositoryHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

class ShareDialog : DialogFragment() {
    private lateinit var id: String
    private lateinit var shareObjectType: ShareObjectType
    private lateinit var shareData: ShareData

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let {
            id = it.getString(IntentData.id)!!
            shareObjectType = it.serializable(IntentData.shareObjectType)!!
            shareData = it.parcelable(IntentData.shareData)!!
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val binding = DialogShareBinding.inflate(layoutInflater)

        if (shareObjectType == ShareObjectType.VIDEO) {
            binding.timeStampSwitchLayout.isVisible = true
            binding.timeCodeSwitch.isChecked = PreferenceHelper.getBoolean(
                PreferenceKeys.SHARE_WITH_TIME_CODE,
                false
            )
            binding.timeCodeSwitch.setOnCheckedChangeListener { _, isChecked ->
                binding.timeStampInputLayout.isVisible = isChecked
                PreferenceHelper.putBoolean(PreferenceKeys.SHARE_WITH_TIME_CODE, isChecked)
                binding.linkPreview.text = generateLinkText(binding)
            }
            binding.timeStamp.addTextChangedListener {
                binding.linkPreview.text = generateLinkText(binding)
            }
            val timeStamp = shareData.currentPosition
            if (timeStamp == null) {
                lifecycleScope.launch(Dispatchers.IO) {
                    runCatching {
                        // YT: ms to seconds (it divided by 10000, a tenth of the time)
                        val timeStamp = UserDataRepositoryHelper.userDataRepository.getFromWatchHistory(id)
                            ?.metadata?.positionMillis?.div(1000) ?: return@runCatching
                        withContext(Dispatchers.Main) {
                            binding.timeStamp.setText(timeStamp.toString())
                        }
                    }
                }
            }

            binding.timeStamp.setText((timeStamp ?: 0L).toString())
            if (binding.timeCodeSwitch.isChecked) {
                binding.timeStampInputLayout.isVisible = true
            }
        }

        binding.copyLink.setOnClickListener {
            ClipboardHelper.save(requireContext(), text = binding.linkPreview.text.toString())
        }

        binding.linkPreview.text = generateLinkText(binding)

        return MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.share))
            .setView(binding.root)
            .setPositiveButton(R.string.share) { _, _ ->
                val activity = requireActivity()
                val text = binding.linkPreview.text.toString()
                val title = shareData.title
                val previewImageUrl = shareData.previewImageUrl
                val chooserTitle = getString(R.string.shareTo)
                // YT: the preview picture loads beside the page (it froze the app before), and only
                // for a moment: the link matters more
                activity.lifecycleScope.launch {
                    val preview = previewImageUrl?.let {
                        withTimeoutOrNull(PREVIEW_WAIT_MS) {
                            runCatching { generatePreviewUri(activity, it) }.getOrNull()
                        }
                    }
                    val intent = Intent(Intent.ACTION_SEND)
                        .putExtra(Intent.EXTRA_TEXT, text)
                        .putExtra(Intent.EXTRA_TITLE, title)
                        .setType("text/plain")
                    if (preview != null) {
                        intent.clipData = ClipData.newRawUri(null, preview)
                        intent.data = preview
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    activity.startActivity(Intent.createChooser(intent, chooserTitle))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun generateLinkText(
        binding: DialogShareBinding
    ): String {
        val url = when (shareObjectType) {
            ShareObjectType.VIDEO -> {
                val baseUrl = "$YOUTUBE_SHORT_URL/$id"

                val queryParams = mutableListOf<String>()
                if (binding.timeCodeSwitch.isChecked) {
                    queryParams += "t=${binding.timeStamp.text}"
                }

                if (queryParams.isEmpty()) baseUrl
                else baseUrl + "?" + queryParams.joinToString("&")
            }

            ShareObjectType.PLAYLIST -> "$YOUTUBE_FRONTEND_URL/playlist?list=$id"
            else -> "$YOUTUBE_FRONTEND_URL/channel/$id"
        }

        return url
    }

    private suspend fun generatePreviewUri(context: Context, imageUrl: String): Uri? {
        val file = withContext(Dispatchers.IO) {
            val shareImageCacheDir = File(context.cacheDir, "share_image").also {
                it.mkdirs()
            }
            val file = File(shareImageCacheDir, "share_preview.png")
            val downloadSuccess = ImageHelper.downloadImage(context, imageUrl, file.toPath())
            file.takeIf { downloadSuccess }
        } ?: return null

        return FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
    }

    companion object {
        const val YOUTUBE_FRONTEND_URL = "https://www.youtube.com"
        const val YOUTUBE_MUSIC_URL = "https://music.youtube.com"
        const val YOUTUBE_SHORT_URL = "https://youtu.be"
        private const val PREVIEW_WAIT_MS = 2_000L
    }
}
