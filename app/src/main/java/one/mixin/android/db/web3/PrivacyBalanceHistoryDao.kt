package one.mixin.android.db.web3

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import one.mixin.android.db.BaseDao
import one.mixin.android.db.web3.vo.PrivacyBalanceHourlyDelta
import one.mixin.android.db.web3.vo.PrivacyBalanceHourlyDelta.Companion.BASELINE_BUCKET
import one.mixin.android.db.web3.vo.PrivacyBalanceSyncState
import java.math.BigDecimal

@Dao
interface PrivacyBalanceHistoryDao : BaseDao<PrivacyBalanceHourlyDelta> {
    @Query("SELECT * FROM privacy_balance_sync_states WHERE user_id = :userId LIMIT 1")
    suspend fun getSyncState(userId: String): PrivacyBalanceSyncState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncState(state: PrivacyBalanceSyncState)

    @Query("SELECT * FROM privacy_balance_hourly_deltas ORDER BY bucket_hour ASC")
    suspend fun allDeltas(): List<PrivacyBalanceHourlyDelta>

    @Query("SELECT * FROM privacy_balance_hourly_deltas WHERE kernel_asset_id IN (:kernelAssetIds)")
    suspend fun deltasByKernelAssets(kernelAssetIds: List<String>): List<PrivacyBalanceHourlyDelta>

    @Query("SELECT * FROM privacy_balance_hourly_deltas WHERE bucket_hour = 0 OR bucket_hour < :cutoffHour")
    suspend fun deltasBeforeOrBaseline(cutoffHour: Long): List<PrivacyBalanceHourlyDelta>

    @Query("DELETE FROM privacy_balance_hourly_deltas WHERE kernel_asset_id = :kernelAssetId AND bucket_hour = :bucketHour")
    suspend fun deleteDelta(kernelAssetId: String, bucketHour: Long)

    @Query("DELETE FROM privacy_balance_hourly_deltas WHERE bucket_hour > 0 AND bucket_hour < :cutoffHour")
    suspend fun deletePositiveBucketsBefore(cutoffHour: Long)

    @Query("DELETE FROM privacy_balance_hourly_deltas")
    suspend fun clearDeltas()

    @Query("DELETE FROM privacy_balance_sync_states")
    suspend fun clearSyncStates()

    @Query("UPDATE privacy_balance_sync_states SET synced_to_hour = :syncedToHour WHERE user_id = :userId")
    suspend fun updateSyncedToHour(userId: String, syncedToHour: Long)

    @Query("UPDATE privacy_balance_sync_states SET last_pruned_at = :prunedAt WHERE user_id = :userId")
    suspend fun updateLastPrunedAt(userId: String, prunedAt: Long)

    @Transaction
    suspend fun clearAll() {
        clearDeltas()
        clearSyncStates()
    }

    @Transaction
    suspend fun applyPageDeltas(
        pageDeltas: Map<Pair<String, Long>, BigDecimal>,
        state: PrivacyBalanceSyncState,
    ) {
        if (pageDeltas.isNotEmpty()) {
            val existingByKey = mutableMapOf<Pair<String, Long>, BigDecimal>()
            val kernelIds = pageDeltas.keys.map { it.first }.distinct()
            for (chunk in kernelIds.chunked(SQLITE_BIND_CHUNK_SIZE)) {
                for (row in deltasByKernelAssets(chunk)) {
                    existingByKey[row.kernelAssetId to row.bucketHour] =
                        row.deltaAmount.toBigDecimalOrNull() ?: BigDecimal.ZERO
                }
            }
            val toUpsert = mutableListOf<PrivacyBalanceHourlyDelta>()
            for ((key, delta) in pageDeltas) {
                if (delta.signum() == 0) continue
                val merged = (existingByKey[key] ?: BigDecimal.ZERO) + delta
                if (merged.signum() == 0) {
                    deleteDelta(key.first, key.second)
                } else {
                    toUpsert.add(
                        PrivacyBalanceHourlyDelta(
                            kernelAssetId = key.first,
                            bucketHour = key.second,
                            deltaAmount = merged.stripTrailingZeros().toPlainString(),
                        ),
                    )
                }
            }
            if (toUpsert.isNotEmpty()) {
                insertListSuspend(toUpsert)
            }
        }
        upsertSyncState(state)
    }

    @Transaction
    suspend fun applyReconcileDeltas(
        diffs: Map<String, BigDecimal>,
        bucketHour: Long,
        userId: String,
    ) {
        if (diffs.isNotEmpty()) {
            val existingByKey = mutableMapOf<Pair<String, Long>, BigDecimal>()
            val kernelIds = diffs.keys.toList()
            for (chunk in kernelIds.chunked(SQLITE_BIND_CHUNK_SIZE)) {
                for (row in deltasByKernelAssets(chunk)) {
                    if (row.bucketHour == bucketHour) {
                        existingByKey[row.kernelAssetId to bucketHour] =
                            row.deltaAmount.toBigDecimalOrNull() ?: BigDecimal.ZERO
                    }
                }
            }
            val toUpsert = mutableListOf<PrivacyBalanceHourlyDelta>()
            for ((kernelAssetId, diff) in diffs) {
                if (diff.signum() == 0) continue
                val merged = (existingByKey[kernelAssetId to bucketHour] ?: BigDecimal.ZERO) + diff
                if (merged.signum() == 0) {
                    deleteDelta(kernelAssetId, bucketHour)
                } else {
                    toUpsert.add(
                        PrivacyBalanceHourlyDelta(
                            kernelAssetId = kernelAssetId,
                            bucketHour = bucketHour,
                            deltaAmount = merged.stripTrailingZeros().toPlainString(),
                        ),
                    )
                }
            }
            if (toUpsert.isNotEmpty()) {
                insertListSuspend(toUpsert)
            }
        }
        updateSyncedToHour(userId, bucketHour)
    }

    @Transaction
    suspend fun foldBefore(
        cutoffHour: Long,
        userId: String,
        prunedAt: Long,
    ) {
        val rows = deltasBeforeOrBaseline(cutoffHour)
        val hasPositiveToFold = rows.any { it.bucketHour > BASELINE_BUCKET }
        if (hasPositiveToFold) {
            val totals = linkedMapOf<String, BigDecimal>()
            for (row in rows) {
                val amount = row.deltaAmount.toBigDecimalOrNull() ?: continue
                totals[row.kernelAssetId] = (totals[row.kernelAssetId] ?: BigDecimal.ZERO) + amount
            }
            deletePositiveBucketsBefore(cutoffHour)
            val baselines = mutableListOf<PrivacyBalanceHourlyDelta>()
            for ((kernelAssetId, total) in totals) {
                if (total.signum() == 0) {
                    deleteDelta(kernelAssetId, BASELINE_BUCKET)
                } else {
                    baselines.add(
                        PrivacyBalanceHourlyDelta(
                            kernelAssetId = kernelAssetId,
                            bucketHour = BASELINE_BUCKET,
                            deltaAmount = total.stripTrailingZeros().toPlainString(),
                        ),
                    )
                }
            }
            if (baselines.isNotEmpty()) {
                insertListSuspend(baselines)
            }
        }
        updateLastPrunedAt(userId, prunedAt)
    }

    companion object {
        private const val SQLITE_BIND_CHUNK_SIZE = 500
    }
}
