package one.mixin.android.db

import androidx.room3.Dao
import androidx.room3.Query
import one.mixin.android.extension.nowInUtc
import one.mixin.android.vo.Property

@Dao
interface PropertyDao : BaseDao<Property> {
    @Query("SELECT * FROM properties WHERE `key` = :key")
    suspend fun findByKey(key: String): Property?

    @Query("SELECT value FROM properties WHERE `key` = :key")
    suspend fun findValueByKey(key: String): String?

    @Query("SELECT value FROM properties WHERE `key` = :key")
    fun findValueByKeySync(key: String): String?

    @Query("UPDATE properties SET value = :value, updated_at = :updatedAt WHERE `key` = :key")
    suspend fun updateValueByKey(
        key: String,
        value: String,
        updatedAt: String = nowInUtc(),
    )

    @Query("DELETE FROM properties WHERE `key` = :key")
    suspend fun deletePropertyByKey(key: String)
}
