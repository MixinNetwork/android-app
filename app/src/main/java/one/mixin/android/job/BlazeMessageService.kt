package one.mixin.android.job

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.birbit.android.jobqueue.network.NetworkEventProvider
import com.birbit.android.jobqueue.network.NetworkUtil
import com.uber.autodispose.android.lifecycle.scope
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import io.reactivex.disposables.Disposable
import io.reactivex.schedulers.Schedulers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import one.mixin.android.Constants.ACK_LIMIT
import one.mixin.android.Constants.DB_EXPIRED_LIMIT
import one.mixin.android.Constants.MARK_REMOTE_LIMIT
import one.mixin.android.Constants.TEAM_MIXIN_USER_ID
import java.util.concurrent.atomic.AtomicBoolean
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.api.service.CircleService
import one.mixin.android.api.service.ConversationService
import one.mixin.android.api.service.MessageService
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.datasource.RoomDatabaseCompat
import one.mixin.android.db.deleteMessageByIds
import one.mixin.android.db.flow.MessageFlow
import one.mixin.android.db.flow.MessageFlow.ANY_ID
import one.mixin.android.db.pending.PendingDatabase
import one.mixin.android.event.ExpiredEvent
import one.mixin.android.extension.base64RawURLEncode
import one.mixin.android.extension.currentTimeSeconds
import one.mixin.android.extension.networkConnected
import one.mixin.android.extension.notificationManager
import one.mixin.android.extension.supportsOreo
import one.mixin.android.fts.FtsDatabase
import one.mixin.android.fts.FtsIndexer
import one.mixin.android.fts.deleteByMessageIds
import one.mixin.android.job.BaseJob.Companion.PRIORITY_ACK_MESSAGE
import one.mixin.android.messenger.Hedwig
import one.mixin.android.messenger.HedwigImp
import one.mixin.android.messenger.PendingMessageCounter
import one.mixin.android.messenger.ReceiveMetadataCache
import one.mixin.android.receiver.ExitBroadcastReceiver
import one.mixin.android.session.CurrentUserScopeManager
import one.mixin.android.session.MissingAccountScopeException
import one.mixin.android.session.Session
import one.mixin.android.ui.common.BatteryOptimizationDialogActivity
import one.mixin.android.ui.home.MainActivity
import one.mixin.android.util.ChannelManager.Companion.createNodeChannel
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.RomUtil
import one.mixin.android.util.reportException
import one.mixin.android.vo.CallStateLiveData
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.absolutePath
import one.mixin.android.vo.createAckJob
import one.mixin.android.vo.generateConversationId
import one.mixin.android.vo.isTranscript
import one.mixin.android.websocket.ACKNOWLEDGE_MESSAGE_RECEIPTS
import one.mixin.android.websocket.BlazeAckMessage
import one.mixin.android.websocket.CREATE_MESSAGE
import one.mixin.android.websocket.ChatWebSocket
import one.mixin.android.websocket.PlainDataAction
import one.mixin.android.websocket.PlainJsonMessagePayload
import one.mixin.android.websocket.createParamBlazeMessage
import one.mixin.android.websocket.createPlainJsonParam
import timber.log.Timber
import javax.inject.Inject

internal suspend fun runExpiredCleanupWithRetry(
    retryDelayMillis: Long,
    onFailure: (Exception) -> Unit,
    cleanup: suspend () -> Unit,
) {
    while (true) {
        try {
            cleanup()
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailure(e)
            delay(retryDelayMillis)
        }
    }
}

internal class ExpiredCleanupWakeup {
    private val signals = Channel<Unit>(Channel.CONFLATED)
    @Volatile
    private var scheduledAt: Long? = null

    fun signal(expireAt: Long? = null) {
        val scheduled = scheduledAt
        if (expireAt == null || scheduled == null || expireAt < scheduled) {
            signals.trySend(Unit)
        }
    }

    suspend fun await(expireAt: Long?) {
        scheduledAt = expireAt
        try {
            if (expireAt == null) {
                signals.receive()
            } else {
                withTimeoutOrNull((expireAt * 1000 - System.currentTimeMillis()).coerceAtLeast(1)) {
                    signals.receive()
                }
            }
        } finally {
            scheduledAt = null
        }
    }
}

