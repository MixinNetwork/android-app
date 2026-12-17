@file:Suppress("DEPRECATION")

package one.mixin.android.extension

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.renderscript.Allocation
import android.renderscript.Element
import android.renderscript.RenderScript
import android.renderscript.ScriptIntrinsicBlur
import androidx.annotation.IntRange
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.Result
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.qrcode.QRCodeReader
import one.mixin.android.crypto.Base64
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.EnumMap
import java.util.EnumSet
import androidx.core.graphics.scale
import androidx.core.graphics.createBitmap
import kotlin.math.max

fun Bitmap.toBytes(): ByteArray {
    ByteArrayOutputStream().use { stream ->
        compress(Bitmap.CompressFormat.JPEG, 100, stream)
        return stream.toByteArray()
    }
}

fun Bitmap.toPNGBytes(): ByteArray {
    ByteArrayOutputStream().use { stream ->
        compress(Bitmap.CompressFormat.PNG, 100, stream)
        return stream.toByteArray()
    }
}

fun Bitmap.saveGroupAvatar(
    ctx: Context,
    name: String,
) {
    try {
        ByteArrayOutputStream().use { bos ->
            compress(Bitmap.CompressFormat.PNG, 100, bos)
            FileOutputStream(ctx.getGroupAvatarPath(name)).use { fos ->
                fos.write(bos.toByteArray())
                fos.flush()
            }
        }
    } catch (_: Exception) {
    }
}

@Throws(IOException::class)
fun Bitmap.save(file: File) {
    ByteArrayOutputStream().use { bos ->
        compress(Bitmap.CompressFormat.PNG, 100, bos)
        FileOutputStream(file).use { fos ->
            fos.write(bos.toByteArray())
            fos.flush()
        }
    }
}

private const val MAX_QR_DECODE_DIMENSION = 2048
private const val RETRY_QR_DECODE_DIMENSION = 1024

fun Bitmap.decodeQR(): String? {
    if (width <= 0 || height <= 0) return null
    // Check if the bitmap is hardware accelerated and convert it to a software bitmap if needed
    val softwareBitmap = if (config == Bitmap.Config.HARDWARE) {
        copy(Bitmap.Config.ARGB_8888, false)
    } else {
        this
    }
    var workingBitmap: Bitmap? = null
    try {
        workingBitmap =
            if (max(softwareBitmap.width, softwareBitmap.height) > MAX_QR_DECODE_DIMENSION) {
                softwareBitmap.scaleDown(MAX_QR_DECODE_DIMENSION)
            } else {
                softwareBitmap
            }
        decodeQRBitmap(workingBitmap)?.let { return it }
        val maxSide = max(workingBitmap.width, workingBitmap.height)
        if (maxSide > RETRY_QR_DECODE_DIMENSION) {
            val scaled = workingBitmap.scaleDown(RETRY_QR_DECODE_DIMENSION)
            try {
                return decodeQRBitmap(scaled)
            } finally {
                if (scaled !== workingBitmap && scaled !== softwareBitmap && scaled !== this) {
                    scaled.recycle()
                }
            }
        }
        return null
    } finally {
        if (workingBitmap != null && workingBitmap !== softwareBitmap && workingBitmap !== this) {
            workingBitmap.recycle()
        }
        if (softwareBitmap !== this) {
            softwareBitmap.recycle()
        }
    }
}

private fun decodeQRBitmap(bitmap: Bitmap): String? {
    val width = bitmap.width
    val height = bitmap.height
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    return decodeLuminanceSource(RGBLuminanceSource(width, height, pixels))
}

