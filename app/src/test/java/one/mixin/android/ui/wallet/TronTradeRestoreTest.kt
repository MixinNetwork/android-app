package one.mixin.android.ui.wallet

import android.os.Bundle
import android.os.Parcel
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentFactory
import androidx.test.core.app.ApplicationProvider
import one.mixin.android.Constants
import one.mixin.android.MixinApplication
import one.mixin.android.api.response.CreateLimitOrderResponse
import one.mixin.android.api.response.web3.QuoteResult
import one.mixin.android.api.response.web3.SwapChain
import one.mixin.android.api.response.web3.SwapResponse
import one.mixin.android.api.response.web3.SwapToken
import one.mixin.android.util.GsonHelper
import one.mixin.android.web3.js.JsSignMessage
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [InputTransferRestoreTest.ShadowContextFix::class])
class TronTradeRestoreTest {
    private val sheets = listOf(
        SwapTransferBottomSheetDialogFragment::class.java,
        LimitTransferBottomSheetDialogFragment::class.java,
    )

    @Before
    fun setUp() {
        MixinApplication.appContext = ApplicationProvider.getApplicationContext()
    }

    // Keep the fragments at CREATED so the test only needs their saved state, not wallet services.
    @Suppress("DEPRECATION")
    private fun createHost(state: Bundle? = null) = Robolectric.buildActivity(FragmentActivity::class.java).apply {
        get().supportFragmentManager.fragmentFactory = object : FragmentFactory() {
            override fun instantiate(classLoader: ClassLoader, className: String): Fragment =
                super.instantiate(classLoader, className).also {
                    if (it::class.java in sheets) ReflectionHelpers.setField(it, "injected", true)
                }
        }
        create(state)
    }

    private val trx = SwapToken(
        walletId = "wallet-1",
        address = "trx",
        assetId = Constants.ChainId.TRON_CHAIN_ID,
        decimals = 6,
        name = "TRX",
        symbol = "TRX",
        icon = "",
        chain = SwapChain(Constants.ChainId.TRON_CHAIN_ID, "TRON", "TRX", ""),
        isWeb3 = true,
    )

    private fun swapSheet() = SwapTransferBottomSheetDialogFragment.newInstance(
        SwapResponse("", "web3", null, "deposit", QuoteResult("in", "1.5", "out", "1", 0, "web3", "payload")),
        trx,
        trx,
    )

    private fun limitSheet(orderId: String) = LimitTransferBottomSheetDialogFragment.newInstance(
        GsonHelper.customGson.fromJson(
            """{"tx":"","deposit_destination":"deposit","order":{"order_id":"$orderId","pay_amount":"1.5"}}""",
            CreateLimitOrderResponse::class.java,
        ),
        trx,
        trx,
        "wallet-1",
    )

    private fun Fragment.orderKey() = requireArguments().getString("args_tron_order_key")!!

    private fun Fragment.transaction(): JsSignMessage? = ReflectionHelpers.callInstanceMethod(this, "getWeb3Transaction")

    // The snapshot is taken before [afterSnapshot], like when the app is backgrounded right after the PIN.
    private fun restoreFromSnapshot(sheet: Fragment, afterSnapshot: (Fragment) -> Unit): Fragment {
        val controller = createHost()
        controller.get().supportFragmentManager.beginTransaction().add(sheet, "sheet").commitNow()
        val state = Bundle()
        controller.saveInstanceState(state)
        afterSnapshot(sheet)
        controller.destroy()

        val parcel = Parcel.obtain()
        parcel.writeBundle(state)
        parcel.setDataPosition(0)
        val restored = parcel.readBundle(javaClass.classLoader)
        parcel.recycle()
        return createHost(restored).get().supportFragmentManager.findFragmentByTag("sheet")!!
    }

    @Test
    fun staleSnapshotRestoresTheBroadcastTransaction() {
        val signed = """{"txID":"original"}"""
        for (sheet in listOf(swapSheet(), limitSheet("order-1"))) {
            ReflectionHelpers.setField(sheet, "injected", true)
            val restored = restoreFromSnapshot(sheet) {
                assertTrue(TronBroadcastStore(it.requireContext()).save(it.orderKey(), signed, BigDecimal("1.1")))
            }
            assertEquals(sheet.orderKey(), restored.orderKey())
            assertEquals(signed, restored.transaction()?.data)
            assertEquals(BigDecimal("1.1"), restored.transaction()?.fee)
        }
    }

    @Test
    fun staleSnapshotOfAPrunedOrderIsNotFresh() {
        for (sheet in listOf(swapSheet(), limitSheet("order-1"))) {
            ReflectionHelpers.setField(sheet, "injected", true)
            val restored = restoreFromSnapshot(sheet) {
                val store = TronBroadcastStore(it.requireContext())
                assertTrue(store.save(it.orderKey(), """{"txID":"original"}""", BigDecimal("1.1"), 0L))
                assertTrue(store.save("other-${it.orderKey()}", """{"txID":"other"}""", null))
            }
            val transaction = assertNotNull(restored.transaction())
            assertEquals(JsSignMessage.TYPE_TRON_TRANSACTION, transaction.type)
            assertNull(transaction.data)
            assertEquals(BigDecimal("1.1"), transaction.fee)
        }
    }

    @Test
    fun snapshotWithoutBroadcastStartsFresh() {
        for (sheet in listOf(swapSheet(), limitSheet("order-1"))) {
            ReflectionHelpers.setField(sheet, "injected", true)
            assertNull(restoreFromSnapshot(sheet) {}.transaction())
        }
    }

    @Test
    fun everyOrderHasItsOwnKey() {
        assertNotEquals(swapSheet().orderKey(), swapSheet().orderKey())
        assertEquals("wallet-1:order-1", limitSheet("order-1").orderKey())
        assertEquals("wallet-1:order-2", limitSheet("order-2").orderKey())
    }
}
