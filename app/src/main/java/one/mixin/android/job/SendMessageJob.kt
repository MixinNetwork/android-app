package one.mixin.android.job

import com.birbit.android.jobqueue.Params
import com.google.gson.JsonParseException
import one.mixin.android.Constants.DEFAULT_THUMB_IMAGE
import one.mixin.android.Constants.MAX_THUMB_IMAGE_LENGTH
import one.mixin.android.MixinApplication
import one.mixin.android.RxBus
import one.mixin.android.db.flow.MessageFlow
import one.mixin.android.db.insertMessage
import one.mixin.android.event.ExpiredEvent
import one.mixin.android.event.RecallEvent
import one.mixin.android.extension.base64Encode
import one.mixin.android.extension.base64RawURLDecode
import one.mixin.android.extension.base64RawURLEncode
import one.mixin.android.extension.currentTimeSeconds
import one.mixin.android.extension.decodeBase64
import one.mixin.android.extension.decodeBase64UrlOrStd
import one.mixin.android.extension.findLastUrl
import one.mixin.android.extension.getFilePath
import one.mixin.android.extension.notNullWithElse
import one.mixin.android.fts.deleteByMessageId
import one.mixin.android.fts.insertOrReplaceMessageFts4
import one.mixin.android.session.Session
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.hyperlink.parseHyperlink
import one.mixin.android.util.mention.parseMentionData
import one.mixin.android.util.mention.resolveMentionUsers
import one.mixin.android.util.reportException
import one.mixin.android.vo.AttachmentExtra
import one.mixin.android.vo.Conversation
import one.mixin.android.vo.ExpiredMessage
import one.mixin.android.vo.ICategory
import one.mixin.android.vo.MentionUser
import one.mixin.android.vo.Message
import one.mixin.android.vo.MessageCategory
import one.mixin.android.vo.ParticipantSessionKey
import one.mixin.android.vo.isAttachment
import one.mixin.android.vo.isCall
import one.mixin.android.vo.isContact
import one.mixin.android.vo.isEncrypted
import one.mixin.android.vo.isKraken
import one.mixin.android.vo.isLive
import one.mixin.android.vo.isPin
import one.mixin.android.vo.isPlain
import one.mixin.android.vo.isRecall
import one.mixin.android.vo.isSignal
import one.mixin.android.vo.isSticker
import one.mixin.android.vo.isText
import one.mixin.android.vo.isTranscript
import one.mixin.android.vo.toAppCardDataOrNull
import one.mixin.android.websocket.AttachmentMessagePayload
import one.mixin.android.websocket.BlazeMessage
import one.mixin.android.websocket.BlazeMessageParam
import one.mixin.android.websocket.KrakenParam
import one.mixin.android.websocket.ResendData
import one.mixin.android.websocket.createCallMessage
import one.mixin.android.websocket.createKrakenMessage
import one.mixin.android.websocket.createParamBlazeMessage
import java.io.File

