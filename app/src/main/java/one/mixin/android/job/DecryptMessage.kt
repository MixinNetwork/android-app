package one.mixin.android.job

import android.app.Activity
import android.app.NotificationManager
import androidx.collection.arrayMapOf
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.gson.JsonSyntaxException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import one.mixin.android.Constants
import one.mixin.android.MixinApplication
import one.mixin.android.RxBus
import one.mixin.android.api.handleMixinResponse
import one.mixin.android.crypto.Base64
import one.mixin.android.crypto.SignalProtocol
import one.mixin.android.crypto.requestResendKey
import one.mixin.android.crypto.vo.RatchetStatus
import one.mixin.android.db.commitReceiveBatch
import one.mixin.android.db.flow.MessageFlow
import one.mixin.android.db.insertAndNotifyConversation
import one.mixin.android.db.insertMessage
import one.mixin.android.db.insertNoReplace
import one.mixin.android.db.pending.PendingDatabase
import one.mixin.android.event.CircleDeleteEvent
import one.mixin.android.event.ExpiredEvent
import one.mixin.android.event.PinMessageEvent
import one.mixin.android.event.RecallEvent
import one.mixin.android.event.SenderKeyChange
import one.mixin.android.event.SessionEvent
import one.mixin.android.extension.autoDownload
import one.mixin.android.extension.autoDownloadDocument
import one.mixin.android.extension.autoDownloadPhoto
import one.mixin.android.extension.autoDownloadVideo
import one.mixin.android.extension.base64RawURLEncode
import one.mixin.android.extension.createAtToLong
import one.mixin.android.extension.currentTimeSeconds
import one.mixin.android.extension.decodeBase64
import one.mixin.android.extension.decodeBase64UrlOrStd
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.findLastUrl
import one.mixin.android.extension.getDeviceId
import one.mixin.android.extension.getFilePath
import one.mixin.android.extension.joinWhiteSpace
import one.mixin.android.extension.nowInUtc
import one.mixin.android.extension.postOptimize
import one.mixin.android.extension.putString
import one.mixin.android.extension.toByteArray
import one.mixin.android.extension.toSeconds
import one.mixin.android.fts.FtsIndexEntry
import one.mixin.android.fts.deleteByMessageIdDirect
import one.mixin.android.fts.insertFts4
import one.mixin.android.fts.insertOrReplaceMessageFts4
import one.mixin.android.fts.toFtsIndexEntry
import one.mixin.android.messenger.PendingNotification
import one.mixin.android.messenger.ReceiveBatchBuffer
import one.mixin.android.messenger.ReceiveBatchCommitCoordinator
import one.mixin.android.util.FTS_THREAD
import one.mixin.android.job.BaseJob.Companion.PRIORITY_SEND_ATTACHMENT_MESSAGE
import one.mixin.android.session.Session
import one.mixin.android.ui.transfer.TransferActivity
import one.mixin.android.ui.transfer.vo.TransferCommand
import one.mixin.android.ui.transfer.vo.TransferCommandAction
import one.mixin.android.ui.web.replaceApp
import one.mixin.android.util.ColorUtil
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.PENDING_DB_THREAD
import one.mixin.android.util.cancelConversationNotifications
import one.mixin.android.util.hyperlink.parseHyperlink
import one.mixin.android.util.mention.parseMentionData
import one.mixin.android.util.mention.resolveMentionUsers
import one.mixin.android.util.reportException
import one.mixin.android.vo.ActionButtonData
import one.mixin.android.vo.AppCap
import one.mixin.android.vo.AppCardData
import one.mixin.android.vo.AttachmentExtra
import one.mixin.android.vo.CircleConversation
import one.mixin.android.vo.ConversationStatus
import one.mixin.android.vo.ExpiredMessage
import one.mixin.android.vo.Account
import one.mixin.android.vo.FloodMessage
import one.mixin.android.vo.Hyperlink
import one.mixin.android.vo.MediaStatus
import one.mixin.android.vo.Message
import one.mixin.android.vo.MessageCategory
import one.mixin.android.vo.MessageHistory
import one.mixin.android.vo.MessageMention
import one.mixin.android.vo.MessageMentionStatus
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.Participant
import one.mixin.android.vo.ParticipantSession
import one.mixin.android.vo.PinMessage
import one.mixin.android.vo.PinMessageMinimal
import one.mixin.android.vo.QuoteMessageItem
import one.mixin.android.vo.RemoteMessageStatus
import one.mixin.android.vo.ResendSessionMessage
import one.mixin.android.vo.SYSTEM_USER
import one.mixin.android.vo.Snapshot
import one.mixin.android.vo.SnapshotType
import one.mixin.android.vo.TranscriptMessage
import one.mixin.android.vo.TranscriptMinimal
import one.mixin.android.vo.createAckJob
import one.mixin.android.vo.createAttachmentMessage
import one.mixin.android.vo.createAudioMessage
import one.mixin.android.vo.createContactMessage
import one.mixin.android.vo.createLiveMessage
import one.mixin.android.vo.createLocationMessage
import one.mixin.android.vo.createMediaMessage
import one.mixin.android.vo.createMessage
import one.mixin.android.vo.createPinMessage
import one.mixin.android.vo.createPostMessage
import one.mixin.android.vo.createReplyTextMessage
import one.mixin.android.vo.createStickerMessage
import one.mixin.android.vo.createSystemUser
import one.mixin.android.vo.createTranscriptMessage
import one.mixin.android.vo.createVideoMessage
import one.mixin.android.vo.generateConversationId
import one.mixin.android.vo.isAttachment
import one.mixin.android.vo.isAudio
import one.mixin.android.vo.isContact
import one.mixin.android.vo.isData
import one.mixin.android.vo.isIllegalMessageCategory
import one.mixin.android.vo.isImage
import one.mixin.android.vo.isMine
import one.mixin.android.vo.isPost
import one.mixin.android.vo.isSignal
import one.mixin.android.vo.isSticker
import one.mixin.android.vo.isText
import one.mixin.android.vo.isTranscript
import one.mixin.android.vo.isVideo
import one.mixin.android.vo.mediaDownloaded
import one.mixin.android.vo.safe.SafeDeposit
import one.mixin.android.vo.safe.SafeSnapshot
import one.mixin.android.vo.safe.SafeSnapshotType
import one.mixin.android.vo.toJson
import one.mixin.android.websocket.ACKNOWLEDGE_MESSAGE_RECEIPTS
import one.mixin.android.websocket.AttachmentMessagePayload
import one.mixin.android.websocket.BlazeAckMessage
import one.mixin.android.websocket.BlazeMessageData
import one.mixin.android.websocket.ContactMessagePayload
import one.mixin.android.websocket.LIST_PENDING_MESSAGES
import one.mixin.android.websocket.LiveMessagePayload
import one.mixin.android.websocket.PinAction
import one.mixin.android.websocket.PinMessagePayload
import one.mixin.android.websocket.PlainDataAction
import one.mixin.android.websocket.PlainJsonMessagePayload
import one.mixin.android.websocket.RecallMessagePayload
import one.mixin.android.websocket.ResendData
import one.mixin.android.websocket.StickerMessagePayload
import one.mixin.android.websocket.SystemCircleMessageAction
import one.mixin.android.websocket.SystemCircleMessagePayload
import one.mixin.android.websocket.SystemConversationAction
import one.mixin.android.websocket.SystemConversationMessagePayload
import one.mixin.android.websocket.SystemSessionMessageAction
import one.mixin.android.websocket.SystemSessionMessagePayload
import one.mixin.android.websocket.SystemUserMessageAction
import one.mixin.android.websocket.SystemUserMessagePayload
import one.mixin.android.websocket.checkLocationData
import one.mixin.android.websocket.createParamBlazeMessage
import one.mixin.android.websocket.createPlainJsonParam
import one.mixin.android.websocket.invalidData
import org.threeten.bp.ZonedDateTime
import org.whispersystems.libsignal.NoSessionException
import org.whispersystems.libsignal.SignalProtocolAddress
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.util.UUID

class DecryptMessage(private val lifecycleScope: CoroutineScope) : Injector() {
    companion object {
        val TAG = DecryptMessage::class.java.simpleName
        const val GROUP = "DecryptMessage"
    }

    private var refreshKeyMap = arrayMapOf<String, Long?>()
    private val gson = GsonHelper.customGson

    private var activeBatch: ReceiveBatchBuffer? = null
    private var activePendingDatabase: PendingDatabase? = null

    private val accountId: String?
        get() = Session.getAccountId()

    fun onRun(data: BlazeMessageData) {
        ensureSessionInjection()
        if (isExistMessage(data.messageId)) {
            updateRemoteMessageStatus(data.messageId, MessageStatus.DELIVERED)
            return
        }
        processMessage(data)
    }

    fun onRunBatch(
        floodMessages: List<FloodMessage>,
        pendingDatabase: PendingDatabase,
        hasLegacyPending: Boolean,
        callMessageDecrypt: DecryptCallMessage,
    ) {
        if (floodMessages.isEmpty()) return
        ensureSessionInjection()

        val parsed = ArrayList<Pair<FloodMessage, BlazeMessageData?>>(floodMessages.size)
        val candidateIds = ArrayList<String>(floodMessages.size)
        for (floodMessage in floodMessages) {
            val data =
                try {
                    gson.fromJson(floodMessage.data, BlazeMessageData::class.java)
                } catch (e: Exception) {
                    Timber.e(e, "Failed to parse flood message ${floodMessage.messageId}")
                    null
                }
            parsed.add(floodMessage to data)
            if (data != null) {
                candidateIds.add(data.messageId)
            }
        }

        val existingIds = HashSet<String>()
        if (candidateIds.isNotEmpty()) {
            candidateIds.chunked(500).forEach { chunk ->
                existingIds.addAll(messageDao.findExistingMessageIds(chunk))
                existingIds.addAll(messageHistoryDao.findExistingMessageIds(chunk))
                if (hasLegacyPending) {
                    existingIds.addAll(pendingMessagesDao.findExistingMessageIds(chunk))
                }
            }
        }

        val batch = ReceiveBatchBuffer()
        activePendingDatabase = pendingDatabase
        signalProtocol.beginBatch()
        try {
            for ((floodMessage, data) in parsed) {
                if (data == null) {
                    batch.floodMessageIdsToDelete.add(floodMessage.messageId)
                    batch.ackJobs.add(
                        createAckJob(
                            ACKNOWLEDGE_MESSAGE_RECEIPTS,
                            BlazeAckMessage(floodMessage.messageId, MessageStatus.DELIVERED.name),
                        ),
                    )
                    continue
                }

                if (!existingIds.add(data.messageId)) {
                    batch.ackJobs.add(
                        createAckJob(
                            ACKNOWLEDGE_MESSAGE_RECEIPTS,
                            BlazeAckMessage(data.messageId, MessageStatus.DELIVERED.name),
                        ),
                    )
                    batch.floodMessageIdsToDelete.add(floodMessage.messageId)
                    batch.processedMessageIds.add(data.messageId)
                    continue
                }

                if (data.category == MessageCategory.SIGNAL_KEY.name) {
                    flushNormalBatch(batch, pendingDatabase)
                    processSignalKeyBoundary(floodMessage, data, pendingDatabase)
                    continue
                }

                if (isBarrierMessage(data, batch)) {
                    flushNormalBatch(batch, pendingDatabase)
                    activeBatch = null
                    if (data.category.startsWith("WEBRTC_") || data.category.startsWith("KRAKEN_")) {
                        callMessageDecrypt.onRun(data)
                    } else {
                        processMessage(data)
                    }
                    signalProtocol.flushBatch()
                    pendingDatabase.deleteFloodMessage(floodMessage)
                    pendingMessageStatusLruCache.remove(data.messageId)
                    continue
                }

                activeBatch = batch
                processMessage(data)
                if (activeBatch === batch) {
                    batch.floodMessageIdsToDelete.add(floodMessage.messageId)
                    batch.processedMessageIds.add(data.messageId)
                } else {
                    // Flushed mid-item (e.g. SIGNAL resend message); flush its signal writes & delete flood row now.
                    signalProtocol.flushBatch()
                    pendingDatabase.deleteFloodMessage(floodMessage)
                    pendingMessageStatusLruCache.remove(data.messageId)
                }
            }
            flushNormalBatch(batch, pendingDatabase)
        } finally {
            activeBatch = null
            activePendingDatabase = null
            signalProtocol.endBatch()
        }
    }

