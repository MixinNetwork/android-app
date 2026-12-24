package one.mixin.android.ui.wallet

import one.mixin.android.Constants
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TronAmountPrecisionTest {
    @Test
    fun limitsOnlyTronAmountsToTokenPrecision() {
        val tron = Constants.ChainId.TRON_CHAIN_ID
        for (amount in listOf("1234567", "1.", "1.123456")) {
            assertFalse(exceedsTronPrecision(tron, 6, amount))
        }
        assertTrue(exceedsTronPrecision(tron, 6, "1.1234567"))
        assertFalse(exceedsTronPrecision(tron, 18, "1.1234567"))
        assertTrue(exceedsTronPrecision(tron, 0, "1.1"))
        for (chainId in listOf(Constants.ChainId.ETHEREUM_CHAIN_ID, Constants.ChainId.SOLANA_CHAIN_ID)) {
            assertFalse(exceedsTronPrecision(chainId, 6, "1.1234567"))
        }
    }
}
