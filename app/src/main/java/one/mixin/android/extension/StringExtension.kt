@file:Suppress("NOTHING_TO_INLINE")

package one.mixin.android.extension

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.icu.text.CompactDecimalFormat
import android.net.Uri
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import androidx.media3.common.util.Util
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonSyntaxException
import com.google.gson.reflect.TypeToken
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.ByteMatrix
import com.google.zxing.qrcode.encoder.Encoder
import java.util.EnumMap
import kotlin.math.hypot
import okio.Buffer
import okio.ByteString
import okio.GzipSink
import okio.GzipSource
import okio.Source
import okio.buffer
import one.mixin.android.util.GzipException
import org.sol4k.Base58
import org.threeten.bp.Instant
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.DecimalFormat
import java.util.Arrays
import java.util.Formatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.roundToInt
private const val QUIET_ZONE_SIZE = 4
private const val MIN_QR_QUIET_ZONE_MODULES = 2
private const val MAX_QR_CUTOUT_RATIO = 0.28f
private const val MAX_QR_RENDER_SIZE = 1024

fun String.generateQRCode(
    qrSize: Int,
    padding: Int = 32.dp,
    innerPadding: Int = 0,
    foregroundColor: Int = Color.BLACK,
    outputSize: Int? = null,
    errorCorrectionLevel: ErrorCorrectionLevel = ErrorCorrectionLevel.H,
    cornerRadius: Float = 0f,
    minModulePx: Int = 0,
    innerRatio: Float = 0f,
    maxInnerPadding: Int = 0,
): Pair<Bitmap, Int> {
    require(isNotEmpty()) { "Found empty contents" }
    require(qrSize >= 0) { "Requested dimensions are too small: $qrSize" }
    val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java)
    if (!all { it.code <= 0xFF }) {
        hints[EncodeHintType.CHARACTER_SET] = StandardCharsets.UTF_8.name()
    }
    val code = Encoder.encode(this, errorCorrectionLevel, hints)
    val input = checkNotNull(code.matrix)
    val inputWidth = input.width
    val inputHeight = input.height
    var sideQuadSize = 0
    for (x in 0 until inputWidth) {
        if (x < inputWidth && input[x, 0].toInt() == 1) {
            sideQuadSize++
        } else {
            break
        }
    }

    val displaySize = (outputSize ?: qrSize).coerceAtLeast(inputWidth + QUIET_ZONE_SIZE * 2)
    val effectivePadding = padding.coerceIn(0, (displaySize * 0.25f).roundToInt())
    val targetMatrixBudget = (displaySize - effectivePadding * 2).coerceAtLeast(inputWidth)
    val baseMultiple =
        if (effectivePadding > 0) {
            minOf(
                targetMatrixBudget / inputWidth,
                displaySize / (inputWidth + MIN_QR_QUIET_ZONE_MODULES * 2),
            ).coerceAtLeast(1)
        } else {
            (displaySize / inputWidth).coerceAtLeast(1)
        }

    val clampedMinModule =
        if (minModulePx > 0) {
            minModulePx.coerceAtMost((MAX_QR_RENDER_SIZE / (inputWidth + QUIET_ZONE_SIZE * 2)).coerceAtLeast(1))
        } else {
            0
        }

    val multiple: Int
    val canvasSize: Int
    if (clampedMinModule > baseMultiple) {
        multiple = clampedMinModule
        val targetPaddingRatio = (effectivePadding.toFloat() / displaySize.toFloat()).coerceIn(0f, 0.25f)
        val matrixSize = multiple * inputWidth
        val proportionalCanvas =
            if (targetPaddingRatio < 0.45f) {
                (matrixSize / (1f - targetPaddingRatio * 2f)).roundToInt()
            } else {
                matrixSize
            }
        val minQuietTotal = if (effectivePadding > 0) multiple * MIN_QR_QUIET_ZONE_MODULES * 2 else 0
        canvasSize = maxOf(proportionalCanvas, matrixSize + minQuietTotal, displaySize)
    } else {
        multiple = baseMultiple
        val matrixSize = multiple * inputWidth
        val minQuietTotal = if (effectivePadding > 0) multiple * MIN_QR_QUIET_ZONE_MODULES * 2 else 0
        canvasSize = maxOf(displaySize, matrixSize + minQuietTotal)
    }

    val matrixSize = multiple * inputWidth
    val offset = (canvasSize - matrixSize) / 2
    val scaleToCanvas = canvasSize.toFloat() / displaySize.toFloat()

    val bitmap = Bitmap.createBitmap(canvasSize, canvasSize, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val canvas = Canvas(bitmap)

    paint.color = Color.WHITE
    paint.style = Paint.Style.FILL
    val scaledCornerRadius = (cornerRadius * scaleToCanvas).coerceAtLeast(0f)
    if (scaledCornerRadius > 0f) {
        canvas.drawRoundRect(
            RectF(0f, 0f, canvasSize.toFloat(), canvasSize.toFloat()),
            scaledCornerRadius,
            scaledCornerRadius,
            paint,
        )
    } else {
        canvas.drawRect(0f, 0f, canvasSize.toFloat(), canvasSize.toFloat(), paint)
    }

    paint.color = foregroundColor
    val radii = FloatArray(8)
    val rect = GradientDrawable()
    rect.shape = GradientDrawable.RECTANGLE
    rect.cornerRadii = radii

    val maxCutoutPx =
        if (maxInnerPadding > 0) {
            minOf(matrixSize * MAX_QR_CUTOUT_RATIO, maxInnerPadding * scaleToCanvas)
        } else {
            matrixSize * MAX_QR_CUTOUT_RATIO
        }
    val cutoutDiameterPx =
        when {
            innerRatio > 0f -> (matrixSize * innerRatio).coerceAtMost(maxCutoutPx)
            innerPadding > 0 -> (innerPadding * scaleToCanvas).coerceAtMost(maxCutoutPx)
            else -> 0f
        }
    val cutoutSkipRadiusPx =
        if (cutoutDiameterPx > 0f) {
            cutoutDiameterPx / 2f + multiple * 0.25f
        } else {
            0f
        }

    for (a in 0..2) {
        val x: Int
        val y: Int
        when (a) {
            0 -> {
                x = offset
                y = offset
            }

            1 -> {
                x = offset + matrixSize - sideQuadSize * multiple
                y = offset
            }

            else -> {
                x = offset
                y = offset + matrixSize - sideQuadSize * multiple
            }
        }
        var r = sideQuadSize * multiple / 3.0f
        Arrays.fill(radii, r)
        rect.setColor(foregroundColor)
        rect.setBounds(x, y, x + sideQuadSize * multiple, y + sideQuadSize * multiple)
        rect.draw(canvas)
        canvas.drawRect(
            (x + multiple).toFloat(),
            (y + multiple).toFloat(),
            (x + (sideQuadSize - 1) * multiple).toFloat(),
            (y + (sideQuadSize - 1) * multiple).toFloat(),
            paint,
        )
        r = sideQuadSize * multiple / 4.0f
        Arrays.fill(radii, r)
        rect.setColor(Color.WHITE)
        rect.setBounds(x + multiple, y + multiple, x + (sideQuadSize - 1) * multiple, y + (sideQuadSize - 1) * multiple)
        rect.draw(canvas)
        r = (sideQuadSize - 2) * multiple / 4.0f
        Arrays.fill(radii, r)
        rect.setColor(foregroundColor)
        rect.setBounds(x + multiple * 2, y + multiple * 2, x + (sideQuadSize - 2) * multiple, y + (sideQuadSize - 2) * multiple)
        rect.draw(canvas)
    }

    val centerModuleX = inputWidth / 2f
    val centerModuleY = inputHeight / 2f
    var y = 0
    var outputY = offset
    while (y < inputHeight) {
        var x = 0
        var outputX = offset
        while (x < inputWidth) {
            if (hasQrModule(input, sideQuadSize, x, y, centerModuleX, centerModuleY, multiple, cutoutSkipRadiusPx)) {
                canvas.drawCircle(outputX + multiple / 2f, outputY + multiple / 2f, multiple / 2f, paint)
            }
            x++
            outputX += multiple
        }
        y++
        outputY += multiple
    }
    canvas.setBitmap(null)
    val returnedIconSize =
        if (cutoutDiameterPx > 0f) {
            val scaled = (cutoutDiameterPx / scaleToCanvas).roundToInt().coerceAtLeast(0)
            when {
                innerRatio > 0f && maxInnerPadding > 0 -> scaled.coerceAtMost(maxInnerPadding)
                innerRatio > 0f -> scaled
                else -> scaled.coerceAtMost(innerPadding)
            }
        } else {
            0
        }
    return Pair(bitmap, returnedIconSize)
}