open class SendMessageJob(
    val message: Message,
    private val resendData: ResendData? = null,
    private val alreadyExistMessage: Boolean = false,
    private var recipientId: String? = null,
    private var recipientIds: List<String>? = null,
    private val recallMessageId: String? = null,
    private val krakenParam: KrakenParam? = null,
    private val isSilent: Boolean? = null,
    messagePriority: Int = PRIORITY_SEND_MESSAGE,
) : MixinJob(Params(messagePriority).groupBy("send_message_group").requireWebSocketConnected().persist(), message.messageId) {
    companion object {
        private const val serialVersionUID = 1L
    }

    override fun cancel() {
        isCancelled = true
        removeJob()
    }

    override fun onAdded() {
        super.onAdded()
        if (chatWebSocket.connected && !MixinApplication.get().isOldVersion()) {
            jobManager.start()
        }
        if (message.isCall()) {
            return
        }
        if (alreadyExistMessage) {
            return
        }
        val conversation = conversationDao.findConversationById(message.conversationId)
        if (conversation != null) {
            if (message.isRecall()) {
                recallMessage(message.conversationId)
            } else if (!message.isPin()) {
                message.content?.let { content ->
                    if (message.isText()) {
                        content.findLastUrl()?.let {
                            message.hyperlink = it
                            parseHyperlink(it, hyperlinkDao)
                        }
                    }
                    outgoingMentionContent(message, content)?.let { mentionContent ->
                        parseMentionData(
                            mentionContent,
                            message.messageId,
                            message.conversationId,
                            userDao,
                            messageMentionDao,
                            message.userId,
                        ) { identityNumbers ->
                            resolveMentionUsers(identityNumbers, userService, userDao, appDao)
                        }
                    }
                }
                if (!message.isTranscript()) {
                    mixinDatabase.insertMessage(message)
                    MessageFlow.insert(message.conversationId, message.messageId)
                    ftsDatabase.insertOrReplaceMessageFts4(message)
                }

                conversation.expireIn?.let { e ->
                    if (e > 0) {
                        expiredMessageDao.insert(
                            ExpiredMessage(
                                message.messageId,
                                e,
                                null,
                            ),
                        )
                    }
                }
            }
        } else {
            reportException(Throwable("Insert failed, no conversation $alreadyExistMessage"))
        }
    }

    private fun recallMessage(conversationId: String) {
        recallMessageId ?: return
        messageDao.findMessageById(recallMessageId)?.let { msg ->
            RxBus.publish(RecallEvent(msg.messageId))
            messageDao.recallFailedMessage(msg.messageId)
            messageDao.recallMessage(msg.messageId, message.userId)
            messageDao.recallPinMessage(msg.messageId, msg.conversationId)
            pinMessageDao.deleteByMessageId(msg.messageId)
            messageMentionDao.deleteMessage(msg.messageId)
            remoteMessageStatusDao.deleteByMessageId(recallMessageId)
            remoteMessageStatusDao.updateConversationUnseen(msg.conversationId)
            msg.mediaUrl?.getFilePath()?.let {
                File(it).let { file ->
                    if (file.exists() && file.isFile) {
                        file.delete()
                    }
                }
            }

            messageDao.findQuoteMessageItemById(message.conversationId, msg.messageId)?.let { quoteMsg ->
                quoteMsg.thumbImage =
                    if ((quoteMsg.thumbImage?.length ?: 0) > MAX_THUMB_IMAGE_LENGTH) {
                        DEFAULT_THUMB_IMAGE
                    } else {
                        quoteMsg.thumbImage
                    }
                messageDao.updateQuoteContentByQuoteId(
                    message.conversationId,
                    msg.messageId,
                    GsonHelper.customGson.toJson(quoteMsg),
                )
            }
            MessageFlow.update(conversationId, messageDao.findQuoteMessageIdByQuoteId(conversationId, recallMessageId))
            jobManager.cancelJobByMixinJobId(msg.messageId)
        }
        MessageFlow.update(conversationId, recallMessageId)
        ftsDatabase.deleteByMessageId(recallMessageId)
    }

    override fun onCancel(
        cancelReason: Int,
        throwable: Throwable?,
    ) {
        super.onCancel(cancelReason, throwable)
        removeJob()
    }

    override fun onRun() {
        if (isCancelled) {
            removeJob()
            return
        }
        jobManager.saveJob(this)
        val conversation = conversationDao.findConversationById(message.conversationId)
        val expiredMessageCallback = fun(expireIn: Long?) {
            expireIn?.let { e -> // Update local expiration time after success
                if (expireIn > 0) {
                    val expireAt = currentTimeSeconds() + e
                    expiredMessageDao.updateExpiredMessage(
                        message.messageId,
                        expireAt,
                    )
                    RxBus.publish(ExpiredEvent(message.messageId, null, expireAt))
                }
            }
        }
        if (message.isPlain() || message.isCall() || message.isRecall() || message.isPin() || message.category == MessageCategory.APP_CARD.name) {
            sendPlainMessage(conversation, expiredMessageCallback)
        } else if (message.isEncrypted()) {
            sendEncryptedMessage(conversation, expiredMessageCallback)
        } else if (message.isSignal()) {
            sendSignalMessage(conversation, expiredMessageCallback)
        }

        removeJob()
    }

    private fun sendPlainMessage(
        conversation: Conversation?,
        callback: (Long?) -> Unit,
    ) {
        conversation ?: return
        val expireIn = checkConversationExist(conversation)
        val blazeMessage =
            createPlainBlazeMessage(
                message = message,
                recipientId = recipientId,
                recipientIds = recipientIds,
                mentions = getMentionData(message.messageId),
                isSilent = isSilent,
                expireIn = expireIn,
                krakenParam = krakenParam,
            )
        deliver(blazeMessage)
        callback(expireIn)
    }

    private fun sendEncryptedMessage(
        conversation: Conversation?,
        callback: (Long?) -> Unit,
    ) {
        conversation ?: return
        val expireIn = checkConversationExist(conversation)
        val accountId = Session.getAccountId()!!
        var participantSessionKey = getBotSessionKey(accountId)
        if (participantSessionKey == null || participantSessionKey.publicKey.isNullOrBlank()) {
            jobSenderKey.syncConversation(message.conversationId)
            participantSessionKey = getBotSessionKey(accountId)
        }
        // Workaround No session key, can't encrypt message, send PLAIN directly
        if (participantSessionKey?.publicKey == null) {
            message.category = message.category.replace("ENCRYPTED_", "PLAIN_")
            messageDao.updateCategoryById(message.messageId, message.category)
            sendPlainMessage(conversation, callback)
            return
        }

        val extensionSessionKey =
            Session.getExtensionSessionId().notNullWithElse({ participantSessionDao.getParticipantSessionKeyBySessionId(message.conversationId, accountId, it) }, null)

        val keyPair = Session.getEd25519KeyPair() ?: return
        val plaintext =
            if (message.isAttachment() || message.isSticker() || message.isContact()) {
                message.content!!.decodeBase64()
            } else {
                message.content!!.toByteArray()
            }
        val encryptContent =
            encryptedProtocol.encryptMessage(
                keyPair,
                plaintext,
                participantSessionKey.publicKey.base64RawURLDecode(),
                participantSessionKey.sessionId,
                extensionSessionKey?.publicKey?.base64RawURLDecode(),
                extensionSessionKey?.sessionId,
            )

        val blazeParam =
            BlazeMessageParam(
                conversation_id = message.conversationId,
                recipient_id = recipientId,
                message_id = message.messageId,
                category = message.category,
                data_base64 = encryptContent.base64RawURLEncode(),
                quote_message_id = message.quoteMessageId,
                mentions = getMentionData(message.messageId),
                recipient_ids = recipientIds,
                expire_in = expireIn,
            )
        val blazeMessage = createParamBlazeMessage(blazeParam)
        deliver(blazeMessage)
        callback(expireIn)
    }

    private fun getBotSessionKey(accountId: String): ParticipantSessionKey? =
        if (recipientId != null) {
            participantSessionDao.getParticipantSessionKeyByUserId(
                message.conversationId,
                recipientId!!,
            )
        } else {
            participantSessionDao.getParticipantSessionKeyWithoutSelf(
                message.conversationId,
                accountId,
            )
        }

    private fun sendSignalMessage(
        conversation: Conversation?,
        callback: (Long?) -> Unit,
    ) {
        conversation ?: return
        val expireIn = checkConversationExist(conversation)
        if (resendData != null) {
            if (checkSignalSession(resendData.userId, resendData.sessionId)) {
                deliver(encryptNormalMessage(expireIn))
                callback(expireIn)
            }
            return
        }
        if (!signalProtocol.isExistSenderKey(message.conversationId, message.userId)) {
            checkConversation(message.conversationId)
        }
        jobSenderKey.checkSessionSenderKey(message.conversationId)
        deliver(encryptNormalMessage(expireIn))
        callback(expireIn)
    }

    private fun encryptNormalMessage(expireIn: Long?): BlazeMessage {
        if (message.isLive()) {
            message.content = message.content?.base64Encode()
        }
        if (resendData != null && message.isAttachment()) {
            message.content = resendAttachmentContent(message)
        }
        return if (resendData != null) {
            signalProtocol.encryptSessionMessage(
                message,
                resendData.userId,
                resendData.messageId,
                resendData.sessionId,
                getMentionData(message.messageId),
                expireIn,
            )
        } else {
            signalProtocol.encryptGroupMessage(message, getMentionData(message.messageId), isSilent, expireIn)
        }
    }

    private fun getMentionData(messageId: String): List<String>? {
        return messageMentionDao.getMentionData(messageId)?.run {
            GsonHelper.customGson.fromJson(this, Array<MentionUser>::class.java).map {
                it.identityNumber
            }.toSet()
        }?.run {
            userDao.findMultiUserIdsByIdentityNumbers(this)
        }
    }
}

