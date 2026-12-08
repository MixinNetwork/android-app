package one.mixin.android.ui.conversation.holder

import android.app.Activity
import android.view.LayoutInflater
import com.google.gson.Gson
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.databinding.ItemChatUnknownBinding
import one.mixin.android.event.ExpiredEvent
import one.mixin.android.session.Session
import one.mixin.android.ui.conversation.adapter.MessageAdapter
import one.mixin.android.ui.conversation.holder.base.Terminable
import one.mixin.android.vo.Account
import one.mixin.android.vo.MessageCategory
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.create
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = SystemHolderTest.TestApplication::class, manifest = Config.NONE, sdk = [29])
class TerminableHoldersTest {
    @Test
    fun expirableMessageHoldersImplementTerminable() {
        val expirableHolders = listOf(
            ActionCardHolder::class.java,
            ActionsCardHolder::class.java,
            ActionHolder::class.java,
            HyperlinkHolder::class.java,
            ImageCaptionHolder::class.java,
            UnknownHolder::class.java,
            TextHolder::class.java,
            TextQuoteHolder::class.java,
            PostHolder::class.java,
            ImageHolder::class.java,
            ImageQuoteHolder::class.java,
            FileHolder::class.java,
            FileQuoteHolder::class.java,
            AudioHolder::class.java,
            AudioQuoteHolder::class.java,
            StickerHolder::class.java,
            ContactCardHolder::class.java,
            ContactCardQuoteHolder::class.java,
            VideoHolder::class.java,
            VideoQuoteHolder::class.java,
            CallHolder::class.java,
            GroupCallHolder::class.java,
            LocationHolder::class.java,
            TranscriptHolder::class.java,
            RecallHolder::class.java,
        )

        expirableHolders.forEach { holderClass ->
            assertTrue(
                Terminable::class.java.isAssignableFrom(holderClass),
                "${holderClass.simpleName} should implement Terminable",
            )
        }
    }

    @Test
    fun nonExpirableHoldersDoNotImplementTerminable() {
        val nonExpirableHolders = listOf(
            SystemHolder::class.java,
            SnapshotHolder::class.java,
            SafeSnapshotHolder::class.java,
            SafeInscriptionHolder::class.java,
            PinMessageHolder::class.java,
            WaitingHolder::class.java,
            SecretHolder::class.java,
            StrangerHolder::class.java,
            TransparentHolder::class.java,
        )

        nonExpirableHolders.forEach { holderClass ->
            assertFalse(
                Terminable::class.java.isAssignableFrom(holderClass),
                "${holderClass.simpleName} should not implement Terminable",
            )
        }
    }

    @Test
    fun onReadPublishesExpiredEventOnlyWhenExpireInSetAndExpireAtMissing() {
        val events = mutableListOf<ExpiredEvent>()
        val disposable = RxBus.listen(ExpiredEvent::class.java).subscribe { events += it }
        try {
            val terminable = object : Terminable {}
            terminable.onRead("msg-1", 60L, null)
            terminable.onRead("msg-2", 60L, 1_700_000_000L)
            terminable.onRead("msg-3", null, null)

            assertEquals(1, events.size)
            assertEquals("msg-1", events.single().messageId)
            assertEquals(60L, events.single().expireIn)
            assertEquals(null, events.single().expireAt)
        } finally {
            disposable.dispose()
        }
    }

    @Test
    fun unknownHolderTriggersExpirationWithoutEnablingSwipeToReply() {
        val previousAccount: Account? = ReflectionHelpers.getField(Session, "self")
        ReflectionHelpers.setField(Session, "self", Gson().fromJson("{\"user_id\":\"me\"}", Account::class.java))
        val events = mutableListOf<ExpiredEvent>()
        val disposable = RxBus.listen(ExpiredEvent::class.java).subscribe { events += it }
        try {
            val activity = Robolectric.buildActivity(Activity::class.java).create().start().resume().visible().get()
            activity.setTheme(R.style.AppTheme)
            val binding = ItemChatUnknownBinding.inflate(LayoutInflater.from(activity))
            activity.setContentView(binding.root)
            val holder = UnknownHolder(binding)
            val message = create(MessageCategory.APP_BUTTON_GROUP.name, "2026-01-01T00:00:00Z").copy(
                messageId = "unknown-btn-1",
                userId = "bot",
                status = MessageStatus.UNKNOWN.name,
                content = "aW52YWxpZA==",
                expireIn = 60L,
                expireAt = null,
            )

            assertFalse(message.canNotReply())
            holder.bind(
                messageItem = message,
                isLast = true,
                isFirst = false,
                hasSelect = false,
                isSelect = false,
                onItemListener = object : MessageAdapter.OnItemListener() {},
            )

            assertTrue(holder.canNotReply)
            assertEquals(1, events.size)
            assertEquals("unknown-btn-1", events.single().messageId)
            assertEquals(60L, events.single().expireIn)
            assertEquals(null, events.single().expireAt)
        } finally {
            disposable.dispose()
            ReflectionHelpers.setField(Session, "self", previousAccount)
        }
    }
}
