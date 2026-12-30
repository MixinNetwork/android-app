package one.mixin.android.ui.home.web3.trade

import one.mixin.android.Constants
import one.mixin.android.Constants.AssetId.USDT_ASSET_ETH_ID
import one.mixin.android.api.response.web3.SwapChain
import one.mixin.android.api.response.web3.SwapToken
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SwapTokenSelectionTest {
    @Test
    fun outputArgumentKeepsTargetAndMovesDuplicateFromToBaseToken() {
        val output = token("output")
        val base = token(USDT_ASSET_ETH_ID)

        val result = resolveDuplicateSwapTokenPair(
            tokens = listOf(output, base),
            fromToken = output,
            toToken = output,
            keepToToken = true,
        )

        assertEquals(base.assetId, result.from?.assetId)
        assertEquals(output.assetId, result.to?.assetId)
    }

    @Test
    fun missingOutputArgumentKeepsFromAndMovesDuplicateToToken() {
        val from = token("from")
        val base = token(USDT_ASSET_ETH_ID)

        val result = resolveDuplicateSwapTokenPair(
            tokens = listOf(from, base),
            fromToken = from,
            toToken = from,
            keepToToken = false,
        )

        assertEquals(from.assetId, result.from?.assetId)
        assertEquals(base.assetId, result.to?.assetId)
    }

    @Test
    fun emptyWeb3TokenListDoesNotSelectDefaults() {
        val result = resolveDefaultWeb3SwapTokenPair(
            tokens = emptyList(),
            fromToken = null,
            toToken = null,
        )

        assertNull(result.from)
        assertNull(result.to)
    }

    @Test
    fun emptyWeb3TokenListKeepsExistingSelections() {
        val from = token("from")
        val to = token("to")

        val result = resolveDefaultWeb3SwapTokenPair(
            tokens = emptyList(),
            fromToken = from,
            toToken = to,
        )

        assertEquals(from, result.from)
        assertEquals(to, result.to)
    }

    @Test
    fun emptyWeb3TokenListKeepsExistingLimitSelections() {
        val limitFrom = token("limit-from")
        val limitTo = token("limit-to")

        val result = resolveDefaultWeb3SwapTokenPair(
            tokens = emptyList(),
            fromToken = limitFrom,
            toToken = limitTo,
        )

        assertEquals(limitFrom, result.from)
        assertEquals(limitTo, result.to)
    }

    @Test
    fun web3DefaultsSelectFirstAndDifferentSecondToken() {
        val first = token("first")
        val second = token("second")

        val result = resolveDefaultWeb3SwapTokenPair(
            tokens = listOf(first, second),
            fromToken = null,
            toToken = null,
        )

        assertEquals(first.assetId, result.from?.assetId)
        assertEquals(second.assetId, result.to?.assetId)
    }

    @Test
    fun rememberedTronPairRequiresTronWalletAddressAndExcludesTrc10() {
        val trx = token(
            assetId = Constants.ChainId.TRON_CHAIN_ID,
            chainId = Constants.ChainId.TRON_CHAIN_ID,
            address = "trx",
        )
        val trc20Usdt = token(
            assetId = "usdt-trc20",
            chainId = Constants.ChainId.TRON_CHAIN_ID,
            address = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t",
        )
        val trc10Btt = token(
            assetId = "btt-trc10",
            chainId = Constants.ChainId.TRON_CHAIN_ID,
            address = "1002000",
        )
        val eth = token(
            assetId = Constants.ChainId.ETHEREUM_CHAIN_ID,
            chainId = Constants.ChainId.ETHEREUM_CHAIN_ID,
            address = "0x0000000000000000000000000000000000000000",
        )

        val withTronAddress = filterWeb3SwapTokenPair(
            fromToken = trx,
            toToken = trc20Usdt,
            addressChainIds = setOf(Constants.ChainId.TRON_CHAIN_ID),
        )
        assertEquals(trx.assetId, withTronAddress.from?.assetId)
        assertEquals(trc20Usdt.assetId, withTronAddress.to?.assetId)

        val withTrc10 = filterWeb3SwapTokenPair(
            fromToken = trc10Btt,
            toToken = trc20Usdt,
            addressChainIds = setOf(Constants.ChainId.TRON_CHAIN_ID),
        )
        assertNull(withTrc10.from)
        assertEquals(trc20Usdt.assetId, withTrc10.to?.assetId)

        val withoutTronAddress = filterWeb3SwapTokenPair(
            fromToken = trx,
            toToken = eth,
            addressChainIds = setOf(Constants.ChainId.ETHEREUM_CHAIN_ID),
        )
        assertNull(withoutTronAddress.from)
        assertEquals(eth.assetId, withoutTronAddress.to?.assetId)
    }

    private fun token(assetId: String, chainId: String = "", address: String = "") =
        SwapToken(
            walletId = null,
            address = address,
            assetId = assetId,
            decimals = 8,
            name = assetId,
            symbol = assetId,
            icon = "",
            chain = SwapChain(chainId, chainId, chainId, ""),
        )
}
