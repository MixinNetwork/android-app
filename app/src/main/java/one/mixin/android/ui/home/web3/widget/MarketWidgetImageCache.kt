package one.mixin.android.ui.home.web3.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

internal object MarketWidgetImageCache {

    const val CACHE_DIR_NAME: String = "market_watchlist_widget"
    const val CACHE_SUFFIX_ICON: String = "icon"
    const val CACHE_SUFFIX_SPARKLINE: String = "sparkline"

    fun cacheDir(context: Context): File = File(context.cacheDir, CACHE_DIR_NAME)

    suspend fun cacheImage(
        context: Context,
        dir: File,
        coinId: String,
        suffix: String,
        url: String,
        widthPx: Int,
        heightPx: Int,
        tintColor: Int? = null,
        circleCrop: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        if (url.isBlank()) {
            Timber.w("MarketWidgetImageCache: blank url for coinId=%s suffix=%s", coinId, suffix)
            return@withContext false
        }
        val safeWidth = widthPx.coerceAtLeast(1)
        val safeHeight = heightPx.coerceAtLeast(1)
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(safeWidth, safeHeight)
            .scale(if (circleCrop) Scale.FILL else Scale.FIT)
            .precision(Precision.EXACT)
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .build()
        val result = try {
            SingletonImageLoader.get(context).execute(request)
        } catch (t: Throwable) {
            Timber.w(t, "MarketWidgetImageCache: load threw for coinId=%s suffix=%s url=%s", coinId, suffix, url)
            return@withContext false
        }
        when (result) {
            is ErrorResult -> {
                Timber.w(
                    result.throwable,
                    "MarketWidgetImageCache: load failed for coinId=%s suffix=%s url=%s",
                    coinId,
                    suffix,
                    url,
                )
                false
            }
            is SuccessResult -> {
                val decoded = try {
                    result.image.toBitmap()
                } catch (t: Throwable) {
                    Timber.w(
                        t,
                        "MarketWidgetImageCache: toBitmap failed for coinId=%s suffix=%s url=%s",
                        coinId,
                        suffix,
                        url,
                    )
                    return@withContext false
                }
                if (decoded.width <= 0 || decoded.height <= 0) {
                    Timber.w(
                        "MarketWidgetImageCache: empty bitmap (%dx%d) for coinId=%s suffix=%s url=%s",
                        decoded.width,
                        decoded.height,
                        coinId,
                        suffix,
                        url,
                    )
                    return@withContext false
                }
                val softwareBitmap = if (decoded.config == Bitmap.Config.HARDWARE) {
                    decoded.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    decoded
                }
                val rendered = renderToTargetBitmap(
                    source = softwareBitmap,
                    targetWidth = safeWidth,
                    targetHeight = safeHeight,
                    tintColor = tintColor,
                    circleCrop = circleCrop,
                )
                val targetFile = File(dir, "${coinId}_$suffix.png")
                writeBitmapAtomically(targetFile, rendered)
            }
        }
    }

    internal fun renderToTargetBitmap(
        source: Bitmap,
        targetWidth: Int,
        targetHeight: Int,
        tintColor: Int? = null,
        circleCrop: Boolean = false,
    ): Bitmap {
        val output = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val scale = if (circleCrop) {
            maxOf(
                targetWidth.toFloat() / source.width.toFloat(),
                targetHeight.toFloat() / source.height.toFloat(),
            )
        } else {
            minOf(
                targetWidth.toFloat() / source.width.toFloat(),
                targetHeight.toFloat() / source.height.toFloat(),
            )
        }
        val drawWidth = (source.width * scale).coerceAtLeast(1f)
        val drawHeight = (source.height * scale).coerceAtLeast(1f)
        val left = (targetWidth - drawWidth) / 2f
        val top = (targetHeight - drawHeight) / 2f
        val dstRect = RectF(left, top, left + drawWidth, top + drawHeight)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            if (tintColor != null) {
                colorFilter = PorterDuffColorFilter(tintColor, PorterDuff.Mode.SRC_IN)
            }
        }
        if (circleCrop) {
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            val radius = minOf(targetWidth, targetHeight) / 2f
            canvas.drawCircle(targetWidth / 2f, targetHeight / 2f, radius, maskPaint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        }
        canvas.drawBitmap(source, null, dstRect, paint)
        return output
    }

    internal fun writeBitmapAtomically(targetFile: File, bitmap: Bitmap): Boolean {
        val dir = targetFile.parentFile ?: return false
        if (!dir.exists() && !dir.mkdirs()) {
            Timber.w("MarketWidgetImageCache: failed to create cache dir %s", dir.absolutePath)
            return false
        }
        val tempFile = File(dir, ".${targetFile.name}.${System.nanoTime()}.tmp")
        return try {
            FileOutputStream(tempFile).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw IOException("Bitmap.compress returned false for ${targetFile.name}")
                }
                out.flush()
            }
            if (tempFile.renameTo(targetFile)) {
                true
            } else if (targetFile.exists() && targetFile.delete() && tempFile.renameTo(targetFile)) {
                true
            } else {
                Timber.w("MarketWidgetImageCache: renameTo failed %s -> %s", tempFile.name, targetFile.name)
                tempFile.delete()
                false
            }
        } catch (t: Throwable) {
            Timber.w(t, "MarketWidgetImageCache: failed to write %s", targetFile.name)
            tempFile.delete()
            false
        }
    }
}
