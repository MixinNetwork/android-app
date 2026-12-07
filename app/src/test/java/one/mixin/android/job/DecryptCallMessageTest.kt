package one.mixin.android.job

import android.app.BackgroundServiceStartNotAllowedException
import android.content.ComponentName
import android.content.Intent
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import one.mixin.android.MixinApplication
import one.mixin.android.db.MixinDatabase
import one.mixin.android.session.CurrentUserScopeManager
import one.mixin.android.vo.CallStateLiveData
import one.mixin.android.vo.ConversationCategory
import one.mixin.android.vo.ConversationStatus
import one.mixin.android.vo.MessageCategory
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.createAckJob
import one.mixin.android.vo.createConversation
import one.mixin.android.websocket.ACKNOWLEDGE_MESSAGE_RECEIPTS
import one.mixin.android.websocket.BlazeAckMessage
import one.mixin.android.websocket.BlazeMessageData
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = DecryptCallMessageTest.TestApplication::class)
class DecryptCallMessageTest {
    class TestApplication : MixinApplication() {
        override fun onCreate() {
            MixinApplication.appContext = this
            applicationScope = CoroutineScope(Dispatchers.Unconfined)
        }

        override fun startService(service: Intent): ComponentName? = throw BackgroundServiceStartNotAllowedException("denied")
    }

    @Test
    fun storesLiveInviteWithOriginalDetailsAndQueuesReadReceiptWhenStartIsDenied() {
        val app = ApplicationProvider.getApplicationContext<TestApplication>()
        val db = Room.inMemoryDatabaseBuilder(app, MixinDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        try {
            val invite = BlazeMessageData(
                conversationId = "group",
                userId = "caller",
                messageId = "invite",
                category = MessageCategory.KRAKEN_INVITE.name,
                data = "",
                status = MessageStatus.DELIVERED.name,
                createdAt = "2026-01-01T00:00:00Z",
                updatedAt = "2026-01-01T00:00:00Z",
                source = "",
                representativeId = null,
                quoteMessageId = null,
                sessionId = "session",
            )
            db.conversationDao().insert(
                createConversation(invite.conversationId, ConversationCategory.GROUP.name, invite.userId, ConversationStatus.SUCCESS.ordinal),
            )
            val handler = DecryptCallMessage(CallStateLiveData(), app.applicationScope).apply {
                database = db
                conversationDao = db.conversationDao()
                messageDao = db.messageDao()
                messageHistoryDao = db.messageHistoryDao()
                jobDao = db.jobDao()
                currentUserScopeManager = CurrentUserScopeManager(app)
                ReflectionHelpers.setField(this, "injectedScopeVersion", currentUserScopeManager.getScopeVersion())
            }

            handler.onRun(invite)

            val saved = assertNotNull(db.messageDao().findMessageById(invite.messageId))
            assertEquals(invite.conversationId, saved.conversationId)
            assertEquals(invite.userId, saved.userId)
            assertEquals(invite.category, saved.category)
            assertEquals(invite.createdAt, saved.createdAt)
            assertEquals(invite.status, saved.status)
            val ack = createAckJob(ACKNOWLEDGE_MESSAGE_RECEIPTS, BlazeAckMessage(invite.messageId, MessageStatus.READ.name))
            assertNotNull(db.jobDao().findJobById(ack.jobId))
        } finally {
            db.close()
            app.applicationScope.cancel()
        }
    }
}
