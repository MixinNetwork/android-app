package one.mixin.android.widget

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import androidx.test.core.app.ApplicationProvider
import one.mixin.android.R
import one.mixin.android.extension.dp
import one.mixin.android.extension.dpToPx
import one.mixin.android.ui.conversation.holder.SystemHolderTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(application = SystemHolderTest.TestApplication::class, manifest = Config.NONE, sdk = [29])
class QuoteLayoutTest {
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        themedContext = ContextThemeWrapper(base, R.style.AppTheme)
    }

    @Test
    fun quoteLayoutAppliesOuterPaddingGapAndThirdViewInLtrAndRtl() {
        val pad = 8.dp
        val gap = themedContext.dpToPx(1.5f)
        val bottomPad = 6.dp
        val marginEnd = 4.dp

        val layout = QuoteLayout(themedContext).apply {
            setPadding(pad, pad, pad, bottomPad)
        }
        val quote = FixedView(themedContext, fixedWidth = 100, fixedHeight = 40)
        val content = FixedView(themedContext, fixedWidth = 240, fixedHeight = 56)
        val time = FixedView(themedContext, fixedWidth = 48, fixedHeight = 14)

        layout.addView(quote)
        layout.addView(content)
        layout.addView(
            time,
            ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                this.marginEnd = marginEnd
            },
        )

        layout.measure(
            MeasureSpec.makeMeasureSpec(500, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(500, MeasureSpec.AT_MOST),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)

        assertEquals(240 + pad * 2, layout.measuredWidth)
        assertEquals(pad + 40 + gap + 56 + bottomPad, layout.measuredHeight)
        assertEquals(pad, quote.left)
        assertEquals(pad, quote.top)
        assertEquals(layout.measuredWidth - pad, quote.right)
        assertEquals(quote.bottom + gap, content.top)
        assertEquals(layout.measuredHeight - bottomPad, content.bottom)
        assertEquals(layout.measuredWidth - pad - marginEnd, time.right)
        assertEquals(layout.measuredHeight - bottomPad, time.bottom)

        layout.layoutDirection = View.LAYOUT_DIRECTION_RTL
        layout.measure(
            MeasureSpec.makeMeasureSpec(500, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(500, MeasureSpec.AT_MOST),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)

        assertEquals(pad + marginEnd, time.left)
        assertEquals(layout.measuredHeight - bottomPad, time.bottom)
    }

    @Test
    fun quoteLayoutDefaultsToUniformPaddingWhenUnset() {
        val pad = themedContext.dpToPx(1.5f)
        val gap = themedContext.dpToPx(1.5f)
        val layout = QuoteLayout(themedContext)
        val quote = FixedView(themedContext, fixedWidth = 80, fixedHeight = 36)
        val content = FixedView(themedContext, fixedWidth = 200, fixedHeight = 60)

        layout.addView(quote)
        layout.addView(content)

        layout.measure(
            MeasureSpec.makeMeasureSpec(500, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(500, MeasureSpec.AT_MOST),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)

        assertEquals(200 + pad * 2, layout.measuredWidth)
        assertEquals(pad + 36 + gap + 60 + pad, layout.measuredHeight)
        assertEquals(pad, quote.left)
        assertEquals(pad, quote.top)
        assertEquals(quote.bottom + gap, content.top)
        assertEquals(layout.measuredHeight - pad, content.bottom)
    }

    private class FixedView(
        context: Context,
        private val fixedWidth: Int,
        private val fixedHeight: Int,
    ) : View(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val modeW = MeasureSpec.getMode(widthMeasureSpec)
            val sizeW = MeasureSpec.getSize(widthMeasureSpec)
            val w = if (modeW == MeasureSpec.EXACTLY) sizeW else fixedWidth
            setMeasuredDimension(w, fixedHeight)
        }
    }
}
