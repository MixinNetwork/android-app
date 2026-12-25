package one.mixin.android.widget

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import androidx.test.core.app.ApplicationProvider
import one.mixin.android.R
import one.mixin.android.extension.dp
import one.mixin.android.ui.conversation.holder.SystemHolderTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(application = SystemHolderTest.TestApplication::class, manifest = Config.NONE, sdk = [29])
class CaptionLayoutTest {
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        themedContext = ContextThemeWrapper(base, R.style.AppTheme)
    }

    @Test
    fun captionLayoutAlignsQuoteAndImageAtTwoDpWhenQuoteVisible() {
        val inset = 2.dp
        val captionOffset = 4.dp
        val layout = CaptionLayout(themedContext)
        val quote = FixedView(themedContext, fixedWidth = 80, fixedHeight = 36)
        val image = FixedView(themedContext, fixedWidth = 200, fixedHeight = 120)
        val caption = FixedView(themedContext, fixedWidth = 100, fixedHeight = 28)

        layout.addView(
            quote,
            ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = inset
                topMargin = inset
                marginEnd = inset
                bottomMargin = inset
            },
        )
        layout.addView(image, ViewGroup.MarginLayoutParams(200, 120))
        layout.addView(
            caption,
            ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        layout.measure(
            MeasureSpec.makeMeasureSpec(500, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(500, MeasureSpec.AT_MOST),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)

        assertEquals(200 + inset * 2, layout.measuredWidth)
        assertEquals(inset + 36 + inset + 120 + captionOffset + 28 + captionOffset, layout.measuredHeight)
        assertEquals(inset, quote.left)
        assertEquals(inset, quote.top)
        assertEquals(layout.measuredWidth - inset, quote.right)
        assertEquals(quote.left, image.left)
        assertEquals(quote.right, image.right)
        assertEquals(quote.bottom + inset, image.top)
        assertEquals(captionOffset, caption.left)
        assertEquals(layout.measuredWidth - captionOffset, caption.right)
        assertEquals(image.bottom + captionOffset, caption.top)
    }

    @Test
    fun captionLayoutKeepsImageFlushWhenQuoteGone() {
        val inset = 2.dp
        val captionOffset = 4.dp
        val layout = CaptionLayout(themedContext)
        val quote = FixedView(themedContext, fixedWidth = 80, fixedHeight = 36).apply {
            visibility = View.GONE
        }
        val image = FixedView(themedContext, fixedWidth = 200, fixedHeight = 120)
        val caption = FixedView(themedContext, fixedWidth = 100, fixedHeight = 28)

        layout.addView(
            quote,
            ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = inset
                topMargin = inset
                marginEnd = inset
                bottomMargin = inset
            },
        )
        layout.addView(image, ViewGroup.MarginLayoutParams(200, 120))
        layout.addView(
            caption,
            ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        layout.measure(
            MeasureSpec.makeMeasureSpec(500, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(500, MeasureSpec.AT_MOST),
        )
        layout.layout(0, 0, layout.measuredWidth, layout.measuredHeight)

        assertEquals(200, layout.measuredWidth)
        assertEquals(120 + captionOffset + 28 + captionOffset, layout.measuredHeight)
        assertEquals(0, image.left)
        assertEquals(0, image.top)
        assertEquals(200, image.right)
        assertEquals(captionOffset, caption.left)
        assertEquals(200 - captionOffset, caption.right)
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
