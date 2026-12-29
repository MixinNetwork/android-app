package one.mixin.android.crypto.storage

import android.content.Context
import one.mixin.android.crypto.SignalProtocol
import one.mixin.android.crypto.db.SessionDao
import one.mixin.android.crypto.db.SignalDatabase
import one.mixin.android.crypto.vo.Session
import org.whispersystems.libsignal.SignalProtocolAddress
import org.whispersystems.libsignal.protocol.CiphertextMessage
import org.whispersystems.libsignal.state.SessionRecord
import org.whispersystems.libsignal.state.SessionStore
import timber.log.Timber
import java.io.IOException

class MixinSessionStore(
    private val sessionDao: SessionDao,
    private val batchGate: SignalBatchGate = SignalBatchGate(),
) : SessionStore {
    constructor(context: Context, batchGate: SignalBatchGate = SignalBatchGate()) : this(
        SignalDatabase.getDatabase(context).sessionDao(),
        batchGate,
    )

    private data class SessionKey(
        val address: String,
        val device: Int,
    )

    data class SessionKeySnapshot(
        val address: String,
        val device: Int,
    )

    private val sessionCache = HashMap<SessionKey, ByteArray?>()
    private val dirtySessions = LinkedHashMap<SessionKey, Session>()

    fun beginBatch() {
        batchGate.beginBatch {
            clearBuffersLocked()
        }
    }

    internal fun clearBuffersLocked() {
        sessionCache.clear()
        dirtySessions.clear()
    }

    fun hasPendingWrites(): Boolean =
        batchGate.withBatchOwnerLock {
            dirtySessions.isNotEmpty()
        }

    internal fun snapshotPendingWritesLocked(): Map<SessionKeySnapshot, Session> {
        if (dirtySessions.isEmpty()) return emptyMap()
        return dirtySessions.entries.associate { (k, v) -> SessionKeySnapshot(k.address, k.device) to v }
    }

    internal fun writePendingWritesLocked(pending: Collection<Session>) {
        if (pending.isEmpty()) return
        sessionDao.insertList(ArrayList(pending))
    }

    internal fun clearFlushedWritesLocked(flushed: Map<SessionKeySnapshot, Session>) {
        if (flushed.isEmpty()) return
        flushed.forEach { (k, v) ->
            val key = SessionKey(k.address, k.device)
            if (dirtySessions[key] === v) {
                dirtySessions.remove(key)
            }
        }
    }

    fun flushPendingWritesLocked(): Int =
        batchGate.withBatchOwnerLock {
            val pending = snapshotPendingWritesLocked()
            if (pending.isEmpty()) return@withBatchOwnerLock 0
            writePendingWritesLocked(pending.values)
            clearFlushedWritesLocked(pending)
            pending.size
        }

    fun discardBatch() {
        batchGate.endBatch {
            clearBuffersLocked()
        }
    }

    fun endBatch() {
        batchGate.endBatch {
            clearBuffersLocked()
        }
    }

    fun evictAddress(address: String) {
        batchGate.withStoreAccess { isBatchOwner ->
            if (isBatchOwner) {
                sessionCache.keys.removeAll { it.address == address }
                dirtySessions.keys.removeAll { it.address == address }
            }
        }
    }

    override fun loadSession(address: SignalProtocolAddress): SessionRecord =
        batchGate.withStoreAccess { isBatchOwner ->
            val key = SessionKey(address.name, address.deviceId)
            val recordBytes =
                if (isBatchOwner) {
                    if (sessionCache.containsKey(key)) {
                        sessionCache[key]
                    } else {
                        val loaded = sessionDao.getSession(address.name, address.deviceId)?.record
                        sessionCache[key] = loaded
                        loaded
                    }
                } else {
                    sessionDao.getSession(address.name, address.deviceId)?.record
                }
            if (recordBytes != null) {
                try {
                    return@withStoreAccess SessionRecord(recordBytes)
                } catch (e: IOException) {
                    Timber.tag(TAG).w("No existing session information found.")
                }
            }
            SessionRecord()
        }

    override fun getSubDeviceSessions(name: String): List<Int> =
        batchGate.withStoreAccess {
            sessionDao.getSubDevice(name)
        }

    override fun storeSession(
        address: SignalProtocolAddress,
        record: SessionRecord,
    ) {
        val serialized = record.serialize()
        val now = System.currentTimeMillis()
        batchGate.withStoreAccess { isBatchOwner ->
            val key = SessionKey(address.name, address.deviceId)
            if (isBatchOwner) {
                val existing = sessionCache[key]
                if (existing != null && existing.contentEquals(serialized)) {
                    return@withStoreAccess
                }
                sessionCache[key] = serialized
                dirtySessions[key] = Session(address.name, address.deviceId, serialized, now)
                return@withStoreAccess
            }
            sessionDao.insert(Session(address.name, address.deviceId, serialized, now))
        }
    }

    override fun containsSession(address: SignalProtocolAddress): Boolean =
        batchGate.withStoreAccess { isBatchOwner ->
            val key = SessionKey(address.name, address.deviceId)
            val recordBytes =
                if (isBatchOwner && sessionCache.containsKey(key)) {
                    sessionCache[key]
                } else {
                    sessionDao.getSession(address.name, address.deviceId)?.record
                } ?: return@withStoreAccess false
            val sessionRecord =
                try {
                    SessionRecord(recordBytes)
                } catch (_: IOException) {
                    return@withStoreAccess false
                }
            sessionRecord.sessionState.hasSenderChain() && sessionRecord.sessionState.sessionVersion == CiphertextMessage.CURRENT_VERSION
        }

    override fun deleteSession(address: SignalProtocolAddress) {
        batchGate.withStoreAccess { isBatchOwner ->
            val key = SessionKey(address.name, address.deviceId)
            if (isBatchOwner) {
                dirtySessions.remove(key)
                sessionCache[key] = null
            }
            val session = sessionDao.getSession(address.name, address.deviceId)
            if (session != null) {
                sessionDao.delete(session)
            }
        }
    }

    override fun deleteAllSessions(name: String) {
        batchGate.withStoreAccess {
            val devices = getSubDeviceSessions(name)

            deleteSession(SignalProtocolAddress(name, SignalProtocol.DEFAULT_DEVICE_ID))

            for (device in devices) {
                deleteSession(SignalProtocolAddress(name, device))
            }
            evictAddress(name)
        }
    }

    fun archiveSiblingSessions(address: SignalProtocolAddress) {
        batchGate.withStoreAccess { isBatchOwner ->
            val devicesToArchive = LinkedHashMap<Int, ByteArray>()
            val sessions = sessionDao.getSessions(address.name)
            for (row in sessions) {
                if (row.device != address.deviceId) {
                    devicesToArchive[row.device] = row.record
                }
            }
            if (isBatchOwner) {
                for ((key, bytes) in sessionCache) {
                    if (key.address == address.name && key.device != address.deviceId) {
                        if (bytes != null) {
                            devicesToArchive[key.device] = bytes
                        } else {
                            devicesToArchive.remove(key.device)
                        }
                    }
                }
            }
            try {
                for ((device, recordBytes) in devicesToArchive) {
                    val record = SessionRecord(recordBytes)
                    record.archiveCurrentState()
                    storeSession(SignalProtocolAddress(address.name, device), record)
                }
            } catch (e: IOException) {
                Timber.tag(TAG).w("archiveSiblingSessions new SessionRecord failed")
            }
        }
    }

    companion object {
        private val TAG = MixinSessionStore::class.java.simpleName
    }
}