private fun hasQrModule(
    input: ByteMatrix,
    sideQuadSize: Int,
    x: Int,
    y: Int,
    centerModuleX: Float,
    centerModuleY: Float,
    multiple: Int,
    cutoutSkipRadiusPx: Float,
): Boolean {
    if ((x < sideQuadSize || x >= input.width - sideQuadSize) && y < sideQuadSize) {
        return false
    }
    if (x < sideQuadSize && y >= input.height - sideQuadSize) {
        return false
    }
    if (cutoutSkipRadiusPx > 0f) {
        val dx = (x + 0.5f - centerModuleX) * multiple
        val dy = (y + 0.5f - centerModuleY) * multiple
        if (hypot(dx.toDouble(), dy.toDouble()) < cutoutSkipRadiusPx) {
            return false
        }
    }
    return x >= 0 && y >= 0 && x < input.width && y < input.height && input[x, y].toInt() == 1
}

fun String.getEpochNano(): Long {
    val inst = Instant.parse(this)
    var time = inst.epochSecond
    time *= 1000000000L
    time += inst.nano
    return time
}

@Throws(IOException::class)
fun String.gzip(): ByteString {
    val result = Buffer()
    val sink = GzipSink(result).buffer()
    sink.use {
        sink.write(toByteArray())
    }
    return result.readByteString()
}

