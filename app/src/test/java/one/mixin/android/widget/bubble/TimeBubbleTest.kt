package one.mixin.android.widget.bubble

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.ContextThemeWrapper
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.test.core.app.ApplicationProvider
import com.jakewharton.threetenabp.AndroidThreeTen
import one.mixin.android.R
import one.mixin.android.ui.conversation.holder.SystemHolderTest
import one.mixin.android.vo.MessageStatus
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(application = SystemHolderTest.TestApplication::class, manifest = Config.NONE, sdk = [29])
class TimeBubbleTest {
    private lateinit var themedContext: Context
    private lateinit var timeBubble: TimeBubble

    @Before
    fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        AndroidThreeTen.init(base)
        themedContext = ContextThemeWrapper(base, R.style.AppTheme)
        timeBubble = TimeBubble(themedContext, null)
    }

    @Test
    fun recycleAcrossAllTimeStylesResetsColorsDrawablesAlphaAndTint() {
        val timestamp = "2026-01-01T12:34:00Z"

        // Inject a stale tint to ensure load() unconditionally clears it.
        ImageViewCompat.setImageTintList(timeBubble.chatStatus, ColorStateList.valueOf(Color.RED))
        ImageViewCompat.setImageTintList(timeBubble.chatSecret, ColorStateList.valueOf(Color.RED))

        // 1. Outgoing READ on brand blue: 60% white time, 100% white read icon, 60% lock/pin.
        timeBubble.load(
            isMe = true,
            createdAt = timestamp,
            status = MessageStatus.READ.name,
            isPin = true,
            isRepresentative = false,
            isSecret = true,
            style = TimeStyle.ON_BRAND,
        )
        assertEquals(
            ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_secondary),
            timeBubble.chatTime.currentTextColor,
        )
        assertEquals(View.VISIBLE, timeBubble.chatStatus.visibility)
        assertEquals(R.drawable.ic_status_read_white, shadowOf(timeBubble.chatStatus.drawable).createdFromResId)
        assertEquals(1f, timeBubble.chatStatus.alpha)
        assertNull(ImageViewCompat.getImageTintList(timeBubble.chatStatus))
        assertEquals(View.VISIBLE, timeBubble.chatPin.visibility)
        assertEquals(R.drawable.ic_chat_pin_white, shadowOf(timeBubble.chatPin.drawable).createdFromResId)
        assertEquals(TimeBubble.ON_BRAND_SECONDARY_ALPHA, timeBubble.chatPin.alpha)
        assertEquals(View.VISIBLE, timeBubble.chatSecret.visibility)
        assertEquals(R.drawable.ic_chat_secret_white, shadowOf(timeBubble.chatSecret.drawable).createdFromResId)
        assertEquals(TimeBubble.ON_BRAND_SECONDARY_ALPHA, timeBubble.chatSecret.alpha)
        assertNull(ImageViewCompat.getImageTintList(timeBubble.chatSecret))

        // 2. Outgoing DELIVERED on brand blue: delivered icon drops to 60% alpha.
        timeBubble.load(
            isMe = true,
            createdAt = timestamp,
            status = MessageStatus.DELIVERED.name,
            isPin = false,
            isRepresentative = true,
            isSecret = false,
            style = TimeStyle.ON_BRAND,
        )
        assertEquals(R.drawable.ic_status_delivered_white, shadowOf(timeBubble.chatStatus.drawable).createdFromResId)
        assertEquals(TimeBubble.ON_BRAND_SECONDARY_ALPHA, timeBubble.chatStatus.alpha)
        assertEquals(View.GONE, timeBubble.chatPin.visibility)
        assertEquals(View.GONE, timeBubble.chatSecret.visibility)
        assertEquals(View.VISIBLE, timeBubble.chatRepresentative.visibility)
        assertEquals(
            R.drawable.ic_chat_representative_white,
            shadowOf(timeBubble.chatRepresentative.drawable).createdFromResId,
        )
        assertEquals(TimeBubble.ON_BRAND_SECONDARY_ALPHA, timeBubble.chatRepresentative.alpha)

        // 3. Recycle into DEFAULT style (incoming): no white tint or 0.6 alpha leakage.
        timeBubble.load(
            isMe = false,
            createdAt = timestamp,
            status = MessageStatus.READ.name,
            isPin = true,
            isRepresentative = true,
            isSecret = true,
            style = TimeStyle.DEFAULT,
        )
        assertEquals(
            ContextCompat.getColor(themedContext, R.color.color_chat_date),
            timeBubble.chatTime.currentTextColor,
        )
        assertEquals(View.GONE, timeBubble.chatStatus.visibility)
        assertNull(timeBubble.chatStatus.drawable)
        assertEquals(1f, timeBubble.chatStatus.alpha)
        assertEquals(R.drawable.ic_chat_pin, shadowOf(timeBubble.chatPin.drawable).createdFromResId)
        assertEquals(1f, timeBubble.chatPin.alpha)
        assertEquals(R.drawable.ic_chat_secret, shadowOf(timeBubble.chatSecret.drawable).createdFromResId)
        assertEquals(1f, timeBubble.chatSecret.alpha)
        assertEquals(
            R.drawable.ic_chat_representative,
            shadowOf(timeBubble.chatRepresentative.drawable).createdFromResId,
        )
        assertEquals(1f, timeBubble.chatRepresentative.alpha)

        // 4. Recycle into ON_MEDIA style (outgoing READ): full white text & blue read check at 100% alpha.
        timeBubble.load(
            isMe = true,
            createdAt = timestamp,
            status = MessageStatus.READ.name,
            isPin = false,
            isRepresentative = false,
            isSecret = true,
            style = TimeStyle.ON_MEDIA,
        )
        assertEquals(
            ContextCompat.getColor(themedContext, R.color.white),
            timeBubble.chatTime.currentTextColor,
        )
        assertEquals(R.drawable.ic_status_read, shadowOf(timeBubble.chatStatus.drawable).createdFromResId)
        assertEquals(1f, timeBubble.chatStatus.alpha)
        assertEquals(R.drawable.ic_chat_secret_white, shadowOf(timeBubble.chatSecret.drawable).createdFromResId)
        assertEquals(1f, timeBubble.chatSecret.alpha)
    }

    @Test
    fun legacyOverloadsRemainCompatible() {
        val timestamp = "2026-01-01T12:34:00Z"

        timeBubble.load(timestamp, isWhite = true)
        assertEquals(
            ContextCompat.getColor(themedContext, R.color.white),
            timeBubble.chatTime.currentTextColor,
        )
        assertEquals(View.GONE, timeBubble.chatStatus.visibility)

        timeBubble.load(
            isMe = true,
            createdAt = timestamp,
            status = MessageStatus.SENT.name,
            isPin = false,
            isRepresentative = false,
            isSecret = false,
            isWhite = false,
        )
        assertEquals(
            ContextCompat.getColor(themedContext, R.color.color_chat_date),
            timeBubble.chatTime.currentTextColor,
        )
        assertEquals(R.drawable.ic_status_sent, shadowOf(timeBubble.chatStatus.drawable).createdFromResId)
        assertEquals(1f, timeBubble.chatStatus.alpha)
    }
}
