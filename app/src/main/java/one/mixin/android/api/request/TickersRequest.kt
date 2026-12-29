package one.mixin.android.api.request

import com.google.gson.annotations.SerializedName

data class TickersRequest(
    @SerializedName("asset_ids")
    val assetIds: List<String>,
    @SerializedName("offset")
    val offset: String,
)
