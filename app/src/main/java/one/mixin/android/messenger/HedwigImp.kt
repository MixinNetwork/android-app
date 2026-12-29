package one.mixin.android.messenger

import android.database.sqlite.SQLiteBlobTooBigException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.commitLegacyPendingBatch
import one.mixin.android.db.flow.MessageFlow
import one.mixin.android.db.insertNoReplace
import one.mixin.android.db.pending.PendingDatabase
import one.mixin.android.fts.FtsIndexer
import one.mixin.android.fts.toFtsIndexEntry
import one.mixin.android.job.DecryptCallMessage
import one.mixin.android.job.DecryptMessage
import one.mixin.android.job.MixinJobManager
import one.mixin.android.job.pendingMessageStatusLruCache
import one.mixin.android.session.CurrentUserScopeManager
import one.mixin.android.session.MissingAccountScopeException
import one.mixin.android.session.Session
import one.mixin.android.util.FLOOD_THREAD
import one.mixin.android.util.PENDING_DB_THREAD
import one.mixin.android.util.reportException
import one.mixin.android.vo.CallStateLiveData
import one.mixin.android.vo.ConversationStatus
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.RemoteMessageStatus
import one.mixin.android.vo.SYSTEM_USER
import one.mixin.android.vo.createAckJob
import one.mixin.android.vo.createConversation
import one.mixin.android.vo.isMine
import one.mixin.android.websocket.ACKNOWLEDGE_MESSAGE_RECEIPTS
import one.mixin.android.websocket.BlazeAckMessage
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