@AndroidEntryPoint
class BlazeMessageService : LifecycleService(), NetworkEventProvider.Listener, ChatWebSocket.WebSocketObserver {
    companion object {
        const val CHANNEL_NODE = "channel_node"
        const val FOREGROUND_ID = 666666
        const val ACTION_TO_BACKGROUND = "mixin.intent.action.TO_BACKGROUND"
        const val ACTION_ACTIVITY_RESUME = "action_activity_resume"
        const val ACTION_ACTIVITY_PAUSE = "action_activity_pause"
        private const val EXPIRED_OBSERVE_DELAY_MS = 1_500L
        private const val EXPIRED_CLEANUP_RETRY_DELAY_MS = 1_000L
        private const val EXPIRED_ACK_WAIT_TIMEOUT_MS = 100L
        private const val EXPIRED_CLEANUP_BATCH_DELAY_MS = 25L

        fun startService(
            ctx: Context,
            action: String? = null,
        ) {
            if (MixinApplication.get().isMessagingBlocked()) {
                Timber.i("Skip BlazeMessageService start because messaging is blocked, action=%s", action)
                return
            }
            if (!Session.checkToken()) {
                Timber.i("Skip BlazeMessageService start without an active session, action=%s", action)
                return
            }
            val intent =
                Intent(ctx, BlazeMessageService::class.java).apply {
                    this.action = action
                }
            try {
                ctx.startService(intent)
            } catch (e: Exception) {
                reportException(IllegalStateException("Can't start service, action:$action, ${e.message}"))
            }
        }

        fun stopService(ctx: Context) {
            val intent = Intent(ctx, BlazeMessageService::class.java)
            ctx.stopService(intent)
        }
    }

    @Inject
    lateinit var networkUtil: JobNetworkUtil

    @Inject
    lateinit var webSocket: ChatWebSocket

    @Inject
    lateinit var jobManager: MixinJobManager

    @Inject
    lateinit var callState: CallStateLiveData

    @Inject
    lateinit var messageService: MessageService

    @Inject
    lateinit var conversationService: ConversationService

    @Inject
    lateinit var circleService: CircleService

    @Inject
    lateinit var currentUserScopeManager: CurrentUserScopeManager

    @Inject
    lateinit var ftsIndexer: FtsIndexer

    @Inject
    lateinit var receiveMetadataCache: ReceiveMetadataCache

    @Inject
    lateinit var pendingMessageCounter: PendingMessageCounter

    private fun mixinDatabase(): MixinDatabase = currentUserScopeManager.getMixinDatabase()

    private fun pendingDatabase(): PendingDatabase = currentUserScopeManager.getPendingDatabase()

    private fun ftsDatabase(): FtsDatabase = currentUserScopeManager.getFtsDatabase()

    private fun messageDao() = mixinDatabase().messageDao()

    private fun transcriptMessageDao() = mixinDatabase().transcriptDao()

    private fun remoteMessageStatusDao() = mixinDatabase().remoteMessageStatusDao()

    private fun expiredMessageDao() = mixinDatabase().expiredMessageDao()

    private fun participantDao() = mixinDatabase().participantDao()

    private fun jobDao() = pendingDatabase().jobDao()

    private fun conversationDao() = mixinDatabase().conversationDao()

    private fun conversationExtDao() = mixinDatabase().conversationExtDao()

    private val gson = GsonHelper.customGson

    private val powerManager by lazy { getSystemService<PowerManager>() }
    private val activityManager by lazy { getSystemService<ActivityManager>() }
    private var isIgnoringBatteryOptimizations = false
    private var disposable: Disposable? = null
    private val destroyScope = scope(Lifecycle.Event.ON_DESTROY)

