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
import java.time.Instant
import java.time.ZoneOffset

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

enum class CalendarUnit {
    MONTH,
    YEAR,
}

data class BalanceHistoryPoint(
    val timestamp: Long,
    val valueUsd: BigDecimal,
)

data class BalancePnlPoint(
    val timestamp: Long,
    val startCumulativePnlUsd: BigDecimal,
    val cumulativePnlUsd: BigDecimal,
    val intervalPnlUsd: BigDecimal,
    val cumulativeCostBasisUsd: BigDecimal,
) {
    val cumulativeChange: Pair<BigDecimal, BigDecimal>
        get() = if (cumulativeCostBasisUsd.signum() > 0) {
            cumulativePnlUsd to cumulativePnlUsd.movePointRight(2)
                .divide(cumulativeCostBasisUsd, 2, RoundingMode.HALF_UP)
        } else {
            cumulativePnlUsd to ZERO
        }
}

data class WaterfallChartYAxis(
    val minValue: Double,
    val maxValue: Double,
    val zeroFractionFromTop: Double,
) {
    fun yFractionFromTop(value: Double): Double {
        val span = maxValue - minValue
        if (span <= 0.0 || !value.isFinite()) return zeroFractionFromTop
        return ((maxValue - value) / span).coerceIn(0.0, 1.0)
    }

    companion object {
        fun make(points: List<BalancePnlPoint>, fiatRate: Double): WaterfallChartYAxis {
            var rawMin = 0.0
            var rawMax = 0.0
            for (point in points) {
                val start = point.startCumulativePnlUsd.toDouble() * fiatRate
                val end = point.cumulativePnlUsd.toDouble() * fiatRate
                if (start.isFinite()) {
                    rawMin = minOf(rawMin, start)
                    rawMax = maxOf(rawMax, start)
                }
                if (end.isFinite()) {
                    rawMin = minOf(rawMin, end)
                    rawMax = maxOf(rawMax, end)
                }
            }
            if (rawMin >= rawMax) {
                return WaterfallChartYAxis(minValue = 0.0, maxValue = 0.0, zeroFractionFromTop = 0.5)
            }
            return WaterfallChartYAxis(
                minValue = rawMin,
                maxValue = rawMax,
                zeroFractionFromTop = rawMax / (rawMax - rawMin),
            )
        }
    }
}

data class BalanceHistorySeries(
    val valuePoints: List<BalanceHistoryPoint> = emptyList(),
    val pnlPoints: List<BalancePnlPoint> = emptyList(),
    val leadInValueUsd: BigDecimal? = null,
    val missingPricesByTimestamp: Map<Long, MissingPriceSummary> = emptyMap(),
) {
    data class MissingPriceSummary(
        val missingAtTimestampUsd: BigDecimal,
        val excludedEndValueUsd: BigDecimal,
    )
}

data class WalletBalanceDetailData(
    val currentTotalUsd: BigDecimal,
    val todayChange: Pair<BigDecimal, BigDecimal>?,
    val valuePoints: List<BalanceHistoryPoint> = emptyList(),
    val pnlPoints: List<BalancePnlPoint> = emptyList(),
    val categoryBreakdown: List<WalletAssetCategorySummary> = emptyList(),
    // Value of the sample right before the window, one full range before the latest bucket. Null for ALL.
    val leadInValueUsd: BigDecimal? = null,
) {
    val baselineValueUsd: BigDecimal?
        get() = leadInValueUsd?.takeIf { it.signum() > 0 }
            ?: valuePoints.firstOrNull { it.valueUsd.signum() > 0 }?.valueUsd
}

internal fun balanceChangeWithPercentage(change: BigDecimal, openingValue: BigDecimal?): Pair<BigDecimal, BigDecimal>? =
    openingValue?.takeIf { it.signum() > 0 }?.let {
        change to change.movePointRight(2).divide(it, 2, RoundingMode.HALF_UP)
    }

object WalletBalanceCalculator {
    const val HOUR_MILLIS = 60 * 60 * 1000L
    const val HOUR_6_MILLIS = 6 * HOUR_MILLIS
    const val DAY_MILLIS = 24 * HOUR_MILLIS
    const val WEEK_MILLIS = 7 * DAY_MILLIS
    const val MONTH_MILLIS = 30 * DAY_MILLIS

    fun floorToBucket(timeMillis: Long, bucketMillis: Long): Long =
        Math.floorDiv(timeMillis, bucketMillis) * bucketMillis

    // The same UTC date one month or one year before `dayBucket`, clamped to the end of shorter months.
    fun calendarBucketBefore(dayBucket: Long, unit: CalendarUnit): Long {
        val dateTime = Instant.ofEpochMilli(dayBucket).atOffset(ZoneOffset.UTC)
        val start = when (unit) {
            CalendarUnit.MONTH -> dateTime.minusMonths(1)
            CalendarUnit.YEAR -> dateTime.minusYears(1)
        }
        return start.toInstant().toEpochMilli()
    }

