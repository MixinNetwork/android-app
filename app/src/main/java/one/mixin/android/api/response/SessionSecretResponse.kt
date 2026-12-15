package one.mixin.android.api.response

import com.google.gson.annotations.SerializedName

data class SessionSecretResponse(
    @SerializedName(value = "pin_token_base64", alternate = ["pin_token"])
    val pinTokenBase64: String,
)
