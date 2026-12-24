package one.mixin.android.pay

import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.api.response.AddressResponse
import one.mixin.android.api.response.WithdrawalResponse
import one.mixin.android.compose.isWithinAmountScale
import one.mixin.android.compose.resolveInputAmountScale
import one.mixin.android.db.MixinDatabase
import one.mixin.android.extension.isExternalTransferUrl
import one.mixin.android.vo.AssetPrecision
import one.mixin.android.vo.safe.Token
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
class TronPaymentUriTest {
    private val address = "TMVQGm1qAQYVdetCeGRRkTWYYrLXuHK2HC"
    private val trc20Recipient = "TKffPMgrLW2Fo158fZijkkdSrDHFntSYrK"
    private val usdtContract = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
    private val unknownContract = "TEkxiTehnzSmSe2XqrBj4w32RUN966rdz8"
    private val tron = Constants.ChainId.TRON_CHAIN_ID
    private val usdtTrc20AssetId = Constants.AssetId.USDT_ASSET_TRC_ID

    @Test
    fun trxUsesDisplayUnitsAndIncludesFeeInBalanceCheck() = runBlocking {
        assertTrue(isTronPaymentUriSupported(tron, tron, tron, precision = 6))
        assertTrue(isTronPaymentUriSupported(tron, tron, null, precision = 6))
        val uri = requireNotNull(generateDepositUri(tron, tron, tron, address, "1.000001", precision = 6))
        assertEquals("tron:$address?amount=1.000001", uri)
        assertTrue(uri.isExternalTransferUrl())
        val transfer = requireNotNull(parse("$uri&memo=test%3A1"))
        assertEquals(tron, transfer.assetId)
        assertEquals(address, transfer.destination)
        assertEquals("1.000001", transfer.amount)
        assertEquals("test:1", transfer.memo)
        assertEquals(tron, checkedAssetId)
        assertEquals(BigDecimal("1.100001"), checkedAmount)
        assertNull(checkedFeeAssetId)
        assertNull(checkedFeeAmount)
    }

    @Test
    fun trc20GeneratesAndParsesPaymentUri() = runBlocking {
        assertTrue(isTronPaymentUriSupported(usdtTrc20AssetId, tron, usdtContract, precision = 6))
        val uri = requireNotNull(generateDepositUri(usdtTrc20AssetId, tron, usdtContract, trc20Recipient, "9.990012", precision = 6))
        assertEquals("tron:$trc20Recipient?token=$usdtContract&amount=9.990012", uri)
        assertTrue(uri.isExternalTransferUrl())

        val transfer = requireNotNull(
            parse(
                url = uri,
                expectedAssetId = usdtTrc20AssetId,
                expectedAddress = trc20Recipient,
                returnedAddress = trc20Recipient,
                feeAssetId = tron,
            ),
        )
        assertEquals(usdtTrc20AssetId, transfer.assetId)
        assertEquals(trc20Recipient, transfer.destination)
        assertEquals("9.990012", transfer.amount)
        assertNull(transfer.memo)
        assertEquals(tron, transfer.feeAssetId)
        assertEquals(BigDecimal("0.1"), transfer.fee)
        assertEquals(usdtTrc20AssetId, checkedAssetId)
        assertEquals(BigDecimal("9.990012"), checkedAmount)
        assertEquals(tron, checkedFeeAssetId)
        assertEquals(BigDecimal("0.1"), checkedFeeAmount)
    }

