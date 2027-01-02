package one.mixin.android.fts

import android.os.CancellationSignal
import androidx.core.database.getStringOrNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import one.mixin.android.db.datasource.query
import one.mixin.android.db.runInTransaction
import one.mixin.android.extension.createAtToLong
import one.mixin.android.extension.joinWhiteSpace
import one.mixin.android.util.FTS_THREAD
import one.mixin.android.util.GsonHelper
import one.mixin.android.vo.AppCardData
import one.mixin.android.vo.FtsSearchResult
import one.mixin.android.vo.Message
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.isAppCard
import one.mixin.android.vo.isContact
import one.mixin.android.vo.isData
import one.mixin.android.vo.isFtsMessage

data class FtsIndexEntry(
    val content: String,
    val conversationId: String,
    val messageId: String,
    val category: String,
    val userId: String,
    val createdAt: Long,
)

fun Message.toFtsIndexEntry(): FtsIndexEntry? {
    if (!isFtsMessage() || status == MessageStatus.FAILED.name || status == MessageStatus.UNKNOWN.name) return null
    val rawContent =
        if (isContact() || isData()) {
            name
        } else if (isAppCard()) {
            try {
                val actionCard =
                    GsonHelper.customGson.fromJson(content, AppCardData::class.java)
                "${actionCard.title} ${actionCard.description}"
            } catch (e: Exception) {
                null
            }
        } else {
            content
        }
    val ftsContent = rawContent?.joinWhiteSpace() ?: return null
    return FtsIndexEntry(
        content = ftsContent,
        conversationId = conversationId,
        messageId = messageId,
        category = category,
        userId = userId,
        createdAt = createdAt.createAtToLong(),
    )
}

fun FtsDatabase.deleteByMessageId(messageId: String) =
    runBlocking(FTS_THREAD) {
        deleteByMessageIdDirect(messageId)
    }

fun FtsDatabase.deleteByMessageIdDirect(messageId: String) {
    runInTransaction {
        messageFtsDao().deleteMessageFtsByMessageId(messageId)
        messageMetaDao().deleteMessageMetasByMessageId(messageId)
    }
}

fun FtsDatabase.deleteByMessageIds(messageIds: List<String>) =
    runBlocking(FTS_THREAD) {
        deleteByMessageIdsDirect(messageIds)
    }

fun FtsDatabase.deleteByMessageIdsDirect(messageIds: List<String>) {
    if (messageIds.isEmpty()) return
    runInTransaction {
        messageIds.chunked(500).forEach { chunk ->
            messageFtsDao().deleteMessageMetasByMessageIds(chunk)
            messageMetaDao().deleteMessageMetasByMessageIds(chunk)
        }
    }
}

fun FtsDatabase.deleteByConversationId(conversationId: String) =
    runBlocking(FTS_THREAD) {
        deleteByConversationIdDirect(conversationId)
    }

fun FtsDatabase.deleteByConversationIdDirect(conversationId: String) {
    runInTransaction {
        messageFtsDao().deleteMessageMetasByConversationId(conversationId)
        messageMetaDao().deleteMessageMetasByConversationId(conversationId)
    }
}

fun FtsDatabase.insertFts4Batch(entries: List<FtsIndexEntry>) {
    if (entries.isEmpty()) return
    val uniqueEntries = entries.distinctBy { it.messageId }
    runInTransaction {
        val existingIds =
            if (uniqueEntries.size <= 500) {
                messageMetaDao().findExistingMessageIds(uniqueEntries.map { it.messageId }).toHashSet()
            } else {
                uniqueEntries.chunked(500).flatMapTo(HashSet()) { chunk ->
                    messageMetaDao().findExistingMessageIds(chunk.map { it.messageId })
                }
            }
        val ftsDao = messageFtsDao()
        val metaDao = messageMetaDao()
        for (entry in uniqueEntries) {
            if (existingIds.contains(entry.messageId)) continue
            val docId = ftsDao.insertReturn(MessageFts(entry.content))
            metaDao.insert(
                MessagesMeta(
                    docId,
                    entry.messageId,
                    entry.conversationId,
                    entry.category,
                    entry.userId,
                    entry.createdAt,
                ),
            )
        }
    }
}

private suspend fun FtsDatabase.insertMessageFts4(
    content: String,
    conversationId: String,
    messageId: String,
    category: String,
    userId: String,
    createdAt: Long,
) = withContext(FTS_THREAD) {
    insertFts4Batch(
        listOf(
            FtsIndexEntry(
                content = content,
                conversationId = conversationId,
                messageId = messageId,
                category = category,
                userId = userId,
                createdAt = createdAt,
            ),
        ),
    )
}

fun FtsDatabase.insertOrReplaceMessageFts4(message: Message) {
    val entry = message.toFtsIndexEntry() ?: return
    runBlocking {
        insertMessageFts4(
            content = entry.content,
            conversationId = entry.conversationId,
            messageId = entry.messageId,
            category = entry.category,
            userId = entry.userId,
            createdAt = entry.createdAt,
        )
    }
}

// Only support transcript
fun FtsDatabase.insertFts4(
    content: String,
    conversationId: String,
    messageId: String,
    category: String,
    userId: String,
    createdAt: String,
) = runBlocking {
    insertMessageFts4(
        content,
        conversationId = conversationId,
        messageId = messageId,
        category = category,
        userId = userId,
        createdAt = createdAt.createAtToLong(),
    )
}

fun FtsDatabase.rawSearch(
    content: String,
    cancellationSignal: CancellationSignal,
): List<FtsSearchResult> {
    return try {
        // A maximum of 999 search results are returned
        query(
            FtsQueryGenerated.rawSearch(content),
            cancellationSignal,
        ).use {
            val results = mutableListOf<FtsSearchResult>()
            while (it.moveToNext()) {
                val messageId = it.getStringOrNull(0) ?: continue
                val conversationId = it.getStringOrNull(1) ?: continue
                val userId = it.getStringOrNull(2) ?: continue
                val count = it.getInt(3)
                if (count > 0) {
                    results.add(FtsSearchResult(messageId, conversationId, userId, count))
                }
            }
            return@use results
        }
    } catch (e: Exception) {
        return emptyList()
    }
}
