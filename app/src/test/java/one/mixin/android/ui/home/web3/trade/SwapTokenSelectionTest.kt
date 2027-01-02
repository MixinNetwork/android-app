package one.mixin.android.ui.home.web3.trade

import one.mixin.android.Constants.AssetId.USDT_ASSET_ETH_ID
import one.mixin.android.Constants.ChainId
import one.mixin.android.api.response.web3.SwapChain
import one.mixin.android.api.response.web3.SwapToken
import one.mixin.android.util.GsonHelper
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
    fun savedTokenStoredLocallyUsesLocalToken() {
        val saved = token("saved").copy(balance = "9")
        val local = token("saved").copy(balance = "1")

        val result = resolveSavedSwapToken(saved, local, walletId = null, inMixin = true)

        assertEquals("1", result?.balance)
    }

    @Test
    fun savedTokenNotStoredLocallyIsKeptWithoutBalance() {
        val saved = token("saved").copy(walletId = "old", balance = "9", price = "2")

        val result = resolveSavedSwapToken(saved, local = null, walletId = null, inMixin = true)

        assertEquals("saved", result?.assetId)
        assertEquals("2", result?.price)
        assertNull(result?.balance)
        assertNull(result?.walletId)
    }

    @Test
    fun savedWeb3TokenNotStoredLocallyUsesCurrentWallet() {
        val saved = token("saved", ChainId.ETHEREUM_CHAIN_ID).copy(walletId = "old", balance = "9")

        val result = resolveSavedSwapToken(saved, local = null, walletId = "wallet", inMixin = false)

        assertEquals("saved", result?.assetId)
        assertEquals("wallet", result?.walletId)
        assertEquals(true, result?.isWeb3)
        assertNull(result?.balance)
    }

    @Test
    fun savedWeb3TokenOnUnsupportedChainIsDropped() {
        val saved = token("saved", ChainId.TRON_CHAIN_ID)

        assertNull(resolveSavedSwapToken(saved, local = null, walletId = "wallet", inMixin = false))
        assertNull(resolveSavedSwapToken(saved, local = saved, walletId = "wallet", inMixin = false))
    }

    @Test
    fun savedDuplicatePairNotStoredLocallyMovesToToken() {
        val base = token(USDT_ASSET_ETH_ID)
        val saved = resolveSavedSwapToken(token("saved"), local = null, walletId = null, inMixin = true)

        val result = resolveDuplicateSwapTokenPair(listOf(base), saved, saved, keepToToken = false)

        assertEquals("saved", result.from?.assetId)
        assertEquals(base.assetId, result.to?.assetId)
    }

    @Test
    fun savedPairSurvivesJsonRoundTrip() {
        val pair = listOf(token("from"), token("to"))

        assertEquals(pair, parseSavedSwapTokens(GsonHelper.customGson.toJson(pair)))
    }

    @Test
    fun malformedSavedPairIsIgnored() {
        assertEquals(emptyList(), parseSavedSwapTokens(null))
        assertEquals(emptyList(), parseSavedSwapTokens("{broken"))
        assertEquals(listOf(null, null), parseSavedSwapTokens("""[null, {"symbol": "OLD"}]"""))
    }

    @Test
    fun incompleteSavedTokenIsOnlyUsedForLocalLookup() {
        val saved = parseSavedSwapTokens("""[{"assetId": "saved", "symbol": "OLD"}]""").single()!!
        val local = token("saved")

        assertEquals(local, resolveSavedSwapToken(saved, local, walletId = null, inMixin = true))
        assertNull(resolveSavedSwapToken(saved, local = null, walletId = null, inMixin = true))
    }

    private fun token(assetId: String, chainId: String = "") =
        SwapToken(
            walletId = null,
            address = "",
            assetId = assetId,
            decimals = 8,
            name = assetId,
            symbol = assetId,
            icon = "",
            chain = SwapChain(chainId, "", "", ""),
        )
}
