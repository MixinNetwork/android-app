package one.mixin.android.ui.conversation.holder

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.View.MeasureSpec
import androidx.test.core.app.ApplicationProvider
import com.jakewharton.threetenabp.AndroidThreeTen
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatStickerBinding
import one.mixin.android.extension.dpToPx
import one.mixin.android.vo.MessageCategory
import one.mixin.android.vo.create
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.ceil
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@RunWith(RobolectricTestRunner::class)
@Config(application = SystemHolderTest.TestApplication::class, manifest = Config.NONE, sdk = [29])
class StickerChatNameTest {
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        AndroidThreeTen.init(base)
        themedContext = ContextThemeWrapper(base, R.style.AppTheme)
    }

    @Test
    fun singleCharacterNameSitsNextToBadgeWithoutMinWidthGap() {
        val binding = ItemChatStickerBinding.inflate(LayoutInflater.from(themedContext), null, false)
        val nameView = binding.chatName
        nameView.visibility = View.VISIBLE
        nameView.setMessageName(
            create(MessageCategory.SIGNAL_STICKER.name, "2026-01-01T12:00:00Z").copy(
                userId = "bot",
                userFullName = "人",
                userIdentityNumber = "7000000001",
                appId = "app",
            ),
        )
        nameView.measure(
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )

        val textView = nameView.textView
        val badge = assertNotNull(textView.compoundDrawables[2])
        val dp4 = themedContext.dpToPx(4f)
        assertEquals(0, textView.minWidth)
        assertEquals(dp4, textView.compoundDrawablePadding)
        val expectedWidth = textView.paddingLeft + textView.paddingRight +
            ceil(textView.paint.measureText("人")).toInt() + dp4 + badge.bounds.width()
        assertEquals(expectedWidth, textView.measuredWidth)
    }
}
