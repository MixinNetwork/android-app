package one.mixin.android.db.web3

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import one.mixin.android.db.BaseDao
import one.mixin.android.db.web3.vo.AssetPriceHistory
import one.mixin.android.db.web3.vo.AssetPriceSyncState
import one.mixin.android.extension.nowInUtc
import one.mixin.android.vo.Property

@Dao
interface AssetPriceHistoryDao : BaseDao<AssetPriceHistory> {
    @Query("SELECT value FROM properties WHERE `key` = :key AND typeof(value) = 'text'")
    suspend fun priceCacheVersion(key: String): String?

    @Query("DELETE FROM asset_price_histories")
    suspend fun clearPrices()

    @Query("DELETE FROM properties WHERE `key` GLOB 'asset_price_sync_state:*'")
    suspend fun clearPriceSyncStates()

    @Transaction
    suspend fun ensurePriceCacheVersion() {
        if (priceCacheVersion(CACHE_VERSION_KEY) == CACHE_VERSION) return
        clearPrices()
        clearPriceSyncStates()
        upsertProperty(Property(CACHE_VERSION_KEY, CACHE_VERSION, nowInUtc()))
    }

    @Query("SELECT * FROM properties WHERE `key` IN (:keys)")
    suspend fun findPropertiesByKeys(keys: List<String>): List<Property>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProperty(property: Property)

    suspend fun syncStates(assetIds: List<String>): List<AssetPriceSyncState> {
        if (assetIds.isEmpty()) return emptyList()
        val keys = assetIds.map(::syncStateKey)
        return findPropertiesByKeys(keys).mapNotNull(::decodeSyncState)
    }

    suspend fun upsertSyncState(state: AssetPriceSyncState) {
        upsertProperty(
            Property(
                key = syncStateKey(state.assetId),
                value = encodeSyncState(state),
                updatedAt = nowInUtc(),
            ),
        )
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreListSuspend(items: List<AssetPriceHistory>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    override suspend fun upsertList(obj: List<AssetPriceHistory>)

    @Query("SELECT * FROM asset_price_histories WHERE asset_id IN (:assetIds) AND bucket_at IN (:buckets)")
    suspend fun pricesAtBuckets(assetIds: List<String>, buckets: List<Long>): List<AssetPriceHistory>

    @Query("SELECT EXISTS(SELECT 1 FROM asset_price_histories WHERE asset_id = :assetId AND granularity = :granularity)")
    suspend fun hasPrices(assetId: String, granularity: Int): Boolean

    @Query("SELECT * FROM asset_price_histories WHERE asset_id IN (:assetIds) AND granularity = :granularity AND bucket_at >= :fromBucket ORDER BY bucket_at ASC")
    suspend fun pricesSince(assetIds: List<String>, granularity: Int, fromBucket: Long): List<AssetPriceHistory>

    @Query("DELETE FROM asset_price_histories WHERE asset_id = :assetId AND granularity = :granularity AND bucket_at < :cutoffBucket")
    suspend fun pruneBefore(assetId: String, granularity: Int, cutoffBucket: Long)

    @Query("DELETE FROM asset_price_histories WHERE asset_id = :assetId AND granularity = :granularity")
    suspend fun clearGranularity(assetId: String, granularity: Int)

    @Transaction
    suspend fun saveSyncResult(
        assetId: String,
        clearGranularities: Set<Int> = emptySet(),
        upsertItems: List<AssetPriceHistory> = emptyList(),
        insertIgnoreItems: List<AssetPriceHistory> = emptyList(),
        pruneCutoffs: Map<Int, Long> = emptyMap(),
        syncState: AssetPriceSyncState,
    ) {
        for (granularity in clearGranularities) {
            clearGranularity(assetId, granularity)
        }
        if (insertIgnoreItems.isNotEmpty()) {
            insertIgnoreListSuspend(insertIgnoreItems)
        }
        if (upsertItems.isNotEmpty()) {
            upsertList(upsertItems)
        }
        for ((granularity, cutoff) in pruneCutoffs) {
            pruneBefore(assetId, granularity, cutoff)
        }
        upsertSyncState(syncState)
    }

    companion object {
        private const val CACHE_VERSION_KEY = "asset_price_cache_version"
        private const val CACHE_VERSION = "2"
        private const val SYNC_STATE_KEY_PREFIX = "asset_price_sync_state:"

        private fun syncStateKey(assetId: String): String = "$SYNC_STATE_KEY_PREFIX$assetId"

        private fun encodeSyncState(state: AssetPriceSyncState): String =
            "${state.hourlySyncedTo},${state.hour6SyncedTo},${state.dailySyncedTo},${state.weeklySyncedTo},${state.allSyncedTo},${state.allSyncedFrom}"

        private fun decodeSyncState(property: Property): AssetPriceSyncState? {
            if (!property.key.startsWith(SYNC_STATE_KEY_PREFIX)) return null
            val assetId = property.key.removePrefix(SYNC_STATE_KEY_PREFIX)
            val parts = property.value.split(',')
            if (parts.size !in 4..6) return null
            return AssetPriceSyncState(
                assetId = assetId,
                hourlySyncedTo = parts[0].toLongOrNull() ?: return null,
                hour6SyncedTo = parts[1].toLongOrNull() ?: return null,
                dailySyncedTo = parts[2].toLongOrNull() ?: return null,
                weeklySyncedTo = parts[3].toLongOrNull() ?: return null,
                allSyncedTo = if (parts.size >= 5) parts[4].toLongOrNull() ?: return null else 0L,
                allSyncedFrom = if (parts.size >= 6) parts[5].toLongOrNull() ?: return null else 0L,
            )
        }
    }
}
