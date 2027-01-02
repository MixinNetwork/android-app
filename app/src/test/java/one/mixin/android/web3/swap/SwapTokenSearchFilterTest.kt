package one.mixin.android.web3.swap

import one.mixin.android.Constants
import one.mixin.android.api.response.web3.SwapChain
import one.mixin.android.api.response.web3.SwapToken
import one.mixin.android.api.response.web3.sortByKeywordAndBalance
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.db.web3.vo.isWeb3SwapSupported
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
    fun tronTrxAndTrc20AreIncludedWhenWalletHasTronAddressAndTrc10IsExcluded() {
        val trx = token(Constants.ChainId.TRON_CHAIN_ID, Constants.ChainId.TRON_CHAIN_ID, address = "trx")
        val trc20Usdt = token("usdt-trc20", Constants.ChainId.TRON_CHAIN_ID, address = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t")
        val trc10Btt = token("btt-trc10", Constants.ChainId.TRON_CHAIN_ID, address = "1002000")
        val invalidTron = token("unknown-tron", Constants.ChainId.TRON_CHAIN_ID, address = "")

        val result = filterSwapTokensByWalletChains(
            tokens = listOf(trx, trc20Usdt, trc10Btt, invalidTron),
            addressChainIds = setOf(Constants.ChainId.TRON_CHAIN_ID),
            inMixin = false,
        )

        assertEquals(listOf(trx.assetId, trc20Usdt.assetId), result.map { it.assetId })
    }

    @Test
    fun tronTokensAreExcludedWhenWalletHasNoTronAddress() {
        val trx = token(Constants.ChainId.TRON_CHAIN_ID, Constants.ChainId.TRON_CHAIN_ID, address = "trx")
        val trc20Usdt = token("usdt-trc20", Constants.ChainId.TRON_CHAIN_ID, address = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t")
        val eth = token("eth", Constants.ChainId.ETHEREUM_CHAIN_ID, address = "0x0000000000000000000000000000000000000000")

        assertFalse(
            isSwapSearchChainAvailable(
                chainId = Constants.ChainId.TRON_CHAIN_ID,
                addressChainIds = setOf(Constants.ChainId.ETHEREUM_CHAIN_ID, Constants.ChainId.SOLANA_CHAIN_ID),
            ),
        )
        assertTrue(
            isSwapSearchChainAvailable(
                chainId = Constants.ChainId.TRON_CHAIN_ID,
                addressChainIds = setOf(Constants.ChainId.TRON_CHAIN_ID),
            ),
        )

        val result = filterSwapTokensByWalletChains(
            tokens = listOf(trx, trc20Usdt, eth),
            addressChainIds = setOf(Constants.ChainId.ETHEREUM_CHAIN_ID, Constants.ChainId.SOLANA_CHAIN_ID),
            inMixin = false,
        )

        assertEquals(listOf(eth.assetId), result.map { it.assetId })
    }

    @Test
    fun tronTokensAreExcludedWhenWalletHasNoAddresses() {
        val trx = token(Constants.ChainId.TRON_CHAIN_ID, Constants.ChainId.TRON_CHAIN_ID, address = "trx")
        val eth = token("eth", Constants.ChainId.ETHEREUM_CHAIN_ID)

        assertEquals(listOf(eth), filterSwapTokensByWalletChains(listOf(trx, eth), addressChainIds = null, inMixin = false))
    }

    @Test
    fun privacyWalletKeepsAllTronTokensIncludingTrc10() {
        val trx = token(Constants.ChainId.TRON_CHAIN_ID, Constants.ChainId.TRON_CHAIN_ID, address = "trx")
        val trc20Usdt = token("usdt-trc20", Constants.ChainId.TRON_CHAIN_ID, address = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t")
        val trc10Btt = token("btt-trc10", Constants.ChainId.TRON_CHAIN_ID, address = "1002000")

        val result = filterSwapTokensByWalletChains(
            tokens = listOf(trx, trc20Usdt, trc10Btt),
            addressChainIds = null,
            inMixin = true,
        )

        assertEquals(listOf(trx.assetId, trc20Usdt.assetId, trc10Btt.assetId), result.map { it.assetId })
    }

    @Test
    fun tokenLevelWeb3SwapSupportAllowsTrxAndTrc20AndExcludesTrc10() {
        val trxSwap = token(Constants.ChainId.TRON_CHAIN_ID, Constants.ChainId.TRON_CHAIN_ID, address = "trx")
        val trc20Swap = token("usdt-trc20", Constants.ChainId.TRON_CHAIN_ID, address = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t")
        val trc10Swap = token("btt-trc10", Constants.ChainId.TRON_CHAIN_ID, address = "1002000")
        val invalidSwap = token("unknown-tron", Constants.ChainId.TRON_CHAIN_ID, address = "invalid")

        assertTrue(trxSwap.isWeb3SwapSupported())
        assertTrue(trc20Swap.isWeb3SwapSupported())
        assertFalse(trc10Swap.isWeb3SwapSupported())
        assertFalse(invalidSwap.isWeb3SwapSupported())

        val trxLocal = web3Token(Constants.ChainId.TRON_CHAIN_ID, Constants.ChainId.TRON_CHAIN_ID, assetKey = "trx")
        val trc20Local = web3Token("usdt-trc20", Constants.ChainId.TRON_CHAIN_ID, assetKey = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t")
        val trc10Local = web3Token("btt-trc10", Constants.ChainId.TRON_CHAIN_ID, assetKey = "1002000")
        val invalidLocal = web3Token("unknown-tron", Constants.ChainId.TRON_CHAIN_ID, assetKey = "")

        assertTrue(trxLocal.isWeb3SwapSupported())
        assertTrue(trc20Local.isWeb3SwapSupported())
        assertFalse(trc10Local.isWeb3SwapSupported())
        assertFalse(invalidLocal.isWeb3SwapSupported())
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

    private fun token(assetId: String, chainId: String, address: String = "") =
        SwapToken(
            walletId = "wallet",
            address = address,
            assetId = assetId,
            decimals = 8,
            name = assetId,
            symbol = assetId,
            icon = "",
            chain = SwapChain(chainId, chainId, chainId, ""),
        )

    private fun web3Token(assetId: String, chainId: String, assetKey: String) =
        Web3TokenItem(
            walletId = "wallet",
            assetId = assetId,
            chainId = chainId,
            name = assetId,
            assetKey = assetKey,
            symbol = assetId,
            iconUrl = "",
            precision = 6,
            balance = "10",
            priceUsd = "1",
            changeUsd = "0",
            chainIcon = null,
            chainName = "TRON",
            chainSymbol = "TRX",
            hidden = false,
            level = 0,
        )
}
