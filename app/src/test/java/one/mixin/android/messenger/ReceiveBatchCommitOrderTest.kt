package one.mixin.android.messenger

import android.content.Context
import android.os.Looper
import androidx.lifecycle.Observer
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows
import one.mixin.android.crypto.RatchetSenderKeyCache
import one.mixin.android.crypto.db.SignalDatabase
import one.mixin.android.crypto.vo.RatchetSenderKey
import one.mixin.android.crypto.vo.RatchetStatus
import one.mixin.android.db.HomeUnseenCounts
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.commitReceiveBatch
import one.mixin.android.vo.ConversationCategory
import one.mixin.android.vo.ConversationExt
import one.mixin.android.vo.ConversationStatus
import one.mixin.android.vo.ExpiredMessage
import one.mixin.android.vo.Hyperlink
import one.mixin.android.vo.MessageCategory
import one.mixin.android.vo.MessageHistory
import one.mixin.android.vo.MessageMention
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.ParticipantSession
import one.mixin.android.vo.RemoteMessageStatus
import one.mixin.android.vo.User
import one.mixin.android.vo.UserRelationship
import one.mixin.android.vo.createConversation
import one.mixin.android.vo.createMessage
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ReceiveBatchCommitOrderTest {
    private lateinit var mixinDb: MixinDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        mixinDb =
            Room.inMemoryDatabaseBuilder(context, MixinDatabase::class.java)
                .setDriver(AndroidSQLiteDriver())
                .allowMainThreadQueries()
                .build()
    }

    @After
    fun tearDown() {
        mixinDb.close()
    }

    @Test
    fun normalBatchEnforcesStrictMixinSignalPendingOrder() {
        val events = ArrayList<String>()
        ReceiveBatchCommitCoordinator.commitNormalBatch(
            commitMixinDb = { events.add("mixin") },
            commitSignalDb = { events.add("signal") },
            commitPendingDb = { events.add("pending") },
            discardSignalDb = { events.add("discard") },
        )
        assertEquals(listOf("mixin", "signal", "pending"), events)
    }

    @Test
    fun normalBatchDiscardsSignalWritesWhenMixinCommitFails() {
        val events = ArrayList<String>()
        assertFailsWith<IllegalStateException> {
            ReceiveBatchCommitCoordinator.commitNormalBatch(
                commitMixinDb = {
                    events.add("mixin-fail")
                    error("disk full")
                },
                commitSignalDb = { events.add("signal") },
                commitPendingDb = { events.add("pending") },
                discardSignalDb = { events.add("discard") },
            )
        }
        assertEquals(listOf("mixin-fail", "discard"), events)
    }

    @Test
    fun signalKeyBoundaryCommitsSignalBeforeHistoryAndPendingDelete() {
        val events = ArrayList<String>()
        ReceiveBatchCommitCoordinator.commitSignalKeyBoundary(
            commitSignalDb = { events.add("signal") },
            commitMixinDb = { events.add("mixin-history") },
            commitPendingDb = { events.add("pending-delete") },
            discardSignalDb = { events.add("discard") },
        )
        assertEquals(listOf("signal", "mixin-history", "pending-delete"), events)
    }

    @Test
    fun signalKeyBoundaryDoesNotWriteHistoryWhenSignalCommitFails() {
        val events = ArrayList<String>()
        assertFailsWith<IllegalStateException> {
            ReceiveBatchCommitCoordinator.commitSignalKeyBoundary(
                commitSignalDb = {
                    events.add("signal-fail")
                    error("signal io error")
                },
                commitMixinDb = { events.add("mixin-history") },
                commitPendingDb = { events.add("pending-delete") },
                discardSignalDb = { events.add("discard") },
            )
        }
        assertEquals(listOf("signal-fail", "discard"), events)
    }

    @Test
    fun commitReceiveBatchWritesCrossConversationAtomicallyAndIdempotently() {
        mixinDb.conversationDao().insert(
            createConversation("conv-1", ConversationCategory.GROUP.name, "owner-1", ConversationStatus.SUCCESS.ordinal),
        )
        mixinDb.conversationExtDao().insert(ConversationExt("conv-1", 0, "2026-01-01T00:00:00Z"))

        val batch = ReceiveBatchBuffer().apply {
            placeholderConversations["conv-2"] = "owner-2"
            participantSessions.add(ParticipantSession("conv-1", "sender-1", "sess-1"))
            hyperlinks.add(Hyperlink("https://mixin.one", "", "", "", null))
            addMessage(createMessage("m-1", "conv-1", "sender-1", MessageCategory.SIGNAL_TEXT.name, "hi 1", "2026-01-01T00:00:01Z", MessageStatus.DELIVERED.name))
            addMessage(createMessage("m-2", "conv-1", "sender-1", MessageCategory.SIGNAL_TEXT.name, "hi 2", "2026-01-01T00:00:02Z", MessageStatus.DELIVERED.name))
            addMessage(createMessage("m-3", "conv-2", "sender-2", MessageCategory.PLAIN_TEXT.name, "hello", "2026-01-01T00:00:03Z", MessageStatus.DELIVERED.name))
            remoteStatuses.add(RemoteMessageStatus("m-1", "conv-1", MessageStatus.DELIVERED.name))
            remoteStatuses.add(RemoteMessageStatus("m-2", "conv-1", MessageStatus.DELIVERED.name))
            remoteStatuses.add(RemoteMessageStatus("m-3", "conv-2", MessageStatus.DELIVERED.name))
            messageMentions.add(MessageMention("m-1", "conv-1", "[]", false))
            expiredMessages.add(ExpiredMessage("m-2", 60, null))
            messageHistories.add(MessageHistory("hist-1"))
        }

        val inserted = mixinDb.commitReceiveBatch(batch, accountId = "me")
        assertEquals(listOf("m-1", "m-2"), inserted["conv-1"])
        assertEquals(listOf("m-3"), inserted["conv-2"])
        assertEquals(2, mixinDb.conversationExtDao().getMessageCountByConversationId("conv-1"))
        assertEquals("m-2", mixinDb.conversationDao().findConversationById("conv-1")?.lastMessageId)
        assertEquals(2, mixinDb.conversationDao().findConversationById("conv-1")?.unseenMessageCount)
        assertEquals("m-3", mixinDb.conversationDao().findConversationById("conv-2")?.lastMessageId)
        assertEquals(1, mixinDb.conversationDao().findConversationById("conv-2")?.unseenMessageCount)
        assertNotNull(mixinDb.hyperlinkDao().findHyperlinkByLink("https://mixin.one"))
        assertNotNull(mixinDb.messageHistoryDao().findMessageHistoryById("hist-1"))
        assertNotNull(mixinDb.expiredMessageDao().getExpiredMessageById("m-2"))

        // Re-committing the exact same batch (crash replay) is 100% idempotent: zero double increments.
        val replayed = mixinDb.commitReceiveBatch(batch, accountId = "me")
        assertTrue(replayed.isEmpty())
        assertEquals(2, mixinDb.conversationExtDao().getMessageCountByConversationId("conv-1"))
        assertEquals(2, mixinDb.conversationDao().findConversationById("conv-1")?.unseenMessageCount)
        assertEquals(1, mixinDb.conversationDao().findConversationById("conv-2")?.unseenMessageCount)
    }

    @Test
    fun aggregateHomeUnseenCountsMatchesAllCategories() {
        mixinDb.userDao().insertList(
            listOf(
                User("u-friend", "1001", UserRelationship.FRIEND.name, "", "Friend", null, null, false, null, null),
                User("u-bot", "70001001", UserRelationship.FRIEND.name, "", "Bot", null, null, false, null, null, appId = "app-1"),
                User("u-stranger", "1002", UserRelationship.STRANGER.name, "", "Stranger", null, null, false, null, null),
            ),
        )
        mixinDb.conversationDao().insertList(
            listOf(
                createConversation("c-contact", ConversationCategory.CONTACT.name, "u-friend", ConversationStatus.SUCCESS.ordinal),
                createConversation("c-group", ConversationCategory.GROUP.name, "u-friend", ConversationStatus.SUCCESS.ordinal),
                createConversation("c-bot", ConversationCategory.CONTACT.name, "u-bot", ConversationStatus.SUCCESS.ordinal),
                createConversation("c-stranger", ConversationCategory.CONTACT.name, "u-stranger", ConversationStatus.SUCCESS.ordinal),
                createConversation("c-read", ConversationCategory.CONTACT.name, "u-friend", ConversationStatus.SUCCESS.ordinal),
            ),
        )
        mixinDb.remoteMessageStatusDao().insertDelivered(
            "c-contact",
            listOf(RemoteMessageStatus("rm-1", "c-contact", MessageStatus.DELIVERED.name)),
        )
        mixinDb.remoteMessageStatusDao().insertDelivered(
            "c-group",
            listOf(RemoteMessageStatus("rm-2", "c-group", MessageStatus.DELIVERED.name)),
        )
        mixinDb.remoteMessageStatusDao().insertDelivered(
            "c-bot",
            listOf(RemoteMessageStatus("rm-3", "c-bot", MessageStatus.DELIVERED.name)),
        )
        mixinDb.remoteMessageStatusDao().insertDelivered(
            "c-stranger",
            listOf(RemoteMessageStatus("rm-4", "c-stranger", MessageStatus.DELIVERED.name)),
        )

        val liveData = mixinDb.conversationDao().observeHomeUnseenCounts()
        var observed: HomeUnseenCounts? = null
        val observer =
            Observer<HomeUnseenCounts> { value ->
                observed = value
            }
        liveData.observeForever(observer)
        try {
            val deadline = System.currentTimeMillis() + 5_000L
            while (observed == null && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(20)
            }
            val counts = assertNotNull(observed)
            assertEquals(4, counts.allCount)
            assertEquals(1, counts.contactsCount)
            assertEquals(1, counts.groupsCount)
            assertEquals(1, counts.botsCount)
            assertEquals(1, counts.strangersCount)
        } finally {
            liveData.removeObserver(observer)
        }
    }

    @Test
    fun pendingMessageCounterClampsAtZeroAndResetsAcrossScopes() {
        val counter = PendingMessageCounter()
        counter.initialize(scopeVersion = 1L, initialCount = 10)
        assertEquals(10, counter.countFlow.value)

        counter.onEnqueued(5)
        assertEquals(15, counter.countFlow.value)

        counter.onDequeued(20)
        assertEquals(0, counter.countFlow.value)

        counter.initialize(scopeVersion = 1L, initialCount = 999)
        assertEquals(0, counter.countFlow.value, "Same scope version must not re-initialize")

        counter.initialize(scopeVersion = 2L, initialCount = 42)
        assertEquals(42, counter.countFlow.value)
    }

    @Test
    fun pendingMessageCounterHandlesConcurrentEnqueueAndDequeueAtomically() {
        val counter = PendingMessageCounter()
        counter.initialize(scopeVersion = 1L, initialCount = 0)
        val threads = 8
        val iterations = 1000
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        repeat(threads) { idx ->
            Thread {
                start.await()
                repeat(iterations) {
                    if (idx % 2 == 0) {
                        counter.onEnqueued(1)
                    } else {
                        counter.onEnqueued(1)
                        counter.onDequeued(1)
                    }
                }
                done.countDown()
            }.start()
        }
        start.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals((threads / 2) * iterations, counter.countFlow.value)
    }

    @Test
    fun receiveMetadataCacheEvictsConversationsSessionsAndClearsOnLogout() {
        val cache = ReceiveMetadataCache()
        val scope = 1L
        cache.putConversationStatus(scope, "conv-a", ConversationStatus.SUCCESS.ordinal)
        cache.putConversationStatus(scope, "conv-b", ConversationStatus.SUCCESS.ordinal)
        cache.markParticipantSessionKnown(scope, "conv-a", "u1", "s1")
        cache.markParticipantSessionKnown(scope, "conv-a", "u2", "s2")
        cache.markParticipantSessionKnown(scope, "conv-b", "u1", "s1")

        cache.evictParticipantSessionsByUser("conv-a", "u1")
        assertFalse(cache.isParticipantSessionKnown(scope, "conv-a", "u1", "s1"))
        assertTrue(cache.isParticipantSessionKnown(scope, "conv-a", "u2", "s2"))
        assertTrue(cache.isParticipantSessionKnown(scope, "conv-b", "u1", "s1"))

        cache.evictConversation("conv-a")
        assertNull(cache.getConversationStatus(scope, "conv-a"))
        assertFalse(cache.isParticipantSessionKnown(scope, "conv-a", "u2", "s2"))
        assertEquals(ConversationStatus.SUCCESS.ordinal, cache.getConversationStatus(scope, "conv-b"))
        assertTrue(cache.isParticipantSessionKnown(scope, "conv-b", "u1", "s1"))

        cache.clear()
        assertNull(cache.getConversationStatus(scope, "conv-b"))
        assertFalse(cache.isParticipantSessionKnown(scope, "conv-b", "u1", "s1"))
    }

    @Test
    fun ratchetSenderKeyCacheClearsAndReloadsAcrossLogoutAndScopeSwitch() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val signalDb =
            Room.inMemoryDatabaseBuilder(context, SignalDatabase::class.java)
                .setDriver(AndroidSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        try {
            val dao = signalDb.ratchetSenderKeyDao()
            val cache = RatchetSenderKeyCache()
            cache.put(dao, RatchetSenderKey("group-1", "u1.1", RatchetStatus.REQUESTING.name, "m1", "2026-01-01T00:00:00Z"), scopeVersion = 1L)
            assertEquals(RatchetStatus.REQUESTING.name, cache.getStatus(dao, "group-1", "u1.1", scopeVersion = 1L))

            // Simulate logout: DB wiped + cache cleared
            runBlocking { signalDb.clearAllTables() }
            cache.clear()
            assertNull(cache.getStatus(dao, "group-1", "u1.1", scopeVersion = 2L))
        } finally {
            signalDb.close()
        }
    }
}
