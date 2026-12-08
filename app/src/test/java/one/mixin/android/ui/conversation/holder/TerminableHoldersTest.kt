package one.mixin.android.ui.conversation.holder

import one.mixin.android.RxBus
import one.mixin.android.event.ExpiredEvent
import one.mixin.android.ui.conversation.holder.base.Terminable
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
}
