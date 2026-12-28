package one.mixin.android.ui.wallet.components

import one.mixin.android.vo.WalletCategory
import org.junit.Assert.assertEquals
import org.junit.Test

class WalletDestinationTest {
    @Test
    fun classicWalletCategoryCreatesClassicDestination() {
        assertEquals(
            WalletDestination.Classic("wallet-id"),
            walletDestinationForWallet("wallet-id", WalletCategory.CLASSIC.value),
        )
    }

    @Test
    fun importedWalletCategoryCreatesImportDestination() {
        assertEquals(
            WalletDestination.Import("wallet-id", WalletCategory.IMPORTED_MNEMONIC.value),
            walletDestinationForWallet("wallet-id", WalletCategory.IMPORTED_MNEMONIC.value),
        )
    }

    @Test
    fun watchWalletCategoryCreatesWatchDestination() {
        assertEquals(
            WalletDestination.Watch("wallet-id", WalletCategory.WATCH_ADDRESS.value),
            walletDestinationForWallet("wallet-id", WalletCategory.WATCH_ADDRESS.value),
        )
    }

    @Test
    fun walletDestinationJsonRoundTripsImportDestination() {
        val destination = WalletDestination.Import("wallet-id", WalletCategory.IMPORTED_MNEMONIC.value)

        assertEquals(
            destination,
            walletDestinationFromJson(walletDestinationToJson(destination)),
        )
    }

    @Test
    fun classicDestinationHasClassicSignerTarget() {
        assertEquals(
            WalletSignerTarget("classic-id", WalletCategory.CLASSIC.value),
            WalletDestination.Classic("classic-id").signerTarget(),
        )
    }

    @Test
    fun importedMnemonicDestinationKeepsItsSignerCategory() {
        assertEquals(
            WalletSignerTarget("imported-id", WalletCategory.IMPORTED_MNEMONIC.value),
            WalletDestination.Import("imported-id", WalletCategory.IMPORTED_MNEMONIC.value).signerTarget(),
        )
    }

    @Test
    fun nonSigningDestinationsHaveNoSignerTarget() {
        assertEquals(null, WalletDestination.Privacy.signerTarget())
        assertEquals(null, WalletDestination.Watch("watch-id", WalletCategory.WATCH_ADDRESS.value).signerTarget())
        assertEquals(null, WalletDestination.Safe("safe-id", true, null, null).signerTarget())
    }

    @Test
    fun restoredWalletDestinationPrefersSavedAndPersistedOverStaleArguments() {
        val staleClassic = walletDestinationToJson(WalletDestination.Classic("classic-1"))
        val privacy = walletDestinationToJson(WalletDestination.Privacy)
        val classic2 = walletDestinationToJson(WalletDestination.Classic("classic-2"))

        assertEquals(
            WalletDestination.Privacy,
            resolveWalletDestination(
                hasSavedState = true,
                currentDestination = null,
                savedDestinationJson = privacy,
                persistedDestinationJson = classic2,
                argumentDestinationJson = staleClassic,
            ),
        )
        assertEquals(
            WalletDestination.Classic("classic-2"),
            resolveWalletDestination(
                hasSavedState = true,
                currentDestination = null,
                savedDestinationJson = null,
                persistedDestinationJson = classic2,
                argumentDestinationJson = staleClassic,
            ),
        )
    }

    @Test
    fun freshWalletDestinationPrefersArgumentAndViewRecreationKeepsCurrent() {
        val classic = WalletDestination.Classic("classic-1")
        val classicJson = walletDestinationToJson(classic)
        val privacyJson = walletDestinationToJson(WalletDestination.Privacy)

        assertEquals(
            classic,
            resolveWalletDestination(
                hasSavedState = false,
                currentDestination = null,
                savedDestinationJson = null,
                persistedDestinationJson = privacyJson,
                argumentDestinationJson = classicJson,
            ),
        )
        assertEquals(
            classic,
            resolveWalletDestination(
                hasSavedState = true,
                currentDestination = classic,
                savedDestinationJson = privacyJson,
                persistedDestinationJson = privacyJson,
                argumentDestinationJson = privacyJson,
            ),
        )
        assertEquals(
            WalletDestination.Privacy,
            resolveWalletDestination(
                hasSavedState = false,
                currentDestination = null,
                savedDestinationJson = null,
                persistedDestinationJson = "invalid-json",
                argumentDestinationJson = null,
            ),
        )
    }
}