    private fun isBarrierMessage(
        data: BlazeMessageData,
        batch: ReceiveBatchBuffer,
    ): Boolean {
        val cat = data.category
        if (cat.startsWith("WEBRTC_") || cat.startsWith("KRAKEN_")) return true
        if (cat == MessageCategory.MESSAGE_RECALL.name ||
            cat == MessageCategory.MESSAGE_PIN.name ||
            cat == MessageCategory.PLAIN_JSON.name ||
            cat == MessageCategory.SYSTEM_SESSION.name ||
            cat == MessageCategory.SYSTEM_CIRCLE.name ||
            cat == MessageCategory.SYSTEM_CONVERSATION.name ||
            cat == MessageCategory.SYSTEM_USER.name
        ) {
            return true
        }
        if (batch.containsBufferedMessage(data.quoteMessageId)) return true
        return false
    }

    private fun flushNormalBatch(
        batch: ReceiveBatchBuffer,
        pendingDatabase: PendingDatabase,
    ) {
        if (!batch.hasWork() && !signalProtocol.hasPendingBatchWrites()) return

        var insertedByConversation: Map<String, List<String>> = emptyMap()
        ReceiveBatchCommitCoordinator.commitNormalBatch(
            commitMixinDb = {
                if (batch.hasMixinWrites()) {
                    insertedByConversation = database.commitReceiveBatch(batch, accountId)
                }
            },
            commitSignalDb = {
                signalProtocol.flushBatch()
            },
            commitPendingDb = {
                if (batch.hasPendingWrites()) {
                    pendingDatabase.deleteFloodMessagesAndInsertJobs(
                        batch.floodMessageIdsToDelete,
                        batch.ackJobs,
                    )
                }
            },
            discardSignalDb = {
                signalProtocol.discardBatch()
            },
        )

        dispatchPostCommitEffects(batch, insertedByConversation)
        batch.clear()
    }

    private fun dispatchPostCommitEffects(
        batch: ReceiveBatchBuffer,
        insertedByConversation: Map<String, List<String>>,
    ) {
        val scopeVersion = currentScopeVersion()
        val cache = metadataCache()
        batch.pendingConversationStatuses.forEach { (conversationId, status) ->
            cache.putConversationStatus(scopeVersion, conversationId, status)
        }
        batch.pendingParticipantSessionKeys.forEach { (conversationId, userId, sessionId) ->
            cache.markParticipantSessionKnown(scopeVersion, conversationId, userId, sessionId)
        }
        for (id in batch.processedMessageIds) {
            pendingMessageStatusLruCache.remove(id)
        }
        insertedByConversation.forEach { (conversationId, ids) ->
            if (ids.isNotEmpty()) {
                MessageFlow.insert(conversationId, ids)
            }
        }
        val indexer = ftsIndexerOrNull()
        if (indexer != null) {
            if (batch.ftsEntries.isNotEmpty()) {
                indexer.enqueueBatch(batch.ftsEntries)
            }
            if (insertedByConversation.isNotEmpty()) {
                indexer.notifyMessagesCommitted()
            }
        }
        for (event in batch.rxBusEvents) {
            RxBus.publish(event)
        }
        for (action in batch.backgroundActions) {
            action()
        }
        for (notif in batch.notifications) {
            NotificationGenerator.generate(
                lifecycleScope,
                notif.message,
                notif.userMap,
                notif.force,
                notif.isSilent,
            )
        }
    }

    private fun processSignalKeyBoundary(
        floodMessage: FloodMessage,
        data: BlazeMessageData,
        pendingDatabase: PendingDatabase,
    ) {
        activeBatch = null
        val deviceId = data.sessionId.getDeviceId()
        val address = SignalProtocolAddress(data.userId, deviceId)
        val ackJob = createAckJob(ACKNOWLEDGE_MESSAGE_RECEIPTS, BlazeAckMessage(data.messageId, MessageStatus.READ.name))
        try {
            syncConversation(data)
            checkSession(data)
            val (keyType, cipherText, resendMessageId) = SignalProtocol.decodeMessageData(data.data)
            var publishSenderKeyChange = false
            try {
                signalProtocol.decrypt(
                    data.conversationId,
                    data.userId,
                    keyType,
                    cipherText,
                    data.category,
                    data.sessionId,
                ) {
                    if (data.userId != accountId) {
                        publishSenderKeyChange = true
                    }
                }

                // STRICT Crash-Safety Order for SIGNAL_KEY:
                // (1) SignalDatabase (SenderKey) -> (2) MixinDatabase (messages_history) -> (3) PendingDatabase (delete flood + READ ACK)
                ReceiveBatchCommitCoordinator.commitSignalKeyBoundary(
                    commitSignalDb = { signalProtocol.flushBatch() },
                    commitMixinDb = {
                        messageHistoryDao.insertIgnore(MessageHistory(data.messageId))
                    },
                    commitPendingDb = {
                        pendingDatabase.deleteFloodMessagesAndInsertJobs(
                            listOf(floodMessage.messageId),
                            listOf(ackJob),
                        )
                    },
                    discardSignalDb = {
                        signalProtocol.discardBatch()
                    },
                )

                pendingMessageStatusLruCache.remove(data.messageId)
                if (publishSenderKeyChange) {
                    RxBus.publish(SenderKeyChange(data.conversationId, data.userId, data.sessionId))
                }
                val status = ratchetCache().getStatus(ratchetSenderKeyDao, data.conversationId, address.toString(), currentScopeVersion())
                if (status == RatchetStatus.REQUESTING.name) {
                    requestResendMessage(data.conversationId, data.userId, data.sessionId)
                }
            } catch (e: Exception) {
                signalProtocol.discardBatch()
                Timber.e(e, "decrypt failed " + data.messageId)
                reportDecryptFailed(data, e, resendMessageId)
                if (resendMessageId == null) {
                    refreshSignalKeys(data.conversationId)
                    ratchetCache().delete(ratchetSenderKeyDao, data.conversationId, address.toString(), currentScopeVersion())
                }
                messageHistoryDao.insertIgnore(MessageHistory(data.messageId))
                pendingDatabase.deleteFloodMessagesAndInsertJobs(
                    listOf(floodMessage.messageId),
                    listOf(ackJob),
                )
                pendingMessageStatusLruCache.remove(data.messageId)
            }
        } catch (e: Exception) {
            signalProtocol.discardBatch()
            Timber.e("Process SIGNAL_KEY error: $e")
            messageHistoryDao.insertIgnore(MessageHistory(data.messageId))
            pendingDatabase.deleteFloodMessagesAndInsertJobs(
                listOf(floodMessage.messageId),
                listOf(ackJob),
            )
            pendingMessageStatusLruCache.remove(data.messageId)
        }
    }

    override fun isExistMessage(messageId: String): Boolean {
        return pendingMessagesDao.findMessageIdById(messageId) != null || super.isExistMessage(messageId)
    }

    private fun syncConversationInBatchOrDirect(data: BlazeMessageData) {
        val batch = activeBatch
        if (batch == null) {
            syncConversation(data)
            return
        }
        if (data.conversationId == SYSTEM_USER || data.conversationId == accountId) {
            return
        }
        val scopeVersion = currentScopeVersion()
        val cache = metadataCache()
        val cachedStatus =
            cache.getConversationStatus(scopeVersion, data.conversationId)
                ?: batch.pendingConversationStatuses[data.conversationId]
        if (cachedStatus != null) {
            if (cachedStatus == ConversationStatus.START.ordinal) {
                runOrDeferPostCommit {
                    jobManagerOrNull()?.let { cache.enqueueConversationRefreshIfNeeded(scopeVersion, data.conversationId, it) }
                }
            }
            return
        }
        val conversation = conversationDao.findConversationById(data.conversationId)
        val status = conversation?.status ?: ConversationStatus.START.ordinal
        if (conversation == null) {
            batch.placeholderConversations.putIfAbsent(data.conversationId, data.userId)
        }
        // Populate ReceiveMetadataCache only in dispatchPostCommitEffects after commitReceiveBatch succeeds
        batch.pendingConversationStatuses[data.conversationId] = status
        if (status == ConversationStatus.START.ordinal) {
            runOrDeferPostCommit {
                jobManagerOrNull()?.let { cache.enqueueConversationRefreshIfNeeded(scopeVersion, data.conversationId, it) }
            }
        }
    }

    private fun runOrDeferPostCommit(action: () -> Unit) {
        val batch = activeBatch
        if (batch != null) {
            batch.backgroundActions.add(action)
        } else {
            action()
        }
    }

    private fun processMessage(data: BlazeMessageData) {
        try {
            if (data.category.isIllegalMessageCategory()) {
                if (data.conversationId != SYSTEM_USER && data.conversationId != accountId) {
                    val message =
                        createMessage(
                            data.messageId,
                            data.conversationId,
                            data.userId,
                            data.category,
                            data.data,
                            data.createdAt,
                            MessageStatus.UNKNOWN.name,
                        )
                    syncConversationInBatchOrDirect(data)
                    insertMessage(message, data)
                }
                updateRemoteMessageStatus(data.messageId, MessageStatus.DELIVERED)
                return
            }

            if (data.category != MessageCategory.SYSTEM_CONVERSATION.name) {
                syncConversationInBatchOrDirect(data)
            }
            checkSession(data)
            if (data.category.startsWith("SYSTEM_")) {
                processSystemMessage(data)
            } else if (data.category.startsWith("PLAIN_")) {
                processPlainMessage(data)
            } else if (data.category.startsWith("SIGNAL_")) {
                processSignalMessage(data)
            } else if (data.category.startsWith("ENCRYPTED_")) {
                processEncryptedMessage(data)
            } else if (data.category == MessageCategory.APP_BUTTON_GROUP.name) {
                processAppButton(data)
            } else if (data.category == MessageCategory.APP_CARD.name) {
                processAppCard(data)
            } else if (data.category == MessageCategory.MESSAGE_PIN.name) {
                processPinMessage(data)
            } else if (data.category == MessageCategory.MESSAGE_RECALL.name) {
                processRecallMessage(data)
            }
        } catch (e: Exception) {
            Timber.e("Process error: $e")
            insertInvalidMessage(data)
            updateRemoteMessageStatus(data.messageId, MessageStatus.DELIVERED)
        }
    }

