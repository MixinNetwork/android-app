@file:Suppress("DEPRECATION")

package one.mixin.android.ui.qr

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistry
import androidx.annotation.VisibleForTesting
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCapture.FLASH_MODE_OFF
import androidx.camera.core.ImageCapture.FLASH_MODE_ON
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.UseCase
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.net.toUri
import androidx.core.util.Consumer
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.marginTop
import androidx.core.view.updateLayoutParams
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import one.mixin.android.R
import one.mixin.android.databinding.FragmentCaptureBinding
import one.mixin.android.extension.bounce
import one.mixin.android.extension.createImageTemp
import one.mixin.android.extension.createVideoTemp
import one.mixin.android.extension.dp
import one.mixin.android.extension.fadeIn
import one.mixin.android.extension.fadeOut
import one.mixin.android.extension.getImageCachePath
import one.mixin.android.extension.getVideoPath
import one.mixin.android.extension.mainThreadDelayed
import one.mixin.android.extension.openPermissionSetting
import one.mixin.android.extension.toast
import one.mixin.android.extension.viewDestroyed
import one.mixin.android.ui.forward.ForwardActivity
import one.mixin.android.ui.imageeditor.ImageEditorActivity
import one.mixin.android.ui.imageeditor.ImageEditorActivity.Companion.ARGS_EDITOR_RESULT
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.reportException
import one.mixin.android.util.rxpermission.RxPermissions
import one.mixin.android.util.viewBinding
import one.mixin.android.vo.ForwardAction
import one.mixin.android.vo.ForwardMessage
import one.mixin.android.vo.ShareCategory
import one.mixin.android.vo.ShareImageData
import one.mixin.android.widget.CameraOpView
import java.io.File
import kotlin.math.max

@AndroidEntryPoint
class CaptureFragment() : BaseCameraxFragment() {
    companion object {
        const val TAG = "CaptureFragment"

        fun newInstance() = CaptureFragment()

        @VisibleForTesting(otherwise = VisibleForTesting.NONE)
        fun newInstance(testRegistry: ActivityResultRegistry) = CaptureFragment(testRegistry)
    }

    private class RecordingSession(
        var recording: Recording? = null,
        var stoppedDuration: Float? = null,
        var finalized: Boolean = false,
    )