    private val hedwig: Hedwig by lazy {
        HedwigImp(
            currentUserScopeManager,
            jobManager,
            callState,
            ftsIndexer,
            receiveMetadataCache,
            pendingMessageCounter,
            lifecycleScope,
        )
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    @SuppressLint("AutoDispose")
    override fun onCreate() {
        super.onCreate()
        val app = MixinApplication.get()
        app.ensureUserUnlockedInitialized()
        if (app.isMessagingBlocked() || !Session.checkToken()) {
            Timber.i("Stop BlazeMessageService onCreate because messaging is blocked or the session is inactive")
            stopSelf()
            return
        }
        currentUserScopeManager.ensureScopeFromSession()
        webSocket.setWebSocketObserver(this)
        webSocket.setFloodSignalListener { count ->
            hedwig.onFloodMessagesInserted(count)
        }
        webSocket.connect()
        lifecycleScope.launch(Dispatchers.IO) {
            hedwig.takeOff()
            startObserveAck()
            startObserveStatus()
            startObserveExpired()
        }
        runExpiredJob()
        networkUtil.setListener(this)
        if (disposable == null) {
            disposable =
                RxBus.listen(ExpiredEvent::class.java).observeOn(Schedulers.io())
                    .autoDispose(destroyScope)
                    .subscribe { event ->
                        val expiredIn = event.expireIn
                        if (expiredIn != null) {
                            val currentTime = currentTimeSeconds()
                            val message = expiredMessageDao().getExpiredMessageById(event.messageId)
                            if (message != null && (message.expireAt == null || message.expireAt > currentTime + message.expireIn)) {
                                if (expiredMessageDao().markRead(event.messageId, currentTime) > 0) {
                                    startExpiredJob(currentTime + message.expireIn)
                                }
                            }
                        } else {
                            val expiredAt = requireNotNull(event.expireAt)
                            lifecycleScope.launch {
                                withContext(Dispatchers.IO) {
                                    startExpiredJob(expiredAt)
                                }
                            }
                        }
                    }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        super.onStartCommand(intent, flags, startId)
        if (MixinApplication.get().isMessagingBlocked() || !Session.checkToken()) {
            Timber.i("Stop BlazeMessageService onStartCommand because messaging is blocked or the session is inactive")
            stopSelf()
            return START_NOT_STICKY
        }
        updateIgnoringBatteryOptimizations()

        if (intent == null) return START_STICKY

        if (intent.action == ACTION_TO_BACKGROUND) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            if (!isIgnoringBatteryOptimizations) {
                BatteryOptimizationDialogActivity.show(this, true)
            }
            return START_STICKY
        }

        if (!isIgnoringBatteryOptimizations) {
            setForegroundIfNecessary()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        lifecycleScope.launch(Dispatchers.IO) {
            hedwig.land()
        }
        stopObserveAck()
        stopObserveStatus()
        stopObserveExpired()
        ackJob?.cancel()
        ackJob = null
        statusJob?.cancel()
        statusJob = null
        expiredObserveJob?.cancel()
        expiredObserveJob = null
        expiredJob?.cancel()
        expiredJob = null
        webSocket.disconnect()
        webSocket.setFloodSignalListener(null)
        webSocket.setWebSocketObserver(null)
        NotificationGenerator.clearBurstState()
        networkUtil.unregisterListener()
        disposable?.dispose()
        disposable = null
    }

    override fun onNetworkChange(networkStatus: Int) {
        if (networkStatus != NetworkUtil.DISCONNECTED && MixinApplication.get().isOnline.get() && !MixinApplication.get().isOldVersion()) {
            webSocket.connect()
        }
    }

    override fun onSocketClose() {
    }

    override fun onSocketOpen() {
        runAckJob()
    }

    private fun updateIgnoringBatteryOptimizations() {
        isIgnoringBatteryOptimizations = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !RomUtil.isEmui) {
            activityManager?.isBackgroundRestricted?.not()
        } else {
            powerManager?.isIgnoringBatteryOptimizations(packageName)
        } ?: false
    }

    @SuppressLint("NewApi")
    private fun setForegroundIfNecessary() {
        val exitIntent =
            Intent(this, ExitBroadcastReceiver::class.java).apply {
                action = ACTION_TO_BACKGROUND
            }
        val exitPendingIntent =
            PendingIntent.getBroadcast(
                this,
                0,
                exitIntent,
                PendingIntent.FLAG_IMMUTABLE,
            )

        val builder =
            NotificationCompat.Builder(this, CHANNEL_NODE)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.Messaging_node_running))
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setWhen(0)
                .setDefaults(0)
                .setSound(null)
                .setDefaults(0)
                .setOnlyAlertOnce(true)
                .setColor(ContextCompat.getColor(this, R.color.colorLightBlue))
                .setSmallIcon(R.drawable.ic_msg_default)
                .addAction(R.drawable.ic_close_black, getString(R.string.Exit), exitPendingIntent)
        val pendingIntent =
            PendingIntent.getActivity(
                this,
                0,
                MainActivity.getWakeUpIntent(this),
                PendingIntent.FLAG_IMMUTABLE,
            )

        builder.setContentIntent(pendingIntent)

        supportsOreo {
            createNodeChannel(notificationManager)
        }

        try {
            ServiceCompat.startForeground(this, FOREGROUND_ID, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
        } catch (e: Exception) {
            reportException(e)
            Timber.e(e)
        }
    }

    private var ackObserverJob: Job? = null

    private fun startObserveAck() {
        ackObserverJob?.cancel()
        ackObserverJob =
            pendingDatabase().observeInvalidation(lifecycleScope, "jobs") {
                runAckJob()
            }
    }

    private fun stopObserveAck() {
        ackObserverJob?.cancel()
        ackObserverJob = null
    }

    @Volatile
    private var ackJob: Job? = null

