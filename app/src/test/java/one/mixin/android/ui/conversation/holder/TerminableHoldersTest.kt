package one.mixin.android.ui.conversation.holder

import android.app.Activity
import android.view.LayoutInflater
import androidx.recyclerview.widget.RecyclerView
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.databinding.ItemChatUnknownBinding
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.flow.MessageFlow
import one.mixin.android.db.pending.PendingDatabaseImp
import one.mixin.android.event.ExpiredEvent
import one.mixin.android.event.MessageEventAction
import one.mixin.android.extension.base64Encode
import one.mixin.android.job.DecryptMessage
import one.mixin.android.session.CurrentUserScopeManager
import one.mixin.android.session.Session
import one.mixin.android.ui.conversation.adapter.MessageAdapter
import one.mixin.android.ui.conversation.chat.ChatItemCallback
import one.mixin.android.ui.conversation.holder.base.Terminable
import one.mixin.android.vo.Account
import one.mixin.android.vo.ConversationCategory
import one.mixin.android.vo.ConversationStatus
import one.mixin.android.vo.MessageCategory
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.createConversation
import one.mixin.android.vo.createSystemUser
import one.mixin.android.websocket.BlazeMessageData
import one.mixin.android.websocket.LIST_PENDING_MESSAGES
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
    fun receivedInvalidButtonUsesStoredExpirationWithoutEnablingSwipeToReply() = withMessageHandler { db, handler, events ->
        val incoming = button("incoming", "bot")
        handler.onRun(incoming.copy(messageId = "valid", data = buttonContent("green")))
        assertEquals(MessageStatus.DELIVERED.name, handler.pendingMessagesDao.findMessageById("valid")?.status)
        handler.onRun(incoming)

        assertEquals(MessageStatus.UNKNOWN.name, db.messageDao().findMessageById(incoming.messageId)?.status)
        val expiration = assertNotNull(db.expiredMessageDao().getExpiredMessageById(incoming.messageId))
        assertEquals(60L, expiration.expireIn)
        assertNull(expiration.expireAt)
        val message = assertNotNull(runBlocking { db.messageDao().suspendFindMessageItemById(incoming.conversationId, incoming.messageId) })
        assertEquals(expiration.expireIn, message.expireIn)
        assertNull(message.expireAt)
        assertFalse(message.canNotReply())
        assertTrue(events.isEmpty())

        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(R.style.AppTheme)
        val binding = ItemChatUnknownBinding.inflate(LayoutInflater.from(activity))
        activity.setContentView(binding.root)
        val holder = UnknownHolder(binding)
        holder.bind(
            message, isLast = true, isFirst = false, hasSelect = false, isSelect = false,
            onItemListener = object : MessageAdapter.OnItemListener() {},
        )
        val callback = ChatItemCallback(
            activity,
            object : ChatItemCallback.ItemCallbackListener {
                override fun onSwiped(position: Int) = Unit
            },
        )
        assertEquals(0, callback.getMovementFlags(RecyclerView(activity), holder))
        assertEquals(incoming.messageId, events.single().messageId)
        assertEquals(60L, events.single().expireIn)
        assertNull(events.single().expireAt)
    }

    @Test
    fun selfSentInvalidButtonKeepsItsDeadlineAndSkipsAlreadyExpiredMessages() = withMessageHandler { db, handler, events ->
        val now = Instant.now()
        val active = button("active", "me", now)
        val expired = button("expired", "me", now.minusSeconds(120))
        val inserted = mutableListOf<String>()
        val collector = MixinApplication.get().applicationScope.launch {
            MessageFlow.collect({ it.conversationId == active.conversationId && it.action == MessageEventAction.INSERT }) {
                inserted += it.ids
            }
        }
        try {
            handler.onRun(active)
            handler.onRun(expired)
            val deadline = now.epochSecond + 60
            assertEquals(MessageStatus.UNKNOWN.name, db.messageDao().findMessageById(active.messageId)?.status)
            val expiration = assertNotNull(db.expiredMessageDao().getExpiredMessageById(active.messageId))
            assertEquals(60L, expiration.expireIn)
            assertEquals(deadline, expiration.expireAt)
            assertEquals(active.messageId, events.single().messageId)
            assertNull(events.single().expireIn)
            assertEquals(deadline, events.single().expireAt)
            assertNull(db.messageDao().findMessageById(expired.messageId))
            assertNull(db.expiredMessageDao().getExpiredMessageById(expired.messageId))
            assertEquals(listOf(active.messageId), inserted)
        } finally {
            collector.cancel()
        }
    }

    private fun button(messageId: String, sender: String, createdAt: Instant = Instant.now()) = BlazeMessageData(
        conversationId = "chat",
        userId = sender,
        messageId = messageId,
        category = MessageCategory.APP_BUTTON_GROUP.name,
        data = buttonContent("invalid-color"),
        status = MessageStatus.DELIVERED.name,
        createdAt = createdAt.toString(),
        updatedAt = createdAt.toString(),
        source = LIST_PENDING_MESSAGES,
        representativeId = null,
        quoteMessageId = null,
        sessionId = "session",
        expireIn = 60L,
    )

    private fun buttonContent(color: String) = """[{"label":"Open","action":"","color":"$color"}]""".base64Encode()

    private fun withMessageHandler(test: (MixinDatabase, DecryptMessage, List<ExpiredEvent>) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<MixinApplication>()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        app.applicationScope = scope
        val db = Room.inMemoryDatabaseBuilder(app, MixinDatabase::class.java)
            .setDriver(AndroidSQLiteDriver()).allowMainThreadQueries().build()
        val pending = Room.inMemoryDatabaseBuilder(app, PendingDatabaseImp::class.java)
            .setDriver(AndroidSQLiteDriver()).allowMainThreadQueries().build()
        val previousAccount: Account? = ReflectionHelpers.getField(Session, "self")
        val events = mutableListOf<ExpiredEvent>()
        val disposable = RxBus.listen(ExpiredEvent::class.java).subscribe { events += it }
        try {
            ReflectionHelpers.setField(Session, "self", Gson().fromJson("""{"user_id":"me"}""", Account::class.java))
            db.userDao().insert(createSystemUser().copy(userId = "bot"))
            db.conversationDao().insert(createConversation("chat", ConversationCategory.GROUP.name, "me", ConversationStatus.SUCCESS.ordinal))
            val handler = DecryptMessage(scope).apply {
                database = db
                messageDao = db.messageDao()
                expiredMessageDao = db.expiredMessageDao()
                jobDao = db.jobDao()
                messageHistoryDao = db.messageHistoryDao()
                conversationDao = db.conversationDao()
                participantSessionDao = db.participantSessionDao()
                pendingMessagesDao = pending.pendingMessageDao()
                currentUserScopeManager = CurrentUserScopeManager(app)
                ReflectionHelpers.setField(this, "injectedScopeVersion", currentUserScopeManager.getScopeVersion())
            }
            test(db, handler, events)
        } finally {
            disposable.dispose()
            ReflectionHelpers.setField(Session, "self", previousAccount)
            scope.cancel()
            pending.close()
            db.close()
        }
    }
}
