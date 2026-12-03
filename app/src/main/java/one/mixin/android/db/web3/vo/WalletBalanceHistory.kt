package one.mixin.android.db.web3.vo

import androidx.room3.ColumnInfo
import androidx.room3.Entity

@Entity(
    tableName = "wallet_balance_histories",
    primaryKeys = ["wallet_id", "hour_at"],
)
data class WalletBalanceHistory(
    @ColumnInfo(name = "wallet_id")
    val walletId: String,
    // Epoch millis aligned to the start of the hour
    @ColumnInfo(name = "hour_at")
    val hourAt: Long,
    @ColumnInfo(name = "value_usd")
    val valueUsd: String,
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
