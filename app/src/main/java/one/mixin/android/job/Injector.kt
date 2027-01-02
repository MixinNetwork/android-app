package one.mixin.android.job

import android.os.SystemClock
import com.google.gson.JsonElement
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import one.mixin.android.Constants.SLEEP_MILLIS
import one.mixin.android.MixinApplication
import one.mixin.android.api.service.CircleService
import one.mixin.android.api.service.ConversationService
import one.mixin.android.api.service.UserService
import one.mixin.android.crypto.EncryptedProtocol
import one.mixin.android.crypto.RatchetSenderKeyCache
import one.mixin.android.crypto.SignalProtocol
import one.mixin.android.crypto.db.RatchetSenderKeyDao
import one.mixin.android.db.AppDao
import one.mixin.android.db.CircleConversationDao
import one.mixin.android.db.CircleDao
import one.mixin.android.db.ConversationDao
import one.mixin.android.db.ConversationExtDao
import one.mixin.android.db.ExpiredMessageDao
import one.mixin.android.db.HyperlinkDao
import one.mixin.android.db.JobDao
import one.mixin.android.db.MessageDao
import one.mixin.android.db.MessageHistoryDao
import one.mixin.android.db.MessageMentionDao
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.ParticipantDao
import one.mixin.android.db.ParticipantSessionDao
import one.mixin.android.db.PinMessageDao
import one.mixin.android.db.RemoteMessageStatusDao
import one.mixin.android.db.ResendSessionMessageDao
import one.mixin.android.db.SafeSnapshotDao
import one.mixin.android.db.SnapshotDao
import one.mixin.android.db.StickerDao
import one.mixin.android.db.TokenDao
import one.mixin.android.db.TraceDao
import one.mixin.android.db.TranscriptMessageDao
import one.mixin.android.db.UserDao
import one.mixin.android.db.pending.PendingMessageDao
import one.mixin.android.di.ApplicationScope
import one.mixin.android.fts.FtsDatabase
import one.mixin.android.fts.FtsIndexer
import one.mixin.android.messenger.ReceiveMetadataCache
import one.mixin.android.session.CurrentUserScopeManager
import one.mixin.android.session.Session
import one.mixin.android.util.ErrorHandler
import one.mixin.android.vo.ConversationStatus
import one.mixin.android.vo.SYSTEM_USER
import one.mixin.android.vo.User
import one.mixin.android.vo.createConversation
import one.mixin.android.websocket.BlazeMessage
import one.mixin.android.websocket.BlazeMessageData
import one.mixin.android.websocket.ChatWebSocket
import java.io.IOException
import javax.inject.Inject

open class Injector {
    @Inject
    lateinit var jobManager: MixinJobManager

    @Inject
    lateinit var ftsDatabase: FtsDatabase

    @Inject
    lateinit var ftsIndexer: FtsIndexer

    @Inject
    lateinit var receiveMetadataCache: ReceiveMetadataCache

    @Inject
    lateinit var messageDao: MessageDao

    @Inject
    lateinit var pendingMessagesDao: PendingMessageDao

    @Inject
    lateinit var messageHistoryDao: MessageHistoryDao

    @Inject
    lateinit var userDao: UserDao

    @Inject
    lateinit var appDao: AppDao

    @Inject
    lateinit var jobDao: JobDao

    @Inject
    lateinit var conversationDao: ConversationDao

    @Inject
    lateinit var conversationExtDao: ConversationExtDao

    @Inject
    lateinit var participantDao: ParticipantDao

    @Inject
    lateinit var participantSessionDao: ParticipantSessionDao

    @Inject
    lateinit var snapshotDao: SnapshotDao

    @Inject
    lateinit var safeSnapshotDao: SafeSnapshotDao

    @Inject
    lateinit var tokenDao: TokenDao

    @Inject
    lateinit var circleDao: CircleDao

    @Inject
    lateinit var circleConversationDao: CircleConversationDao

    @Inject
    lateinit var traceDao: TraceDao

    @Inject
    lateinit var circleService: CircleService

    @Inject
    lateinit var chatWebSocket: ChatWebSocket

    @Inject
    lateinit var stickerDao: StickerDao

    @Inject
    lateinit var messageMentionDao: MessageMentionDao

    @Inject
    lateinit var signalProtocol: SignalProtocol

    @Inject
    lateinit var encryptedProtocol: EncryptedProtocol

    @Inject
    lateinit var ratchetSenderKeyDao: RatchetSenderKeyDao

    @Inject
    lateinit var ratchetSenderKeyCache: RatchetSenderKeyCache

    @Inject
    lateinit var resendMessageDao: ResendSessionMessageDao

    @Inject
    lateinit var hyperlinkDao: HyperlinkDao

    @Inject
    lateinit var userApi: UserService

    @Inject
    lateinit var conversationService: ConversationService

    @Inject
    lateinit var transcriptMessageDao: TranscriptMessageDao

    @Inject
    lateinit var pinMessageDao: PinMessageDao

    @Inject
    lateinit var remoteMessageStatusDao: RemoteMessageStatusDao

    @Inject
    lateinit var expiredMessageDao: ExpiredMessageDao

    @Inject
    lateinit var database: MixinDatabase

    @Inject
    lateinit var currentUserScopeManager: CurrentUserScopeManager

    @ApplicationScope
    @Transient
    @Inject
    lateinit var applicationScope: CoroutineScope

    @Volatile
    private var injectedScopeVersion: Long = Long.MIN_VALUE

    private val fallbackMetadataCache by lazy { ReceiveMetadataCache() }
    private val fallbackRatchetSenderKeyCache by lazy { RatchetSenderKeyCache() }

