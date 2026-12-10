package one.mixin.android.widget

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.view.ContextThemeWrapper
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat
import androidx.test.core.app.ApplicationProvider
import com.google.gson.Gson
import com.jakewharton.threetenabp.AndroidThreeTen
import one.mixin.android.R
import one.mixin.android.databinding.ViewQuoteBinding
import one.mixin.android.ui.conversation.holder.SystemHolderTest
import one.mixin.android.vo.QuoteMessageItem
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(application = SystemHolderTest.TestApplication::class, manifest = Config.NONE, sdk = [29])
class QuoteViewTintTest {
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        AndroidThreeTen.init(base)
        themedContext = ContextThemeWrapper(base, R.style.AppTheme)
    }

    @Test
    fun brandQuoteIconTintDoesNotLeakIntoOtherOrRecycledQuoteViews() {
        val white70 = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_quote_summary)
        val defaultTint = tintOf(assertNotNull(AppCompatResources.getDrawable(themedContext, R.drawable.ic_type_file)))?.defaultColor
        assertNotNull(defaultTint)

        val brandView = newQuoteView()
        brandView.bind(postQuote(), isOnBrand = true)
        assertEquals(white70, tintOf(icon(brandView))?.defaultColor)

        val otherView = newQuoteView()
        otherView.bind(postQuote(), isOnBrand = false)
        assertEquals(defaultTint, tintOf(icon(otherView))?.defaultColor)

        brandView.bind(postQuote(), isOnBrand = false)
        assertEquals(defaultTint, tintOf(icon(brandView))?.defaultColor)
        assertNull(TextViewCompat.getCompoundDrawableTintList(replyContent(brandView)))

        assertEquals(
            defaultTint,
            tintOf(assertNotNull(AppCompatResources.getDrawable(themedContext, R.drawable.ic_type_file)))?.defaultColor,
        )
    }

    private fun newQuoteView() = QuoteView(themedContext, Robolectric.buildAttributeSet().build())

    private fun replyContent(view: QuoteView) =
        ReflectionHelpers.getField<ViewQuoteBinding>(view, "binding").replyContentTv

    private fun icon(view: QuoteView): Drawable {
        val drawable = assertNotNull(replyContent(view).compoundDrawablesRelative[0])
        assertEquals(R.drawable.ic_type_file, shadowOf(drawable).createdFromResId)
        return drawable
    }

    private fun tintOf(drawable: Drawable): ColorStateList? {
        val state = ReflectionHelpers.getField<Any>(drawable, "mVectorState")
        return ReflectionHelpers.getField(state, "mTint")
    }

    private fun postQuote(): QuoteMessageItem =
        Gson().fromJson(
            """
            {"message_id":"quote","conversation_id":"conversation","user_id":"alice","user_full_name":"Alice",
            "user_identity_number":"1000","type":"SIGNAL_POST","content":"post","created_at":"2026-01-01T12:00:00Z",
            "status":"READ"}
            """.trimIndent(),
            QuoteMessageItem::class.java,
        )
}
