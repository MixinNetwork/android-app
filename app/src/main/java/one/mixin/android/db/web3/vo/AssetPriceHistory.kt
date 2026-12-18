package one.mixin.android.db.web3.vo

import androidx.room3.ColumnInfo
import androidx.room3.Entity

@Entity(tableName = "asset_price_histories", primaryKeys = ["asset_id", "granularity", "bucket_at"])
data class AssetPriceHistory(
    @ColumnInfo(name = "asset_id")
    val assetId: String,
    @ColumnInfo(name = "granularity")
    val granularity: Int,
    @ColumnInfo(name = "bucket_at")
    val bucketAt: Long,
    @ColumnInfo(name = "price_usd")
    val priceUsd: String,
) {
    companion object {
        const val GRANULARITY_HOURLY = 1
        const val GRANULARITY_HOUR_6 = 2
        const val GRANULARITY_DAILY = 3
        const val GRANULARITY_WEEKLY = 4
        const val GRANULARITY_ALL = 5
    }
}

data class AssetPriceSyncState(
    val assetId: String,
    val hourlySyncedTo: Long,
    val hour6SyncedTo: Long,
    val dailySyncedTo: Long,
    val weeklySyncedTo: Long,
    val allSyncedTo: Long = 0L,
    val allSyncedFrom: Long = 0L,
)

data class AssetBalance(
    @ColumnInfo(name = "asset_id")
    val assetId: String,
    @ColumnInfo(name = "balance")
    val balance: String,
    @ColumnInfo(name = "price_usd")
    val priceUsd: String,
    @ColumnInfo(name = "change_usd")
    val changeUsd: String,
)