private fun decodeLuminanceSource(source: LuminanceSource): String? {
    val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java)
    hints[DecodeHintType.TRY_HARDER] = true
    hints[DecodeHintType.POSSIBLE_FORMATS] = EnumSet.of(BarcodeFormat.QR_CODE)

    val multiReader = QRCodeMultiReader()
    val hybridBitmap = BinaryBitmap(HybridBinarizer(source))
    try {
        val multiResults = multiReader.decodeMultiple(hybridBitmap, hints)
        pickPrimaryQrResult(multiResults)?.let { return it.text }
    } catch (_: ReaderException) {
    }

    val globalBitmap = BinaryBitmap(GlobalHistogramBinarizer(source))
    try {
        val multiResults = multiReader.decodeMultiple(globalBitmap, hints)
        pickPrimaryQrResult(multiResults)?.let { return it.text }
    } catch (_: ReaderException) {
    }

    val reader = QRCodeReader()
    try {
        val hintsPure = EnumMap(hints)
        hintsPure[DecodeHintType.PURE_BARCODE] = true
        reader.decode(globalBitmap, hintsPure)?.let { return it.text }
    } catch (_: ReaderException) {
    }

    try {
        reader.decode(hybridBitmap, hints)?.let { return it.text }
    } catch (_: ReaderException) {
    }

    try {
        reader.decode(globalBitmap, hints)?.let { return it.text }
    } catch (_: ReaderException) {
    }

    return null
}

private fun pickPrimaryQrResult(results: Array<Result>?): Result? {
    if (results.isNullOrEmpty()) return null
    if (results.size == 1) return results[0]
    return results.maxByOrNull { result ->
        val points = result.resultPoints
        if (points.isNullOrEmpty()) {
            0f
        } else {
            var minX = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (point in points) {
                if (point == null) continue
                if (point.x < minX) minX = point.x
                if (point.x > maxX) maxX = point.x
                if (point.y < minY) minY = point.y
                if (point.y > maxY) maxY = point.y
            }
            if (maxX > minX && maxY > minY) (maxX - minX) * (maxY - minY) else 0f
        }
    }
}

fun Bitmap.scaleUp(minSize: Int): Bitmap {
    if (minSize <= 0 || (width >= minSize && height >= minSize)) return this

    val small = if (width > height) height else width
    val ratio = small / minSize.toFloat()
    return this.scale((width / ratio).toInt(), (height / ratio).toInt())
}

fun Bitmap.scaleDown(maxSize: Int): Bitmap {
    if (maxSize <= 0 || width <= 0 || height <= 0 || (width <= maxSize && height <= maxSize)) return this

    val large = if (width > height) width else height
    val ratio = large / maxSize.toFloat()
    val targetWidth = (width / ratio).toInt().coerceAtLeast(1)
    val targetHeight = (height / ratio).toInt().coerceAtLeast(1)
    return this.scale(targetWidth, targetHeight)
}

fun Bitmap.base64Encode(format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): String? {
    var result: String? = null
    var baos: ByteArrayOutputStream? = null
    try {
        if (isRecycled) return null
        baos = ByteArrayOutputStream()
        compress(format, 100, baos)
        baos.flush()
        baos.close()
        val bitmapBytes = baos.toByteArray()
        result = Base64.encodeBytes(bitmapBytes)
    } catch (e: IOException) {
        Timber.e(e)
    } finally {
        try {
            if (baos != null) {
                baos.flush()
                baos.close()
            }
        } catch (e: IOException) {
            Timber.e(e)
        }
    }
    return result
}

fun decodeBitmapFromBase64(base64Data: String): Bitmap {
    val bytes = Base64.decode(base64Data)
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}

@Suppress("DEPRECATION")
fun Bitmap.blurBitmap(
    @IntRange(from = 0, to = 25) radius: Int,
): Bitmap {
    val input = Allocation.createFromBitmap(rs, this)
    val output = Allocation.createTyped(rs, input.type)
    val script = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs))
    val result = createBitmap(width, height, config ?: Bitmap.Config.ARGB_8888)
    script.setRadius(radius.toFloat())
    script.setInput(input)
    script.forEach(output)
    output.copyTo(result)
    return result
}

@Suppress("DEPRECATION")
private lateinit var rs: RenderScript

@Suppress("DEPRECATION")
fun initRenderScript(context: Context) {
    if (!::rs.isInitialized) {
        rs = RenderScript.create(context.applicationContext)
    }
}