    @Test
    fun trc20SupportsMemoHighPrecisionZeroPrecisionAndAddressOnly() = runBlocking {
        val withMemo = requireNotNull(
            parse(
                url = "TRON://$trc20Recipient?token=$usdtContract&amount=20.50&memo=order%3A42",
                expectedAssetId = usdtTrc20AssetId,
                expectedAddress = trc20Recipient,
                returnedAddress = trc20Recipient,
                feeAssetId = tron,
            ),
        )
        assertEquals(usdtTrc20AssetId, withMemo.assetId)
        assertEquals("20.5", withMemo.amount)
        assertEquals("order:42", withMemo.memo)

        val highPrecisionUri = requireNotNull(
            generateDepositUri(usdtTrc20AssetId, tron, usdtContract, trc20Recipient, "0.00000001", precision = 18),
        )
        assertEquals("tron:$trc20Recipient?token=$usdtContract&amount=0.00000001", highPrecisionUri)
        val highPrecision = requireNotNull(
            parse(
                url = highPrecisionUri,
                expectedAssetId = usdtTrc20AssetId,
                expectedAddress = trc20Recipient,
                returnedAddress = trc20Recipient,
                feeAssetId = tron,
                assetPrecisions = mapOf(usdtTrc20AssetId to 18),
            ),
        )
        assertEquals("0.00000001", highPrecision.amount)

        val zeroPrecisionUri = requireNotNull(
            generateDepositUri(usdtTrc20AssetId, tron, usdtContract, trc20Recipient, "15", precision = 0),
        )
        assertEquals("tron:$trc20Recipient?token=$usdtContract&amount=15", zeroPrecisionUri)
        val zeroPrecision = requireNotNull(
            parse(
                url = zeroPrecisionUri,
                expectedAssetId = usdtTrc20AssetId,
                expectedAddress = trc20Recipient,
                returnedAddress = trc20Recipient,
                feeAssetId = tron,
                assetPrecisions = mapOf(usdtTrc20AssetId to 0),
            ),
        )
        assertEquals("15", zeroPrecision.amount)

        resetChecked()
        val noAmount = requireNotNull(
            parse(
                url = "tron:$trc20Recipient?token=$usdtContract",
                expectedAssetId = usdtTrc20AssetId,
                expectedAddress = trc20Recipient,
                returnedAddress = trc20Recipient,
                assetPrecisions = emptyMap(),
            ),
        )
        assertEquals(usdtTrc20AssetId, noAmount.assetId)
        assertNull(noAmount.amount)
        assertNull(checkedAmount)

        val zeroAmount = requireNotNull(
            parse(
                url = "tron:$trc20Recipient?token=$usdtContract&amount=0.0&memo=note",
                expectedAssetId = usdtTrc20AssetId,
                expectedAddress = trc20Recipient,
                returnedAddress = trc20Recipient,
            ),
        )
        assertEquals(usdtTrc20AssetId, zeroAmount.assetId)
        assertNull(zeroAmount.amount)
        assertEquals("note", zeroAmount.memo)
        assertNull(checkedAmount)
    }

    @Test
    fun rejectsTrc20AmountsExceedingTokenPrecisionOrMissingPrecision() = runBlocking {
        for (amount in listOf("9.99001234", "0.0000001")) {
            assertNull(generateDepositUri(usdtTrc20AssetId, tron, usdtContract, trc20Recipient, amount, precision = 6))
            assertNull(
                parse(
                    url = "tron:$trc20Recipient?token=$usdtContract&amount=$amount",
                    expectedAssetId = usdtTrc20AssetId,
                    expectedAddress = trc20Recipient,
                    returnedAddress = trc20Recipient,
                    assetPrecisions = mapOf(usdtTrc20AssetId to 6),
                ),
            )
        }

        assertNull(generateDepositUri(usdtTrc20AssetId, tron, usdtContract, trc20Recipient, "1.1", precision = 0))
        assertNull(
            parse(
                url = "tron:$trc20Recipient?token=$usdtContract&amount=1.1",
                expectedAssetId = usdtTrc20AssetId,
                expectedAddress = trc20Recipient,
                returnedAddress = trc20Recipient,
                assetPrecisions = mapOf(usdtTrc20AssetId to 0),
            ),
        )

        val tooManyDecimalsFor18 = "0.${"0".repeat(18)}1"
        assertNull(generateDepositUri(usdtTrc20AssetId, tron, usdtContract, trc20Recipient, tooManyDecimalsFor18, precision = 18))
        assertNull(
            parse(
                url = "tron:$trc20Recipient?token=$usdtContract&amount=$tooManyDecimalsFor18",
                expectedAssetId = usdtTrc20AssetId,
                expectedAddress = trc20Recipient,
                returnedAddress = trc20Recipient,
                assetPrecisions = mapOf(usdtTrc20AssetId to 18),
            ),
        )

        val uint256Overflow = "115792089237316195423570985008687907853269984665640564039457584007913129639936"
        assertNull(generateDepositUri(usdtTrc20AssetId, tron, usdtContract, trc20Recipient, uint256Overflow, precision = 0))
        assertNull(
            parse(
                url = "tron:$trc20Recipient?token=$usdtContract&amount=$uint256Overflow",
                expectedAssetId = usdtTrc20AssetId,
                expectedAddress = trc20Recipient,
                returnedAddress = trc20Recipient,
                assetPrecisions = mapOf(usdtTrc20AssetId to 0),
            ),
        )

        assertFalse(isTronPaymentUriSupported(tron, tron, tron, precision = -1))
        assertFalse(isTronPaymentUriSupported(usdtTrc20AssetId, tron, usdtContract, precision = -1))
        assertNull(generateDepositUri(tron, tron, tron, address, "1", precision = -1))
        assertNull(generateDepositUri(usdtTrc20AssetId, tron, usdtContract, trc20Recipient, "1", precision = -1))
        assertNull(
            parse(
                url = "tron:$trc20Recipient?token=$usdtContract&amount=1",
                expectedAssetId = usdtTrc20AssetId,
                expectedAddress = trc20Recipient,
                returnedAddress = trc20Recipient,
                assetPrecisions = emptyMap(),
            ),
        )
        assertNull(
            parse(
                url = "tron:$trc20Recipient?token=$usdtContract&amount=1",
                expectedAssetId = usdtTrc20AssetId,
                expectedAddress = trc20Recipient,
                returnedAddress = trc20Recipient,
                assetPrecisions = mapOf(usdtTrc20AssetId to -1),
            ),
        )
        assertNull(checkedAmount)
    }

