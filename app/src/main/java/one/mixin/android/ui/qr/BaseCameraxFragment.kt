@file:Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")

package one.mixin.android.ui.qr

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.MotionEvent.ACTION_DOWN
import android.view.MotionEvent.ACTION_UP
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.View
import android.view.ViewConfiguration
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.FocusMeteringResult
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.impl.utils.futures.FutureCallback
import androidx.camera.core.impl.utils.futures.Futures
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.mlkit.vision.common.InputImage
import com.uber.autodispose.autoDispose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import one.mixin.android.BuildConfig
import one.mixin.android.Constants
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.extension.REQUEST_GALLERY
import one.mixin.android.extension.bounce
import one.mixin.android.extension.decodeQR
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.getFilePath
import one.mixin.android.extension.getStackTraceString
import one.mixin.android.extension.heavyClickVibrate
import one.mixin.android.extension.inTransaction
import one.mixin.android.extension.matchResourcePattern
import one.mixin.android.extension.openGallery
import one.mixin.android.extension.openPermissionSetting
import one.mixin.android.extension.putBoolean
import one.mixin.android.extension.toast
import one.mixin.android.extension.viewDestroyed
import one.mixin.android.extension.windowHeight
import one.mixin.android.extension.windowWidth
import one.mixin.android.job.RefreshExternalSchemeJob.Companion.PREF_EXTERNAL_SCHEMES
import one.mixin.android.ui.device.ConfirmBottomFragment
import one.mixin.android.ui.web.WebActivity
import one.mixin.android.util.mlkit.scan.camera.config.resolveCameraAspectRatio
import one.mixin.android.util.reportException
import one.mixin.android.util.rxpermission.RxPermissions
import one.mixin.android.widget.gallery.ui.GalleryActivity
import timber.log.Timber
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

abstract class BaseCameraxFragment : VisionFragment() {
    companion object {
        const val CRASHLYTICS_CAMERAX = "camerax"

        private const val UNITY_ZOOM_SCALE = 1f
        private const val ZOOM_NOT_SUPPORTED = UNITY_ZOOM_SCALE
    }

    protected var forScanResult: Boolean = false

    protected var lensFacing = CameraSelector.LENS_FACING_BACK

    private var alreadyDetected = false

    private var cameraProvider: ProcessCameraProvider? = null
    private var cameraSelector: CameraSelector? = null

    private var imageAnalysis: ImageAnalysis? = null

    private var preview: Preview? = null
    protected lateinit var mainExecutor: Executor
    private lateinit var backgroundExecutor: ExecutorService
    protected var camera: Camera? = null

    private var displayId: Int = -1
    private var boundAspectRatio: Int? = null
    private val rebindState = CameraRebindState()
    private val cameraPausedForMultiWindow: Boolean
        get() = rebindState.cameraPausedForMultiWindow
    protected val isCameraPausedForMultiWindow: Boolean
        get() = rebindState.cameraPausedForMultiWindow
    private lateinit var displayManager: DisplayManager
    private var downEventTimestamp = 0L
    private var upEvent: MotionEvent? = null

    private val pinchToZoomGestureDetector: PinchToZoomGestureDetector by lazy {
        PinchToZoomGestureDetector(requireContext())
    }
    private var isPinchToZoomEnabled = true
    private var isZoomSupported = true

    private val displayListener =
        object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit

            override fun onDisplayRemoved(displayId: Int) = Unit

