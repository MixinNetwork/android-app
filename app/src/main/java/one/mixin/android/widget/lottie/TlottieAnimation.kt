package one.mixin.android.widget.lottie

import android.graphics.Bitmap
import androidx.annotation.RawRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

private const val MAX_RENDER_DIMENSION = 1024f
private const val MAX_RENDER_FPS = 60.0
private const val NANOS_PER_SECOND = 1_000_000_000.0
private val DEFAULT_MIN_SIZE = 24.dp

@Composable
fun TlottieAnimation(
    @RawRes rawRes: Int,
    modifier: Modifier = Modifier,
    iterations: Int = Int.MAX_VALUE,
    playKey: Any? = Unit,
    contentDescription: String? = null,
    onFinished: (() -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
) {
    val containerModifier =
        if (contentDescription != null) {
            modifier
                .defaultMinSize(minWidth = DEFAULT_MIN_SIZE, minHeight = DEFAULT_MIN_SIZE)
                .semantics {
                    this.contentDescription = contentDescription
                }
        } else {
            modifier.defaultMinSize(minWidth = DEFAULT_MIN_SIZE, minHeight = DEFAULT_MIN_SIZE)
        }
    if (LocalInspectionMode.current) {
        Box(modifier = containerModifier) {
            placeholder?.invoke()
        }
        return
    }

    val context = LocalContext.current
    val currentOnFinished by rememberUpdatedState(onFinished)
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var hasFrame by remember(rawRes, playKey) { mutableStateOf(false) }
    var displayedFrame by remember(rawRes, playKey) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(rawRes, containerSize, iterations, playKey) {
        if (containerSize.width <= 0 || containerSize.height <= 0) {
            return@LaunchedEffect
        }
        if (iterations <= 0) {
            currentOnFinished?.invoke()
            return@LaunchedEffect
        }

        val ptrRef = AtomicLong(0L)
        var stagingBitmap: Bitmap? = null
        val meta = FloatArray(4)

        fun releaseNativeAndStaging() {
            val handle = ptrRef.getAndSet(0L)
            if (handle != 0L) {
                TlottieNative.destroy(handle)
            }
            stagingBitmap?.let { bitmap ->
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
                stagingBitmap = null
            }
        }

        try {
            withContext(Dispatchers.IO) {
                val bytes = TlottieRawCache.load(context.applicationContext, rawRes)
                if (bytes == null || bytes.isEmpty()) return@withContext
                val created =
                    try {
                        TlottieNative.create(bytes, meta)
                    } catch (e: UnsatisfiedLinkError) {
                        Timber.e(e)
                        0L
                    }
                if (created != 0L) {
                    // Store before exiting withContext so cancellation during dispatch still destroys it in finally.
                    ptrRef.set(created)
                }
            }
            val ptr = ptrRef.get()
            if (ptr == 0L) {
                if (iterations != Int.MAX_VALUE) {
                    currentOnFinished?.invoke()
                }
                return@LaunchedEffect
            }

            val frameCount = meta[0].toInt().coerceAtLeast(1)
            val frameRate = meta[1].takeIf { it.isFinite() && it > 0f } ?: 30f
            val compWidth = meta[2].takeIf { it.isFinite() && it > 0f } ?: containerSize.width.toFloat()
            val compHeight = meta[3].takeIf { it.isFinite() && it > 0f } ?: containerSize.height.toFloat()

            val fitScale = minOf(containerSize.width / compWidth, containerSize.height / compHeight)
            val cappedScale = minOf(fitScale, MAX_RENDER_DIMENSION / maxOf(compWidth, compHeight))
            val renderWidth = (compWidth * cappedScale).roundToInt().coerceAtLeast(1)
            val renderHeight = (compHeight * cappedScale).roundToInt().coerceAtLeast(1)

            val staging = Bitmap.createBitmap(renderWidth, renderHeight, Bitmap.Config.ARGB_8888)
            stagingBitmap = staging
            val maxFrame = (frameCount - 1).toFloat()

            suspend fun renderSnapshot(frame: Float): ImageBitmap? =
                withContext(Dispatchers.Default) {
                    if (!TlottieNative.renderFrame(ptr, frame, staging, renderWidth, renderHeight, true)) {
                        return@withContext null
                    }
                    // Publish an immutable copy so HWUI never reads a bitmap while the worker mutates staging.
                    staging.copy(Bitmap.Config.ARGB_8888, false)?.asImageBitmap()
                }

            val firstFrame = renderSnapshot(0f)
            if (firstFrame == null) {
                if (iterations != Int.MAX_VALUE) {
                    currentOnFinished?.invoke()
                }
                return@LaunchedEffect
            }
            displayedFrame = firstFrame
            hasFrame = true

            if (frameCount <= 1) {
                releaseNativeAndStaging()
                if (iterations != Int.MAX_VALUE) {
                    currentOnFinished?.invoke()
                }
                awaitCancellation()
            }

            val cycleDurationNanos =
                ((frameCount.toDouble() / frameRate.toDouble()) * NANOS_PER_SECOND)
                    .toLong()
                    .coerceAtLeast(1L)
            val minFrameIntervalNanos =
                ((NANOS_PER_SECOND / frameRate.toDouble().coerceAtMost(MAX_RENDER_FPS)) * 0.75).toLong()
            val infinite = iterations == Int.MAX_VALUE
            val totalDurationNanos =
                if (infinite) {
                    Long.MAX_VALUE
                } else {
                    val rawTotal = cycleDurationNanos.toDouble() * iterations.toDouble()
                    if (rawTotal >= Long.MAX_VALUE.toDouble()) Long.MAX_VALUE else rawTotal.toLong()
                }

            val startNanos = withFrameNanos { it }
            var lastRenderNanos = startNanos
            while (isActive) {
                val nowNanos = withFrameNanos { it }
                val elapsedNanos = (nowNanos - startNanos).coerceAtLeast(0L)
                if (!infinite && elapsedNanos >= totalDurationNanos) {
                    val lastFrame = renderSnapshot(maxFrame)
                    if (lastFrame != null) {
                        displayedFrame = lastFrame
                    }
                    releaseNativeAndStaging()
                    currentOnFinished?.invoke()
                    awaitCancellation()
                }

                if (nowNanos - lastRenderNanos < minFrameIntervalNanos) {
                    continue
                }
                lastRenderNanos = nowNanos

                val cycleNanos = elapsedNanos % cycleDurationNanos
                val frame =
                    ((cycleNanos.toDouble() / NANOS_PER_SECOND) * frameRate.toDouble())
                        .toFloat()
                        .coerceIn(0f, maxFrame)

                val snapshot = renderSnapshot(frame)
                if (snapshot != null) {
                    displayedFrame = snapshot
                }
            }
        } finally {
            releaseNativeAndStaging()
        }
    }

    Box(
        modifier = containerModifier.onSizeChanged { containerSize = it },
    ) {
        if (hasFrame) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val frame = displayedFrame ?: return@Canvas
                val srcW = frame.width.toFloat()
                val srcH = frame.height.toFloat()
                if (srcW <= 0f || srcH <= 0f || size.width <= 0f || size.height <= 0f) {
                    return@Canvas
                }
                val scale = minOf(size.width / srcW, size.height / srcH)
                val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
                val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
                val offsetX = ((size.width - dstW) / 2f).roundToInt()
                val offsetY = ((size.height - dstH) / 2f).roundToInt()
                drawImage(
                    image = frame,
                    dstOffset = IntOffset(offsetX, offsetY),
                    dstSize = IntSize(dstW, dstH),
                    filterQuality = FilterQuality.Low,
                )
            }
        } else {
            placeholder?.invoke()
        }
    }
}
