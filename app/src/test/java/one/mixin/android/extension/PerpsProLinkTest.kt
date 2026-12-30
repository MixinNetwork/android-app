package one.mixin.android.extension

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.fragment.app.FragmentController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistryController
import com.longbridge.nsh.NshView
import java.time.Duration
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.MixinApplication
import one.mixin.android.db.WalletDatabase
import one.mixin.android.db.web3.vo.Web3Address
import one.mixin.android.db.web3.vo.Web3Wallet
import one.mixin.android.session.Session
import one.mixin.android.ui.nsh.NetworkHost
import one.mixin.android.ui.nsh.NshActivity
import one.mixin.android.ui.wallet.WalletSecurityActivity
import one.mixin.android.ui.wallet.components.WalletDestination
import one.mixin.android.ui.wallet.components.walletDestinationFromJson
import one.mixin.android.ui.wallet.components.walletDestinationToJson
import one.mixin.android.vo.Account
import one.mixin.android.vo.WalletCategory
import one.mixin.android.web3.js.Web3Signer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PerpsProLinkTest {
    private var previousAccount: Account? = null
    private var previousContext: Context? = null
    private lateinit var appContext: Application
    private lateinit var hostActivity: Activity
    private lateinit var walletDb: WalletDatabase

    @Before
    fun setUp() = runBlocking {
        previousAccount = ReflectionHelpers.getField(Session, "self")
        previousContext = ReflectionHelpers.getStaticField(MixinApplication::class.java, "appContext")
        appContext = ApplicationProvider.getApplicationContext()
        MixinApplication.appContext = appContext
        appContext.defaultSharedPreferences.edit().clear().commit()
        hostActivity = Robolectric.buildActivity(Activity::class.java).setup().get()

        val account = mock(Account::class.java).apply {
            `when`(identityNumber).thenReturn("100001")
        }
        ReflectionHelpers.setField(Session, "self", account)
        walletDb = WalletDatabase.getDatabase(appContext, "100001")
        clearWallets()
        Web3Signer.setWallet("", WalletCategory.CLASSIC.value) { emptyList() }
    }

    @After
    fun tearDown() = runBlocking {
        setOpened()
        NshActivity.onPageCreated()
        clearWallets()
        Web3Signer.setWallet("", WalletCategory.CLASSIC.value) { emptyList() }
        appContext.defaultSharedPreferences.edit().clear().commit()
        ReflectionHelpers.setField(Session, "self", previousAccount)
        ReflectionHelpers.setStaticField(MixinApplication::class.java, "appContext", previousContext)
    }

    private suspend fun clearWallets() {
        val wallets = walletDb.web3WalletDao().getAllWallets()
        wallets.forEach { wallet ->
            walletDb.web3AddressDao().deleteByWalletId(wallet.id)
            walletDb.web3WalletDao().deleteWallet(wallet.id)
        }
    }

    @Test
    fun perpsProLinksOpenNshWithEarliestClassicWalletAndKeepSelectedWallet() = runBlocking {
        val importedWallet = Web3Wallet(
            id = "imported-earliest",
            category = WalletCategory.IMPORTED_MNEMONIC.value,
            name = "Imported",
            createdAt = "2026-01-01T00:00:00Z",
            updatedAt = "2026-01-01T00:00:00Z",
        )
        val firstClassicWallet = Web3Wallet(
            id = "classic-first",
            category = WalletCategory.CLASSIC.value,
            name = "Classic 1",
            createdAt = "2026-01-02T00:00:00Z",
            updatedAt = "2026-01-02T00:00:00Z",
        )
        val secondClassicWallet = Web3Wallet(
            id = "classic-second",
            category = WalletCategory.CLASSIC.value,
            name = "Classic 2",
            createdAt = "2026-01-03T00:00:00Z",
            updatedAt = "2026-01-03T00:00:00Z",
        )
        walletDb.web3WalletDao().insertListSuspend(listOf(importedWallet, firstClassicWallet, secondClassicWallet))

        val importedAddress = Web3Address(
            addressId = "addr-imported",
            walletId = importedWallet.id,
            chainId = Constants.ChainId.ETHEREUM_CHAIN_ID,
            destination = "0x1111111111111111111111111111111111111111",
            path = "m/44'/60'/0'/0/0",
            createdAt = "2026-01-01T00:00:00Z",
        )
        val firstClassicAddress = Web3Address(
            addressId = "addr-classic-1",
            walletId = firstClassicWallet.id,
            chainId = Constants.ChainId.ETHEREUM_CHAIN_ID,
            destination = "0x2222222222222222222222222222222222222222",
            path = "m/44'/60'/0'/0/0",
            createdAt = "2026-01-02T00:00:00Z",
        )
        val secondClassicAddress = Web3Address(
            addressId = "addr-classic-2",
            walletId = secondClassicWallet.id,
            chainId = Constants.ChainId.ETHEREUM_CHAIN_ID,
            destination = "0x3333333333333333333333333333333333333333",
            path = "m/44'/60'/0'/0/0",
            createdAt = "2026-01-03T00:00:00Z",
        )
        walletDb.web3AddressDao().insertListSuspend(listOf(importedAddress, firstClassicAddress, secondClassicAddress))

        val marketId = "e015f42e-b0ff-38e7-87b1-7e8d46fea119"
        val links = listOf(
            "https://mixin.one/trade?type=perps-pro" to null,
            "mixin://mixin.one/trade?type=perps-pro" to null,
            "https://mixin.one/trade?type=perps-pro&market=$marketId" to marketId,
            "https://mixin.one/trade?type=perps-pro&market=invalid" to null,
        )
        for ((link, expectedMarketId) in links) {
            expireLaunch()
            Web3Signer.setWallet(importedWallet.id, importedWallet.category) { listOf(importedAddress) }
            appContext.defaultSharedPreferences.putString(
                Constants.Account.PREF_USED_WALLET,
                walletDestinationToJson(WalletDestination.Import(importedWallet.id, importedWallet.category)),
            )

            assertTrue(link.openLocalMixinTradeAction(hostActivity))

            val intent = shadowOf(hostActivity).nextStartedActivity
            assertEquals(NshActivity::class.java.name, intent.component?.className)
            assertEquals(firstClassicWallet.id, intent.getStringExtra("wallet_id"))
            assertEquals(expectedMarketId, intent.getStringExtra("market_id"))
            // The page signs with its own wallet, so opening it must not change what the app and dapps see.
            assertEquals(importedWallet.id, Web3Signer.currentWalletIdSnapshot())
            assertEquals(importedAddress.destination, Web3Signer.evmAddress)
            assertEquals(
                WalletDestination.Import(importedWallet.id, importedWallet.category),
                appContext.defaultSharedPreferences.getString(Constants.Account.PREF_USED_WALLET, null)
                    ?.let(::walletDestinationFromJson),
            )
        }
    }

    @Test
    fun perpsProLinkDoesNotStartNshWithoutClassicWallet() = runBlocking {
        val importedWallet = Web3Wallet(
            id = "imported-only",
            category = WalletCategory.IMPORTED_MNEMONIC.value,
            name = "Imported",
            createdAt = "2026-01-01T00:00:00Z",
            updatedAt = "2026-01-01T00:00:00Z",
        )
        walletDb.web3WalletDao().insertSuspend(importedWallet)
        val importedAddress = Web3Address(
            addressId = "addr-imported",
            walletId = importedWallet.id,
            chainId = Constants.ChainId.ETHEREUM_CHAIN_ID,
            destination = "0x1111111111111111111111111111111111111111",
            path = "m/44'/60'/0'/0/0",
            createdAt = "2026-01-01T00:00:00Z",
        )
        walletDb.web3AddressDao().insertSuspend(importedAddress)

        val previousDest = WalletDestination.Import(importedWallet.id, importedWallet.category)
        Web3Signer.setWallet(importedWallet.id, importedWallet.category) { listOf(importedAddress) }
        appContext.defaultSharedPreferences.putString(
            Constants.Account.PREF_USED_WALLET,
            walletDestinationToJson(previousDest),
        )

        assertTrue("https://mixin.one/trade?type=perps-pro".openLocalMixinTradeAction(hostActivity))
        val httpsCreateIntent = shadowOf(hostActivity).nextStartedActivity
        assertEquals(WalletSecurityActivity::class.java.name, httpsCreateIntent.component?.className)
        assertEquals(WalletSecurityActivity.Mode.CREATE_WALLET.ordinal, httpsCreateIntent.getIntExtra(WalletSecurityActivity.EXTRA_MODE, -1))
        assertNull(shadowOf(hostActivity).nextStartedActivity)

        expireLaunch()
        assertTrue("mixin://mixin.one/trade?type=perps-pro".openLocalMixinTradeAction(hostActivity))
        val mixinCreateIntent = shadowOf(hostActivity).nextStartedActivity
        assertEquals(WalletSecurityActivity::class.java.name, mixinCreateIntent.component?.className)
        assertEquals(WalletSecurityActivity.Mode.CREATE_WALLET.ordinal, mixinCreateIntent.getIntExtra(WalletSecurityActivity.EXTRA_MODE, -1))
        assertNull(shadowOf(hostActivity).nextStartedActivity)

        assertEquals(importedWallet.id, Web3Signer.currentWalletIdSnapshot())
        assertEquals(
            previousDest,
            appContext.defaultSharedPreferences.getString(Constants.Account.PREF_USED_WALLET, null)
                ?.let(::walletDestinationFromJson),
        )
    }

    @Test
    fun perpsProLinkDoesNotStartNshWhenClassicWalletHasNoSignableEvmAddress() = runBlocking {
        val classicWallet = Web3Wallet(
            id = "classic-no-evm",
            category = WalletCategory.CLASSIC.value,
            name = "Classic",
            createdAt = "2026-01-02T00:00:00Z",
            updatedAt = "2026-01-02T00:00:00Z",
        )
        walletDb.web3WalletDao().insertSuspend(classicWallet)
        val solanaAddress = Web3Address(
            addressId = "addr-solana",
            walletId = classicWallet.id,
            chainId = Constants.ChainId.SOLANA_CHAIN_ID,
            destination = "So11111111111111111111111111111111111111112",
            path = "m/44'/501'/0'/0'",
            createdAt = "2026-01-02T00:00:00Z",
        )
        walletDb.web3AddressDao().insertSuspend(solanaAddress)

        val previousDest = WalletDestination.Privacy
        Web3Signer.setWallet(classicWallet.id, classicWallet.category) { listOf(solanaAddress) }
        appContext.defaultSharedPreferences.putString(
            Constants.Account.PREF_USED_WALLET,
            walletDestinationToJson(previousDest),
        )

        assertFalse("https://mixin.one/trade?type=perps-pro".openLocalMixinTradeAction(hostActivity))
        assertNull(shadowOf(hostActivity).nextStartedActivity)
        assertEquals(classicWallet.id, Web3Signer.currentWalletIdSnapshot())
        assertEquals(
            previousDest,
            appContext.defaultSharedPreferences.getString(Constants.Account.PREF_USED_WALLET, null)
                ?.let(::walletDestinationFromJson),
        )
    }

    @Test
    fun perpsProLinkFromNshActivityDoesNothingAndKeepsCurrentWallet() = runBlocking {
        val importedWallet = Web3Wallet(
            id = "imported-active",
            category = WalletCategory.IMPORTED_MNEMONIC.value,
            name = "Imported",
            createdAt = "2026-01-01T00:00:00Z",
            updatedAt = "2026-01-01T00:00:00Z",
        )
        val classicWallet = Web3Wallet(
            id = "classic-first",
            category = WalletCategory.CLASSIC.value,
            name = "Classic 1",
            createdAt = "2026-01-02T00:00:00Z",
            updatedAt = "2026-01-02T00:00:00Z",
        )
        walletDb.web3WalletDao().insertListSuspend(listOf(importedWallet, classicWallet))

        val importedAddress = Web3Address(
            addressId = "addr-imported",
            walletId = importedWallet.id,
            chainId = Constants.ChainId.ETHEREUM_CHAIN_ID,
            destination = "0x1111111111111111111111111111111111111111",
            path = "m/44'/60'/0'/0/0",
            createdAt = "2026-01-01T00:00:00Z",
        )
        val classicAddress = Web3Address(
            addressId = "addr-classic",
            walletId = classicWallet.id,
            chainId = Constants.ChainId.ETHEREUM_CHAIN_ID,
            destination = "0x2222222222222222222222222222222222222222",
            path = "m/44'/60'/0'/0/0",
            createdAt = "2026-01-02T00:00:00Z",
        )
        walletDb.web3AddressDao().insertListSuspend(listOf(importedAddress, classicAddress))

        val previousDest = WalletDestination.Import(importedWallet.id, importedWallet.category)
        Web3Signer.setWallet(importedWallet.id, importedWallet.category) { listOf(importedAddress) }
        appContext.defaultSharedPreferences.putString(
            Constants.Account.PREF_USED_WALLET,
            walletDestinationToJson(previousDest),
        )

        val nshActivity = Robolectric.buildActivity(NshActivity::class.java).get()
        setOpened(nshActivity)
        assertTrue("https://mixin.one/trade?type=perps-pro".openLocalMixinTradeAction(hostActivity))
        assertNull(shadowOf(hostActivity).nextStartedActivity)
        assertEquals(importedWallet.id, Web3Signer.currentWalletIdSnapshot())
        assertEquals(
            previousDest,
            appContext.defaultSharedPreferences.getString(Constants.Account.PREF_USED_WALLET, null)
                ?.let(::walletDestinationFromJson),
        )

        nshActivity.finish()
        assertTrue("https://mixin.one/trade?type=perps-pro".openLocalMixinTradeAction(hostActivity))
        val intent = shadowOf(hostActivity).nextStartedActivity
        assertEquals(NshActivity::class.java.name, intent.component?.className)
        assertEquals(classicWallet.id, intent.getStringExtra("wallet_id"))
        assertEquals(importedWallet.id, Web3Signer.currentWalletIdSnapshot())
        assertEquals(importedAddress.destination, Web3Signer.evmAddress)
        assertEquals(
            previousDest,
            appContext.defaultSharedPreferences.getString(Constants.Account.PREF_USED_WALLET, null)
                ?.let(::walletDestinationFromJson),
        )
    }

    @Test
    fun perpsProLinkFromNonActivityContextAddsNewTaskFlag() = runBlocking {
        insertClassicWallet()

        val nonActivityContext = ContextWrapper(appContext)
        assertTrue(perpsProLink.openLocalMixinTradeAction(nonActivityContext))
        val intent = shadowOf(appContext).nextStartedActivity
        assertEquals(NshActivity::class.java.name, intent.component?.className)
        assertEquals("classic", intent.getStringExtra("wallet_id"))
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun quickPerpsProLinksOpenOnePageAndRecoverWhenItIsNeverCreated() = runBlocking {
        insertClassicWallet()

        assertEquals(listOf(true, true), List(2) { async { perpsProLink.openLocalMixinTradeAction(hostActivity) } }.awaitAll())
        assertEquals(NshActivity::class.java.name, shadowOf(hostActivity).nextStartedActivity.component?.className)
        assertNull(shadowOf(hostActivity).nextStartedActivity)

        Web3Signer.setWallet("other", WalletCategory.CLASSIC.value) { emptyList() }
        assertTrue(perpsProLink.openLocalMixinTradeAction(hostActivity))
        assertNull(shadowOf(hostActivity).nextStartedActivity)
        assertEquals("other", Web3Signer.currentWalletIdSnapshot())

        expireLaunch()
        assertTrue(perpsProLink.openLocalMixinTradeAction(hostActivity))
        assertEquals(NshActivity::class.java.name, shadowOf(hostActivity).nextStartedActivity.component?.className)
    }

    @Test
    fun quickPerpsProLinksOpenOneCreateWalletPage() = runBlocking {
        assertEquals(listOf(true, true), List(2) { async { perpsProLink.openLocalMixinTradeAction(hostActivity) } }.awaitAll())
        assertEquals(WalletSecurityActivity::class.java.name, shadowOf(hostActivity).nextStartedActivity.component?.className)
        assertNull(shadowOf(hostActivity).nextStartedActivity)
    }

    @Test
    fun perpsProLinkOpensAfterCancelledOrFailedCall() = runBlocking {
        insertClassicWallet()

        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) { perpsProLink.openLocalMixinTradeAction(hostActivity) }
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { perpsProLink.openLocalMixinTradeAction(hostActivity) }
        cancelled.cancel()
        assertTrue(waiting.await())
        assertEquals(NshActivity::class.java.name, shadowOf(hostActivity).nextStartedActivity.component?.className)
        assertNull(shadowOf(hostActivity).nextStartedActivity)

        expireLaunch()
        val failingContext = object : ContextWrapper(hostActivity) {
            override fun startActivity(intent: Intent?) = throw ActivityNotFoundException()
        }
        assertFailsWith<ActivityNotFoundException> { perpsProLink.openLocalMixinTradeAction(failingContext) }
        assertTrue(perpsProLink.openLocalMixinTradeAction(hostActivity))
        assertEquals(NshActivity::class.java.name, shadowOf(hostActivity).nextStartedActivity.component?.className)
    }

    @Test
    fun perpsProLinkStaysGuardedUntilLastPageIsDestroyed() = runBlocking {
        insertClassicWallet()
        val bottom = createNshActivity()
        val top = createNshActivity()
        setOpened(bottom, top)

        ReflectionHelpers.callInstanceMethod<Any?>(top, "onDestroy")
        assertTrue(perpsProLink.openLocalMixinTradeAction(hostActivity))
        assertNull(shadowOf(hostActivity).nextStartedActivity)

        ReflectionHelpers.callInstanceMethod<Any?>(bottom, "onDestroy")
        assertTrue(perpsProLink.openLocalMixinTradeAction(hostActivity))
        assertEquals(NshActivity::class.java.name, shadowOf(hostActivity).nextStartedActivity.component?.className)
    }

    private fun createNshActivity() = Robolectric.buildActivity(NshActivity::class.java).get().also {
        ReflectionHelpers.getField<SavedStateRegistryController>(it, "savedStateRegistryController").performRestore(null)
        ReflectionHelpers.getField<FragmentController>(it, "mFragments").attachHost(null)
        ReflectionHelpers.getField<LifecycleRegistry>(it, "mFragmentLifecycleRegistry").currentState = Lifecycle.State.CREATED
        ReflectionHelpers.setField(it, "page", mock(NshView::class.java))
        ReflectionHelpers.setField(it, "network", mock(NetworkHost::class.java))
    }

    private fun setOpened(vararg activities: NshActivity) {
        ReflectionHelpers.getStaticField<MutableSet<NshActivity>>(NshActivity::class.java, "opened").apply {
            clear()
            addAll(activities)
        }
    }

    private fun expireLaunch() = ShadowSystemClock.advanceBy(Duration.ofSeconds(5))

    private suspend fun insertClassicWallet() {
        val createdAt = "2026-01-02T00:00:00Z"
        walletDb.web3WalletDao().insertSuspend(Web3Wallet("classic", WalletCategory.CLASSIC.value, "Classic", createdAt, createdAt))
        walletDb.web3AddressDao().insertSuspend(
            Web3Address(
                addressId = "addr-classic",
                walletId = "classic",
                chainId = Constants.ChainId.ETHEREUM_CHAIN_ID,
                destination = "0x2222222222222222222222222222222222222222",
                path = "m/44'/60'/0'/0/0",
                createdAt = createdAt,
            ),
        )
    }

    private val perpsProLink = "https://mixin.one/trade?type=perps-pro"
}
