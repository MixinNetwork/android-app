package one.mixin.android.ui.nsh

import android.graphics.Color
import android.graphics.Outline
import android.graphics.PorterDuff
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import coil3.dispose
import coil3.load
import coil3.request.allowHardware
import com.longbridge.nsh.NshComponent
import com.longbridge.nsh.NshComponentContext
import one.mixin.android.R

internal class NshImage(private val context: NshComponentContext) : NshComponent {
    private val image =
        ImageView(context.getContext()).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider =
                object : ViewOutlineProvider() {
                    override fun getOutline(
                        view: View,
                        outline: Outline,
                    ) {
                        outline.setOval(0, 0, view.width, view.height)
                    }
                }
        }
    private val handler = Handler(Looper.getMainLooper())
    private val load = Runnable { loadImage() }
    private var src: String? = null
    private var cacheKey: String? = null
    private var avatar = false
    private var loaded = false

    override fun view(): View = image

    override fun setProp(
        name: String,
        value: Any?,
    ) {
        val string = value as? String
        when (name) {
            "src" -> {
                if (src == string) return
                src = string
                scheduleLoad()
            }
            "cacheKey" -> {
                if (cacheKey == string) return
                cacheKey = string
                scheduleLoad()
            }
            "placeholder" -> {
                avatar = string == "avatar"
                updatePlaceholder()
            }
            "objectFit" ->
                image.scaleType =
                    when (string) {
                        "fill" -> ImageView.ScaleType.FIT_XY
                        "contain" -> ImageView.ScaleType.FIT_CENTER
                        "none" -> ImageView.ScaleType.CENTER
                        "scale-down" -> ImageView.ScaleType.CENTER_INSIDE
                        else -> ImageView.ScaleType.CENTER_CROP
                    }
            "circular" -> image.clipToOutline = value == true
            "tintColor" -> {
                val color = string?.let { runCatching { Color.parseColor(it) }.getOrNull() }
                if (color == null) image.clearColorFilter() else image.setColorFilter(color, PorterDuff.Mode.SRC_IN)
            }
        }
    }

    private fun updatePlaceholder() {
        image.setBackgroundResource(if (avatar && !loaded) R.drawable.ic_avatar_place_holder else 0)
    }

    private fun scheduleLoad() {
        handler.removeCallbacks(load)
        image.dispose()
        image.setImageDrawable(null)
        loaded = false
        updatePlaceholder()
        handler.post(load)
    }

    private fun loadImage() {
        val url = src ?: return
        val uri = Uri.parse(url)
        if (uri.scheme != "https" || uri.host.isNullOrBlank()) return
        val key = cacheKey
        image.load(url) {
            allowHardware(false)
            if (!key.isNullOrBlank()) {
                memoryCacheKey(key)
                diskCacheKey(key)
            }
            listener(
                onSuccess = { _, _ ->
                    if (src == url && cacheKey == key) {
                        loaded = true
                        updatePlaceholder()
                        context.emit("load", url)
                    }
                },
            )
        }
    }

    override fun destroy() {
        handler.removeCallbacks(load)
        image.dispose()
        image.setImageDrawable(null)
    }
}
