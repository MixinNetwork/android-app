package one.mixin.android.job

import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.jakewharton.threetenabp.AndroidThreeTen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import one.mixin.android.MixinApplication
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.flow.MessageFlow
import one.mixin.android.db.pending.PendingDatabaseImp
import one.mixin.android.db.pending.PendingMessage
import one.mixin.android.event.MessageEventAction
import one.mixin.android.fts.FtsDatabase
import one.mixin.android.util.GsonHelper
import one.mixin.android.vo.ConversationCategory
import one.mixin.android.vo.ConversationStatus
import one.mixin.android.vo.MediaStatus
import one.mixin.android.vo.MessageCategory
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.TranscriptMessage
import one.mixin.android.vo.TranscriptMinimal
import one.mixin.android.vo.createConversation
import one.mixin.android.vo.createMessage
import one.mixin.android.websocket.BlazeMessageData
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = DecryptTranscriptMessageTest.TestApplication::class)
class DecryptTranscriptMessageTest {
    class TestApplication : MixinApplication() {
        override fun onCreate() {
            AndroidThreeTen.init(this)
            MixinApplication.appContext = this
            applicationScope = CoroutineScope(Dispatchers.Unconfined)
        }
    }

    private val originalId = UUID.randomUUID().toString()
    private val data = BlazeMessageData(
        conversationId = "group",
        userId = "sender",
        messageId = UUID.randomUUID().toString(),
        category = MessageCategory.SIGNAL_TRANSCRIPT.name,
        data = "",
        status = MessageStatus.DELIVERED.name,
        createdAt = "2026-01-01T00:00:00Z",
        updatedAt = "2026-01-01T00:00:00Z",
        source = "",
        representativeId = null,
        quoteMessageId = null,
        sessionId = "session",
    )
    private val gson = GsonHelper.customGson
    private lateinit var app: TestApplication
    private lateinit var db: MixinDatabase
    private lateinit var pending: PendingDatabaseImp
    private lateinit var fts: FtsDatabase
    private lateinit var handler: DecryptMessage

