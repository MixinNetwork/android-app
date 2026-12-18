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
import one.mixin.android.db.OutputDao
import one.mixin.android.db.TokenDao
import one.mixin.android.db.web3.AssetPriceHistoryDao
import one.mixin.android.db.web3.PrivacyBalanceHistoryDao
import one.mixin.android.db.web3.vo.AssetBalance
import one.mixin.android.db.web3.vo.AssetPriceHistory
import one.mixin.android.db.web3.vo.AssetPriceHistory.Companion.GRANULARITY_ALL
import one.mixin.android.db.web3.vo.AssetPriceHistory.Companion.GRANULARITY_DAILY
import one.mixin.android.db.web3.vo.AssetPriceHistory.Companion.GRANULARITY_HOURLY
import one.mixin.android.db.web3.vo.AssetPriceHistory.Companion.GRANULARITY_HOUR_6
import one.mixin.android.db.web3.vo.AssetPriceHistory.Companion.GRANULARITY_WEEKLY
import one.mixin.android.db.web3.vo.AssetPriceSyncState
import one.mixin.android.job.SyncPrivacyBalanceHistoryJob
import retrofit2.HttpException
import timber.log.Timber
import java.io.IOException
import java.math.BigDecimal
import java.time.Instant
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
        )
        private val weeklySpec = GranularitySpec(
            granularity = GRANULARITY_WEEKLY,
            bucketMillis = WEEK_MILLIS,
            maxBuckets = WEEKLY_MAX_BUCKETS,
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

        private fun bucketStart(time: Long, bucketSize: Long): Long =
            Math.floorDiv(time, bucketSize) * bucketSize
    }

    private data class GranularitySpec(
        val granularity: Int,
        val bucketMillis: Long,
        val maxBuckets: Int,
        val pruneWindow: Boolean = true,
    ) {
        fun lastBucket(now: Long): Long = bucketStart(now, bucketMillis)
        fun windowStart(lastBucket: Long): Long = lastBucket - (maxBuckets - 1) * bucketMillis

        fun buckets(start: Long, last: Long): List<Long> =
            List(((last - start) / bucketMillis).toInt() + 1) { start + it * bucketMillis }

        fun sampleIndices(grid: List<Long>): List<Int> = if (grid.size <= maxBuckets) {
            grid.indices.toList()
        } else {
            List(maxBuckets) { it * grid.lastIndex / (maxBuckets - 1) }.distinct()
        }
    }

    private fun specFor(range: BalanceHistoryRange): GranularitySpec = when (range) {
        BalanceHistoryRange.D1 -> hourlySpec
        BalanceHistoryRange.W1 -> hour6Spec
        BalanceHistoryRange.M1 -> dailySpec
        BalanceHistoryRange.Y1 -> weeklySpec
        BalanceHistoryRange.ALL -> allSpec
    }

    private fun resolveWindowStart(
        spec: GranularitySpec,
        assets: List<AssetBalanceSeries>,
        lastBucket: Long,
    ): Long {
        if (spec.pruneWindow) return spec.windowStart(lastBucket)
        val earliest = assets
            .asSequence()
            .flatMap { it.sortedDeltas.asSequence() }
            .map { it.first }
            .filter { it > 0L }
            .minOrNull()
            ?: return weeklySpec.windowStart(lastBucket)
        return bucketStart(earliest, spec.bucketMillis).coerceAtMost(lastBucket)
    }

    /**
     * Returns true when SyncPrivacyBalanceHistoryJob needs to run (initial sync not completed,
     * a new UTC hour started since the last run, or live synced privacy balances drifted from deltas).
     */
    suspend fun shouldScheduleHistorySync(userId: String): Boolean {
        val state = privacyBalanceHistoryDao.getSyncState(userId) ?: return true
        if (!state.completed) return true
        val currentHour = SyncPrivacyBalanceHistoryJob.floorToHour(clock())
        if (currentHour > state.syncedToHour) return true
        val localLatestSequence = outputDao.findLatestOutputSequence() ?: return false
        if (localLatestSequence < state.lastSequence) return false
        val liveBalances = SyncPrivacyBalanceHistoryJob.sumOutputAmountsByKernel(outputDao.findUnspentOutputAmounts())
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
            val (values, pnls) = computeLocalPrivacySeries(assets, range)
            (values.size >= 2 && values.any { it.valueUsd.signum() > 0 }) ||
                (pnls.size >= 2 && pnls.any { it.valueUsd.signum() != 0 })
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
        val (values, _) = computeLocalPrivacySeries(assets, range)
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
        val change = categoryBreakdown.fold(BigDecimal.ZERO) { acc, item -> acc + item.todayChangeUsd }
        val header = WalletBalanceDetailData(
            currentTotalUsd = total,
            todayChange = WalletBalanceCalculator.todayChangeWithPercentage(change, total),
            categoryBreakdown = categoryBreakdown,
        )
        val assets = loadPrivacyAssetSeries(userId) ?: return header
        if (assets.isEmpty()) return header

        val (values, pnls) = computeLocalPrivacySeries(assets, range)
        return header.copy(valuePoints = values, pnlPoints = pnls)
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
            val lastBucket = spec.lastBucket(now)
            val windowStart = resolveWindowStart(spec, assets, lastBucket)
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
                val needsEarlierAllBackfill = spec.granularity == GRANULARITY_ALL &&
                    ((state?.allSyncedFrom ?: 0L) <= 0L || windowStart < (state?.allSyncedFrom ?: 0L))
                forceRefresh || syncedTo <= 0L || syncedTo != lastBucket || needsEarlierAllBackfill
            }.sortedByDescending { it.second }.map { it.first }.distinctBy { it.assetId }
            if (pending.isEmpty()) return@withLock false

            syncPrices(pending, states, spec, windowStart, lastBucket, forceRefresh)
        }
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
    ): Pair<List<BalanceHistoryPoint>, List<BalanceHistoryPoint>> {
        val spec = specFor(range)
        val now = clock()
        val lastBucket = spec.lastBucket(now)
        val windowStart = resolveWindowStart(spec, assets, lastBucket)
        val trackedAssetIds = assets
            .filter { trackedPeakValueUsd(it, windowStart) != null }
            .map { it.assetId }
            .distinct()

        val prices = if (trackedAssetIds.isEmpty()) {
            emptyList()
        } else {
            assetPriceHistoryDao.ensurePriceCacheVersion()
            loadPricesSince(trackedAssetIds, spec.granularity, windowStart)
                .filter { it.bucketAt <= lastBucket && it.bucketAt <= now }
        }
        if (prices.isEmpty() && trackedAssetIds.isNotEmpty()) {
            val syncedIds = loadSyncStates(trackedAssetIds)
                .filter { it.syncedTo(spec.granularity) > 0L }
                .mapTo(mutableSetOf()) { it.assetId }
            if (syncedIds.size < trackedAssetIds.size) {
                return emptyList<BalanceHistoryPoint>() to emptyList()
            }
        }

        val grid = spec.buckets(windowStart, lastBucket)
        val timestamps = grid.filter { it < now } + now
        val (values, pnls) = WalletBalanceCalculator.computeValueAndPnlSeries(
            assets = assets,
            storedPricesByAsset = prices.groupBy { it.assetId },
            timestamps = timestamps,
            endTime = now,
        )
        if (grid.size <= spec.maxBuckets || values.isEmpty()) return values to pnls

        // Calculate PnL on the full weekly grid so holdings changes between samples still count.
        val indices = spec.sampleIndices(grid) + listOfNotNull(timestamps.lastIndex.takeIf { now > lastBucket })
        return indices.map { values[it] } to indices.map { pnls[it] }
    }

    private suspend fun syncPrices(
        assets: List<AssetBalanceSeries>,
        states: Map<String, AssetPriceSyncState>,
        spec: GranularitySpec,
        windowStart: Long,
        lastBucket: Long,
        forceRefresh: Boolean,
    ): Boolean {
        val grid = spec.buckets(windowStart, lastBucket)
        val buckets = spec.sampleIndices(grid).map { grid[it] }
        val neededAssetsByBucket = mutableMapOf<Long, MutableSet<String>>()
        for (asset in assets) {
            val assetId = asset.assetId
            val initialState = states[assetId]
            val previous = initialState?.syncedTo(spec.granularity) ?: 0L
            val allSyncedFrom = initialState?.allSyncedFrom ?: 0L
            val fullWindow = forceRefresh || previous <= 0L || previous > lastBucket || previous < windowStart
            // A successful zero quote leaves no row. Only long ALL can shift samples inside a synced interval.
            val neededBuckets = when {
                fullWindow -> buckets
                spec.pruneWindow -> buckets.filter { it > previous }
                grid.size <= spec.maxBuckets -> buckets.filter { it > previous || (allSyncedFrom > 0L && it < allSyncedFrom) }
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
            if (assetId in neededAssetsByBucket[lastBucket].orEmpty() && lastBucket !in rows && asset.livePriceUsd.signum() > 0 &&
                (rows.isNotEmpty() || assetPriceHistoryDao.hasPrices(assetId, spec.granularity))
            ) {
                rows[lastBucket] = AssetPriceHistory(assetId, spec.granularity, lastBucket, asset.livePriceUsd.toPlainString())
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
