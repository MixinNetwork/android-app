package one.mixin.android.widget

import android.content.Context
import android.content.pm.ApplicationInfo
import android.view.ContextThemeWrapper
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup.MarginLayoutParams
import androidx.test.core.app.ApplicationProvider
import one.mixin.android.R
import one.mixin.android.ui.conversation.holder.SystemHolderTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(application = SystemHolderTest.TestApplication::class, manifest = Config.NONE, sdk = [29])
class ShadowLayoutTest {
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        base.applicationInfo.flags = base.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
        themedContext = ContextThemeWrapper(base, R.style.AppTheme)
    }

    @Test
    fun ltrKeepsTimeAndExpandOnTheRight() {
        val (layout, children) = layout(View.LAYOUT_DIRECTION_LTR)
        val (content, time, expand) = children

        assertEquals(212, layout.width)
        assertEquals(listOf(8, 0, 208, 100), bounds(content))
        assertEquals(listOf(156, 75, 206, 95), bounds(time))
        assertEquals(listOf(178, 7, 202, 31), bounds(expand))
    }

    @Test
    fun rtlMirrorsTimeToBottomStartAndExpandToTopStart() {
        val (layout, children) = layout(View.LAYOUT_DIRECTION_RTL)
        val (content, time, expand) = children

        assertEquals(212, layout.width)
        assertEquals(listOf(4, 0, 204, 100), bounds(content))
        assertEquals(listOf(6, 75, 56, 95), bounds(time))
        assertEquals(listOf(10, 7, 34, 31), bounds(expand))
    }

    private fun layout(direction: Int): Pair<ShadowLayout, List<View>> {
        val layout = ShadowLayout(themedContext).apply { layoutDirection = direction }
        val content = View(themedContext)
        val time = View(themedContext)
        val expand = View(themedContext)
        layout.addView(content, MarginLayoutParams(200, 100).apply { marginStart = 8; marginEnd = 4 })
        layout.addView(time, MarginLayoutParams(50, 20).apply { marginEnd = 6; bottomMargin = 5 })
        layout.addView(expand, MarginLayoutParams(24, 24).apply { marginEnd = 10; topMargin = 7 })
        layout.measure(
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)
        return layout to listOf(content, time, expand)
    }

    private fun bounds(view: View) = listOf(view.left, view.top, view.right, view.bottom)
}
