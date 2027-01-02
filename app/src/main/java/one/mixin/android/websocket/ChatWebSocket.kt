package one.mixin.android.websocket

import android.annotation.SuppressLint
import android.os.SystemClock
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.gson.Gson
import com.google.gson.JsonObject
import io.reactivex.Observable
import io.reactivex.disposables.Disposable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import one.mixin.android.Constants.API.Mixin_WS_URL
import one.mixin.android.Constants.API.WS_URL
import one.mixin.android.MixinApplication
import one.mixin.android.api.ClientErrorException
import one.mixin.android.api.service.AccountService
import one.mixin.android.db.OffsetDao
import one.mixin.android.db.insertNoReplace
import one.mixin.android.db.makeMessageStatus
import one.mixin.android.di.isNeedSwitch
import one.mixin.android.extension.gzip
import one.mixin.android.extension.networkConnected
import one.mixin.android.extension.runOnUiThread
import one.mixin.android.extension.ungzip
import one.mixin.android.job.DecryptCallMessage.Companion.listPendingOfferHandled
import one.mixin.android.job.MixinJobManager
import one.mixin.android.job.RefreshOffsetJob
import one.mixin.android.session.CurrentUserScopeManager
import one.mixin.android.session.MissingAccountScopeException
import one.mixin.android.session.Session
import one.mixin.android.util.ErrorHandler.Companion.AUTHENTICATION
import one.mixin.android.util.ErrorHandler.Companion.OLD_VERSION
import one.mixin.android.util.FLOOD_WRITE_THREAD
import one.mixin.android.util.GzipException
import one.mixin.android.util.WS_PARSE_THREAD
import one.mixin.android.util.reportException
import one.mixin.android.vo.FloodMessage
import one.mixin.android.vo.LinkState
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.Offset
import one.mixin.android.vo.STATUS_OFFSET
import one.mixin.android.vo.createAckJob
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ChatWebSocket(
    private var applicationScope: CoroutineScope,
    private val okHttpClient: OkHttpClient,
    private val accountService: AccountService,
    private val currentUserScopeManager: CurrentUserScopeManager,
    private val jobManager: MixinJobManager,
    private val linkState: LinkState,
) : WebSocketListener() {
    private fun mixinDatabase() = currentUserScopeManager.getMixinDatabase()
    private fun pendingDatabase() = currentUserScopeManager.getPendingDatabase()
    private fun offsetDao(): OffsetDao = mixinDatabase().offsetDao()

    private val failCode = 1000
    private val quitCode = 1001
    var connected: Boolean = false
    private var client: WebSocket? = null
    private val transactions = ConcurrentHashMap<String, WebSocketTransaction>()
    private val gson = Gson()
    private var homeUrl = Mixin_WS_URL

    companion object {
        val TAG = ChatWebSocket::class.java.simpleName
        private const val INCOMING_FRAME_CHANNEL_CAPACITY = 4096
        private const val FLOOD_CHANNEL_CAPACITY = 4096
        private const val FLOOD_BATCH_MAX_SIZE = 300
        private const val FLOOD_BATCH_WINDOW_MS = 15L
        private const val FLOOD_BURST_IDLE_THRESHOLD_MS = 20L
    }

    private data class ScopedFrame(
        val scopeVersion: Long,
        val bytes: ByteString,
    )

    private data class ScopedFloodMessage(
        val scopeVersion: Long,
        val message: FloodMessage,
    )

    private val incomingFrames = Channel<ScopedFrame>(capacity = INCOMING_FRAME_CHANNEL_CAPACITY)
    private val floodWriteChannel = Channel<ScopedFloodMessage>(capacity = FLOOD_CHANNEL_CAPACITY)

    @Volatile
    private var floodSignalListener: ((Int) -> Unit)? = null

    init {
        connected = false
        startFrameParseLoop()
        startFloodMicroBatchLoop()
    }

    fun setFloodSignalListener(listener: ((Int) -> Unit)?) {
        floodSignalListener = listener
    }

    private fun drainQueuedChannels() {
        while (incomingFrames.tryReceive().isSuccess) {
            // Drop queued frames from the previous connection/account scope
        }
        while (floodWriteChannel.tryReceive().isSuccess) {
            // Drop buffered flood rows from the previous connection/account scope
        }
    }

    private fun startFrameParseLoop() {
        applicationScope.launch(WS_PARSE_THREAD) {
            for (frame in incomingFrames) {
                processIncomingFrame(frame)
            }
        }
    }

    private fun startFloodMicroBatchLoop() {
        applicationScope.launch(FLOOD_WRITE_THREAD) {
            var lastFlushElapsedMs = 0L
            while (isActive) {
                val first = floodWriteChannel.receive()
                val activeScope = currentUserScopeManager.getScopeVersion()
                if (first.scopeVersion != activeScope) {
                    continue
                }
                val batch = ArrayList<FloodMessage>(FLOOD_BATCH_MAX_SIZE)
                batch.add(first.message)
                drainFloodChannel(batch, activeScope)

                val now = SystemClock.elapsedRealtime()
                if (batch.size < FLOOD_BATCH_MAX_SIZE && (batch.size >= 2 || now - lastFlushElapsedMs <= FLOOD_BURST_IDLE_THRESHOLD_MS)) {
                    val deadline = now + FLOOD_BATCH_WINDOW_MS
                    while (batch.size < FLOOD_BATCH_MAX_SIZE) {
                        val remaining = deadline - SystemClock.elapsedRealtime()
                        if (remaining <= 0L) break
                        val next = withTimeoutOrNull(remaining) { floodWriteChannel.receive() } ?: break
                        if (next.scopeVersion != activeScope) {
                            if (currentUserScopeManager.getScopeVersion() != activeScope) break
                            continue
                        }
                        batch.add(next.message)
                        drainFloodChannel(batch, activeScope)
                    }
                }

                if (activeScope != currentUserScopeManager.getScopeVersion()) {
                    continue
                }
                try {
                    pendingDatabase().insertFloodMessages(batch)
                    lastFlushElapsedMs = SystemClock.elapsedRealtime()
                    floodSignalListener?.invoke(batch.size)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: MissingAccountScopeException) {
                    Timber.i(e, "Skip flood batch write without an active account scope")
                } catch (e: Exception) {
                    Timber.e(e, "Insert flood batch failed")
                    reportException(e)
                }
            }
        }
    }

    private fun drainFloodChannel(
        batch: MutableList<FloodMessage>,
        expectedScopeVersion: Long,
    ) {
        while (batch.size < FLOOD_BATCH_MAX_SIZE) {
            val next = floodWriteChannel.tryReceive().getOrNull() ?: break
            if (next.scopeVersion == expectedScopeVersion) {
                batch.add(next.message)
            }
        }
    }

    private fun enqueueFloodMessage(
        scopeVersion: Long,
        floodMessage: FloodMessage,
    ) {
        if (scopeVersion != currentUserScopeManager.getScopeVersion()) return
        val item = ScopedFloodMessage(scopeVersion, floodMessage)
        if (!floodWriteChannel.trySend(item).isSuccess) {
            runBlocking {
                floodWriteChannel.send(item)
            }
        }
    }

    private var hostFlag = false

    @Synchronized
    fun connect() {
        if (MixinApplication.get().isOldVersion()) {
            disconnect()
            return
        }
        if (client == null) {
            connected = false
            homeUrl =
                if (hostFlag) {
                    Mixin_WS_URL
                } else {
                    WS_URL
                }
            client = okHttpClient.newWebSocket(Request.Builder().url(homeUrl).build(), this)
        }
    }

    @Synchronized
    fun disconnect() {
        drainQueuedChannels()
        if (client != null) {
            closeInternal(quitCode)
            transactions.clear()
            connectTimer?.dispose()
            client = null
            connected = false
        }
    }

    @Synchronized
    fun sendMessage(
        blazeMessage: BlazeMessage,
        timeout: Long = 5,
    ): BlazeMessage? {
        var bm: BlazeMessage? = null
        val latch = CountDownLatch(1)
        val transaction =
            WebSocketTransaction(
                blazeMessage.id,
                object : TransactionCallbackSuccess {
                    override fun success(data: BlazeMessage) {
                        bm = data
                        latch.countDown()
                    }
                },
                object : TransactionCallbackError {
                    override fun error(data: BlazeMessage?) {
                        bm = data
                        latch.countDown()
                    }
                },
            )
        if (client != null && connected) {
            transactions[blazeMessage.id] = transaction
            val result = client!!.send(gson.toJson(blazeMessage).gzip())
            if (result) {
                latch.await(timeout, TimeUnit.SECONDS)
            }
        } else {
            Timber.tag(TAG).e("WebSocket not connect")
        }
        return bm
    }

    private fun sendPendingMessage() {
        val blazeMessage = createListPendingMessage(pendingDatabase().getLastBlazeMessageCreatedAt())
        val transaction =
            WebSocketTransaction(
                blazeMessage.id,
                object : TransactionCallbackSuccess {
                    override fun success(data: BlazeMessage) {
                        listPendingOfferHandled = false
                    }
                },
                object : TransactionCallbackError {
                    override fun error(data: BlazeMessage?) {
                        if (data?.error?.code == OLD_VERSION || MixinApplication.get().isOldVersion()) {
                            return
                        }
                        sendPendingMessage()
                    }
                },
            )
        transactions[blazeMessage.id] = transaction
        client?.send(gson.toJson(blazeMessage).gzip())
    }

    override fun onOpen(
        webSocket: WebSocket,
        response: Response,
    ) {
        if (MixinApplication.get().isOldVersion()) {
            disconnect()
            webSocket.cancel()
            return
        }
        if (client != null) {
            connected = true
            client = webSocket
            webSocketObserver?.onSocketOpen()
            MixinApplication.appContext.runOnUiThread {
                linkState.state = LinkState.ONLINE
            }
            connectTimer?.dispose()
            if (!MixinApplication.get().isOldVersion()) {
                jobManager.start()
                jobManager.addJobInBackground(RefreshOffsetJob())
                sendPendingMessage()
            }
        }
    }

    override fun onMessage(
        webSocket: WebSocket,
        bytes: ByteString,
    ) {
        val frame = ScopedFrame(currentUserScopeManager.getScopeVersion(), bytes)
        if (!incomingFrames.trySend(frame).isSuccess) {
            runBlocking {
                incomingFrames.send(frame)
            }
        }
    }

    private fun processIncomingFrame(frame: ScopedFrame) {
        if (frame.scopeVersion != currentUserScopeManager.getScopeVersion()) {
            return
        }
        try {
            val json = frame.bytes.ungzip()
            val blazeMessage = gson.fromJson(json, BlazeMessage::class.java)
            if (frame.scopeVersion != currentUserScopeManager.getScopeVersion()) {
                return
            }
            if (blazeMessage.error == null) {
                dispatchWebSocketTransaction(transactions, blazeMessage, isError = false)
                if (blazeMessage.data != null && blazeMessage.isReceiveMessageAction()) {
                    handleReceiveMessage(blazeMessage, frame.scopeVersion)
                }
            } else {
                if (blazeMessage.error.code == OLD_VERSION) {
                    dispatchWebSocketTransaction(transactions, blazeMessage, isError = true)
                    MixinApplication.get().gotoOldVersionAlert()
                    disconnect()
                    return
                }
                dispatchWebSocketTransaction(transactions, blazeMessage, isError = true)
                if (blazeMessage.action == ERROR_ACTION && blazeMessage.error.code == AUTHENTICATION) {
                    try {
                        val errorDescription = "Force logout webSocket.\nblazeMessage: $blazeMessage"
                        val ise = IllegalStateException(errorDescription)
                        FirebaseCrashlytics.getInstance().log("401 $errorDescription")
                        reportException(ise)
                        val response = accountService.getMe().execute()
                        if (response.body()?.errorCode == AUTHENTICATION) {
                            connected = false
                            closeInternal(quitCode)
                        } else {
                            closeInternal(failCode)
                        }
                    } catch (e: Exception) {
                        reportException(e)
                    }
                }
            }
        } catch (e: GzipException) {
            reportException(e)
        } catch (e: MissingAccountScopeException) {
            Timber.i(e, "Skip websocket frame without an active account scope")
        } catch (e: Exception) {
            Timber.e(e, "Process websocket frame failed")
            reportException(e)
        }
    }

    @SuppressLint("CheckResult")
    @Synchronized
    override fun onClosed(
        webSocket: WebSocket,
        code: Int,
        reason: String,
    ) {
        connected = false
        if (MixinApplication.get().isOldVersion()) {
            disconnect()
            webSocket.cancel()
            return
        }
        if (code == failCode) {
            closeInternal(code)
            jobManager.stop()
            if (connectTimer == null || connectTimer?.isDisposed == true) {
                connectTimer =
                    Observable.interval(2000, TimeUnit.MILLISECONDS).subscribe(
                        {
                            if (!MixinApplication.get().isOldVersion() && MixinApplication.appContext.networkConnected() && Session.checkToken()) {
                                connect()
                            }
                        },
                        {
                        },
                    )
            }
        } else {
            webSocket.cancel()
        }
    }

    private var connectTimer: Disposable? = null

    @Synchronized
    override fun onFailure(
        webSocket: WebSocket,
        t: Throwable,
        response: Response?,
    ) {
        if (t.isNeedSwitch()) {
            hostFlag = !hostFlag
        }
        Timber.e(t, "WebSocket onFailure $homeUrl")
        if (client != null) {
            if (MixinApplication.get().isOldVersion() || (t is ClientErrorException && (t.code == AUTHENTICATION || t.code == OLD_VERSION))) {
                closeInternal(quitCode)
            } else {
                onClosed(webSocket, failCode, "OK")
            }
        }
    }

    private fun closeInternal(code: Int) {
        try {
            connected = false
            if (client != null) {
                client!!.close(code, "OK")
            }
        } catch (e: Exception) {
            reportException(e)
        } finally {
            client = null
            webSocketObserver?.onSocketClose()
            MixinApplication.appContext.runOnUiThread {
                linkState.state = LinkState.OFFLINE
            }
        }
    }

    private fun handleReceiveMessage(
        blazeMessage: BlazeMessage,
        scopeVersion: Long,
    ) {
        if (scopeVersion != currentUserScopeManager.getScopeVersion()) return
        val dataElement = blazeMessage.data ?: return
        val mixinDatabase = mixinDatabase()
        val pendingDatabase = pendingDatabase()
        val accountId = Session.getAccountId()
        if (blazeMessage.action == ACKNOWLEDGE_MESSAGE_RECEIPT) {
            val data = gson.fromJson(dataElement, BlazeMessageData::class.java)
            val offsetDao = offsetDao()
            mixinDatabase.makeMessageStatus(data.status, data.messageId) // Ack of the server, conversationId is ""
            pendingDatabase.makeMessageStatus(data.status, data.messageId)
            val offset = offsetDao.getStatusOffset()
            if (offset == null || offset != data.updatedAt) {
                offsetDao.insert(Offset(STATUS_OFFSET, data.updatedAt))
            }
        } else if (blazeMessage.action == CREATE_MESSAGE || blazeMessage.action == CREATE_CALL || blazeMessage.action == CREATE_KRAKEN) {
            val dataObj = if (dataElement.isJsonObject) dataElement.asJsonObject else null
            val userId = dataObj?.getStringOrNull("user_id")
            val category = dataObj?.getStringOrNull("category") ?: ""
            val messageId = dataObj?.getStringOrNull("message_id")
            if (dataObj != null && userId == accountId && category.isEmpty() && !messageId.isNullOrBlank()) { // Ack of the create message
                val status = dataObj.getStringOrNull("status") ?: return
                mixinDatabase.makeMessageStatus(status, messageId)
                pendingDatabase.makeMessageStatus(status, messageId)
            } else {
                val createdAt = dataObj?.getStringOrNull("created_at") ?: ""
                val rawJson = dataObj?.toString()
                if (rawJson.isNullOrBlank() || messageId.isNullOrBlank()) {
                    reportException(IllegalArgumentException("Error flood data: ${blazeMessage.id} ${blazeMessage.action}"))
                    if (!messageId.isNullOrBlank()) {
                        mixinDatabase.jobDao().insertNoReplace(createAckJob(ACKNOWLEDGE_MESSAGE_RECEIPTS, BlazeAckMessage(messageId, MessageStatus.DELIVERED.name)))
                    }
                    return
                }
                enqueueFloodMessage(scopeVersion, FloodMessage(messageId, rawJson, createdAt))
            }
        } else {
            val messageId =
                if (dataElement.isJsonObject) {
                    dataElement.asJsonObject.getStringOrNull("message_id")
                } else {
                    null
                } ?: return
            pendingDatabase.insertJob(createAckJob(ACKNOWLEDGE_MESSAGE_RECEIPTS, BlazeAckMessage(messageId, MessageStatus.READ.name)))
        }
    }

    private fun JsonObject.getStringOrNull(key: String): String? {
        val element = get(key) ?: return null
        return if (element.isJsonPrimitive) element.asString else null
    }

    private var webSocketObserver: WebSocketObserver? = null

    fun setWebSocketObserver(webSocketObserver: WebSocketObserver?) {
        this.webSocketObserver = webSocketObserver
    }

    interface WebSocketObserver {
        fun onSocketClose()

        fun onSocketOpen()
    }
}

internal fun dispatchWebSocketTransaction(
    transactions: ConcurrentHashMap<String, WebSocketTransaction>,
    blazeMessage: BlazeMessage,
    isError: Boolean,
) {
    val transaction = transactions.remove(blazeMessage.id) ?: return
    if (isError) {
        transaction.error.error(blazeMessage)
    } else {
        transaction.success.success(blazeMessage)
    }
}
