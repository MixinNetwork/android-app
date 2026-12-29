package one.mixin.android.job

import android.util.LruCache
import com.birbit.android.jobqueue.Params
import one.mixin.android.db.flow.MessageFlow
import one.mixin.android.db.runInTransaction
import one.mixin.android.extension.getEpochNano
import one.mixin.android.session.Session
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.Offset
import one.mixin.android.vo.STATUS_OFFSET
import java.util.UUID

var pendingMessageStatusLruCache = LruCache<String, String>(800)

class RefreshOffsetJob : MixinJob(
    Params(PRIORITY_UI_HIGH)
        .setSingleId(GROUP).requireNetwork(),
    UUID.randomUUID().toString(),
) {
    override fun cancel() {
    }

    companion object {
        private const val serialVersionUID = 1L
        const val GROUP = "RefreshOffsetJob"
    }

    private val firstInstallTime by lazy {
        applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0).firstInstallTime * 1000000
    }

    override fun onRun() {
        val statusOffset = offsetDao.getStatusOffset()
        var status = statusOffset?.getEpochNano() ?: firstInstallTime
        val accountId = Session.getAccountId()

        while (true) {
            val response = messageService.messageStatusOffset(status).execute().body()
            if (response != null && response.isSuccess && response.data != null) {
                val blazeMessages = response.data!!
                if (blazeMessages.isEmpty()) {
                    break
                }

                val updatedByConversation = LinkedHashMap<String, MutableList<String>>()
                val missingInMain = ArrayList<Pair<String, String>>()

                mixinDatabase.runInTransaction {
                    val mDao = mixinDatabase.messageDao()
                    val cDao = mixinDatabase.conversationDao()
                    val mhDao = mixinDatabase.messageHistoryDao()
                    val existingHistoryIds =
                        blazeMessages.map { it.messageId }.chunked(500).flatMapTo(HashSet()) { chunk ->
                            mhDao.findExistingMessageIds(chunk)
                        }

                    for (m in blazeMessages) {
                        val messageStatus = MessageStatus.entries.firstOrNull { it.name == m.status } ?: continue
                        if (messageStatus != MessageStatus.SENT && messageStatus != MessageStatus.DELIVERED && messageStatus != MessageStatus.READ) {
                            continue
                        }
                        val localMessage = mDao.findMessageStatusById(m.messageId)
                        if (localMessage != null) {
                            if (messageStatus.ordinal > localMessage.status.ordinal) {
                                mDao.updateMessageStatus(m.status, m.messageId)
                                if (localMessage.userId == accountId) {
                                    cDao.forceRefreshConversationsByLastMessageId(localMessage.conversationId, m.messageId)
                                }
                                updatedByConversation.getOrPut(localMessage.conversationId) { ArrayList() }.add(m.messageId)
                            }
                        } else if (!existingHistoryIds.contains(m.messageId)) {
                            missingInMain.add(m.messageId to m.status)
                        }
                    }

                    offsetDao.insert(Offset(STATUS_OFFSET, blazeMessages.last().updatedAt))
                }

                if (missingInMain.isNotEmpty()) {
                    pendingDatabase.runInPendingTransaction {
                        val pmDao = pendingDatabase.pendingMessageDao()
                        for ((messageId, statusName) in missingInMain) {
                            val messageStatus = MessageStatus.entries.firstOrNull { it.name == statusName } ?: continue
                            val pendingMessage = pmDao.findMessageStatusById(messageId)
                            if (pendingMessage != null) {
                                if (messageStatus.ordinal > pendingMessage.status.ordinal) {
                                    pmDao.updateMessageStatus(statusName, messageId)
                                    updatedByConversation.getOrPut(pendingMessage.conversationId) { ArrayList() }.add(messageId)
                                }
                            } else {
                                val cachedStatus = pendingMessageStatusLruCache[messageId]
                                if (cachedStatus != null) {
                                    val localOrdinal = MessageStatus.entries.firstOrNull { it.name == cachedStatus }?.ordinal
                                    if (localOrdinal != null && messageStatus.ordinal > localOrdinal) {
                                        pendingMessageStatusLruCache.put(messageId, statusName)
                                    }
                                } else {
                                    pendingMessageStatusLruCache.put(messageId, statusName)
                                }
                            }
                        }
                    }
                }

                updatedByConversation.forEach { (conversationId, ids) ->
                    MessageFlow.update(conversationId, ids)
                }

                if (blazeMessages.last().updatedAt.getEpochNano() == status) {
                    break
                }
                status = blazeMessages.last().updatedAt.getEpochNano()
            } else {
                break
            }
        }
    }
}