@Throws(GzipException::class)
fun ByteString.ungzip(): String {
    val buffer = Buffer().write(this)
    val gzip = GzipSource(buffer as Source)
    return gzip.buffer().readUtf8()
}

inline fun String.md5(): String {
    val md = MessageDigest.getInstance("MD5")
    val digested = md.digest(toByteArray())
    return digested.joinToString("") {
        String.format("%02x", it)
    }
}

inline fun String.sha256(): ByteArray = toByteArray().sha256()

inline fun ByteArray.sha256(): ByteArray {
    val md = MessageDigest.getInstance("SHA256")
    return md.digest(this)
}

inline fun String.hmacSha256(key: ByteArray) = toByteArray().hmacSha256(key)

inline fun ByteArray.hmacSha256(key: ByteArray): ByteArray {
    val alg = "HmacSHA256"
    val mac = Mac.getInstance(alg)
    mac.init(SecretKeySpec(key, alg))
    return mac.doFinal(this)
}

inline fun String.isWebUrl(): Boolean {
    return startsWith("http://", true) || startsWith("https://", true)
}

fun String.toOpenInBrowserUrlOrNull(): String? {
    val url = trim()
    if (url.isBlank() || url.equals("undefined", true) || url.equals("null", true)) {
        return null
    }
    val uri = Uri.parse(url)
    return url.takeIf {
        (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) &&
            !uri.host.isNullOrBlank()
    }
}

inline fun String.isAppUrl(): Boolean {
    val pattern = Regex("^.+:/.+$|^.+://.+$")
    return pattern.matches(this)
}

inline fun <reified T> Gson.fromJson(json: JsonElement) =
    try {
        this.fromJson<T>(json, object : TypeToken<T>() {}.type)!!
    } catch (_: JsonSyntaxException) {
        null
    }

private val HEX_CHARS = "0123456789abcdef"

fun ByteArray.toHex(): String {
    val hex = HEX_CHARS.toCharArray()
    val result = StringBuffer()

    forEach {
        val octet = it.toInt()
        val firstIndex = (octet and 0xF0).ushr(4)
        val secondIndex = octet and 0x0F
        result.append(hex[firstIndex])
        result.append(hex[secondIndex])
    }

    return result.toString()
}

fun String.toHex() = toByteArray().toHex()

