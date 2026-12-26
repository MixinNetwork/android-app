package one.mixin.android.widget

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.ContextThemeWrapper
import androidx.appcompat.content.res.AppCompatResources
import androidx.test.core.app.ApplicationProvider
import com.jakewharton.threetenabp.AndroidThreeTen
import one.mixin.android.R
import one.mixin.android.ui.conversation.holder.SystemHolderTest
import one.mixin.android.vo.Membership
import one.mixin.android.vo.MessageCategory
import one.mixin.android.vo.MessageItem
import one.mixin.android.vo.Plan
import one.mixin.android.vo.create
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(application = SystemHolderTest.TestApplication::class, manifest = Config.NONE, sdk = [29])
class NameTextViewBadgeTest {
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        AndroidThreeTen.init(base)
        themedContext = ContextThemeWrapper(base, R.style.AppTheme)
    }

    @Test
    fun onBrandWhitensVerifiedAndBotBadgesAndRestoresAfterSwitchingBack() {
        val nameView = NameTextView(themedContext)
        val colorBlue = tintOf(assertNotNull(AppCompatResources.getDrawable(themedContext, R.drawable.ic_bot)))?.defaultColor
        assertNotNull(colorBlue)

        nameView.setOnBrandBadge(true)
        nameView.setName(verifiedMessage())
        val brandVerified = badge(nameView)
        assertEquals(R.drawable.ic_user_verified, shadowOf(brandVerified).createdFromResId)
        assertEquals(Color.WHITE, tintOf(brandVerified)?.defaultColor)

        nameView.setName(botMessage())
        val brandBot = badge(nameView)
        assertEquals(R.drawable.ic_bot, shadowOf(brandBot).createdFromResId)
        assertEquals(Color.WHITE, tintOf(brandBot)?.defaultColor)

        nameView.setOnBrandBadge(false)
        nameView.setName(verifiedMessage())
        assertNull(tintOf(badge(nameView)))

        nameView.setName(botMessage())
        assertEquals(colorBlue, tintOf(badge(nameView))?.defaultColor)

        // The brand tint must stay on the mutated copy, not leak into the shared constant state.
        assertNull(tintOf(assertNotNull(AppCompatResources.getDrawable(themedContext, R.drawable.ic_user_verified))))
        assertEquals(colorBlue, tintOf(assertNotNull(AppCompatResources.getDrawable(themedContext, R.drawable.ic_bot)))?.defaultColor)
    }

    @Test
    fun onBrandNeverTintsMulticolorMembershipBadge() {
        val nameView = NameTextView(themedContext)
        nameView.setOnBrandBadge(true)
        nameView.setName(
            verifiedMessage().copy(sharedMembership = Membership(Plan.ADVANCE, "2099-01-01T00:00:00Z")),
        )

        val membership = badge(nameView)
        assertEquals(R.drawable.ic_membership_advance, shadowOf(membership).createdFromResId)
        assertNull(tintOf(membership))
    }

    private fun badge(nameView: NameTextView): Drawable = assertNotNull(nameView.textView.compoundDrawables[2])

    private fun tintOf(drawable: Drawable): ColorStateList? {
        val state = ReflectionHelpers.getField<Any>(drawable, "mVectorState")
        return ReflectionHelpers.getField(state, "mTint")
    }

    private fun verifiedMessage(): MessageItem =
        create(MessageCategory.SIGNAL_CONTACT.name, "2026-01-01T12:00:00Z").copy(
            userId = "me",
            sharedUserFullName = "CoWallet",
            sharedUserIsVerified = true,
        )

    private fun botMessage(): MessageItem =
        create(MessageCategory.SIGNAL_CONTACT.name, "2026-01-01T12:00:00Z").copy(
            userId = "me",
            userIdentityNumber = "7000000001",
            sharedUserFullName = "Bot",
            sharedUserAppId = "app",
        )
}