    private fun <T : RoomDatabase> inMemory(type: Class<T>): T =
        Room.inMemoryDatabaseBuilder(app, type).setDriver(AndroidSQLiteDriver()).allowMainThreadQueries().build()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = inMemory(MixinDatabase::class.java)
        pending = inMemory(PendingDatabaseImp::class.java)
        fts = inMemory(FtsDatabase::class.java)
        db.conversationDao().insert(
            createConversation(data.conversationId, ConversationCategory.GROUP.name, data.userId, ConversationStatus.SUCCESS.ordinal),
        )
        handler = DecryptMessage(app.applicationScope).apply {
            database = db
            messageDao = db.messageDao()
            pendingMessagesDao = pending.pendingMessageDao()
            transcriptMessageDao = db.transcriptDao()
            ftsDatabase = fts
        }
    }

    @After
    fun tearDown() {
        app.applicationScope.cancel()
        fts.close()
        pending.close()
        db.close()
    }

    private fun insertFailedMessage() {
        val message = createMessage(originalId, data.conversationId, data.userId, data.category, "ciphertext", data.createdAt, MessageStatus.FAILED.name)
        db.messageDao().insert(message)
        pending.pendingMessageDao().insert(PendingMessage(message))
    }

    private fun assertNoEnvelopeMessage() {
        assertNull(db.messageDao().findMessageById(data.messageId))
        assertNull(pending.pendingMessageDao().findMessageById(data.messageId))
        assertFalse(fts.messageMetaDao().checkMessageMetaExists(data.messageId))
        assertTrue(db.transcriptDao().getTranscript(data.messageId).isEmpty())
    }

    @Test
    fun redecryptRestoresOriginalMessageAndNestedEntriesFromRawJson() {
        insertFailedMessage()
        val updates = mutableListOf<String>()
        app.applicationScope.launch {
            MessageFlow.collect({ it.conversationId == data.conversationId && it.action == MessageEventAction.UPDATE }) {
                updates.addAll(it.ids)
            }
        }
        val plainText = """
            [
              {"transcript_id":"nested","message_id":"child","category":"SIGNAL_TEXT","created_at":"2025-12-31T00:00:00Z","content":"inside"},
              {"transcript_id":"$originalId","message_id":"nested","category":"SIGNAL_TRANSCRIPT","created_at":"2026-01-01T00:00:02Z","content":"[]"},
              {"transcript_id":"$originalId","message_id":"text","category":"SIGNAL_TEXT","created_at":"2026-01-01T00:00:01Z","user_full_name":"A","content":"你好 🌏"},
              {"transcript_id":"${data.messageId}","message_id":"other","category":"SIGNAL_TEXT","created_at":"2026-01-01T00:00:00Z","content":"unrelated"}
            ]
        """.trimIndent()

        handler.processRedecryptMessage(data, originalId, plainText)

        val saved = assertNotNull(db.messageDao().findMessageById(originalId))
        val cached = assertNotNull(pending.pendingMessageDao().findMessageById(originalId))
        for (message in listOf(saved, cached)) {
            assertEquals(data.status, message.status)
            assertEquals(MediaStatus.DONE.name, message.mediaStatus)
            val preview = gson.fromJson(message.content, Array<TranscriptMinimal>::class.java)
            assertEquals(listOf("你好 🌏", "[]"), preview.map { it.content })
            assertEquals("A", preview.first().name)
        }
        val root = db.transcriptDao().getTranscript(originalId)
        assertEquals(setOf("text", "nested"), root.map { it.messageId }.toSet())
        assertEquals("你好 🌏", root.single { it.messageId == "text" }.content)
        val child = db.transcriptDao().getTranscript("nested").single()
        assertEquals("child", child.messageId)
        assertEquals("inside", child.content)
        assertTrue(fts.messageMetaDao().checkMessageMetaExists(originalId))
        assertEquals(listOf(originalId), updates)
        assertNoEnvelopeMessage()
    }

    @Test
    fun mismatchedTranscriptLeavesFailedMessageAndIndexesUntouched() {
        insertFailedMessage()
        val plainText = """
            [{"transcript_id":"${data.messageId}","message_id":"other","category":"SIGNAL_TEXT","created_at":"${data.createdAt}","content":"wrong"}]
        """.trimIndent()

        handler.processRedecryptMessage(data, originalId, plainText)

        val saved = assertNotNull(db.messageDao().findMessageById(originalId))
        val cached = assertNotNull(pending.pendingMessageDao().findMessageById(originalId))
        for (message in listOf(saved, cached)) {
            assertEquals(MessageStatus.FAILED.name, message.status)
            assertEquals("ciphertext", message.content)
        }
        assertEquals(0L, db.transcriptDao().countTranscriptMessages())
        assertFalse(fts.messageMetaDao().checkMessageMetaExists(originalId))
        assertNoEnvelopeMessage()
    }

    @Test
    fun resendRebuildsNestedPayloadWithoutReplacingStoredPreview() {
        val preview = gson.toJson(listOf(TranscriptMinimal("A", data.category, "[]")))
        db.messageDao().insert(
            createMessage(originalId, data.conversationId, "me", data.category, preview, data.createdAt, MessageStatus.SENT.name),
        )
        db.transcriptDao().insertList(
            listOf(
                TranscriptMessage(originalId, "nested", "sender", "A", data.category, data.createdAt, "[]"),
                TranscriptMessage("nested", "child", "author", "B", MessageCategory.SIGNAL_TEXT.name, data.createdAt, "hello"),
                TranscriptMessage(
                    "nested", "photo", "author", "B", MessageCategory.SIGNAL_IMAGE.name, data.createdAt, "attachment",
                    mediaUrl = "photo.jpg", mediaStatus = MediaStatus.DONE.name, mediaKey = byteArrayOf(1, 2), mediaDigest = byteArrayOf(3, 4),
                ),
                TranscriptMessage("other", "unrelated", "author", "B", MessageCategory.SIGNAL_TEXT.name, data.createdAt, "skip"),
            ),
        )
        val stored = assertNotNull(db.messageDao().findMessageById(originalId, "me"))

        val outgoing = handler.createResendJob(stored, data).message

        assertNotEquals(originalId, outgoing.messageId)
        val entries = gson.fromJson(outgoing.content, Array<TranscriptMessage>::class.java)
        assertEquals(3, entries.size)
        val root = entries.single { it.transcriptId == originalId }
        assertEquals("nested", root.messageId)
        assertEquals(data.category, root.type)
        val child = entries.single { it.messageId == "child" }
        assertEquals(root.messageId, child.transcriptId)
        assertEquals("author", child.userId)
        assertEquals("hello", child.content)
        val photo = entries.single { it.messageId == "photo" }
        assertEquals(root.messageId, photo.transcriptId)
        assertEquals("attachment", photo.content)
        assertContentEquals(byteArrayOf(1, 2), photo.mediaKey)
        assertContentEquals(byteArrayOf(3, 4), photo.mediaDigest)
        assertNull(photo.mediaUrl)
        assertNull(photo.mediaStatus)
        assertEquals("photo.jpg", db.transcriptDao().getTranscriptByIdSync("nested", "photo")?.mediaUrl)
        assertEquals(preview, db.messageDao().findMessageById(originalId)?.content)
    }
}
