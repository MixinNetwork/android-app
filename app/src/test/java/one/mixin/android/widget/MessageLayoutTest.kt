package one.mixin.android.widget

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import one.mixin.android.R
import one.mixin.android.ui.conversation.holder.SystemHolderTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = SystemHolderTest.TestApplication::class, manifest = Config.NONE, sdk = [29])
class MessageLayoutTest {
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        themedContext = ContextThemeWrapper(base, R.style.AppTheme)
    }

    @Test
    fun twoChildrenInlineSingleLineAndWrapWhenTooWide() {
        val layout = MessageLayout(themedContext).apply {
            setMaxWidth(300)
            setPadding(12, 8, 20, 6)
        }
        val textView = TextView(themedContext).apply {
            text = "Hello"
            textSize = 14f
        }
        val timeView = FixedView(themedContext, fixedWidth = 50, fixedHeight = 14)
        layout.addView(textView)
        layout.addView(timeView)

        layout.measure(
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)

        // Short single-line text fits inline beside time without wrapping.
        val expectedInlineHeight = textView.measuredHeight + 8 + 6
        assertEquals(expectedInlineHeight, layout.measuredHeight)
        assertTrue(timeView.left >= textView.right)
        assertEquals(layout.measuredWidth - 20, timeView.right)

        // Restrict maxWidth so text + gap + time cannot fit on one line -> time wraps below.
        val tightMaxWidth = textView.measuredWidth + 12 + 20 + 20
        layout.setMaxWidth(tightMaxWidth)
        layout.measure(
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)

        assertTrue(layout.measuredHeight > expectedInlineHeight)
        assertTrue(timeView.top >= textView.bottom)
    }

    @Test
    fun threeChildrenMeasureQuoteViewAndCollapseWhenGone() {
        val layout = MessageLayout(themedContext).apply {
            setMaxWidth(320)
            setPadding(12, 8, 20, 6)
        }
        val textView = FixedTextView(themedContext, fixedWidth = 60, fixedHeight = 24)
        val timeView = FixedView(themedContext, fixedWidth = 40, fixedHeight = 14)
        val quoteView = FixedGroup(themedContext, fixedWidth = 200, fixedHeight = 44)
        layout.addView(textView)
        layout.addView(timeView)
        layout.addView(
            quoteView,
            ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = 6
            },
        )

        layout.measure(
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)

        // Width expands to quoteView (200) + padding (32) = 232.
        assertEquals(232, layout.measuredWidth)
        // Height includes quoteView (44) + bottomMargin (6) + text (24) + padding (14) = 88.
        assertEquals(88, layout.measuredHeight)
        assertEquals(8, quoteView.top)
        assertEquals(quoteView.top + quoteView.measuredHeight + 6, textView.top)

        // Hiding third child collapses back to 2-child measurement.
        quoteView.visibility = View.GONE
        layout.measure(
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
        )
        assertEquals(38, layout.measuredHeight)
    }

    @Test
    fun thirdChildMarginsInsetQuoteViewWithoutOverflowingParent() {
        val layout = MessageLayout(themedContext).apply {
            setMaxWidth(320)
            setPadding(8, 4, 12, 6)
        }
        val textView = FixedTextView(themedContext, fixedWidth = 220, fixedHeight = 24)
        val timeView = FixedView(themedContext, fixedWidth = 40, fixedHeight = 14)
        val quoteView = FixedGroup(themedContext, fixedWidth = 100, fixedHeight = 44)
        layout.addView(textView)
        layout.addView(timeView)
        layout.addView(
            quoteView,
            ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = 2
                topMargin = 2
                marginEnd = 2
                bottomMargin = 6
            },
        )

        layout.measure(
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)

        // Narrower quote stretches to inner width minus horizontal margins without overflowing right padding.
        assertEquals(8 + 2, quoteView.left)
        assertEquals(4 + 2, quoteView.top)
        assertEquals(layout.measuredWidth - 12 - 2, quoteView.right)
        assertEquals(quoteView.top + 44, quoteView.bottom)
        assertEquals(quoteView.bottom + 6, textView.top)
    }

    @Test
    fun exactWidthAlignsTimeRightWrapsLongTextAndHandlesGoneFirstChild() {
        val layout = MessageLayout(themedContext).apply {
            setMaxWidth(300)
        }
        val textView = TextView(themedContext).apply {
            text = "Hi"
            textSize = 14f
        }
        val timeView = FixedView(themedContext, fixedWidth = 50, fixedHeight = 14)
        layout.addView(textView)
        layout.addView(timeView)

        // Exact width wider than text + gap + time -> keeps inline height and pins time to right edge.
        layout.measure(
            MeasureSpec.makeMeasureSpec(220, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)
        val inlineHeight = layout.measuredHeight
        assertEquals(220, layout.measuredWidth)
        assertEquals(textView.measuredHeight, inlineHeight)
        assertEquals(220, timeView.right)
        assertEquals(inlineHeight, timeView.bottom)
        assertTrue(timeView.left >= textView.right)

        // Exact width too narrow for last line + gap + time -> wraps time below without overlap.
        textView.text = "a".repeat(80)
        layout.measure(
            MeasureSpec.makeMeasureSpec(120, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)
        assertEquals(120, layout.measuredWidth)
        assertEquals(textView.measuredHeight + 14, layout.measuredHeight)
        assertEquals(120, timeView.right)
        assertTrue(timeView.top >= textView.bottom)

        // Hidden first child renders second child cleanly without crashing.
        textView.visibility = View.GONE
        layout.measure(
            MeasureSpec.makeMeasureSpec(220, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.AT_MOST),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)
        assertEquals(220, layout.measuredWidth)
        assertEquals(14, layout.measuredHeight)
        assertEquals(220, timeView.right)
        assertEquals(14, timeView.bottom)
    }

    private class FixedTextView(
        context: Context,
        var fixedWidth: Int,
        var fixedHeight: Int,
    ) : TextView(context) {
        init {
            text = "Hello"
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(
                MeasureSpec.makeMeasureSpec(fixedWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(fixedHeight, MeasureSpec.EXACTLY),
            )
            setMeasuredDimension(fixedWidth, fixedHeight)
        }
    }

    private class FixedView(
        context: Context,
        private val fixedWidth: Int,
        private val fixedHeight: Int,
    ) : View(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(fixedWidth, fixedHeight)
        }
    }

    private class FixedGroup(
        context: Context,
        private val fixedWidth: Int,
        private val fixedHeight: Int,
    ) : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
                MeasureSpec.getSize(widthMeasureSpec)
            } else {
                fixedWidth
            }
            setMeasuredDimension(w, fixedHeight)
        }
    }
}
