package one.mixin.android.ui.wallet.transfer

import android.app.Activity
import android.os.Looper
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.widget.TextView
import androidx.core.content.ContextCompat
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.ui.wallet.transfer.widget.TransferReceiverItem
import one.mixin.android.vo.createSystemUser
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransferReceiverItemTest {
    private fun receiver(name: String, width: Int): TransferReceiverItem {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(R.style.AppTheme_NoActionBar)
        MixinApplication.appContext = activity.applicationContext
        return TransferReceiverItem(activity).apply {
            setContent(createSystemUser().copy(fullName = name, identityNumber = "70001234", isVerified = true))
            activity.setContentView(this, LayoutParams(width, LayoutParams.WRAP_CONTENT))
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun tapsAcrossTheRowSelectTheSameReceiverOnce() {
        val row = receiver("Trading Bot", 320)
        val avatar = row.findViewById<View>(R.id.user_avatar)
        val name = row.findViewById<View>(R.id.name)
        val text = row.findViewById<TextView>(R.id.name_text)
        val badge = assertNotNull(text.compoundDrawables[2])
        var clicks = 0
        row.setOnClickListener { clicks++ }
        val taps = listOf(
            avatar.width / 2,
            (avatar.right + name.left) / 2,
            name.left + text.width / 2,
            name.left + text.right - badge.bounds.width() / 2,
            row.width - 1,
        )
        taps.forEachIndexed { index, x ->
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(0, 0, action, x.toFloat(), row.height / 2f, 0)
                row.dispatchTouchEvent(event)
                event.recycle()
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(index + 1, clicks, "Tap at $x")
        }
    }

    @Test
    fun longNameKeepsTheIdSuffixAndBadgeWithinTheRow() {
        val row = receiver("Trading ".repeat(20), 240)
        val text = row.findViewById<TextView>(R.id.name_text)
        val badge = assertNotNull(text.compoundDrawables[2])
        val layout = text.layout
        val omittedEnd = layout.getEllipsisStart(0) + layout.getEllipsisCount(0)
        assertTrue(layout.getEllipsisCount(0) > 0, "Text width ${text.paint.measureText(text.text.toString())}, layout width ${layout.width}")
        assertTrue(text.text.substring(omittedEnd).endsWith("(70001234)"))
        assertTrue(row.findViewById<View>(R.id.name).right <= row.width)
        assertTrue(badge.bounds.width() > 0)
    }

    @Test
    fun defaultNameKeepsPreviewTextSize() {
        val row = receiver("Trading Bot", 320)
        val text = row.findViewById<TextView>(R.id.name_text)
        val expected = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, row.resources.displayMetrics)
        assertEquals(expected, text.textSize)
    }

    @Test
    fun matchedTextStyleSurvivesSetContent() {
        val row = receiver("Trading Bot", 320)
        val reference = TextView(row.context, null, 0, R.style.TransactionDescTextStyle).apply {
            setTextColor(ContextCompat.getColor(context, R.color.colorRed))
        }
        row.matchTextStyle(reference)
        row.setContent(createSystemUser().copy(fullName = "Another Bot", identityNumber = "70005678"))
        val text = row.findViewById<TextView>(R.id.name_text)
        assertEquals(reference.textSize, text.textSize)
        assertEquals(reference.typeface, text.typeface)
        assertEquals(reference.textColors, text.textColors)
        assertTrue(text.textSize < TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, row.resources.displayMetrics))
    }
}
