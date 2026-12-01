package one.mixin.android.extension

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QrCodeScanRoundTripTest {
    private val myQrUrl = "https://mixin.one/codes/6f7a8b9c-1234-4567-89ab-cdef01234567"
    private val receivePayUrl = "https://mixin.one/pay/6f7a8b9c-1234-4567-89ab-cdef01234567"
    private val receivePayWithAmountUrl =
        "https://mixin.one/pay/6f7a8b9c-1234-4567-89ab-cdef01234567?asset=c6d0c728-2624-429b-8e0d-d9d19b6592fa&amount=1.25"
    private val inviteUrl = "https://mixin.one/codes/11223344-5566-7788-99aa-bbccddeeff00"
    private val evmAddress = "0x8863D37FACfc0EF866893609aaF2d871bf94Ce19"
    private val solAddress = "5pH6im2QHBHRFhTaGjZmPkfaCLTZUntWxZ584T5WXhmq"
    private val shortMemo = "102938"
    private val erc20DepositUri =
        "ethereum:0xdAC17F958D2ee523a2206206994597C13D831ec7@1/transfer?address=0x8863D37FACfc0EF866893609aaF2d871bf94Ce19&amount=100&uint256=100000000"
    private val solanaDepositUri =
        "solana:5pH6im2QHBHRFhTaGjZmPkfaCLTZUntWxZ584T5WXhmq?amount=2.5&spl-token=EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v&token=EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    private val lightningInvoice =
        "lnbc1500n1pj9nr2tpp5x7v2h8q9r3m4n5p6q7r8s9t0u1v2w3x4y5z6a7b8c9d0e1f2g3h4i5j6k7l8m9n0p1q2r3s4t5u6v7w8x9y0z1a2b3c4d5e6f7g8h9i0j1k2l3m4n5p6q7r8s9t0u1v2w3x4y5z6a7b8c9d0e1f2g3h4i5j6k7l8m9n0qsp5abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmnopqrstuvwxyz"
    private val referralDefaultUrl = "https://mixin.one/mm"
    private val referralCodeUrl = "https://mixin.one/referrals/MIXIN2026ABC"
    private val inscriptionUrl =
        "https://mixin.space/collectibles/a3b4c5d6e7f8091a2b3c4d5e6f708192a3b4c5d6e7f8091a2b3c4d5e6f708192"
    private val mnemonicPhrase =
        "abandon ability able about above absent absorb abstract absurd abuse access accident account accuse achieve acid acoustic acquire across act action actor actress actual"
    private val transferPayload =
        "mixin://device-transfer?data=eyJ2ZXJzaW9uIjoxLCJpcCI6IjE5Mi4xNjguMS4xMDgiLCJwb3J0IjoxMjM0NSwia2V5IjoiQUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVowMTIzNDU2Nzg5IiwidG9rZW4iOiI2ZjdhOGI5Yy0xMjM0LTQ1NjctODlhYi1jZGVmMDEyMzQ1NjcifQ=="

    @Test
    fun allSingleQrPagesDecodeReliablyAcrossDensitiesAndThemes() {
        val failures = mutableListOf<String>()
        val densities = listOf(2f, 3f)
        val backgrounds = listOf(Color.WHITE, Color.parseColor("#23272B"))

        for (density in densities) {
            fun px(dp: Int) = (dp * density).roundToInt()

            for (bg in backgrounds) {
                // 1. QrBottomSheetDialogFragment - My QR (blue)
                checkCardDecodes(
                    failures = failures,
                    label = "MyQR d=$density bg=$bg",
                    content = myQrUrl,
                    cardWidth = px(360),
                    cardHeight = px(440),
                    qrDisplaySize = px(232),
                    qrBitmapAndIcon = myQrUrl.generateQRCode(
                        qrSize = px(232),
                        padding = px(16),
                        foregroundColor = Color.parseColor("#0A6DE1"),
                        cornerRadius = px(12).toFloat(),
                        innerRatio = 0.24f,
                        maxInnerPadding = px(72),
                    ),
                    forcedIconSizePx = null,
                    backgroundColor = bg,
                )

                // 2. QrBottomSheetDialogFragment - Receive QR
                checkCardDecodes(
                    failures = failures,
                    label = "ReceiveQrBottom d=$density bg=$bg",
                    content = receivePayUrl,
                    cardWidth = px(360),
                    cardHeight = px(440),
                    qrDisplaySize = px(232),
                    qrBitmapAndIcon = receivePayUrl.generateQRCode(
                        qrSize = px(232),
                        padding = px(16),
                        cornerRadius = px(12).toFloat(),
                        innerRatio = 0.24f,
                        maxInnerPadding = px(72),
                    ),
                    forcedIconSizePx = null,
                    backgroundColor = bg,
                )

                // 3. QrBottomSheetDialogFragment - Mnemonic QR
                checkCardDecodes(
                    failures = failures,
                    label = "MnemonicQR d=$density bg=$bg",
                    content = mnemonicPhrase,
                    cardWidth = px(360),
                    cardHeight = px(440),
                    qrDisplaySize = px(232),
                    qrBitmapAndIcon = mnemonicPhrase.generateQRCode(
                        qrSize = px(232),
                        padding = px(16),
                        cornerRadius = px(12).toFloat(),
                        innerRatio = 0.24f,
                        maxInnerPadding = px(72),
                    ),
                    forcedIconSizePx = null,
                    backgroundColor = bg,
                )

                // 4. ReceiveQrActivity
                checkCardDecodes(
                    failures = failures,
                    label = "ReceiveQrActivity d=$density bg=$bg",
                    content = receivePayUrl,
                    cardWidth = px(320),
                    cardHeight = px(460),
                    qrDisplaySize = px(200),
                    qrBitmapAndIcon = receivePayUrl.generateQRCode(
                        qrSize = px(200),
                        padding = px(16),
                        cornerRadius = px(12).toFloat(),
                        innerRatio = 0.24f,
                        maxInnerPadding = px(72),
                    ),
                    forcedIconSizePx = null,
                    backgroundColor = bg,
                )

                // 5. InviteQrBottomFragment
                val inviteQr = inviteUrl.generateQRCode(
                    qrSize = px(232),
                    padding = px(16),
                    cornerRadius = px(12).toFloat(),
                    innerRatio = 0.24f,
                    maxInnerPadding = px(72),
                )
                assertTrue(inviteQr.second > 0, "InviteQr icon size must be positive")
                checkCardDecodes(
                    failures = failures,
                    label = "InviteQr d=$density bg=$bg",
                    content = inviteUrl,
                    cardWidth = px(296),
                    cardHeight = px(360),
                    qrDisplaySize = px(232),
                    qrBitmapAndIcon = inviteQr,
                    forcedIconSizePx = null,
                    backgroundColor = bg,
                )

                // 6. DepositQrBottomFragment (address, short memo, lightning)
                for (depositContent in listOf(evmAddress, solAddress, shortMemo, lightningInvoice.uppercase())) {
                    val depositQr = depositContent.generateQRCode(
                        qrSize = px(232),
                        padding = px(16),
                        cornerRadius = px(12).toFloat(),
                        innerRatio = 0.24f,
                        maxInnerPadding = px(72),
                    )
                    assertTrue(depositQr.second > 0, "DepositQr icon size must be positive")
                    checkCardDecodes(
                        failures = failures,
                        label = "DepositQr(${depositContent.take(12)}) d=$density bg=$bg",
                        content = depositContent,
                        cardWidth = px(296),
                        cardHeight = px(360),
                        qrDisplaySize = px(232),
                        qrBitmapAndIcon = depositQr,
                        forcedIconSizePx = null,
                        backgroundColor = bg,
                    )
                }

                // 7. ContentQRView (200dp + 45dp fixed icon)
                for (depositContent in listOf(evmAddress, solAddress, shortMemo, lightningInvoice.uppercase())) {
                    checkCardDecodes(
                        failures = failures,
                        label = "ContentQRView(${depositContent.take(12)}) d=$density bg=$bg",
                        content = depositContent,
                        cardWidth = px(360),
                        cardHeight = px(320),
                        qrDisplaySize = px(200),
                        qrBitmapAndIcon = depositContent.generateQRCode(
                            qrSize = px(200),
                            padding = px(10),
                            innerPadding = px(45),
                            cornerRadius = px(8).toFloat(),
                            minModulePx = 8,
                        ),
                        forcedIconSizePx = px(45),
                        backgroundColor = bg,
                    )
                }

                // 8. InputAmountScreen (200dp + 44dp fixed icon)
                for (uri in listOf(receivePayWithAmountUrl, erc20DepositUri, solanaDepositUri, lightningInvoice.uppercase())) {
                    checkCardDecodes(
                        failures = failures,
                        label = "InputAmount(${uri.take(12)}) d=$density bg=$bg",
                        content = uri,
                        cardWidth = px(360),
                        cardHeight = px(460),
                        qrDisplaySize = px(200),
                        qrBitmapAndIcon = uri.generateQRCode(
                            qrSize = px(200),
                            padding = px(8),
                            innerPadding = px(44),
                            outputSize = px(200),
                            cornerRadius = px(6).toFloat(),
                            minModulePx = 8,
                        ),
                        forcedIconSizePx = px(44),
                        backgroundColor = bg,
                    )
                }

                // 9. TransferActivity (240dp + 25dp opaque center inside 70dp foreground)
                checkCardDecodes(
                    failures = failures,
                    label = "TransferActivity d=$density bg=$bg",
                    content = transferPayload,
                    cardWidth = px(360),
                    cardHeight = px(420),
                    qrDisplaySize = px(240),
                    qrBitmapAndIcon = transferPayload.generateQRCode(
                        qrSize = px(240),
                        padding = px(16),
                        innerPadding = px(32),
                        cornerRadius = px(8).toFloat(),
                        minModulePx = 8,
                    ),
                    forcedIconSizePx = px(28),
                    backgroundColor = bg,
                )
            }
        }
        assertTrue(failures.isEmpty(), "Failures (${failures.size}):\n${failures.joinToString("\n")}")
    }

    @Test
    fun sharePostersAndDualQrCardsDecodeReliablyIncludingJpegCompression() {
        val failures = mutableListOf<String>()
        val densities = listOf(2f, 3f)
        for (density in densities) {
            fun px(dp: Int) = (dp * density).roundToInt()

            // 10 & 11. MarketShareBottomFragment & PerpsPositionShareBottomFragment (335dp poster scaled to 1024x1024, 72dp QR + 16dp logo)
            for (url in listOf(referralDefaultUrl, referralCodeUrl)) {
                val qr = url.generateQRCode(
                    qrSize = px(72),
                    padding = px(5),
                    innerPadding = px(16),
                    outputSize = px(72),
                    cornerRadius = px(6).toFloat(),
                    minModulePx = 10,
                ).first
                val poster = renderPosterWithCornerQr(
                    posterSize = 1024,
                    qrBitmap = qr,
                    qrRectSize = (72f / 335f * 1024f).roundToInt(),
                    iconSize = (16f / 335f * 1024f).roundToInt(),
                    marginEnd = (20f / 335f * 1024f).roundToInt(),
                    marginBottom = (12f / 335f * 1024f).roundToInt(),
                    bgColor = Color.parseColor("#1D3B2A"),
                )
                val raw = poster.decodeQR()
                if (raw != url) failures.add("Poster raw failed for $url d=$density got=$raw")
                val jpg = compressJpeg(poster, 80).decodeQR()
                if (jpg != url) failures.add("Poster JPEG80 failed for $url d=$density got=$jpg")
            }

            // 12. InscriptionActivity ShareCard (110dp QR + 24dp hexagon icon on 320dp wide white card)
            val inscriptionQr = inscriptionUrl.generateQRCode(
                qrSize = px(110),
                padding = px(5),
                innerPadding = px(24),
                minModulePx = 8,
            ).first
            val inscriptionCard = renderPosterWithCornerQr(
                posterSize = px(320),
                qrBitmap = inscriptionQr,
                qrRectSize = px(110),
                iconSize = px(24),
                marginEnd = px(20),
                marginBottom = px(76),
                bgColor = Color.WHITE,
            )
            val rawIns = inscriptionCard.decodeQR()
            if (rawIns != inscriptionUrl) failures.add("Inscription raw failed d=$density got=$rawIns")
            val jpgIns = compressJpeg(inscriptionCard, 80).decodeQR()
            if (jpgIns != inscriptionUrl) failures.add("Inscription JPEG80 failed d=$density got=$jpgIns")

            // 13. DepositShareActivity dual-QR share card (196dp main QR + 45dp icon, plus 78dp footer QR + 16dp icon)
            for (bg in listOf(Color.WHITE, Color.parseColor("#23272B"))) {
                for (mainContent in listOf(receivePayUrl, receivePayWithAmountUrl, evmAddress, erc20DepositUri, lightningInvoice.uppercase())) {
                    val mainQr = mainContent.generateQRCode(
                        qrSize = px(196),
                        padding = px(8),
                        innerPadding = px(45),
                        cornerRadius = px(8).toFloat(),
                        minModulePx = 8,
                    ).first
                    val footerQr = referralDefaultUrl.generateQRCode(
                        qrSize = px(78),
                        padding = px(6),
                        innerPadding = px(16),
                        outputSize = px(78),
                        cornerRadius = px(6).toFloat(),
                        minModulePx = 10,
                    ).first
                    val card = renderDepositShareCard(
                        cardWidth = px(280),
                        cardHeight = px(500),
                        bgColor = bg,
                        mainQr = mainQr,
                        mainQrSize = px(196),
                        mainIconSize = px(45),
                        footerQr = footerQr,
                        footerQrSize = px(78),
                        footerIconSize = px(16),
                        footerMarginEnd = px(20),
                        footerMarginBottom = px(8),
                    )
                    val rawMain = card.decodeQR()
                    if (rawMain != mainContent) failures.add("DepositShare dual-QR raw failed for ${mainContent.take(20)} d=$density bg=$bg got=$rawMain")
                    val jpgMain = compressJpeg(card, 80).decodeQR()
                    if (jpgMain != mainContent) failures.add("DepositShare dual-QR JPEG80 failed for ${mainContent.take(20)} d=$density bg=$bg got=$jpgMain")
                    val footerCrop = renderPosterWithCornerQr(
                        posterSize = px(120),
                        qrBitmap = footerQr,
                        qrRectSize = px(78),
                        iconSize = px(16),
                        marginEnd = px(21),
                        marginBottom = px(21),
                        bgColor = Color.parseColor("#2C5BE3"),
                    )
                    val rawFooter = footerCrop.decodeQR()
                    if (rawFooter != referralDefaultUrl) failures.add("DepositShare footer failed d=$density got=$rawFooter")
                }
            }
        }
        assertTrue(failures.isEmpty(), "Failures (${failures.size}):\n${failures.joinToString("\n")}")
    }

    private fun checkCardDecodes(
        failures: MutableList<String>,
        label: String,
        content: String,
        cardWidth: Int,
        cardHeight: Int,
        qrDisplaySize: Int,
        qrBitmapAndIcon: Pair<Bitmap, Int>,
        forcedIconSizePx: Int?,
        backgroundColor: Int,
    ) {
        val (qrBitmap, suggestedIconSize) = qrBitmapAndIcon
        val iconSize = forcedIconSizePx ?: suggestedIconSize
        val card = Bitmap.createBitmap(cardWidth, cardHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(card)
        canvas.drawColor(backgroundColor)

        val left = (cardWidth - qrDisplaySize) / 2
        val top = (cardHeight - qrDisplaySize) / 2
        val dst = Rect(left, top, left + qrDisplaySize, top + qrDisplaySize)
        canvas.drawBitmap(qrBitmap, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))

        if (iconSize > 0) {
            drawSimulatedCenterIcon(canvas, left + qrDisplaySize / 2f, top + qrDisplaySize / 2f, iconSize.toFloat())
        }

        val raw = card.decodeQR()
        if (raw != content) failures.add("$label raw failed got=$raw")
        val jpg = compressJpeg(card, 80).decodeQR()
        if (jpg != content) failures.add("$label JPEG80 failed got=$jpg")
    }

    private fun renderPosterWithCornerQr(
        posterSize: Int,
        qrBitmap: Bitmap,
        qrRectSize: Int,
        iconSize: Int,
        marginEnd: Int,
        marginBottom: Int,
        bgColor: Int,
    ): Bitmap {
        val poster = Bitmap.createBitmap(posterSize, posterSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(poster)
        canvas.drawColor(bgColor)

        // Draw footer dark band to simulate real share cards
        val footerPaint = Paint().apply { color = Color.parseColor("#2855E8") }
        if (bgColor != Color.WHITE) {
            canvas.drawRect(0f, (posterSize - qrRectSize - marginBottom * 2).toFloat(), posterSize.toFloat(), posterSize.toFloat(), footerPaint)
        }

        val left = posterSize - marginEnd - qrRectSize
        val top = posterSize - marginBottom - qrRectSize
        val dst = Rect(left, top, left + qrRectSize, top + qrRectSize)
        canvas.drawBitmap(qrBitmap, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
        drawSimulatedCenterIcon(canvas, left + qrRectSize / 2f, top + qrRectSize / 2f, iconSize.toFloat())
        return poster
    }

    private fun renderDepositShareCard(
        cardWidth: Int,
        cardHeight: Int,
        bgColor: Int,
        mainQr: Bitmap,
        mainQrSize: Int,
        mainIconSize: Int,
        footerQr: Bitmap,
        footerQrSize: Int,
        footerIconSize: Int,
        footerMarginEnd: Int,
        footerMarginBottom: Int,
    ): Bitmap {
        val card = Bitmap.createBitmap(cardWidth, cardHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(card)
        canvas.drawColor(bgColor)

        val mainLeft = (cardWidth - mainQrSize) / 2
        val mainTop = (cardHeight * 0.22f).roundToInt()
        canvas.drawBitmap(
            mainQr,
            null,
            Rect(mainLeft, mainTop, mainLeft + mainQrSize, mainTop + mainQrSize),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        drawSimulatedCenterIcon(
            canvas,
            mainLeft + mainQrSize / 2f,
            mainTop + mainQrSize / 2f,
            mainIconSize.toFloat(),
        )

        val footerHeight = footerQrSize + footerMarginBottom * 2
        val footerPaint = Paint().apply { color = Color.parseColor("#2855E8") }
        canvas.drawRect(0f, (cardHeight - footerHeight).toFloat(), cardWidth.toFloat(), cardHeight.toFloat(), footerPaint)
        val footerLeft = cardWidth - footerMarginEnd - footerQrSize
        val footerTop = cardHeight - footerMarginBottom - footerQrSize
        canvas.drawBitmap(
            footerQr,
            null,
            Rect(footerLeft, footerTop, footerLeft + footerQrSize, footerTop + footerQrSize),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        drawSimulatedCenterIcon(
            canvas,
            footerLeft + footerQrSize / 2f,
            footerTop + footerQrSize / 2f,
            footerIconSize.toFloat(),
        )
        return card
    }

    @Test
    fun stressTestExtremeLengthsScalingBadgeAndChineseContent() {
        val failures = mutableListOf<String>()
        val densities = listOf(1.5f, 2f, 3f, 3.5f)
        val longLightning = (
            "lnbc250000n1pj9nr2tpp5" + "q2w3e4r5t6y7u8i9o0p1a2s3d4f5g6h7j8k9l0z1x2c3v4b5n6m7".repeat(7)
        ).uppercase()
        val chineseMemo = "测试备忘录-123456"
        val singleCharMemo = "7"
        val longReferralUrl = "https://mixin.one/referrals/SUPERLONGREFERRAL2026CODE"

        for (density in densities) {
            fun px(dp: Int) = (dp * density).roundToInt()

            // Stress 1: DepositShareActivity with long lightning, short memo, Chinese memo + chat compression (720px, JPEG 70)
            for (content in listOf(singleCharMemo, chineseMemo, erc20DepositUri, solanaDepositUri, longLightning)) {
                val mainQr = content.generateQRCode(
                    qrSize = px(196),
                    padding = px(8),
                    innerPadding = px(45),
                    cornerRadius = px(8).toFloat(),
                    minModulePx = 8,
                ).first
                val footerQr = referralDefaultUrl.generateQRCode(
                    qrSize = px(78),
                    padding = px(6),
                    innerPadding = px(16),
                    outputSize = px(78),
                    cornerRadius = px(6).toFloat(),
                    minModulePx = 10,
                ).first
                val card = renderDepositShareCard(
                    cardWidth = px(280),
                    cardHeight = px(500),
                    bgColor = Color.parseColor("#23272B"),
                    mainQr = mainQr,
                    mainQrSize = px(196),
                    mainIconSize = px(45),
                    footerQr = footerQr,
                    footerQrSize = px(78),
                    footerIconSize = px(16),
                    footerMarginEnd = px(20),
                    footerMarginBottom = px(8),
                )
                val chatCompressed = compressJpeg(card.scaleDown(720), 70)
                val decoded = chatCompressed.decodeQR()
                if (decoded != content) {
                    failures.add("DepositShare stress(720px/q70) failed for len=${content.length} d=$density got=$decoded")
                }
            }

            // Stress 2: Market / Perps poster with long referral URL + noisy chart/text + 720px JPEG 70 chat compression
            for (url in listOf(referralDefaultUrl, referralCodeUrl, longReferralUrl)) {
                val qr = url.generateQRCode(
                    qrSize = px(72),
                    padding = px(5),
                    innerPadding = px(16),
                    outputSize = px(72),
                    cornerRadius = px(6).toFloat(),
                    minModulePx = 10,
                ).first
                val poster = renderPosterWithCornerQr(
                    posterSize = 1024,
                    qrBitmap = qr,
                    qrRectSize = (72f / 335f * 1024f).roundToInt(),
                    iconSize = (16f / 335f * 1024f).roundToInt(),
                    marginEnd = (20f / 335f * 1024f).roundToInt(),
                    marginBottom = (12f / 335f * 1024f).roundToInt(),
                    bgColor = Color.parseColor("#1D3B2A"),
                )
                val chatCompressed = compressJpeg(poster.scaleDown(720), 70)
                val decoded = chatCompressed.decodeQR()
                if (decoded != url) {
                    failures.add("Poster stress(720px/q70) failed for $url d=$density got=$decoded")
                }
            }

            // Stress 3: Inscription card with adjacent simulated 1D barcode noise + JPEG 70
            val inscriptionQr = inscriptionUrl.generateQRCode(
                qrSize = px(110),
                padding = px(5),
                innerPadding = px(24),
                minModulePx = 8,
            ).first
            val insCard = renderPosterWithCornerQr(
                posterSize = px(320),
                qrBitmap = inscriptionQr,
                qrRectSize = px(110),
                iconSize = px(24),
                marginEnd = px(20),
                marginBottom = px(76),
                bgColor = Color.WHITE,
            )
            // Draw simulated 1D barcode lines next to QR like ShareCard
            val barcodeCanvas = Canvas(insCard)
            val barPaint = Paint().apply { color = Color.BLACK }
            for (i in 0 until 24) {
                val bx = px(20) + i * px(5)
                barcodeCanvas.drawRect(
                    bx.toFloat(),
                    (px(320) - px(76) - px(30)).toFloat(),
                    (bx + px(2)).toFloat(),
                    (px(320) - px(76)).toFloat(),
                    barPaint,
                )
            }
            val insCompressed = compressJpeg(insCard, 70)
            val insDecoded = insCompressed.decodeQR()
            if (insDecoded != inscriptionUrl) {
                failures.add("Inscription stress(barcode+q70) failed d=$density got=$insDecoded")
            }

            // Stress 4: Narrow screen (320dp) & wide tablet screen (400dp QR) MyQR blue code with 24% ratio
            val narrowWidth = px(192)
            val myQr = myQrUrl.generateQRCode(
                qrSize = narrowWidth,
                padding = px(16),
                foregroundColor = Color.parseColor("#0A6DE1"),
                cornerRadius = px(12).toFloat(),
                innerRatio = 0.24f,
                maxInnerPadding = px(72),
            )
            checkCardDecodes(
                failures = failures,
                label = "NarrowScreen MyQR(192dp) d=$density",
                content = myQrUrl,
                cardWidth = px(320),
                cardHeight = px(400),
                qrDisplaySize = narrowWidth,
                qrBitmapAndIcon = myQr,
                forcedIconSizePx = null,
                backgroundColor = Color.parseColor("#23272B"),
            )
            val tabletWidth = px(380)
            val tabletQr = myQrUrl.generateQRCode(
                qrSize = tabletWidth,
                padding = px(16),
                foregroundColor = Color.parseColor("#0A6DE1"),
                cornerRadius = px(12).toFloat(),
                innerRatio = 0.24f,
                maxInnerPadding = px(72),
            )
            assertTrue(tabletQr.second == px(72), "Tablet icon size should cap at 72dp, got ${tabletQr.second}px")
            checkCardDecodes(
                failures = failures,
                label = "Tablet MyQR(380dp) d=$density",
                content = myQrUrl,
                cardWidth = px(460),
                cardHeight = px(520),
                qrDisplaySize = tabletWidth,
                qrBitmapAndIcon = tabletQr,
                forcedIconSizePx = null,
                backgroundColor = Color.parseColor("#23272B"),
            )
        }

        assertTrue(failures.isEmpty(), "Stress failures (${failures.size}):\n${failures.joinToString("\n")}")
    }

    private fun drawSimulatedCenterIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        diameter: Float,
    ) {
        val radius = diameter / 2f
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, radius, borderPaint)
        val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2A5BF6")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, radius * 0.88f, innerPaint)
        val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(
            RectF(cx - radius * 0.35f, cy - radius * 0.35f, cx + radius * 0.35f, cy + radius * 0.35f),
            radius * 0.15f,
            radius * 0.15f,
            markPaint,
        )
        // Simulate bottom-right / bottom-left chain badge inside BadgeCircleImageView bounds
        val badgeRadius = diameter / 6f
        val badgeCx = cx + radius - badgeRadius
        val badgeCy = cy + radius - badgeRadius
        canvas.drawCircle(badgeCx, badgeCy, badgeRadius, borderPaint)
        canvas.drawCircle(badgeCx, badgeCy, badgeRadius * 0.8f, innerPaint)
    }

    @Test
    fun extremeAspectRatioImageDoesNotCrashScaleDownOrDecode() {
        val strip = Bitmap.createBitmap(4096, 3, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        try {
            val scaled = strip.scaleDown(1024)
            try {
                assertEquals(1024, scaled.width)
                assertEquals(1, scaled.height)
            } finally {
                if (scaled !== strip) {
                    scaled.recycle()
                }
            }
            assertEquals(null, strip.decodeQR())
        } finally {
            strip.recycle()
        }
    }

    @Test
    fun oversizedImageStillDecodesQrSafely() {
        val solLnbcAddress = "Lnbc" + "1".repeat(39)
        val qr = solLnbcAddress.generateQRCode(
            qrSize = 600,
            padding = 24,
            innerPadding = 0,
            minModulePx = 8,
        ).first
        val huge = Bitmap.createBitmap(3000, 3000, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        try {
            Canvas(huge).drawBitmap(qr, 1200f, 1200f, null)
            assertEquals(solLnbcAddress, huge.decodeQR())
        } finally {
            qr.recycle()
            huge.recycle()
        }
    }

    private fun compressJpeg(bitmap: Bitmap, quality: Int): Bitmap {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        val bytes = out.toByteArray()
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}
