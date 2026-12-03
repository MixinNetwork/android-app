package one.mixin.android.repository

import one.mixin.android.db.web3.vo.WalletBalanceHistory
import one.mixin.android.vo.market.Price
import java.math.BigDecimal
import java.math.BigDecimal.ZERO
import java.math.RoundingMode

enum class BalanceHistoryRange(val label: String, val priceHistoryType: String) {
    H1("1H", "1D"),
    D1("1D", "1D"),
    W1("1W", "1W"),
    M1("1M", "1M"),
    Y1("1Y", "1Y"),
    ALL("All", "ALL"),
}

data class WalletAssetHolding(
    val assetId: String,
    val amount: BigDecimal,
    val priceUsd: BigDecimal,
    val changeRatio: BigDecimal?,
    val fetchPriceHistory: Boolean = true,
)

data class BalanceHistoryPoint(
    val timestamp: Long,
    val valueUsd: BigDecimal,
)

data class WalletBalanceDetailData(
    val currentTotalUsd: BigDecimal,
    val todayChange: Pair<BigDecimal, BigDecimal>?,
    val points: List<BalanceHistoryPoint> = emptyList(),
)

internal fun balanceChangeWithPercentage(change: BigDecimal, openingValue: BigDecimal?): Pair<BigDecimal, BigDecimal>? =
    openingValue?.takeIf { it.signum() > 0 }?.let {
        change to change.movePointRight(2).divide(it, 2, RoundingMode.HALF_UP)
    }

object WalletBalanceCalculator {

    fun totalValueUsd(holdings: List<WalletAssetHolding>): BigDecimal {
        var total = ZERO
        for (holding in holdings) {
            if (holding.amount.signum() <= 0 || holding.priceUsd.signum() <= 0) continue
            total += holding.amount * holding.priceUsd
        }
        return total
    }

    /**
     * Computes today's 24h value change and current total in USD:
     *   value_i = amount_i * price_i
     *   change_i = value_i - value_i / (1 + r_i)
     * Assets with r_i == null, r_i == 0, or (1 + r_i) <= 0 contribute 0 to change but still count toward total.
     */
    fun todayChange(holdings: List<WalletAssetHolding>): Pair<BigDecimal, BigDecimal> {
        var change = ZERO
        var total = ZERO
        for (holding in holdings) {
            if (holding.amount.signum() <= 0 || holding.priceUsd.signum() <= 0) continue
            val value = holding.amount * holding.priceUsd
            total += value
            val ratio = holding.changeRatio ?: continue
            if (ratio.signum() == 0) continue
            val base = BigDecimal.ONE + ratio
            if (base.signum() > 0) {
                change += value - value.divide(base, 8, RoundingMode.HALF_UP)
            }
        }
        return change to total
    }

    fun todayChangeWithPercentage(change: BigDecimal, total: BigDecimal): Pair<BigDecimal, BigDecimal>? {
        val opening = total - change
        if (total.signum() <= 0 || opening.signum() <= 0) return null
        return change to change.movePointRight(2).divide(opening, 2, RoundingMode.HALF_UP)
    }

    /**
     * Evaluates Value_USD(t) = sum(amount_i * price_i(t)) over strictly increasing timestamps ending at endTime.
     * Missing historical prices fall back to the holding's current price; fixed-price holdings
     * (fetchPriceHistory == false) always use their current price without consulting priceHistoryByAsset.
     */
    fun computeSeries(
        holdings: List<WalletAssetHolding>,
        priceHistoryByAsset: Map<String, List<Price>>,
        sampleTimestamps: List<Long>,
        endTime: Long,
    ): List<BalanceHistoryPoint> {
        if (sampleTimestamps.size < 2) return emptyList()
        require(sampleTimestamps.last() == endTime && sampleTimestamps.zipWithNext().all { (a, b) -> a < b })

        val activeHoldings = holdings.filter { it.amount.signum() > 0 }
        if (activeHoldings.isEmpty()) return emptyList()

        val values = Array(sampleTimestamps.size) { ZERO }
        for (holding in activeHoldings) {
            if (!holding.fetchPriceHistory) {
                if (holding.priceUsd.signum() <= 0) continue
                val fixedValue = holding.amount * holding.priceUsd
                for (i in sampleTimestamps.indices) {
                    values[i] += fixedValue
                }
                continue
            }

            val prices = priceHistoryByAsset[holding.assetId].orEmpty()
            var priceIndex = prices.lastIndex
            for (i in sampleTimestamps.indices.reversed()) {
                val time = sampleTimestamps[i]
                val price = if (time == endTime) {
                    holding.priceUsd
                } else {
                    while (priceIndex >= 0 && prices[priceIndex].unix > time) {
                        priceIndex--
                    }
                    val historicalPrice = if (priceIndex >= 0) {
                        prices[priceIndex].price.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
                    } else {
                        null
                    }
                    historicalPrice ?: holding.priceUsd
                }
                if (price.signum() > 0) {
                    values[i] += holding.amount * price
                }
            }
        }
        return sampleTimestamps.mapIndexed { i, time -> BalanceHistoryPoint(time, values[i]) }
    }

    /**
     * Aggregates per-wallet hourly records across wallets by taking the exact intersection of their
     * recorded timestamps and summing value_usd at each shared hour.
     */
    fun aggregateHistories(histories: List<WalletBalanceHistory>): List<BalanceHistoryPoint> {
        val byWallet = linkedMapOf<String, MutableMap<Long, BigDecimal>>()
        for (entry in histories) {
            val value = entry.valueUsd.toBigDecimalOrNull() ?: ZERO
            byWallet.getOrPut(entry.walletId) { hashMapOf() }[entry.hourAt] = value
        }
        if (byWallet.isEmpty()) return emptyList()

        val commonHours = byWallet.values
            .map<MutableMap<Long, BigDecimal>, Set<Long>> { it.keys }
            .reduce { acc, hours -> acc intersect hours }
            .sorted()

        return commonHours.map { hour ->
            val sum = byWallet.values.fold(ZERO) { total, walletMap ->
                total + (walletMap[hour] ?: ZERO)
            }
            BalanceHistoryPoint(hour, sum)
        }
    }
}
