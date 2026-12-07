package one.mixin.android.web3.js

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.MixinApplication
import one.mixin.android.RxBus
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.Web3Address
import one.mixin.android.extension.putString
import one.mixin.android.tip.wc.SigningWalletPrecheck
import one.mixin.android.tip.wc.WCChangeEvent
import one.mixin.android.tip.wc.WalletConnect
import one.mixin.android.tip.wc.internal.Chain
import one.mixin.android.tip.wc.internal.toWalletConnectAddresses
import one.mixin.android.ui.web.WebFragment.Web3Interface
import one.mixin.android.ui.wallet.components.WalletDestination
import one.mixin.android.ui.wallet.components.walletDestinationToJson
import one.mixin.android.vo.WalletCategory
import one.mixin.android.widget.MixinWebView
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class WebViewTransactionChainTest {
    private val sender = "0x1111111111111111111111111111111111111111"
    private val other = "0x2222222222222222222222222222222222222222"
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val wallets = mutableMapOf<String, Pair<WalletCategory, Boolean>>()
    private val transactions = mutableListOf<JsSignMessage>()
    private val reviewResults = mutableListOf<(Boolean) -> Unit>()
    private val responses = mutableListOf<String>()
    private val errors = mutableListOf<Int>()
    private val views = mutableListOf<MixinWebView>()

    @Before
    fun setUp() {
        MixinApplication.appContext = ApplicationProvider.getApplicationContext<Context>()
        wallets["a"] = WalletCategory.CLASSIC to true
        wallets["b"] = WalletCategory.CLASSIC to true
        wallets["watch"] = WalletCategory.WATCH_ADDRESS to false
        WalletConnect.localPrivateKeyPresenceProvider = { wallets[it]?.second == true }
        select("a")
    }

    @After
    fun tearDown() {
        scope.cancel()
        WalletConnect.resetTestHooks()
        views.forEach { it.destroy() }
        Web3Signer.useEvm(Chain.Ethereum)
        runBlocking { Web3Signer.applyWalletForTest("", WalletCategory.CLASSIC.value, false, emptyList()) }
    }

    private fun addresses(id: String) =
        listOf(Web3Address("address-$id", id, Chain.Ethereum.assetId, if (id == "a") sender else other, null, ""))

    private fun select(id: String) = runBlocking {
        val (category, hasKey) = wallets.getValue(id)
        Web3Signer.applyWalletForTest(id, category.value, hasKey, addresses(id))
    }

    private fun page(url: String): MixinWebView {
        val view = MixinWebView(MixinApplication.appContext)
        views.add(view)
        view.startWalletPage(url)
        val bridge = Web3Interface(
            scope = scope,
            currentSession = { view.walletSession },
            selectWallet = { id ->
                val record = wallets[id]
                val precheck = WalletConnect.evaluateSigningWallet(id, record?.first?.value, record?.second == true, addresses(id).toWalletConnectAddresses())
                if (precheck is SigningWalletPrecheck.Eligible && Web3Signer.currentWalletId != id) select(id)
                precheck
            },
            onWalletActionSuccessful = { responses += it },
            onWalletActionError = { _, _, code, _ -> errors += code },
            onBrowserSign = { message, reviewResult ->
                transactions += message
                reviewResults += reviewResult
            },
            onEmptyAddress = { error("Missing address for $it") },
        )
        view.onWalletMessage = bridge::postMessage
        return view
    }

    private fun MixinWebView.request(method: String, from: String = sender, chain: Chain = Chain.Ethereum) {
        val json = JSONObject().put("id", 1).put("name", method).put("network", "ethereum")
            .put("chainId", chain.hexReference)
            .put("object", JSONObject().put("from", from).put("to", sender).put("chainId", chain.hexReference)).toString()
        val bridge = shadowOf(this).getJavascriptInterface("_mw_")
        bridge.javaClass.getMethod("postMessage", String::class.java).apply {
            isAccessible = true
        }.invoke(bridge, json)
    }

    @Test
    fun transactionUsesThePageNetworkAfterAnotherPageUsedArbitrum() {
        val first = page("https://first.example")
        val second = page("https://second.example")
        second.request("signTransaction", chain = Chain.Arbitrum)
        for (chain in listOf(Chain.Ethereum, Chain.Arbitrum)) {
            first.request("signTransaction", chain = chain)
            assertEquals(chain, Web3Signer.currentChain)
        }
        assertTrue(errors.isEmpty())
        assertEquals(listOf(Chain.Arbitrum, Chain.Ethereum, Chain.Arbitrum), transactions.map { it.transactionChain })
    }

    @Test
    fun switchingNetworksBeforeConnectingDoesNotExposeAnAccount() {
        val first = page("https://first.example")
        first.request("switchEthereumChain", chain = Chain.Arbitrum)
        assertTrue(errors.isEmpty())
        assertTrue(responses.any { it.contains("emitChainChanged('${Chain.Arbitrum.hexReference}')") })
        assertFalse(responses.any { it.contains(sender, ignoreCase = true) })
        assertNull(first.walletSession.wallet)
    }

    @Test
    fun aBoundRequestUpdatesTheDisplayedWalletEvenWhenTheSignerIsAlreadySelected() = runBlocking {
        val preferences = MixinApplication.appContext.getSharedPreferences("dapp-wallet-selection", Context.MODE_PRIVATE)
        preferences.putString(Constants.Account.PREF_USED_WALLET, walletDestinationToJson(WalletDestination.Privacy))
        val wallet = WalletItem("a", WalletCategory.CLASSIC.value, "A", "", "", null, null, null, null)
        val changes = RxBus.listen(WCChangeEvent::class.java).test()
        try {
            repeat(2) { Web3Signer.selectDappWallet(wallet, addresses("a"), preferences) }
            assertEquals(walletDestinationToJson(WalletDestination.Classic("a")), preferences.getString(Constants.Account.PREF_USED_WALLET, null))
            assertEquals(listOf("a"), changes.values().map { it.selectedWalletId })
        } finally {
            changes.dispose()
        }
    }

    @Test
    fun aDirectSignatureBindsOnlyAfterApprovalAndOnlyToItsOriginalPage() {
        val first = page("https://first.example")
        first.request("signTransaction")
        reviewResults.last()(false)
        assertTrue(InjectedWalletSession.connectedWalletIds().isEmpty())

        first.request("signTransaction")
        first.startWalletPage("https://second.example")
        reviewResults.last()(true)
        assertNull(first.walletSession.wallet)

        first.request("signTransaction")
        reviewResults.last()(true)
        select("b")
        first.request("signTransaction")
        assertTrue(errors.isEmpty())
        assertEquals("a", transactions.last().walletId)
        assertEquals(setOf("a"), InjectedWalletSession.connectedWalletIds())
    }

    @Test
    fun twoPagesReturnToTheirOwnWalletsEvenAfterSelectingAWatchWallet() {
        val first = page("https://first.example")
        first.request("requestAccounts")
        select("b")
        val second = page("https://second.example")
        second.request("requestAccounts")
        select("watch")
        first.startWalletPage("https://first.example/account")
        first.request("signTransaction")
        assertEquals("a", Web3Signer.currentWalletId)
        first.request("signTransaction", from = other)
        second.request("signTransaction", from = other)
        assertEquals(listOf("a", "b"), transactions.map { it.walletId })
        assertEquals(listOf(WalletErrorCode.INVALID_PARAMS), errors)
        assertEquals(setOf("a", "b"), InjectedWalletSession.connectedWalletIds())
        first.startWalletPage("https://first.example:444/account")
        assertNull(first.walletSession.wallet)
        assertEquals(setOf("b"), InjectedWalletSession.connectedWalletIds())
    }

    @Test
    fun aWalletStaysConnectedUntilItsLastPageCloses() {
        val first = page("https://first.example")
        val second = page("https://second.example")
        first.request("requestAccounts")
        second.request("requestAccounts")
        first.startWalletPage("https://new.example")
        assertEquals(setOf("a"), InjectedWalletSession.connectedWalletIds())
        second.startWalletPage("https://other.example")
        assertTrue(InjectedWalletSession.connectedWalletIds().isEmpty())
    }

    @Test
    fun losingTheBoundKeyRejectsSigningEvenWhenAnotherWalletCanSign() {
        wallets["a"] = WalletCategory.IMPORTED_PRIVATE_KEY to true
        select("a")
        val first = page("https://first.example")
        first.request("requestAccounts")
        select("b")
        wallets["a"] = WalletCategory.IMPORTED_PRIVATE_KEY to false
        first.request("signTransaction")
        assertEquals("b", Web3Signer.currentWalletId)
        assertEquals("a", first.walletSession.wallet?.walletId)
        assertTrue(transactions.isEmpty())
        assertEquals(listOf(WalletErrorCode.UNAUTHORIZED), errors)
    }

    @Test
    fun ineligibleWalletsCannotConnectAnUnboundPage() {
        val first = page("https://first.example")
        for (category in listOf(WalletCategory.WATCH_ADDRESS, WalletCategory.IMPORTED_MNEMONIC, WalletCategory.MIXIN_SAFE)) {
            wallets["blocked"] = category to false
            select("blocked")
            first.request("requestAccounts")
            assertNull(first.walletSession.wallet)
        }
        runBlocking { Web3Signer.applyWalletForTest("", WalletCategory.CLASSIC.value, false, emptyList()) }
        Web3Signer.updateAddress("ethereum", sender)
        first.request("signTransaction")
        assertTrue(transactions.isEmpty())
        assertEquals(List(4) { WalletErrorCode.UNAUTHORIZED }, errors)
    }

    @Test
    fun switchingDuringPinVerificationPreventsBoundKeyAccess() {
        select("b")
        var invoked = false
        val result = runCatching { runBlocking { Web3Signer.withSigningWallet("a") { invoked = true } } }
        assertTrue(result.isFailure)
        assertFalse(invoked)
    }

    @Test
    fun removingTheLocalKeyDuringPinVerificationPreventsKeyAccess() {
        wallets["a"] = WalletCategory.IMPORTED_MNEMONIC to true
        select("a")
        wallets["a"] = WalletCategory.IMPORTED_MNEMONIC to false
        var invoked = false
        val result = runCatching { runBlocking { Web3Signer.withSigningWallet("a") { invoked = true } } }
        assertTrue(result.isFailure)
        assertFalse(invoked)
    }
}
