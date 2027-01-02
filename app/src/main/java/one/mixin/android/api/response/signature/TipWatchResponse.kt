package one.mixin.android.api.response.signature

import com.google.gson.annotations.SerializedName
import one.mixin.android.api.ResponseError

data class TipWatchResponse(
    @SerializedName("counter")
    val counter: Int? = null,
    @SerializedName("genesis")
    val genesis: String,
    @SerializedName("error")
    val error: ResponseError? = null,
)
