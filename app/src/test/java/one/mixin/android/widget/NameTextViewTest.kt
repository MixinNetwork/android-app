package one.mixin.android.widget

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import android.view.View.MeasureSpec
import androidx.test.core.app.ApplicationProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import one.mixin.android.R
import one.mixin.android.extension.dpToPx
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NameTextViewTest {
    @Test
    fun longNameKeepsProsperityBadgeInsideTitleWidth() {
        val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext<Context>(), R.style.AppTheme_NoActionBar)
        val title = NameTextView(context)
        title.textView.text = "Prosperity".repeat(100)
        val badge = title.findViewById<View>(R.id.icon_container)
        val availableWidth = context.dpToPx(204f)

        title.measure(
            MeasureSpec.makeMeasureSpec(availableWidth, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        title.layout(0, 0, title.measuredWidth, title.measuredHeight)

        assertEquals(context.dpToPx(16f), badge.width)
        assertEquals(context.dpToPx(4f), badge.left - title.textView.right)
        assertTrue(badge.right <= availableWidth)
    }
}
