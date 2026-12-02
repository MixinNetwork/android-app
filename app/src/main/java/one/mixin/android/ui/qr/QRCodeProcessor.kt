package one.mixin.android.ui.qr

import android.graphics.Bitmap
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.extension.closeSilently
import one.mixin.android.extension.decodeQR

class QRCodeProcessor {
    private val scanner: BarcodeScanner =
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(FORMAT_QR_CODE)
                .build(),
        )

    fun detect(
        coroutineScope: CoroutineScope,
        bitmap: Bitmap,
        onSuccess: (String) -> Unit,
        onFailure: (Exception?) -> Unit,
        onComplete: (() -> Unit)? = null,
    ) = coroutineScope.launch {
        try {
            var url: String? = null
            var mlKitException: Exception? = null
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            scanner.process(inputImage)
                .addOnSuccessListener { barcodes ->
                    url = pickPrimaryBarcodeValue(barcodes)
                    url?.let { onSuccess(it) }
                }
                .addOnFailureListener {
                    mlKitException = it
                }
                .addOnCompleteListener {
                    if (url == null) {
                        decodeWithZxing(coroutineScope, bitmap, onSuccess, onFailure, onComplete, mlKitException)
                    } else {
                        onComplete?.invoke()
                    }
                }
        } catch (e: Exception) {
            decodeWithZxing(coroutineScope, bitmap, onSuccess, onFailure, onComplete, e)
        }
    }

    private fun decodeWithZxing(
        coroutineScope: CoroutineScope,
        bitmap: Bitmap,
        onSuccess: (String) -> Unit,
        onFailure: (Exception?) -> Unit,
        onComplete: (() -> Unit)? = null,
        fallbackException: Exception? = null,
    ) = coroutineScope.launch {
        val url =
            withContext(Dispatchers.IO) {
                bitmap.decodeQR()
            }
        onComplete?.invoke()
        if (url != null) {
            onSuccess(url)
        } else {
            onFailure(fallbackException)
        }
    }

    fun close() {
        scanner.closeSilently()
    }
}

internal fun pickPrimaryBarcodeValue(barcodes: List<Barcode>): String? {
    if (barcodes.isEmpty()) return null
    val candidates = barcodes.filter { !it.rawValue.isNullOrBlank() }
    if (candidates.isEmpty()) return null
    if (candidates.size == 1) return candidates[0].rawValue
    return candidates.maxByOrNull { barcode ->
        val box = barcode.boundingBox
        if (box != null) box.width().toLong() * box.height().toLong() else 0L
    }?.rawValue
}