    @Test
    fun resolvesInputAmountScaleByTokenPrecision() {
        assertEquals(6, resolveInputAmountScale(6))
        assertEquals(2, resolveInputAmountScale(2))
        assertEquals(0, resolveInputAmountScale(0))
        assertEquals(8, resolveInputAmountScale(18))
        assertEquals(0, resolveInputAmountScale(-1))
        assertEquals(8, resolveInputAmountScale(8))

        assertTrue(isWithinAmountScale("9.990012", 6))
        assertFalse(isWithinAmountScale("9.9900123", 6))
        assertTrue(isWithinAmountScale("10", 0))
        assertFalse(isWithinAmountScale("10.", 0))
        assertFalse(isWithinAmountScale("10.1", 0))
    }

    @Test
    fun handlesOneSunAndAddressOnly() = runBlocking {
        assertNull(requireNotNull(parse("tron:$address")).amount)
        assertNull(requireNotNull(parse("tron:$address?amount=0.0")).amount)
        assertNull(checkedAmount)
        assertEquals("0.000001", requireNotNull(parse("TRON://$address?amount=0.000001")).amount)
    }

    @Test
    fun rejectsInvalidOrAmbiguousPayments() = runBlocking {
        for (amount in listOf("-1", "1e5", "0.0000001", "1.2.3", "9223372036854.775808")) {
            assertNull(generateDepositUri(tron, tron, tron, address, amount, precision = 6))
            assertNull(parse("tron:$address?amount=$amount"))
        }
        for (amount in listOf("-1", "1e5", "1.2.3", "0", "0.0")) {
            assertNull(generateDepositUri(usdtTrc20AssetId, tron, usdtContract, trc20Recipient, amount, precision = 6))
        }
        for (amount in listOf("-1", "1e5", "1.2.3", "")) {
            assertNull(
                parse(
                    url = "tron:$trc20Recipient?token=$usdtContract&amount=$amount",
                    expectedAssetId = usdtTrc20AssetId,
                    expectedAddress = trc20Recipient,
                    returnedAddress = trc20Recipient,
                ),
            )
        }
        for (suffix in listOf("token=USDT", "token=", "token", "token=1002000", "token=${usdtContract.lowercase()}", "contract=$address", "amount=2", "trc20=$address", "tx_amount=1")) {
            assertNull(parse("tron:$address?amount=1&$suffix"))
        }
        assertNull(parse("tron:$address?token=$usdtContract&token=$usdtContract&amount=1"))
        assertNull(parse("tron:$address?token=$usdtContract&amount=1&extra=1"))
        assertNull(parse("tron:$address?token=$unknownContract&amount=1"))
        assertNull(parse("tron:$address?token=$address&amount=1", tokenMap = mapOf(address to tron)))
        assertNull(parse("tron:${address.lowercase()}?amount=1"))
        assertNull(parse("tron:$address@other?amount=1"))
        assertNull(parse("tron:$address?amount=1", returnedAddress = address.lowercase()))

        assertFalse(isTronPaymentUriSupported("trc10-id", tron, "1002000", precision = 6))
        assertFalse(isTronPaymentUriSupported("bad-trc20", tron, null, precision = 6))
        assertFalse(isTronPaymentUriSupported("bad-trc20", tron, "", precision = 6))
        assertFalse(isTronPaymentUriSupported("bad-trc20", tron, "USDT", precision = 6))
        assertFalse(isTronPaymentUriSupported(usdtTrc20AssetId, tron, usdtContract.lowercase(), precision = 6))
        assertNull(generateDepositUri("trc10-id", tron, "1002000", address, "1", precision = 6))
        assertNull(generateDepositUri("bad-trc20", tron, null, address, "1", precision = 6))
        assertNull(generateDepositUri("bad-trc20", tron, "", address, "1", precision = 6))
        assertNull(generateDepositUri("bad-trc20", tron, "USDT", address, "1", precision = 6))
        assertNull(generateDepositUri(usdtTrc20AssetId, tron, usdtContract.lowercase(), address, "1", precision = 6))
        assertNull(checkedAmount)
    }