    private var imageCaptureFile: File? = null

    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecordingSession: RecordingSession? = null
    private var pendingRecordingFinalizations = 0
    private var isRecordingUiActive = false
    private var flashMode: Int = FLASH_MODE_OFF
    private val audioManager by lazy { requireContext().getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var oldStreamVolume = 0
    private var systemVolumeMuted = false

    // for testing
    private lateinit var resultRegistry: ActivityResultRegistry

    // testing constructor
    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    constructor(
        testRegistry: ActivityResultRegistry,
    ) : this() {
        resultRegistry = testRegistry
    }

    lateinit var getEditResult: ActivityResultLauncher<Pair<Uri, String?>>

    override fun onAttach(context: Context) {
        super.onAttach(context)
        if (!::resultRegistry.isInitialized) resultRegistry = requireActivity().activityResultRegistry

        getEditResult = registerForActivityResult(ImageEditorActivity.ImageEditorContract(), resultRegistry, ::callbackEdit)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? =
        layoutInflater.inflate(R.layout.fragment_capture, container, false)

    private val binding by viewBinding(FragmentCaptureBinding::bind)

    override fun getContentView(): View = binding.root

    @SuppressLint("RestrictedApi")
    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        val initialChronometerTopMargin = binding.chronometerLayout.marginTop
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, windowInsets ->
            if (!viewDestroyed()) {
                val navigationBarHeight = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                binding.bottomLl.translationY = -navigationBarHeight.toFloat()

                val insetTop = max(
                    windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout()).top,
                    windowInsets.getInsets(WindowInsetsCompat.Type.statusBars()).top,
                )
                binding.chronometerLayout.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    topMargin = max(insetTop + 8.dp, initialChronometerTopMargin)
                }
            }
            windowInsets
        }
        ViewCompat.requestApplyInsets(binding.root)
        binding.switchCamera.setOnClickListener {
            onSwitchClick()
            checkFlash()
            binding.switchCamera.bounce()
        }
        binding.op.setMaxDuration(CaptureActivity.MAX_DURATION)
        binding.op.setCameraOpCallback(opCallback)
    }

    override fun onFlashClick() {
        val nextFlashMode =
            if (flashMode == FLASH_MODE_ON) {
                FLASH_MODE_OFF
            } else {
                FLASH_MODE_ON
            }
        flashMode = nextFlashMode
        imageCapture?.flashMode = nextFlashMode
        updateFlashIcon(nextFlashMode)
    }

    private fun updateFlashIcon(mode: Int) {
        if (viewDestroyed()) return
        binding.flash.setImageResource(
            if (mode == FLASH_MODE_ON) {
                R.drawable.ic_flash_on
            } else {
                R.drawable.ic_flash_off
            },
        )
    }

    @SuppressLint("RestrictedApi")
    override fun appendOtherUseCases(
        useCases: ArrayList<UseCase>,
        rotation: Int,
    ) {
        val effectiveFlashMode =
            if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                flashMode
            } else {
                FLASH_MODE_OFF
            }
        flashMode = effectiveFlashMode
        imageCapture =
            ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setFlashMode(effectiveFlashMode)
                .setResolutionSelector(buildCameraResolutionSelector())
                .setTargetRotation(rotation)
                .build()
        updateFlashIcon(imageCapture!!.flashMode)
        useCases.add(imageCapture!!)
    }

    override fun isRecordingVideo(): Boolean =
        activeRecordingSession != null || pendingRecordingFinalizations > 0

    override fun onPauseForMultiWindow() {
        if (viewDestroyed()) {
            stopRecording(restoreUi = false)
            return
        }
        if (!binding.op.stopProgress() && (activeRecordingSession != null || systemVolumeMuted)) {
            stopRecording(restoreUi = true)
        }
    }

    override fun onDestroyView() {
        activeRecordingSession = null
        pendingRecordingFinalizations = 0
        isRecordingUiActive = false
        super.onDestroyView()
    }

    @SuppressLint("RestrictedApi")
    override fun onDisplayChanged(rotation: Int) {
        imageCapture?.targetRotation = rotation
        videoCapture?.targetRotation = rotation
    }

    override fun fromScan() = false

    @SuppressLint("RestrictedApi")
    private fun onSwitchClick() {
        if (isRecordingVideo()) return
        lensFacing =
            if (CameraSelector.LENS_FACING_FRONT == lensFacing) {
                CameraSelector.LENS_FACING_BACK
            } else {
                flashMode = FLASH_MODE_OFF
                updateFlashIcon(flashMode)
                CameraSelector.LENS_FACING_FRONT
            }
        try {
            bindCameraUseCase()
        } catch (e: Exception) {
            reportException("$CRASHLYTICS_CAMERAX-Switch lens and rebind use cases failure,", e)
        }
    }

    @SuppressLint("RestrictedApi")
    private fun onTakePicture() {
        if (viewDestroyed() || isCameraPausedForMultiWindow) return
        imageCaptureFile = requireContext().getImageCachePath().createImageTemp()
        val metadata =
            ImageCapture.Metadata().apply {
                isReversedHorizontal = lensFacing == CameraSelector.LENS_FACING_FRONT
            }
        val outputFileOptions =
            ImageCapture.OutputFileOptions.Builder(imageCaptureFile!!)
                .setMetadata(metadata)
                .build()
        imageCapture?.takePicture(outputFileOptions, mainExecutor, imageSavedListener)
    }

    @SuppressLint("RestrictedApi")
    private fun getVideoCapture(): VideoCapture<Recorder> {
        if (videoCapture != null) return videoCapture!!

        val recorder =
            Recorder.Builder()
                .build()
        videoCapture = VideoCapture.withOutput(recorder)
        return requireNotNull(videoCapture)
    }

    private val imageSavedListener =
        object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                imageCaptureFile?.let { uri ->
                    getEditResult.launch(Pair(uri.toUri(), getString(R.string.Send)))
                }
            }

            override fun onError(exception: ImageCaptureException) {
                toast(
                    getString(
                        R.string.photo_capture_failed,
                        exception.message ?: getString(R.string.Unknown),
                    ),
                )
                reportException("$CRASHLYTICS_CAMERAX-Photo capture failed,", exception)
            }
        }

    private val opCallback =
        object : CameraOpView.CameraOpCallback {
            override fun onClick() {
                fun afterGranted() {
                    onTakePicture()
                    binding.captureBorderView.isVisible = true
                    binding.captureBorderView.postDelayed(
                        {
                            binding.captureBorderView
                                .isVisible = false
                        },
                        100,
                    )
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    RxPermissions(requireActivity())
                        .request(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        .autoDispose(stopScope)
                        .subscribe(
                            { granted ->
                                if (granted) {
                                    afterGranted()
                                } else {
                                    context?.openPermissionSetting()
                                }
                            },
                            {
                            },
                        )
                } else {
                    afterGranted()
                }
            }

            override fun readyForProgress() {
                if (isCameraPausedForMultiWindow || isRecordingVideo()) {
                    binding.op.cancelProgress()
                    return
                }
                try {
                    oldStreamVolume = audioManager.getStreamVolume(AudioManager.STREAM_RING)
                    audioManager.setStreamVolume(AudioManager.STREAM_SYSTEM, 0, 0)
                    systemVolumeMuted = true
                } catch (ignored: SecurityException) {
                }
                RxPermissions(requireActivity())
                    .request(
                        *mutableListOf(Manifest.permission.RECORD_AUDIO).apply {
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        }.toTypedArray(),
                    )
                    .autoDispose(stopScope)
                    .subscribe(
                        { granted ->
                            if (granted) {
                                if (binding.op.isRecording() && !isCameraPausedForMultiWindow && !isRecordingVideo()) {
                                    startRecord()
                                }
                            } else {
                                context?.openPermissionSetting()
                            }
                        },
                        {
                        },
                    )
            }

            @SuppressLint("RestrictedApi")
            override fun onProgressStop(time: Float) {
                stopRecording(restoreUi = true, duration = time)
            }
        }

    @SuppressLint("RestrictedApi")
    private fun stopRecording(
        restoreUi: Boolean = true,
        duration: Float? = null,
    ) {
        if (restoreUi && isRecordingUiActive && !viewDestroyed()) {
            isRecordingUiActive = false
            binding.close.fadeIn()
            if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                binding.flash.fadeIn()
            }
            binding.switchCamera.fadeIn()
            binding.chronometerLayout.fadeOut()
            binding.chronometer.stop()
        } else if (!restoreUi) {
            isRecordingUiActive = false
        }

        val session = activeRecordingSession
        if (session != null) {
            session.stoppedDuration = duration ?: if (!viewDestroyed()) binding.op.time else 0f
            activeRecordingSession = null
            val recording = session.recording
            session.recording = null
            recording?.stop()
        }
        if (activeRecordingSession == null) {
            videoCapture?.let { unbindUseCases(it) }
        }

        if (systemVolumeMuted) {
            systemVolumeMuted = false
            if (Build.VERSION.SDK_INT != Build.VERSION_CODES.N && Build.VERSION.SDK_INT != Build.VERSION_CODES.N_MR1) {
                val manager = audioManager
                val volume = oldStreamVolume
                mainThreadDelayed(
                    {
                        try {
                            manager.setStreamVolume(AudioManager.STREAM_SYSTEM, volume, 0)
                        } catch (ignored: SecurityException) {
                        }
                    },
                    300,
                )
            }
        }
    }

    @SuppressLint("RestrictedApi", "MissingPermission")
    private fun startRecord() {
        if (viewDestroyed() || isCameraPausedForMultiWindow || isRecordingVideo()) return
        // Stop using an image analysis useCase before starting a video recording
        // because many devices have limited capacity to combine these useCases.
        // https://issuetracker.google.com/issues/180151796
        // https://developer.android.com/reference/android/hardware/camera2/CameraDevice#createCaptureSession(android.hardware.camera2.params.SessionConfiguration)
        stopImageAnalysis()
        val videoCapture = getVideoCapture()
        bindUseCases(videoCapture)
        val videoFile = requireContext().getVideoPath().createVideoTemp("mp4")
        val outputOptions = FileOutputOptions.Builder(videoFile).build()
        val session = RecordingSession()
        activeRecordingSession = session
        pendingRecordingFinalizations += 1
        try {
            session.recording =
                videoCapture.output
                    .prepareRecording(requireContext(), outputOptions)
                    .apply {
                        withAudioEnabled()
                    }
                    .start(mainExecutor, createVideoListener(session))
        } catch (e: Exception) {
            if (activeRecordingSession === session) {
                activeRecordingSession = null
            }
            if (!session.finalized) {
                session.finalized = true
                pendingRecordingFinalizations = (pendingRecordingFinalizations - 1).coerceAtLeast(0)
            }
            unbindUseCases(videoCapture)
            throw e
        }
        if (session.finalized || activeRecordingSession !== session) return

        isRecordingUiActive = true
        binding.close.fadeOut()
        if (lensFacing == CameraSelector.LENS_FACING_BACK) {
            binding.flash.fadeOut()
        }
        binding.switchCamera.fadeOut()
        binding.chronometerLayout.fadeIn()
        binding.chronometer.base = SystemClock.elapsedRealtime()
        binding.chronometer.start()
        binding.op.startProgress()
    }

    private fun createVideoListener(session: RecordingSession): Consumer<VideoRecordEvent> =
        Consumer { event ->
            if (event !is VideoRecordEvent.Finalize) return@Consumer
            if (session.finalized) return@Consumer
            session.finalized = true
            pendingRecordingFinalizations = (pendingRecordingFinalizations - 1).coerceAtLeast(0)

            val finalizedWhileActive = activeRecordingSession === session
            if (finalizedWhileActive) {
                activeRecordingSession = null
                session.recording = null
            }
            if (viewDestroyed()) return@Consumer

            if (finalizedWhileActive && !binding.op.stopProgress()) {
                stopRecording(restoreUi = true)
            }

            val hasNewerRecording = activeRecordingSession != null || pendingRecordingFinalizations > 0
            val duration = session.stoppedDuration ?: binding.op.time
            if (!hasNewerRecording) {
                binding.op.time = 0f
            }

            if (event.hasError()) {
                toast(
                    getString(
                        R.string.video_capture_failed,
                        event.cause?.message ?: getString(R.string.Unknown),
                    ),
                )
                reportException(
                    IllegalStateException(
                        "$CRASHLYTICS_CAMERAX-Video capture failed, " +
                            "message: videoCaptureError: ${event.error}, cause: ${event.cause}",
                    ),
                )
                if (!hasNewerRecording && !applyPendingViewportRebindIfNeeded()) {
                    startImageAnalysis()
                }
            } else {
                if (duration < CaptureActivity.MIN_DURATION) {
                    toast(R.string.Duration_is_too_short)
                    event.outputResults.outputUri.path?.apply {
                        File(this).delete()
                    }
                    if (!hasNewerRecording && !applyPendingViewportRebindIfNeeded()) {
                        startImageAnalysis()
                    }
                } else if (!hasNewerRecording) {
                    openEdit(event.outputResults.outputUri.path ?: "", true, fromGallery = false)
                }
            }
        }

    private fun callbackEdit(data: Intent?) {
        val uri = data?.getParcelableExtra<Uri>(ARGS_EDITOR_RESULT)
        if (uri != null) {
            ForwardActivity.show(
                requireContext(),
                arrayListOf(
                    ForwardMessage(
                        ShareCategory.Image,
                        GsonHelper.customGson.toJson(ShareImageData(uri.toString())),
                    ),
                ),
                ForwardAction.System(name = getString(R.string.Send), needEdit = false),
            )
        }
    }
}
