package one.mixin.android.db

import androidx.room3.Delete
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Update
import androidx.room3.Upsert

interface BaseDao<T> {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSuspend(vararg obj: T)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertListSuspend(obj: List<T>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg obj: T)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIgnore(vararg obj: T)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIgnoreReturn(obj: T): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertReturn(obj: T): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertList(obj: List<T>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIgnoreList(obj: List<T>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIgnoreListReturn(obj: List<T>): List<Long>

    @Update(onConflict = OnConflictStrategy.REPLACE)
    fun update(vararg obj: T)

    @Update(onConflict = OnConflictStrategy.REPLACE)
    fun updateList(obj: List<T>)

    @Delete
    fun delete(vararg obj: T)

    @Delete
    fun deleteList(obj: List<T>)

    @Upsert
    fun upsert(entity: T)

    @Upsert
    suspend fun upsertSuspend(entity: T)

    @Upsert
    suspend fun upsertList(obj: List<T>)

    companion object {
        const val ESCAPE_SUFFIX = " ESCAPE '\\'"
    }
}
