package one.mixin.android.web3.swap

import one.mixin.android.Constants
import one.mixin.android.api.response.web3.SwapChain
import one.mixin.android.api.response.web3.SwapToken
import one.mixin.android.api.response.web3.sortByKeywordAndBalance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwapTokenSearchFilterTest {
    @Test
    fun remoteStockCategorySurvivesMergeWithOwnedToken() {
        val local = token("aaplx", "solana").copy(balance = "2", price = "100")
        val remote = local.copy(category = "stock")
        val result = mergeSwapTokenSearchResults(listOf(local), listOf(remote))
        assertEquals(1, result.size)
        assertEquals("stock", result.single().category)
        assertEquals("2", result.single().balance)
        assertEquals("100", result.single().price)
    }

    @Test
    fun remoteMatchSurvivesWhenLocalNameDidNotMatch() {
        val remote = token("aaplx", "solana").copy(category = "stock")
        val result = mergeSwapTokenSearchResults(emptyList(), listOf(remote))
        assertEquals(1, result.size)
        assertEquals("stock", result.single().category)
    }

    @Test
    fun localOnlyMatchesAndDifferentChainsAreKept() {
        val local = token("asset", "ethereum")
        val remote = token("asset", "solana")
        val result = mergeSwapTokenSearchResults(listOf(local), listOf(remote))
        assertEquals(listOf("solana", "ethereum"), result.map { it.chain.chainId })
        assertEquals(listOf(local), mergeSwapTokenSearchResults(listOf(local), emptyList()))
    }

    @Test
    fun ethereumAddressMakesXLayerSearchable() {
        assertTrue(
            isSwapSearchChainAvailable(
                chainId = Constants.ChainId.XLayer,
                addressChainIds = setOf(Constants.ChainId.ETHEREUM_CHAIN_ID),
            ),
        )
    }

    @Test
    fun pearlAddressMakesPearlSearchable() {
        assertTrue(
            isSwapSearchChainAvailable(
                chainId = Constants.ChainId.PEARL_CHAIN_ID,
                addressChainIds = setOf(Constants.ChainId.PEARL_CHAIN_ID),
            ),
        )
    }

    @Test
    fun pearlRemainsHiddenWithoutPearlAddress() {
        assertFalse(
            isSwapSearchChainAvailable(
                chainId = Constants.ChainId.PEARL_CHAIN_ID,
                addressChainIds = setOf(Constants.ChainId.BITCOIN_CHAIN_ID),
            ),
        )
    }

    @Test
    fun classicAndCommonWalletsKeepXLayerAndPearlWhenAddressesSupportThem() {
        val tokens = listOf(
            token("xlayer", Constants.ChainId.XLayer),
            token("pearl", Constants.ChainId.PEARL_CHAIN_ID),
        )

        val result = filterSwapTokensByWalletChains(
            tokens = tokens,
            addressChainIds = setOf(
                Constants.ChainId.ETHEREUM_CHAIN_ID,
                Constants.ChainId.PEARL_CHAIN_ID,
            ),
            inMixin = false,
        )

        assertEquals(listOf("xlayer", "pearl"), result.map { it.assetId })
    }

    @Test
    fun litecoinRequiresItsOwnWalletAddress() {
        val tokens = listOf(token("litecoin", Constants.ChainId.Litecoin))
        assertEquals(emptyList<SwapToken>(), filterSwapTokensByWalletChains(tokens, setOf(Constants.ChainId.BITCOIN_CHAIN_ID), false))
        assertEquals(tokens, filterSwapTokensByWalletChains(tokens, setOf(Constants.ChainId.Litecoin), false))
    }

    @Test
    fun tronTokensAreExcludedFromWeb3SwapEvenWithTronAddress() {
        val tokens = listOf(token("trx", Constants.ChainId.TRON_CHAIN_ID))
        assertEquals(emptyList<SwapToken>(), filterSwapTokensByWalletChains(tokens, setOf(Constants.ChainId.TRON_CHAIN_ID), false))
        assertEquals(tokens, filterSwapTokensByWalletChains(tokens, null, true))
    }

    @Test
    fun privacyWalletDoesNotApplyWeb3AddressChainFiltering() {
        val tokens = listOf(
            token("xlayer", Constants.ChainId.XLayer),
            token("pearl", Constants.ChainId.PEARL_CHAIN_ID),
        )

        val result = filterSwapTokensByWalletChains(
            tokens = tokens,
            addressChainIds = null,
            inMixin = true,
        )

        assertEquals(listOf("xlayer", "pearl"), result.map { it.assetId })
    }

    @Test
    fun defaultListSortsValueThenLevelAndSearchPreservesRemoteThenLocalOrder() {
        val remoteA = token("A", "chain").copy(symbol = "USDA", price = "1", level = 10)
        val remoteB = token("B", "chain").copy(symbol = "USDB", balance = "5", price = "1", level = 10)
        val remoteC = token("C", "chain").copy(symbol = "USDC", balance = "10", price = "1", level = 12)
        val localC = token("C", "chain").copy(symbol = "USDC", balance = "10", price = "1", level = 11)
        val localB = token("B", "chain").copy(symbol = "USDB", balance = "5", price = "1", level = 10)
        val localD = token("D", "chain").copy(symbol = "USDD", balance = "20", price = "1", level = 12)

        assertEquals(
            listOf(localD, remoteC, remoteB, remoteA),
            listOf(remoteA, remoteB, remoteC, localD).sortByKeywordAndBalance(),
        )
        assertEquals(
            listOf(remoteA, remoteB, remoteC, localD),
            mergeSwapTokenSearchResults(listOf(localC, localB, localD), listOf(remoteA, remoteB, remoteC)),
        )
    }

    private fun token(assetId: String, chainId: String) =
        SwapToken(
            walletId = "wallet",
            address = "",
            assetId = assetId,
            decimals = 8,
            name = assetId,
            symbol = assetId,
            icon = "",
            chain = SwapChain(chainId, chainId, chainId, ""),
        )
}
