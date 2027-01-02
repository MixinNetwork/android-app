package one.mixin.android.db

import androidx.lifecycle.LiveData
import androidx.paging.PagingSource
import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.RoomWarnings
import one.mixin.android.db.contants.TRANSCRIPTS
import one.mixin.android.vo.Conversation
import one.mixin.android.vo.ConversationItem
import one.mixin.android.vo.ConversationMinimal
import one.mixin.android.vo.ConversationStorageUsage
import one.mixin.android.vo.GroupInfo
import one.mixin.android.vo.GroupMinimal
import one.mixin.android.vo.ParticipantSessionMinimal

@Dao
@SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
interface ConversationDao : BaseDao<Conversation> {
    companion object {
        const val FILTER_CONTACTS = "c.category = 'CONTACT' AND ou.relationship = 'FRIEND' AND ou.app_id IS NULL"
        const val FILTER_GROUPS = "c.category = 'GROUP'"
        const val FILTER_BOTS = "c.category = 'CONTACT' AND ou.app_id IS NOT NULL"
        const val FILTER_STRANGERS = "c.category = 'CONTACT' AND ou.relationship = 'STRANGER' AND ou.app_id IS NULL"

        const val PREFIX_CONVERSATION_ITEM =
            """
            SELECT c.conversation_id AS conversationId, c.icon_url AS groupIconUrl, c.category AS category,
            c.name AS groupName, c.status AS status, c.last_read_message_id AS lastReadMessageId,
            c.unseen_message_count AS unseenMessageCount, c.owner_id AS ownerId, c.pin_time AS pinTime, c.mute_until AS muteUntil,
            ou.avatar_url AS avatarUrl, ou.full_name AS name, ou.is_verified AS ownerVerified,
            ou.identity_number AS ownerIdentityNumber, ou.mute_until AS ownerMuteUntil, ou.app_id AS appId,
            m.content AS content, m.category AS contentType, m.created_at AS createdAt, 
            m.user_id AS senderId, m.action AS actionName, m.status AS messageStatus,
            mu.full_name AS senderFullName,
            pu.full_name AS participantFullName, pu.user_id AS participantUserId,
            (SELECT count(1) FROM message_mentions me WHERE me.conversation_id = c.conversation_id AND me.has_read = 0) as mentionCount,  
            mm.mentions AS mentions, ou.membership AS membership, c.expire_in AS expireIn
            FROM conversations c
            INNER JOIN users ou ON ou.user_id = c.owner_id
            LEFT JOIN messages m ON c.last_message_id = m.id
            LEFT JOIN message_mentions mm ON mm.message_id = m.id
            LEFT JOIN users mu ON mu.user_id = m.user_id
            LEFT JOIN users pu ON pu.user_id = m.participant_id 
            """
    }

