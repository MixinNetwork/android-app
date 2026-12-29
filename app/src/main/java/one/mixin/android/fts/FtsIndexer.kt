package one.mixin.android.fts

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import one.mixin.android.extension.createAtToLong
import one.mixin.android.extension.joinWhiteSpace
import one.mixin.android.extension.nowInUtc
import one.mixin.android.session.CurrentUserScopeManager
import one.mixin.android.session.MissingAccountScopeException
import one.mixin.android.util.FTS_THREAD
import one.mixin.android.vo.Message
import one.mixin.android.vo.Property
import one.mixin.android.vo.isContact
import one.mixin.android.vo.isData
import one.mixin.android.vo.isPost
import one.mixin.android.vo.isText
import one.mixin.android.vo.isTranscript
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

sealed interface FtsOp {
    val scopeVersion: Long

    data class Insert(
        override val scopeVersion: Long,
        val entry: FtsIndexEntry,
    ) : FtsOp

    data class DeleteByMessageIds(
        override val scopeVersion: Long,
        val messageIds: List<String>,
    ) : FtsOp

    data class DeleteByConversationId(
        override val scopeVersion: Long,
        val conversationId: String,
    ) : FtsOp
}

@Singleton
class FtsIndexer
    @Inject
    constructor(
        private val currentUserScopeManager: CurrentUserScopeManager,
    ) {
        companion object {
            const val FTS_ASYNC_LAST_ROW_ID = "fts_async_last_row_id"
            private const val CHANNEL_CAPACITY = 4096
            private const val BATCH_MAX_SIZE = 300
            private const val BATCH_COALESCE_MS = 30L
            private const val BURST_WINDOW_MS = 50L
            private const val IDLE_SWEEP_DELAY_MS = 500L

            internal fun applyOpBatch(
                ftsDb: FtsDatabase,
                ops: List<FtsOp>,
                expectedScopeVersion: Long,
            ) {
                if (ops.isEmpty()) return
                val pendingInserts = ArrayList<FtsIndexEntry>()

                for (op in ops) {
                    if (op.scopeVersion != expectedScopeVersion) continue
                    when (op) {
                        is FtsOp.Insert -> {
                            pendingInserts.add(op.entry)
                        }
                        is FtsOp.DeleteByMessageIds -> {
                            val deleteSet = op.messageIds.toHashSet()
                            if (pendingInserts.isNotEmpty()) {
                                pendingInserts.removeAll { deleteSet.contains(it.messageId) }
                            }
                            if (pendingInserts.isNotEmpty()) {
                                ftsDb.insertFts4Batch(pendingInserts)
                                pendingInserts.clear()
                            }
                            ftsDb.deleteByMessageIdsDirect(op.messageIds)
                        }
                        is FtsOp.DeleteByConversationId -> {
                            if (pendingInserts.isNotEmpty()) {
                                pendingInserts.removeAll { it.conversationId == op.conversationId }
                            }
                            if (pendingInserts.isNotEmpty()) {
                                ftsDb.insertFts4Batch(pendingInserts)
                                pendingInserts.clear()
                            }
                            ftsDb.deleteByConversationIdDirect(op.conversationId)
                        }
                    }
                }

                if (pendingInserts.isNotEmpty()) {
                    ftsDb.insertFts4Batch(pendingInserts)
                }
            }
        }

        private val opChannel = Channel<FtsOp>(capacity = CHANNEL_CAPACITY)
        private val needsCursorSweep = AtomicBoolean(false)

        @Volatile
        private var workerJob: Job? = null

        fun ensureCursorInitialized() {
            try {
                val mixinDb = currentUserScopeManager.getMixinDatabase()
                val propertyDao = mixinDb.propertyDao()
                val storedCursor = propertyDao.findValueByKeySync(FTS_ASYNC_LAST_ROW_ID)?.toLongOrNull()
                if (storedCursor == null) {
                    val initialCursor = mixinDb.messageDao().getLastMessageRowId() ?: 0L
                    propertyDao.insert(Property(FTS_ASYNC_LAST_ROW_ID, initialCursor.toString(), nowInUtc()))
                }
            } catch (e: MissingAccountScopeException) {
                Timber.i(e, "Skip FTS cursor initialization without account scope")
            } catch (e: Exception) {
                Timber.e(e, "Failed to initialize FTS cursor")
            }
        }

        fun enqueue(message: Message) {
            val entry = message.toFtsIndexEntry() ?: return
            enqueueInsert(entry, currentUserScopeManager.getScopeVersion())
        }

        fun enqueueBatch(entries: List<FtsIndexEntry>) {
            if (entries.isEmpty()) return
            val scopeVersion = currentUserScopeManager.getScopeVersion()
            for (entry in entries) {
                enqueueInsert(entry, scopeVersion)
            }
        }

        fun enqueueTranscript(
            content: String,
            conversationId: String,
            messageId: String,
            category: String,
            userId: String,
            createdAt: String,
        ) {
            if (content.isBlank()) return
            enqueueInsert(
                FtsIndexEntry(
                    content = content,
                    conversationId = conversationId,
                    messageId = messageId,
                    category = category,
                    userId = userId,
                    createdAt = createdAt.createAtToLong(),
                ),
                currentUserScopeManager.getScopeVersion(),
            )
        }

        fun deleteByMessageId(messageId: String) {
            deleteByMessageIds(listOf(messageId))
        }

        fun deleteByMessageIds(messageIds: List<String>) {
            if (messageIds.isEmpty()) return
            val scopeVersion = currentUserScopeManager.getScopeVersion()
            if (workerJob?.isActive == true) {
                enqueueDelete(FtsOp.DeleteByMessageIds(scopeVersion, messageIds))
            } else {
                try {
                    currentUserScopeManager.getFtsDatabase().deleteByMessageIds(messageIds)
                } catch (_: MissingAccountScopeException) {
                }
            }
        }

        fun deleteByConversationId(conversationId: String) {
            val scopeVersion = currentUserScopeManager.getScopeVersion()
            if (workerJob?.isActive == true) {
                enqueueDelete(FtsOp.DeleteByConversationId(scopeVersion, conversationId))
            } else {
                try {
                    currentUserScopeManager.getFtsDatabase().deleteByConversationId(conversationId)
                } catch (_: MissingAccountScopeException) {
                }
            }
        }

        fun notifyMessagesCommitted() {
            needsCursorSweep.set(true)
        }

        private fun enqueueInsert(
            entry: FtsIndexEntry,
            scopeVersion: Long,
        ) {
            if (!opChannel.trySend(FtsOp.Insert(scopeVersion, entry)).isSuccess) {
                needsCursorSweep.set(true)
            }
        }

        private fun enqueueDelete(op: FtsOp) {
            if (!opChannel.trySend(op).isSuccess) {
                runBlocking {
                    opChannel.send(op)
                }
            }
        }

        @Synchronized
        fun start(scope: CoroutineScope) {
            if (workerJob?.isActive == true) return
            workerJob =
                scope.launch(FTS_THREAD) {
                    try {
                        catchUpFromCursor()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: MissingAccountScopeException) {
                        Timber.i(e, "Skip initial FTS catch-up without account scope")
                    } catch (e: Exception) {
                        Timber.e(e, "Initial FTS catch-up failed")
                    }

                    var lastFlushElapsedMs = 0L
                    var pendingSweep = false
                    while (isActive) {
                        val first =
                            if (pendingSweep || needsCursorSweep.get()) {
                                withTimeoutOrNull(IDLE_SWEEP_DELAY_MS) { opChannel.receive() }
                            } else {
                                opChannel.receive()
                            }

                        if (first == null) {
                            pendingSweep = false
                            needsCursorSweep.set(false)
                            try {
                                catchUpFromCursor()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: MissingAccountScopeException) {
                                Timber.i(e, "Skip FTS sweep without account scope")
                            } catch (e: Exception) {
                                Timber.e(e, "FTS cursor sweep failed")
                            }
                            continue
                        }

                        val activeScope = currentUserScopeManager.getScopeVersion()
                        val batch = ArrayList<FtsOp>(BATCH_MAX_SIZE)
                        if (first.scopeVersion == activeScope) {
                            batch.add(first)
                        }
                        drainAvailable(batch, activeScope)

                        val now = SystemClock.elapsedRealtime()
                        if (batch.isNotEmpty() && batch.size < BATCH_MAX_SIZE && (batch.size >= 2 || now - lastFlushElapsedMs <= BURST_WINDOW_MS)) {
                            val deadline = now + BATCH_COALESCE_MS
                            while (batch.size < BATCH_MAX_SIZE) {
                                val remaining = deadline - SystemClock.elapsedRealtime()
                                if (remaining <= 0L) break
                                val next = withTimeoutOrNull(remaining) { opChannel.receive() } ?: break
                                if (next.scopeVersion != activeScope) {
                                    if (currentUserScopeManager.getScopeVersion() != activeScope) break
                                    continue
                                }
                                batch.add(next)
                                drainAvailable(batch, activeScope)
                            }
                        }

                        if (batch.isEmpty() || activeScope != currentUserScopeManager.getScopeVersion()) {
                            continue
                        }

                        try {
                            applyOpBatch(currentUserScopeManager.getFtsDatabase(), batch, activeScope)
                            lastFlushElapsedMs = SystemClock.elapsedRealtime()
                            if (batch.any { it is FtsOp.Insert }) {
                                pendingSweep = true
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: MissingAccountScopeException) {
                            Timber.i(e, "Skip FTS batch op without account scope")
                        } catch (e: Exception) {
                            Timber.e(e, "FTS batch op failed")
                            needsCursorSweep.set(true)
                        }
                    }
                }
        }

        @Synchronized
        fun stop() {
            workerJob?.cancel()
            workerJob = null
            needsCursorSweep.set(false)
            while (opChannel.tryReceive().isSuccess) {
                // Drain queued ops so stale account entries never spill across logout/switch
            }
        }

        private fun drainAvailable(
            batch: MutableList<FtsOp>,
            expectedScopeVersion: Long,
        ) {
            while (batch.size < BATCH_MAX_SIZE) {
                val next = opChannel.tryReceive().getOrNull() ?: break
                if (next.scopeVersion == expectedScopeVersion) {
                    batch.add(next)
                }
            }
        }

        private suspend fun catchUpFromCursor() {
            val expectedScope = currentUserScopeManager.getScopeVersion()
            val mixinDb = currentUserScopeManager.getMixinDatabase()
            val ftsDb = currentUserScopeManager.getFtsDatabase()
            val propertyDao = mixinDb.propertyDao()
            val messageDao = mixinDb.messageDao()
            val transcriptDao = mixinDb.transcriptDao()
            val userDao = mixinDb.userDao()

            val storedCursor = propertyDao.findValueByKey(FTS_ASYNC_LAST_ROW_ID)?.toLongOrNull()
            if (storedCursor == null) {
                val initialCursor = messageDao.getLastMessageRowId() ?: 0L
                if (expectedScope == currentUserScopeManager.getScopeVersion()) {
                    propertyDao.insertSuspend(Property(FTS_ASYNC_LAST_ROW_ID, initialCursor.toString(), nowInUtc()))
                }
                return
            }

            var cursor: Long = storedCursor
            while (expectedScope == currentUserScopeManager.getScopeVersion()) {
                val messages = messageDao.findFtsMessagesAfterRowId(cursor, BATCH_MAX_SIZE)
                if (messages.isEmpty()) break

                val entries = ArrayList<FtsIndexEntry>(messages.size)
                for (message in messages) {
                    val entry =
                        if (message.isTranscript()) {
                            val content =
                                transcriptDao.getTranscriptsById(message.messageId)
                                    .filter { it.isText() || it.isPost() || it.isData() || it.isContact() }
                                    .mapNotNull { transcript ->
                                        val raw =
                                            when {
                                                transcript.isData() -> transcript.mediaName
                                                transcript.isContact() -> transcript.sharedUserId?.let { userDao.findUser(it) }?.fullName
                                                else -> transcript.content
                                            }
                                        raw?.takeIf { it.isNotBlank() }?.joinWhiteSpace()
                                    }
                                    .joinToString("")
                            if (content.isNotBlank()) {
                                FtsIndexEntry(
                                    content = content,
                                    conversationId = message.conversationId,
                                    messageId = message.messageId,
                                    category = message.category,
                                    userId = message.userId,
                                    createdAt = message.createdAt.createAtToLong(),
                                )
                            } else {
                                null
                            }
                        } else {
                            message.toFtsIndexEntry()
                        }
                    if (entry != null) {
                        entries.add(entry)
                    }
                }
                if (expectedScope != currentUserScopeManager.getScopeVersion()) break
                if (entries.isNotEmpty()) {
                    ftsDb.insertFts4Batch(entries)
                }
                val lastRowId = messageDao.getMessageRowid(messages.last().messageId) ?: break
                if (lastRowId <= cursor) break
                cursor = lastRowId
                if (expectedScope != currentUserScopeManager.getScopeVersion()) break
                propertyDao.insertSuspend(Property(FTS_ASYNC_LAST_ROW_ID, cursor.toString(), nowInUtc()))
                if (messages.size < BATCH_MAX_SIZE) break
            }
        }
    }
