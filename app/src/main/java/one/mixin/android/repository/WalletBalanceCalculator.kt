package one.mixin.android.repository

import one.mixin.android.vo.AssetPriceHistory
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_ALL
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_DAILY
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_HOURLY
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_HOUR_6
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_WEEKLY
import one.mixin.android.vo.market.Price
import java.math.BigDecimal
import java.math.BigDecimal.ZERO
import java.math.RoundingMode

enum class BalanceHistoryRange(val label: String, val granularity: Int) {
    D1("1D", GRANULARITY_HOURLY),
    W1("1W", GRANULARITY_HOUR_6),
    M1("1M", GRANULARITY_DAILY),
    Y1("1Y", GRANULARITY_WEEKLY),
    ALL("ALL", GRANULARITY_ALL),
}

enum class BalanceChartMode {
    VALUE,
    PNL,
}

enum class WalletAssetCategory {
    ASSETS,
    COLLECTIBLES,
}

data class WalletAssetCategorySummary(
    val category: WalletAssetCategory,
    val valueUsd: BigDecimal,
    val percentage: BigDecimal,
    val todayChangeUsd: BigDecimal,
)

data class WalletAssetHolding(
    val assetId: String,
    val amount: BigDecimal,
    val priceUsd: BigDecimal,
    val changeRatio: BigDecimal?,
)

data class AssetBalanceSeries(
    val assetId: String,
    val liveAmount: BigDecimal,
    val livePriceUsd: BigDecimal,
    val sortedDeltas: List<Pair<Long, BigDecimal>>,
)

data class BalanceHistoryPoint(
    val timestamp: Long,
    val valueUsd: BigDecimal,
)

data class WalletBalanceDetailData(
    val currentTotalUsd: BigDecimal,
    val todayChange: Pair<BigDecimal, BigDecimal>?,
    val valuePoints: List<BalanceHistoryPoint> = emptyList(),
    val pnlPoints: List<BalanceHistoryPoint> = emptyList(),
    val categoryBreakdown: List<WalletAssetCategorySummary> = emptyList(),
)

internal fun balanceChangeWithPercentage(change: BigDecimal, openingValue: BigDecimal?): Pair<BigDecimal, BigDecimal>? =
    openingValue?.takeIf { it.signum() > 0 }?.let {
        change to change.movePointRight(2).divide(it, 2, RoundingMode.HALF_UP)
    }

object WalletBalanceCalculator {
    private const val HOUR_MILLIS = 60 * 60 * 1000L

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

    fun buildCategoryBreakdown(
        holdingsByCategory: Map<WalletAssetCategory, List<WalletAssetHolding>>,
        hasCollectibles: Boolean = holdingsByCategory[WalletAssetCategory.COLLECTIBLES]
            .orEmpty()
            .any { it.amount.signum() > 0 },
    ): List<WalletAssetCategorySummary> {
        val rawByCategory = WalletAssetCategory.entries
            .filter { it != WalletAssetCategory.COLLECTIBLES || hasCollectibles }
            .map { category ->
                val (change, value) = todayChange(holdingsByCategory[category].orEmpty())
                Triple(category, value, change)
            }
            .filterNot { (category, value, _) ->
                category == WalletAssetCategory.COLLECTIBLES && value.signum() <= 0
            }
        val totalValue = rawByCategory.fold(ZERO) { acc, (_, value, _) -> acc + value }
        return rawByCategory.map { (category, value, change) ->
            val percentage = if (totalValue.signum() > 0) {
                value.movePointRight(2).divide(totalValue, 2, RoundingMode.HALF_UP)
            } else {
                ZERO
            }
            WalletAssetCategorySummary(
                category = category,
                valueUsd = value,
                percentage = percentage,
                todayChangeUsd = change,
            )
        }
    }

    fun alignPricesToBuckets(prices: List<Price>, buckets: List<Long>): List<Pair<Long, BigDecimal>> =
        alignQuotesToBuckets(validQuotes(prices), buckets)

