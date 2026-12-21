package one.mixin.android.tip.wc

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.db.WalletDatabase
import one.mixin.android.db.web3.vo.Web3Address
import one.mixin.android.db.web3.vo.Web3Wallet
import one.mixin.android.tip.wc.internal.Chain
import one.mixin.android.vo.WalletCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WalletConnectLegacyAccountTest {
    @Test
    fun accountLookupReturnsEveryOwnerAndRespectsTheNetworkAddressFormat() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, WalletDatabase::class.java)
            .setDriver(AndroidSQLiteDriver()).allowMainThreadQueries().build()
        try {
            val addresses = db.web3AddressDao()
            for (id in listOf("a", "b")) {
                db.web3WalletDao().insertSuspend(Web3Wallet(id, WalletCategory.CLASSIC.value, id, "", ""))
                addresses.insertSuspend(Web3Address("$id-eth", id, Chain.Ethereum.assetId, "0xAbCd", null, ""))
            }
            addresses.insertSuspend(Web3Address("a-sol", "a", Chain.Solana.assetId, "AbCd", null, ""))
            assertEquals(setOf("a", "b"), addresses.walletIdsForDappAccount("0xabcd", Constants.Web3EvmChainIds, true).toSet())
            assertEquals(listOf("a"), addresses.walletIdsForDappAccount("AbCd", listOf(Chain.Solana.assetId), false))
            assertTrue(addresses.walletIdsForDappAccount("abcd", listOf(Chain.Solana.assetId), false).isEmpty())
            assertTrue(addresses.walletIdsForDappAccount("AbCd", Constants.Web3EvmChainIds, true).isEmpty())
        } finally {
            db.close()
        }
    }
}
