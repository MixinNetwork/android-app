package one.mixin.android.messenger

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import one.mixin.android.job.MixinJobManager
import one.mixin.android.job.RefreshConversationJob
import one.mixin.android.job.RefreshUserJob
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReceiveMetadataCache
    @Inject
    constructor() {
        companion object {
            private const val MAX_CONVERSATIONS = 4096
            private const val MAX_USERS = 4096
            private const val MAX_PARTICIPANT_SESSIONS = 8192
            private const val MAX_QUEUED_REFRESHES = 4096
            private const val REFRESH_DEDUP_TTL_MS = 60_000L
            private const val USER_REFRESH_BATCH_SIZE = 100
            private const val USER_REFRESH_DEBOUNCE_MS = 50L
        }

        private val lock = Any()
        private var currentScopeVersion: Long = Long.MIN_VALUE

        private val knownConversations = createLruMap<String, Int>(MAX_CONVERSATIONS)
        private val knownUsers = createLruMap<String, Boolean>(MAX_USERS)
        private val knownParticipantSessions = createLruMap<String, Boolean>(MAX_PARTICIPANT_SESSIONS)
        private val queuedConversationRefreshes = createLruMap<String, Long>(MAX_QUEUED_REFRESHES)
        private val queuedUserRefreshes = createLruMap<String, Long>(MAX_QUEUED_REFRESHES)
        private val queuedAppRefreshes = createLruMap<String, Long>(1024)

        private val pendingUserRefreshIds = LinkedHashSet<String>()
        private var pendingUserRefreshJob: Job? = null

        private fun <K, V> createLruMap(maxSize: Int): LinkedHashMap<K, V> =
            object : LinkedHashMap<K, V>(64, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > maxSize
            }

        private fun ensureScopeLocked(scopeVersion: Long) {
            if (currentScopeVersion != scopeVersion) {
                currentScopeVersion = scopeVersion
                knownConversations.clear()
                knownUsers.clear()
                knownParticipantSessions.clear()
                queuedConversationRefreshes.clear()
                queuedUserRefreshes.clear()
                queuedAppRefreshes.clear()
                pendingUserRefreshIds.clear()
                pendingUserRefreshJob?.cancel()
                pendingUserRefreshJob = null
            }
        }

        fun getConversationStatus(
            scopeVersion: Long,
            conversationId: String,
        ): Int? =
            synchronized(lock) {
                ensureScopeLocked(scopeVersion)
                knownConversations[conversationId]
            }

        fun putConversationStatus(
            scopeVersion: Long,
            conversationId: String,
            status: Int,
        ) {
            synchronized(lock) {
                ensureScopeLocked(scopeVersion)
                knownConversations[conversationId] = status
            }
        }

        fun isUserKnown(
            scopeVersion: Long,
            userId: String,
        ): Boolean =
            synchronized(lock) {
                ensureScopeLocked(scopeVersion)
                knownUsers.containsKey(userId)
            }

        fun markUserKnown(
            scopeVersion: Long,
            userId: String,
        ) {
            synchronized(lock) {
                ensureScopeLocked(scopeVersion)
                knownUsers[userId] = true
            }
        }

        fun isParticipantSessionKnown(
            scopeVersion: Long,
            conversationId: String,
            userId: String,
            sessionId: String,
        ): Boolean =
            synchronized(lock) {
                ensureScopeLocked(scopeVersion)
                knownParticipantSessions.containsKey(sessionKey(conversationId, userId, sessionId))
            }

        fun markParticipantSessionKnown(
            scopeVersion: Long,
            conversationId: String,
            userId: String,
            sessionId: String,
        ) {
            synchronized(lock) {
                ensureScopeLocked(scopeVersion)
                knownParticipantSessions[sessionKey(conversationId, userId, sessionId)] = true
            }
        }

        fun evictParticipantSessions(
            scopeVersion: Long,
            userId: String,
            sessionId: String,
        ) {
            val suffix = ":$userId:$sessionId"
            synchronized(lock) {
                ensureScopeLocked(scopeVersion)
                val iterator = knownParticipantSessions.keys.iterator()
                while (iterator.hasNext()) {
                    if (iterator.next().endsWith(suffix)) {
                        iterator.remove()
                    }
                }
            }
        }

        fun evictConversation(conversationId: String) {
            val prefix = "$conversationId:"
            synchronized(lock) {
                knownConversations.remove(conversationId)
                queuedConversationRefreshes.remove(conversationId)
                val iterator = knownParticipantSessions.keys.iterator()
                while (iterator.hasNext()) {
                    if (iterator.next().startsWith(prefix)) {
                        iterator.remove()
                    }
                }
            }
        }

        fun evictConversation(
            scopeVersion: Long,
            conversationId: String,
        ) {
            val prefix = "$conversationId:"
            synchronized(lock) {
                ensureScopeLocked(scopeVersion)
                knownConversations.remove(conversationId)
                queuedConversationRefreshes.remove(conversationId)
                val iterator = knownParticipantSessions.keys.iterator()
                while (iterator.hasNext()) {
                    if (iterator.next().startsWith(prefix)) {
                        iterator.remove()
                    }
                }
            }
        }

        fun evictParticipantSessionsByConversation(conversationId: String) {
            val prefix = "$conversationId:"
            synchronized(lock) {
                val iterator = knownParticipantSessions.keys.iterator()
                while (iterator.hasNext()) {
                    if (iterator.next().startsWith(prefix)) {
                        iterator.remove()
                    }
                }
            }
        }

        fun evictParticipantSessionsByUser(
            conversationId: String,
            userId: String,
        ) {
            val prefix = "$conversationId:$userId:"
            synchronized(lock) {
                val iterator = knownParticipantSessions.keys.iterator()
                while (iterator.hasNext()) {
                    if (iterator.next().startsWith(prefix)) {
                        iterator.remove()
                    }
                }
            }
        }

        fun evictAllParticipantSessions() {
            synchronized(lock) {
                knownParticipantSessions.clear()
            }
        }

        fun clear() {
            synchronized(lock) {
                knownConversations.clear()
                knownUsers.clear()
                knownParticipantSessions.clear()
                queuedConversationRefreshes.clear()
                queuedUserRefreshes.clear()
                queuedAppRefreshes.clear()
                pendingUserRefreshIds.clear()
                pendingUserRefreshJob?.cancel()
                pendingUserRefreshJob = null
            }
        }

        fun enqueueConversationRefreshIfNeeded(
            scopeVersion: Long,
            conversationId: String,
            jobManager: MixinJobManager,
        ) {
            val now = SystemClock.elapsedRealtime()
            val shouldEnqueue =
                synchronized(lock) {
                    ensureScopeLocked(scopeVersion)
                    val lastQueued = queuedConversationRefreshes[conversationId]
                    if (lastQueued != null && now - lastQueued < REFRESH_DEDUP_TTL_MS) {
                        false
                    } else {
                        queuedConversationRefreshes[conversationId] = now
                        true
                    }
                }
            if (shouldEnqueue) {
                jobManager.addJobInBackground(RefreshConversationJob(conversationId))
            }
        }

        fun shouldEnqueueAppRefresh(
            scopeVersion: Long,
            appId: String,
            updatedAt: String?,
        ): Boolean {
            val key = "$appId:${updatedAt ?: ""}"
            val now = SystemClock.elapsedRealtime()
            return synchronized(lock) {
                ensureScopeLocked(scopeVersion)
                val lastQueued = queuedAppRefreshes[key]
                if (lastQueued != null && now - lastQueued < REFRESH_DEDUP_TTL_MS) {
                    false
                } else {
                    queuedAppRefreshes[key] = now
                    true
                }
            }
        }

        fun enqueueUserRefresh(
            scopeVersion: Long,
            userId: String,
            conversationId: String?,
            jobManager: MixinJobManager,
            scope: CoroutineScope?,
        ) {
            val now = SystemClock.elapsedRealtime()
            if (conversationId != null) {
                val shouldEnqueue =
                    synchronized(lock) {
                        ensureScopeLocked(scopeVersion)
                        val key = "$userId:$conversationId"
                        val lastQueued = queuedUserRefreshes[key]
                        if (lastQueued != null && now - lastQueued < REFRESH_DEDUP_TTL_MS) {
                            false
                        } else {
                            queuedUserRefreshes[key] = now
                            true
                        }
                    }
                if (shouldEnqueue) {
                    jobManager.addJobInBackground(RefreshUserJob(arrayListOf(userId), conversationId = conversationId))
                }
                return
            }

            var immediateBatch: List<String>? = null
            synchronized(lock) {
                ensureScopeLocked(scopeVersion)
                val lastQueued = queuedUserRefreshes[userId]
                if (lastQueued != null && now - lastQueued < REFRESH_DEDUP_TTL_MS) {
                    return
                }
                queuedUserRefreshes[userId] = now
                pendingUserRefreshIds.add(userId)
                if (pendingUserRefreshIds.size >= USER_REFRESH_BATCH_SIZE || scope == null) {
                    immediateBatch = ArrayList(pendingUserRefreshIds)
                    pendingUserRefreshIds.clear()
                } else if (pendingUserRefreshJob?.isActive != true) {
                    pendingUserRefreshJob =
                        scope.launch(Dispatchers.IO) {
                            delay(USER_REFRESH_DEBOUNCE_MS)
                            flushPendingUserRefreshes(jobManager)
                        }
                }
            }
            immediateBatch?.let { batch ->
                if (batch.isNotEmpty()) {
                    jobManager.addJobInBackground(RefreshUserJob(batch))
                }
            }
        }

        fun flushPendingUserRefreshes(jobManager: MixinJobManager) {
            val batch =
                synchronized(lock) {
                    if (pendingUserRefreshIds.isEmpty()) return
                    val copy = ArrayList(pendingUserRefreshIds)
                    pendingUserRefreshIds.clear()
                    copy
                }
            batch.chunked(USER_REFRESH_BATCH_SIZE).forEach { chunk ->
                jobManager.addJobInBackground(RefreshUserJob(chunk))
            }
        }

        private fun sessionKey(
            conversationId: String,
            userId: String,
            sessionId: String,
        ): String = "$conversationId:$userId:$sessionId"
    }