    @Test
    fun trc20LookupRequiresExactCaseAndTronChain() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database =
            Room.inMemoryDatabaseBuilder(context, MixinDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        try {
            val tokenDao = database.tokenDao()
            val wrongChainAssetId = "wrong-chain-asset"
            val wrongCaseAssetId = "wrong-case-tron-asset"
            // Same Base58 contract string stored on a non-TRON chain must never match a tron: URI.
            tokenDao.upsertSuspend(
                testToken(
                    assetId = wrongChainAssetId,
                    chainId = Constants.ChainId.ETHEREUM_CHAIN_ID,
                    assetKey = usdtContract,
                ),
            )
            // Different-case asset_key on TRON must not match via NOCASE lookup.
            tokenDao.upsertSuspend(
                testToken(
                    assetId = wrongCaseAssetId,
                    chainId = tron,
                    assetKey = usdtContract.lowercase(),
                ),
            )

            assertEquals(wrongChainAssetId, tokenDao.findAssetIdByAssetKey(usdtContract))
            assertNull(tokenDao.findAssetIdByChainIdAndAssetKey(tron, usdtContract))

            assertNull(
                parseExternalTransferUri(
                    url = "tron:$trc20Recipient?token=$usdtContract&amount=1",
                    validateAddress = { assetId, _, destination -> AddressResponse(destination, null, assetId) },
                    getFee = { _, _ -> listOf(WithdrawalResponse(tron, "0.1")) },
                    findAssetIdByAssetKey = { key -> tokenDao.findAssetIdByAssetKey(key) },
                    getAssetPrecisionById = { assetId -> AssetPrecision(assetId, tron, 6) },
                    balanceCheck = { _, _, _, _ -> },
                    parseLighting = { null },
                    findAssetIdByChainIdAndAssetKey = { chainId, assetKey ->
                        tokenDao.findAssetIdByChainIdAndAssetKey(chainId, assetKey)
                    },
                ),
            )

            // Omitting findAssetIdByChainIdAndAssetKey fails closed instead of falling back to findAssetIdByAssetKey.
            assertNull(
                parseExternalTransferUri(
                    url = "tron:$trc20Recipient?token=$usdtContract&amount=1",
                    validateAddress = { assetId, _, destination -> AddressResponse(destination, null, assetId) },
                    getFee = { _, _ -> listOf(WithdrawalResponse(tron, "0.1")) },
                    findAssetIdByAssetKey = { usdtTrc20AssetId },
                    getAssetPrecisionById = { assetId -> AssetPrecision(assetId, tron, 6) },
                    balanceCheck = { _, _, _, _ -> },
                    parseLighting = { null },
                ),
            )

            // Non-TRON precision metadata is also rejected even if lookup returned an ID.
            assertNull(
                parseExternalTransferUri(
                    url = "tron:$trc20Recipient?token=$usdtContract&amount=1",
                    validateAddress = { assetId, _, destination -> AddressResponse(destination, null, assetId) },
                    getFee = { _, _ -> listOf(WithdrawalResponse(tron, "0.1")) },
                    findAssetIdByAssetKey = { null },
                    getAssetPrecisionById = { assetId -> AssetPrecision(assetId, Constants.ChainId.ETHEREUM_CHAIN_ID, 6) },
                    balanceCheck = { _, _, _, _ -> },
                    parseLighting = { null },
                    findAssetIdByChainIdAndAssetKey = { _, _ -> usdtTrc20AssetId },
                ),
            )

            // Once the exact TRON contract exists, lookup resolves to the TRON asset and ignores wrong-chain/case rows.
            tokenDao.upsertSuspend(
                testToken(
                    assetId = usdtTrc20AssetId,
                    chainId = tron,
                    assetKey = usdtContract,
                ),
            )
            assertEquals(usdtTrc20AssetId, tokenDao.findAssetIdByChainIdAndAssetKey(tron, usdtContract))
            assertEquals(wrongCaseAssetId, tokenDao.findAssetIdByChainIdAndAssetKey(tron, usdtContract.lowercase()))

            val transfer = requireNotNull(
                parseExternalTransferUri(
                    url = "tron:$trc20Recipient?token=$usdtContract&amount=1.25",
                    validateAddress = { assetId, _, destination -> AddressResponse(destination, null, assetId) },
                    getFee = { _, _ -> listOf(WithdrawalResponse(tron, "0.1")) },
                    findAssetIdByAssetKey = { null },
                    getAssetPrecisionById = { assetId -> AssetPrecision(assetId, tron, 6) },
                    balanceCheck = { _, _, _, _ -> },
                    parseLighting = { null },
                    findAssetIdByChainIdAndAssetKey = { chainId, assetKey ->
                        tokenDao.findAssetIdByChainIdAndAssetKey(chainId, assetKey)
                    },
                ),
            )
            assertEquals(usdtTrc20AssetId, transfer.assetId)
            assertEquals("1.25", transfer.amount)
        } finally {
            database.close()
        }
    }

