package one.mixin.android.repository

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import one.mixin.android.api.service.RouteService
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
import one.mixin.android.vo.market.Price
import retrofit2.HttpException
import timber.log.Timber
import java.io.IOException
import java.math.BigDecimal
import javax.inject.Inject

class WalletBalanceHistoryRepository internal constructor(
    private val assetPriceHistoryDao: AssetPriceHistoryDao,
    private val privacyBalanceHistoryDao: PrivacyBalanceHistoryDao,
    private val tokenDao: TokenDao,
    private val outputDao: OutputDao,
    private val routeService: RouteService,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject
    constructor(
        assetPriceHistoryDao: AssetPriceHistoryDao,
        privacyBalanceHistoryDao: PrivacyBalanceHistoryDao,
        tokenDao: TokenDao,
        outputDao: OutputDao,
        routeService: RouteService,
    ) : this(
        assetPriceHistoryDao = assetPriceHistoryDao,
        privacyBalanceHistoryDao = privacyBalanceHistoryDao,
        tokenDao = tokenDao,
        outputDao = outputDao,
        routeService = routeService,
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

        // W1 populates D1 and Y1 populates M1 on initial sync; D1/M1 remain for incremental bucket updates.
        val PRE_SYNC_RANGES = listOf(
            BalanceHistoryRange.W1,
            BalanceHistoryRange.D1,
            BalanceHistoryRange.Y1,
            BalanceHistoryRange.M1,
            BalanceHistoryRange.ALL,
        )

        private const val PRICE_FETCH_PARALLELISM = 4
        private const val SQLITE_BIND_CHUNK_SIZE = 500
        private val MIN_TRACKED_VALUE_USD = BigDecimal("0.01")

        private val hourlySpec = GranularitySpec(
            granularity = GRANULARITY_HOURLY,
            bucketMillis = HOUR_MILLIS,
            maxBuckets = HOURLY_MAX_BUCKETS,
            apiType = BalanceHistoryRange.D1.priceHistoryType,
        )
        private val hour6Spec = GranularitySpec(
            granularity = GRANULARITY_HOUR_6,
            bucketMillis = HOUR_6_MILLIS,
            maxBuckets = HOUR_6_MAX_BUCKETS,
            apiType = BalanceHistoryRange.W1.priceHistoryType,
        )
        private val dailySpec = GranularitySpec(
            granularity = GRANULARITY_DAILY,
            bucketMillis = DAY_MILLIS,
            maxBuckets = DAILY_MAX_BUCKETS,
            apiType = BalanceHistoryRange.M1.priceHistoryType,
        )
        private val weeklySpec = GranularitySpec(
            granularity = GRANULARITY_WEEKLY,
            bucketMillis = WEEK_MILLIS,
            maxBuckets = WEEKLY_MAX_BUCKETS,
            apiType = BalanceHistoryRange.Y1.priceHistoryType,
        )
        private val allSpec = GranularitySpec(
            granularity = GRANULARITY_ALL,
            bucketMillis = WEEK_MILLIS,
            maxBuckets = ALL_MAX_BUCKETS,
            apiType = BalanceHistoryRange.ALL.priceHistoryType,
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

        private fun bucketStart(time: Long, bucketSize: Long): Long =
            Math.floorDiv(time, bucketSize) * bucketSize
    }

    private data class GranularitySpec(
        val granularity: Int,
        val bucketMillis: Long,
        val maxBuckets: Int,
        val apiType: String,
        val pruneWindow: Boolean = true,
    ) {
        fun lastBucket(now: Long): Long = bucketStart(now, bucketMillis)
        fun windowStart(lastBucket: Long): Long = lastBucket - (maxBuckets - 1) * bucketMillis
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

    /**
     * Strictly local-first 1D privacy wallet sparkline (<= 25 points), zero remote API requests.
     */
    suspend fun privacySparkline(userId: String): List<Float> {
        val assets = loadPrivacyAssetSeries(userId) ?: return emptyList()
        if (assets.isEmpty()) return emptyList()
        val (values, _) = computeLocalPrivacySeries(assets, BalanceHistoryRange.D1)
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

            val states = loadSyncStates(tracked.map { it.first.assetId }).associateBy { it.assetId }
            val pending = tracked.filter { (asset, _) ->
                val state = states[asset.assetId]
                val syncedTo = state?.syncedTo(spec.granularity) ?: 0L
                val needsEarlierAllBackfill = spec.granularity == GRANULARITY_ALL &&
                    ((state?.allSyncedFrom ?: 0L) <= 0L || windowStart < (state?.allSyncedFrom ?: 0L))
                forceRefresh || syncedTo <= 0L || syncedTo != lastBucket || needsEarlierAllBackfill
            }.sortedByDescending { it.second }.map { it.first }
            if (pending.isEmpty()) return@withLock false

            syncAssets(pending) { asset ->
                syncAssetForSpec(asset, spec, now, windowStart, states[asset.assetId], forceRefresh)
            }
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
            if (meta.hidden == true) continue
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

        val gridBuckets = buildBuckets(windowStart, lastBucket, spec.bucketMillis)
        val ordered = gridBuckets
            .asSequence()
            .filter { it < now }
            .distinct()
            .sorted()
            .toList()
        val fullHistorical = if (spec.pruneWindow) ordered.takeLast(spec.maxBuckets) else ordered
        val fullTimestamps = fullHistorical + now
        val (fullValues, fullPnls) = WalletBalanceCalculator.computeValueAndPnlSeries(
            assets = assets,
            storedPricesByAsset = prices.groupBy { it.assetId },
            timestamps = fullTimestamps,
            endTime = now,
        )
        if (!spec.pruneWindow && fullHistorical.size > spec.maxBuckets && spec.maxBuckets >= 2 && fullValues.size == fullTimestamps.size) {
            val lastHistoricalIdx = fullHistorical.lastIndex
            val sampledIndices = List(spec.maxBuckets) { i ->
                i * lastHistoricalIdx / (spec.maxBuckets - 1)
            }.distinct() + fullTimestamps.lastIndex
            return sampledIndices.map { fullValues[it] } to sampledIndices.map { fullPnls[it] }
        }
        return fullValues to fullPnls
    }

    private suspend fun syncAssetForSpec(
        asset: AssetBalanceSeries,
        spec: GranularitySpec,
        now: Long,
        windowStart: Long,
        initialState: AssetPriceSyncState?,
        forceRefresh: Boolean,
    ): Boolean {
        val assetId = asset.assetId
        val lastBucket = spec.lastBucket(now)
        val syncedTo = initialState?.syncedTo(spec.granularity) ?: 0L
        val syncedFrom = initialState?.allSyncedFrom ?: 0L
        val needsEarlierAllBackfill = spec.granularity == GRANULARITY_ALL &&
            (syncedFrom <= 0L || windowStart < syncedFrom)

        val clockRolledBack = syncedTo > lastBucket
        val fullWindow = forceRefresh || syncedTo <= 0L || clockRolledBack || syncedTo < windowStart || needsEarlierAllBackfill
        val gapStart = if (fullWindow) {
            windowStart
        } else {
            maxOf(windowStart, bucketStart(syncedTo, spec.bucketMillis) + spec.bucketMillis).coerceAtMost(lastBucket)
        }
        val apiType = chooseApiType(spec, fullWindow, now - gapStart)
        val prices = fetchPrices(assetId, apiType)

        return syncStateMutex.withLock {
            val latest = assetPriceHistoryDao.syncStates(listOf(assetId)).firstOrNull()
                ?: emptySyncState(assetId)
            val clearGranularities = mutableSetOf<Int>()
            val upsertItems = mutableListOf<AssetPriceHistory>()
            val insertIgnoreItems = mutableListOf<AssetPriceHistory>()
            val pruneCutoffs = mutableMapOf<Int, Long>()
            var nextState = latest

            fun applyGranularity(targetSpec: GranularitySpec, targetWindowStart: Long, force: Boolean) {
                val targetLast = targetSpec.lastBucket(now)
                val targetStart = targetWindowStart
                val currentLast = targetSpec.lastBucket(clock())
                val prevSynced = nextState.syncedTo(targetSpec.granularity)
                val targetRolledBack = prevSynced > currentLast
                val targetEarlierAllBackfill = targetSpec.granularity == GRANULARITY_ALL &&
                    (nextState.allSyncedFrom <= 0L || targetStart < nextState.allSyncedFrom)
                if (!targetRolledBack && prevSynced > targetLast) return
                if (!force && !targetEarlierAllBackfill && prevSynced == targetLast) return

                val targetFull = force || prevSynced <= 0L || targetRolledBack || prevSynced < targetStart || targetEarlierAllBackfill
                val nextBucket = bucketStart(prevSynced, targetSpec.bucketMillis) + targetSpec.bucketMillis
                val targetGapStart = if (targetFull || nextBucket > targetLast) {
                    targetStart
                } else {
                    maxOf(targetStart, nextBucket)
                }
                val buckets = buildBuckets(targetGapStart, targetLast, targetSpec.bucketMillis)
                val aligned = alignWithLiveFallback(prices, buckets, targetLast, asset.livePriceUsd)
                val rows = aligned.map { (time, price) ->
                    AssetPriceHistory(assetId, targetSpec.granularity, time, price.toPlainString())
                }
                val shouldClear = force || targetRolledBack || (targetFull && prevSynced > 0L)
                if (shouldClear) {
                    clearGranularities.add(targetSpec.granularity)
                    upsertItems.addAll(rows)
                } else {
                    insertIgnoreItems.addAll(rows)
                }
                if (targetSpec.pruneWindow) {
                    pruneCutoffs[targetSpec.granularity] = targetStart
                }
                nextState = nextState.withSyncedTo(targetSpec.granularity, targetLast)
                if (targetSpec.granularity == GRANULARITY_ALL) {
                    val nextAllSyncedFrom = if (targetFull || nextState.allSyncedFrom <= 0L) {
                        targetStart
                    } else {
                        minOf(nextState.allSyncedFrom, targetStart)
                    }
                    nextState = nextState.copy(allSyncedFrom = nextAllSyncedFrom)
                }
            }

            applyGranularity(spec, targetWindowStart = windowStart, force = forceRefresh)
            if (apiType == BalanceHistoryRange.W1.priceHistoryType && spec.granularity != GRANULARITY_HOURLY) {
                applyGranularity(hourlySpec, targetWindowStart = hourlySpec.windowStart(hourlySpec.lastBucket(now)), force = false)
            }
            if (apiType == BalanceHistoryRange.Y1.priceHistoryType && spec.granularity != GRANULARITY_DAILY) {
                applyGranularity(dailySpec, targetWindowStart = dailySpec.windowStart(dailySpec.lastBucket(now)), force = false)
            }
            if (clearGranularities.isEmpty() &&
                upsertItems.isEmpty() &&
                insertIgnoreItems.isEmpty() &&
                pruneCutoffs.isEmpty() &&
                nextState == latest
            ) {
                return@withLock false
            }

            assetPriceHistoryDao.saveSyncResult(
                assetId = assetId,
                clearGranularities = clearGranularities,
                upsertItems = upsertItems,
                insertIgnoreItems = insertIgnoreItems,
                pruneCutoffs = pruneCutoffs,
                syncState = nextState,
            )
            true
        }
    }

    private fun chooseApiType(spec: GranularitySpec, fullWindow: Boolean, lookbackMillis: Long): String {
        if (spec.granularity == GRANULARITY_HOURLY) return BalanceHistoryRange.D1.priceHistoryType
        if (fullWindow) return spec.apiType
        return when {
            lookbackMillis <= DAY_MILLIS - HOUR_MILLIS -> BalanceHistoryRange.D1.priceHistoryType
            lookbackMillis <= 7 * DAY_MILLIS - HOUR_6_MILLIS -> BalanceHistoryRange.W1.priceHistoryType
            lookbackMillis <= 30 * DAY_MILLIS - DAY_MILLIS && spec.granularity != GRANULARITY_HOUR_6 -> {
                BalanceHistoryRange.M1.priceHistoryType
            }
            else -> spec.apiType
        }
    }

    private fun buildBuckets(startBucket: Long, endBucket: Long, stepMillis: Long): List<Long> {
        if (startBucket > endBucket) return emptyList()
        val count = ((endBucket - startBucket) / stepMillis).toInt() + 1
        return List(count) { startBucket + it * stepMillis }
    }

    private fun alignWithLiveFallback(
        prices: List<Price>,
        buckets: List<Long>,
        lastBucket: Long,
        livePriceUsd: BigDecimal,
    ): List<Pair<Long, BigDecimal>> {
        val aligned = WalletBalanceCalculator.alignPricesToBuckets(prices, buckets)
        return if (aligned.lastOrNull()?.first != lastBucket && prices.isNotEmpty() && livePriceUsd.signum() > 0) {
            aligned + (lastBucket to livePriceUsd)
        } else {
            aligned
        }
    }

    private suspend fun syncAssets(
        assets: List<AssetBalanceSeries>,
        sync: suspend (AssetBalanceSeries) -> Boolean,
    ): Boolean {
        var anyUpdated = false
        var firstFailure: IOException? = null
        for (chunk in assets.chunked(PRICE_FETCH_PARALLELISM)) {
            val results = coroutineScope {
                chunk.map { asset ->
                    async {
                        try {
                            sync(asset) to null
                        } catch (e: HttpException) {
                            false to IOException("price history: HTTP ${e.code()}", e)
                        } catch (e: IOException) {
                            false to e
                        }
                    }
                }.awaitAll()
            }
            for ((updated, failure) in results) {
                if (updated) anyUpdated = true
                if (firstFailure == null && failure != null) firstFailure = failure
            }
        }
        if (anyUpdated) {
            firstFailure?.let { Timber.e(it) }
            return true
        }
        firstFailure?.let { throw it }
        return false
    }

    private suspend fun fetchPrices(assetId: String, apiType: String): List<Price> = priceFetchPermits.withPermit {
        val response = try {
            routeService.priceHistory(assetId, apiType)
        } catch (e: HttpException) {
            if (e.code() == 404) return@withPermit emptyList()
            throw IOException("price history: HTTP ${e.code()}", e)
        }
        when {
            response.isSuccess -> response.data?.data.orEmpty().sortedBy { it.unix }
            response.errorCode == 404 -> emptyList()
            else -> throw IOException("price history: ${response.errorCode}")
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
        val (collectibleOutputs, assetOutputs) = unspentOutputs.partition { it.isCollectible }
        val assetBalancesByKernel = SyncPrivacyBalanceHistoryJob.sumOutputAmountsByKernel(assetOutputs)
        val collectibleBalancesByKernel = SyncPrivacyBalanceHistoryJob.sumOutputAmountsByKernel(collectibleOutputs)
        val kernelIds = linkedSetOf<String>().apply {
            addAll(assetBalancesByKernel.keys)
            addAll(collectibleBalancesByKernel.keys)
        }
        val metasByKernel = kernelIds.toList().chunked(SQLITE_BIND_CHUNK_SIZE)
            .flatMap { chunk -> tokenDao.findPrivacyAssetMetasByKernelIds(chunk) }
            .filter { it.hidden != true }
            .associateBy { it.kernelAssetId }

        fun toCategoryHoldings(balances: Map<String, BigDecimal>): List<WalletAssetHolding> {
            val items = balances.mapNotNull { (kernelId, balance) ->
                val meta = metasByKernel[kernelId] ?: return@mapNotNull null
                AssetBalance(
                    assetId = meta.assetId,
                    balance = balance.toPlainString(),
                    priceUsd = meta.priceUsd,
                    changeUsd = meta.changeUsd,
                )
            }
            return toSpotHoldings(items)
        }

        return CategorizedPrivacySpotHoldings(
            holdingsByCategory = mapOf(
                WalletAssetCategory.ASSETS to toCategoryHoldings(assetBalancesByKernel),
                WalletAssetCategory.COLLECTIBLES to toCategoryHoldings(collectibleBalancesByKernel),
            ),
            hasCollectibles = collectibleBalancesByKernel.isNotEmpty(),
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
