package one.mixin.android.pay

import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.api.response.AddressResponse
import one.mixin.android.api.response.WithdrawalResponse
import one.mixin.android.extension.isExternalTransferUrl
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
        assertTrue(isTronPaymentUriSupported(tron, tron, tron))
        assertTrue(isTronPaymentUriSupported(tron, tron, null))
        val uri = requireNotNull(generateDepositUri(tron, tron, tron, address, "1.000001"))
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
        assertTrue(isTronPaymentUriSupported(usdtTrc20AssetId, tron, usdtContract))
        val uri = requireNotNull(generateDepositUri(usdtTrc20AssetId, tron, usdtContract, trc20Recipient, "20"))
        assertEquals("tron:$trc20Recipient?token=$usdtContract&amount=20", uri)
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
        assertEquals("20", transfer.amount)
        assertNull(transfer.memo)
        assertEquals(tron, transfer.feeAssetId)
        assertEquals(BigDecimal("0.1"), transfer.fee)
        assertEquals(usdtTrc20AssetId, checkedAssetId)
        assertEquals(BigDecimal("20"), checkedAmount)
        assertEquals(tron, checkedFeeAssetId)
        assertEquals(BigDecimal("0.1"), checkedFeeAmount)
    }

    @Test
    fun trc20SupportsMemoHighPrecisionAndAddressOnly() = runBlocking {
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
            ),
        )
        assertEquals("0.00000001", highPrecision.amount)

        resetChecked()
        val noAmount = requireNotNull(
            parse(
                url = "tron:$trc20Recipient?token=$usdtContract",
                expectedAssetId = usdtTrc20AssetId,
                expectedAddress = trc20Recipient,
                returnedAddress = trc20Recipient,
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
    fun handlesOneSunAndAddressOnly() = runBlocking {
        assertNull(requireNotNull(parse("tron:$address")).amount)
        assertNull(requireNotNull(parse("tron:$address?amount=0.0")).amount)
        assertNull(checkedAmount)
        assertEquals("0.000001", requireNotNull(parse("TRON://$address?amount=0.000001")).amount)
    }

    @Test
    fun rejectsInvalidOrAmbiguousPayments() = runBlocking {
        for (amount in listOf("-1", "1e5", "0.0000001", "1.2.3", "9223372036854.775808")) {
            assertNull(generateDepositUri(tron, tron, tron, address, amount))
            assertNull(parse("tron:$address?amount=$amount"))
        }
        for (amount in listOf("-1", "1e5", "1.2.3", "0", "0.0")) {
            assertNull(generateDepositUri(usdtTrc20AssetId, tron, usdtContract, trc20Recipient, amount))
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

        assertFalse(isTronPaymentUriSupported("trc10-id", tron, "1002000"))
        assertFalse(isTronPaymentUriSupported("bad-trc20", tron, null))
        assertFalse(isTronPaymentUriSupported("bad-trc20", tron, ""))
        assertFalse(isTronPaymentUriSupported("bad-trc20", tron, "USDT"))
        assertFalse(isTronPaymentUriSupported(usdtTrc20AssetId, tron, usdtContract.lowercase()))
        assertNull(generateDepositUri("trc10-id", tron, "1002000", address, "1"))
        assertNull(generateDepositUri("bad-trc20", tron, null, address, "1"))
        assertNull(generateDepositUri("bad-trc20", tron, "", address, "1"))
        assertNull(generateDepositUri("bad-trc20", tron, "USDT", address, "1"))
        assertNull(generateDepositUri(usdtTrc20AssetId, tron, usdtContract.lowercase(), address, "1"))
        assertNull(checkedAmount)
    }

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
            findAssetIdByAssetKey = { key -> tokenMap[key] },
            getAssetPrecisionById = { null },
            balanceCheck = { assetId, amount, feeId, fee ->
                checkedAssetId = assetId
                checkedAmount = amount
                checkedFeeAssetId = feeId
                checkedFeeAmount = fee
            },
            parseLighting = { null },
        )
}
