package one.mixin.android.web3.receive

import one.mixin.android.Constants
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.ui.wallet.components.isWeb3RecentTokenChain
import one.mixin.android.vo.safe.TokenItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Web3RecentTokenSelectionTest {
    @Test
    fun pearlIsVisibleInWeb3RecentTokens() {
        assertTrue(isWeb3RecentTokenChain(Constants.ChainId.PEARL_CHAIN_ID))
    }

    @Test
    fun pearlRecentTokenClickUsesMainListSelectionPath() {
        assertTrue(
            shouldHandleRecentTokenClick(
                Web3TokenListBottomSheetDialogFragment.TYPE_FROM_SEND,
                Constants.ChainId.PEARL_CHAIN_ID,
            )
        )
    }

    @Test
    fun unsupportedSendRecentTokenRemainsGuarded() {
        assertFalse(
            shouldHandleRecentTokenClick(
                Web3TokenListBottomSheetDialogFragment.TYPE_FROM_SEND,
                "unsupported-chain",
            )
        )
    }

    @Test
    fun remoteTronTokenRequiresTronAddressAndExcludesTrc10() {
        val tron = Constants.ChainId.TRON_CHAIN_ID
        val usdtTrc20 = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
        assertFalse(shouldIncludeRemoteWeb3Token(tron, tron, "", hasLitecoinAddress = false, hasTronAddress = false))
        assertFalse(shouldIncludeRemoteWeb3Token(tron, "usdt-id", usdtTrc20, hasLitecoinAddress = false, hasTronAddress = false))
        assertFalse(shouldIncludeRemoteWeb3Token(tron, "trc10-id", "1002000", hasLitecoinAddress = false, hasTronAddress = false))

        assertTrue(shouldIncludeRemoteWeb3Token(tron, tron, "", hasLitecoinAddress = false, hasTronAddress = true))
        assertTrue(shouldIncludeRemoteWeb3Token(tron, "usdt-id", usdtTrc20, hasLitecoinAddress = false, hasTronAddress = true))
        assertFalse(shouldIncludeRemoteWeb3Token(tron, "trc10-id", "1002000", hasLitecoinAddress = false, hasTronAddress = true))
        assertFalse(shouldIncludeRemoteWeb3Token(tron, "unknown-id", "not-a-valid-key", hasLitecoinAddress = false, hasTronAddress = true))
    }

    @Test
    fun remoteSearchMergePreservesLocalSpamLevelWhenRemoteLevelIsUnknown() {
        val remoteUnknown = remoteTokenItem(level = Constants.AssetLevel.UNKNOWN)
        val localVisibleSpam = localWeb3TokenItem(hidden = false, level = Constants.AssetLevel.SPAM)

        val merged = assertNotNull(mergeRemoteWeb3SearchToken("wallet-1", remoteUnknown, localVisibleSpam))
        assertEquals(Constants.AssetLevel.SPAM, merged.level)

        val remoteVerified = remoteTokenItem(level = Constants.AssetLevel.VERIFIED)
        val upgraded = assertNotNull(mergeRemoteWeb3SearchToken("wallet-1", remoteVerified, localVisibleSpam))
        assertEquals(Constants.AssetLevel.VERIFIED, upgraded.level)

        val localHiddenSpam = localWeb3TokenItem(hidden = true, level = Constants.AssetLevel.SPAM)
        assertNull(mergeRemoteWeb3SearchToken("wallet-1", remoteUnknown, localHiddenSpam))

        val remoteMissing = remoteTokenItem(level = null)
        val fallback = assertNotNull(mergeRemoteWeb3SearchToken("wallet-1", remoteMissing, null))
        assertEquals(Constants.AssetLevel.UNKNOWN, fallback.level)
    }

    private fun remoteTokenItem(level: Int?) =
        TokenItem(
            assetId = "spam-asset",
            symbol = "SPAM",
            name = "Spam Token",
            iconUrl = "",
            balance = "0",
            priceBtc = "0",
            priceUsd = "0",
            chainId = Constants.ChainId.ETHEREUM_CHAIN_ID,
            changeUsd = "0",
            changeBtc = "0",
            hidden = false,
            confirmations = 1,
            chainIconUrl = null,
            chainSymbol = "ETH",
            chainName = "Ethereum",
            assetKey = "0xspam",
            dust = null,
            withdrawalMemoPossibility = null,
            collectionHash = null,
            level = level,
            precision = 18,
        )

    private fun localWeb3TokenItem(hidden: Boolean?, level: Int) =
        Web3TokenItem(
            walletId = "wallet-1",
            assetId = "spam-asset",
            chainId = Constants.ChainId.ETHEREUM_CHAIN_ID,
            name = "Spam Token",
            assetKey = "0xspam",
            symbol = "SPAM",
            iconUrl = "",
            precision = 18,
            kernelAssetId = "",
            balance = "10",
            priceUsd = "0",
            changeUsd = "0",
            chainIcon = null,
            chainName = "Ethereum",
            chainSymbol = "ETH",
            hidden = hidden,
            level = level,
        )
}
