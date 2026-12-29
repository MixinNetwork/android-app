package one.mixin.android.ui.common.message

import one.mixin.android.MixinApplication
import one.mixin.android.db.ConversationDao
import one.mixin.android.db.ConversationExtDao
import one.mixin.android.db.MessageDao
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.deleteMessageByIds
import one.mixin.android.db.withRoomTransaction
import one.mixin.android.db.flow.MessageFlow
import one.mixin.android.extension.getFilePath
import one.mixin.android.fts.FtsIndexer
import one.mixin.android.job.AttachmentDeleteJob
import one.mixin.android.job.MessageDeleteJob
import one.mixin.android.job.MixinJobManager
import one.mixin.android.job.TranscriptDeleteJob
import one.mixin.android.messenger.ReceiveMetadataCache
import one.mixin.android.vo.MediaMessageMinimal
import one.mixin.android.vo.MediaStatus
import one.mixin.android.vo.MessageItem
import one.mixin.android.vo.absolutePath
import one.mixin.android.vo.isTranscript
import java.io.File
import javax.inject.Inject
import timber.log.Timber

class CleanMessageHelper
    @Inject
    internal constructor(
        private val jobManager: MixinJobManager,
        private val appDatabase: MixinDatabase,
        private val messageDao: MessageDao,
        private val conversationDao: ConversationDao,
        private val conversationExtDao: ConversationExtDao,
        private val ftsIndexer: FtsIndexer,
        private val receiveMetadataCache: ReceiveMetadataCache,
    ) {
        suspend fun deleteMessageByConversationId(
            conversationId: String,
            deleteConversation: Boolean = false,
        ) {
            var deletedConversation = false
            val lastRowId = appDatabase.withRoomTransaction {
                if (messageDao.findLastMessageId(conversationId) == null) {
                    if (deleteConversation) {
                        conversationDao.deleteConversationById(conversationId)
                        conversationExtDao.deleteConversationById(conversationId)
                        deletedConversation = true
                    }
                    null
                } else {
                    messageDao.getLastMessageRowId()
                }
            }
            if (deletedConversation) {
                receiveMetadataCache.evictConversation(conversationId)
            }
            if (lastRowId == null) return
            jobManager.addJobInBackground(
                MessageDeleteJob(conversationId, lastRowId, deleteConversation),
            )
        }

        fun deleteMessageItems(messageItems: List<MessageItem>) {
            messageItems.forEach { item ->
                item.absolutePath()?.takeIf { it.isNotBlank() && item.mediaStatus == MediaStatus.DONE.name }?.let {
                    jobManager.addJobInBackground(AttachmentDeleteJob(it))
                }
                if (item.isTranscript()) {
                    deleteTranscriptByMessageId(item.messageId)
                }
                jobManager.cancelJobByMixinJobId(item.messageId)
            }
            messageItems.groupBy { it.conversationId }.forEach { (conversationId, items) ->
                deleteMessages(conversationId, items.map { it.messageId })
            }
        }

        fun deleteMessageMinimals(
            conversationId: String,
            messageItems: List<MediaMessageMinimal>,
        ) {
            val context = MixinApplication.appContext
            messageItems.forEach { item ->
                item.absolutePath(context, conversationId, item.mediaUrl)?.takeIf { it.isNotBlank() }?.getFilePath()?.let {
                    val file = File(it)
                    if (!file.delete() && file.exists()) Timber.e("Failed to delete ${file.absolutePath}")
                }
            }
            deleteMessages(conversationId, messageItems.map { it.messageId })
        }

        private fun deleteMessages(conversationId: String, messageIds: List<String>) {
            messageIds.chunked(500).forEach { ids ->
                appDatabase.deleteMessageByIds(ids)
                ftsIndexer.deleteByMessageIds(ids)
                MessageFlow.delete(conversationId, ids)
            }
        }

        private fun deleteTranscriptByMessageId(messageId: String) {
            jobManager.addJobInBackground(TranscriptDeleteJob(listOf(messageId)))
        }
    }
