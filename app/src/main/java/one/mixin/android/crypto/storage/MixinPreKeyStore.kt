package one.mixin.android.crypto.storage

import android.content.Context
import one.mixin.android.crypto.db.PreKeyDao
import one.mixin.android.crypto.db.SignalDatabase
import one.mixin.android.crypto.db.SignedPreKeyDao
import one.mixin.android.crypto.vo.PreKey
import one.mixin.android.crypto.vo.SignedPreKey
import org.whispersystems.libsignal.InvalidKeyIdException
import org.whispersystems.libsignal.state.PreKeyRecord
import org.whispersystems.libsignal.state.PreKeyStore
import org.whispersystems.libsignal.state.SignedPreKeyRecord
import org.whispersystems.libsignal.state.SignedPreKeyStore
import timber.log.Timber
import java.io.IOException
import java.util.LinkedList

class MixinPreKeyStore(
    private val prekeyDao: PreKeyDao,
    private val signedPreKeyDao: SignedPreKeyDao,
    private val batchGate: SignalBatchGate = SignalBatchGate(),
) : PreKeyStore, SignedPreKeyStore {
    constructor(context: Context, batchGate: SignalBatchGate = SignalBatchGate()) : this(
        SignalDatabase.getDatabase(context).preKeyDao(),
        SignalDatabase.getDatabase(context).signedPreKeyDao(),
        batchGate,
    )

    private val pendingRemovedPreKeyIds = LinkedHashSet<Int>()

    fun beginBatch() {
        batchGate.beginBatch {
            clearBuffersLocked()
        }
    }

    internal fun clearBuffersLocked() {
        pendingRemovedPreKeyIds.clear()
    }

    fun hasPendingWrites(): Boolean =
        batchGate.withBatchOwnerLock {
            pendingRemovedPreKeyIds.isNotEmpty()
        }

    internal fun snapshotPendingRemovalsLocked(): List<Int> {
        return if (pendingRemovedPreKeyIds.isEmpty()) emptyList() else ArrayList(pendingRemovedPreKeyIds)
    }

    internal fun deletePendingRemovalsLocked(toDelete: List<Int>) {
        if (toDelete.isEmpty()) return
        toDelete.chunked(500).forEach { chunk ->
            prekeyDao.deleteByIds(chunk)
        }
    }

    internal fun clearFlushedRemovalsLocked(flushed: List<Int>) {
        if (flushed.isEmpty()) return
        pendingRemovedPreKeyIds.removeAll(flushed.toSet())
    }

    fun flushPendingRemovalsLocked(): Int =
        batchGate.withBatchOwnerLock {
            val toDelete = snapshotPendingRemovalsLocked()
            if (toDelete.isEmpty()) return@withBatchOwnerLock 0
            deletePendingRemovalsLocked(toDelete)
            clearFlushedRemovalsLocked(toDelete)
            toDelete.size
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

    @Throws(InvalidKeyIdException::class)
    override fun loadPreKey(preKeyId: Int): PreKeyRecord =
        batchGate.withStoreAccess { isBatchOwner ->
            if (isBatchOwner && pendingRemovedPreKeyIds.contains(preKeyId)) {
                throw InvalidKeyIdException("No Pre Key: $preKeyId")
            }
            try {
                val preKey = prekeyDao.getPreKey(preKeyId) ?: throw InvalidKeyIdException("No Pre Key: $preKeyId")
                PreKeyRecord(preKey.record)
            } catch (e: IOException) {
                Timber.tag(TAG).w(e)
                throw InvalidKeyIdException(e)
            }
        }

    override fun storePreKey(
        preKeyId: Int,
        record: PreKeyRecord,
    ) {
        batchGate.withStoreAccess { isBatchOwner ->
            if (isBatchOwner) {
                pendingRemovedPreKeyIds.remove(preKeyId)
            }
            prekeyDao.insert(PreKey(preKeyId, record.serialize()))
        }
    }

    fun storePreKeyList(preKeyList: List<PreKey>) {
        batchGate.withStoreAccess { isBatchOwner ->
            if (isBatchOwner) {
                preKeyList.forEach { pendingRemovedPreKeyIds.remove(it.preKeyId) }
            }
            prekeyDao.insertList(preKeyList)
        }
    }

    override fun containsPreKey(preKeyId: Int): Boolean =
        batchGate.withStoreAccess { isBatchOwner ->
            if (isBatchOwner && pendingRemovedPreKeyIds.contains(preKeyId)) {
                return@withStoreAccess false
            }
            prekeyDao.getPreKey(preKeyId) != null
        }

    override fun removePreKey(preKeyId: Int) {
        batchGate.withStoreAccess { isBatchOwner ->
            if (isBatchOwner) {
                pendingRemovedPreKeyIds.add(preKeyId)
                return@withStoreAccess
            }
            prekeyDao.delete(preKeyId)
        }
    }

    @Throws(InvalidKeyIdException::class)
    override fun loadSignedPreKey(signedPreKeyId: Int): SignedPreKeyRecord =
        batchGate.withStoreAccess {
            try {
                val signedPreKey = signedPreKeyDao.getSignedPreKey(signedPreKeyId)
                if (signedPreKey != null) {
                    return@withStoreAccess SignedPreKeyRecord(signedPreKey.record)
                }
                throw InvalidKeyIdException("No such signed prekey: $signedPreKeyId")
            } catch (e: IOException) {
                Timber.tag(TAG).w(e)
                throw InvalidKeyIdException(e)
            }
        }

    override fun loadSignedPreKeys(): List<SignedPreKeyRecord> =
        batchGate.withStoreAccess {
            val signedPreKeyList = signedPreKeyDao.getSignedPreKeyList()
            val results = LinkedList<SignedPreKeyRecord>()

            try {
                for (signedPreKey in signedPreKeyList) {
                    results.add(SignedPreKeyRecord(signedPreKey.record))
                }
            } catch (e: IOException) {
                e.printStackTrace()
            }

            results
        }

    override fun storeSignedPreKey(
        signedPreKeyId: Int,
        record: SignedPreKeyRecord,
    ) {
        batchGate.withStoreAccess {
            signedPreKeyDao.insert(SignedPreKey(signedPreKeyId, record.serialize(), System.currentTimeMillis()))
        }
    }

    override fun containsSignedPreKey(signedPreKeyId: Int): Boolean =
        batchGate.withStoreAccess {
            signedPreKeyDao.getSignedPreKey(signedPreKeyId) != null
        }

    override fun removeSignedPreKey(signedPreKeyId: Int) {
        batchGate.withStoreAccess {
            signedPreKeyDao.delete(signedPreKeyId)
        }
    }

    companion object {
        private val TAG = MixinPreKeyStore::class.java.simpleName
    }
}
