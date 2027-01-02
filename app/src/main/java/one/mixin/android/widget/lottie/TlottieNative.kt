package one.mixin.android.widget.lottie

import android.content.Context
import android.graphics.Bitmap
import androidx.annotation.RawRes
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

internal object TlottieNative {
    @JvmStatic
    external fun create(
        json: ByteArray,
        meta: FloatArray,
    ): Long

    @JvmStatic
    external fun destroy(ptr: Long)

    @JvmStatic
    external fun renderFrame(
        ptr: Long,
        frame: Float,
        bitmap: Bitmap,
        width: Int,
        height: Int,
        clear: Boolean,
    ): Boolean
}

internal object TlottieRawCache {
    private val cache = ConcurrentHashMap<Int, ByteArray>()

    fun load(
        context: Context,
        @RawRes rawRes: Int,
    ): ByteArray? {
        cache[rawRes]?.let { return it }
        return try {
            val bytes = context.resources.openRawResource(rawRes).use { it.readBytes() }
            if (bytes.isEmpty()) {
                null
            } else {
                cache.putIfAbsent(rawRes, bytes) ?: bytes
            }
        } catch (e: Throwable) {
            Timber.e(e)
            null
        }
    }
}
