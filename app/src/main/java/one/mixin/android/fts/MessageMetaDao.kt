package one.mixin.android.fts

import androidx.room3.Dao
import androidx.room3.Query
import one.mixin.android.db.BaseDao

@Dao
interface MessageMetaDao : BaseDao<MessagesMeta> {
    @Query("DELETE FROM messages_metas WHERE message_id = :messageId")
    fun deleteMessageMetasByMessageId(messageId: String)

    @Query("DELETE FROM messages_metas WHERE message_id IN (:messageIds)")
    fun deleteMessageMetasByMessageIds(messageIds: List<String>)

    @Query("DELETE FROM messages_metas WHERE conversation_id = :conversationId")
    fun deleteMessageMetasByConversationId(conversationId: String): Int

    @Query("SELECT EXISTS (SELECT 1 AS _c1 FROM messages_metas WHERE message_id = :messageId)")
    fun checkMessageMetaExists(messageId: String): Boolean

    @Query("SELECT message_id FROM messages_metas WHERE message_id IN (:messageIds)")
    fun findExistingMessageIds(messageIds: List<String>): List<String>
}
