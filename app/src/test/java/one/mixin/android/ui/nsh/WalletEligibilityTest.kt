package one.mixin.android.ui.nsh

import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.vo.WalletCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WalletEligibilityTest {
    private val address = "0x" + "ab".repeat(20)

    private fun wallet(category: WalletCategory, local: Boolean = true) =
        WalletItem("id", category.value, "name", "", "", null, null, null, null).apply {
            hasLocalPrivateKey = local
        }

    @Test
    fun acceptsClassicAndLocallyImportedEvmWallets() = runBlocking {
        for (category in listOf(WalletCategory.CLASSIC, WalletCategory.IMPORTED_MNEMONIC, WalletCategory.IMPORTED_PRIVATE_KEY)) {
            val result = wallet(category).signableEvmAddress { id, chain ->
                assertEquals("id", id)
                assertEquals(Constants.ChainId.ETHEREUM_CHAIN_ID, chain)
                address
            }
            assertEquals(address, result)
        }
    }

    @Test
    fun excludesUnavailableKeysAndMissingOrInvalidEvmAddresses() = runBlocking {
        for (category in WalletCategory.entries.filterNot { it == WalletCategory.CLASSIC }) {
            assertNull(wallet(category, local = false).signableEvmAddress { _, _ -> address })
        }
        for (destination in listOf(null, ZERO_ADDRESS, "invalid")) {
            assertNull(wallet(WalletCategory.IMPORTED_PRIVATE_KEY).signableEvmAddress { _, _ -> destination })
        }
    }
}
