package one.mixin.android.tip.wc.internal

import one.mixin.android.Constants
import one.mixin.android.api.request.web3.EstimateFeeRequest
import one.mixin.android.api.request.web3.EstimateFeeResponse
import one.mixin.android.crypto.TronKeyGenerator
import org.bitcoinj.base.Coin
import org.web3j.utils.Convert
import org.web3j.utils.Numeric
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

data class TipGas(
    val assetId: String,
    val gasLimit: BigInteger,
    val maxFeePerGas: BigInteger,
    val maxPriorityFeePerGas: BigInteger,
) {
    fun selectMaxFeePerGas(maxFeePerGas: BigInteger): BigInteger {
        return this.maxFeePerGas.max(maxFeePerGas)
    }

    fun displayValue(maxFee: String?): BigDecimal? {
        val maxFeePerGas = maxFee?.let { Numeric.decodeQuantity(it) } ?: BigInteger.ZERO
        val gas = selectMaxFeePerGas(maxFeePerGas)
        return Convert.fromWei(gas.run { BigDecimal(this) }.multiply(gasLimit.run { BigDecimal(this) }), Convert.Unit.ETHER)
    }

    fun displayGas(maxFee: String?): BigDecimal? {
        val maxFeePerGas = maxFee?.let { Numeric.decodeQuantity(it) } ?: BigInteger.ZERO
        val gas = selectMaxFeePerGas(maxFeePerGas)
        return Convert.fromWei(gas.run { BigDecimal(this) }, Convert.Unit.GWEI).setScale(2, RoundingMode.UP)
    }
}

data class TronFeeEstimate(
    val chainId: String,
    val estimatedFeeSun: BigInteger,
    val feeLimitSun: BigInteger? = null,
    val energyUsed: BigInteger? = null,
    val energyFeeSun: BigInteger? = null,
    val bandwidthUsed: BigInteger? = null,
    val bandwidthFeeSun: BigInteger? = null,
    val activationFeeSun: BigInteger? = null,
) {
    val estimatedFeeTrx: BigDecimal
        get() = BigDecimal(estimatedFeeSun).movePointLeft(6).stripTrailingZeros()

    val activationFeeTrx: BigDecimal?
        get() = activationFeeSun?.let { BigDecimal(it).movePointLeft(6).stripTrailingZeros() }

    val isActivationRequired: Boolean
        get() = (activationFeeSun ?: BigInteger.ZERO) > BigInteger.ZERO
}

fun buildTronFeeEstimate(response: EstimateFeeResponse): TronFeeEstimate? {
    val estimatedFeeSun = response.estimatedFee?.toBigIntegerOrNull() ?: return null
    return TronFeeEstimate(
        chainId = response.chainId,
        estimatedFeeSun = estimatedFeeSun,
        feeLimitSun = response.feeLimit?.toBigIntegerOrNull(),
        energyUsed = response.energyUsed?.toBigIntegerOrNull(),
        energyFeeSun = response.energyFee?.toBigIntegerOrNull(),
        bandwidthUsed = response.bandwidthUsed?.toBigIntegerOrNull(),
        bandwidthFeeSun = response.bandwidthFee?.toBigIntegerOrNull(),
        activationFeeSun = response.activationFee?.toBigIntegerOrNull(),
    )
}

fun buildTronEstimateFeeRequest(
    fromAddress: String,
    toAddress: String,
    contractAddress: String? = null,
    rawAmount: BigInteger? = null,
): EstimateFeeRequest {
    if (contractAddress == null) {
        return EstimateFeeRequest(
            chainId = Constants.ChainId.TRON_CHAIN_ID,
            rawTransaction = null,
            data = null,
            from = fromAddress,
            to = toAddress,
        )
    }
    val data = TronKeyGenerator.encodeTrc20TransferData(
        toAddress = toAddress,
        rawAmount = requireNotNull(rawAmount) { "TRC-20 estimate fee requires rawAmount" },
    )
    return EstimateFeeRequest(
        chainId = Constants.ChainId.TRON_CHAIN_ID,
        rawTransaction = null,
        data = data,
        from = fromAddress,
        to = contractAddress,
    )
}

fun buildTipGas(assetId: String, response: EstimateFeeResponse): TipGas {
    return TipGas(assetId, response.gasLimit!!.toBigInteger(), response.maxFeePerGas!!.toBigInteger(), response.maxPriorityFeePerGas!!.toBigInteger())
}
private fun estimateFeeInSatoshi(feeRate: String, transactionSize: Int): BigDecimal {
    return try {
        val price = BigDecimal(feeRate)
        val limit = BigDecimal(transactionSize)
        price.multiply(limit)
    } catch (e: Exception) {
        BigDecimal.ZERO
    }
}

fun estimateFeeInBtc(feeRate: String, transactionSize: Int): BigDecimal {
    val sats = estimateFeeInSatoshi(feeRate, transactionSize)
    return Coin.satoshiToBtc(sats.toLong())
}