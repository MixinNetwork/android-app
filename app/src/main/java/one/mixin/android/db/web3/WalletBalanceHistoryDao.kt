package one.mixin.android.db.web3

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import one.mixin.android.db.BaseDao
import one.mixin.android.db.web3.vo.WalletBalanceHistory

@Dao
interface WalletBalanceHistoryDao : BaseDao<WalletBalanceHistory> {

    @Query("SELECT EXISTS(SELECT 1 FROM wallet_balance_histories WHERE wallet_id = :walletId)")
    suspend fun hasHistory(walletId: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM wallet_balance_histories WHERE wallet_id = :walletId AND hour_at = :hourAt)")
    suspend fun hasHistoryAt(walletId: String, hourAt: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreSuspend(history: WalletBalanceHistory)

    @Query("SELECT * FROM wallet_balance_histories WHERE wallet_id IN (:walletIds) ORDER BY hour_at")
    suspend fun histories(walletIds: List<String>): List<WalletBalanceHistory>
}
