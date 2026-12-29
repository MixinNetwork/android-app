package one.mixin.android.ui.wallet

import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentFactory
import androidx.navigation.createGraph
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.fragment.fragment
import dagger.hilt.android.flags.FragmentGetContextFix
import kotlinx.coroutines.flow.MutableStateFlow
import one.mixin.android.R
import one.mixin.android.ui.wallet.transfer.TransferBottomSheetDialogFragment
import one.mixin.android.ui.wallet.transfer.TransferViewModel
import one.mixin.android.ui.wallet.transfer.data.TransferStatus
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [InputTransferRestoreTest.ShadowContextFix::class])
class InputTransferRestoreTest {
    private val sheetTag = "InputFragment:amount:transfer"

    // Keep the fragments at CREATED so the test only needs their saved state, not wallet services.
    @Suppress("DEPRECATION")
    private fun createHost(state: Bundle? = null) = Robolectric.buildActivity(FragmentActivity::class.java).apply {
        get().supportFragmentManager.fragmentFactory = object : FragmentFactory() {
            override fun instantiate(classLoader: ClassLoader, className: String): Fragment {
                val fragment = super.instantiate(classLoader, className)
                if (fragment is InputFragment || fragment is TransferBottomSheetDialogFragment) {
                    ReflectionHelpers.setField(fragment, "injected", true)
                }
                if (fragment is TransferBottomSheetDialogFragment) {
                    val model = mock(TransferViewModel::class.java)
                    doReturn(MutableStateFlow(TransferStatus.SUCCESSFUL)).`when`(model).status
                    ReflectionHelpers.setField(fragment, "transferViewModel\$delegate", lazyOf(model))
                }
                return fragment
            }
        }
        create(state)
        val manager = get().supportFragmentManager
        if (state == null) {
            val host = NavHostFragment()
            manager.beginTransaction().add(host, "host").setPrimaryNavigationFragment(host).commitNow()
        }
        val nav = (manager.primaryNavigationFragment as NavHostFragment).navController
        nav.graph = nav.createGraph(startDestination = R.id.transactions_fragment) {
            fragment<Fragment>(R.id.transactions_fragment)
            fragment<Fragment>(R.id.transfer_destination_input_fragment)
            fragment<Fragment>(R.id.input_fragment)
        }
    }

    private fun snapshot(success: Boolean, standalone: Boolean = false): Bundle {
        val controller = createHost()
        val manager = controller.get().supportFragmentManager
        val nav = (manager.primaryNavigationFragment as NavHostFragment).navController
        if (!standalone) {
            nav.navigate(R.id.transfer_destination_input_fragment)
            manager.beginTransaction().add(Fragment(), "destination").addToBackStack(null).commit()
        }
        nav.navigate(R.id.input_fragment)
        manager.beginTransaction().add(InputFragment::class.java, null, "amount").addToBackStack(null).commit()
        manager.beginTransaction().add(TransferBottomSheetDialogFragment::class.java, null, sheetTag).commit()
        manager.executePendingTransactions()
        val sheet = manager.findFragmentByTag(sheetTag) as TransferBottomSheetDialogFragment
        ReflectionHelpers.setField(sheet, "isSuccess", success)
        if (!success) {
            val model = ReflectionHelpers.getField<Lazy<TransferViewModel>>(sheet, "transferViewModel\$delegate").value
            doReturn(MutableStateFlow(TransferStatus.FAILED)).`when`(model).status
        }
        val state = Bundle()
        controller.saveInstanceState(state).destroy()
        return state
    }

    @Test
    fun closingRestoredSuccessReturnsToTransactionsOnce() {
        val restored = createHost(snapshot(true))
        val manager = restored.get().supportFragmentManager
        val nav = (manager.primaryNavigationFragment as NavHostFragment).navController
        val sheet = manager.findFragmentByTag(sheetTag) as TransferBottomSheetDialogFragment
        sheet.onDismiss(mock(DialogInterface::class.java))
        (manager.findFragmentByTag("amount") as InputFragment).onResume()
        assertEquals(R.id.transactions_fragment, nav.currentDestination?.id)
        assertFalse(restored.get().isFinishing)
        restored.destroy()
    }

    @Test
    fun restoredStandaloneSuccessFinishesWhileStateIsSaved() {
        val restored = createHost(snapshot(true, standalone = true))
        val manager = restored.get().supportFragmentManager
        restored.saveInstanceState(Bundle())
        val sheet = manager.findFragmentByTag(sheetTag) as TransferBottomSheetDialogFragment
        sheet.onDismiss(mock(DialogInterface::class.java))
        assertTrue(restored.get().isFinishing)
        restored.destroy()
    }

    @Test
    fun restoredSuccessPopsOnceEvenIfSavedAgainBeforeResume() {
        val restored = createHost(snapshot(true))
        val manager = restored.get().supportFragmentManager
        val sheet = manager.findFragmentByTag(sheetTag) as TransferBottomSheetDialogFragment
        val state = Bundle()
        restored.saveInstanceState(Bundle())
        sheet.onDismiss(mock(DialogInterface::class.java))
        restored.saveInstanceState(state).destroy()

        val next = createHost(state)
        val fragments = next.get().supportFragmentManager
        val nav = (fragments.primaryNavigationFragment as NavHostFragment).navController
        val input = fragments.findFragmentByTag("amount") as InputFragment
        assertEquals(R.id.input_fragment, nav.currentDestination?.id)
        input.onResume()
        input.onResume()
        assertEquals(R.id.transactions_fragment, nav.currentDestination?.id)
        assertFalse(next.get().isFinishing)
        next.destroy()
    }

    @Test
    fun restoredUnsuccessfulDismissalKeepsAmountPage() {
        val restored = createHost(snapshot(false))
        val manager = restored.get().supportFragmentManager
        val nav = (manager.primaryNavigationFragment as NavHostFragment).navController
        val sheet = manager.findFragmentByTag(sheetTag) as TransferBottomSheetDialogFragment
        sheet.onDismiss(mock(DialogInterface::class.java))
        (manager.findFragmentByTag("amount") as InputFragment).onResume()
        assertEquals(R.id.input_fragment, nav.currentDestination?.id)
        assertFalse(restored.get().isFinishing)
        restored.destroy()
    }

    @Implements(FragmentGetContextFix::class, isInAndroidSdk = false)
    class ShadowContextFix {
        companion object {
            @JvmStatic
            @Implementation
            fun isFragmentGetContextFixDisabled(context: Context) = true
        }
    }
}