    // Samples for the last calendar year, `dayBucket` being today at 00:00 UTC: the baseline one day before the window,
    // the same date one year ago, then every regular weekly bucket up to today.
    fun lastYearBuckets(dayBucket: Long): List<Long> {
        val start = calendarBucketBefore(dayBucket, CalendarUnit.YEAR)
        val firstWeek = floorToBucket(start, WEEK_MILLIS) + WEEK_MILLIS
        val result = mutableListOf(start - DAY_MILLIS, start)
        var week = firstWeek
        while (week <= dayBucket) {
            result.add(week)
            week += WEEK_MILLIS
        }
        return result
    }

    // Samples for ALL starting at the first UTC hour boundary that includes `firstPositiveHour`.
    // Adapts step size for short histories (<=1D hourly, <=1W 6-hour, <=1M daily, >1M weekly)
    // and downsamples uniformly to `maxBuckets` so price sync and display share one grid.
    fun allBuckets(
        firstPositiveHour: Long,
        now: Long,
        maxBuckets: Int,
    ): List<Long> {
        val firstSample = firstPositiveHour + HOUR_MILLIS
        if (firstSample >= now || maxBuckets < 2) return emptyList()
        val span = now - firstSample
        val step = when {
            span <= DAY_MILLIS -> HOUR_MILLIS
            span <= WEEK_MILLIS -> HOUR_6_MILLIS
            span <= MONTH_MILLIS -> DAY_MILLIS
            else -> WEEK_MILLIS
        }
        val lastBucket = maxOf(firstSample, floorToBucket(now, step))
        val firstAligned = floorToBucket(firstSample, step) + step
        val fullGrid = buildList {
            add(firstSample)
            var bucket = firstAligned
            while (bucket <= lastBucket) {
                add(bucket)
                bucket += step
            }
        }
        if (fullGrid.size <= maxBuckets) return fullGrid
        return List(maxBuckets) { index ->
            fullGrid[index * (fullGrid.size - 1) / (maxBuckets - 1)]
        }.distinct()
    }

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
                category to totalValueUsd(holdingsByCategory[category].orEmpty())
            }
            .filterNot { (category, value) ->
                category == WalletAssetCategory.COLLECTIBLES && value.signum() <= 0
            }
        val totalValue = rawByCategory.fold(ZERO) { acc, (_, value) -> acc + value }
        return rawByCategory.map { (category, value) ->
            val percentage = if (totalValue.signum() > 0) {
                value.movePointRight(2).divide(totalValue, 2, RoundingMode.HALF_UP)
            } else {
                ZERO
            }
            WalletAssetCategorySummary(
                category = category,
                valueUsd = value,
                percentage = percentage,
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
        while (deltaIdx < sortedDeltas.size && sortedDeltas[deltaIdx].first < windowStart) {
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
     * Computes historical portfolio values from hourly UTXO deltas
     * and historical asset prices without adjusting for deposits or withdrawals:
     *   value(t_k) = Σ_i amount_i(t_k) * price_i(t_k)
     * Historical samples (t_k < endTime) only use quotes at or before t_k; future or live prices are never backfilled.
     */
    fun computeValueSeries(
        assets: List<AssetBalanceSeries>,
        storedPricesByAsset: Map<String, List<AssetPriceHistory>>,
        timestamps: List<Long>,
        endTime: Long,
        trackedAssetIds: Set<String> = emptySet(),
        trimLeadingZeroValues: Boolean = false,
    ): List<BalanceHistoryPoint> {
        val series = computeValueAndPnlSeries(
            assets = assets,
            storedPricesByAsset = storedPricesByAsset,
            finerPricesByAsset = emptyMap(),
            timestamps = timestamps,
            endTime = endTime,
            trackedAssetIds = trackedAssetIds,
            hasLeadIn = false,
            trimLeadingZeroValues = trimLeadingZeroValues,
        )
        return series.valuePoints
    }

    /**
     * Computes historical portfolio values (including transfers) and waterfall PnL (excluding net inflows,
     * with transfers priced at their own interpolated time using [finerPricesByAsset] when available).
     * Historical samples (t_k < endTime) strictly require quotes at or before t_k; missing prices are never
     * backfilled from future or live quotes, and tracked assets held without a quote are summarized in
     * [BalanceHistorySeries.missingPricesByTimestamp].
     */
    fun computeValueAndPnlSeries(
        assets: List<AssetBalanceSeries>,
        storedPricesByAsset: Map<String, List<AssetPriceHistory>>,
        finerPricesByAsset: Map<String, List<AssetPriceHistory>> = emptyMap(),
        timestamps: List<Long>,
        endTime: Long,
        trackedAssetIds: Set<String> = emptySet(),
        hasLeadIn: Boolean = false,
        trimLeadingZeroValues: Boolean = !hasLeadIn,
    ): BalanceHistorySeries {
        if (assets.isEmpty() || timestamps.size < 2) return BalanceHistorySeries()
        require(timestamps.last() == endTime && (1..timestamps.lastIndex).all { timestamps[it - 1] < timestamps[it] })

        val values = Array(timestamps.size) { ZERO }
        val intervalNetInflows = Array(timestamps.size) { ZERO }
        val intervalPnLs = Array(timestamps.size) { ZERO }
        val missingPricesByTimestamp = linkedMapOf<Long, BalanceHistorySeries.MissingPriceSummary>()

        for (asset in assets) {
            val history = sortedValidPrices(storedPricesByAsset[asset.assetId].orEmpty())
            val livePrice = asset.livePriceUsd.takeIf { it.signum() > 0 }
            val isTracked = asset.assetId in trackedAssetIds
            if (history.isEmpty() && livePrice == null && !isTracked) continue

            val liveEndValueUsd = if (livePrice != null) {
                asset.liveAmount.coerceAtLeast(ZERO) * livePrice
            } else {
                ZERO
            }
            val deltas = asset.sortedDeltas
            val finerHistory = if (deltas.isEmpty()) emptyList() else sortedValidPrices(finerPricesByAsset[asset.assetId].orEmpty())
            var deltaIdx = 0
            var runningAmount = ZERO
            var priceIdx = 0
            var finerPriceIdx = 0
            var previousAmount = ZERO
            var previousPrice: BigDecimal? = null

            for (index in timestamps.indices) {
                val time = timestamps[index]
                val intervalStartAmount = runningAmount
                val intervalDeltaStart = deltaIdx
                while (deltaIdx < deltas.size && deltas[deltaIdx].first < time) {
                    runningAmount += deltas[deltaIdx].second
                    deltaIdx++
                }
                val amountAtTime = if (time == endTime) {
                    asset.liveAmount.coerceAtLeast(ZERO)
                } else {
                    runningAmount.coerceAtLeast(ZERO)
                }

                val priceAtTime: BigDecimal? = when {
                    time == endTime && livePrice != null -> livePrice
                    history.isNotEmpty() && history[0].first <= time -> {
                        while (priceIdx < history.lastIndex && history[priceIdx + 1].first <= time) {
                            priceIdx++
                        }
                        history[priceIdx].second
                    }
                    else -> null
                }

                if (isTracked && amountAtTime.signum() > 0 && priceAtTime == null && livePrice != null) {
                    val existing = missingPricesByTimestamp[time]
                    missingPricesByTimestamp[time] = BalanceHistorySeries.MissingPriceSummary(
                        missingAtTimestampUsd = (existing?.missingAtTimestampUsd ?: ZERO) + amountAtTime * livePrice,
                        excludedEndValueUsd = (existing?.excludedEndValueUsd ?: ZERO) + liveEndValueUsd,
                    )
                }

                val currentValue = if (priceAtTime != null && amountAtTime.signum() > 0) {
                    amountAtTime * priceAtTime
                } else {
                    ZERO
                }
                values[index] += currentValue

                if (index > 0) {
                    val prevPrice = previousPrice
                    val previousValue = if (prevPrice != null && previousAmount.signum() > 0) {
                        previousAmount * prevPrice
                    } else {
                        ZERO
                    }
                    if (prevPrice != null && priceAtTime != null) {
                        val previousTime = timestamps[index - 1]
                        var heldAmount = previousAmount
                        var accumulatedAmount = intervalStartAmount
                        var segmentPrice: BigDecimal = prevPrice
                        for (i in intervalDeltaStart until deltaIdx) {
                            val delta = deltas[i]
                            // The exact minute is unknown, so a transfer is placed in the middle of its hour.
                            val transferTime = (delta.first + HOUR_MILLIS / 2).coerceIn(previousTime, time)
                            var lowerTime = previousTime
                            var lowerPrice: BigDecimal = prevPrice
                            var upperTime = time
                            var upperPrice = priceAtTime
                            while (finerPriceIdx < finerHistory.size && finerHistory[finerPriceIdx].first <= transferTime) {
                                finerPriceIdx++
                            }
                            if (finerPriceIdx > 0 && finerHistory[finerPriceIdx - 1].first > previousTime) {
                                lowerTime = finerHistory[finerPriceIdx - 1].first
                                lowerPrice = finerHistory[finerPriceIdx - 1].second
                            }
                            if (finerPriceIdx < finerHistory.size && finerHistory[finerPriceIdx].first < time) {
                                upperTime = finerHistory[finerPriceIdx].first
                                upperPrice = finerHistory[finerPriceIdx].second
                            }
                            val transferPrice = if (upperTime > lowerTime) {
                                val weight = BigDecimal.valueOf(transferTime - lowerTime)
                                val span = BigDecimal.valueOf(upperTime - lowerTime)
                                lowerPrice + (upperPrice - lowerPrice).multiply(weight).divide(span, 18, RoundingMode.HALF_UP)
                            } else {
                                upperPrice
                            }
                            accumulatedAmount += delta.second
                            val nextAmount = accumulatedAmount.coerceAtLeast(ZERO)
                            intervalPnLs[index] += heldAmount * (transferPrice - segmentPrice)
                            intervalNetInflows[index] += (nextAmount - heldAmount) * transferPrice
                            heldAmount = nextAmount
                            segmentPrice = transferPrice
                        }
                        // The live balance can differ from the recorded transfers; the remainder is a flow at the sample price.
                        intervalPnLs[index] += heldAmount * (priceAtTime - segmentPrice)
                        intervalNetInflows[index] += (amountAtTime - heldAmount) * priceAtTime
                    } else {
                        // Asset entered or exited price coverage; treat valuation jump as flow rather than PnL.
                        intervalNetInflows[index] += currentValue - previousValue
                    }
                }

                previousAmount = amountAtTime
                previousPrice = priceAtTime
            }
        }

        if (hasLeadIn) {
            val leadInValueUsd = values[0]
            val valuePoints = ArrayList<BalanceHistoryPoint>(timestamps.size - 1)
            val pnlPoints = ArrayList<BalancePnlPoint>(timestamps.size - 1)
            var runningCumPnl = ZERO
            var runningCostBasis = leadInValueUsd
            for (index in 1 until timestamps.size) {
                valuePoints.add(BalanceHistoryPoint(timestamps[index], values[index]))
                val startCumPnl = runningCumPnl
                val intervalPnl = intervalPnLs[index]
                runningCumPnl += intervalPnl
                if (intervalNetInflows[index].signum() > 0) {
                    runningCostBasis += intervalNetInflows[index]
                }
                pnlPoints.add(
                    BalancePnlPoint(
                        timestamp = timestamps[index],
                        startCumulativePnlUsd = startCumPnl,
                        cumulativePnlUsd = runningCumPnl,
                        intervalPnlUsd = intervalPnl,
                        cumulativeCostBasisUsd = runningCostBasis,
                    ),
                )
            }
            return BalanceHistorySeries(
                valuePoints = valuePoints,
                pnlPoints = pnlPoints,
                leadInValueUsd = leadInValueUsd,
                missingPricesByTimestamp = missingPricesByTimestamp,
            )
        }

        val startIndex = if (trimLeadingZeroValues) {
            values.indexOfFirst { it.signum() > 0 }
        } else {
            0
        }
        if (startIndex < 0 || timestamps.size - startIndex < 2) {
            return BalanceHistorySeries(missingPricesByTimestamp = missingPricesByTimestamp)
        }

        val count = timestamps.size - startIndex
        val valuePoints = ArrayList<BalanceHistoryPoint>(count)
        val pnlPoints = ArrayList<BalancePnlPoint>(count)
        var runningCumPnl = ZERO
        var runningCostBasis = values[startIndex]
        valuePoints.add(BalanceHistoryPoint(timestamps[startIndex], values[startIndex]))
        pnlPoints.add(
            BalancePnlPoint(
                timestamp = timestamps[startIndex],
                startCumulativePnlUsd = ZERO,
                cumulativePnlUsd = ZERO,
                intervalPnlUsd = ZERO,
                cumulativeCostBasisUsd = runningCostBasis,
            ),
        )
        for (index in (startIndex + 1) until timestamps.size) {
            valuePoints.add(BalanceHistoryPoint(timestamps[index], values[index]))
            val startCumPnl = runningCumPnl
            val intervalPnl = intervalPnLs[index]
            runningCumPnl += intervalPnl
            if (intervalNetInflows[index].signum() > 0) {
                runningCostBasis += intervalNetInflows[index]
            }
            pnlPoints.add(
                BalancePnlPoint(
                    timestamp = timestamps[index],
                    startCumulativePnlUsd = startCumPnl,
                    cumulativePnlUsd = runningCumPnl,
                    intervalPnlUsd = intervalPnl,
                    cumulativeCostBasisUsd = runningCostBasis,
                ),
            )
        }
        return BalanceHistorySeries(
            valuePoints = valuePoints,
            pnlPoints = pnlPoints,
            leadInValueUsd = null,
            missingPricesByTimestamp = missingPricesByTimestamp,
        )
    }

    private fun sortedValidPrices(rows: List<AssetPriceHistory>): List<Pair<Long, BigDecimal>> =
        rows.mapNotNull { row ->
            row.priceUsd.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }?.let { row.bucketAt to it }
        }.sortedBy { it.first }
}