internal fun createPlainBlazeMessage(
    message: Message,
    recipientId: String? = null,
    recipientIds: List<String>? = null,
    mentions: List<String>? = null,
    isSilent: Boolean? = null,
    expireIn: Long? = null,
    krakenParam: KrakenParam? = null,
): BlazeMessage {
    val isCall = message.isCall()
    val params =
        BlazeMessageParam(
            conversation_id = message.conversationId,
            recipient_id = recipientId,
            message_id = message.messageId,
            category = message.category,
            data_base64 = if (isCall) message.content?.base64RawURLEncode() else message.plainMessageData(),
            quote_message_id = message.quoteMessageId,
            mentions = mentions,
            recipient_ids = recipientIds,
            silent = isSilent,
            expire_in = expireIn,
        )
    if (!isCall) return createParamBlazeMessage(params)
    if (!message.isKraken()) return createCallMessage(params)
    params.jsep = krakenParam?.jsep?.base64Encode()
    params.candidate = krakenParam?.candidate?.base64Encode()
    params.track_id = krakenParam?.track_id
    return createKrakenMessage(params)
}

private fun Message.plainMessageData(): String? =
    when (category) {
        MessageCategory.PLAIN_TEXT.name,
        MessageCategory.PLAIN_POST.name,
        MessageCategory.PLAIN_TRANSCRIPT.name,
        MessageCategory.PLAIN_LIVE.name,
        MessageCategory.PLAIN_LOCATION.name,
        MessageCategory.APP_CARD.name,
        -> content?.base64RawURLEncode()
        else -> content?.decodeBase64UrlOrStd()?.base64RawURLEncode()
    }

internal fun outgoingMentionContent(
    category: ICategory,
    content: String?,
): String? =
    when {
        category.isText() -> content
        category.type == MessageCategory.APP_CARD.name -> content?.toAppCardDataOrNull()?.description
        else -> null
    }

// A sent attachment keeps only its AttachmentExtra as content, so rebuild the
// payload the receiver expects from the media columns.
internal fun resendAttachmentContent(message: Message): String {
    val extra =
        try {
            // Content that is not an AttachmentExtra is already the payload.
            GsonHelper.customGson.fromJson(message.content, AttachmentExtra::class.java)
        } catch (e: JsonParseException) {
            null
        } ?: return message.content!!
    val payload =
        AttachmentMessagePayload(
            message.mediaKey,
            message.mediaDigest,
            extra.attachmentId,
            message.mediaMimeType!!,
            message.mediaSize!!,
            message.name,
            message.mediaWidth,
            message.mediaHeight,
            message.thumbImage,
            // Some paths store the string "null" for a missing duration.
            message.mediaDuration?.toLongOrNull(),
            message.mediaWaveform,
            createdAt = extra.createdAt,
            caption = message.caption,
            shareable = extra.shareable,
        )
    return GsonHelper.customGson.toJson(payload).base64Encode()
}
