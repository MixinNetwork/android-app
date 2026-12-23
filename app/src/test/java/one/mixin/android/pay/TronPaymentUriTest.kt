package one.mixin.android.pay

import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.api.response.AddressResponse
import one.mixin.android.api.response.WithdrawalResponse
import one.mixin.android.extension.isExternalTransferUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
class TronPaymentUriTest {
    private val address = "TMVQGm1qAQYVdetCeGRRkTWYYrLXuHK2HC"
    private val tron = Constants.ChainId.TRON_CHAIN_ID

    @Test
    fun trxUsesDisplayUnitsAndIncludesFeeInBalanceCheck() = runBlocking {
        val uri = requireNotNull(generateDepositUri(tron, tron, tron, address, "1.000001"))
        assertEquals("tron:$address?amount=1.000001", uri)
        assertTrue(uri.isExternalTransferUrl())
        val transfer = requireNotNull(parse("$uri&memo=test%3A1"))
        assertEquals(tron, transfer.assetId)
        assertEquals(address, transfer.destination)
        assertEquals("1.000001", transfer.amount)
        assertEquals("test:1", transfer.memo)
        assertEquals(BigDecimal("1.100001"), checkedAmount)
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
        for (suffix in listOf("token=USDT", "contract=$address", "amount=2", "trc20=$address")) {
            assertNull(parse("tron:$address?amount=1&$suffix"))
        }
        assertNull(parse("tron:${address.lowercase()}?amount=1"))
        assertNull(parse("tron:$address@other?amount=1"))
        assertNull(parse("tron:$address?amount=1", address.lowercase()))
        assertNull(generateDepositUri(Constants.AssetId.USDT_ASSET_TRC_ID, tron, "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t", address, "1"))
        assertNull(checkedAmount)
    }

    private var checkedAmount: BigDecimal? = null

    private suspend fun parse(url: String, returnedAddress: String = address) =
        parseExternalTransferUri(
            url,
            validateAddress = { assetId, chainId, destination ->
                assertEquals(tron, assetId)
                assertEquals(tron, chainId)
                assertEquals(address, destination)
                AddressResponse(returnedAddress, null, assetId)
            },
            getFee = { assetId, _ -> listOf(WithdrawalResponse(assetId, "0.1")) },
            findAssetIdByAssetKey = { null },
            getAssetPrecisionById = { null },
            balanceCheck = { _, amount, _, _ -> checkedAmount = amount },
            parseLighting = { null },
        )
}
