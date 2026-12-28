package one.mixin.android.ui.qr

import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.View.VISIBLE
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.mlkit.vision.common.InputImage
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.R
import one.mixin.android.databinding.FragmentEditBinding
import one.mixin.android.extension.alertDialogBuilder
import one.mixin.android.extension.bounce
import one.mixin.android.extension.copy
import one.mixin.android.extension.createImageTemp
import one.mixin.android.extension.createVideoTemp
import one.mixin.android.extension.decodeQR
import one.mixin.android.extension.getPublicPicturePath
import one.mixin.android.extension.loadImage
import one.mixin.android.extension.navigationBarHeight
import one.mixin.android.extension.openPermissionSetting
import one.mixin.android.extension.windowHeight
import one.mixin.android.extension.windowWidth
import one.mixin.android.extension.toast
import one.mixin.android.extension.viewDestroyed
import one.mixin.android.extension.withArgs
import one.mixin.android.ui.forward.ForwardActivity
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.rxpermission.RxPermissions
import one.mixin.android.util.video.MixinPlayer
import one.mixin.android.vo.ForwardAction
import one.mixin.android.vo.ForwardCategory
import one.mixin.android.vo.ForwardMessage
import one.mixin.android.vo.ShareCategory
import one.mixin.android.vo.ShareImageData
import one.mixin.android.websocket.VideoMessagePayload
import java.io.File

@AndroidEntryPoint
class EditFragment : VisionFragment() {
    companion object {
        const val TAG = "EditFragment"
        const val ARGS_PATH = "args_path"
        const val ARGS_FROM_GALLERY = "args_from_gallery"
        const val ARGS_FROM_SCAN = "args_from_scan"
        private const val IS_VIDEO: String = "IS_VIDEO"

        fun newInstance(
            path: String,
            isVideo: Boolean = false,
            fromGallery: Boolean = false,
            fromScan: Boolean = false,
        ) = EditFragment().withArgs {
            putString(ARGS_PATH, path)
            putBoolean(IS_VIDEO, isVideo)
            putBoolean(ARGS_FROM_GALLERY, fromGallery)
            putBoolean(ARGS_FROM_SCAN, fromScan)
        }
    }

    private val path: String by lazy {
        requireArguments().getString(ARGS_PATH)!!
    }

    private val isVideo by lazy {
        requireArguments().getBoolean(IS_VIDEO)
    }

    private val fromGallery by lazy {
        requireArguments().getBoolean(ARGS_FROM_GALLERY)
    }

    private val fromScan by lazy {
        requireArguments().getBoolean(ARGS_FROM_SCAN)
    }

    private val mixinPlayer: MixinPlayer by lazy {
        MixinPlayer().apply {
            setOnVideoPlayerListener(videoListener)
        }
    }

    override fun onStart() {
        super.onStart()
        if (isVideo) {
            mixinPlayer.start()
        }
    }

    override fun onStop() {
        super.onStop()
        if (isVideo) {
            mixinPlayer.pause()
        }
    }

    override fun onDestroy() {
        if (isRemoving && activity?.isFinishing != true && activity?.isChangingConfigurations != true) {
            resumeCaptureIfNeeded()
        }
        super.onDestroy()
        if (isVideo) {
            mixinPlayer.release()
        }
    }

    private var _binding: FragmentEditBinding? = null
    private val binding get() = requireNotNull(_binding)
    private var resumedCaptureOnExit = false
    internal val isExiting: Boolean
        get() = resumedCaptureOnExit

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentEditBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onDestroyView() {
        if (isRemoving && activity?.isFinishing != true && activity?.isChangingConfigurations != true) {
            resumeCaptureIfNeeded()
        }
        super.onDestroyView()
        _binding = null
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        binding.sendFl.post {
            val navigationBarHeight = requireContext().navigationBarHeight()
            binding.sendFl.translationY = -navigationBarHeight.toFloat()
            binding.downloadIv.translationY = -navigationBarHeight.toFloat()
        }
        binding.closeIv.setOnClickListener { activity?.onBackPressedDispatcher?.onBackPressed() }
        binding.downloadIv.setOnClickListener {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                RxPermissions(requireActivity())
                    .request(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    .autoDispose(stopScope)
                    .subscribe { granted ->
                        if (granted) {
                            save()
                        } else {
                            context?.openPermissionSetting()
                        }
                    }
            } else {
                save()
            }
            binding.downloadIv.bounce()
        }
        binding.sendFl.setOnClickListener {
            if (isVideo) {
                ForwardActivity.show(
                    requireContext(),
                    arrayListOf(
                        ForwardMessage(
                            ForwardCategory.Video,
                            GsonHelper.customGson.toJson(VideoMessagePayload(File(path).toUri().toString())),
                        ),
                    ),
                    ForwardAction.System(name = getString(R.string.Send), needEdit = false),
                )
            } else {
                ForwardActivity.show(
                    requireContext(),
                    arrayListOf(
                        ForwardMessage(
                            ShareCategory.Image,
                            GsonHelper.customGson.toJson(ShareImageData(File(path).toUri().toString())),
                        ),
                    ),
                    ForwardAction.System(name = getString(R.string.Send), needEdit = false),
                )
            }
        }
        if (fromScan) {
            binding.sendFl.isVisible = false
            binding.downloadIv.isVisible = false
        }
        if (isVideo) {
            setBg()
            mixinPlayer.loadVideo(path)
            binding.previewVideoTexture.visibility = VISIBLE
            mixinPlayer.setVideoTextureView(binding.previewVideoTexture)
            mixinPlayer.start()
        } else {
            binding.previewIv.visibility = VISIBLE
            if (fromGallery) {
                binding.previewIv.loadImage(path)
                scan()
                setBg()
            } else {
                binding.previewIv.scaleType = ImageView.ScaleType.CENTER_CROP
                binding.previewIv.loadImage(path, onSuccess = { _, _ ->
                    setBg()
                }, onError = { _, _ ->
                    setBg()
                })
            }
        }
        binding.downloadIv.isVisible = !fromGallery
    }

