package one.mixin.android.ui.url

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Looper
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentController
import androidx.fragment.app.FragmentManager
import androidx.savedstate.SavedStateRegistryController
import androidx.test.core.app.ApplicationProvider
import one.mixin.android.MixinApplication
import one.mixin.android.api.response.perps.PerpsMarket
import one.mixin.android.api.response.perps.PerpsPositionItem
import one.mixin.android.ui.home.web3.trade.perps.PerpetualViewModel
import one.mixin.android.ui.home.web3.trade.perps.PerpsAddBottomSheetDialogFragment
import one.mixin.android.ui.home.web3.trade.perps.showPerpsAddPosition
import one.mixin.android.vo.safe.TokenItem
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
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class UrlInterpreterTradeTest {
    private var previousContext: Context? = null

    @Before
    fun setUp() {
        previousContext = ReflectionHelpers.getStaticField(MixinApplication::class.java, "appContext")
        MixinApplication.appContext = ApplicationProvider.getApplicationContext()
        ShadowToast.reset()
    }

    @After
    fun tearDown() {
        ShadowToast.reset()
        ReflectionHelpers.setStaticField(MixinApplication::class.java, "appContext", previousContext)
    }

    @Test
    fun externalMixinTradeLinkDoesNotShowInvalidLinkOrFinishImmediately() {
        val activity = Robolectric.buildActivity(UrlInterpreterActivity::class.java).get()
        ReflectionHelpers.callInstanceMethod<Any?>(
            activity,
            "interpretIntent",
            ClassParameter.from(Uri::class.java, Uri.parse("mixin://mixin.one/trade?type=perps-pro")),
        )

        assertFalse(activity.isFinishing)
        assertNull(ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun cancelledAddSheetFinishesHost() {
        val activity = createHost()
        val sheet = showAddSheet(activity, mock(PerpetualViewModel::class.java))
        assertFalse(activity.isFinishing)

        sheet.dismiss()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(activity.isFinishing)
    }

    @Test
    fun cancelledAddSheetKeepsHostWithAnotherFragment() {
        val activity = createHost()
        val sheet = showAddSheet(activity, mock(PerpetualViewModel::class.java))
        activity.supportFragmentManager.beginTransaction().add(Fragment(), "other").commitNow()

        sheet.dismiss()
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(activity.isFinishing)
    }

    @Test
    fun destroyedHostDoesNotFinishWhileAddSheetIsOpen() {
        val activity = createHost()
        showAddSheet(activity, mock(PerpetualViewModel::class.java))

        ReflectionHelpers.getField<FragmentController>(activity, "mFragments").dispatchDestroy()

        assertFalse(activity.isFinishing)
    }

    @Test
    @Config(sdk = [31])
    fun submittedAddSheetKeepsHostUntilRequestFails() {
        assertHostFinishesAfterRequestFails(dismissBeforeError = true)
    }

    @Test
    @Config(sdk = [31])
    fun hostFinishesWhenRequestFailsBeforeAddSheetIsRemoved() {
        assertHostFinishesAfterRequestFails(dismissBeforeError = false)
    }

    private fun assertHostFinishesAfterRequestFails(dismissBeforeError: Boolean) {
        var onError: ((Int, String) -> Unit)? = null
        val viewModel = mock(PerpetualViewModel::class.java) { invocation ->
            if (invocation.method.name == "increasePerpsPosition") {
                @Suppress("UNCHECKED_CAST")
                onError = invocation.arguments.last() as (Int, String) -> Unit
            }
            null
        }
        val token = mock(TokenItem::class.java).apply { `when`(assetId).thenReturn("asset") }
        val activity = createHost()
        val sheet = showAddSheet(activity, viewModel)
        ReflectionHelpers.getField<(TokenItem, String, String?, PerpsMarket?) -> Unit>(sheet, "onAddAction")
            .invoke(token, "10", null, null)
        sheet.dismiss()

        if (dismissBeforeError) {
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(activity.supportFragmentManager.fragments.isEmpty())
        }
        assertFalse(activity.isFinishing)

        assertNotNull(onError).invoke(-1, "failed")
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("failed", ShadowToast.getTextOfLatestToast())
        assertTrue(activity.isFinishing)
    }

    // Hilt is not available here, so only the fragment host is created and the sheet stays without a view.
    private fun createHost(): UrlInterpreterActivity {
        val activity = Robolectric.buildActivity(UrlInterpreterActivity::class.java).get()
        ReflectionHelpers.getField<SavedStateRegistryController>(activity, "savedStateRegistryController").performRestore(null)
        ReflectionHelpers.getField<FragmentController>(activity, "mFragments").apply {
            attachHost(null)
            dispatchCreate()
        }
        activity.supportFragmentManager.registerFragmentLifecycleCallbacks(
            object : FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentPreAttached(fm: FragmentManager, f: Fragment, context: Context) {
                    if (f is PerpsAddBottomSheetDialogFragment) {
                        ReflectionHelpers.setField(f, "componentContext", activity)
                        ReflectionHelpers.setField(f, "injected", true)
                    }
                }
            },
            false,
        )
        return activity
    }

    private fun showAddSheet(activity: UrlInterpreterActivity, viewModel: PerpetualViewModel): PerpsAddBottomSheetDialogFragment {
        val position = PerpsPositionItem("position", "market", "long", "1", "100", 10, margin = "10")
        activity.showPerpsAddPosition(viewModel, position, market = null, source = "")
        shadowOf(Looper.getMainLooper()).idle()
        return activity.supportFragmentManager.findFragmentByTag(PerpsAddBottomSheetDialogFragment.TAG) as PerpsAddBottomSheetDialogFragment
    }

    @Test
    fun httpsTradeLinkResolvesToUrlInterpreterActivityInManifest() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://mixin.one/trade?type=perps-pro")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val resolved = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        assertTrue(resolved.any { it.activityInfo.name == UrlInterpreterActivity::class.java.name })
    }
}
