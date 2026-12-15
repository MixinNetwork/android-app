package one.mixin.android.job

import one.mixin.android.MixinApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationNotificationTest {
    private val previousConversationId = MixinApplication.conversationId
    private val conversationId = "conversation"
    private val events = mutableListOf<String>()

    @After
    fun restoreConversation() {
        MixinApplication.conversationId = previousConversationId
    }

    @Test
    fun skipsNotificationWhenConversationIsAlreadyOpen() {
        MixinApplication.conversationId = conversationId

        assertFalse(publish())
        assertTrue(events.isEmpty())
    }

    @Test
    fun cancelsNotificationWhenConversationOpensDuringPublication() {
        MixinApplication.conversationId = null

        assertFalse(publish { MixinApplication.conversationId = conversationId })
        assertEquals(listOf("publish", "cancel:$conversationId"), events)
    }

    @Test
    fun keepsNotificationWhenAnotherConversationIsOpen() {
        MixinApplication.conversationId = "other"

        assertTrue(publish())
        assertEquals(listOf("publish"), events)
    }

    private fun publish(onPublish: () -> Unit = {}): Boolean =
        publishConversationNotification(conversationId, cancel = { events.add("cancel:$it") }) {
            events.add("publish")
            onPublish()
        }
}
