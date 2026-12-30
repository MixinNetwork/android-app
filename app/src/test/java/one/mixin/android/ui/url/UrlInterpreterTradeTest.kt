package one.mixin.android.ui.url

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import one.mixin.android.MixinApplication
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import kotlin.test.assertFalse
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
    fun httpsTradeLinkResolvesToUrlInterpreterActivityInManifest() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://mixin.one/trade?type=perps-pro")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val resolved = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        assertTrue(resolved.any { it.activityInfo.name == UrlInterpreterActivity::class.java.name })
    }
}
