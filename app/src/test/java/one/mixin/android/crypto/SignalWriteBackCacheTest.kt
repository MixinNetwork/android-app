package one.mixin.android.crypto

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import one.mixin.android.crypto.db.SignalDatabase
import one.mixin.android.crypto.storage.MixinPreKeyStore
import one.mixin.android.crypto.storage.MixinSenderKeyStore
import one.mixin.android.crypto.storage.MixinSessionStore
import one.mixin.android.crypto.storage.SignalBatchGate
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.whispersystems.libsignal.InvalidKeyIdException
import org.whispersystems.libsignal.SignalProtocolAddress
import org.whispersystems.libsignal.ecc.Curve
import org.whispersystems.libsignal.groups.GroupCipher
import org.whispersystems.libsignal.groups.GroupSessionBuilder
import org.whispersystems.libsignal.groups.SenderKeyName
import org.whispersystems.libsignal.state.PreKeyRecord
import org.whispersystems.libsignal.state.SessionRecord
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class SignalWriteBackCacheTest {
    private lateinit var signalDb: SignalDatabase
    private lateinit var batchGate: SignalBatchGate
    private lateinit var sessionStore: MixinSessionStore
    private lateinit var senderKeyStore: MixinSenderKeyStore
    private lateinit var preKeyStore: MixinPreKeyStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        signalDb =
            Room.inMemoryDatabaseBuilder(context, SignalDatabase::class.java)
                .setDriver(AndroidSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        batchGate = SignalBatchGate()
        sessionStore = MixinSessionStore(signalDb.sessionDao(), batchGate)
        senderKeyStore = MixinSenderKeyStore(signalDb.senderKeyDao(), batchGate)
        preKeyStore = MixinPreKeyStore(signalDb.preKeyDao(), signalDb.signedPreKeyDao(), batchGate)
    }

    @After
    fun tearDown() {
        signalDb.close()
    }

    @Test
    fun sessionWriteBackDefersWritesUntilFlushAndIsolatesMutations() {
        val address = SignalProtocolAddress("alice", 1)
        sessionStore.beginBatch()

        val record1 = SessionRecord().apply { sessionState.localRegistrationId = 101 }
        sessionStore.storeSession(address, record1)
        assertNull(signalDb.sessionDao().getSession("alice", 1), "Dirty session must not be written before flush")
        assertTrue(sessionStore.hasPendingWrites())

        // Mutating a loaded copy without storing back (simulating failed decrypt) must not corrupt cached bytes.
        val loaded = sessionStore.loadSession(address)
        assertEquals(101, loaded.sessionState.localRegistrationId)
        loaded.sessionState.localRegistrationId = 999
        val loadedAgain = sessionStore.loadSession(address)
        assertEquals(101, loadedAgain.sessionState.localRegistrationId)

        // Multiple updates in the same batch coalesce to one DB write on flush.
        val record2 = SessionRecord().apply { sessionState.localRegistrationId = 202 }
        sessionStore.storeSession(address, record2)
        val flushedCount = sessionStore.flushPendingWritesLocked()
        assertEquals(1, flushedCount)
        assertFalse(sessionStore.hasPendingWrites())

        val persisted = assertNotNull(signalDb.sessionDao().getSession("alice", 1))
        assertEquals(202, SessionRecord(persisted.record).sessionState.localRegistrationId)
        sessionStore.endBatch()
    }

    @Test
    fun sessionDiscardBatchNeverPersistsBufferedState() {
        val address = SignalProtocolAddress("bob", 1)
        sessionStore.beginBatch()
        val record = SessionRecord().apply { sessionState.localRegistrationId = 77 }
        sessionStore.storeSession(address, record)
        assertTrue(sessionStore.hasPendingWrites())

        sessionStore.discardBatch()
        assertFalse(sessionStore.hasPendingWrites())
        assertNull(signalDb.sessionDao().getSession("bob", 1))
    }

    @Test
    fun nonBatchThreadBlocksDuringActiveBatchAndNeverObservesUncommittedDirtyState() {
        val address = SignalProtocolAddress("charlie", 1)
        // Persist initial committed state v1
        sessionStore.storeSession(address, SessionRecord().apply { sessionState.localRegistrationId = 100 })

        sessionStore.beginBatch()
        // Batch writes uncommitted state v2
        sessionStore.storeSession(address, SessionRecord().apply { sessionState.localRegistrationId = 200 })

        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        var observedRegId = -1
        var workerError: Throwable? = null
        Thread {
            started.countDown()
            try {
                observedRegId = sessionStore.loadSession(address).sessionState.localRegistrationId
            } catch (t: Throwable) {
                workerError = t
            } finally {
                finished.countDown()
            }
        }.start()

        assertTrue(started.await(5, TimeUnit.SECONDS))
        // Non-batch thread must remain blocked while batch is uncommitted
        assertFalse(finished.await(150, TimeUnit.MILLISECONDS), "Non-batch thread must wait until batch completes")

        // Simulate MixinDatabase failure -> discard batch (releases gate without persisting v2)
        sessionStore.discardBatch()

        assertTrue(finished.await(5, TimeUnit.SECONDS))
        assertNull(workerError)
        assertEquals(100, observedRegId, "Non-batch thread must see committed v1, never discarded dirty v2")
    }

    @Test
    fun concurrentNonBatchWriteWaitsForFlushAndIsNeverOverwrittenByStaleBatch() {
        val address = SignalProtocolAddress("dave", 1)
        sessionStore.storeSession(address, SessionRecord().apply { sessionState.localRegistrationId = 1 })

        sessionStore.beginBatch()
        sessionStore.storeSession(address, SessionRecord().apply { sessionState.localRegistrationId = 2 })

        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        var readBeforeWrite = -1
        var workerError: Throwable? = null
        Thread {
            started.countDown()
            try {
                readBeforeWrite = sessionStore.loadSession(address).sessionState.localRegistrationId
                sessionStore.storeSession(address, SessionRecord().apply { sessionState.localRegistrationId = 3 })
            } catch (t: Throwable) {
                workerError = t
            } finally {
                finished.countDown()
            }
        }.start()

        assertTrue(started.await(5, TimeUnit.SECONDS))
        assertFalse(finished.await(150, TimeUnit.MILLISECONDS))

        // Commit batch atomically then release batch ownership
        assertEquals(1, sessionStore.flushPendingWritesLocked())
        sessionStore.endBatch()

        assertTrue(finished.await(5, TimeUnit.SECONDS))
        assertNull(workerError)
        assertEquals(2, readBeforeWrite, "Non-batch thread must read flushed v2")
        val finalPersisted = assertNotNull(signalDb.sessionDao().getSession("dave", 1))
        assertEquals(3, SessionRecord(finalPersisted.record).sessionState.localRegistrationId, "v3 must not be clobbered by v2")
    }

    @Test
    fun archiveSiblingSessionsUpdatesBatchCacheCoherently() {
        val dev1 = SignalProtocolAddress("eve", 1)
        val dev2 = SignalProtocolAddress("eve", 2)
        sessionStore.storeSession(dev1, SessionRecord().apply { sessionState.localRegistrationId = 11 })
        sessionStore.storeSession(dev2, SessionRecord().apply { sessionState.localRegistrationId = 22 })

        sessionStore.beginBatch()
        // Update dev2 in batch cache only
        val updatedDev2 = sessionStore.loadSession(dev2).apply { sessionState.localRegistrationId = 222 }
        sessionStore.storeSession(dev2, updatedDev2)

        // Archive sibling sessions for dev1 (should archive dev2 from batch cache and mark it dirty)
        sessionStore.archiveSiblingSessions(dev1)
        val dev2InBatch = sessionStore.loadSession(dev2)
        assertTrue(dev2InBatch.previousSessionStates.any { it.localRegistrationId == 222 })

        assertEquals(1, sessionStore.flushPendingWritesLocked())
        sessionStore.endBatch()

        val persistedDev2 = assertNotNull(signalDb.sessionDao().getSession("eve", 2))
        assertTrue(SessionRecord(persistedDev2.record).previousSessionStates.any { it.localRegistrationId == 222 })
    }

    @Test
    fun senderKeyWriteBackCoalescesAndSupportsDiscard() {
        val name = SenderKeyName("group-1", SignalProtocolAddress("sender-1", 1))
        val builder = GroupSessionBuilder(senderKeyStore)

        senderKeyStore.beginBatch()
        val dist1 = builder.create(name)
        assertNull(signalDb.senderKeyDao().getSenderKey("group-1", name.sender.toString()))
        assertTrue(senderKeyStore.hasPendingWrites())

        // Flush persists the SenderKey once.
        assertEquals(1, senderKeyStore.flushPendingWritesLocked())
        assertFalse(senderKeyStore.hasPendingWrites())
        val persisted = assertNotNull(signalDb.senderKeyDao().getSenderKey("group-1", name.sender.toString()))
        assertTrue(persisted.record.isNotEmpty())

        // Advance ratchet via GroupCipher.encrypt (calls storeSenderKey) then discard -> DB stays at previous flushed state.
        val groupCipher = GroupCipher(senderKeyStore, name)
        groupCipher.encrypt("hello group".toByteArray())
        assertTrue(senderKeyStore.hasPendingWrites())
        senderKeyStore.discardBatch()
        val stillPersisted = assertNotNull(signalDb.senderKeyDao().getSenderKey("group-1", name.sender.toString()))
        assertContentEquals(persisted.record, stillPersisted.record)
        assertTrue(dist1.serialize().isNotEmpty())
    }

    @Test
    fun preKeyRemovalDeferredDuringBatchAndRestoredOnDiscard() {
        val preKey = PreKeyRecord(42, Curve.generateKeyPair())
        preKeyStore.storePreKey(42, preKey)

        preKeyStore.beginBatch()
        preKeyStore.removePreKey(42)
        assertTrue(preKeyStore.hasPendingWrites())
        assertFalse(preKeyStore.containsPreKey(42))
        assertFailsWith<InvalidKeyIdException> { preKeyStore.loadPreKey(42) }
        // Still intact in DB prior to flush!
        assertNotNull(signalDb.preKeyDao().getPreKey(42))

        // Discard restores availability (crash before MixinDB commit).
        preKeyStore.discardBatch()
        assertTrue(preKeyStore.containsPreKey(42))
        assertNotNull(signalDb.preKeyDao().getPreKey(42))

        // Now remove and flush -> deleted from DB.
        preKeyStore.beginBatch()
        preKeyStore.removePreKey(42)
        assertEquals(1, preKeyStore.flushPendingRemovalsLocked())
        assertNull(signalDb.preKeyDao().getPreKey(42))
        preKeyStore.endBatch()
    }
}
