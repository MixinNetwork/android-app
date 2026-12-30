package one.mixin.android.crypto

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.MixinApplication
import one.mixin.android.db.web3.vo.Web3Address
import one.mixin.android.extension.base64RawURLEncode
import one.mixin.android.extension.sha256
import one.mixin.android.session.Session
import one.mixin.android.tip.privateKeyToAddress
import one.mixin.android.vo.Account
import one.mixin.android.vo.WalletCategory
import one.mixin.android.web3.js.Web3Signer
import org.bitcoinj.crypto.MnemonicCode
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Keys
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, shadows = [ShadowBlockchain::class], instrumentedPackages = ["blockchain"])
class WalletPrivateKeyTest {
    private val chainId = Constants.ChainId.ETHEREUM_CHAIN_ID
    private val spendKey = ByteArray(32) { 7 }

    // The public Hardhat test mnemonic and its first accounts.
    private val mnemonic = (List(11) { "test" } + "junk").joinToString(" ")
    private val secondAddress = "0x70997970c51812dc3a010c7d01b50e0d17dc79c8"
    private val thirdKey = "0x5de4111afa1a4b94908f83103eb1f1706367c2e68ca870fc3fb9a804cdab365a"
    private val thirdAddress = "0x3c44cdddb6a900fa2b585dd299e03d12fa4293bc"

    private class Wallet(val id: String, val category: WalletCategory, val path: String, val address: String)

    private var previousAccount: Account? = null
    private var previousContext: Context? = null
    private var previousStorage: SharedPreferences? = null
    private lateinit var context: Application

    @Before
    fun setUp() {
        previousContext = ReflectionHelpers.getStaticField(MixinApplication::class.java, "appContext")
        context = ApplicationProvider.getApplicationContext()
        MixinApplication.appContext = context
        previousAccount = ReflectionHelpers.getField(Session, "self")
        val account = mock(Account::class.java)
        `when`(account.identityNumber).thenReturn("100001")
        ReflectionHelpers.setField(Session, "self", account)
        // The real storage needs the Android Keystore, which unit tests do not have.
        previousStorage = ReflectionHelpers.getStaticField(CryptoWalletHelper::class.java, "secureStorage")
        val storage = context.getSharedPreferences("web3-test", Context.MODE_PRIVATE)
        storage.edit()
            .putString("mnemonic", encrypt(MnemonicCode.INSTANCE.toEntropy(mnemonic.split(" "))))
            .putString("private-key", encrypt(thirdKey.encodeToByteArray()))
            .commit()
        ReflectionHelpers.setStaticField(CryptoWalletHelper::class.java, "secureStorage", storage)
    }

    @After
    fun tearDown() = runBlocking {
        Web3Signer.setWallet("", WalletCategory.CLASSIC.value) { emptyList() }
        ReflectionHelpers.setStaticField(CryptoWalletHelper::class.java, "secureStorage", previousStorage)
        ReflectionHelpers.setField(Session, "self", previousAccount)
        ReflectionHelpers.setStaticField(MixinApplication::class.java, "appContext", previousContext)
    }

    private fun encrypt(data: ByteArray) = aesGcmEncrypt(data, spendKey.sha256()).base64RawURLEncode()

    private fun wallets() = listOf(
        classic("classic-0", 0),
        classic("classic-3", 3),
        Wallet("mnemonic", WalletCategory.IMPORTED_MNEMONIC, "m/44'/60'/0'/0/1", secondAddress),
        Wallet("private-key", WalletCategory.IMPORTED_PRIVATE_KEY, "", thirdAddress),
    )

    private fun classic(id: String, index: Int) =
        Wallet(id, WalletCategory.CLASSIC, "m/44'/60'/0'/0/$index", privateKeyToAddress(spendKey, chainId, index))

    private suspend fun select(wallet: Wallet) =
        Web3Signer.setWallet(wallet.id, wallet.category.value) {
            listOf(Web3Address("address-${wallet.id}", wallet.id, chainId, wallet.address, wallet.path, ""))
        }

    private fun assertAddress(expected: String, key: ByteArray?) =
        assertEquals(expected.lowercase(), "0x" + Keys.getAddress(ECKeyPair.create(requireNotNull(key))))

    @Test
    fun readsTheNamedWalletsKeyWhileAnotherWalletIsSelected() = runBlocking {
        val wallets = wallets()
        wallets.forEachIndexed { index, wallet ->
            select(wallets[(index + 1) % wallets.size])
            assertAddress(
                wallet.address,
                CryptoWalletHelper.getWalletPrivateKey(context, spendKey, chainId, wallet.id, wallet.category.value, wallet.path),
            )
        }
    }

    @Test
    fun emptyPathMeansTheFirstAccountForClassicAndNoKeyForMnemonic() {
        fun key(id: String, category: WalletCategory) =
            CryptoWalletHelper.getWalletPrivateKey(context, spendKey, chainId, id, category.value, "")
        assertAddress(privateKeyToAddress(spendKey, chainId, 0), key("classic-0", WalletCategory.CLASSIC))
        assertNull(key("mnemonic", WalletCategory.IMPORTED_MNEMONIC))
    }

    @Test
    fun readsTheSelectedWalletsKeyByDefault() = runBlocking {
        for (wallet in wallets()) {
            select(wallet)
            assertAddress(wallet.address, CryptoWalletHelper.getWeb3PrivateKey(context, spendKey, chainId))
        }
    }
}