            override fun onDisplayChanged(displayId: Int) {
                if (viewDestroyed()) return
                val currentDisplay = viewFinder.display ?: return
                if (displayId == currentDisplay.displayId) {
                    val displayChanged = this@BaseCameraxFragment.displayId != currentDisplay.displayId
                    this@BaseCameraxFragment.displayId = currentDisplay.displayId
                    val rotation = currentDisplay.rotation
                    preview?.targetRotation = rotation
                    imageAnalysis?.targetRotation = rotation
                    this@BaseCameraxFragment.onDisplayChanged(rotation)
                    if (displayChanged && !cameraPausedForMultiWindow) {
                        rebindForViewportChange()
                    }
                }
            }
        }

    private val viewFinderLayoutListener =
        View.OnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val width = right - left
            val height = bottom - top
            if (width <= 0 || height <= 0 || cameraPausedForMultiWindow) return@OnLayoutChangeListener
            val sizeChanged = width != oldRight - oldLeft || height != oldBottom - oldTop
            val currentDisplayId = v.display?.displayId ?: displayId
            val displayChanged = displayId != -1 && currentDisplayId != displayId
            val nextAspectRatio = resolveCameraAspectRatio(width, height)
            if (displayChanged || (sizeChanged && boundAspectRatio != null && nextAspectRatio != boundAspectRatio)) {
                displayId = currentDisplayId
                rebindForViewportChange()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mainExecutor = ContextCompat.getMainExecutor(requireContext())
        backgroundExecutor = Executors.newSingleThreadExecutor()
    }

    abstract fun getContentView(): View

    private val _contentView get() = getContentView()

    private val close: View by lazy {
        _contentView.findViewById(R.id.close)
    }
    private val flash: View by lazy {
        _contentView.findViewById(R.id.flash)
    }
    private val galleryIv: View by lazy {
        _contentView.findViewById(R.id.gallery_iv)
    }
    private val viewFinder: PreviewView by lazy {
        _contentView.findViewById(R.id.view_finder)
    }
    private val focusView: FocusView by lazy {
        _contentView.findViewById(R.id.focus_view)
    }

    @SuppressLint("RestrictedApi", "ClickableViewAccessibility")
    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        close.setOnClickListener { activity?.onBackPressedDispatcher?.onBackPressed() }
        flash.setOnClickListener {
            onFlashClick()
            flash.bounce()
        }
        galleryIv.setOnClickListener {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                RxPermissions(requireActivity())
                    .request(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    .autoDispose(stopScope)
                    .subscribe(
                        { granted ->
                            if (granted) {
                                openGallery()
                            } else {
                                context?.openPermissionSetting()
                            }
                        },
                        {
                        },
                    )
            } else {
                openGallery()
            }
        }
        checkFlash()

        displayManager =
            viewFinder.context
                .getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        displayManager.registerDisplayListener(displayListener, null)

        setZoomRatio(UNITY_ZOOM_SCALE)
        viewFinder.setOnTouchListener { v, event ->
            if (isPinchToZoomEnabled) {
                pinchToZoomGestureDetector.onTouchEvent(event)
            }
            if (event.pointerCount == 2 && isPinchToZoomEnabled && isZoomSupported) {
                return@setOnTouchListener true
            }

            when (event.action) {
                ACTION_DOWN -> {
                    downEventTimestamp = System.currentTimeMillis()
                }
                ACTION_UP -> {
                    if (delta() < ViewConfiguration.getLongPressTimeout()) {
                        upEvent = event
                        return@setOnTouchListener focusAndMeter(v as PreviewView)
                    }
                }
                else -> return@setOnTouchListener false
            }
            return@setOnTouchListener true
        }
        viewFinder.addOnLayoutChangeListener(viewFinderLayoutListener)
        viewFinder.post {
            if (viewDestroyed()) return@post
            displayId = viewFinder.display?.displayId ?: -1
            if (!cameraPausedForMultiWindow) {
                if (rebindState.shouldDeferBind(isRecordingVideo(), isEditFragmentVisible())) {
                    rebindState.deferPendingViewportRebind()
                } else {
                    bindCameraUseCase()
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (viewDestroyed() || cameraPausedForMultiWindow) return
        viewFinder.post {
            if (viewDestroyed() || cameraPausedForMultiWindow) return@post
            val currentDisplay = viewFinder.display
            val nextDisplayId = currentDisplay?.displayId ?: displayId
            val rotation = currentDisplay?.rotation ?: Surface.ROTATION_0
            preview?.targetRotation = rotation
            imageAnalysis?.targetRotation = rotation
            onDisplayChanged(rotation)
            val width = viewFinder.width.takeIf { it > 0 } ?: requireContext().windowWidth()
            val height = viewFinder.height.takeIf { it > 0 } ?: requireContext().windowHeight()
            val nextAspectRatio = resolveCameraAspectRatio(width, height)
            if (nextDisplayId != displayId || boundAspectRatio != nextAspectRatio) {
                displayId = nextDisplayId
                rebindForViewportChange()
            }
        }
    }

    internal fun onMultiWindowFocusChanged(hasTopFocus: Boolean) {
        if (viewDestroyed()) return
        if (!hasTopFocus) {
            if (!rebindState.onFocusLost(isRecordingVideo(), isEditFragmentVisible())) return
            onPauseForMultiWindow()
            imageAnalysis?.clearAnalyzer()
            imageAnalysis = null
            cameraProvider?.unbindAll()
            camera = null
        } else if (rebindState.onFocusRegained(camera != null, isRecordingVideo(), isEditFragmentVisible())) {
            bindCameraUseCase()
        }
    }

    protected open fun onPauseForMultiWindow() {}

    protected open fun isRecordingVideo(): Boolean = false

    private fun isEditFragmentVisible(): Boolean {
        val editFragment = activity?.supportFragmentManager?.findFragmentByTag(EditFragment.TAG) as? EditFragment
        return editFragment != null && editFragment.isAdded && !editFragment.isRemoving && !editFragment.isExiting
    }

    private fun rebindForViewportChange() {
        if (!rebindState.onViewportChange(isRecordingVideo(), isEditFragmentVisible())) {
            return
        }
        imageAnalysis?.clearAnalyzer()
        imageAnalysis = null
        bindCameraUseCase()
    }

    protected fun applyPendingViewportRebindIfNeeded(): Boolean {
        if (viewDestroyed()) return false
        if (!rebindState.consumePendingViewportRebind(isRecordingVideo(), isEditFragmentVisible())) {
            return false
        }
        imageAnalysis?.clearAnalyzer()
        imageAnalysis = null
        bindCameraUseCase()
        return true
    }

    protected fun buildCameraResolutionSelector(): ResolutionSelector {
        val width = viewFinder.width.takeIf { it > 0 } ?: requireContext().windowWidth()
        val height = viewFinder.height.takeIf { it > 0 } ?: requireContext().windowHeight()
        val aspectRatio = resolveCameraAspectRatio(width, height)
        boundAspectRatio = aspectRatio
        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy(aspectRatio, AspectRatioStrategy.FALLBACK_RULE_AUTO))
            .build()
    }

    @SuppressLint("RestrictedApi")
    protected fun bindCameraUseCase() {
        if (viewDestroyed() || cameraPausedForMultiWindow) return
        val rotation = getRotation()
        val resolutionSelector = buildCameraResolutionSelector()

        cameraSelector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
        val cameraProviderFuture = ProcessCameraProvider.getInstance(requireContext())
        cameraProviderFuture.addListener(
            {
                if (viewDestroyed() || cameraPausedForMultiWindow) return@addListener
                if (rebindState.shouldDeferBind(isRecordingVideo(), isEditFragmentVisible())) {
                    rebindState.deferPendingViewportRebind()
                    return@addListener
                }
                cameraProvider = cameraProviderFuture.get()

                val useCases = arrayListOf<UseCase>()
                preview =
                    Preview.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .setTargetRotation(rotation)
                        .build()

                useCases.add(preview!!)
                useCases.add(getImageAnalysis())
                appendOtherUseCases(useCases, rotation)

                cameraProvider?.unbindAll()

                try {
                    camera =
                        cameraProvider?.bindToLifecycle(
                            this as LifecycleOwner,
                            cameraSelector!!,
                            *useCases.toTypedArray(),
                        )
                    preview?.setSurfaceProvider(viewFinder.surfaceProvider)
                } catch (e: Exception) {
                    reportException("$CRASHLYTICS_CAMERAX-camera bindToLifecycle failure", e)
                    Timber.w(e)
                }
            },
            mainExecutor,
        )
    }

    override fun onDestroyView() {
        rebindState.reset()
        viewFinder.removeOnLayoutChangeListener(viewFinderLayoutListener)
        super.onDestroyView()
        backgroundExecutor.shutdown()
        displayManager.unregisterDisplayListener(displayListener)
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ) {
        if (requestCode == REQUEST_GALLERY && resultCode == Activity.RESULT_OK) {
            data?.data?.let {
                @Suppress("DEPRECATION")
                val path = it.getFilePath(MixinApplication.get())
                if (path == null) {
                    toast(R.string.File_error)
                } else {
                    if (data.hasExtra(GalleryActivity.IS_VIDEO)) {
                        openEdit(path, true, fromGallery = true)
                    } else {
                        openEdit(path, false, fromGallery = true)
                    }
                }
            }
        }
    }

    protected fun bindUseCases(vararg useCases: UseCase) {
        if (viewDestroyed() || cameraPausedForMultiWindow) return
        val provider = cameraProvider ?: return
        val selector = cameraSelector ?: return
        try {
            camera =
                provider.bindToLifecycle(
                    this as LifecycleOwner,
                    selector,
                    *useCases,
                )
        } catch (e: Exception) {
            reportException("$CRASHLYTICS_CAMERAX-bindUseCases", e)
            Timber.w(e)
        }
    }

    protected fun unbindUseCases(vararg useCases: UseCase) {
        try {
            cameraProvider?.unbind(*useCases)
        } catch (e: Exception) {
            reportException("$CRASHLYTICS_CAMERAX-unbindUseCases", e)
            Timber.w(e)
        }
    }

    protected fun stopImageAnalysis() {
        if (imageAnalysis != null) {
            try {
                imageAnalysis?.clearAnalyzer()
                cameraProvider?.unbind(imageAnalysis!!)
                imageAnalysis = null
            } catch (e: Exception) {
                reportException("$CRASHLYTICS_CAMERAX-stopImageAnalysis", e)
                Timber.w(e)
            }
        }
    }

    protected fun startImageAnalysis() {
        if (viewDestroyed() || cameraPausedForMultiWindow || rebindState.isEditActive(isEditFragmentVisible())) return
        val provider = cameraProvider ?: return
        val selector = cameraSelector ?: return
        val localImageAnalysis = getImageAnalysis()
        if (provider.isBound(localImageAnalysis)) return
        try {
            camera =
                provider.bindToLifecycle(
                    this as LifecycleOwner,
                    selector,
                    localImageAnalysis,
                )
        } catch (e: Exception) {
            reportException("$CRASHLYTICS_CAMERAX-startImageAnalysis", e)
            Timber.w(e)
        }
    }

    private fun getImageAnalysis(): ImageAnalysis {
        if (imageAnalysis != null) return imageAnalysis!!

        imageAnalysis =
            ImageAnalysis.Builder()
                .setResolutionSelector(buildCameraResolutionSelector())
                .setTargetRotation(getRotation())
                .build()
                .also {
                    it.setAnalyzer(backgroundExecutor, imageAnalyzer)
                }
        return imageAnalysis!!
    }

    fun startImageAnalysisIfNeeded() {
        if (viewDestroyed()) {
            rebindState.reset()
            return
        }
        if (rebindState.onEditorClosed(isRecordingVideo())) {
            imageAnalysis?.clearAnalyzer()
            imageAnalysis = null
            bindCameraUseCase()
            return
        }
        if (imageAnalysis == null) {
            startImageAnalysis()
        }
    }

    private fun getRotation(): Int = viewFinder.display?.rotation ?: Surface.ROTATION_0

    private fun isLensBack() = CameraSelector.LENS_FACING_BACK == lensFacing

    protected fun openEdit(
        path: String,
        isVideo: Boolean,
        fromGallery: Boolean = false,
    ) {
        if (viewDestroyed()) return
        val fragmentManager = activity?.supportFragmentManager ?: return
        rebindState.onEditorOpened()
        fragmentManager.inTransaction {
            add(R.id.container, EditFragment.newInstance(path, isVideo, fromGallery, fromScan()), EditFragment.TAG)
                .addToBackStack(null)
        }
    }

    protected fun checkFlash() {
        if (isLensBack()) {
            flash.visibility = View.VISIBLE
        } else {
            flash.visibility = View.GONE
        }
    }

    private fun getZoomRatio(): Float =
        camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: UNITY_ZOOM_SCALE

    @SuppressLint("RestrictedApi")
    private fun setZoomRatio(zoomRatio: Float) {
        camera?.let {
            val future = it.cameraControl.setZoomRatio(zoomRatio)
            Futures.addCallback(
                future,
                object : FutureCallback<Void> {
                    override fun onSuccess(result: Void?) {
                    }

                    override fun onFailure(t: Throwable) {
                        if (t is CameraControl.OperationCanceledException) {
                            Timber.d("$CRASHLYTICS_CAMERAX-setZoomRatio onFailure, ${t.getStackTraceString()}")
                            return
                        }
                        if (BuildConfig.DEBUG) {
                            Timber.w("$CRASHLYTICS_CAMERAX-setZoomRatio onFailure, ${t.getStackTraceString()}")
                        } else {
                            reportException("$CRASHLYTICS_CAMERAX-setZoomRatio onFailure", t)
                        }
                    }
                },
                mainExecutor,
            )
        }
    }

    @SuppressLint("RestrictedApi")
    private fun focusAndMeter(v: PreviewView): Boolean {
        val x: Float
        val y: Float
        val ue = upEvent
        if (ue != null) {
            x = ue.x
            y = ue.y
        } else {
            x = v.x + v.width / 2f
            y = v.y + v.height / 2f
        }
        upEvent = null
        focusView.focusAndMeter(x, y)

        camera?.let { c ->
            val pointFactory = v.meteringPointFactory
            val afPointWidth = 1.0f / 6.0f
            val aePointWidth = afPointWidth * 1.5f
            val afPoint = pointFactory.createPoint(x, y, afPointWidth)
            val aePoint = pointFactory.createPoint(x, y, aePointWidth)

            val future =
                c.cameraControl.startFocusAndMetering(
                    FocusMeteringAction.Builder(
                        afPoint,
                        FocusMeteringAction.FLAG_AF,
                    ).addPoint(
                        aePoint,
                        FocusMeteringAction.FLAG_AE,
                    ).build(),
                )
            Futures.addCallback(
                future,
                object : FutureCallback<FocusMeteringResult> {
                    override fun onSuccess(result: FocusMeteringResult?) {
                    }

                    override fun onFailure(t: Throwable) {
                        if (t is CameraControl.OperationCanceledException) {
                            Timber.d("$CRASHLYTICS_CAMERAX-focusAndMeter onFailure, ${t.getStackTraceString()}")
                            return
                        }
                        if (BuildConfig.DEBUG) {
                            Timber.w("$CRASHLYTICS_CAMERAX-focusAndMeter onFailure, ${t.getStackTraceString()}")
                        } else {
                            reportException("$CRASHLYTICS_CAMERAX-focusAndMeter onFailure", t)
                        }
                    }
                },
                mainExecutor,
            )
        }
        return true
    }

    protected fun getMaxZoomRatio(): Float =
        camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: ZOOM_NOT_SUPPORTED

    protected fun getMinZoomRation(): Float =
        camera?.cameraInfo?.zoomState?.value?.minZoomRatio ?: UNITY_ZOOM_SCALE

    private fun rangeLimit(
        value: Float,
        max: Float,
        min: Float,
    ) =
        min(max(value, min), max)

    private fun delta() = System.currentTimeMillis() - downEventTimestamp

    abstract fun onFlashClick()

    abstract fun appendOtherUseCases(
        useCases: ArrayList<UseCase>,
        rotation: Int,
    )

    abstract fun onDisplayChanged(rotation: Int)

    abstract fun fromScan(): Boolean

    private fun handleAnalysis(analysisResult: String) {
        if (viewDestroyed()) return

        requireContext().heavyClickVibrate()
        requireContext().defaultSharedPreferences.putBoolean(CaptureActivity.SHOW_QR_CODE, false)
        if (forScanResult) {
            val result =
                Intent().apply {
                    putExtra(CaptureActivity.ARGS_FOR_SCAN_RESULT, analysisResult)
                }
            activity?.setResult(Activity.RESULT_OK, result)
            activity?.finish()
            return
        }
        if (analysisResult.startsWith(Constants.Scheme.DEVICE)) {
            ConfirmBottomFragment.show(requireContext(), parentFragmentManager, analysisResult) { _, complete ->
                if (complete) {
                    activity?.finish()
                }
            }
            // } else if (analysisResult.startsWith(Constants.Scheme.DEVICE_TRANSFER)) {
            //     val uri = analysisResult.toUri()
            //     if (uri == Uri.EMPTY) {
            //         handleResult(requireActivity(), fromShortcut, analysisResult)
            //         return
            //     }
            //     TransferActivity.parseUri(requireContext(), false, uri, {
            //         activity?.finish()
            //     }) {
            //         handleResult(requireActivity(), fromShortcut, analysisResult)
            //     }
        } else {
            if (fromScan()) {
                val externalSchemes = requireContext().defaultSharedPreferences.getStringSet(PREF_EXTERNAL_SCHEMES, emptySet())
                if (!externalSchemes.isNullOrEmpty() && analysisResult.matchResourcePattern(externalSchemes)) {
                    WebActivity.show(requireContext(), analysisResult, null)
                    activity?.finish()
                    return
                }
                handleResult(requireActivity(), fromShortcut, analysisResult)
            } else {
                pseudoNotificationView?.addContent(analysisResult)
            }
        }
    }

    private val imageAnalyzer =
        object : ImageAnalysis.Analyzer {
            private val detecting = AtomicBoolean(false)

            override fun analyze(image: ImageProxy) {
                if (!alreadyDetected && image.planes.isNotEmpty() &&
                    detecting.compareAndSet(false, true)
                ) {
                    try {
                        decodeWithFirebaseVision(image)
                    } catch (e: Exception) {
                        decodeWithZxing(image)
                        reportException("$CRASHLYTICS_CAMERAX-decodeWithFirebaseVision failure", e)
                    }
                } else {
                    image.close()
                }
            }

            @SuppressLint("UnsafeExperimentalUsageError", "UnsafeOptInUsageError")
            private fun decodeWithFirebaseVision(image: ImageProxy) {
                val processImage = image.image
                if (processImage == null) {
                    image.close()
                    return
                }
                val inputImage = InputImage.fromMediaImage(processImage, image.imageInfo.rotationDegrees)
                val latch = CountDownLatch(1)
                scanner.process(inputImage)
                    .addOnSuccessListener { result ->
                        result.firstOrNull()?.rawValue?.let {
                            alreadyDetected = true
                            handleAnalysis(it)
                        }
                    }
                    .addOnCompleteListener {
                        if (!alreadyDetected) {
                            val bitmap = getBitmapFromImage(image)
                            if (bitmap == null) {
                                detecting.set(false)
                            } else {
                                decodeBitmapWithZxing(bitmap)
                            }
                        } else {
                            detecting.set(false)
                        }
                        image.close()
                        latch.countDown()
                    }
                latch.await()
            }

            private fun decodeWithZxing(imageProxy: ImageProxy) {
                val bitmap = getBitmapFromImage(imageProxy)
                if (bitmap == null) {
                    detecting.set(false)
                    return
                }
                val result = bitmap.decodeQR()
                if (result != null) {
                    alreadyDetected = true
                    lifecycleScope.launch(Dispatchers.Main) {
                        if (viewDestroyed()) return@launch
                        handleAnalysis(result)
                    }
                }
                imageProxy.close()
                detecting.set(false)
            }

            private fun decodeBitmapWithZxing(bitmap: Bitmap) {
                val result = bitmap.decodeQR()
                if (result != null) {
                    alreadyDetected = true
                    lifecycleScope.launch(Dispatchers.Main) {
                        if (viewDestroyed()) return@launch
                        handleAnalysis(result)
                    }
                }
                detecting.set(false)
            }

            private fun getBitmapFromImage(image: ImageProxy): Bitmap? {
                return try {
                    val byteArray = ImageUtil.imageToJpegByteArray(image)
                    BitmapFactory.decodeByteArray(byteArray, 0, byteArray.size)
                } catch (e: Exception) {
                    reportException("$CRASHLYTICS_CAMERAX-getBitmapFromImage failure", e)
                    null
                }
            }
        }

    class S : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        lateinit var listener: ScaleGestureDetector.OnScaleGestureListener

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            return listener.onScale(detector)
        }
    }

    inner class PinchToZoomGestureDetector(
        context: Context,
        s: S = S(),
    ) : ScaleGestureDetector(context, s), ScaleGestureDetector.OnScaleGestureListener {
        init {
            s.listener = this
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            var scale = detector.scaleFactor
            scale =
                if (scale > 1f) {
                    1.0f + (scale - 1.0f) * 2
                } else {
                    1.0f - (1.0f - scale) * 2
                }

            var newRatio = getZoomRatio() * scale
            newRatio = rangeLimit(newRatio, getMaxZoomRatio(), getMinZoomRation())
            setZoomRatio(newRatio)
            return true
        }

        override fun onScaleBegin(detector: ScaleGestureDetector) = true

        override fun onScaleEnd(detector: ScaleGestureDetector) {
        }
    }
}