fun String.hexStringToByteArray(): ByteArray {
    val result = ByteArray(length / 2)
    for (i in 0 until length step 2) {
        val firstIndex = HEX_CHARS.indexOf(this[i])
        val secondIndex = HEX_CHARS.indexOf(this[i + 1])

        val octet = firstIndex.shl(4).or(secondIndex)
        result[i.shr(1)] = octet.toByte()
    }
    return result
}

inline fun Long.toBeByteArray(): ByteArray {
    val buffer = Buffer()
    buffer.writeLong(this)
    return buffer.readByteArray()
}

inline fun Long.toLeByteArray(): ByteArray {
    var num = this
    val result = ByteArray(8)
    for (i in (0..7)) {
        result[i] = (num and 0xffL).toByte()
        num = num shr 8
    }
    return result
}

fun toLeByteArray(v: UInt): ByteArray {
    val b = ByteArray(2)
    b[0] = v.toByte()
    b[1] = (v shr 8).toByte()
    return b
}

fun leByteArrayToInt(bytes: ByteArray): UInt {
    return bytes[0].toUInt() + (bytes[1].toUInt() shl 8)
}

fun UUID.toByteArray(): ByteArray {
    val bb = ByteBuffer.wrap(ByteArray(16))
    bb.putLong(this.mostSignificantBits)
    bb.putLong(this.leastSignificantBits)
    return bb.array()
}

fun String.formatPublicKey( limit: Int = 50, prefixLen: Int = 8, suffixLen: Int = 6): String {
    if (this.length <= limit) return this
    val prefix = substring(0, prefixLen.coerceAtMost(length))
    val suffix = substring(length - suffixLen.coerceAtLeast(0), length)
    return "$prefix...$suffix"
}

fun String.formatTransactionHash(): String =
    formatPublicKey(limit = 14, prefixLen = 8, suffixLen = 6)

fun String.isTransactionHashLike(): Boolean {
    val normalized = removePrefix("0x").removePrefix("0X")
    val isHex = normalized.length >= 40 && normalized.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    val isBase58 = length >= 32 && all { it in "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz" }
    return isHex || isBase58
}

fun String.formatTransactionHashIfNeeded(): String =
    if (isTransactionHashLike()) formatTransactionHash() else formatPublicKey()

fun String.numberFormat(): String {
    if (this.isEmpty()) return this

    return try {
        val big = BigDecimal(this)
        DecimalFormat(big.toPlainString().getPattern(32)).format(big)
    } catch (e: NumberFormatException) {
        this
    } catch (e: IllegalArgumentException) {
        this
    }
}

fun String.numberFormat8(): String {
    if (this.isEmpty()) return this

    return try {
        val big = BigDecimal(this)
        DecimalFormat(",###.########").format(big)
    } catch (e: NumberFormatException) {
        this
    } catch (e: IllegalArgumentException) {
        this
    }
}

fun String.numberFormat2(): String = numberFormat(2)

