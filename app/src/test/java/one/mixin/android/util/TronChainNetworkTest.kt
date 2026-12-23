package one.mixin.android.util

import one.mixin.android.Constants
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.db.web3.vo.isTransferSupported
import one.mixin.android.web3.ChainType
import one.mixin.android.web3.Web3ChainId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TronChainNetworkTest {
    private val tronChainId = Constants.ChainId.TRON_CHAIN_ID
    private val usdtTrc20Contract = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"

    @Test
    fun numericTronIdDoesNotFallBackToSolanaOrEip155() {
        assertEquals(ChainType.tron, Web3ChainId.getChainType(195))
        assertEquals(tronChainId, Web3ChainId.getChain(195).getWeb3ChainId())
        assertFalse(195 in Web3ChainId.eip155ChainIds)
    }

    @Test
    fun distinguishesNativeTrxTrc10AndTrc20() {
        assertEquals(TronTokenType.NATIVE_TRX, resolveTronTokenType(tronChainId, tronChainId, ""))
        assertEquals(TronTokenType.NATIVE_TRX, resolveTronTokenType(tronChainId, tronChainId, "trx"))
        assertEquals(TronTokenType.TRC10, resolveTronTokenType("trc10-id", tronChainId, "1002000"))
        assertEquals(TronTokenType.TRC20, resolveTronTokenType(Constants.AssetId.USDT_ASSET_TRC_ID, tronChainId, usdtTrc20Contract))
        assertNull(resolveTronTokenType("unknown", tronChainId, "asset-key"))
        assertNull(resolveTronTokenType("unknown", tronChainId, ""))
        assertNull(resolveTronTokenType("unknown", Constants.ChainId.ETHEREUM_CHAIN_ID, usdtTrc20Contract))
    }

    @Test
    fun formatsTronNetworkAndChainNamesWithoutMislabelingNativeTrx() {
        assertNull(getChainNetwork(tronChainId, tronChainId, ""))
        assertEquals("TRC-10", getChainNetwork("trc10-id", tronChainId, "1002000"))
        assertEquals("TRC-20", getChainNetwork(Constants.AssetId.USDT_ASSET_TRC_ID, tronChainId, usdtTrc20Contract))
        assertNull(getChainNetwork("unknown", tronChainId, "asset-key"))

        assertEquals("TRON", getChainName(tronChainId, null, "", tronChainId))
        assertEquals("Tron", getChainName(tronChainId, "Tron", "trx", tronChainId))
        assertEquals("TRON (TRC-10)", getChainName(tronChainId, null, "1002000", "trc10-id"))
        assertEquals("TRON (TRC-20)", getChainName(tronChainId, null, usdtTrc20Contract, Constants.AssetId.USDT_ASSET_TRC_ID))
        assertEquals("TRON", getChainName(tronChainId, null, "asset-key", "unknown"))
        assertEquals("TRON", getChainName(tronChainId, null, "asset-key"))
    }

    @Test
    fun web3TokenDisplayNameFallsBackToTron() {
        val token = tronToken(assetId = tronChainId, assetKey = "")
        assertEquals("TRON", token.getChainDisplayName())
    }

    @Test
    fun transferSupportAllowsNativeTrxAndTrc20ButBlocksTrc10() {
        assertTrue(tronToken(assetId = tronChainId, assetKey = tronChainId).isTransferSupported())
        assertTrue(tronToken(assetId = Constants.AssetId.USDT_ASSET_TRC_ID, assetKey = usdtTrc20Contract).isTransferSupported())
        assertFalse(tronToken(assetId = "trc10-id", assetKey = "1002000").isTransferSupported())
        assertFalse(tronToken(assetId = "unknown", assetKey = "asset-key").isTransferSupported())
    }

    private fun tronToken(assetId: String, assetKey: String) = Web3TokenItem(
        walletId = "wallet",
        assetId = assetId,
        chainId = tronChainId,
        name = "TRON",
        assetKey = assetKey,
        symbol = "TRX",
        iconUrl = "",
        precision = 6,
        balance = "0",
        priceUsd = "0",
        changeUsd = "0",
        chainIcon = null,
        chainName = null,
        chainSymbol = "TRX",
        hidden = false,
        level = 0,
    )
}
