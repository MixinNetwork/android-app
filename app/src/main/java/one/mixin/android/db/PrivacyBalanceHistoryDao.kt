package one.mixin.android.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import one.mixin.android.extension.nowInUtc
import one.mixin.android.vo.PrivacyBalanceHourlyDelta
import one.mixin.android.vo.PrivacyBalanceHourlyDelta.Companion.BASELINE_BUCKET
import one.mixin.android.vo.PrivacyBalanceSyncState
import one.mixin.android.vo.Property
import one.mixin.android.vo.ReplaceAssetDeltasResult
import java.math.BigDecimal

@Dao
interface PrivacyBalanceHistoryDao : BaseDao<PrivacyBalanceHourlyDelta> {
    @Query("SELECT value FROM properties WHERE `key` = :key LIMIT 1")
    suspend fun findPropertyValue(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProperty(property: Property)

    suspend fun needsHistoryVersionReset(): Boolean =
        findPropertyValue(HISTORY_VERSION_KEY) != HISTORY_VERSION

    @Transaction
    suspend fun ensureHistoryVersion() {
        if (!needsHistoryVersionReset()) return
        clearDeltas()
        clearSyncStates()
        upsertProperty(
            Property(
                key = HISTORY_VERSION_KEY,
                value = HISTORY_VERSION,
                updatedAt = nowInUtc(),
            ),
        )
    }

    suspend fun getSyncState(userId: String): PrivacyBalanceSyncState? {
        val raw = findPropertyValue(syncStateKey(userId)) ?: return null
        return decodeSyncState(userId, raw)
    }

    suspend fun upsertSyncState(state: PrivacyBalanceSyncState) {
        upsertProperty(
            Property(
                key = syncStateKey(state.userId),
                value = encodeSyncState(state),
                updatedAt = nowInUtc(),
            ),
        )
    }

    @Query("SELECT * FROM privacy_balance_hourly_deltas ORDER BY bucket_hour ASC")
    suspend fun allDeltas(): List<PrivacyBalanceHourlyDelta>

    @Query("SELECT * FROM privacy_balance_hourly_deltas WHERE kernel_asset_id IN (:kernelAssetIds)")
    suspend fun deltasByKernelAssets(kernelAssetIds: List<String>): List<PrivacyBalanceHourlyDelta>

    @Query("SELECT * FROM privacy_balance_hourly_deltas WHERE bucket_hour = 0 OR bucket_hour < :cutoffHour")
    suspend fun deltasBeforeOrBaseline(cutoffHour: Long): List<PrivacyBalanceHourlyDelta>

    @Query("DELETE FROM privacy_balance_hourly_deltas WHERE kernel_asset_id = :kernelAssetId AND bucket_hour = :bucketHour")
    suspend fun deleteDelta(kernelAssetId: String, bucketHour: Long)

    @Query("DELETE FROM privacy_balance_hourly_deltas WHERE kernel_asset_id = :kernelAssetId")
    suspend fun deleteDeltasByKernelAsset(kernelAssetId: String)

    @Query("DELETE FROM privacy_balance_hourly_deltas WHERE bucket_hour > 0 AND bucket_hour < :cutoffHour")
    suspend fun deletePositiveBucketsBefore(cutoffHour: Long)

    @Query("DELETE FROM privacy_balance_hourly_deltas")
    suspend fun clearDeltas()

    @Query("DELETE FROM properties WHERE `key` GLOB 'privacy_balance_sync_state:*'")
    suspend fun clearSyncStates()

    suspend fun updateSyncedToHour(userId: String, syncedToHour: Long) {
        val current = getSyncState(userId) ?: return
        upsertSyncState(current.copy(syncedToHour = syncedToHour))
    }

    suspend fun updateLastPrunedAt(userId: String, prunedAt: Long) {
        val current = getSyncState(userId) ?: return
        upsertSyncState(current.copy(lastPrunedAt = prunedAt))
    }

    @Transaction
    suspend fun clearAll() {
        clearDeltas()
        clearSyncStates()
    }

    @Transaction
    suspend fun applyPageDeltas(
        pageDeltas: Map<Pair<String, Long>, BigDecimal>,
        expectedLastSequence: Long,
        state: PrivacyBalanceSyncState,
    ): Boolean {
        val stored = getSyncState(state.userId)
        val currentLastSequence = stored?.lastSequence ?: -1L
        if (currentLastSequence != expectedLastSequence || state.lastSequence < currentLastSequence) {
            return false
        }
        if (stored == null) {
            clearDeltas()
        }
        if (pageDeltas.isNotEmpty()) {
            if (state.lastSequence <= currentLastSequence) {
                return false
            }
            mergeDeltas(pageDeltas)
        }
        upsertSyncState(state)
        return true
    }

    @Transaction
    suspend fun replaceAssetDeltas(
        kernelAssetId: String,
        deltas: Map<Pair<String, Long>, BigDecimal>,
        syncedToHour: Long,
        userId: String,
        expectedLastSequence: Long,
    ): ReplaceAssetDeltasResult {
        val current = getSyncState(userId)
        if (current == null || current.lastSequence != expectedLastSequence) {
            return ReplaceAssetDeltasResult.ABORTED
        }
        val existingByBucket = linkedMapOf<Long, BigDecimal>()
        for (row in deltasByKernelAssets(listOf(kernelAssetId))) {
            val amount = row.deltaAmount.toBigDecimalOrNull()?.takeIf { it.signum() != 0 } ?: continue
            existingByBucket[row.bucketHour] = amount
        }
        val targetByBucket = linkedMapOf<Long, BigDecimal>()
        for ((key, delta) in deltas) {
            if (key.first != kernelAssetId || delta.signum() == 0) continue
            targetByBucket[key.second] = (targetByBucket[key.second] ?: BigDecimal.ZERO) + delta
        }
        targetByBucket.entries.removeAll { it.value.signum() == 0 }

        val nextSyncedToHour = maxOf(current.syncedToHour, syncedToHour)
        val sameDeltas = existingByBucket.size == targetByBucket.size &&
            existingByBucket.all { (hour, amount) -> targetByBucket[hour]?.compareTo(amount) == 0 }
        if (sameDeltas) {
            if (nextSyncedToHour != current.syncedToHour) {
                upsertSyncState(current.copy(syncedToHour = nextSyncedToHour))
            }
            return ReplaceAssetDeltasResult.UNCHANGED
        }
        deleteDeltasByKernelAsset(kernelAssetId)
        val rows = targetByBucket.entries
            .sortedBy { it.key }
            .map { (bucketHour, amount) ->
                PrivacyBalanceHourlyDelta(
                    kernelAssetId = kernelAssetId,
                    bucketHour = bucketHour,
                    deltaAmount = amount.stripTrailingZeros().toPlainString(),
                )
            }
        if (rows.isNotEmpty()) {
            insertListSuspend(rows)
        }
        upsertSyncState(current.copy(syncedToHour = nextSyncedToHour))
        return ReplaceAssetDeltasResult.UPDATED
    }

    private suspend fun mergeDeltas(deltas: Map<Pair<String, Long>, BigDecimal>) {
        if (deltas.isEmpty()) return
        val existingByKey = mutableMapOf<Pair<String, Long>, BigDecimal>()
        val kernelIds = deltas.keys.map { it.first }.distinct()
        for (chunk in kernelIds.chunked(SQLITE_BIND_CHUNK_SIZE)) {
            for (row in deltasByKernelAssets(chunk)) {
                existingByKey[row.kernelAssetId to row.bucketHour] =
                    row.deltaAmount.toBigDecimalOrNull() ?: BigDecimal.ZERO
            }
        }
        val toUpsert = mutableListOf<PrivacyBalanceHourlyDelta>()
        for ((key, delta) in deltas) {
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
        private const val SYNC_STATE_KEY_PREFIX = "privacy_balance_sync_state:"
        internal const val HISTORY_VERSION_KEY = "privacy_balance_history_version"
        internal const val HISTORY_VERSION = "2"

        private fun syncStateKey(userId: String): String = "$SYNC_STATE_KEY_PREFIX$userId"

        private fun encodeSyncState(state: PrivacyBalanceSyncState): String =
            "${state.lastSequence},${state.anchorHour},${state.syncedToHour},${state.lastPrunedAt},${if (state.completed) 1 else 0}"

        private fun decodeSyncState(userId: String, raw: String): PrivacyBalanceSyncState? {
            val parts = raw.split(',')
            if (parts.size != 5) return null
            return PrivacyBalanceSyncState(
                userId = userId,
                lastSequence = parts[0].toLongOrNull() ?: return null,
                anchorHour = parts[1].toLongOrNull() ?: return null,
                syncedToHour = parts[2].toLongOrNull() ?: return null,
                lastPrunedAt = parts[3].toLongOrNull() ?: return null,
                completed = parts[4] == "1",
            )
        }
    }
}
