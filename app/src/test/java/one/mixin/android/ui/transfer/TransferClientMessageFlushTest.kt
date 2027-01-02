package one.mixin.android.ui.transfer

import kotlinx.serialization.ExperimentalSerializationApi
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalSerializationApi::class)
class TransferClientMessageFlushTest {
    @Test
    fun `messages are indexed only after their batch is inserted`() {
        val events = mutableListOf<String>()
        val pending = mutableListOf("m1", "m2")

        val flushed =
            TransferClient.flushPendingMessages(
                pending,
                insertMessages = { batch -> events.add("insert:${batch.joinToString(",")}") },
                indexMessage = { events.add("index:$it") },
            )

        assertTrue(flushed)
        assertEquals(listOf("insert:m1,m2", "index:m1", "index:m2"), events)
        assertTrue(pending.isEmpty())
    }
}
