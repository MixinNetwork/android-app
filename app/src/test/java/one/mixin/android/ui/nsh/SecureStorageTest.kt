package one.mixin.android.ui.nsh

import org.junit.Assert.assertEquals
import org.junit.Test

class SecureStorageTest {
    @Test
    fun aliasesIsolateAccountsModulesWalletsAndKeys() {
        val owner = Owner("user", "wallet", "0xAB", "Alice", "classic", "m/44'/60'/0'/0/0")
        val alias = storageAlias("perps", owner, "agent.testnet")
        val aliases = setOf(
            alias,
            storageAlias("other", owner, "agent.testnet"),
            storageAlias("perps", owner.copy(user = "other"), "agent.testnet"),
            storageAlias("perps", owner.copy(wallet = "other"), "agent.testnet"),
            storageAlias("perps", owner.copy(address = "0xCD"), "agent.testnet"),
            storageAlias("perps", owner, "agent.mainnet"),
        )
        assertEquals(6, aliases.size)
        assertEquals(alias, storageAlias("perps", owner.copy(name = "renamed", address = "0xab"), "agent.testnet"))
    }
}
