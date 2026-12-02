package one.mixin.android.api.response.perps

import android.os.Parcelable
import androidx.compose.runtime.Immutable
import androidx.room3.ColumnInfo
import com.google.gson.annotations.SerializedName
import kotlinx.parcelize.Parcelize

@Immutable
@Parcelize
data class PerpsPositionItem(
    @SerializedName("position_id")
    @ColumnInfo(name = "position_id")
    val positionId: String,
    @SerializedName(value = "market_id")
    @ColumnInfo(name = "market_id")
    val marketId: String,
    @SerializedName("side")
    @ColumnInfo(name = "side")
    val side: String,
    @SerializedName("quantity")
    @ColumnInfo(name = "quantity")
    val quantity: String,
    @SerializedName("entry_price")
    @ColumnInfo(name = "entry_price")
    val entryPrice: String,
    @SerializedName("leverage")
    @ColumnInfo(name = "leverage")
    val leverage: Int,
    @SerializedName("settle_asset_id")
    @ColumnInfo(name = "settle_asset_id")
    val settleAssetId: String? = null,
    @SerializedName("bot_id")
    @ColumnInfo(name = "bot_id")
    val botId: String? = null,
    @SerializedName("margin")
    @ColumnInfo(name = "margin")
    val margin: String? = null,
    @SerializedName("open_pay_amount")
    @ColumnInfo(name = "open_pay_amount")
    val openPayAmount: String? = null,
    @SerializedName("open_pay_asset_id")
    @ColumnInfo(name = "open_pay_asset_id")
    val openPayAssetId: String? = null,
    @SerializedName("take_profit_price")
    @ColumnInfo(name = "take_profit_price")
    val takeProfitPrice: String? = null,
    @SerializedName("stop_loss_price")
    @ColumnInfo(name = "stop_loss_price")
    val stopLossPrice: String? = null,
    @SerializedName("liquidation_price")
    @ColumnInfo(name = "liquidation_price")
    val liquidationPrice: String? = null,
    @SerializedName("state")
    @ColumnInfo(name = "state")
    val state: String? = null,
    @SerializedName("mark_price")
    @ColumnInfo(name = "mark_price")
    val markPrice: String? = null,
    @SerializedName("unrealized_pnl")
    @ColumnInfo(name = "unrealized_pnl")
    val unrealizedPnl: String? = null,
    @SerializedName("roe")
    @ColumnInfo(name = "roe")
    val roe: String? = null,
    @ColumnInfo(name = "wallet_id")
    @SerializedName("walletId")
    val walletId: String? = null,
    @SerializedName("created_at")
    @ColumnInfo(name = "created_at")
    val createdAt: String? = null,
    @SerializedName("updated_at")
    @ColumnInfo(name = "updated_at")
    val updatedAt: String? = null,
    @ColumnInfo(name = "display_symbol")
    @SerializedName("displaySymbol")
    val displaySymbol: String? = null,
    @ColumnInfo(name = "icon_url")
    @SerializedName("iconUrl")
    val iconUrl: String? = null,
    @ColumnInfo(name = "token_symbol")
    @SerializedName("tokenSymbol")
    val tokenSymbol: String? = null,
    @ColumnInfo(name = "price_scale")
    @SerializedName("priceScale")
    val priceScale: Int = 2,
    @SerializedName("fee_rate")
    @ColumnInfo(name = "fee_rate")
    val feeRate: String? = null,
    @SerializedName("funding_amount")
    @ColumnInfo(name = "funding_amount")
    val fundingAmount: String? = null,
    @SerializedName("leader_position_id")
    @ColumnInfo(name = "leader_position_id")
    val leaderPositionId: String? = null,
    @SerializedName("estimated_close_fee")
    @ColumnInfo(name = "estimated_close_fee", defaultValue = "''")
    val estimatedCloseFee: String? = "",
    @SerializedName("max_decrease_margin")
    @ColumnInfo(name = "max_decrease_margin")
    val maxDecreaseMargin: String? = null,
) : Parcelable