    private fun checkSession(data: BlazeMessageData) {
        if (data.conversationId == SYSTEM_USER || data.conversationId == accountId || data.userId == SYSTEM_USER) {
            return
        }
        val scopeVersion = currentScopeVersion()
        val cache = metadataCache()
        val batch = activeBatch
        if (cache.isParticipantSessionKnown(scopeVersion, data.conversationId, data.userId, data.sessionId) ||
            batch?.hasPendingParticipantSession(data.conversationId, data.userId, data.sessionId) == true
        ) {
            return
        }
        val p = participantSessionDao.getParticipantSession(data.conversationId, data.userId, data.sessionId)
        if (p == null) {
            val ps = ParticipantSession(data.conversationId, data.userId, data.sessionId)
            if (batch != null) {
                batch.participantSessions.add(ps)
            } else {
                participantSessionDao.insert(ps)
            }
        }
        if (batch != null) {
            batch.pendingParticipantSessionKeys.add(Triple(data.conversationId, data.userId, data.sessionId))
        } else {
            cache.markParticipantSessionKnown(scopeVersion, data.conversationId, data.userId, data.sessionId)
        }
    }

    private fun processAppButton(data: BlazeMessageData) {
        val message =
            createMessage(
                data.messageId,
                data.conversationId,
                data.userId,
                data.category,
                String(data.data.decodeBase64UrlOrStd()),
                data.createdAt,
                data.status,
            )
        val appButton = gson.fromJson(message.content, Array<ActionButtonData>::class.java)
        for (item in appButton) {
            ColorUtil.parseColor(item.color.trim())
        }
        insertMessage(message, data)
        updateRemoteMessageStatus(data.messageId, MessageStatus.DELIVERED)
        generateNotification(message, data)
    }

