package one.mixin.android.ui.common

import android.content.Context
import android.content.Intent
import androidx.emoji2.text.EmojiCompat
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.android.internal.managers.ActivityComponentManager
import one.mixin.android.MixinApplication
import one.mixin.android.session.Session
import one.mixin.android.ui.imageeditor.ImageEditorActivity
import one.mixin.android.ui.landing.LandingActivity
import one.mixin.android.ui.preview.TextPreviewActivity
import one.mixin.android.vo.Account
import one.mixin.android.widget.linktext.AutoLinkTextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ActivityMissingExtrasGuardTest.ShadowActivityComponentManager::class])
class ActivityMissingExtrasGuardTest {
    private var previousAccount: Account? = null
    private var previousContext: Context? = null

    @Before
    fun setUp() {
        previousAccount = ReflectionHelpers.getField(Session, "self")
        previousContext = ReflectionHelpers.getStaticField(MixinApplication::class.java, "appContext")
        MixinApplication.appContext = ApplicationProvider.getApplicationContext()
        MixinApplication.appContext.getSharedPreferences(Session.PREF_SESSION, Context.MODE_PRIVATE).edit().clear().commit()
        ReflectionHelpers.setField(Session, "self", null)
    }

    @After
    fun tearDown() {
        ReflectionHelpers.setField(Session, "self", previousAccount)
        ReflectionHelpers.setStaticField(MixinApplication::class.java, "appContext", previousContext)
    }

    @Test
    fun avatarActivityMissingUrlFinishesSafely() {
        val controller = Robolectric.buildActivity(AvatarActivity::class.java, Intent())
        try {
            controller.create()
            assertTrue(controller.get().isFinishing)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun imageEditorActivityMissingUriFinishesSafely() {
        val controller = Robolectric.buildActivity(ImageEditorActivity::class.java, Intent())
        try {
            controller.create()
            assertTrue(controller.get().isFinishing)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun textPreviewActivityMissingAccountRedirectsToLanding() {
        val controller = Robolectric.buildActivity(TextPreviewActivity::class.java, Intent())
        ReflectionHelpers.setField(controller.get(), "injected", true)
        try {
            controller.create()
            val activity = controller.get()
            assertTrue(activity.isFinishing)
            val redirect = shadowOf(activity).nextStartedActivity
            assertEquals(LandingActivity::class.java.name, redirect.component?.className)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun textPreviewActivityMissingExtrasFinishesSafely() {
        ReflectionHelpers.setField(Session, "self", mock(Account::class.java))
        val controller = Robolectric.buildActivity(TextPreviewActivity::class.java, Intent())
        ReflectionHelpers.setField(controller.get(), "injected", true)
        try {
            controller.create()
            val activity = controller.get()
            assertTrue(activity.isFinishing)
            assertNull(shadowOf(activity).nextStartedActivity)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun autoLinkTextViewAcceptsNullText() {
        if (!EmojiCompat.isConfigured()) {
            EmojiCompat.init(
                object : EmojiCompat.Config(
                    EmojiCompat.MetadataRepoLoader { callback -> callback.onFailed(null) },
                ) {},
            )
        }
        val view = AutoLinkTextView(ApplicationProvider.getApplicationContext(), null)
        view.text = null
        assertEquals("", view.text.toString())
    }

    @Implements(ActivityComponentManager::class, isInAndroidSdk = false)
    class ShadowActivityComponentManager {
        @Implementation
        fun initSavedStateHandleHolders() = Unit

        @Implementation
        fun clearSavedStateHandleHolders() = Unit
    }
}
