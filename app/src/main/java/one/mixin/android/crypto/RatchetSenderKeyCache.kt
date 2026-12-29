package one.mixin.android.crypto

import one.mixin.android.crypto.db.RatchetSenderKeyDao
import one.mixin.android.crypto.vo.RatchetSenderKey
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RatchetSenderKeyCache
    @Inject
    constructor() {
        @Volatile
        private var loaded = false
        private var currentScopeVersion: Long = Long.MIN_VALUE
        private val activeStatuses = ConcurrentHashMap<String, String>()

        private fun ensureLoaded(
            dao: RatchetSenderKeyDao,
            scopeVersion: Long?,
        ) {
            if (loaded && (scopeVersion == null || currentScopeVersion == scopeVersion)) return
            synchronized(this) {
                if (loaded && (scopeVersion == null || currentScopeVersion == scopeVersion)) return
                activeStatuses.clear()
                dao.getAll().forEach { entry ->
                    activeStatuses[key(entry.groupId, entry.senderId)] = entry.status
                }
                if (scopeVersion != null) {
                    currentScopeVersion = scopeVersion
                }
                loaded = true
            }
        }

        fun getStatus(
            dao: RatchetSenderKeyDao,
            groupId: String,
            senderId: String,
            scopeVersion: Long? = null,
        ): String? {
            ensureLoaded(dao, scopeVersion)
            if (activeStatuses.isEmpty()) return null
            return activeStatuses[key(groupId, senderId)]
        }

        fun put(
            dao: RatchetSenderKeyDao,
            ratchet: RatchetSenderKey,
            scopeVersion: Long? = null,
        ) {
            ensureLoaded(dao, scopeVersion)
            dao.insert(ratchet)
            activeStatuses[key(ratchet.groupId, ratchet.senderId)] = ratchet.status
        }

        fun delete(
            dao: RatchetSenderKeyDao,
            groupId: String,
            senderId: String,
            scopeVersion: Long? = null,
        ) {
            ensureLoaded(dao, scopeVersion)
            activeStatuses.remove(key(groupId, senderId))
            dao.delete(groupId, senderId)
        }

        fun evict(
            groupId: String,
            senderId: String,
        ) {
            activeStatuses.remove(key(groupId, senderId))
        }

        fun clear() {
            synchronized(this) {
                activeStatuses.clear()
                currentScopeVersion = Long.MIN_VALUE
                loaded = false
            }
        }

        private fun key(
            groupId: String,
            senderId: String,
        ): String = "$groupId:$senderId"
    }
