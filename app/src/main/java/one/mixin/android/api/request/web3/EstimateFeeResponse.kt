package one.mixin.android.api.request.web3

import com.google.gson.annotations.SerializedName

data class EstimateFeeResponse(
    @SerializedName("chain_id") val chainId: String,
    @SerializedName("gas_limit") val gasLimit: String?,
    @SerializedName("max_fee_per_gas") val maxFeePerGas: String?,
    @SerializedName("max_priority_fee_per_gas") val maxPriorityFeePerGas: String?,
    @SerializedName("unit_price") val unitPrice: String?,
    @SerializedName("unit_limit") val unitLimit: String?,
    @SerializedName("fee_rate") val feeRate: String?,
    @SerializedName("min_fee") val minFee: String?,
    @SerializedName("fee_limit") val feeLimit: String? = null,
    @SerializedName("energy_used") val energyUsed: String? = null,
    @SerializedName("energy_fee") val energyFee: String? = null,
    @SerializedName("bandwidth_used") val bandwidthUsed: String? = null,
    @SerializedName("bandwidth_fee") val bandwidthFee: String? = null,
    @SerializedName("activation_fee") val activationFee: String? = null,
    @SerializedName("estimated_fee") val estimatedFee: String? = null,
)