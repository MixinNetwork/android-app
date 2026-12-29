package one.mixin.android.db

import one.mixin.android.db.flow.MessageFlow
import one.mixin.android.db.pending.PendingDatabase
import one.mixin.android.messenger.ReceiveBatchBuffer
import one.mixin.android.session.Session
import one.mixin.android.vo.ConversationStatus
import one.mixin.android.vo.Job
import one.mixin.android.vo.Message
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.RemoteMessageStatus
import one.mixin.android.vo.SYSTEM_USER
import one.mixin.android.vo.createConversation
import one.mixin.android.vo.isKraken
import one.mixin.android.vo.isMine

fun MixinDatabase.clearParticipant(
    conversationId: String,
    participantId: String,
) {
    runInTransaction {
        participantDao().deleteById(conversationId, participantId)
        participantSessionDao().deleteByUserId(conversationId, participantId)
        participantSessionDao().emptyStatusByConversationId(conversationId)
    }
}

fun JobDao.insertNoReplace(job: Job) {
    insertIgnore(job)
}

// Delete SQL
fun MixinDatabase.deleteMessageById(messageId: String) {
    deleteMessageByIds(listOf(messageId))
}

fun MixinDatabase.deleteMessageByIds(messageIds: List<String>) {
    messageIds.chunked(500).forEach { ids ->
        runInTransaction {
            val counts = messageDao().countMessagesByConversation(ids)
            val unreadCounts = remoteMessageStatusDao().countDeliveredByConversation(ids)
            pinMessageDao().deleteByIds(ids)
            mentionMessageDao().deleteMessage(ids)
            messageDao().deleteMessageById(ids)
            remoteMessageStatusDao().deleteByMessageIds(ids)
            expiredMessageDao().deleteByMessageId(ids)
            counts.forEach { (conversationId, count) ->
                conversationExtDao().increment(conversationId, -count)
                conversationDao().refreshLastMessageId(conversationId)
            }
            unreadCounts.forEach { (conversationId, count) ->
                remoteMessageStatusDao().incrementUnseen(conversationId, -count)
            }
        }
    }
}

fun MixinDatabase.makeMessageStatus(
    status: String,
    messageId: String,
    noExistCallback: (() -> Unit)? = null,
) {
    val messageStatus = MessageStatus.values().firstOrNull { it.name == status } ?: return
    if (messageStatus != MessageStatus.SENT && messageStatus != MessageStatus.DELIVERED && messageStatus != MessageStatus.READ) {
        return
    }
    val message = messageDao().findMessageStatusById(messageId)
    if (message == null) {
        noExistCallback?.invoke()
        return
    }
    if (messageStatus.ordinal > message.status.ordinal) {
        messageDao().updateMessageStatus(status, messageId)
        if (message.userId == Session.getAccountId()) {
            conversationDao().forceRefreshConversationsByLastMessageId(message.conversationId, messageId)
        }
        MessageFlow.update(message.conversationId, messageId)
    }
}

fun PendingDatabase.makeMessageStatus(
    status: String,
    messageId: String,
    noExistCallback: (() -> Unit)? = null,
) {
    val messageStatus = MessageStatus.values().firstOrNull { it.name == status } ?: return
    if (messageStatus != MessageStatus.SENT && messageStatus != MessageStatus.DELIVERED && messageStatus != MessageStatus.READ) {
        return
    }
    val message = pendingMessageDao().findMessageStatusById(messageId)
    if (message == null) {
        noExistCallback?.invoke()
        return
    }
    if (messageStatus.ordinal > message.status.ordinal) {
        pendingMessageDao().updateMessageStatus(status, messageId)
        MessageFlow.update(message.conversationId, messageId)
    }
}

// Insert message SQL
fun MixinDatabase.insertAndNotifyConversation(message: Message) {
    val statuses =
        if (!message.isMine() && message.status != MessageStatus.READ.name && !message.isKraken()) {
            listOf(RemoteMessageStatus(message.messageId, message.conversationId, MessageStatus.DELIVERED.name))
        } else {
            emptyList()
        }
    insertConversationMessages(message.conversationId, listOf(message), statuses)
    MessageFlow.insert(message.conversationId, message.messageId)
}

fun MixinDatabase.insertConversationMessages(
    conversationId: String,
    messages: List<Message>,
    statuses: List<RemoteMessageStatus>,
) {
    if (messages.isEmpty()) return
    runInTransaction {
        val uniqueMessages = messages.distinctBy { it.messageId }
        val existingCount = messageDao().countExistingMessages(uniqueMessages.map { it.messageId })
        messageDao().insertList(uniqueMessages)
        conversationExtDao().increment(conversationId, uniqueMessages.size - existingCount)
        remoteMessageStatusDao().insertDelivered(conversationId, statuses)
        uniqueMessages.asReversed().maxBy { it.createdAt }.let { message ->
            conversationDao().updateLastMessageId(message.messageId, message.createdAt, conversationId)
        }
    }
}

fun MixinDatabase.insertMessage(message: Message) {
    insertConversationMessages(message.conversationId, listOf(message), emptyList())
}

