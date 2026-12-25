package one.mixin.android.widget

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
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
import one.mixin.android.extension.dp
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
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        val white60 = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_secondary)
        val defaultTint = tintOf(assertNotNull(AppCompatResources.getDrawable(themedContext, R.drawable.ic_type_file)))?.defaultColor
        assertNotNull(defaultTint)

        val brandView = newQuoteView()
        brandView.bind(postQuote(), isOnBrand = true)
        assertEquals(white60, tintOf(icon(brandView))?.defaultColor)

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

    @Test
    fun brandQuoteUsesOnBrandBgRadiusColorsAndNonItalicAndResetsOnRecycle() {
        val quoteBg = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_quote_bg)
        val white60 = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_secondary)
        assertEquals(0x0A000000, quoteBg)
        assertEquals(0x99FFFFFF.toInt(), white60)

        val view = newQuoteView()
        val binding = ReflectionHelpers.getField<ViewQuoteBinding>(view, "binding")

        // Bind off-brand first (sets 0x0D background alpha and 4dp corner radius), then recycle to on-brand.
        view.bind(postQuote(), isOnBrand = false)
        assertEquals(4.dp.toFloat(), outlineRadius(view))

        view.bind(postQuote(), isOnBrand = true)
        assertEquals(quoteBg, assertIs<ColorDrawable>(view.background).color)
        assertEquals(4.dp.toFloat(), outlineRadius(view))
        assertEquals(Color.WHITE, assertIs<ColorDrawable>(binding.startView.background).color)
        assertEquals(Color.WHITE, binding.replyNameTv.textView.currentTextColor)
        assertEquals(white60, binding.replyContentTv.currentTextColor)
        assertEquals(Typeface.NORMAL, binding.replyContentTv.typeface?.style ?: Typeface.NORMAL)
        assertEquals(0f, binding.replyContentTv.paint.textSkewX)

        // Null quote on-brand stays non-italic; off-brand restores italic and 4dp radius.
        view.bind(null, isOnBrand = true)
        assertEquals(quoteBg, assertIs<ColorDrawable>(view.background).color)
        assertEquals(Typeface.NORMAL, binding.replyContentTv.typeface?.style ?: Typeface.NORMAL)

        view.bind(null, isOnBrand = false)
        assertEquals(4.dp.toFloat(), outlineRadius(view))
        assertTrue((binding.replyContentTv.typeface?.style ?: Typeface.NORMAL) and Typeface.ITALIC != 0)
        assertNotEquals(white60, binding.replyContentTv.currentTextColor)
    }

    private fun outlineRadius(view: QuoteView): Float {
        view.layout(0, 0, 200, 60)
        val outline = Outline()
        view.outlineProvider.getOutline(view, outline)
        return outline.radius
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