fun String.numberFormat(maxDecimals: Int): String {
    if (this.isEmpty()) return this

    return try {
        val big = BigDecimal(this)
        DecimalFormat(",###.${"#".repeat(maxDecimals)}").format(big)
    } catch (e: NumberFormatException) {
        this
    } catch (e: IllegalArgumentException) {
        this
    }
}

fun String.priceFormat2(): String {
    return try {
        val big = BigDecimal(this)
        DecimalFormat(",##0.00").format(big)
    } catch (e: NumberFormatException) {
        this
    } catch (e: IllegalArgumentException) {
        this
    }
}

fun BigDecimal.priceFormat(): String {
    return if (this.compareTo(BigDecimal.ONE) == 1 || this.compareTo(BigDecimal.ONE) == 0) {
        priceFormat2()
    } else {
        numberFormat8()
    }
}

fun BigDecimal.marketPriceFormat(): String {
    return if (this.compareTo(BigDecimal.ONE) == 1 || this.compareTo(BigDecimal.ONE) == 0) {
        priceFormat2()
    } else {
        numberFormat12()
    }
}

fun BigDecimal.numberFormat8(): String {
    return try {
        DecimalFormat(",###.########").format(this)
    } catch (e: NumberFormatException) {
        this.toPlainString()
    } catch (e: IllegalArgumentException) {
        this.toPlainString()
    }
}

fun BigDecimal.numberFormat12(): String {
    return try {
        DecimalFormat(",###.############").format(this)
    } catch (e: NumberFormatException) {
        this.toPlainString()
    } catch (e: IllegalArgumentException) {
        this.toPlainString()
    }
}

fun String.numberFormat12(): String {
    return runCatching { BigDecimal(this).numberFormat12() }.getOrNull() ?: this
}

fun BigDecimal.priceFormat2(): String {
    return try {
        DecimalFormat(",##0.00").format(this)
    } catch (e: NumberFormatException) {
        this.toPlainString()
    } catch (e: IllegalArgumentException) {
        this.toPlainString()
    }
}

fun String.stripAmountZero(): String {
    return BigDecimal(this).stripTrailingZeros().toPlainString()
}

fun BigDecimal.numberFormatCompact(): String {
    val formatter = CompactDecimalFormat.getInstance(
        Locale.US,
        CompactDecimalFormat.CompactStyle.SHORT
    ).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    return formatter.format(this)
}

fun BigDecimal.numberFormat2(): String {
    return try {
        DecimalFormat(",###.##").format(this)
    } catch (e: NumberFormatException) {
        this.toPlainString()
    } catch (e: IllegalArgumentException) {
        this.toPlainString()
    }
}

fun String.getPattern(count: Int = 8): String {
    if (this.isEmpty()) return ""

    val index = this.indexOf('.')
    if (index == -1) return ",###"
    if (index >= count) return ",###"

    val bit =
        if (index == 1 && this[0] == '0') {
            count + 1
        } else if (index == 2 && this[0] == '-' && this[1] == '0') {
            count + 2
        } else {
            count
        }

    val sb = StringBuilder(",###.")
    for (i in 0 until (bit - index)) {
        sb.append('#')
    }
    return sb.toString()
}

fun Long.formatMillis(): String {
    val formatBuilder = StringBuilder()
    val formatter = Formatter(formatBuilder, Locale.getDefault())
    Util.getStringForTime(formatBuilder, formatter, this)
    return formatBuilder.toString()
}

fun Editable.maxDecimal(bit: Int = 8) {
    val index = this.indexOf('.')
    if (index > -1) {
        val max =
            if (index == 1 && this[0] == '0') {
                bit
            } else if (index == 2 && this[0] == '-' && this[1] == '0') {
                bit + 1
            } else {
                bit - 1
            }
        if (this.length - 1 - index > max) {
            this.delete(this.length - 1, this.length)
        }
    }
}

fun String.checkNumber(): Boolean {
    return try {
        BigDecimal(this)
        true
    } catch (e: NumberFormatException) {
        false
    }
}

val idAvatarCodeMap = ConcurrentHashMap<String, Int>()
val idNameCodeMap = ConcurrentHashMap<String, Int>()

sealed class CodeType(val count: Int) {
    class Name(count: Int) : CodeType(count)

    class Avatar(count: Int) : CodeType(count)
}

fun String.getColorCode(codeType: CodeType): Int {
    val cacheMap =
        when (codeType) {
            is CodeType.Name -> idNameCodeMap
            is CodeType.Avatar -> idAvatarCodeMap
        }
    var code =
        try {
            cacheMap[this]
        } catch (e: NullPointerException) {
            null
        }
    if (code != null) return code

    val hashcode =
        try {
            UUID.fromString(this).hashCode()
        } catch (e: IllegalArgumentException) {
            hashCode()
        } catch (e: NullPointerException) {
            0
        }
    code = abs(hashcode).rem(codeType.count)
    try {
        cacheMap[this] = code
    } catch (ignored: NullPointerException) {
    }
    return code
}

inline fun <reified T : Serializable> String.deserialize(): T? {
    if (isNullOrEmpty()) return null

    try {
        ObjectInputStream(ByteArrayInputStream(this.toByteArray(charset("ISO-8859-1")))).use {
            return it.readObject() as T
        }
    } catch (e: Exception) {
        throw IOException("Deserialization error: ${e.message}, $e")
    }
}

inline fun <T : Serializable> T.serialize(): String? {
    try {
        val baos = ByteArrayOutputStream()
        ObjectOutputStream(baos).use {
            it.writeObject(this)
        }
        return baos.toString("ISO-8859-1")
    } catch (e: Exception) {
        throw IOException("Serialization error: ${e.message}, $e")
    }
}

private val escapeSqlChars = charArrayOf('\\', '%', '_', '[', ']')

fun String.escapeSql(): String {
    var result = this
    escapeSqlChars.forEach { c ->
        result = result.replace(c.toString(), "\\$c")
    }
    return result
}

fun String.getBotNumber(): String? {
    if (this.startsWith("@7000")) {
        val pattern = Pattern.compile("^@7000\\d* ")
        val matcher = pattern.matcher(this)
        if (matcher.find()) {
            return matcher.group().substring(1, matcher.end() - 1)
        }
    }
    return null
}

inline fun String?.getDeviceId(): Int {
    return if (this == null || this.isEmpty()) {
        1
    } else {
        UUID.fromString(this).hashCode()
    }
}

fun String.filterNonAscii() = replace("[^\\p{ASCII}]".toRegex(), "")

fun String.postOptimize(): String {
    return split("\n").take(20).joinToString("\n").postLengthOptimize()
}

fun String.postLengthOptimize(): String {
    return if (length > 1024) {
        substring(0, 1024)
    } else {
        this
    }
}

fun String.maxLimit(maxSize: Int = 64 * 1024): String {
    if (length < 32 * 1024) return this
    val bytes = toByteArray()
    return String(bytes.take(maxSize).toByteArray())
}

fun String?.joinWhiteSpace(): String {
    if (this == null) return ""

    return joinWithCharacter(' ')
}

fun String.replaceQuotationMark(): String {
    return this.replace("\"", "")
}

fun String.joinStar() = joinWithCharacter('*')

fun String.joinWithCharacter(char: Char): String {
    val result = StringBuilder()
    this.trim().forEachIndexed { i, c ->
        val lookAhead =
            try {
                this[i + 1]
            } catch (ignored: IndexOutOfBoundsException) {
                char
            }
        val isSameType =
            if (c.isAlphabet() && lookAhead.isAlphabet()) {
                true
            } else {
                c.isDigit() && lookAhead.isDigit()
            }

        val needWhiteSpace = !isSameType && !c.isWhitespace()
        result.append(c)
        if (needWhiteSpace) {
            result.append(char)
        }
    }
    return result.toString().trim()
}

private fun Char.isAlphabet() = this in 'a'..'z' || this in 'A'..'Z'

fun String.appendQueryParamsFromOtherUri(
    otherUri: Uri,
    exclusiveKey: String = "action",
): String =
    this.toUri().appendQueryParamsFromOtherUri(otherUri, exclusiveKey)

fun Uri.appendQueryParamsFromOtherUri(
    otherUri: Uri,
    exclusiveKey: String = "action",
): String {
    val builder = this.buildUpon()
    otherUri.queryParameterNames
        .filter { it != exclusiveKey }
        .forEach { key ->
            val value = otherUri.getQueryParameter(key)
            builder.appendQueryParameter(key, value)
        }
    return builder.build().toString()
}

fun String.isLocalScheme() =
    this == ContentResolver.SCHEME_CONTENT ||
        this == ContentResolver.SCHEME_FILE ||
        this == ContentResolver.SCHEME_ANDROID_RESOURCE

fun String?.toUri(): Uri = this?.let { Uri.parse(it) } ?: Uri.EMPTY

fun String?.containsCaseInsensitive(other: String?) =
    if (this != null && other != null) {
        lowercase(Locale.getDefault()).contains(other.lowercase(Locale.getDefault()))
    } else {
        this == other
    }

fun String?.equalsIgnoreCase(other: String?): Boolean = this?.equals(other, true) == true

fun String?.equalsIgnoreCase(other: CharSequence?): Boolean = equalsIgnoreCase(other.toString())

fun String?.containsIgnoreCase(other: CharSequence?): Boolean = this?.contains(other.toString(), true) == true

fun String?.startsWithIgnoreCase(other: CharSequence?): Boolean = this?.startsWith(other.toString(), true) == true

inline fun SpannableStringBuilder.backgroundColor(color: Int): BackgroundColorSpan =
    BackgroundColorSpan(color)

fun String.matchResourcePattern(resourcePatterns: Collection<String>?): Boolean {
    val url: Uri = try {
        this.toUri()
    } catch (ignored: Exception) {
        Uri.EMPTY
    }
    if (url == Uri.EMPTY) return false
    val urlScheme: String = url.scheme?.lowercase(Locale.getDefault()) ?: return false
    val urlHost: String = url.host?.lowercase(Locale.getDefault()) ?: return false
    val urlPath: String = url.path ?: ""
    return resourcePatterns?.any { pattern: String ->
        val rule: Uri = try {
            pattern.toUri()
        } catch (ignored: Exception) {
            Uri.EMPTY
        }
        if (rule == Uri.EMPTY) return@any false
        val ruleScheme: String = rule.scheme?.lowercase(Locale.getDefault()) ?: return@any false
        val ruleHost: String = rule.host?.lowercase(Locale.getDefault()) ?: return@any false
        val rulePath: String = rule.path ?: ""
        val isSchemeMatches: Boolean = ruleScheme == urlScheme
        val isHostMatches: Boolean = ruleHost == urlHost
        val isPathMatches: Boolean = urlPath.startsWith(rulePath)
        isSchemeMatches && isHostMatches && isPathMatches
    } == true
}

// Copy from hidden API android.os.FileUtils.buildValidExtFilename
fun String.toValidFileName(): String {
    if (TextUtils.isEmpty(this) || "." == this || ".." == this) {
        return "(invalid)"
    }
    val res = java.lang.StringBuilder(this.length)
    for (element in this) {
        if (element.isValidFatFilenameChar()) {
            res.append(element)
        } else {
            res.append('_')
        }
    }
    trimFilename(res)
    return res.toString()
}

private fun Char.isValidFatFilenameChar(): Boolean {
    return if (code in 0x00..0x1f) {
        false
    } else {
        when (this) {
            '"', '*', '/', ':', '<', '>', '?', '\\', '|', 0x7F.toChar() -> false
            else -> true
        }
    }
}

private fun trimFilename(res: java.lang.StringBuilder) {
    var mb = 255
    var raw = res.toString().toByteArray(StandardCharsets.UTF_8)
    if (raw.size > mb) {
        mb -= 3
        while (raw.size > mb) {
            res.deleteCharAt(res.length / 2)
            raw = res.toString().toByteArray(StandardCharsets.UTF_8)
        }
        res.insert(res.length / 2, "...")
    }
}

fun ByteArray.hexString(): String {
    return joinToString("") { byte -> "%02x".format(byte) }
}

fun ByteArray.isByteArrayValidUtf8(): Boolean {
    return try {
        val decodedString = toString(Charsets.UTF_8)
        val reEncodeBytes = decodedString.toByteArray(Charsets.UTF_8)
        reEncodeBytes.contentEquals(this)
    } catch (e: Exception) {
        false
    }
}

fun String.isValidHex(): Boolean {
    return matches("[0-9a-fA-F]+".toRegex())
}

fun BigDecimal.currencyFormat(): String {
    return if (this == BigDecimal.ZERO) {
        "$0"
    } else if (this < BigDecimal("0.01")) {
        "< $0.01"
    } else {
        "≈ $${this.setScale(2, RoundingMode.HALF_UP)}"
    }
}

fun String?.isValidMao(): Boolean {
    if (this.isNullOrBlank()) return false
    val text = this.trimEnd('.').lowercase()
    if (text.all { it.isDigit() }) return false
    val regex = Regex("^[^\\sA-Z]{1,128}$")
    return regex.matches(text)
}

fun String.isMao(): Boolean {
    val regex = Regex("^[^\\sA-Z]{1,128}\\.mao$")
    return regex.matches(this)
}

fun String.isValidBase58(): Boolean = runCatching {
    Base58.decode(this)
}.getOrNull() != null
