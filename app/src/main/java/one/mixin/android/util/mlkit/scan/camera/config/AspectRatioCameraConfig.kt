package one.mixin.android.util.mlkit.scan.camera.config

import android.content.Context
import android.view.View
import androidx.camera.core.AspectRatio
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.AspectRatioStrategy.FALLBACK_RULE_AUTO
import androidx.camera.core.resolutionselector.ResolutionSelector
import one.mixin.android.extension.windowHeight
import one.mixin.android.extension.windowWidth
import timber.log.Timber
import kotlin.math.abs

internal fun resolveCameraAspectRatio(
    width: Int,
    height: Int,
): Int {
    if (width <= 0 || height <= 0) return AspectRatio.RATIO_4_3
    val ratio = maxOf(width, height).toFloat() / minOf(width, height).toFloat()
    return if (abs(ratio - 4.0f / 3.0f) < abs(ratio - 16.0f / 9.0f)) {
        AspectRatio.RATIO_4_3
    } else {
        AspectRatio.RATIO_16_9
    }
}

class AspectRatioCameraConfig(
    private val context: Context,
    private val previewViewProvider: (() -> View?)? = null,
) : CameraConfig() {
    private fun currentResolutionSelector(): ResolutionSelector {
        val preview = previewViewProvider?.invoke()
        val width = preview?.width?.takeIf { it > 0 } ?: context.windowWidth()
        val height = preview?.height?.takeIf { it > 0 } ?: context.windowHeight()
        val aspectRatio = resolveCameraAspectRatio(width, height)
        Timber.d("aspectRatio:$aspectRatio (${width}x$height)")
        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy(aspectRatio, FALLBACK_RULE_AUTO))
            .build()
    }

    override fun options(builder: Preview.Builder): Preview {
        builder.setResolutionSelector(currentResolutionSelector())
        return super.options(builder)
    }

    override fun options(builder: ImageAnalysis.Builder): ImageAnalysis {
        builder.setResolutionSelector(currentResolutionSelector())
        return super.options(builder)
    }
}