    private fun processAppCard(data: BlazeMessageData) {
        if (!data.representativeId.isNullOrBlank()) {
            data.userId = data.representativeId
        }
        ensureUserExists(data.userId, scope = lifecycleScope)
        val message =
            createMessage(
                data.messageId,
                data.conversationId,
                data.userId,
                data.category,
                String(data.data.decodeBase64UrlOrStd()),
                data.createdAt,
                data.status,
            )
        val appCardData = gson.fromJson(message.content, AppCardData::class.java)
        appCardData.description?.let { description ->
            val missingNumbers = mutableSetOf<String>()
            val batch = activeBatch
            parseMentionData(
                description,
                data.messageId,
                data.conversationId,
                userDao,
                messageMentionDao,
                data.userId,
                onMentionInsert = batch?.let { b -> { b.messageMentions.add(it) } },
            ) { identityNumbers ->
                missingNumbers.addAll(identityNumbers)
                emptyList()
            }
            if (missingNumbers.isNotEmpty()) {
                val messageId = data.messageId
                val conversationId = data.conversationId
                val senderId = data.userId
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        val resolved = resolveMentionUsers(missingNumbers, userApi, userDao, appDao)
                        if (resolved.isNotEmpty()) {
                            parseMentionData(
                                description,
                                messageId,
                                conversationId,
                                userDao,
                                messageMentionDao,
                                senderId,
                            )
                            MessageFlow.update(conversationId, messageId)
                        }
                    } catch (e: Exception) {
                        Timber.e(e, "Async resolve mention users failed for app card $messageId")
                    }
                }
            }
        }
        appCardData.appId?.let { id ->
            val scopeVersion = currentScopeVersion()
            if (metadataCache().shouldEnqueueAppRefresh(scopeVersion, id, appCardData.updatedAt)) {
                val conversationId = data.conversationId
                val messageId = data.messageId
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        val app = appDao.findAppById(id)
                        if (app?.updatedAt != appCardData.updatedAt) {
                            val fetched =
                                handleMixinResponse(
                                    invokeNetwork = {
                                        userApi.getUserByIdSuspend(id)
                                    },
                                    defaultErrorHandle = {},
                                    defaultExceptionHandle = {},
                                    successBlock = {
                                        it.data?.let { u ->
                                            userDao.insertUpdate(u, appDao)
                                            metadataCache().markUserKnown(scopeVersion, u.userId)
                                            u.app?.let { fetchedApp -> replaceApp(fetchedApp) }
                                            return@handleMixinResponse u.app
                                        }
                                    },
                                )
                            if (fetched == null) {
                                jobManager.addJobInBackground(RefreshUserJob(listOf(id)))
                            } else {
                                MessageFlow.update(conversationId, messageId)
                            }
                        }
                    } catch (e: Exception) {
                        Timber.e(e, "Async refresh app failed for $id")
                        jobManager.addJobInBackground(RefreshUserJob(listOf(id)))
                    }
                }
            }
        }
        insertMessage(message, data)
        enqueueFts(message)
        updateRemoteMessageStatus(data.messageId, MessageStatus.DELIVERED)
        generateNotification(message, data)
    }

    private fun processSystemMessage(data: BlazeMessageData) {
        if (data.category == MessageCategory.SYSTEM_CONVERSATION.name) {
            val json = data.data.decodeBase64UrlOrStd()
            val systemMessage = gson.fromJson(String(json), SystemConversationMessagePayload::class.java)
            if (systemMessage.action != SystemConversationAction.UPDATE.name) {
                syncConversation(data)
            }
            processSystemConversationMessage(data, systemMessage)
        } else if (data.category == MessageCategory.SYSTEM_USER.name) {
            val json = data.data.decodeBase64UrlOrStd()
            val systemMessage = gson.fromJson(String(json), SystemUserMessagePayload::class.java)
            processSystemUserMessage(systemMessage)
        } else if (data.category == MessageCategory.SYSTEM_CIRCLE.name) {
            val json = data.data.decodeBase64UrlOrStd()
            val systemMessage = gson.fromJson(String(json), SystemCircleMessagePayload::class.java)
            processSystemCircleMessage(data, systemMessage)
        } else if (data.category == MessageCategory.SYSTEM_ACCOUNT_SNAPSHOT.name) {
            val json = data.data.decodeBase64UrlOrStd()
            val systemSnapshot = gson.fromJson(String(json), Snapshot::class.java)
            processSystemSnapshotMessage(data, systemSnapshot)
        } else if (data.category == MessageCategory.SYSTEM_SAFE_SNAPSHOT.name) {
            val json = data.data.decodeBase64UrlOrStd()
            val systemSnapshot = gson.fromJson(String(json), SafeSnapshot::class.java)
            processSystemSafeSnapshotMessage(data, systemSnapshot)
        } else if (data.category == MessageCategory.SYSTEM_SAFE_INSCRIPTION.name) {
            val json = data.data.decodeBase64UrlOrStd()
            val systemSnapshot = gson.fromJson(String(json), SafeSnapshot::class.java)
            processSystemSafeInscriptionMessage(data, systemSnapshot)
        } else if (data.category == MessageCategory.SYSTEM_SESSION.name) {
            val json = data.data.decodeBase64UrlOrStd()
            val systemSession = gson.fromJson(String(json), SystemSessionMessagePayload::class.java)
            processSystemSessionMessage(systemSession)
        }

        updateRemoteMessageStatus(data.messageId, MessageStatus.READ)
    }

    private val notificationManager: NotificationManager by lazy {
        MixinApplication.appContext.getSystemService(Activity.NOTIFICATION_SERVICE) as NotificationManager
    }

    private fun processPinMessage(data: BlazeMessageData) {
        if (data.category == MessageCategory.MESSAGE_PIN.name) {
            val decoded = data.data.decodeBase64UrlOrStd()
            val transferPinData = gson.fromJson(String(decoded), PinMessagePayload::class.java)
            if (transferPinData.action == PinAction.PIN.name) {
                transferPinData.messageIds.forEachIndexed { index, messageId ->
                    val message = findMessage(messageId)
                    val mid =
                        if (index == 0) {
                            data.messageId
                        } else {
                            UUID.randomUUID().toString()
                        }
                    if (message != null) {
                        pinMessageDao.insert(PinMessage(messageId, message.conversationId, data.createdAt))
                        database.insertMessage(
                            createPinMessage(
                                mid,
                                data.conversationId,
                                data.userId,
                                messageId, // quote pinned message id
                                PinMessageMinimal(
                                    message.messageId,
                                    message.category,
                                    if (message.category.endsWith("_TEXT")) {
                                        message.content
                                    } else {
                                        null
                                    },
                                ),
                                data.createdAt,
                                MessageStatus.READ.name,
                            ),
                        )
                        MessageFlow.insert(message.conversationId, mid)
                        // Notify pin message
                        MessageFlow.update(message.conversationId, message.messageId)
                        if (message.category.endsWith("_TEXT")) {
                            messageMentionDao.findMessageMentionById(message.messageId)?.let { mention ->
                                messageMentionDao.insert(
                                    MessageMention(
                                        mid,
                                        message.conversationId,
                                        mention.mentions,
                                        true,
                                    ),
                                )
                            }
                        }
                    } else {
                        val m =
                            createPinMessage(
                                mid,
                                data.conversationId,
                                data.userId,
                                messageId, // quote pinned message id
                                null,
                                nowInUtc(),
                                MessageStatus.READ.name,
                            )
                        // Locally generated messages are inserted directly
                        database.insertMessage(m)
                        MessageFlow.insert(data.conversationId, mid)
                    }
                    if (index == transferPinData.messageIds.size - 1) {
                        RxBus.publish(PinMessageEvent(data.conversationId, messageId))
                    }
                }
            } else if (transferPinData.action == PinAction.UNPIN.name) {
                pinMessageDao.deleteByIds(transferPinData.messageIds)
                MessageFlow.update(data.conversationId, transferPinData.messageIds)
            }
            updateRemoteMessageStatus(data.messageId, MessageStatus.READ)
            messageHistoryDao.insert(MessageHistory(data.messageId))
        }
    }

    private fun processRecallMessage(data: BlazeMessageData) {
        if (data.category == MessageCategory.MESSAGE_RECALL.name) {
            val decoded = data.data.decodeBase64UrlOrStd()
            val transferRecallData = gson.fromJson(String(decoded), RecallMessagePayload::class.java)
            // If the message is still in the cache but is called, insert the message table in advance
            pendingMessagesDao.findMessageById(transferRecallData.messageId)?.let {
                messageDao.insert(it)
            }
            messageDao.findMessageById(transferRecallData.messageId)?.let { msg ->
                ensureUserExists(data.userId, data.conversationId, lifecycleScope)
                RxBus.publish(RecallEvent(msg.messageId))
                messageDao.recallFailedMessage(msg.messageId)
                messageDao.recallMessage(msg.messageId, data.userId)
                val recallId = msg.messageId
                val indexer = ftsIndexerOrNull()
                if (indexer != null) {
                    indexer.deleteByMessageId(recallId)
                } else {
                    lifecycleScope.launch(FTS_THREAD) {
                        ftsDatabase.deleteByMessageIdDirect(recallId)
                    }
                }
                messageDao.recallPinMessage(msg.messageId, msg.conversationId)
                pinMessageDao.deleteByMessageId(msg.messageId)
                messageMentionDao.deleteMessage(msg.messageId)
                if (msg.mediaUrl != null && mediaDownloaded(msg.mediaStatus)) {
                    msg.mediaUrl.getFilePath()?.let {
                        File(it).let { file ->
                            if (file.exists() && file.isFile) {
                                file.delete()
                            }
                        }
                    }
                }
                messageDao.findQuoteMessageItemById(data.conversationId, msg.messageId)?.let { quoteMsg ->
                    quoteMsg.thumbImage =
                        if ((quoteMsg.thumbImage?.length ?: 0) > Constants.MAX_THUMB_IMAGE_LENGTH) {
                            Constants.DEFAULT_THUMB_IMAGE
                        } else {
                            quoteMsg.thumbImage
                        }
                    messageDao.updateQuoteContentByQuoteId(data.conversationId, msg.messageId, gson.toJson(quoteMsg))
                }

                jobManager.cancelJobByMixinJobId(msg.messageId)
                if (messageDao.findLastMessageId(msg.conversationId) == msg.messageId) {
                    notificationManager.cancelConversationNotifications(msg.conversationId)
                }
                MessageFlow.update(msg.conversationId, msg.messageId)
                conversationDao.updateLastMessageId(
                    msg.messageId,
                    msg.createdAt,
                    msg.conversationId,
                )
            }
            updateRemoteMessageStatus(data.messageId, MessageStatus.READ)
            messageHistoryDao.insert(MessageHistory(data.messageId))
        }
    }

    private fun processPlainMessage(data: BlazeMessageData) {
        if (data.category == MessageCategory.PLAIN_JSON.name) {
            val json = data.data.decodeBase64UrlOrStd()
            val plainData = gson.fromJson(String(json), PlainJsonMessagePayload::class.java)
            if (plainData.action == PlainDataAction.RESEND_KEY.name) {
                if (signalProtocol.containsUserSession(data.userId)) {
                    jobManager.addJobInBackground(SendProcessSignalKeyJob(data, ProcessSignalKeyAction.RESEND_KEY))
                }
            } else if (plainData.action == PlainDataAction.RESEND_MESSAGES.name) {
                processResendMessage(data, plainData)
            } else if (plainData.action == PlainDataAction.NO_KEY.name) {
                ratchetCache().delete(ratchetSenderKeyDao, data.conversationId, SignalProtocolAddress(data.userId, data.sessionId.getDeviceId()).toString(), currentScopeVersion())
            } else if (plainData.action == PlainDataAction.DEVICE_TRANSFER.name) {
                val content = plainData.content ?: return
                val command = gson.fromJson(content, TransferCommand::class.java)
                if (command.action == TransferCommandAction.CANCEL.value) {
                    RxBus.publish(command)
                } else {
                    MixinApplication.get().currentActivity?.let { activity ->
                        TransferActivity.show(activity, command)
                    }
                }
            } else if (plainData.action == PlainDataAction.ACKNOWLEDGE_MESSAGE_RECEIPTS.name) {
                plainData.ackMessages?.let { ackMessages ->
                    val updateExpiredMessageList = arrayListOf<Pair<String, Long?>>()
                    for (m in ackMessages) {
                        if (m.status != MessageStatus.READ.name && m.status != MessageMentionStatus.MENTION_READ.name) {
                            continue
                        }
                        if (m.status == MessageStatus.READ.name) {
                            updateExpiredMessageList.add(Pair(m.messageId, m.expireAt))
                        } else if (m.status == MessageMentionStatus.MENTION_READ.name) {
                            messageMentionDao.markMentionRead(m.messageId)
                        }
                    }

                    if (updateExpiredMessageList.isNotEmpty()) {
                        val updateMessageIds = updateExpiredMessageList.map { it.first }
                        lifecycleScope.launch(PENDING_DB_THREAD) {
                            remoteMessageStatusDao.deleteByMessageIds(updateMessageIds)
                            pendingMessagesDao.markReadIds(updateMessageIds)
                            // Data that does not enter the message table will not enter the remote status table, do not consider
                            val updateConversationList = messageDao.findConversationsByMessages(updateMessageIds)
                            updateConversationList.forEach { cId ->
                                remoteMessageStatusDao.updateConversationUnseen(cId)
                                MessageFlow.update(cId, updateMessageIds)
                                notificationManager.cancelConversationNotifications(cId)
                            }
                        }

                        // expired message
                        updateExpiredMessageList.groupBy { expiredMessage ->
                            val expireAt = expiredMessage.second
                            expireAt != null && expireAt > 0
                        }.let { map ->
                            map[true]?.forEach {
                                val messageId = it.first
                                val expireAt = it.second!!
                                expiredMessageDao.updateExpiredMessage(messageId, expireAt)
                                RxBus.publish(ExpiredEvent(messageId, null, expireAt))
                            }
                            map[false]?.map { it.first }?.let {
                                expiredMessageDao.getExpiredMessageByIds(it)
                            }?.forEach { localExpiredMessage -> // The old version mark read
                                expiredMessageDao.markRead(localExpiredMessage.messageId, currentTimeSeconds())
                                RxBus.publish(ExpiredEvent(localExpiredMessage.messageId, null, currentTimeSeconds() + localExpiredMessage.expireIn))
                            }
                        }
                    }
                }
            }

            updateRemoteMessageStatus(data.messageId, MessageStatus.READ)
            messageHistoryDao.insert(MessageHistory(data.messageId))
        } else if (data.category == MessageCategory.PLAIN_TEXT.name ||
            data.category == MessageCategory.PLAIN_IMAGE.name ||
            data.category == MessageCategory.PLAIN_VIDEO.name ||
            data.category == MessageCategory.PLAIN_DATA.name ||
            data.category == MessageCategory.PLAIN_AUDIO.name ||
            data.category == MessageCategory.PLAIN_STICKER.name ||
            data.category == MessageCategory.PLAIN_CONTACT.name ||
            data.category == MessageCategory.PLAIN_LIVE.name ||
            data.category == MessageCategory.PLAIN_POST.name ||
            data.category == MessageCategory.PLAIN_LOCATION.name ||
            data.category == MessageCategory.PLAIN_TRANSCRIPT.name
        ) {
            if (!data.representativeId.isNullOrBlank()) {
                data.userId = data.representativeId
            }
            try {
                processDecryptSuccess(data, data.data)
            } catch (e: Exception) {
                insertInvalidMessage(data)
            }
            updateRemoteMessageStatus(data.messageId)
        }
    }

    private fun processResendMessage(
        data: BlazeMessageData,
        plainData: PlainJsonMessagePayload,
    ) {
        val messages = plainData.messages ?: return
        val p = participantDao.findParticipantById(data.conversationId, data.userId) ?: return
        for (id in messages) {
            val resendMessage = resendMessageDao.findResendMessage(data.userId, data.sessionId, id)
            if (resendMessage != null) {
                continue
            }
            val accountId = accountId ?: return
            // The messages that need to be resent are local data and do not exist in the cache database
            val needResendMessage = messageDao.findMessageById(id, accountId)
            if (needResendMessage == null || needResendMessage.category == MessageCategory.MESSAGE_RECALL.name) {
                resendMessageDao.insert(ResendSessionMessage(id, data.userId, data.sessionId, 0, nowInUtc()))
                continue
            }
            if (!needResendMessage.isSignal()) {
                continue
            }
            val pCreatedAt = ZonedDateTime.parse(p.createdAt)
            val mCreatedAt = ZonedDateTime.parse(needResendMessage.createdAt)
            if (pCreatedAt.isAfter(mCreatedAt)) {
                continue
            }
            jobManager.addJobInBackground(createResendJob(needResendMessage, data))
            resendMessageDao.insert(ResendSessionMessage(id, data.userId, data.sessionId, 1, nowInUtc()))
        }
    }

    internal fun createResendJob(
        message: Message,
        data: BlazeMessageData,
    ): SendMessageJob {
        val originalId = message.messageId
        if (message.isTranscript()) {
            val transcripts = collectTranscripts(originalId, transcriptMessageDao::getTranscript)
            if (transcripts.isNotEmpty()) {
                transcripts.filter { it.isAttachment() }.forEach {
                    it.mediaUrl = null
                    it.mediaStatus = null
                }
                message.content = gson.toJson(transcripts)
            }
        }
        message.messageId = UUID.randomUUID().toString()
        return SendMessageJob(
            message,
            ResendData(data.userId, originalId, data.sessionId),
            true,
            messagePriority = PRIORITY_SEND_ATTACHMENT_MESSAGE,
        )
    }

    private fun collectTranscripts(
        rootId: String,
        load: (String) -> List<TranscriptMessage>,
    ): List<TranscriptMessage> {
        val transcripts = mutableListOf<TranscriptMessage>()
        val visited = mutableSetOf<String>()
        val pending = ArrayDeque<String>()
        pending.add(rootId)
        while (pending.isNotEmpty()) {
            val id = pending.removeFirst()
            if (!visited.add(id)) continue
            for (entry in load(id)) {
                transcripts.add(entry)
                if (entry.isTranscript()) pending.add(entry.messageId)
            }
        }
        return transcripts
    }

    private fun generateQuoteMessageItem(
        data: BlazeMessageData,
        generator: (QuoteMessageItem?) -> Message,
    ): Message {
        val quoteMessageId = data.quoteMessageId
        if (quoteMessageId.isNullOrBlank()) {
            return generator(null)
        }
        return generator(findQuoteMessageItemById(data.conversationId, quoteMessageId))
    }

    private fun findQuoteMessageItemById(
        conversationId: String,
        quoteMessageId: String,
    ): QuoteMessageItem? {
        // If the message is still in the cache but is quoted, insert the message table in advance
        pendingMessagesDao.findMessageById(quoteMessageId)?.let {
            messageDao.insert(it)
        }
        val quoteMsg = messageDao.findQuoteMessageItemById(conversationId, quoteMessageId) ?: return null
        quoteMsg.thumbImage =
            if ((quoteMsg.thumbImage?.length ?: 0) > Constants.MAX_THUMB_IMAGE_LENGTH) {
                Constants.DEFAULT_THUMB_IMAGE
            } else {
                quoteMsg.thumbImage
            }
        return quoteMsg
    }

    private fun processDecryptSuccess(
        data: BlazeMessageData,
        plainText: String,
    ) {
        ensureUserExists(data.userId, scope = lifecycleScope)
        when {
            data.category.endsWith("_TEXT") -> {
                val plain = tryDecodePlain(data.category == MessageCategory.PLAIN_TEXT.name, plainText)
                var quoteMe = false
                val message =
                    generateQuoteMessageItem(data) { quoteMessageItem ->
                        if (quoteMessageItem == null) {
                            createMessage(
                                data.messageId,
                                data.conversationId,
                                data.userId,
                                data.category,
                                plain,
                                data.createdAt,
                                data.status,
                                quoteMessageId = data.quoteMessageId,
                            ).apply {
                                this.content?.findLastUrl()?.let {
                                    this.hyperlink = it
                                    val batch = activeBatch
                                    if (batch != null) {
                                        batch.hyperlinks.add(Hyperlink(it, "", "", "", null))
                                    } else {
                                        parseHyperlink(it, hyperlinkDao)
                                    }
                                }
                            }
                        } else {
                            if (quoteMessageItem.userId == accountId && data.userId != accountId) {
                                quoteMe = true
                                val mention = MessageMention(data.messageId, data.conversationId, "", false)
                                val batch = activeBatch
                                if (batch != null) {
                                    batch.messageMentions.add(mention)
                                } else {
                                    messageMentionDao.insert(mention)
                                }
                            }
                            createReplyTextMessage(
                                data.messageId,
                                data.conversationId,
                                data.userId,
                                data.category,
                                plain,
                                data.createdAt,
                                data.status,
                                quoteMessageItem.messageId,
                                quoteMessageItem.toJson(),
                            )
                        }
                    }
                val batch = activeBatch
                val (mentions, mentionMe) =
                    parseMentionData(
                        plain,
                        data.messageId,
                        data.conversationId,
                        userDao,
                        messageMentionDao,
                        data.userId,
                        onMentionInsert = batch?.let { b -> { b.messageMentions.add(it) } },
                    )
                insertMessage(message, data)
                enqueueFts(message)
                val userMap = mentions?.associate { it.identityNumber to it.fullName }
                generateNotification(message, data, userMap, quoteMe || mentionMe)
            }
            data.category.endsWith("_POST") -> {
                val plain = tryDecodePlain(data.category == MessageCategory.PLAIN_POST.name, plainText)
                val message =
                    createPostMessage(
                        data.messageId,
                        data.conversationId,
                        data.userId,
                        data.category,
                        plain,
                        plain.postOptimize(),
                        data.createdAt,
                        data.status,
                    )
                insertMessage(message, data)
                enqueueFts(message)
                generateNotification(message, data)
            }
            data.category.endsWith("_LOCATION") -> {
                val plain = tryDecodePlain(data.category == MessageCategory.PLAIN_LOCATION.name, plainText)
                if (checkLocationData(plain)) {
                    val message = createLocationMessage(data.messageId, data.conversationId, data.userId, data.category, plain, data.status, data.createdAt)
                    insertMessage(message, data)
                    generateNotification(message, data)
                }
            }
            data.category.endsWith("_IMAGE") -> {
                val mediaData =
                    gson.fromJson(
                        encryptedAttachmentContentDecode(data, plainText),
                        AttachmentMessagePayload::class.java,
                    )
                if (mediaData.invalidData()) {
                    insertInvalidMessage(data)
                    return
                }

                val message =
                    generateQuoteMessageItem(data) { quoteMessageItem ->
                        createMediaMessage(
                            data.messageId,
                            data.conversationId,
                            data.userId,
                            data.category,
                            gson.toJson(AttachmentExtra(attachmentId = mediaData.attachmentId, messageId = data.messageId, shareable = mediaData.shareable)),
                            null,
                            mediaData.mimeType,
                            mediaData.size,
                            mediaData.width,
                            mediaData.height,
                            mediaData.thumbnail,
                            mediaData.key,
                            mediaData.digest,
                            data.createdAt,
                            MediaStatus.CANCELED,
                            data.status,
                            quoteMessageItem?.messageId,
                            quoteMessageItem.toJson(),
                            mediaData.caption
                        )
                    }
                insertMessage(message, data)
                runOrDeferPostCommit {
                    lifecycleScope.launch {
                        MixinApplication.appContext.autoDownload(autoDownloadPhoto) {
                            jobManager.addJobInBackground(AttachmentDownloadJob(message))
                        }
                    }
                }

                generateNotification(message, data)
            }
            data.category.endsWith("_VIDEO") -> {
                val mediaData =
                    gson.fromJson(
                        encryptedAttachmentContentDecode(data, plainText),
                        AttachmentMessagePayload::class.java,
                    )
                if (mediaData.invalidData()) {
                    insertInvalidMessage(data)
                    return
                }

                val message =
                    generateQuoteMessageItem(data) { quoteMessageItem ->
                        createVideoMessage(
                            data.messageId,
                            data.conversationId,
                            data.userId,
                            data.category,
                            gson.toJson(AttachmentExtra(attachmentId = mediaData.attachmentId, messageId = data.messageId, shareable = mediaData.shareable)),
                            mediaData.name,
                            null,
                            mediaData.duration,
                            mediaData.width,
                            mediaData.height,
                            mediaData.thumbnail,
                            mediaData.mimeType,
                            mediaData.size,
                            data.createdAt,
                            mediaData.key,
                            mediaData.digest,
                            MediaStatus.CANCELED,
                            data.status,
                            quoteMessageItem?.messageId,
                            quoteMessageItem.toJson(),
                        )
                    }
                insertMessage(message, data)
                runOrDeferPostCommit {
                    lifecycleScope.launch {
                        MixinApplication.appContext.autoDownload(autoDownloadVideo) {
                            jobManager.addJobInBackground(AttachmentDownloadJob(message))
                        }
                    }
                }
                generateNotification(message, data)
            }
            data.category.endsWith("_DATA") -> {
                val mediaData =
                    gson.fromJson(
                        encryptedAttachmentContentDecode(data, plainText),
                        AttachmentMessagePayload::class.java,
                    )
                val message =
                    generateQuoteMessageItem(data) { quoteMessageItem ->
                        createAttachmentMessage(
                            data.messageId,
                            data.conversationId,
                            data.userId,
                            data.category,
                            gson.toJson(AttachmentExtra(attachmentId = mediaData.attachmentId, messageId = data.messageId, shareable = mediaData.shareable)),
                            mediaData.name,
                            null,
                            mediaData.mimeType,
                            mediaData.size,
                            data.createdAt,
                            mediaData.key,
                            mediaData.digest,
                            MediaStatus.CANCELED,
                            data.status,
                            quoteMessageItem?.messageId,
                            quoteMessageItem.toJson(),
                        )
                    }
                insertMessage(message, data)
                enqueueFts(message)
                runOrDeferPostCommit {
                    lifecycleScope.launch {
                        MixinApplication.appContext.autoDownload(autoDownloadDocument) {
                            jobManager.addJobInBackground(AttachmentDownloadJob(message))
                        }
                    }
                }
                generateNotification(message, data)
            }
            data.category.endsWith("_AUDIO") -> {
                val mediaData =
                    gson.fromJson(
                        encryptedAttachmentContentDecode(data, plainText),
                        AttachmentMessagePayload::class.java,
                    )
                val message =
                    generateQuoteMessageItem(data) { quoteMessageItem ->
                        createAudioMessage(
                            data.messageId,
                            data.conversationId,
                            data.userId,
                            gson.toJson(AttachmentExtra(attachmentId = mediaData.attachmentId, messageId = data.messageId, shareable = mediaData.shareable)),
                            data.category,
                            mediaData.size,
                            null,
                            mediaData.duration.toString(),
                            data.createdAt,
                            mediaData.waveform,
                            mediaData.key,
                            mediaData.digest,
                            MediaStatus.PENDING,
                            data.status,
                            quoteMessageItem?.messageId,
                            quoteMessageItem.toJson(),
                        )
                    }
                insertMessage(message, data)
                runOrDeferPostCommit {
                    jobManager.addJobInBackground(AttachmentDownloadJob(message))
                }
                generateNotification(message, data)
            }
            data.category.endsWith("_STICKER") -> {
                val decoded =
                    if (data.category.startsWith("ENCRYPTED_")) {
                        plainText
                    } else {
                        String(plainText.decodeBase64UrlOrStd())
                    }
                val mediaData = gson.fromJson(decoded, StickerMessagePayload::class.java)
                val sticker = stickerDao.getStickerByUnique(mediaData.stickerId)
                if (sticker == null || sticker.albumId.isNullOrBlank()) {
                    jobManager.addJobInBackground(RefreshStickerJob(mediaData.stickerId))
                }
                val message =
                    createStickerMessage(
                        data.messageId,
                        data.conversationId,
                        data.userId,
                        data.category,
                        null,
                        mediaData.stickerId,
                        data.status,
                        data.createdAt,
                    )
                insertMessage(message, data)
                generateNotification(message, data)
            }
            data.category.endsWith("_CONTACT") -> {
                val decoded =
                    if (data.category.startsWith("ENCRYPTED_")) {
                        plainText
                    } else {
                        String(plainText.decodeBase64UrlOrStd())
                    }
                val contactData = gson.fromJson(decoded, ContactMessagePayload::class.java)
                val user = syncUser(contactData.userId, scope = lifecycleScope)
                val message =
                    generateQuoteMessageItem(data) { quoteMessageItem ->
                        createContactMessage(
                            data.messageId,
                            data.conversationId,
                            data.userId,
                            data.category,
                            plainText,
                            contactData.userId,
                            data.status,
                            data.createdAt,
                            user?.fullName,
                            quoteMessageItem?.messageId,
                            quoteMessageItem.toJson(),
                        )
                    }
                insertMessage(message, data)
                val fullName = user?.fullName
                if (!fullName.isNullOrBlank()) {
                    enqueueFts(message)
                }
                generateNotification(message, data)
            }
            data.category.endsWith("_LIVE") -> {
                val plain =
                    if (data.category.startsWith("ENCRYPTED")) {
                        plainText
                    } else {
                        String(plainText.decodeBase64UrlOrStd())
                    }
                val liveData = gson.fromJson(plain, LiveMessagePayload::class.java)
                if (liveData.width <= 0 || liveData.height <= 0) {
                    insertInvalidMessage(data)
                    return
                }
                val message =
                    createLiveMessage(
                        data.messageId,
                        data.conversationId,
                        data.userId,
                        data.category,
                        plain,
                        liveData.width,
                        liveData.height,
                        liveData.url,
                        liveData.thumbUrl,
                        data.status,
                        data.createdAt,
                    )
                insertMessage(message, data)
                generateNotification(message, data)
            }
            data.category.endsWith("_TRANSCRIPT") -> {
                val plain =
                    if (data.category == MessageCategory.PLAIN_TRANSCRIPT.name) {
                        String(
                            plainText.decodeBase64UrlOrStd(),
                        )
                    } else {
                        plainText
                    }
                val message = processTranscriptMessage(data, plain) ?: return
                insertMessage(message, data)
                generateNotification(message, data)
            }
        }
    }

    private fun processTranscriptMessage(
        data: BlazeMessageData,
        plain: String,
        resendMessageId: String? = null,
    ): Message? {
        val targetMessageId = resendMessageId ?: data.messageId
        val entries = gson.fromJson(plain, Array<TranscriptMessage>::class.java)
        val transcripts =
            if (resendMessageId == null) {
                entries.filter { it.transcriptId == targetMessageId }
            } else {
                val byParent = entries.groupBy { it.transcriptId }
                collectTranscripts(targetMessageId) { byParent[it].orEmpty() }
            }
        if (transcripts.isEmpty()) {
            if (resendMessageId != null) return null
            data.expireIn?.let { expireIn ->
                if (expireIn > 0) {
                    expiredMessageDao.insert(ExpiredMessage(targetMessageId, expireIn, null))
                }
            }
            database.insertMessage(
                createTranscriptMessage(
                    targetMessageId,
                    data.conversationId,
                    data.userId,
                    data.category,
                    null,
                    0,
                    data.createdAt,
                    MessageStatus.UNKNOWN.name,
                ),
            )
            MessageFlow.insert(data.conversationId, targetMessageId)
            return null
        }
        val stringBuilder = StringBuilder()
        transcripts.filter { it.isText() || it.isPost() || it.isData() || it.isContact() }
            .forEach { transcript ->
                if (transcript.isData()) {
                    transcript.mediaName
                } else {
                    if (transcript.isContact()) {
                        transcript.sharedUserId?.let { userId -> userDao.findUser(userId) }?.fullName
                    } else {
                        transcript.content
                    }?.joinWhiteSpace()?.let {
                        stringBuilder.append(it)
                    }
                }
            }
        if (resendMessageId != null) {
            ftsDatabase.insertFts4(stringBuilder.toString(), data.conversationId, targetMessageId, data.category, data.userId, data.createdAt)
        } else {
            enqueueTranscriptFts(stringBuilder.toString(), data.conversationId, targetMessageId, data.category, data.userId, data.createdAt)
        }

        transcripts.filter { t -> t.isSticker() || t.isContact() }.forEach { transcript ->
            transcript.stickerId?.let { stickerId ->
                val sticker = stickerDao.getStickerByUnique(stickerId)
                if (sticker == null) {
                    jobManager.addJobInBackground(RefreshStickerJob(stickerId))
                }
            }
            transcript.sharedUserId?.let { userId ->
                ensureUserExists(userId, scope = lifecycleScope)
            }
        }
        var mediaSize = 0L
        transcripts.filter { t -> t.isAttachment() }.forEach { transcript ->
            transcript.mediaStatus = MediaStatus.CANCELED.name
            transcript.mediaUrl = null
            transcript.mediaSize?.let {
                mediaSize += it
            }
            runOrDeferPostCommit {
                lifecycleScope.launch {
                    when {
                        transcript.isImage() -> {
                            MixinApplication.appContext.autoDownload(autoDownloadPhoto) {
                                jobManager.addJobInBackground(
                                    TranscriptAttachmentDownloadJob(
                                        data.conversationId,
                                        transcript,
                                    ),
                                )
                            }
                        }
                        transcript.isVideo() -> {
                            MixinApplication.appContext.autoDownload(autoDownloadVideo) {
                                jobManager.addJobInBackground(
                                    TranscriptAttachmentDownloadJob(
                                        data.conversationId,
                                        transcript,
                                    ),
                                )
                            }
                        }
                        transcript.isData() -> {
                            MixinApplication.appContext.autoDownload(autoDownloadDocument) {
                                jobManager.addJobInBackground(
                                    TranscriptAttachmentDownloadJob(
                                        data.conversationId,
                                        transcript,
                                    ),
                                )
                            }
                        }
                        transcript.isAudio() -> {
                            jobManager.addJobInBackground(
                                TranscriptAttachmentDownloadJob(
                                    data.conversationId,
                                    transcript,
                                ),
                            )
                        }
                    }
                }
            }
        }
        val message =
            createTranscriptMessage(
                targetMessageId,
                data.conversationId,
                data.userId,
                data.category,
                gson.toJson(
                    transcripts.sortedBy { t -> t.createdAt }
                        .filter { t -> t.transcriptId == targetMessageId }.map {
                            TranscriptMinimal(it.userFullName ?: "", it.type, it.content)
                        },
                ),
                mediaSize,
                data.createdAt,
                data.status,
            )
        val batch = activeBatch
        if (batch != null && resendMessageId == null) {
            batch.transcriptMessages.addAll(transcripts)
        } else {
            transcriptMessageDao.insertList(
                transcripts.filter { t ->
                    transcriptMessageDao.getTranscriptByIdSync(t.transcriptId, t.messageId) == null
                },
            )
        }
        if (!transcripts.any { t -> t.isAttachment() }) {
            message.mediaStatus = MediaStatus.DONE.name
        }
        transcripts.mapNotNull { it.userId }.distinct().forEach { userId ->
            ensureUserExists(userId, scope = lifecycleScope)
        }
        return message
    }

    private fun processSystemSessionMessage(systemSession: SystemSessionMessagePayload) {
        if (systemSession.action == SystemSessionMessageAction.PROVISION.name) {
            Session.storeExtensionSessionId(systemSession.sessionId)
            signalProtocol.deleteSession(systemSession.userId)
            val conversations = conversationDao.getConversationsByUserId(systemSession.userId)
            val ps =
                conversations.filter {
                    it.appId == null || it.capabilities?.contains(AppCap.ENCRYPTED.name) == true
                }.map {
                    ParticipantSession(it.conversationId, systemSession.userId, systemSession.sessionId, publicKey = systemSession.publicKey)
                }
            if (ps.isNotEmpty()) {
                participantSessionDao.insertList(ps)
            }
            RxBus.publish(SessionEvent(SystemSessionMessageAction.PROVISION))
        } else if (systemSession.action == SystemSessionMessageAction.DESTROY.name) {
            if (Session.getExtensionSessionId() != systemSession.sessionId) {
                return
            }
            Session.deleteExtensionSessionId()
            signalProtocol.deleteSession(systemSession.userId)
            participantSessionDao.deleteByUserIdAndSessionId(systemSession.userId, systemSession.sessionId)
            metadataCache().evictParticipantSessions(currentScopeVersion(), systemSession.userId, systemSession.sessionId)
            RxBus.publish(SessionEvent(SystemSessionMessageAction.DESTROY))
        }
    }

    private fun processSystemSnapshotMessage(
        data: BlazeMessageData,
        snapshot: Snapshot,
    ) {
        val message =
            createMessage(
                data.messageId,
                data.conversationId,
                data.userId,
                data.category,
                data.expireIn?.toString() ?: "",
                data.createdAt,
                data.status,
                snapshot.type,
                null,
                snapshot.snapshotId,
            )
        val batch = activeBatch
        if (batch != null) {
            snapshot.transactionHash?.let {
                batch.pendingSnapshotHashesToDelete.add(it)
            }
            batch.snapshots.add(snapshot)
        } else {
            snapshot.transactionHash?.let {
                snapshotDao.deletePendingSnapshotByHash(it)
            }
            snapshotDao.insert(snapshot)
        }
        insertMessage(message, data)
        jobManager.addJobInBackground(RefreshAssetsJob(snapshot.assetId))

        if (snapshot.type == SnapshotType.transfer.name && snapshot.amount.toFloat() > 0) {
            generateNotification(message, data)
        }
    }

    private fun processSystemSafeSnapshotMessage(
        data: BlazeMessageData,
        snapshot: SafeSnapshot,
    ) {
        val message =
            createMessage(
                data.messageId,
                data.conversationId,
                data.userId,
                data.category,
                data.expireIn?.toString() ?: "",
                data.createdAt,
                data.status,
                snapshot.type,
                null,
                snapshot.snapshotId,
            )
        val batch = activeBatch
        if (!snapshot.depositHash.isNullOrEmpty()) {
            val normalized = snapshot.copy(type = SafeSnapshotType.snapshot.name, deposit = SafeDeposit(snapshot.depositHash, ""))
            if (batch != null) {
                batch.pendingSafeSnapshotHashesToDelete.add(snapshot.depositHash)
                batch.safeSnapshots.add(normalized)
            } else {
                safeSnapshotDao.deletePendingSnapshotByHash(snapshot.depositHash)
                safeSnapshotDao.insert(normalized)
            }
        } else {
            val normalized = snapshot.copy(type = SafeSnapshotType.snapshot.name)
            if (batch != null) {
                batch.safeSnapshots.add(normalized)
            } else {
                safeSnapshotDao.insert(normalized)
            }
        }

        insertMessage(message, data)
        runOrDeferPostCommit {
            jobManager.addJobInBackground(RefreshTokensJob(snapshot.assetId, data.conversationId, data.messageId))
            jobManager.addJobInBackground(SyncOutputJob())
        }

        if (snapshot.amount.toFloat() > 0) {
            generateNotification(message, data)
        }
    }

    private fun processSystemSafeInscriptionMessage(
        data: BlazeMessageData,
        snapshot: SafeSnapshot,
    ) {
        val message =
            createMessage(
                data.messageId,
                data.conversationId,
                data.userId,
                data.category,
                snapshot.inscriptionHash ?: "",
                data.createdAt,
                data.status,
                snapshotId = snapshot.snapshotId,
            )

        insertMessage(message, data)
        val batch = activeBatch
        if (batch != null) {
            batch.safeSnapshots.add(snapshot)
        } else {
            safeSnapshotDao.insert(snapshot)
        }
        runOrDeferPostCommit {
            jobManager.addJobInBackground(SyncInscriptionMessageJob(data.conversationId, data.messageId, snapshot.inscriptionHash, snapshot.snapshotId))
            jobManager.addJobInBackground(SyncOutputJob())
        }
        if (snapshot.amount.toFloat() > 0) {
            generateNotification(message, data)
        }
    }

    private fun processSystemConversationMessage(
        data: BlazeMessageData,
        systemMessage: SystemConversationMessagePayload,
    ) {
        var userId = data.userId
        if (systemMessage.userId != null) {
            userId = systemMessage.userId
        }
        if (userId == SYSTEM_USER && userDao.findUser(userId) == null) {
            userDao.insert(createSystemUser())
        }
        val content =
            if (systemMessage.action == SystemConversationAction.EXPIRE.name) {
                systemMessage.expireIn?.toString() ?: "0"
            } else {
                ""
            }
        val message =
            createMessage(
                data.messageId,
                data.conversationId,
                userId,
                data.category,
                content,
                data.createdAt,
                data.status,
                systemMessage.action,
                systemMessage.participantId,
            )

        val accountId = accountId ?: return
        if (systemMessage.action == SystemConversationAction.ADD.name || systemMessage.action == SystemConversationAction.JOIN.name) {
            participantDao.insert(Participant(data.conversationId, systemMessage.participantId!!, "", data.updatedAt))
            if (systemMessage.participantId == accountId) {
                jobManager.addJobInBackground(RefreshConversationJob(data.conversationId))
            } else {
                if (signalProtocol.isExistSenderKey(data.conversationId, accountId)) {
                    jobManager.addJobInBackground(SendProcessSignalKeyJob(data, ProcessSignalKeyAction.ADD_PARTICIPANT, systemMessage.participantId))
                } else {
                    jobManager.addJobInBackground(RefreshSessionJob(data.conversationId, arrayListOf(systemMessage.participantId)))
                }
                ensureUserExists(systemMessage.participantId, data.conversationId, lifecycleScope)
            }
        } else if (systemMessage.action == SystemConversationAction.REMOVE.name || systemMessage.action == SystemConversationAction.EXIT.name) {
            if (systemMessage.participantId == accountId) {
                conversationDao.updateConversationStatusById(data.conversationId, ConversationStatus.QUIT.ordinal)
            }
            ensureUserExists(systemMessage.participantId!!, scope = lifecycleScope)
            jobManager.addJobInBackground(GenerateAvatarJob(data.conversationId))
            jobManager.addJobInBackground(SendProcessSignalKeyJob(data, ProcessSignalKeyAction.REMOVE_PARTICIPANT, systemMessage.participantId))
        } else if (systemMessage.action == SystemConversationAction.CREATE.name) {
        } else if (systemMessage.action == SystemConversationAction.UPDATE.name) {
            if (!systemMessage.participantId.isNullOrBlank()) {
                jobManager.addJobInBackground(RefreshUserJob(arrayListOf(systemMessage.participantId), forceRefresh = true))
            } else {
                jobManager.addJobInBackground(RefreshConversationJob(data.conversationId))
            }
            return
        } else if (systemMessage.action == SystemConversationAction.ROLE.name) {
            participantDao.updateParticipantRole(data.conversationId, systemMessage.participantId!!, systemMessage.role ?: "")
            if (message.participantId != accountId || systemMessage.role.isNullOrEmpty()) {
                return
            }
        } else if (systemMessage.action == SystemConversationAction.EXPIRE.name) {
            jobManager.addJobInBackground(RefreshConversationJob(data.conversationId))
        }
        insertMessage(message, data)
        generateNotification(message, data)
    }

    private fun processSystemUserMessage(systemMessage: SystemUserMessagePayload) {
        if (systemMessage.action == SystemUserMessageAction.UPDATE.name) {
            jobManager.addJobInBackground(RefreshUserJob(listOf(systemMessage.userId), forceRefresh = true))
        }
    }

    private fun processSystemCircleMessage(
        data: BlazeMessageData,
        systemMessage: SystemCircleMessagePayload,
    ) {
        when (systemMessage.action) {
            SystemCircleMessageAction.CREATE.name, SystemCircleMessageAction.UPDATE.name -> {
                jobManager.addJobInBackground(RefreshCircleJob(systemMessage.circleId))
            }
            SystemCircleMessageAction.ADD.name -> {
                val accountId = accountId ?: return
                val conversationId = systemMessage.conversationId ?: generateConversationId(accountId, systemMessage.userId ?: return)
                if (circleDao.findCircleById(systemMessage.circleId) == null) {
                    jobManager.addJobInBackground(RefreshCircleJob(systemMessage.circleId))
                }
                val circleConversation = CircleConversation(conversationId, systemMessage.circleId, systemMessage.userId, data.updatedAt, null)
                systemMessage.userId?.let { userId ->
                    ensureUserExists(userId, scope = lifecycleScope)
                }
                circleConversationDao.insertUpdate(circleConversation)
            }
            SystemCircleMessageAction.REMOVE.name -> {
                val accountId = accountId ?: return
                val conversationId = systemMessage.conversationId ?: generateConversationId(accountId, systemMessage.userId ?: return)
                circleConversationDao.deleteByIds(conversationId, systemMessage.circleId)
            }
            SystemCircleMessageAction.DELETE.name -> {
                circleDao.deleteCircleById(systemMessage.circleId)
                RxBus.publish(CircleDeleteEvent(systemMessage.circleId))
                if (systemMessage.circleId == MixinApplication.appContext.defaultSharedPreferences.getString(Constants.CIRCLE.CIRCLE_ID, null)) {
                    MixinApplication.appContext.defaultSharedPreferences.putString(Constants.CIRCLE.CIRCLE_ID, null)
                }
            }
        }
    }

    private fun processEncryptedMessage(data: BlazeMessageData) {
        val keyPair = Session.getEd25519KeyPair() ?: return
        val sessionId = Session.getSessionId() ?: return
        if (!data.representativeId.isNullOrBlank()) {
            data.userId = data.representativeId
        }
        try {
            val decryptedContent = encryptedProtocol.decryptMessage(keyPair, UUID.fromString(sessionId).toByteArray(), data.data.decodeBase64UrlOrStd())
            val plaintext = String(decryptedContent)
            try {
                processDecryptSuccess(data, plaintext)
            } catch (e: JsonSyntaxException) {
                insertInvalidMessage(data)
            }
        } catch (e: Exception) {
            reportDecryptFailed(data, e, null)
            insertFailedMessage(data)
            updateRemoteMessageStatus(data.messageId, MessageStatus.DELIVERED)
        }
    }

    private fun processSignalMessage(data: BlazeMessageData) {
        val deviceId = data.sessionId.getDeviceId()
        val (keyType, cipherText, resendMessageId) = SignalProtocol.decodeMessageData(data.data)
        if (resendMessageId != null) {
            val batch = activeBatch
            val pendingDb = activePendingDatabase
            if (batch != null && pendingDb != null) {
                flushNormalBatch(batch, pendingDb)
                activeBatch = null
            }
        }
        if (data.category == MessageCategory.SIGNAL_KEY.name) {
            updateRemoteMessageStatus(data.messageId, MessageStatus.READ)
            pendingMessageStatusLruCache.remove(data.messageId)
            messageHistoryDao.insert(MessageHistory(data.messageId))
        } else {
            updateRemoteMessageStatus(data.messageId, MessageStatus.DELIVERED)
        }
        try {
            signalProtocol.decrypt(
                data.conversationId,
                data.userId,
                keyType,
                cipherText,
                data.category,
                data.sessionId,
            ) {
                if (data.category == MessageCategory.SIGNAL_KEY.name && data.userId != accountId) {
                    RxBus.publish(SenderKeyChange(data.conversationId, data.userId, data.sessionId))
                }
                if (data.category != MessageCategory.SIGNAL_KEY.name) {
                    val plaintext = String(it)
                    if (resendMessageId != null) {
                        processRedecryptMessage(data, resendMessageId, plaintext)
                        updateRemoteMessageStatus(data.messageId, MessageStatus.READ)
                        messageHistoryDao.insert(MessageHistory(data.messageId))
                    } else {
                        try {
                            processDecryptSuccess(data, plaintext)
                        } catch (e: Exception) {
                            insertInvalidMessage(data)
                        }
                    }
                }
            }

            val address = SignalProtocolAddress(data.userId, deviceId)
            val status = ratchetCache().getStatus(ratchetSenderKeyDao, data.conversationId, address.toString(), currentScopeVersion())
            if (status == RatchetStatus.REQUESTING.name) {
                val convId = data.conversationId
                val senderId = data.userId
                val sessId = data.sessionId
                runOrDeferPostCommit {
                    requestResendMessage(convId, senderId, sessId)
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "decrypt failed " + data.messageId)
            reportDecryptFailed(data, e, resendMessageId)

            if (resendMessageId != null) {
                return
            }
            refreshSignalKeys(data.conversationId)
            if (data.category == MessageCategory.SIGNAL_KEY.name) {
                ratchetCache().delete(ratchetSenderKeyDao, data.conversationId, SignalProtocolAddress(data.userId, deviceId).toString(), currentScopeVersion())
            } else {
                insertFailedMessage(data)
                val address = SignalProtocolAddress(data.userId, deviceId)
                val status = ratchetCache().getStatus(ratchetSenderKeyDao, data.conversationId, address.toString(), currentScopeVersion())
                if (status == null) {
                    requestResendKey(gson, jobManager, ratchetSenderKeyDao, data.conversationId, data.userId, data.messageId, data.sessionId, ratchetCache())
                }
            }
        }
    }

    private fun reportDecryptFailed(
        data: BlazeMessageData,
        e: Exception,
        resendMessageId: String?,
    ) {
        FirebaseCrashlytics.getInstance().log("Decrypt failed$data$resendMessageId")
        FirebaseCrashlytics.getInstance().recordException(e)
        if (e !is NoSessionException) {
            reportException(
                """
                Decrypt failed
                BlazeMessageData: $data,
                resend_message: $resendMessageId
                """,
                e,
            )
        }
    }

    private fun insertInvalidMessage(data: BlazeMessageData) {
        if (!persistExpiredMessage(data)) return
        val message = createMessage(data.messageId, data.conversationId, data.userId, data.category, data.data, data.createdAt, MessageStatus.UNKNOWN.name)
        val batch = activeBatch
        if (batch != null) {
            batch.addMessage(message)
        } else {
            database.insertMessage(message)
            MessageFlow.insert(data.conversationId, data.messageId)
        }
    }

    private fun insertFailedMessage(data: BlazeMessageData) {
        if (data.category == MessageCategory.SIGNAL_TEXT.name ||
            data.category == MessageCategory.SIGNAL_IMAGE.name ||
            data.category == MessageCategory.SIGNAL_VIDEO.name ||
            data.category == MessageCategory.SIGNAL_DATA.name ||
            data.category == MessageCategory.SIGNAL_AUDIO.name ||
            data.category == MessageCategory.SIGNAL_STICKER.name ||
            data.category == MessageCategory.SIGNAL_CONTACT.name ||
            data.category == MessageCategory.SIGNAL_LOCATION.name ||
            data.category == MessageCategory.SIGNAL_POST.name ||
            data.category == MessageCategory.SIGNAL_TRANSCRIPT.name ||
            data.category == MessageCategory.SIGNAL_LIVE.name ||
            data.category == MessageCategory.ENCRYPTED_TEXT.name ||
            data.category == MessageCategory.ENCRYPTED_IMAGE.name ||
            data.category == MessageCategory.ENCRYPTED_VIDEO.name ||
            data.category == MessageCategory.ENCRYPTED_STICKER.name ||
            data.category == MessageCategory.ENCRYPTED_DATA.name ||
            data.category == MessageCategory.ENCRYPTED_CONTACT.name ||
            data.category == MessageCategory.ENCRYPTED_AUDIO.name ||
            data.category == MessageCategory.ENCRYPTED_LIVE.name ||
            data.category == MessageCategory.ENCRYPTED_POST.name ||
            data.category == MessageCategory.ENCRYPTED_LOCATION.name ||
            data.category == MessageCategory.ENCRYPTED_TRANSCRIPT.name
        ) {
            insertMessage(
                createMessage(
                    data.messageId,
                    data.conversationId,
                    data.userId,
                    data.category,
                    data.data,
                    data.createdAt,
                    MessageStatus.FAILED.name,
                ),
                data,
            )
        }
    }

    internal fun processRedecryptMessage(
        data: BlazeMessageData,
        messageId: String,
        plainText: String,
    ) {
        if (data.category == MessageCategory.SIGNAL_TEXT.name) {
            parseMentionData(plainText, messageId, data.conversationId, userDao, messageMentionDao, data.userId)
            pendingMessagesDao.updateMessageContentAndStatus(plainText, data.status, messageId)
            messageDao.updateMessageContentAndStatus(plainText, data.status, messageId)
            MessageFlow.update(data.conversationId, data.messageId)
        } else if (data.category == MessageCategory.SIGNAL_POST.name) {
            messageDao.updateMessageContentAndStatus(plainText, data.status, messageId)
            pendingMessagesDao.updateMessageContentAndStatus(plainText, data.status, messageId)
            MessageFlow.update(data.conversationId, data.messageId)
        } else if (data.category == MessageCategory.SIGNAL_LOCATION.name) {
            if (checkLocationData(plainText)) {
                messageDao.updateMessageContentAndStatus(plainText, data.status, messageId)
                pendingMessagesDao.updateMessageContentAndStatus(plainText, data.status, messageId)
                MessageFlow.update(data.conversationId, data.messageId)
            }
        } else if (data.category == MessageCategory.SIGNAL_IMAGE.name ||
            data.category == MessageCategory.SIGNAL_VIDEO.name ||
            data.category == MessageCategory.SIGNAL_AUDIO.name ||
            data.category == MessageCategory.SIGNAL_DATA.name
        ) {
            val decoded = Base64.decode(plainText)
            val mediaData = gson.fromJson(String(decoded), AttachmentMessagePayload::class.java)
            val duration = mediaData.duration?.toString()
            pendingMessagesDao.updateAttachmentMessage(
                messageId,
                gson.toJson(AttachmentExtra(attachmentId = mediaData.attachmentId, messageId = data.messageId, shareable = mediaData.shareable)),
                mediaData.mimeType,
                mediaData.size,
                mediaData.width,
                mediaData.height,
                mediaData.thumbnail,
                mediaData.name,
                mediaData.waveform,
                duration,
                mediaData.key,
                mediaData.digest,
                MediaStatus.CANCELED.name,
                data.status,
            )
            messageDao.updateAttachmentMessage(
                messageId,
                gson.toJson(AttachmentExtra(attachmentId = mediaData.attachmentId, messageId = data.messageId, shareable = mediaData.shareable)),
                mediaData.mimeType,
                mediaData.size,
                mediaData.width,
                mediaData.height,
                mediaData.thumbnail,
                mediaData.name,
                mediaData.waveform,
                duration,
                mediaData.key,
                mediaData.digest,
                MediaStatus.CANCELED.name,
                data.status,
            )
            MessageFlow.update(data.conversationId, data.messageId)
            if (data.category == MessageCategory.SIGNAL_IMAGE.name || data.category == MessageCategory.SIGNAL_AUDIO.name) {
                val message = messageDao.findMessageById(messageId)
                if (message != null) {
                    jobManager.addJobInBackground(AttachmentDownloadJob(message))
                }
            }
        } else if (data.category == MessageCategory.SIGNAL_STICKER.name) {
            val decoded = Base64.decode(plainText)
            val stickerData = gson.fromJson(String(decoded), StickerMessagePayload::class.java)
            val sticker = stickerDao.getStickerByUnique(stickerData.stickerId)
            if (sticker == null || sticker.albumId.isNullOrBlank()) {
                jobManager.addJobInBackground(RefreshStickerJob(stickerData.stickerId))
            }
            pendingMessagesDao.updateStickerMessage(stickerData.stickerId, data.status, messageId)
            messageDao.updateStickerMessage(stickerData.stickerId, data.status, messageId)
            MessageFlow.update(data.conversationId, data.messageId)
        } else if (data.category == MessageCategory.SIGNAL_CONTACT.name) {
            val decoded = Base64.decode(plainText)
            val contactData = gson.fromJson(String(decoded), ContactMessagePayload::class.java)
            pendingMessagesDao.updateContactMessage(contactData.userId, data.status, messageId)
            messageDao.updateContactMessage(contactData.userId, data.status, messageId)
            ensureUserExists(contactData.userId, scope = lifecycleScope)
            MessageFlow.update(data.conversationId, data.messageId)
        } else if (data.category == MessageCategory.SIGNAL_LIVE.name) {
            val decoded = Base64.decode(plainText)
            val liveData = gson.fromJson(String(decoded), LiveMessagePayload::class.java)
            pendingMessagesDao.updateLiveMessage(liveData.width, liveData.height, liveData.url, liveData.thumbUrl, data.status, messageId)
            messageDao.updateLiveMessage(liveData.width, liveData.height, liveData.url, liveData.thumbUrl, data.status, messageId)
            MessageFlow.update(data.conversationId, data.messageId)
        } else if (data.category == MessageCategory.SIGNAL_TRANSCRIPT.name) {
            val message = processTranscriptMessage(data, plainText, resendMessageId = messageId) ?: return
            pendingMessagesDao.updateTranscriptMessage(message.content, message.mediaSize, message.mediaStatus, message.status, messageId)
            messageDao.updateTranscriptMessage(message.content, message.mediaSize, message.mediaStatus, message.status, messageId)
            MessageFlow.update(data.conversationId, messageId)
        }
        if (pendingMessagesDao.countMessageByQuoteId(data.conversationId, messageId) > 0 || messageDao.countMessageByQuoteId(data.conversationId, messageId) > 0) {
            findQuoteMessageItemById(data.conversationId, messageId)?.let {
                val quoteContent = gson.toJson(it)
                messageDao.updateQuoteContentByQuoteId(data.conversationId, messageId, quoteContent)
                pendingMessagesDao.updateQuoteContentByQuoteId(data.conversationId, messageId, quoteContent)
                MessageFlow.update(data.conversationId, data.messageId)
                MessageFlow.update(data.conversationId, messageDao.findQuoteMessageIdByQuoteId(data.conversationId, messageId))
            }
        }
    }

    private fun requestResendMessage(
        conversationId: String,
        userId: String,
        sessionId: String?,
    ) {
        val messages = pendingMessagesDao.findFailedMessages(conversationId, userId) + messageDao.findFailedMessages(conversationId, userId)
        if (messages.isEmpty()) {
            return
        }
        val plainText = gson.toJson(PlainJsonMessagePayload(PlainDataAction.RESEND_MESSAGES.name, messages.reversed()))
        val bm = createParamBlazeMessage(createPlainJsonParam(conversationId, userId, plainText.base64RawURLEncode(), sessionId))
        jobManager.addJobInBackground(SendPlaintextJob(bm))
        ratchetCache().delete(ratchetSenderKeyDao, conversationId, SignalProtocolAddress(userId, sessionId.getDeviceId()).toString(), currentScopeVersion())
    }

    private fun updateRemoteMessageStatus(
        messageId: String,
        status: MessageStatus = MessageStatus.DELIVERED,
    ) {
        val ackJob = createAckJob(ACKNOWLEDGE_MESSAGE_RECEIPTS, BlazeAckMessage(messageId, status.name))
        val batch = activeBatch
        if (batch != null) {
            batch.ackJobs.add(ackJob)
        } else {
            jobDao.insertNoReplace(ackJob)
        }
    }

    private fun refreshSignalKeys(conversationId: String) {
        val start = refreshKeyMap[conversationId] ?: 0L
        val current = System.currentTimeMillis()
        if (current - start < 1000 * 60) {
            return
        }
        refreshKeyMap[conversationId] = current
        jobManager.addJobInBackground(RefreshOneTimePreKeysJob())
    }

    private fun enqueueFts(message: Message) {
        val batch = activeBatch
        if (batch != null) {
            message.toFtsIndexEntry()?.let { batch.ftsEntries.add(it) }
            return
        }
        val indexer = ftsIndexerOrNull()
        if (indexer != null) {
            indexer.enqueue(message)
        } else {
            ftsDatabase.insertOrReplaceMessageFts4(message)
        }
    }

    private fun enqueueTranscriptFts(
        content: String,
        conversationId: String,
        messageId: String,
        category: String,
        userId: String,
        createdAt: String,
    ) {
        val batch = activeBatch
        if (batch != null) {
            if (content.isNotBlank()) {
                batch.ftsEntries.add(
                    FtsIndexEntry(
                        content = content,
                        conversationId = conversationId,
                        messageId = messageId,
                        category = category,
                        userId = userId,
                        createdAt = createdAt.createAtToLong(),
                    ),
                )
            }
            return
        }
        val indexer = ftsIndexerOrNull()
        if (indexer != null) {
            indexer.enqueueTranscript(content, conversationId, messageId, category, userId, createdAt)
        } else {
            ftsDatabase.insertFts4(content, conversationId, messageId, category, userId, createdAt)
        }
    }

    private fun encryptedAttachmentContentDecode(
        data: BlazeMessageData,
        plainText: String,
    ): String {
        return if (data.category.startsWith("ENCRYPTED")) {
            plainText
        } else {
            String(plainText.decodeBase64UrlOrStd())
        }
    }

    private fun tryDecodePlain(
        isPlain: Boolean,
        plainText: String,
    ) =
        if (isPlain) {
            try {
                String(plainText.decodeBase64UrlOrStd())
            } catch (e: IOException) {
                plainText
            } catch (e: IllegalArgumentException) {
                plainText
            }
        } else {
            plainText
        }

    private fun generateNotification(
        message: Message,
        data: BlazeMessageData,
        userMap: Map<String, String>? = null,
        force: Boolean = false,
    ) {
        if (data.source == LIST_PENDING_MESSAGES) {
            return
        }
        if (MixinApplication.conversationId == message.conversationId) {
            return
        }
        if (message.userId == accountId) {
            return
        }
        val batch = activeBatch
        if (batch != null) {
            batch.notifications.add(PendingNotification(message, userMap, force, data.silent ?: false))
        } else {
            NotificationGenerator.generate(lifecycleScope, message, userMap, force, data.silent ?: false)
        }
    }

    private fun insertMessage(
        message: Message,
        data: BlazeMessageData,
    ) {
        if (!persistExpiredMessage(data)) return
        val batch = activeBatch
        if (batch != null) {
            val cachedStatus = pendingMessageStatusLruCache[message.messageId]
            if (cachedStatus != null) {
                message.status = cachedStatus
            }
            batch.addMessage(message)
            if (!message.isMine() && message.status != MessageStatus.READ.name && cachedStatus != MessageStatus.READ.name) {
                batch.remoteStatuses.add(
                    RemoteMessageStatus(message.messageId, message.conversationId, MessageStatus.DELIVERED.name),
                )
            }
            return
        }

        val cachedStatus = pendingMessageStatusLruCache.remove(message.messageId)
        if (cachedStatus != null) {
            message.status = cachedStatus
        }
        if (message.conversationId != SYSTEM_USER && message.conversationId != accountId) {
            database.insertAndNotifyConversation(message)
            ftsIndexerOrNull()?.notifyMessagesCommitted()
        }
    }

    private fun persistExpiredMessage(data: BlazeMessageData): Boolean {
        val expireIn = data.expireIn
        if (data.status == MessageStatus.FAILED.name || expireIn == null || expireIn <= 0) return true
        val batch = activeBatch
        if (data.userId == accountId) {
            val expiredAt = data.createdAt.toSeconds() + expireIn
            if (expiredAt <= currentTimeSeconds()) return false
            val expired = ExpiredMessage(data.messageId, expireIn, expiredAt)
            val event = ExpiredEvent(data.messageId, null, expiredAt)
            if (batch != null) {
                batch.expiredMessages.add(expired)
                batch.rxBusEvents.add(event)
            } else {
                expiredMessageDao.insert(expired)
                RxBus.publish(event)
            }
        } else {
            val expired = ExpiredMessage(data.messageId, expireIn, null)
            if (batch != null) {
                batch.expiredMessages.add(expired)
            } else {
                expiredMessageDao.insert(expired)
            }
        }
        return true
    }

    private fun findMessage(messageId: String): Message? {
        pendingMessagesDao.findMessageById(messageId).let { msg ->
            if (msg != null) {
                return msg
            } else {
                return messageDao.findMessageById(messageId)
            }
        }
    }
}