internal class CameraRebindState {
    var cameraPausedForMultiWindow: Boolean = false
        private set
    var pendingViewportRebind: Boolean = false
        private set
    var isEditOpen: Boolean = false
        private set

    fun isEditActive(isEditFragmentVisible: Boolean): Boolean =
        isEditOpen || isEditFragmentVisible

    fun shouldDeferBind(isRecordingVideo: Boolean, isEditFragmentVisible: Boolean): Boolean =
        isRecordingVideo || isEditActive(isEditFragmentVisible)

    fun onFocusLost(isRecordingVideo: Boolean, isEditFragmentVisible: Boolean): Boolean {
        if (cameraPausedForMultiWindow) return false
        cameraPausedForMultiWindow = true
        if (!shouldDeferBind(isRecordingVideo, isEditFragmentVisible)) {
            pendingViewportRebind = false
        }
        return true
    }

    fun onFocusRegained(
        hasCamera: Boolean,
        isRecordingVideo: Boolean,
        isEditFragmentVisible: Boolean,
    ): Boolean {
        if (!cameraPausedForMultiWindow && hasCamera) return false
        cameraPausedForMultiWindow = false
        if (shouldDeferBind(isRecordingVideo, isEditFragmentVisible)) {
            pendingViewportRebind = true
            return false
        }
        pendingViewportRebind = false
        return true
    }

    fun onViewportChange(isRecordingVideo: Boolean, isEditFragmentVisible: Boolean): Boolean {
        if (cameraPausedForMultiWindow) return false
        if (shouldDeferBind(isRecordingVideo, isEditFragmentVisible)) {
            pendingViewportRebind = true
            return false
        }
        pendingViewportRebind = false
        return true
    }

    fun deferPendingViewportRebind() {
        pendingViewportRebind = true
    }

    fun onEditorOpened() {
        isEditOpen = true
    }

    fun onEditorClosed(isRecordingVideo: Boolean): Boolean {
        isEditOpen = false
        return consumePendingViewportRebind(
            isRecordingVideo = isRecordingVideo,
            isEditFragmentVisible = false,
        )
    }

    fun consumePendingViewportRebind(
        isRecordingVideo: Boolean,
        isEditFragmentVisible: Boolean,
    ): Boolean {
        if (!pendingViewportRebind || cameraPausedForMultiWindow || shouldDeferBind(isRecordingVideo, isEditFragmentVisible)) {
            return false
        }
        pendingViewportRebind = false
        return true
    }

    fun reset() {
        isEditOpen = false
        pendingViewportRebind = false
    }
}
