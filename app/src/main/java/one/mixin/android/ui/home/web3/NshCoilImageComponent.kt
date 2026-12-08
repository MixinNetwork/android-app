package one.mixin.android.ui.home.web3

import android.graphics.Color
import android.graphics.Outline
import android.graphics.PorterDuff
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import coil3.dispose
import coil3.load
import coil3.request.allowHardware
import coil3.request.error
import coil3.request.placeholder
import com.longbridge.nsh.NshComponent
import com.longbridge.nsh.NshComponentContext
import one.mixin.android.R

/**
 * Native NSH component backed directly by Mixin's shared Coil 3 ImageLoader
 * (same OkHttp HTTP/2 pool, memory cache, disk cache, and SVG decoder as native screens).
 */
class NshCoilImageComponent(
    context: NshComponentContext,
) : NshComponent {
    companion object {
        const val NAME = "MixinImage"

        val FACTORY: NshComponent.Factory =
            NshComponent.Factory { ctx ->
                NshCoilImageComponent(ctx)
            }

        private val OVAL_OUTLINE_PROVIDER =
            object : ViewOutlineProvider() {
                override fun getOutline(
                    view: View,
                    outline: Outline,
                ) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private val imageView =
        ImageView(context.getContext()).apply {
            layoutParams =
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            scaleType = ImageView.ScaleType.CENTER_CROP
        }

    private var src: String? = null
    private var cacheKey: String? = null
    private var placeholderKind: String? = null
    private var circular: Boolean = false
    private var tintColorHex: String? = null

    private var loadedSrc: String? = null
    private var loadedCacheKey: String? = null
    private var loadedPlaceholderKind: String? = null
    private var pendingLoad = false
    private var destroyed = false

    private val loadRunnable =
        Runnable {
            pendingLoad = false
            if (!destroyed) {
                executeLoad()
            }
        }

    override fun view(): View = imageView

    override fun setProp(
        name: String,
        value: Any?,
    ) {
        if (destroyed) return
        when (name) {
            "src" -> {
                val next = (value as? String)?.takeIf { it.isNotBlank() }
                if (next != src) {
                    src = next
                    clearCurrentImageForReuse()
                    scheduleLoad()
                }
            }

            "cacheKey" -> {
                val next = (value as? String)?.takeIf { it.isNotBlank() }
                if (next != cacheKey) {
                    cacheKey = next
                    scheduleLoad()
                }
            }

            "placeholder" -> {
                val next = (value as? String)?.takeIf { it.isNotBlank() }
                if (next != placeholderKind) {
                    placeholderKind = next
                    if (src == null) {
                        applyEmptyPlaceholder()
                    } else {
                        scheduleLoad()
                    }
                }
            }

            "objectFit" -> {
                imageView.scaleType =
                    when (value as? String) {
                        "fill" -> ImageView.ScaleType.FIT_XY
                        "contain" -> ImageView.ScaleType.FIT_CENTER
                        "none" -> ImageView.ScaleType.CENTER
                        "scale-down" -> ImageView.ScaleType.CENTER_INSIDE
                        else -> ImageView.ScaleType.CENTER_CROP
                    }
            }

            "circular" -> {
                val next = value == true
                if (next != circular) {
                    circular = next
                    if (next) {
                        imageView.outlineProvider = OVAL_OUTLINE_PROVIDER
                        imageView.clipToOutline = true
                    } else {
                        imageView.clipToOutline = false
                        imageView.outlineProvider = ViewOutlineProvider.BACKGROUND
                    }
                    imageView.invalidateOutline()
                }
            }

            "tintColor" -> {
                val next = (value as? String)?.takeIf { it.isNotBlank() }
                if (next != tintColorHex) {
                    tintColorHex = next
                    val parsed = next?.let { runCatching { Color.parseColor(it) }.getOrNull() }
                    if (parsed != null) {
                        imageView.setColorFilter(parsed, PorterDuff.Mode.SRC_IN)
                    } else {
                        imageView.clearColorFilter()
                    }
                }
            }
        }
    }

    override fun destroy() {
        destroyed = true
        pendingLoad = false
        mainHandler.removeCallbacks(loadRunnable)
        imageView.dispose()
        imageView.setImageDrawable(null)
    }

    private fun clearCurrentImageForReuse() {
        imageView.dispose()
        applyEmptyPlaceholder()
        loadedSrc = null
        loadedCacheKey = null
        loadedPlaceholderKind = null
    }

    private fun applyEmptyPlaceholder() {
        if (placeholderKind == "avatar") {
            imageView.setImageResource(R.drawable.ic_avatar_place_holder)
        } else {
            imageView.setImageDrawable(null)
        }
    }

    private fun scheduleLoad() {
        if (pendingLoad) return
        pendingLoad = true
        mainHandler.post(loadRunnable)
    }

    private fun executeLoad() {
        val url = src
        val key = cacheKey
        val placeholder = placeholderKind
        if (url == null) {
            clearCurrentImageForReuse()
            return
        }
        if (url == loadedSrc && key == loadedCacheKey && placeholder == loadedPlaceholderKind) {
            return
        }
        loadedSrc = url
        loadedCacheKey = key
        loadedPlaceholderKind = placeholder

        imageView.load(url) {
            allowHardware(false)
            if (key != null) {
                memoryCacheKey(key)
                diskCacheKey(key)
            }
            if (placeholder == "avatar") {
                placeholder(R.drawable.ic_avatar_place_holder)
                error(R.drawable.ic_avatar_place_holder)
            }
        }
    }
}