    // Read SQL
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """$PREFIX_CONVERSATION_ITEM
        WHERE c.category IN ('CONTACT', 'GROUP')
        ORDER BY c.pin_time DESC, c.last_message_created_at DESC
        """,
    )
    fun conversationList(): PagingSource<Int, ConversationItem>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT c.conversation_id AS conversationId, c.icon_url AS groupIconUrl, c.category AS category,
        c.name AS groupName, c.owner_id AS ownerId, ou.avatar_url AS avatarUrl, ou.full_name AS name, 
        ou.is_verified AS ownerVerified, ou.identity_number AS ownerIdentityNumber, ou.app_id AS appId,
        m.content AS content, m.category AS contentType, m.status AS messageStatus, ou.membership AS membership 
        FROM conversations c
        INNER JOIN users ou ON ou.user_id = c.owner_id
        LEFT JOIN messages m ON c.last_message_id = m.id
        LEFT JOIN message_mentions mm ON mm.message_id = m.id
        LEFT JOIN users mu ON mu.user_id = m.user_id
        LEFT JOIN snapshots s ON s.snapshot_id = m.snapshot_id
        LEFT JOIN users pu ON pu.user_id = m.participant_id 
        WHERE c.category IN ('CONTACT', 'GROUP')
        AND c.status = 2
        ORDER BY c.pin_time DESC, c.last_message_created_at DESC
        """,
    )
    suspend fun successConversationList(): List<ConversationMinimal>

    @Query("SELECT c.* FROM conversations c WHERE c.conversation_id = :conversationId")
    fun getConversationById(conversationId: String): LiveData<Conversation?>

    @Query("SELECT COUNT(p.user_id) as count, c.name, c.icon_url, EXISTS(SELECT 1 FROM participants WHERE conversation_id = :conversationId AND user_id = :userId) AS is_exist FROM participants p INNER JOIN conversations c ON p.conversation_id = c.conversation_id WHERE c.conversation_id = :conversationId")
    fun getConversationInfoById(
        conversationId: String,
        userId: String,
    ): LiveData<GroupInfo?>

    @Query("SELECT c.* FROM conversations c WHERE c.rowid > :rowId AND conversation_id IN (:conversationIds) ORDER BY c.rowid ASC LIMIT :limit")
    fun getConversationsByLimitAndRowId(
        limit: Int,
        rowId: Long,
        conversationIds: Collection<String>,
    ): List<Conversation>

    @Query("SELECT c.* FROM conversations c WHERE c.rowid > :rowId ORDER BY c.rowid ASC LIMIT :limit")
    fun getConversationsByLimitAndRowId(
        limit: Int,
        rowId: Long,
    ): List<Conversation>

    @Query("SELECT rowid FROM conversations WHERE conversation_id = :conversationId")
    fun getConversationRowId(conversationId: String): Long?

    @Query("SELECT unseen_message_count FROM conversations WHERE conversation_id = :conversationId")
    suspend fun indexUnread(conversationId: String): Int?

    @Query("SELECT c.* FROM conversations c WHERE c.conversation_id = :conversationId")
    fun findConversationById(conversationId: String): Conversation?

    @Query("SELECT c.* FROM conversations c WHERE c.conversation_id = :conversationId")
    suspend fun getConversationByIdSuspend(conversationId: String): Conversation?

    @Query("SELECT name FROM conversations WHERE conversation_id = :conversationId")
    suspend fun getConversationNameById(conversationId: String): String?

    @Query("SELECT c.draft FROM conversations c WHERE c.conversation_id = :conversationId")
    suspend fun getConversationDraftById(conversationId: String): String?

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT c.conversation_id AS conversationId, c.icon_url AS groupIconUrl, c.category AS category, " +
            "c.name AS groupName, c.status AS status, c.last_read_message_id AS lastReadMessageId, " +
            "c.unseen_message_count AS unseenMessageCount, c.owner_id AS ownerId, c.pin_time AS pinTime, c.mute_until AS muteUntil, " +
            "ou.avatar_url AS avatarUrl, ou.full_name AS name, ou.is_verified AS ownerVerified, " +
            "ou.identity_number AS ownerIdentityNumber, ou.mute_until AS ownerMuteUntil " +
            "FROM conversations c " +
            "INNER JOIN users ou ON ou.user_id = c.owner_id " +
            "WHERE c.conversation_id = :conversationId",
    )
    fun getConversationItem(conversationId: String): ConversationItem?

    @Query("SELECT icon_url FROM conversations WHERE conversation_id = :conversationId")
    fun getGroupIconUrl(conversationId: String): String?

    @Query(
        """
        SELECT c.conversation_id, c.owner_id, c.category, c.icon_url, c.name, u.identity_number,u.full_name, u.avatar_url, u.is_verified,
        (SELECT sum(m.media_size) FROM messages m WHERE m.conversation_id = c.conversation_id AND m.category IN ($TRANSCRIPTS)) AS transcript_size
        FROM conversations c INNER JOIN users u ON u.user_id = c.owner_id WHERE c.category IS NOT NULL 
        """,
    )
    suspend fun getConversationStorageUsage(): List<ConversationStorageUsage>

    @Query(
        """SELECT c.conversation_id, u.app_id, a.capabilities FROM conversations c
        INNER JOIN users u ON c.owner_id = u.user_id
        LEFT JOIN participants p ON p.conversation_id = c.conversation_id
        LEFT JOIN apps a ON a.app_id = u.app_id
        WHERE p.user_id = :userId
        """,
    )
    fun getConversationsByUserId(userId: String): List<ParticipantSessionMinimal>

    @Query("SELECT conversation_id FROM conversations")
    fun getAllConversationId(): List<String>

    @Query("SELECT announcement FROM conversations WHERE conversation_id = :conversationId ")
    suspend fun getAnnouncementByConversationId(conversationId: String): String?

    @Query(
        """
        SELECT sum(unseen_message_count) FROM conversations
        """,
    )
    fun observeAllConversationUnread(): LiveData<Int?>

    @Query(
        """
        SELECT unseen_message_count FROM conversations WHERE conversation_id NOT IN (SELECT conversation_id FROM circle_conversations WHERE circle_id = :circleId)
        AND unseen_message_count > 0 LIMIT 1
        """,
    )
    fun hasUnreadMessage(circleId: String): LiveData<Int?>

    @Query("SELECT count(1) FROM conversations c WHERE c.category IN ('CONTACT', 'GROUP') AND c.unseen_message_count > 0")
    fun observeUnseenCount(): LiveData<Int>

    @Query("SELECT count(1) FROM conversations c INNER JOIN users ou ON ou.user_id = c.owner_id WHERE $FILTER_CONTACTS AND c.unseen_message_count > 0")
    fun observeContactsUnseenCount(): LiveData<Int>

    @Query("SELECT count(1) FROM conversations c INNER JOIN users ou ON ou.user_id = c.owner_id WHERE $FILTER_GROUPS AND c.unseen_message_count > 0")
    fun observeGroupsUnseenCount(): LiveData<Int>

    @Query("SELECT count(1) FROM conversations c INNER JOIN users ou ON ou.user_id = c.owner_id WHERE $FILTER_BOTS AND c.unseen_message_count > 0")
    fun observeBotsUnseenCount(): LiveData<Int>

    @Query("SELECT count(1) FROM conversations c INNER JOIN users ou ON ou.user_id = c.owner_id WHERE $FILTER_STRANGERS AND c.unseen_message_count > 0")
    fun observeStrangersUnseenCount(): LiveData<Int>

    @Query("SELECT count(1) FROM conversations c INNER JOIN users ou ON ou.user_id = c.owner_id WHERE c.category IS NOT NULL AND c.unseen_message_count > 0 AND c.conversation_id IN (SELECT conversation_id FROM circle_conversations WHERE circle_id = :circleId)")
    fun observeCircleUnseenCount(circleId: String): LiveData<Int>

    @Query(
        """
        SELECT
            COALESCE(SUM(CASE WHEN c.category IN ('CONTACT', 'GROUP') THEN 1 ELSE 0 END), 0) AS allCount,
            COALESCE(SUM(CASE WHEN $FILTER_CONTACTS THEN 1 ELSE 0 END), 0) AS contactsCount,
            COALESCE(SUM(CASE WHEN $FILTER_GROUPS AND ou.user_id IS NOT NULL THEN 1 ELSE 0 END), 0) AS groupsCount,
            COALESCE(SUM(CASE WHEN $FILTER_BOTS THEN 1 ELSE 0 END), 0) AS botsCount,
            COALESCE(SUM(CASE WHEN $FILTER_STRANGERS THEN 1 ELSE 0 END), 0) AS strangersCount
        FROM conversations c
        LEFT JOIN users ou ON ou.user_id = c.owner_id
        WHERE c.unseen_message_count > 0
        """,
    )
    fun observeHomeUnseenCounts(): LiveData<HomeUnseenCounts>

    @Query(
        """
        SELECT cc.circle_id AS circleId, COUNT(1) AS count
        FROM circle_conversations cc
        INNER JOIN conversations c ON cc.conversation_id = c.conversation_id
        INNER JOIN users ou ON ou.user_id = c.owner_id
        WHERE c.category IS NOT NULL AND c.unseen_message_count > 0
        GROUP BY cc.circle_id
        """,
    )
    fun observeCircleUnseenCounts(): LiveData<List<CircleUnseenCount>>

    // Update SQL
    @Query("UPDATE conversations SET code_url = :codeUrl WHERE conversation_id = :conversationId")
    suspend fun updateCodeUrl(
        conversationId: String,
        codeUrl: String,
    )

    @Query("UPDATE conversations SET status = :status WHERE conversation_id = :conversationId")
    fun updateConversationStatusById(
        conversationId: String,
        status: Int,
    )

    @Query("UPDATE conversations SET expire_in = :expireIn WHERE conversation_id = :conversationId")
    fun updateConversationExpireInById(
        conversationId: String,
        expireIn: Long?,
    )

    @Query("UPDATE conversations SET pin_time = :pinTime WHERE conversation_id = :conversationId")
    suspend fun updateConversationPinTimeById(
        conversationId: String,
        pinTime: String?,
    )

    @Query(
        "UPDATE conversations SET owner_id = :ownerId, category = :category, name = :name, announcement = :announcement, " +
            "icon_url = CASE WHEN :iconUrl != '' THEN :iconUrl WHEN icon_url LIKE 'http://%' OR icon_url LIKE 'https://%' THEN NULL ELSE icon_url END, " +
            "mute_until = :muteUntil, created_at = :createdAt, expire_in = :expireIn, status = :status WHERE conversation_id = :conversationId",
    )
    fun updateConversation(
        conversationId: String,
        ownerId: String,
        category: String,
        name: String,
        iconUrl: String?,
        announcement: String?,
        muteUntil: String?,
        createdAt: String,
        expireIn: Long?,
        status: Int,
    )

    @Query("UPDATE conversations SET announcement = :announcement WHERE conversation_id = :conversationId")
    suspend fun updateConversationAnnouncement(
        conversationId: String,
        announcement: String,
    )

    @Query("UPDATE conversations SET expire_in = :expireIn WHERE conversation_id = :conversationId")
    suspend fun updateConversationExpireIn(
        conversationId: String,
        expireIn: Long?,
    )

    @Query("UPDATE conversations SET mute_until = :muteUntil WHERE conversation_id = :conversationId")
    suspend fun updateGroupMuteUntilSuspend(
        conversationId: String,
        muteUntil: String,
    )

    @Query("UPDATE conversations SET mute_until = :muteUntil WHERE conversation_id = :conversationId")
    fun updateGroupMuteUntil(
        conversationId: String,
        muteUntil: String,
    )

    @Query("UPDATE conversations SET icon_url = :iconUrl WHERE conversation_id = :conversationId AND (icon_url IS NULL OR (icon_url NOT LIKE 'http://%' AND icon_url NOT LIKE 'https://%'))")
    fun updateGeneratedGroupIconUrl(
        conversationId: String,
        iconUrl: String,
    )

    @Query("UPDATE conversations SET draft = :text WHERE conversation_id = :conversationId AND draft IS NOT :text")
    suspend fun saveDraft(
        conversationId: String,
        text: String,
    )

    // Force refresh of conversation table without changing the data
    @Query("UPDATE conversations SET last_message_id = :lastMessageId WHERE conversation_id = :conversationId AND last_message_id = :lastMessageId")
    fun forceRefreshConversationsByLastMessageId(
        conversationId: String,
        lastMessageId: String,
    )

    @Query("UPDATE conversations SET last_message_id = (select id from messages where conversation_id = :conversationId ORDER BY created_at DESC limit 1) WHERE conversation_id =:conversationId")
    fun refreshLastMessageId(conversationId: String)

    @Query("UPDATE conversations SET last_message_id = (select id from messages where conversation_id = :conversationId ORDER BY created_at DESC limit 1) WHERE conversation_id =:conversationId AND last_message_id =:messageId")
    fun refreshLastMessageId(
        conversationId: String,
        messageId: String,
    )

    @Query("UPDATE conversations SET last_message_id = :id, last_message_created_at = :createdAt  WHERE conversation_id = :conversationId AND (last_message_created_at ISNULL OR :createdAt >= last_message_created_at)")
    fun updateLastMessageId(
        id: String,
        createdAt: String,
        conversationId: String,
    )

    // Delete SQL
    @Query("DELETE FROM conversations WHERE conversation_id = :conversationId")
    suspend fun deleteConversationById(conversationId: String)

    @Query("DELETE FROM conversations WHERE conversation_id = :conversationId")
    fun deleteConversationByConversationId(conversationId: String)

    @Query(
        """
        SELECT c.conversation_id AS conversationId, c.icon_url AS groupIconUrl, c.name AS groupName, (SELECT count(user_id) from participants where conversation_id = c.conversation_id) AS memberCount
        FROM participants p
        INNER JOIN conversations c ON c.conversation_id = p.conversation_id
        WHERE p.user_id IN (:selfId, :userId)
        AND c.status = 2
        AND c.category = 'GROUP'
        group by c.conversation_id
        HAVING count(p.user_id) = 2
        ORDER BY c.last_message_created_at DESC
        """,
    )
    suspend fun findSameConversations(
        selfId: String,
        userId: String,
    ): List<GroupMinimal>

    @Query("SELECT count(1) FROM conversations")
    fun countConversations(): Long

    @Query("SELECT count(1) FROM conversations WHERE rowid > :rowId")
    fun countConversations(rowId: Long): Long
}

data class HomeUnseenCounts(
    val allCount: Int = 0,
    val contactsCount: Int = 0,
    val groupsCount: Int = 0,
    val botsCount: Int = 0,
    val strangersCount: Int = 0,
)

data class CircleUnseenCount(
    val circleId: String,
    val count: Int,
)