    private fun validQuotes(prices: List<Price>): List<Pair<Long, BigDecimal>> = prices.mapNotNull { quote ->
        if (quote.unix <= 0L) return@mapNotNull null
        quote.price.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }?.let { quote.unix to it }
    }.sortedBy { it.first }

    private fun alignQuotesToBuckets(prices: List<Pair<Long, BigDecimal>>, buckets: List<Long>): List<Pair<Long, BigDecimal>> {
        var priceIndex = 0
        return buckets.mapNotNull { bucket ->
            while (priceIndex < prices.size && prices[priceIndex].first <= bucket) priceIndex++
            prices.getOrNull(priceIndex - 1)?.let { bucket to it.second }
        }
    }

    /**
     * Returns the peak non-negative holding amount for an asset at or after [windowStart].
     */
    fun peakAmountInWindow(
        sortedDeltas: List<Pair<Long, BigDecimal>>,
        liveAmount: BigDecimal,
        windowStart: Long,
    ): BigDecimal {
        var running = ZERO
        var peak = liveAmount.coerceAtLeast(ZERO)
        var deltaIdx = 0
        while (deltaIdx < sortedDeltas.size && sortedDeltas[deltaIdx].first <= windowStart) {
            running += sortedDeltas[deltaIdx].second
            deltaIdx++
        }
        if (running > peak) peak = running
        while (deltaIdx < sortedDeltas.size) {
            running += sortedDeltas[deltaIdx].second
            if (running > peak) peak = running
            deltaIdx++
        }
        return peak
    }

    /**
     * Returns the earliest positive UTC hour bucket at which the cumulative balance becomes strictly positive.
     */
    fun firstPositiveHour(sortedDeltas: List<Pair<Long, BigDecimal>>): Long? {
        var running = ZERO
        var index = 0
        while (index < sortedDeltas.size) {
            val hour = sortedDeltas[index].first
            while (index < sortedDeltas.size && sortedDeltas[index].first == hour) {
                running += sortedDeltas[index].second
                index++
            }
            if (hour > 0L && running.signum() > 0) return hour
        }
        return null
    }

    /**
     * Computes historical portfolio values and total value change from hourly UTXO deltas
     * and historical asset prices without adjusting for deposits or withdrawals:
     *   value(t_k) = Σ_i amount_i(floorToHour(t_k)) * price_i(t_k)
     *   pnl(t_k)   = value(t_k) - value(t_0)
     */
    fun computeValueAndPnlSeries(
        assets: List<AssetBalanceSeries>,
        storedPricesByAsset: Map<String, List<AssetPriceHistory>>,
        timestamps: List<Long>,
        endTime: Long,
        trackedAssetIds: Set<String> = emptySet(),
        trimLeadingZeroValues: Boolean = false,
    ): Pair<List<BalanceHistoryPoint>, List<BalanceHistoryPoint>> {
        if (assets.isEmpty() || timestamps.size < 2) return emptyList<BalanceHistoryPoint>() to emptyList()
        require(timestamps.last() == endTime && (1..timestamps.lastIndex).all { timestamps[it - 1] < timestamps[it] })

        val values = Array(timestamps.size) { ZERO }

        for (asset in assets) {
            val history = storedPricesByAsset[asset.assetId].orEmpty().mapNotNull { row ->
                row.priceUsd.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }?.let { row.bucketAt to it }
            }.sortedBy { it.first }
            val livePrice = asset.livePriceUsd.takeIf { it.signum() > 0 }
            if (history.isEmpty() && livePrice == null) continue

            val deltas = asset.sortedDeltas
            var deltaIdx = 0
            var runningAmount = ZERO
            var priceIdx = 0

            for (index in timestamps.indices) {
                val time = timestamps[index]
                val sampleHour = Math.floorDiv(time, HOUR_MILLIS) * HOUR_MILLIS
                while (deltaIdx < deltas.size && deltas[deltaIdx].first <= sampleHour) {
                    runningAmount += deltas[deltaIdx].second
                    deltaIdx++
                }
                val amountAtTime = if (time == endTime) {
                    asset.liveAmount.coerceAtLeast(ZERO)
                } else {
                    runningAmount.coerceAtLeast(ZERO)
                }

                val priceAtTime = when {
                    time == endTime && livePrice != null -> livePrice
                    history.isNotEmpty() -> {
                        if (trimLeadingZeroValues && time < endTime && history[0].first > time) {
                            null
                        } else {
                            while (priceIdx < history.lastIndex && history[priceIdx + 1].first <= time) {
                                priceIdx++
                            }
                            history[priceIdx].second
                        }
                    }
                    trimLeadingZeroValues && time < endTime && asset.assetId in trackedAssetIds -> null
                    else -> livePrice
                }

                if (priceAtTime != null && amountAtTime.signum() > 0) {
                    values[index] += amountAtTime * priceAtTime
                }
            }
        }

        val startIndex = if (trimLeadingZeroValues) {
            values.indexOfFirst { it.signum() > 0 }
        } else {
            0
        }
        if (startIndex < 0 || timestamps.size - startIndex < 2) {
            return emptyList<BalanceHistoryPoint>() to emptyList()
        }

        val baseIndex = if (trimLeadingZeroValues) {
            startIndex
        } else {
            values.indexOfFirst { it.signum() > 0 }
        }
        val baseValue = if (baseIndex >= 0) values[baseIndex] else ZERO
        val valuePoints = ArrayList<BalanceHistoryPoint>(timestamps.size - startIndex)
        val pnlPoints = ArrayList<BalanceHistoryPoint>(timestamps.size - startIndex)
        for (index in startIndex until timestamps.size) {
            val time = timestamps[index]
            val value = values[index]
            valuePoints.add(BalanceHistoryPoint(time, value))
            val pnl = if (baseIndex in startIndex..index) value - baseValue else ZERO
            pnlPoints.add(BalanceHistoryPoint(time, pnl))
        }
        return valuePoints to pnlPoints
    }
}
