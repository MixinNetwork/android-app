package one.mixin.android.vo

import androidx.room3.ColumnInfo
import androidx.room3.Entity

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

enum class ReplaceAssetDeltasResult {
    ABORTED,
    UNCHANGED,
    UPDATED,
}

data class PrivacyBalanceSyncState(
    val userId: String,
    val lastSequence: Long,
    val anchorHour: Long,
    val syncedToHour: Long,
    val lastPrunedAt: Long,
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