class HedwigImp(
    private val currentUserScopeManager: CurrentUserScopeManager,
    private val jobManager: MixinJobManager,
    private val callState: CallStateLiveData,
    private val ftsIndexer: FtsIndexer,
    private val receiveMetadataCache: ReceiveMetadataCache,
    private val pendingMessageCounter: PendingMessageCounter,
    private val lifecycleScope: CoroutineScope,
) : Hedwig {
    companion object {
        private const val FLOOD_BATCH_SIZE = 300
        private const val LEGACY_PENDING_BATCH_SIZE = 300
    }

    private fun mixinDatabase(): MixinDatabase = currentUserScopeManager.getMixinDatabase()

    private fun pendingDatabase(): PendingDatabase = currentUserScopeManager.getPendingDatabase()

    private val hasLegacyPendingMessages = AtomicBoolean(true)

    override fun takeOff() {
        initializePendingCounter()
        // Initialize FTS rowid cursor synchronously BEFORE starting consumers so first-boot commits cannot be skipped
        ftsIndexer.ensureCursorInitialized()
        ftsIndexer.start(lifecycleScope)
        startLegacyPendingDrain()
        startFloodConsumer()
    }

    private fun initializePendingCounter() {
        val scopeVersion = currentUserScopeManager.getScopeVersion()
        if (pendingMessageCounter.isInitializedForScope(scopeVersion)) return
        try {
            val db = pendingDatabase()
            val initialCount =
                db.floodMessageDao().countFloodMessagesSync() +
                    db.pendingMessageDao().countPendingMessagesSync()
            pendingMessageCounter.initialize(scopeVersion, initialCount)
        } catch (e: MissingAccountScopeException) {
            Timber.i(e, "Skip pending counter initialization without an active account scope")
        }
    }

    override fun land() {
        stopFloodConsumer()
        legacyPendingDrainJob?.cancel()
        legacyPendingDrainJob = null
        ftsIndexer.stop()
    }

    override fun onFloodMessagesInserted(count: Int) {
        pendingMessageCounter.onEnqueued(count)
        floodSignalChannel.trySend(Unit)
    }

    private fun conversationDao() = mixinDatabase().conversationDao()

    private fun jobDao() = pendingDatabase().jobDao()

    private val floodSignalChannel = Channel<Unit>(Channel.CONFLATED)
    private var floodJob: Job? = null

    private fun startFloodConsumer() {
        if (floodJob?.isActive == true) {
            floodSignalChannel.trySend(Unit)
            return
        }
        floodSignalChannel.trySend(Unit)
        floodJob =
            lifecycleScope.launch(FLOOD_THREAD) {
                while (isActive) {
                    floodSignalChannel.receive()
                    try {
                        processFloodMessages()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: MissingAccountScopeException) {
                        Timber.i(e, "Skip flood processing without an active account scope")
                    } catch (e: NullPointerException) {
                        // Hackfix: Samsung mobile phone throws NullPointerException equals SQLiteBlobTooBigException
                        handleBlobTooBigError(e)
                    } catch (e: SQLiteBlobTooBigException) {
                        handleBlobTooBigError(e)
                    } catch (e: Exception) {
                        Timber.e(e)
                        reportException(e)
                        floodSignalChannel.trySend(Unit)
                    }
                }
            }
    }

    private fun stopFloodConsumer() {
        floodJob?.cancel()
        floodJob = null
    }

    private suspend fun handleBlobTooBigError(e: Exception) {
        val db = pendingDatabase()
        val messageIds = db.findMessageIdsLimit10()
        val maxLengthId = db.findMaxLengthMessageId(messageIds)
        if (maxLengthId != null) {
            db.deleteFloodMessageById(maxLengthId)
            jobDao().insertNoReplace(createAckJob(ACKNOWLEDGE_MESSAGE_RECEIPTS, BlazeAckMessage(maxLengthId, MessageStatus.DELIVERED.name)))
        }
        Timber.e(e)
        floodSignalChannel.trySend(Unit)
    }

    private val messageDecrypt by lazy { DecryptMessage(lifecycleScope) }
    private val callMessageDecrypt by lazy { DecryptCallMessage(callState, lifecycleScope) }

    private suspend fun processFloodMessages() {
        val db = pendingDatabase()
        while (true) {
            val messages = db.findFloodMessages(FLOOD_BATCH_SIZE)
            if (messages.isEmpty()) {
                if (!hasLegacyPendingMessages.get()) {
                    pendingMessageCounter.resetToZero()
                }
                receiveMetadataCache.flushPendingUserRefreshes(jobManager)
                return
            }
            messageDecrypt.onRunBatch(
                floodMessages = messages,
                pendingDatabase = db,
                hasLegacyPending = hasLegacyPendingMessages.get(),
                callMessageDecrypt = callMessageDecrypt,
            )
            pendingMessageCounter.onDequeued(messages.size)
            if (messages.size < FLOOD_BATCH_SIZE) {
                receiveMetadataCache.flushPendingUserRefreshes(jobManager)
            }
            yield()
        }
    }

    private var legacyPendingDrainJob: Job? = null

    @Synchronized
    private fun startLegacyPendingDrain() {
        if (legacyPendingDrainJob?.isActive == true) {
            return
        }
        hasLegacyPendingMessages.set(true)
        legacyPendingDrainJob =
            lifecycleScope.launch(PENDING_DB_THREAD) {
                try {
                    val db = pendingDatabase()
                    while (isActive) {
                        val list = db.getPendingMessages(LEGACY_PENDING_BATCH_SIZE)
                        if (list.isEmpty()) {
                            hasLegacyPendingMessages.set(false)
                            break
                        }
                        val accountId = Session.getAccountId()
                        val validByConversation =
                            list.groupBy { it.conversationId }.filter { (conversationId, msgs) ->
                                conversationId != SYSTEM_USER && conversationId != accountId && ensureConversationExists(conversationId, msgs.first().userId)
                            }
                        if (validByConversation.isNotEmpty()) {
                            val statuses =
                                validByConversation.values.flatten().filter { message ->
                                    !message.isMine() &&
                                        message.status != MessageStatus.READ.name &&
                                        pendingMessageStatusLruCache[message.messageId] != MessageStatus.READ.name
                                }.map { message ->
                                    RemoteMessageStatus(message.messageId, message.conversationId, MessageStatus.DELIVERED.name)
                                }
                            mixinDatabase().commitLegacyPendingBatch(validByConversation, statuses)
                            val ftsEntries =
                                validByConversation.values.flatten().mapNotNull { it.toFtsIndexEntry() }
                            if (ftsEntries.isNotEmpty()) {
                                ftsIndexer.enqueueBatch(ftsEntries)
                            }
                            validByConversation.forEach { (conversationId, messages) ->
                                MessageFlow.insert(conversationId, messages.map { it.messageId })
                            }
                            ftsIndexer.notifyMessagesCommitted()
                        }
                        db.deletePendingMessageByIds(list.map { it.messageId })
                        pendingMessageCounter.onDequeued(list.size)
                        if (list.size < LEGACY_PENDING_BATCH_SIZE) {
                            hasLegacyPendingMessages.set(false)
                            break
                        }
                        yield()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: MissingAccountScopeException) {
                    Timber.i(e, "Skip legacy pending drain without an active account scope")
                } catch (e: Exception) {
                    Timber.e(e, "Legacy pending_messages drain failed")
                }
            }
    }

    private fun ensureConversationExists(
        conversationId: String,
        fallbackOwnerId: String,
    ): Boolean {
        val scopeVersion = currentUserScopeManager.getScopeVersion()
        val cachedStatus = receiveMetadataCache.getConversationStatus(scopeVersion, conversationId)
        if (cachedStatus != null) {
            if (cachedStatus == ConversationStatus.START.ordinal) {
                receiveMetadataCache.enqueueConversationRefreshIfNeeded(scopeVersion, conversationId, jobManager)
            }
            return true
        }
        val conversation = conversationDao().findConversationById(conversationId)
        val status = conversation?.status ?: ConversationStatus.START.ordinal
        if (conversation == null) {
            conversationDao().insertIgnore(
                createConversation(conversationId, null, fallbackOwnerId, ConversationStatus.START.ordinal),
            )
        }
        receiveMetadataCache.putConversationStatus(scopeVersion, conversationId, status)
        if (status == ConversationStatus.START.ordinal) {
            receiveMetadataCache.enqueueConversationRefreshIfNeeded(scopeVersion, conversationId, jobManager)
        }
        return true
    }
}