    private fun testToken(
        assetId: String,
        chainId: String,
        assetKey: String,
    ) = Token(
        assetId = assetId,
        asset = "kernel-$assetId",
        symbol = "USDT",
        name = "Tether USD",
        iconUrl = "",
        priceBtc = "0",
        priceUsd = "1",
        chainId = chainId,
        changeUsd = "0",
        changeBtc = "0",
        confirmations = 1,
        assetKey = assetKey,
        dust = "0",
        collectionHash = null,
        precision = 6,
    )

    private var checkedAssetId: String? = null
    private var checkedAmount: BigDecimal? = null
    private var checkedFeeAssetId: String? = null
    private var checkedFeeAmount: BigDecimal? = null

    private fun resetChecked() {
        checkedAssetId = null
        checkedAmount = null
        checkedFeeAssetId = null
        checkedFeeAmount = null
    }

    private suspend fun parse(
        url: String,
        expectedAssetId: String = tron,
        expectedAddress: String = address,
        returnedAddress: String = expectedAddress,
        feeAssetId: String = expectedAssetId,
        tokenMap: Map<String, String> = mapOf(usdtContract to usdtTrc20AssetId),
        assetPrecisions: Map<String, Int> = mapOf(usdtTrc20AssetId to 6),
    ) =
        parseExternalTransferUri(
            url,
            validateAddress = { assetId, chainId, destination ->
                assertEquals(expectedAssetId, assetId)
                assertEquals(tron, chainId)
                assertEquals(expectedAddress, destination)
                AddressResponse(returnedAddress, null, assetId)
            },
            getFee = { _, _ -> listOf(WithdrawalResponse(feeAssetId, "0.1")) },
            findAssetIdByAssetKey = { null },
            getAssetPrecisionById = { assetId -> assetPrecisions[assetId]?.let { AssetPrecision(assetId, tron, it) } },
            balanceCheck = { assetId, amount, feeId, fee ->
                checkedAssetId = assetId
                checkedAmount = amount
                checkedFeeAssetId = feeId
                checkedFeeAmount = fee
            },
            parseLighting = { null },
            findAssetIdByChainIdAndAssetKey = { chainId, key ->
                if (chainId == tron) tokenMap[key] else null
            },
        )
}