fun MixinDatabase.commitReceiveBatch(
    batch: ReceiveBatchBuffer,
    accountId: String? = Session.getAccountId(),
): Map<String, List<String>> {
    if (!batch.hasMixinWrites()) return emptyMap()
    val insertedByConversation = LinkedHashMap<String, MutableList<String>>()
    runInTransaction {
        val convDao = conversationDao()
        batch.placeholderConversations.forEach { (conversationId, ownerId) ->
            if (conversationId != SYSTEM_USER && conversationId != accountId) {
                convDao.insertIgnore(
                    createConversation(conversationId, null, ownerId, ConversationStatus.START.ordinal),
                )
            }
        }
        if (batch.participantSessions.isNotEmpty()) {
            participantSessionDao().insertIgnoreList(batch.participantSessions)
        }
        if (batch.hyperlinks.isNotEmpty()) {
            hyperlinkDao().insertIgnoreList(batch.hyperlinks.distinctBy { it.hyperlink })
        }
        if (batch.pendingSnapshotHashesToDelete.isNotEmpty()) {
            val sDao = snapshotDao()
            batch.pendingSnapshotHashesToDelete.forEach { sDao.deletePendingSnapshotByHash(it) }
        }
        if (batch.snapshots.isNotEmpty()) {
            snapshotDao().insertList(batch.snapshots)
        }
        if (batch.pendingSafeSnapshotHashesToDelete.isNotEmpty()) {
            val ssDao = safeSnapshotDao()
            batch.pendingSafeSnapshotHashesToDelete.forEach { ssDao.deletePendingSnapshotByHash(it) }
        }
        if (batch.safeSnapshots.isNotEmpty()) {
            safeSnapshotDao().insertList(batch.safeSnapshots)
        }
        if (batch.transcriptMessages.isNotEmpty()) {
            transcriptDao().insertIgnoreList(batch.transcriptMessages)
        }
        if (batch.messages.isNotEmpty()) {
            val validMessages =
                batch.messages
                    .filter { it.conversationId != SYSTEM_USER && it.conversationId != accountId }
                    .distinctBy { it.messageId }
            if (validMessages.isNotEmpty()) {
                val results = messageDao().insertIgnoreListReturn(validMessages)
                val newMessagesByConversation = LinkedHashMap<String, MutableList<Message>>()
                for (i in validMessages.indices) {
                    if (results[i] != -1L) {
                        val msg = validMessages[i]
                        newMessagesByConversation.getOrPut(msg.conversationId) { ArrayList() }.add(msg)
                        insertedByConversation.getOrPut(msg.conversationId) { ArrayList() }.add(msg.messageId)
                    }
                }
                val extDao = conversationExtDao()
                newMessagesByConversation.forEach { (conversationId, convMessages) ->
                    extDao.increment(conversationId, convMessages.size)
                    val latest = convMessages.asReversed().maxBy { it.createdAt }
                    convDao.updateLastMessageId(latest.messageId, latest.createdAt, conversationId)
                }
            }
        }
        if (batch.remoteStatuses.isNotEmpty()) {
            val validStatuses =
                batch.remoteStatuses.filter { it.conversationId != SYSTEM_USER && it.conversationId != accountId }
            if (validStatuses.isNotEmpty()) {
                remoteMessageStatusDao().insertDeliveredBatch(validStatuses)
            }
        }
        if (batch.messageMentions.isNotEmpty()) {
            mentionMessageDao().insertList(batch.messageMentions)
        }
        if (batch.expiredMessages.isNotEmpty()) {
            expiredMessageDao().insertList(batch.expiredMessages)
        }
        if (batch.messageHistories.isNotEmpty()) {
            messageHistoryDao().insertIgnoreList(batch.messageHistories.distinctBy { it.messageId })
        }
    }
    return insertedByConversation
}

fun MixinDatabase.commitLegacyPendingBatch(
    conversations: Map<String, List<Message>>,
    statuses: List<RemoteMessageStatus>,
) {
    if (conversations.isEmpty()) return
    runInTransaction {
        val allMessages = conversations.values.flatten().distinctBy { it.messageId }
        if (allMessages.isNotEmpty()) {
            val results = messageDao().insertIgnoreListReturn(allMessages)
            val newMessagesByConversation = LinkedHashMap<String, MutableList<Message>>()
            for (i in allMessages.indices) {
                if (results[i] != -1L) {
                    val msg = allMessages[i]
                    newMessagesByConversation.getOrPut(msg.conversationId) { ArrayList() }.add(msg)
                }
            }
            val extDao = conversationExtDao()
            val convDao = conversationDao()
            newMessagesByConversation.forEach { (conversationId, convMessages) ->
                extDao.increment(conversationId, convMessages.size)
                val latest = convMessages.asReversed().maxBy { it.createdAt }
                convDao.updateLastMessageId(latest.messageId, latest.createdAt, conversationId)
            }
        }
        if (statuses.isNotEmpty()) {
            remoteMessageStatusDao().insertDeliveredBatch(statuses)
        }
    }
}
