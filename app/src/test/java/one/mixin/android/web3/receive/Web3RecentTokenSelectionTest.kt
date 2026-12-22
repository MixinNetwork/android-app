package one.mixin.android.web3.receive

import one.mixin.android.Constants
import one.mixin.android.ui.wallet.components.isWeb3RecentTokenChain
import kotlin.test.Test
import kotlin.test.assertFalse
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
}
