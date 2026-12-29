package one.mixin.android.crypto.storage

import android.content.Context
import one.mixin.android.crypto.db.SenderKeyDao
import one.mixin.android.crypto.db.SignalDatabase
import one.mixin.android.crypto.vo.SenderKey
import one.mixin.android.util.reportException
import org.whispersystems.libsignal.groups.SenderKeyName
import org.whispersystems.libsignal.groups.state.SenderKeyRecord
import org.whispersystems.libsignal.groups.state.SenderKeyStore
import java.io.IOException

class MixinSenderKeyStore(
    private val dao: SenderKeyDao,
    private val batchGate: SignalBatchGate = SignalBatchGate(),
) : SenderKeyStore {
    constructor(ctx: Context, batchGate: SignalBatchGate = SignalBatchGate()) : this(
        SignalDatabase.getDatabase(ctx).senderKeyDao(),
        batchGate,
    )

    private data class SenderKeyCacheKey(
        val groupId: String,
        val senderId: String,
    )

    data class SenderKeySnapshot(
        val groupId: String,
        val senderId: String,
    )

    private val senderKeyCache = HashMap<SenderKeyCacheKey, ByteArray?>()
    private val dirtySenderKeys = LinkedHashMap<SenderKeyCacheKey, SenderKey>()

    fun beginBatch() {
        batchGate.beginBatch {
            clearBuffersLocked()
        }
    }

    internal fun clearBuffersLocked() {
        senderKeyCache.clear()
        dirtySenderKeys.clear()
    }

    fun hasPendingWrites(): Boolean =
        batchGate.withBatchOwnerLock {
            dirtySenderKeys.isNotEmpty()
        }

    internal fun snapshotPendingWritesLocked(): Map<SenderKeySnapshot, SenderKey> {
        if (dirtySenderKeys.isEmpty()) return emptyMap()
        return dirtySenderKeys.entries.associate { (k, v) -> SenderKeySnapshot(k.groupId, k.senderId) to v }
    }

    internal fun writePendingWritesLocked(pending: Collection<SenderKey>) {
        if (pending.isEmpty()) return
        dao.insertList(ArrayList(pending))
    }

    internal fun clearFlushedWritesLocked(flushed: Map<SenderKeySnapshot, SenderKey>) {
        if (flushed.isEmpty()) return
        flushed.forEach { (k, v) ->
            val key = SenderKeyCacheKey(k.groupId, k.senderId)
            if (dirtySenderKeys[key] === v) {
                dirtySenderKeys.remove(key)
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

    override fun storeSenderKey(
        senderKeyName: SenderKeyName,
        record: SenderKeyRecord,
    ) {
        val serialized = record.serialize()
        val groupId = senderKeyName.groupId
        val senderId = senderKeyName.sender.toString()
        batchGate.withStoreAccess { isBatchOwner ->
            val key = SenderKeyCacheKey(groupId, senderId)
            if (isBatchOwner) {
                val existing = senderKeyCache[key]
                if (existing != null && existing.contentEquals(serialized)) {
                    return@withStoreAccess
                }
                senderKeyCache[key] = serialized
                dirtySenderKeys[key] = SenderKey(groupId, senderId, serialized)
                return@withStoreAccess
            }
            dao.insert(SenderKey(groupId, senderId, serialized))
        }
    }

    override fun loadSenderKey(senderKeyName: SenderKeyName): SenderKeyRecord {
        val groupId = senderKeyName.groupId
        val senderId = senderKeyName.sender.toString()
        return batchGate.withStoreAccess { isBatchOwner ->
            val key = SenderKeyCacheKey(groupId, senderId)
            val recordBytes =
                if (isBatchOwner) {
                    if (senderKeyCache.containsKey(key)) {
                        senderKeyCache[key]
                    } else {
                        val loaded = dao.getSenderKey(groupId, senderId)?.record
                        senderKeyCache[key] = loaded
                        loaded
                    }
                } else {
                    dao.getSenderKey(groupId, senderId)?.record
                }
            try {
                if (recordBytes != null) {
                    return@withStoreAccess SenderKeyRecord(recordBytes)
                }
            } catch (e: IOException) {
                reportException(e)
                e.printStackTrace()
            }
            SenderKeyRecord()
        }
    }

    fun removeSenderKey(senderKeyName: SenderKeyName) {
        val groupId = senderKeyName.groupId
        val senderId = senderKeyName.sender.toString()
        batchGate.withStoreAccess { isBatchOwner ->
            val key = SenderKeyCacheKey(groupId, senderId)
            if (isBatchOwner) {
                dirtySenderKeys.remove(key)
                senderKeyCache[key] = null
            }
            dao.delete(groupId, senderId)
        }
    }
}
