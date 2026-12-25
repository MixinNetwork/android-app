package one.mixin.android.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import one.mixin.android.api.request.TickersRequest
import one.mixin.android.api.service.TokenService
import one.mixin.android.db.AssetPriceHistoryDao
import one.mixin.android.db.OutputDao
import one.mixin.android.db.PrivacyBalanceHistoryDao
import one.mixin.android.db.TokenDao
import one.mixin.android.vo.AssetBalance
import one.mixin.android.vo.AssetPriceHistory
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_ALL
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_DAILY
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_HOURLY
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_HOUR_6
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_WEEKLY
import one.mixin.android.vo.AssetPriceSyncState
import one.mixin.android.job.SyncPrivacyBalanceHistoryJob
import retrofit2.HttpException
import timber.log.Timber
import java.io.IOException
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

class WalletBalanceHistoryRepository internal constructor(
    private val assetPriceHistoryDao: AssetPriceHistoryDao,
    private val privacyBalanceHistoryDao: PrivacyBalanceHistoryDao,
    private val tokenDao: TokenDao,
    private val outputDao: OutputDao,
    private val tokenService: TokenService,
    private val clock: () -> Long = System::currentTimeMillis,
    private val retryDelay: suspend (Long) -> Unit = { delay(it) },
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) {
    @Inject
    constructor(
        assetPriceHistoryDao: AssetPriceHistoryDao,
        privacyBalanceHistoryDao: PrivacyBalanceHistoryDao,
        tokenDao: TokenDao,
        outputDao: OutputDao,
        tokenService: TokenService,
    ) : this(
        assetPriceHistoryDao = assetPriceHistoryDao,
        privacyBalanceHistoryDao = privacyBalanceHistoryDao,
        tokenDao = tokenDao,
        outputDao = outputDao,
        tokenService = tokenService,
        clock = System::currentTimeMillis,
    )

    companion object {
        const val HOUR_MILLIS = 60 * 60 * 1000L
        const val HOUR_6_MILLIS = 6 * HOUR_MILLIS
        const val DAY_MILLIS = 24 * HOUR_MILLIS
        const val WEEK_MILLIS = 7 * DAY_MILLIS

        const val HOURLY_MAX_BUCKETS = 24
        const val HOUR_6_MAX_BUCKETS = 28
        const val DAILY_MAX_BUCKETS = 30
        const val WEEKLY_MAX_BUCKETS = 52
        const val ALL_MAX_BUCKETS = 52

        val PRE_SYNC_RANGES = listOf(
            BalanceHistoryRange.W1,
            BalanceHistoryRange.D1,
            BalanceHistoryRange.M1,
            BalanceHistoryRange.Y1,
            BalanceHistoryRange.ALL,
        )

        private const val TICKER_BATCH_SIZE = 100
        private const val MAX_RATE_LIMIT_RETRIES = 3
        private const val PRICE_FETCH_PARALLELISM = 4
        private const val SQLITE_BIND_CHUNK_SIZE = 500
        private val MIN_TRACKED_VALUE_USD = BigDecimal("0.01")

        private val hourlySpec = GranularitySpec(
            granularity = GRANULARITY_HOURLY,
            bucketMillis = HOUR_MILLIS,
            maxBuckets = HOURLY_MAX_BUCKETS,
        )
        private val hour6Spec = GranularitySpec(
            granularity = GRANULARITY_HOUR_6,
            bucketMillis = HOUR_6_MILLIS,
            maxBuckets = HOUR_6_MAX_BUCKETS,
        )
        private val dailySpec = GranularitySpec(
            granularity = GRANULARITY_DAILY,
            bucketMillis = DAY_MILLIS,
            maxBuckets = DAILY_MAX_BUCKETS,
            calendarUnit = CalendarUnit.MONTH,
        )
        private val weeklySpec = GranularitySpec(
            granularity = GRANULARITY_WEEKLY,
            bucketMillis = WEEK_MILLIS,
            maxBuckets = WEEKLY_MAX_BUCKETS,
            calendarUnit = CalendarUnit.YEAR,
        )
        private val allSpec = GranularitySpec(
            granularity = GRANULARITY_ALL,
            bucketMillis = WEEK_MILLIS,
            maxBuckets = ALL_MAX_BUCKETS,
            pruneWindow = false,
        )

        private val granularityMutexes = mapOf(
            GRANULARITY_HOURLY to Mutex(),
            GRANULARITY_HOUR_6 to Mutex(),
            GRANULARITY_DAILY to Mutex(),
            GRANULARITY_WEEKLY to Mutex(),
            GRANULARITY_ALL to Mutex(),
        )
        private val syncStateMutex = Mutex()
        private val priceFetchPermits = Semaphore(PRICE_FETCH_PARALLELISM)
        private val priceCacheGeneration = AtomicLong(0L)
        @Volatile
        private var selectedRangeByUser: Pair<String, BalanceHistoryRange>? = null

        fun selectedRange(userId: String): BalanceHistoryRange =
            selectedRangeByUser?.takeIf { it.first == userId }?.second ?: BalanceHistoryRange.W1

        fun setSelectedRange(userId: String, range: BalanceHistoryRange) {
            if (userId.isNotBlank()) {
                selectedRangeByUser = userId to range
            }
        }

        fun clearSelectedRange() {
            selectedRangeByUser = null
            SyncPrivacyBalanceHistoryJob.clearReconcileCooldown()
        }

        private fun bucketStart(time: Long, bucketSize: Long): Long =
            Math.floorDiv(time, bucketSize) * bucketSize

        private fun PrivacySeries.localTodayChange(zoneId: ZoneId): Pair<BigDecimal, BigDecimal>? {
            if (values.size < 2) return null
            val end = values.last()
            val localDayStart = Instant.ofEpochMilli(end.timestamp)
                .atZone(zoneId)
                .toLocalDate()
                .atStartOfDay(zoneId)
                .toInstant()
                .toEpochMilli()
            val startBucket = bucketStart(localDayStart, HOUR_MILLIS)
            val start = if (startBucket == values.first().timestamp - HOUR_MILLIS) {
                leadInValueUsd
            } else {
                values.firstOrNull { it.timestamp == startBucket }?.valueUsd
            } ?: return null
            if (start.signum() <= 0) return null
            var adjustedEnd = end.valueUsd
            missingPricesByTimestamp[startBucket]?.let { missing ->
                val denominator = end.valueUsd.max(start + missing.missingAtTimestampUsd)
                val missingImpact = missing.missingAtTimestampUsd.max(missing.excludedEndValueUsd)
                // Hide Today's PnL only when unpriced midnight holdings represent >= 5% of portfolio value;
                // otherwise exclude those unquoted long-tail assets from the today delta.
                if (denominator.signum() <= 0 || missingImpact.multiply(BigDecimal.valueOf(20)) >= denominator) {
                    return null
                }
                adjustedEnd = (end.valueUsd - missing.excludedEndValueUsd).coerceAtLeast(BigDecimal.ZERO)
            }
            return balanceChangeWithPercentage(adjustedEnd - start, start)
        }
    }

    private data class GranularitySpec(
        val granularity: Int,
        val bucketMillis: Long,
        val maxBuckets: Int,
        val pruneWindow: Boolean = true,
        val calendarUnit: CalendarUnit? = null,
    ) {
        // Calendar windows move every day, so their last bucket is today even when samples are weekly.
        fun lastBucket(now: Long): Long =
            bucketStart(now, if (calendarUnit == null) bucketMillis else DAY_MILLIS)

        // The first drawn sample is exactly one day, week, month or year before the last bucket.
        // Fixed windows include one more lead-in bucket used only as the change baseline.
        fun windowStart(lastBucket: Long): Long = if (calendarUnit != null) {
            WalletBalanceCalculator.calendarBucketBefore(lastBucket, calendarUnit) - DAY_MILLIS
        } else {
            lastBucket - (if (pruneWindow) maxBuckets + 1 else maxBuckets - 1) * bucketMillis
        }

        fun buildGrid(windowStart: Long, lastBucket: Long): List<Long> =
            if (calendarUnit == CalendarUnit.YEAR) {
                WalletBalanceCalculator.lastYearBuckets(lastBucket)
            } else {
                buckets(windowStart, lastBucket)
            }

        fun buckets(start: Long, last: Long): List<Long> =
            if (start > last) {
                emptyList()
            } else {
                List(((last - start) / bucketMillis).toInt() + 1) { start + it * bucketMillis }
            }

        fun sampleIndices(size: Int): List<Int> = if (pruneWindow || size <= maxBuckets) {
            (0 until size).toList()
        } else {
            List(maxBuckets) { it * (size - 1) / (maxBuckets - 1) }.distinct()
        }

        fun sampleIndices(grid: List<Long>): List<Int> = sampleIndices(grid.size)
    }

    private data class PrivacySeries(
        val values: List<BalanceHistoryPoint> = emptyList(),
        val pnlPoints: List<BalanceHistoryPoint> = emptyList(),
        val leadInValueUsd: BigDecimal? = null,
        val missingPricesByTimestamp: Map<Long, BalanceHistorySeries.MissingPriceSummary> = emptyMap(),
    )

    private data class AllWindowContext(
        val buckets: List<Long>,
        val isResampled: Boolean = false,
        val cachedUntrackedPrices: List<AssetPriceHistory> = emptyList(),
    ) {
        val windowStart: Long get() = buckets.firstOrNull() ?: 0L
        val lastBucket: Long get() = buckets.lastOrNull() ?: 0L
    }

    private fun specFor(range: BalanceHistoryRange): GranularitySpec = when (range) {
        BalanceHistoryRange.D1 -> hourlySpec
        BalanceHistoryRange.W1 -> hour6Spec
        BalanceHistoryRange.M1 -> dailySpec
        BalanceHistoryRange.Y1 -> weeklySpec
        BalanceHistoryRange.ALL -> allSpec
    }

    private suspend fun resolveAllWindowContext(
        assets: List<AssetBalanceSeries>,
        now: Long,
    ): AllWindowContext {
        val tracked = mutableListOf<AssetBalanceSeries>()
        val untracked = mutableListOf<AssetBalanceSeries>()
        for (asset in assets) {
            if (trackedPeakValueUsd(asset, 0L) != null) {
                tracked.add(asset)
            } else {
                untracked.add(asset)
            }
        }
        val cachedUntrackedPrices = if (untracked.isEmpty()) {
            emptyList()
        } else {
            val untrackedIds = untracked.map { it.assetId }.distinct()
            assetPriceHistoryDao.ensurePriceCacheVersion()
            loadPricesSince(untrackedIds, GRANULARITY_ALL, 0L)
                .filter { row -> row.priceUsd.toBigDecimalOrNull()?.signum()?.let { it > 0 } == true }
        }
        val cachedPricedIds = cachedUntrackedPrices.mapTo(mutableSetOf()) { it.assetId }
        val candidates = if (cachedPricedIds.isEmpty()) {
            tracked
        } else {
            tracked + untracked.filter { it.assetId in cachedPricedIds }
        }
        val earliest = candidates
            .asSequence()
            .mapNotNull { WalletBalanceCalculator.firstPositiveHour(it.sortedDeltas) }
            .minOrNull()
        val lastWeekBucket = bucketStart(now, WEEK_MILLIS)
        val buckets = if (earliest == null) {
            allSpec.buckets(allSpec.windowStart(lastWeekBucket), lastWeekBucket)
        } else {
            WalletBalanceCalculator.allBuckets(earliest, now, allSpec.maxBuckets)
        }
        val isResampled = if (buckets.size < allSpec.maxBuckets || buckets.size < 2) {
            false
        } else {
            val span = buckets.last() - buckets.first()
            span > (allSpec.maxBuckets - 1) * WEEK_MILLIS
        }
        return AllWindowContext(buckets, isResampled, cachedUntrackedPrices)
    }

    /**
     * Returns true when SyncPrivacyBalanceHistoryJob needs to run (history version reset needed,
     * initial sync not completed, a new UTC hour started since the last run, local outputs advanced
     * past lastSequence, or live synced privacy balances up to lastSequence drifted from deltas).
     */
    suspend fun shouldScheduleHistorySync(userId: String): Boolean {
        if (privacyBalanceHistoryDao.needsHistoryVersionReset()) return true
        val state = privacyBalanceHistoryDao.getSyncState(userId) ?: return true
        if (!state.completed) return true
        val currentHour = SyncPrivacyBalanceHistoryJob.floorToHour(clock())
        if (currentHour > state.syncedToHour) return true
        val localLatestSequence = outputDao.findLatestOutputSequence() ?: return false
        if (localLatestSequence > state.lastSequence) return true
        if (localLatestSequence != state.lastSequence) return false
        if (SyncPrivacyBalanceHistoryJob.isInReconcileCooldown(userId, clock())) return false
        val liveBalances = SyncPrivacyBalanceHistoryJob.sumOutputAmountsByKernel(
            outputDao.findUnspentOutputAmountsUpTo(state.lastSequence),
        )
        val diffs = SyncPrivacyBalanceHistoryJob.computeReconcileDiffs(
            allDeltas = privacyBalanceHistoryDao.allDeltas(),
            liveBalancesByKernel = liveBalances,
        )
        return diffs.isNotEmpty()
    }

    internal fun currentPriceCacheVersion(): Long = priceCacheGeneration.get()

    /**
     * Returns true when any cached privacy balance range has renderable historical data.
     */
    suspend fun hasAnyPrivacyBalanceHistory(
        userId: String,
        excludeRange: BalanceHistoryRange? = null,
    ): Boolean {
        val assets = loadPrivacyAssetSeries(userId) ?: return false
        if (assets.isEmpty()) return false
        return BalanceHistoryRange.entries.any { range ->
            if (range == excludeRange) return@any false
            val values = computeLocalPrivacySeries(assets, range).values
            values.size >= 2 && values.any { it.valueUsd.signum() > 0 }
        }
    }

    /**
     * Strictly local-first privacy wallet sparkline for [range], zero remote API requests.
     */
    suspend fun privacySparkline(
        userId: String,
        range: BalanceHistoryRange = BalanceHistoryRange.W1,
    ): List<Float> {
        val assets = loadPrivacyAssetSeries(userId) ?: return emptyList()
        if (assets.isEmpty()) return emptyList()
        val values = computeLocalPrivacySeries(assets, range).values
        return values.map { it.valueUsd.toFloat() }
            .takeIf { it.size >= 2 && it.any { value -> value > 0f } }
            .orEmpty()
    }

    /**
     * Strictly local-first privacy wallet balance detail for the selected range, zero remote API requests.
     * Enforces hard point caps of <= 25 (1D, 1h), <= 29 (1W, 6h), <= 31 (1M, daily 00:00 UTC),
     * and <= 53 (1Y, weekly 00:00 UTC).
     */
    suspend fun loadLocalPrivacyBalanceDetail(
        userId: String,
        range: BalanceHistoryRange,
    ): WalletBalanceDetailData {
        val categorized = loadCategorizedPrivacySpotHoldings()
        val categoryBreakdown = WalletBalanceCalculator.buildCategoryBreakdown(
            holdingsByCategory = categorized.holdingsByCategory,
            hasCollectibles = categorized.hasCollectibles,
        )
        val total = categoryBreakdown.fold(BigDecimal.ZERO) { acc, item -> acc + item.valueUsd }
        val header = WalletBalanceDetailData(
            currentTotalUsd = total,
            todayChange = null,
            categoryBreakdown = categoryBreakdown,
        )
        val assets = loadPrivacyAssetSeries(userId) ?: return header
        if (assets.isEmpty()) return header

        val series = computeLocalPrivacySeries(assets, range)
        val d1Series = if (range == BalanceHistoryRange.D1) {
            series
        } else {
            computeLocalPrivacySeries(assets, BalanceHistoryRange.D1)
        }
        return header.copy(
            todayChange = d1Series.localTodayChange(zoneId),
            valuePoints = series.values,
            leadInValueUsd = series.leadInValueUsd,
            computedPnlPoints = series.pnlPoints,
        )
    }

    /**
     * Incrementally backfills missing price buckets for privacy assets held at any point within
     * the requested range window. Returns true when local storage was updated, false when already
     * up to date (0 network calls).
     */
    suspend fun syncMissingPrivacyPricesIfNeeded(
        userId: String,
        range: BalanceHistoryRange,
        forceRefresh: Boolean = false,
    ): Boolean {
        val assets = loadPrivacyAssetSeries(userId) ?: return false
        if (assets.isEmpty()) return false

        val spec = specFor(range)
        return granularityMutexes.getValue(spec.granularity).withLock {
            val now = clock()
            val allContext = if (!spec.pruneWindow) resolveAllWindowContext(assets, now) else null
            val lastBucket = if (allContext != null) {
                if (allContext.buckets.isEmpty()) return@withLock false
                allContext.lastBucket
            } else {
                spec.lastBucket(now)
            }
            val windowStart = allContext?.windowStart ?: spec.windowStart(lastBucket)
            val buckets = allContext?.buckets ?: spec.buildGrid(windowStart, lastBucket)
            if (buckets.isEmpty()) return@withLock false

            val tracked = assets.mapNotNull { asset ->
                val peakValue = trackedPeakValueUsd(asset, windowStart) ?: return@mapNotNull null
                asset to peakValue
            }
            if (tracked.isEmpty()) return@withLock false

            assetPriceHistoryDao.ensurePriceCacheVersion()
            val states = loadSyncStates(tracked.map { it.first.assetId }).associateBy { it.assetId }
            val pending = tracked.filter { (asset, _) ->
                val state = states[asset.assetId]
                val syncedTo = state?.syncedTo(spec.granularity) ?: 0L
                val allSyncedFrom = state?.allSyncedFrom ?: 0L
                val needsAllWindowSync = spec.granularity == GRANULARITY_ALL &&
                    (allSyncedFrom <= 0L || allSyncedFrom != windowStart)
                forceRefresh || syncedTo <= 0L || syncedTo != lastBucket || needsAllWindowSync
            }.sortedByDescending { it.second }.map { it.first }.distinctBy { it.assetId }
            if (pending.isEmpty()) return@withLock false

            syncPrices(
                assets = pending,
                states = states,
                spec = spec,
                buckets = buckets,
                isResampled = allContext?.isResampled == true,
                windowStart = windowStart,
                lastBucket = lastBucket,
                forceRefresh = forceRefresh,
            )
        }
    }

    /**
     * Returns today's value change and percentage since 00:00 in the current time zone from the
     * 1D value series, paired with the current total in USD for the privacy wallet.
     */
    suspend fun privacyTodaySummary(userId: String): Pair<Pair<BigDecimal, BigDecimal>?, BigDecimal> {
        val total = WalletBalanceCalculator.totalValueUsd(loadPrivacySpotHoldings())
        val assets = loadPrivacyAssetSeries(userId)
        val todayChange = if (assets.isNullOrEmpty()) {
            null
        } else {
            computeLocalPrivacySeries(assets, BalanceHistoryRange.D1).localTodayChange(zoneId)
        }
        return todayChange to total
    }

    /**
     * Returns the 24h value change in USD and current total in USD for the privacy wallet.
     */
    suspend fun privacyTodayChange(): Pair<BigDecimal, BigDecimal> =
        WalletBalanceCalculator.todayChange(loadPrivacySpotHoldings())

    private suspend fun loadPrivacyAssetSeries(userId: String): List<AssetBalanceSeries>? {
        val state = privacyBalanceHistoryDao.getSyncState(userId)
        if (state?.completed != true) return null

        val allDeltas = privacyBalanceHistoryDao.allDeltas()
        if (allDeltas.isEmpty()) return emptyList()

        val deltasByKernel = allDeltas.groupBy { it.kernelAssetId }
        val liveBalances = loadLivePrivacyBalancesByKernel()
        val kernelIds = linkedSetOf<String>().apply {
            addAll(deltasByKernel.keys)
            liveBalances?.keys?.let(::addAll)
        }
        val metas = kernelIds.toList().chunked(SQLITE_BIND_CHUNK_SIZE).flatMap { chunk ->
            tokenDao.findPrivacyAssetMetasByKernelIds(chunk)
        }

        val series = mutableListOf<AssetBalanceSeries>()
        for (meta in metas) {
            if (meta.hidden == true || meta.assetId.isBlank()) continue
            val sortedDeltas = deltasByKernel[meta.kernelAssetId]
                .orEmpty()
                .mapNotNull { row ->
                    row.deltaAmount.toBigDecimalOrNull()?.takeIf { it.signum() != 0 }?.let { row.bucketHour to it }
                }
                .sortedBy { it.first }
            val liveAmount = if (liveBalances != null) {
                liveBalances[meta.kernelAssetId] ?: BigDecimal.ZERO
            } else {
                meta.balance.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: BigDecimal.ZERO
            }
            if (sortedDeltas.isEmpty() && liveAmount.signum() <= 0) continue
            val livePrice = meta.priceUsd.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: BigDecimal.ZERO
            series.add(
                AssetBalanceSeries(
                    assetId = meta.assetId,
                    liveAmount = liveAmount,
                    livePriceUsd = livePrice,
                    sortedDeltas = sortedDeltas,
                ),
            )
        }
        return series
    }

    private suspend fun computeLocalPrivacySeries(
        assets: List<AssetBalanceSeries>,
        range: BalanceHistoryRange,
    ): PrivacySeries {
        val spec = specFor(range)
        val isAll = spec.granularity == GRANULARITY_ALL
        val now = clock()
        val allContext = if (isAll) resolveAllWindowContext(assets, now) else null
        val lastBucket = if (allContext != null) {
            if (allContext.buckets.isEmpty()) return PrivacySeries()
            allContext.lastBucket
        } else {
            spec.lastBucket(now)
        }
        val windowStart = allContext?.windowStart ?: spec.windowStart(lastBucket)
        // Price sync fetches exactly these buckets, so display and sync share one unified sampling grid.
        val gridBuckets = allContext?.buckets ?: spec.buildGrid(windowStart, lastBucket)
        if (gridBuckets.isEmpty()) return PrivacySeries()

        val trackedAssetIds = assets
            .filter { trackedPeakValueUsd(it, windowStart) != null }
            .map { it.assetId }
            .distinct()

        val trackedPrices = if (trackedAssetIds.isEmpty()) {
            emptyList()
        } else {
            assetPriceHistoryDao.ensurePriceCacheVersion()
            loadPricesSince(trackedAssetIds, spec.granularity, windowStart)
                .filter { it.bucketAt <= lastBucket && it.bucketAt <= now }
        }
        val maxBucket = minOf(lastBucket, now)
        val cachedUntrackedPrices = allContext?.cachedUntrackedPrices
            ?.filter { it.bucketAt in windowStart..maxBucket }
            .orEmpty()
        val prices = if (cachedUntrackedPrices.isEmpty()) trackedPrices else trackedPrices + cachedUntrackedPrices

        if (isAll && trackedAssetIds.isNotEmpty()) {
            val statesByAsset = loadSyncStates(trackedAssetIds).associateBy { it.assetId }
            val cachedBucketsByAsset = trackedPrices
                .groupBy({ it.assetId }, { it.bucketAt })
                .mapValues { (_, list) -> list.toSet() }
            val hasPendingAllSync = trackedAssetIds.any { assetId ->
                val state = statesByAsset[assetId]
                state == null ||
                    state.allSyncedTo <= 0L ||
                    state.allSyncedFrom <= 0L ||
                    (state.allSyncedFrom != windowStart && !cachedBucketsByAsset[assetId].orEmpty().containsAll(gridBuckets))
            }
            if (hasPendingAllSync) {
                return PrivacySeries()
            }
        } else if (prices.isEmpty() && trackedAssetIds.isNotEmpty()) {
            val syncedIds = loadSyncStates(trackedAssetIds)
                .filter { it.syncedTo(spec.granularity) > 0L }
                .mapTo(mutableSetOf()) { it.assetId }
            if (syncedIds.size < trackedAssetIds.size) {
                return PrivacySeries()
            }
        }

        val priceQueryAssetIds = if (isAll) assets.map { it.assetId }.distinct() else trackedAssetIds
        val finerPrices = if (priceQueryAssetIds.isEmpty() || spec.granularity <= GRANULARITY_HOURLY) {
            emptyList()
        } else {
            (GRANULARITY_HOURLY until spec.granularity).flatMap { granularity ->
                loadPricesSince(priceQueryAssetIds, granularity, windowStart)
            }
        }

        val timestamps = gridBuckets.filter { it < now } + now
        val series = WalletBalanceCalculator.computeValueAndPnlSeries(
            assets = assets,
            storedPricesByAsset = prices.groupBy { it.assetId },
            finerPricesByAsset = finerPrices.groupBy { it.assetId },
            timestamps = timestamps,
            endTime = now,
            trackedAssetIds = trackedAssetIds.toSet(),
            hasLeadIn = !isAll,
        )
        return PrivacySeries(
            values = series.valuePoints,
            pnlPoints = series.pnlPoints,
            leadInValueUsd = series.leadInValueUsd,
            missingPricesByTimestamp = series.missingPricesByTimestamp,
        )
    }

    private suspend fun syncPrices(
        assets: List<AssetBalanceSeries>,
        states: Map<String, AssetPriceSyncState>,
        spec: GranularitySpec,
        buckets: List<Long>,
        isResampled: Boolean,
        windowStart: Long,
        lastBucket: Long,
        forceRefresh: Boolean,
    ): Boolean {
        val neededAssetsByBucket = mutableMapOf<Long, MutableSet<String>>()
        val leadingYearBuckets = if (spec.calendarUnit == CalendarUnit.YEAR) buckets.take(2).toSet() else emptySet()
        for (asset in assets) {
            val assetId = asset.assetId
            val initialState = states[assetId]
            val previous = initialState?.syncedTo(spec.granularity) ?: 0L
            val allSyncedFrom = initialState?.allSyncedFrom ?: 0L
            val fullWindow = forceRefresh || previous <= 0L || previous > lastBucket || previous < windowStart
            val previousWasDense = allSyncedFrom > 0L &&
                previous >= allSyncedFrom &&
                (previous - allSyncedFrom) <= (spec.maxBuckets - 1) * spec.bucketMillis
            // A successful zero quote leaves no row. Sparse ALL windows can shift samples on roll or anchor change.
            val neededBuckets = when {
                fullWindow -> buckets
                spec.pruneWindow -> buckets.filter { it > previous || it in leadingYearBuckets }
                !isResampled && allSyncedFrom <= 0L -> buckets.filter { it > previous }
                !isResampled && previousWasDense -> buckets.filter { it > previous || it < allSyncedFrom }
                else -> buckets
            }
            for (bucket in neededBuckets) {
                neededAssetsByBucket.getOrPut(bucket) { linkedSetOf() }.add(assetId)
            }
        }
        val neededBucketsUnion = neededAssetsByBucket.keys.sorted()
        val prices = assets.associate { it.assetId to mutableMapOf<Long, AssetPriceHistory>() }
        if (!forceRefresh && neededBucketsUnion.isNotEmpty()) {
            val chunkSize = (SQLITE_BIND_CHUNK_SIZE - neededBucketsUnion.size).coerceAtLeast(1)
            for (ids in prices.keys.chunked(chunkSize)) {
                for (row in assetPriceHistoryDao.pricesAtBuckets(ids, neededBucketsUnion)) {
                    if (row.assetId !in neededAssetsByBucket.getValue(row.bucketAt)) continue
                    val byBucket = prices.getValue(row.assetId)
                    if (row.granularity == spec.granularity || row.bucketAt !in byBucket) {
                        byBucket[row.bucketAt] = row.copy(granularity = spec.granularity)
                    }
                }
            }
        }

        val batches = neededBucketsUnion.flatMap { bucket ->
            neededAssetsByBucket.getValue(bucket)
                .filter { bucket !in prices.getValue(it) }
                .chunked(TICKER_BATCH_SIZE)
                .map { bucket to it }
        }
        var firstFailure: Throwable? = null
        val failedAssets = mutableSetOf<String>()
        for (group in batches.chunked(PRICE_FETCH_PARALLELISM)) {
            val results = coroutineScope {
                group.map { (bucket, ids) ->
                    async {
                        try {
                            Result.success(fetchPrices(bucket, ids, spec.granularity))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }
                }.awaitAll()
            }
            results.forEachIndexed { index, result ->
                result.onSuccess { rows ->
                    for (row in rows) prices.getValue(row.assetId)[row.bucketAt] = row
                }.onFailure { failure ->
                    failedAssets.addAll(group[index].second)
                    if (firstFailure == null) firstFailure = failure
                }
            }
        }

        val latestBucket = buckets.last()
        var anyUpdated = false
        for (asset in assets) {
            val assetId = asset.assetId
            val rows = prices.getValue(assetId)
            if (assetId in failedAssets) {
                if (rows.isNotEmpty() && assetPriceHistoryDao.insertIgnoreListSuspend(rows.values.toList()).any { it != -1L }) {
                    anyUpdated = true
                }
                continue
            }
            if (assetId in neededAssetsByBucket[latestBucket].orEmpty() && latestBucket !in rows && asset.livePriceUsd.signum() > 0 &&
                (rows.isNotEmpty() || assetPriceHistoryDao.hasPrices(assetId, spec.granularity))
            ) {
                rows[latestBucket] = AssetPriceHistory(assetId, spec.granularity, latestBucket, asset.livePriceUsd.toPlainString())
            }
            syncStateMutex.withLock {
                val latest = assetPriceHistoryDao.syncStates(listOf(assetId)).firstOrNull() ?: emptySyncState(assetId)
                val previous = latest.syncedTo(spec.granularity)
                val clear = forceRefresh || previous > lastBucket || (previous > 0L && previous < windowStart)
                var next = latest.withSyncedTo(spec.granularity, lastBucket)
                if (spec.granularity == GRANULARITY_ALL) {
                    next = next.copy(allSyncedFrom = windowStart)
                }
                assetPriceHistoryDao.saveSyncResult(
                    assetId = assetId,
                    clearGranularities = if (clear) setOf(spec.granularity) else emptySet(),
                    upsertItems = if (clear) rows.values.toList() else emptyList(),
                    insertIgnoreItems = if (clear) emptyList() else rows.values.toList(),
                    pruneCutoffs = if (spec.pruneWindow) mapOf(spec.granularity to windowStart) else emptyMap(),
                    syncState = next,
                )
            }
            anyUpdated = true
        }
        firstFailure?.let {
            if (!anyUpdated) throw it
            Timber.e(it)
        }
        if (anyUpdated) {
            priceCacheGeneration.incrementAndGet()
        }
        return anyUpdated
    }

    private suspend fun fetchPrices(bucket: Long, ids: List<String>, granularity: Int): List<AssetPriceHistory> {
        val request = TickersRequest(ids, DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(bucket)))
        var attempt = 0
        while (true) {
            try {
                val response = priceFetchPermits.withPermit { tokenService.tickers(request) }
                if (response.isSuccess) {
                    val tickers = response.data
                    if (tickers == null || tickers.size != ids.size) {
                        throw IOException("Expected ${ids.size} tickers, got ${tickers?.size}")
                    }
                    return tickers.mapIndexedNotNull { index, ticker ->
                        val price = ticker.priceUsd.toBigDecimalOrNull() ?: return@mapIndexedNotNull null
                        if (price.signum() <= 0) return@mapIndexedNotNull null
                        AssetPriceHistory(ids[index], granularity, bucket, price.toPlainString())
                    }
                }
                if (response.errorCode != 429 || attempt >= MAX_RATE_LIMIT_RETRIES) {
                    throw IOException("tickers: ${response.errorCode}")
                }
            } catch (e: HttpException) {
                if (e.code() != 429 || attempt >= MAX_RATE_LIMIT_RETRIES) {
                    throw IOException("tickers: HTTP ${e.code()}", e)
                }
            }
            retryDelay(1000L shl attempt)
            attempt++
        }
    }

    private fun trackedPeakValueUsd(asset: AssetBalanceSeries, windowStart: Long): BigDecimal? {
        if (asset.livePriceUsd.signum() <= 0) return null
        val peakAmount = WalletBalanceCalculator.peakAmountInWindow(
            sortedDeltas = asset.sortedDeltas,
            liveAmount = asset.liveAmount,
            windowStart = windowStart,
        )
        if (peakAmount.signum() <= 0) return null
        val peakValue = peakAmount * asset.livePriceUsd
        return peakValue.takeIf { it >= MIN_TRACKED_VALUE_USD }
    }

    private suspend fun loadSyncStates(assetIds: List<String>): List<AssetPriceSyncState> =
        assetIds.distinct().chunked(SQLITE_BIND_CHUNK_SIZE).flatMap { chunk ->
            assetPriceHistoryDao.syncStates(chunk)
        }

    private suspend fun loadPricesSince(
        assetIds: List<String>,
        granularity: Int,
        fromBucket: Long,
    ): List<AssetPriceHistory> =
        assetIds.distinct().chunked(SQLITE_BIND_CHUNK_SIZE).flatMap { chunk ->
            assetPriceHistoryDao.pricesSince(chunk, granularity, fromBucket)
        }

    private fun emptySyncState(assetId: String) = AssetPriceSyncState(assetId, 0L, 0L, 0L, 0L, 0L, 0L)

    private fun AssetPriceSyncState.syncedTo(granularity: Int): Long = when (granularity) {
        GRANULARITY_HOURLY -> hourlySyncedTo
        GRANULARITY_HOUR_6 -> hour6SyncedTo
        GRANULARITY_DAILY -> dailySyncedTo
        GRANULARITY_WEEKLY -> weeklySyncedTo
        GRANULARITY_ALL -> allSyncedTo
        else -> 0L
    }

    private fun AssetPriceSyncState.withSyncedTo(granularity: Int, syncedTo: Long): AssetPriceSyncState =
        when (granularity) {
            GRANULARITY_HOURLY -> copy(hourlySyncedTo = syncedTo)
            GRANULARITY_HOUR_6 -> copy(hour6SyncedTo = syncedTo)
            GRANULARITY_DAILY -> copy(dailySyncedTo = syncedTo)
            GRANULARITY_WEEKLY -> copy(weeklySyncedTo = syncedTo)
            GRANULARITY_ALL -> copy(allSyncedTo = syncedTo)
            else -> this
        }

    private data class CategorizedPrivacySpotHoldings(
        val holdingsByCategory: Map<WalletAssetCategory, List<WalletAssetHolding>>,
        val hasCollectibles: Boolean,
    )

    private suspend fun loadLivePrivacyBalancesByKernel(): Map<String, BigDecimal>? {
        if (outputDao.findLatestOutputSequence() == null) return null
        return SyncPrivacyBalanceHistoryJob.sumOutputAmountsByKernel(outputDao.findUnspentOutputAmounts())
    }

    private suspend fun loadCategorizedPrivacySpotHoldings(): CategorizedPrivacySpotHoldings {
        if (outputDao.findLatestOutputSequence() == null) {
            return CategorizedPrivacySpotHoldings(
                holdingsByCategory = mapOf(
                    WalletAssetCategory.ASSETS to toSpotHoldings(tokenDao.findVisibleAssetBalances()),
                    WalletAssetCategory.COLLECTIBLES to emptyList(),
                ),
                hasCollectibles = false,
            )
        }
        val unspentOutputs = outputDao.findUnspentOutputAmounts()
        if (unspentOutputs.isEmpty()) {
            return CategorizedPrivacySpotHoldings(
                holdingsByCategory = mapOf(
                    WalletAssetCategory.ASSETS to emptyList(),
                    WalletAssetCategory.COLLECTIBLES to emptyList(),
                ),
                hasCollectibles = false,
            )
        }
        val balancesByKernel = SyncPrivacyBalanceHistoryJob.sumOutputAmountsByKernel(unspentOutputs)
        val metasByKernel = balancesByKernel.keys.chunked(SQLITE_BIND_CHUNK_SIZE)
            .flatMap { chunk -> tokenDao.findPrivacyAssetMetasByKernelIds(chunk) }
            .filter { it.hidden != true }
            .associateBy { it.kernelAssetId }
        val assets = balancesByKernel.mapNotNull { (kernelId, balance) ->
            val meta = metasByKernel[kernelId] ?: return@mapNotNull null
            AssetBalance(
                assetId = meta.assetId,
                balance = balance.toPlainString(),
                priceUsd = meta.priceUsd,
                changeUsd = meta.changeUsd,
            )
        }

        return CategorizedPrivacySpotHoldings(
            holdingsByCategory = mapOf(
                WalletAssetCategory.ASSETS to toSpotHoldings(assets),
                WalletAssetCategory.COLLECTIBLES to emptyList(),
            ),
            hasCollectibles = false,
        )
    }

    private suspend fun loadPrivacySpotHoldings(): List<WalletAssetHolding> =
        loadCategorizedPrivacySpotHoldings().holdingsByCategory.values.flatten()

    private fun toSpotHoldings(assets: List<AssetBalance>): List<WalletAssetHolding> {
        val spotByAsset = linkedMapOf<String, WalletAssetHolding>()
        for (asset in assets) {
            val balance = asset.balance.toBigDecimalOrNull() ?: BigDecimal.ZERO
            val price = asset.priceUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO
            val changeRatio = asset.changeUsd.toBigDecimalOrNull()
            val existing = spotByAsset[asset.assetId]
            spotByAsset[asset.assetId] = if (existing == null) {
                WalletAssetHolding(asset.assetId, balance, price, changeRatio)
            } else {
                existing.copy(
                    amount = existing.amount + balance,
                    priceUsd = existing.priceUsd.takeIf { it.signum() > 0 } ?: price,
                    changeRatio = existing.changeRatio ?: changeRatio,
                )
            }
        }
        return spotByAsset.values.toList()
    }
}
