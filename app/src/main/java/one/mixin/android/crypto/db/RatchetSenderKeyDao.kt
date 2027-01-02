package one.mixin.android.crypto.db

import androidx.room3.Dao
import androidx.room3.Query
import one.mixin.android.crypto.vo.RatchetSenderKey
import one.mixin.android.db.BaseDao

@Dao
interface RatchetSenderKeyDao : BaseDao<RatchetSenderKey> {
    @Query("SELECT * FROM ratchet_sender_keys WHERE group_id = :groupId AND sender_id = :senderId")
    fun getRatchetSenderKey(
        groupId: String,
        senderId: String,
    ): RatchetSenderKey?

    @Query("SELECT * FROM ratchet_sender_keys")
    fun getAll(): List<RatchetSenderKey>

    @Query("DELETE FROM ratchet_sender_keys WHERE group_id = :groupId AND sender_id = :senderId")
    fun delete(
        groupId: String,
        senderId: String,
    )
}
