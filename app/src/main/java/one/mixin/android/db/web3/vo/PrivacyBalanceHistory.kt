package one.mixin.android.db.web3.vo

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

@Entity(tableName = "privacy_balance_hourly_deltas", primaryKeys = ["kernel_asset_id", "bucket_hour"])
data class PrivacyBalanceHourlyDelta(
    @ColumnInfo(name = "kernel_asset_id")
    val kernelAssetId: String,
    @ColumnInfo(name = "bucket_hour")
    val bucketHour: Long,
    @ColumnInfo(name = "delta_amount")
    val deltaAmount: String,
) {
    companion object {
        const val BASELINE_BUCKET = 0L
    }
}

@Entity(tableName = "privacy_balance_sync_states")
data class PrivacyBalanceSyncState(
    @PrimaryKey
    @ColumnInfo(name = "user_id")
    val userId: String,
    @ColumnInfo(name = "last_sequence")
    val lastSequence: Long,
    @ColumnInfo(name = "anchor_hour")
    val anchorHour: Long,
    @ColumnInfo(name = "synced_to_hour")
    val syncedToHour: Long,
    @ColumnInfo(name = "last_pruned_at")
    val lastPrunedAt: Long,
    @ColumnInfo(name = "completed")
    val completed: Boolean,
)

data class PrivacyAssetMeta(
    @ColumnInfo(name = "asset_id")
    val assetId: String,
    @ColumnInfo(name = "kernel_asset_id")
    val kernelAssetId: String,
    @ColumnInfo(name = "balance")
    val balance: String,
    @ColumnInfo(name = "price_usd")
    val priceUsd: String,
    @ColumnInfo(name = "change_usd")
    val changeUsd: String,
    @ColumnInfo(name = "hidden")
    val hidden: Boolean?,
)

data class OutputAmount(
    @ColumnInfo(name = "asset")
    val asset: String,
    @ColumnInfo(name = "amount")
    val amount: String,
    @ColumnInfo(name = "inscription_hash")
    val inscriptionHash: String? = null,
) {
    val isCollectible: Boolean
        get() = !inscriptionHash.isNullOrBlank()
}