    @Synchronized
    private fun runAckJob() {
        try {
            if (ackJob?.isActive == true || !networkConnected() || !Session.checkToken()) {
                return
            }
            ackJob =
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        try {
                            processAck()
                            Session.getExtensionSessionId()?.let {
                                syncMessageStatusToExtension(it)
                            }
                        } catch (e: MissingAccountScopeException) {
                            Timber.i(e, "Skip ack job without an active account scope")
                        }
                    }
                }
        } catch (e: Exception) {
            Timber.e(e)
        }
    }

    private var lastAckPendingCount = 0

    private suspend fun processAck(): Boolean {
        var consecutiveFailures = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!networkConnected() || !Session.checkToken()) {
                return false
            }
            val fetchLimit = ACK_LIMIT * 3
            val ackMessages = jobDao().findAckJobs(fetchLimit)
            if (ackMessages.isEmpty()) {
                return false
            } else if (ackMessages.size >= ACK_LIMIT) {
                jobDao().getJobsCount().apply {
                    if (this >= 10000 && this - lastAckPendingCount >= 10000) {
                        lastAckPendingCount = this
                        reportException("ack job count: $this", Exception())
                    }
                }
            }

            val chunks = ackMessages.chunked(ACK_LIMIT)
            val anyFailed = AtomicBoolean(false)
            val succeededJobs =
                coroutineScope {
                    chunks.map { chunk ->
                        async(Dispatchers.IO) {
                            try {
                                messageService.acknowledgements(
                                    chunk.map {
                                        gson.fromJson(
                                            it.blazeMessage,
                                            BlazeAckMessage::class.java,
                                        )
                                    },
                                )
                                chunk
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Timber.e(e, "Send ack exception")
                                anyFailed.set(true)
                                null
                            }
                        }
                    }.awaitAll().filterNotNull().flatten()
                }

            if (succeededJobs.isNotEmpty()) {
                jobDao().deleteList(succeededJobs)
                consecutiveFailures = 0
            }

            if (anyFailed.get()) {
                consecutiveFailures++
                val backoffMs = (1000L shl minOf(consecutiveFailures - 1, 5)).coerceAtMost(30_000L)
                delay(backoffMs)
            }
        }
    }

    private suspend fun syncMessageStatusToExtension(sessionId: String) {
        val jobs = jobDao().findCreateMessageJobs()
        val accountId = Session.getAccountId()
        if (jobs.isEmpty() || accountId == null) {
            return
        }
        jobs.map { gson.fromJson(it.blazeMessage, BlazeAckMessage::class.java) }.let {
            val plainText =
                gson.toJson(
                    PlainJsonMessagePayload(
                        action = PlainDataAction.ACKNOWLEDGE_MESSAGE_RECEIPTS.name,
                        ackMessages = it,
                    ),
                )
            val encoded = plainText.toByteArray().base64RawURLEncode()
            val bm = createParamBlazeMessage(createPlainJsonParam(participantDao().joinedConversationId(accountId) ?: generateConversationId(accountId, TEAM_MIXIN_USER_ID), accountId, encoded, sessionId))
            jobManager.addJobInBackground(SendPlaintextJob(bm, PRIORITY_ACK_MESSAGE))
            jobDao().deleteList(jobs)
        }
    }

    private var statusObserverJob: Job? = null

    private fun startObserveStatus() {
        val db = mixinDatabase()
        statusObserverJob?.cancel()
        statusObserverJob =
            RoomDatabaseCompat.observeInvalidation(lifecycleScope, db, "remote_messages_status") {
                runStatusJob()
            }
    }

    private fun stopObserveStatus() {
        statusObserverJob?.cancel()
        statusObserverJob = null
    }

    private var statusJob: Job? = null

    private var expiredObserverJob: Job? = null

    private fun startObserveExpired() {
        val db = mixinDatabase()
        expiredObserverJob?.cancel()
        expiredObserverJob =
            RoomDatabaseCompat.observeInvalidation(lifecycleScope, db, "expired_messages") {
                scheduleExpiredObserveJob()
            }
    }

    private fun stopObserveExpired() {
        expiredObserverJob?.cancel()
        expiredObserverJob = null
    }

    private val expiredCleanupMutex = Mutex()
    private val expiredWakeup = ExpiredCleanupWakeup()
    private var expiredJob: Job? = null
    private var expiredObserveJob: Job? = null

    @Synchronized
    private fun scheduleExpiredObserveJob() {
        if (expiredObserveJob?.isActive == true) {
            return
        }
        expiredObserveJob =
            lifecycleScope.launch {
                delay(EXPIRED_OBSERVE_DELAY_MS)
                clearExpiredObserveJob()
                try {
                    withContext(Dispatchers.IO) {
                        val expireAt = expiredMessageDao().getFirstExpiredMessage()?.expireAt
                        expiredWakeup.signal(expireAt)
                        runExpiredJob()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e)
                    scheduleExpiredObserveJob()
                }
            }
    }

    @Synchronized
    private fun clearExpiredObserveJob() {
        expiredObserveJob = null
    }

    @Synchronized
    private fun runStatusJob() {
        try {
            if (statusJob?.isActive == true) {
                return
            }
            statusJob =
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        processStatus()
                    }
                }
        } catch (e: Exception) {
            Timber.e(e)
        }
    }

    private tailrec fun processStatus(): Boolean {
        val list = remoteMessageStatusDao().findRemoteMessageStatus()
        if (list.isEmpty()) {
            return false
        }
        list.map { msg ->
            createAckJob(
                ACKNOWLEDGE_MESSAGE_RECEIPTS,
                BlazeAckMessage(msg.messageId, MessageStatus.READ.name),
            )
        }.apply {
            pendingDatabase().insertJobs(this)
        }
        Session.getExtensionSessionId()?.let { _ ->
            val conversationId = list.first().conversationId
            list.map { msg ->
                createAckJob(CREATE_MESSAGE, BlazeAckMessage(msg.messageId, MessageStatus.READ.name, msg.expireAt), conversationId)
            }.let { jobs ->
                pendingDatabase().insertJobs(jobs)
            }
        }
        remoteMessageStatusDao().deleteByMessageIds(list.map { it.messageId })
        return if (list.size >= MARK_REMOTE_LIMIT) {
            statusJob?.ensureActive()
            processStatus()
        } else {
            true
        }
    }

    @Synchronized
    private fun runExpiredJob() {
        if (expiredJob?.isActive == true) {
            return
        }
        expiredJob =
            lifecycleScope.launch {
                expiredCleanupMutex.withLock {
                    runExpiredCleanupWithRetry(
                        retryDelayMillis = EXPIRED_CLEANUP_RETRY_DELAY_MS,
                        onFailure = { Timber.e(it) },
                    ) {
                        withContext(Dispatchers.IO) {
                            processExpiredMessage()
                        }
                    }
                }
            }
    }

    private fun startExpiredJob(expiredTime: Long) {
        expiredWakeup.signal(expiredTime)
        runExpiredJob()
    }

    private suspend fun awaitAckJob() {
        if (!networkConnected()) {
            return
        }
        val currentAckJob = ackJob
        if (currentAckJob?.isActive != true) {
            return
        }
        withTimeoutOrNull(EXPIRED_ACK_WAIT_TIMEOUT_MS) {
            currentAckJob.join()
        }
    }

    private tailrec suspend fun processExpiredMessage() {
        val messages =
            expiredMessageDao().getExpiredMessages(currentTimeSeconds(), DB_EXPIRED_LIMIT)
        currentCoroutineContext().ensureActive()
        if (messages.isEmpty()) {
            val firstExpiredMessage = expiredMessageDao().getFirstExpiredMessage()
            currentCoroutineContext().ensureActive()
            expiredWakeup.await(firstExpiredMessage?.expireAt)
            currentCoroutineContext().ensureActive()
            processExpiredMessage()
        } else {
            awaitAckJob()
            currentCoroutineContext().ensureActive()
            val ids = messages.map { it.messageId }
            val media = (
                messageDao().findMessageMediaByIds(ids) +
                    pendingDatabase().pendingMessageDao().findMessageMediaByIds(ids)
                ).associateBy { it.messageId }.values
            val paths = media.mapNotNull {
                it.absolutePath(MixinApplication.appContext, it.conversationId, it.mediaUrl)
            }.distinct()
            if (paths.isNotEmpty()) {
                jobManager.addJobInBackground(AttachmentDeleteJob(*paths.toTypedArray()))
            }
            val transcriptIds = media.filter { it.isTranscript() }.map { it.messageId }
            if (transcriptIds.isNotEmpty()) {
                jobManager.addJobInBackground(TranscriptDeleteJob(transcriptIds))
            }
            ftsDatabase().deleteByMessageIds(ids)
            pendingDatabase().deletePendingMessageByIds(ids)
            mixinDatabase().deleteMessageByIds(ids)
            MessageFlow.delete(ANY_ID, ids)
            delay(EXPIRED_CLEANUP_BATCH_DELAY_MS)
            currentCoroutineContext().ensureActive()
            processExpiredMessage()
        }
    }
}
