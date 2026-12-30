package one.mixin.android.ui.nsh

import android.app.Application
import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.test.core.app.ApplicationProvider
import com.longbridge.nsh.NshView
import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.MixinApplication
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.Web3Address
import one.mixin.android.repository.Web3Repository
import one.mixin.android.session.Session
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
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WalletHostTest {
    private val chainId = Constants.ChainId.ETHEREUM_CHAIN_ID
    private val address = "0x" + "a".repeat(40)
    private val path = "m/44'/60'/0'/0/0"
    private val owner = Owner("user", "wallet-a", address, "A", WalletCategory.CLASSIC.value, path)

    private var previousAccount: Account? = null
    private var previousContext: Context? = null
    private val account = mock(Account::class.java)
    private val repository = mock(Web3Repository::class.java)
    private lateinit var session: WalletHost.WalletSession

    @Before
    fun setUp() {
        previousAccount = ReflectionHelpers.getField(Session, "self")
        previousContext = ReflectionHelpers.getStaticField(MixinApplication::class.java, "appContext")
        MixinApplication.appContext = ApplicationProvider.getApplicationContext()
        `when`(account.userId).thenReturn("user")
        `when`(account.identityNumber).thenReturn("100001")
        ReflectionHelpers.setField(Session, "self", account)

        val activity = Robolectric.buildActivity(NshActivity::class.java).get()
        ReflectionHelpers.getField<SavedStateRegistryController>(activity, "savedStateRegistryController").performRestore(null)
        (activity.lifecycle as LifecycleRegistry).currentState = Lifecycle.State.STARTED
        session = WalletHost(activity, mock(NshView::class.java), repository, owner.wallet).WalletSession(owner)
    }

    @After
    fun tearDown() = runBlocking {
        Web3Signer.setWallet("", WalletCategory.CLASSIC.value) { emptyList() }
        ReflectionHelpers.setField(Session, "self", previousAccount)
        ReflectionHelpers.setStaticField(MixinApplication::class.java, "appContext", previousContext)
    }

    private suspend fun stored(
        category: WalletCategory = WalletCategory.CLASSIC,
        destination: String = address,
        derivationPath: String = path,
    ) {
        val wallet = WalletItem(owner.wallet, category.value, owner.name, "", "", null, null, null, null)
        wallet.hasLocalPrivateKey = true
        `when`(repository.findWalletById(owner.wallet)).thenReturn(wallet)
        `when`(repository.getAddressesByChainId(owner.wallet, chainId))
            .thenReturn(Web3Address("address-a", owner.wallet, chainId, destination, derivationPath, ""))
    }

    private suspend fun assertStale() = assertEquals("STALE_SESSION", assertFailsWith<HostFailure> { session.checkOwner() }.code)

    @Test
    fun passesWhileAnotherWalletIsSelected() = runBlocking {
        Web3Signer.setWallet("wallet-b", WalletCategory.IMPORTED_PRIVATE_KEY.value) {
            listOf(Web3Address("address-b", "wallet-b", chainId, "0x" + "b".repeat(40), path, ""))
        }
        stored()
        session.checkOwner()
    }

    @Test
    fun rejectsAChangedOrDeletedWallet() = runBlocking {
        stored(derivationPath = "m/44'/60'/0'/0/1")
        assertStale()
        stored(category = WalletCategory.IMPORTED_MNEMONIC)
        assertStale()
        stored(destination = "0x" + "c".repeat(40))
        assertStale()
        stored()
        session.checkOwner()
        `when`(repository.findWalletById(owner.wallet)).thenReturn(null)
        assertStale()
    }

    @Test
    fun rejectsAnotherAccount() = runBlocking {
        stored()
        session.checkOwner()
        `when`(account.userId).thenReturn("other")
        assertStale()
    }
}