    override fun onBackPressed(): Boolean {
        resumeCaptureIfNeeded()
        return super.onBackPressed()
    }

    private fun resumeCaptureIfNeeded() {
        if (resumedCaptureOnExit) return
        resumedCaptureOnExit = true
        val captureFragment = activity?.supportFragmentManager?.findFragmentByTag(CaptureFragment.TAG) as? CaptureFragment
        captureFragment?.startImageAnalysisIfNeeded()
    }

    private fun scan() =
        lifecycleScope.launch(Dispatchers.IO) {
            if (viewDestroyed()) return@launch

            val bitmap = decodeBoundedGalleryBitmap(path) ?: return@launch
            try {
                val visionImage = InputImage.fromBitmap(bitmap, 0)
                scanner.process(visionImage)
                    .addOnSuccessListener { result ->
                        val content = pickPrimaryBarcodeValue(result)
                        if (!content.isNullOrBlank()) {
                            lifecycleScope.launch innerLaunch@{
                                if (viewDestroyed()) return@innerLaunch
                                if (fromScan) {
                                    handleResult(requireActivity(), fromShortcut, content)
                                } else {
                                    pseudoNotificationView?.addContent(content)
                                }
                            }
                        } else {
                            lifecycleScope.launch(Dispatchers.IO) {
                                if (viewDestroyed()) return@launch
                                decodeWithZxing(bitmap)
                            }
                        }
                    }
                    .addOnFailureListener {
                        lifecycleScope.launch(Dispatchers.IO) {
                            if (viewDestroyed()) return@launch
                            decodeWithZxing(bitmap)
                        }
                    }
            } catch (e: Exception) {
                decodeWithZxing(bitmap)
            }
        }

    private fun decodeBoundedGalleryBitmap(filePath: String, maxDimension: Int = 2048): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, bounds)
        val outWidth = bounds.outWidth
        val outHeight = bounds.outHeight
        if (outWidth <= 0 || outHeight <= 0) {
            return BitmapFactory.decodeFile(filePath)
        }
        var sampleSize = 1
        while (maxOf(outWidth / sampleSize, outHeight / sampleSize) > maxDimension) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeFile(filePath, options)
    }

    private suspend fun decodeWithZxing(bitmap: Bitmap) {
        val result = bitmap.decodeQR()
        if (!result.isNullOrBlank()) {
            withContext(Dispatchers.Main) {
                if (fromScan) {
                    handleResult(requireActivity(), fromShortcut, result)
                } else {
                    pseudoNotificationView?.addContent(result)
                }
            }
        } else {
            withContext(Dispatchers.Main) {
                if (fromScan) {
                    showNoResultDialog()
                }
            }
        }
    }

    private fun showNoResultDialog() {
        alertDialogBuilder()
            .setMessage(getString(R.string.QR_Code_not_found))
            .setNegativeButton(getString(android.R.string.ok)) { dialog, _ ->
                dialog.dismiss()
            }
            .setOnDismissListener {
                activity?.onBackPressedDispatcher?.onBackPressed()
            }
            .show()
    }

    private fun setBg() {
        binding.rootView.setBackgroundColor(resources.getColor(R.color.black, null))
    }

    private fun save() =
        lifecycleScope.launch {
            if (viewDestroyed()) return@launch

            val outFile =
                if (isVideo) {
                    requireContext().getPublicPicturePath().createVideoTemp("mp4", false)
                } else {
                    requireContext().getPublicPicturePath().createImageTemp(noMedia = false)
                }
            withContext(Dispatchers.IO) {
                File(path).copy(outFile)
            }
            MediaScannerConnection.scanFile(context, arrayOf(outFile.toString()), null, null)
            toast(getString(R.string.Save_to, outFile.absolutePath))
        }

    private val videoListener =
        object : MixinPlayer.VideoPlayerListenerWrapper() {
            override fun onVideoSizeChanged(
                width: Int,
                height: Int,
                unappliedRotationDegrees: Int,
                pixelWidthHeightRatio: Float,
            ) {
                val ratio = width / height.toFloat()
                val screenWidth = requireContext().windowWidth()
                val screenHeight = requireContext().windowHeight()
                val matrix = Matrix()
                if (screenWidth / ratio < screenHeight) {
                    matrix.postScale(screenHeight * ratio / screenWidth, 1f, screenWidth / 2f, screenHeight / 2f)
                } else {
                    matrix.postScale(1f, screenWidth / ratio / screenHeight, screenWidth / 2f, screenHeight / 2f)
                }

                if (viewDestroyed()) return

                binding.previewVideoTexture.setTransform(matrix)
            }
        }
}