    protected fun metadataCache(): ReceiveMetadataCache =
        if (::receiveMetadataCache.isInitialized) receiveMetadataCache else fallbackMetadataCache

    protected fun ratchetCache(): RatchetSenderKeyCache =
        if (::ratchetSenderKeyCache.isInitialized) ratchetSenderKeyCache else fallbackRatchetSenderKeyCache

    protected fun ftsIndexerOrNull(): FtsIndexer? =
        if (::ftsIndexer.isInitialized) ftsIndexer else null

    protected fun jobManagerOrNull(): MixinJobManager? =
        if (::jobManager.isInitialized) jobManager else null

    protected fun currentScopeVersion(): Long =
        if (::currentUserScopeManager.isInitialized) currentUserScopeManager.getScopeVersion() else 0L

    @InstallIn(SingletonComponent::class)
    @EntryPoint
    interface InjectorEntryPoint {
        fun inject(injector: Injector)
    }

    private fun injectSelf() {
        val entryPoint = EntryPointAccessors.fromApplication(MixinApplication.get().applicationContext, InjectorEntryPoint::class.java)
        entryPoint.inject(this)
        injectedScopeVersion = currentUserScopeManager.getScopeVersion()
    }

    protected fun ensureSessionInjection() {
        val scopeVersion = currentUserScopeManager.getScopeVersion()
        if (scopeVersion == injectedScopeVersion) {
            return
        }
        synchronized(this) {
            val latestScopeVersion = currentUserScopeManager.getScopeVersion()
            if (latestScopeVersion == injectedScopeVersion) {
                return
            }
            injectSelf()
        }
    }

    init {
        // Defer session-scoped injection until ensureSessionInjection() is called
        // This avoids crashes when Session.getAccount() is null at construction time
        try {
            if (Session.getAccount() != null) {
                injectSelf()
            }
        } catch (e: Exception) {
            // Injection will happen later via ensureSessionInjection()
        }
    }

    protected tailrec fun signalKeysChannel(blazeMessage: BlazeMessage): JsonElement? {
        val bm = chatWebSocket.sendMessage(blazeMessage)
        if (bm == null) {
            SystemClock.sleep(SLEEP_MILLIS)
            return signalKeysChannel(blazeMessage)
        } else if (bm.error != null) {
            return if (bm.error.code == ErrorHandler.FORBIDDEN) {
                null
            } else {
                SystemClock.sleep(SLEEP_MILLIS)
                return signalKeysChannel(blazeMessage)
            }
        }
        return bm.data
    }

    protected fun ensureUserExists(
        userId: String,
        conversationId: String? = null,
        scope: CoroutineScope? = null,
    ) {
        val scopeVersion = currentScopeVersion()
        val cache = metadataCache()
        if (cache.isUserKnown(scopeVersion, userId)) {
            return
        }
        val user = userDao.findUser(userId)
        if (user != null) {
            cache.markUserKnown(scopeVersion, userId)
            return
        }
        if (::jobManager.isInitialized) {
            cache.enqueueUserRefresh(
                scopeVersion = scopeVersion,
                userId = userId,
                conversationId = conversationId,
                jobManager = jobManager,
                scope = scope ?: if (::applicationScope.isInitialized) applicationScope else null,
            )
        }
    }

    protected fun syncUser(
        userId: String,
        conversationId: String? = null,
        forceSync: Boolean = false,
        scope: CoroutineScope? = null,
    ): User? {
        val scopeVersion = currentScopeVersion()
        val cache = metadataCache()
        var user = userDao.findUser(userId)
        if (user != null) {
            cache.markUserKnown(scopeVersion, userId)
            return user
        }
        if (forceSync) {
            try {
                val call = userApi.getUserById(userId).execute()
                val response = call.body()
                if (response != null && response.isSuccess && response.data != null) {
                    response.data?.let { u ->
                        userDao.insertUpdate(u, appDao)
                        cache.markUserKnown(scopeVersion, userId)
                        user = u
                    }
                }
            } catch (_: IOException) {
            }
        }
        if (user == null && ::jobManager.isInitialized) {
            cache.enqueueUserRefresh(
                scopeVersion = scopeVersion,
                userId = userId,
                conversationId = conversationId,
                jobManager = jobManager,
                scope = scope ?: if (::applicationScope.isInitialized) applicationScope else null,
            )
        }
        return user
    }

    protected fun syncConversation(data: BlazeMessageData) {
        if (data.conversationId == SYSTEM_USER || data.conversationId == Session.getAccountId()) {
            return
        }
        val scopeVersion = currentScopeVersion()
        val cache = metadataCache()
        val cachedStatus = cache.getConversationStatus(scopeVersion, data.conversationId)
        if (cachedStatus != null) {
            if (cachedStatus == ConversationStatus.START.ordinal && ::jobManager.isInitialized) {
                cache.enqueueConversationRefreshIfNeeded(scopeVersion, data.conversationId, jobManager)
            }
            return
        }
        var conversation = conversationDao.findConversationById(data.conversationId)
        val status = conversation?.status ?: ConversationStatus.START.ordinal
        if (conversation == null) {
            conversation = createConversation(data.conversationId, null, data.userId, ConversationStatus.START.ordinal)
            conversationDao.insertIgnore(conversation)
        }
        cache.putConversationStatus(scopeVersion, data.conversationId, status)
        if (status == ConversationStatus.START.ordinal && ::jobManager.isInitialized) {
            cache.enqueueConversationRefreshIfNeeded(scopeVersion, data.conversationId, jobManager)
        }
    }

    protected open fun isExistMessage(messageId: String): Boolean =
        messageDao.findMessageIdById(messageId) != null || messageHistoryDao.findMessageHistoryById(messageId) != null
}
