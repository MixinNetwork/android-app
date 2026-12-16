package one.mixin.android.repository

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okhttp3.ResponseBody.Companion.toResponseBody
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.ResponseError
import one.mixin.android.db.web3.vo.AssetBalance
import one.mixin.android.db.web3.vo.AssetPriceHistory
import one.mixin.android.db.web3.vo.AssetPriceHistory.Companion.GRANULARITY_ALL
import one.mixin.android.db.web3.vo.AssetPriceHistory.Companion.GRANULARITY_DAILY
import one.mixin.android.db.web3.vo.AssetPriceHistory.Companion.GRANULARITY_HOURLY
import one.mixin.android.db.web3.vo.AssetPriceHistory.Companion.GRANULARITY_HOUR_6
import one.mixin.android.db.web3.vo.AssetPriceHistory.Companion.GRANULARITY_WEEKLY
import one.mixin.android.db.web3.vo.AssetPriceSyncState
import one.mixin.android.db.web3.vo.OutputAmount
import one.mixin.android.db.web3.vo.PrivacyAssetMeta
import one.mixin.android.db.web3.vo.PrivacyBalanceHourlyDelta
import one.mixin.android.db.web3.vo.PrivacyBalanceHourlyDelta.Companion.BASELINE_BUCKET
import one.mixin.android.db.web3.vo.PrivacyBalanceSyncState
import one.mixin.android.job.SyncPrivacyBalanceHistoryJob
import one.mixin.android.ui.wallet.components.formatPnlAxisLabel
import one.mixin.android.ui.wallet.components.nicePnlAxisStep
import one.mixin.android.ui.wallet.components.hasRenderableChart
import one.mixin.android.ui.wallet.components.normalizeFiatDisplayChange
import one.mixin.android.vo.market.HistoryPrice
import one.mixin.android.vo.market.Price
import one.mixin.android.vo.safe.Output
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.Instant
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WalletBalanceCalculatorTest {
    private val hour = WalletBalanceHistoryRepository.HOUR_MILLIS
    private val day = WalletBalanceHistoryRepository.DAY_MILLIS
    private val week = WalletBalanceHistoryRepository.WEEK_MILLIS

    // Aligned to every bucket size so all four granularities share the same last bucket.
    private val base = 3000 * week
    private val userId = "privacy-user"
    private val btcMeta = PrivacyAssetMeta(
        assetId = "btc",
        kernelAssetId = "k-btc",
        balance = "2",
        priceUsd = "123",
        changeUsd = "0.23",
        hidden = false,
    )
    private val btcBalance = AssetBalance("btc", "2", "123", "0.23")
    private val btcBaseline = listOf(PrivacyBalanceHourlyDelta("k-btc", BASELINE_BUCKET, "2"))
    private val completedState = PrivacyBalanceSyncState(
        userId = userId,
        lastSequence = 100L,
        anchorHour = base - 365 * day,
        syncedToHour = base,
        lastPrunedAt = base,
        completed = true,
    )

    @Test
    fun todayChangeFormulaHandlesRatioZeroChangeAndBoundaries() {
        val holdings = listOf(
            WalletAssetHolding("a", "2".toBigDecimal(), "60".toBigDecimal(), "0.20".toBigDecimal()),
            WalletAssetHolding("stable", "100".toBigDecimal(), BigDecimal.ONE, BigDecimal.ZERO),
            WalletAssetHolding("bad-r", "1".toBigDecimal(), "50".toBigDecimal(), "-1.0".toBigDecimal()),
            WalletAssetHolding("zero-bal", BigDecimal.ZERO, "100".toBigDecimal(), "0.5".toBigDecimal()),
        )
        val (change, total) = WalletBalanceCalculator.todayChange(holdings)
        assertAmount("20", change)
        assertAmount("270", total)

        val result = WalletBalanceCalculator.todayChangeWithPercentage(change, total)
        assertNotNull(result)
        assertAmount("8.00", result.second)
        assertNull(WalletBalanceCalculator.todayChangeWithPercentage(BigDecimal.ZERO, BigDecimal.ZERO))
        assertNull(WalletBalanceCalculator.todayChangeWithPercentage("100".toBigDecimal(), "100".toBigDecimal()))
    }

    @Test
    fun bucketAlignmentOmitsLeadingBucketsAndIgnoresInvalidQuotes() {
        val prices = listOf(Price("0", 50L), Price("7", 150L), Price("bad", 200L), Price("9", 250L), Price("20", 301L))
        val aligned = WalletBalanceCalculator.alignPricesToBuckets(prices, listOf(100L, 200L, 300L))
        assertEquals(listOf(200L to BigDecimal("7"), 300L to BigDecimal("9")), aligned)
    }

    @Test
    fun timeVaryingHoldingsComputePriceOnlyPnlWithoutDepositNoise() {
        val t0 = base - 2 * hour
        val t1 = base - hour
        val t2 = base
        val timestamps = listOf(t0, t1, t2)
        // Hold 1 BTC from baseline, deposit +1 BTC at t1 (price $120), price moves $100 -> $120 -> $130.
        val assets = listOf(
            AssetBalanceSeries(
                assetId = "btc",
                liveAmount = BigDecimal("2"),
                livePriceUsd = BigDecimal("130"),
                sortedDeltas = listOf(
                    BASELINE_BUCKET to BigDecimal("1"),
                    t1 to BigDecimal("1"),
                ),
            ),
        )
        val prices = mapOf(
            "btc" to listOf(
                AssetPriceHistory("btc", GRANULARITY_HOURLY, t0, "100"),
                AssetPriceHistory("btc", GRANULARITY_HOURLY, t1, "120"),
                AssetPriceHistory("btc", GRANULARITY_HOURLY, t2, "130"),
            ),
        )

        val (values, pnls) = WalletBalanceCalculator.computeValueAndPnlSeries(assets, prices, timestamps, t2)
        assertEquals(3, values.size)
        assertAmount("100", values[0].valueUsd)
        assertAmount("240", values[1].valueUsd)
        assertAmount("260", values[2].valueUsd)
        assertAmount("0", pnls[0].valueUsd)
        assertAmount("20", pnls[1].valueUsd)
        assertAmount("40", pnls[2].valueUsd)
    }

    @Test
    fun fullWithdrawalLocksInRealizedPnlAndIgnoresLaterPriceCrash() {
        val t0 = base - 2 * hour
        val t1 = base - hour
        val t2 = base
        val assets = listOf(
            AssetBalanceSeries(
                assetId = "eth",
                liveAmount = BigDecimal.ZERO,
                livePriceUsd = BigDecimal("80"),
                sortedDeltas = listOf(
                    BASELINE_BUCKET to BigDecimal("1"),
                    t1 to BigDecimal("-1"),
                ),
            ),
        )
        val prices = mapOf(
            "eth" to listOf(
                AssetPriceHistory("eth", GRANULARITY_HOURLY, t0, "100"),
                AssetPriceHistory("eth", GRANULARITY_HOURLY, t1, "120"),
                AssetPriceHistory("eth", GRANULARITY_HOURLY, t2, "80"),
            ),
        )

        val (values, pnls) = WalletBalanceCalculator.computeValueAndPnlSeries(assets, prices, listOf(t0, t1, t2), t2)
        assertAmount("100", values[0].valueUsd)
        assertAmount("0", values[1].valueUsd)
        assertAmount("0", values[2].valueUsd)
        assertAmount("0", pnls[0].valueUsd)
        assertAmount("20", pnls[1].valueUsd)
        assertAmount("20", pnls[2].valueUsd)
    }

    @Test
    fun utxoAccumulationStartsFromSequenceZeroIncludesInscriptionsAndRetainsFullHistory() {
        val twoYearsAgo = base - 730 * day
        val beforeWindow = Instant.ofEpochMilli(twoYearsAgo - 2 * hour).toString()
        val beforeWindowLater = Instant.ofEpochMilli(twoYearsAgo - hour).toString()
        val inWindow1 = Instant.ofEpochMilli(base - 3 * hour + 15 * MINUTE).toString()
        val inWindow1SameHour = Instant.ofEpochMilli(base - 3 * hour + 45 * MINUTE).toString()
        val inWindow2 = Instant.ofEpochMilli(base - hour + 10 * MINUTE).toString()

        val outputs = listOf(
            // Sequence 0 unspent 2 years ago -> retained at its actual UTC hour bucket.
            output(seq = 0L, asset = "k-btc", amount = "1.5", state = "unspent", createdAt = beforeWindow),
            // Created and spent 2 years ago in different hours -> both retained for ALL history.
            output(seq = 1L, asset = "k-btc", amount = "5", state = "spent", createdAt = beforeWindow, spentAt = beforeWindowLater),
            // Inscription output -> included alongside fungible asset UTXOs.
            output(seq = 2L, asset = "k-nft", amount = "1", state = "unspent", createdAt = inWindow1, inscriptionHash = "hash"),
            // Created and spent in same UTC hour -> nets to 0, skipped.
            output(seq = 3L, asset = "k-btc", amount = "2", state = "spent", createdAt = inWindow1, spentAt = inWindow1SameHour),
            // Created 2 years ago, spent recently -> +0.5 at old hour, -0.5 at base-hour.
            output(seq = 4L, asset = "k-btc", amount = "0.5", state = "spent", createdAt = beforeWindow, spentAt = inWindow2),
            // Signed output treated as spent at signedAt.
            output(seq = 5L, asset = "k-eth", amount = "3", state = "signed", createdAt = inWindow1, signedAt = inWindow2),
        )

        val (deltas, touched) = SyncPrivacyBalanceHistoryJob.accumulateOutputDeltas(
            outputs = outputs,
            lastSequence = -1L,
        )
        assertEquals(setOf("k-btc", "k-nft", "k-eth"), touched)
        assertAmount("7.0", deltas["k-btc" to (twoYearsAgo - 2 * hour)])
        assertAmount("-5", deltas["k-btc" to (twoYearsAgo - hour)])
        assertAmount("-0.5", deltas["k-btc" to (base - hour)])
        assertAmount("1", deltas["k-nft" to (base - 3 * hour)])
        assertAmount("3", deltas["k-eth" to (base - 3 * hour)])
        assertAmount("-3", deltas["k-eth" to (base - hour)])
        assertEquals(6, deltas.size)

        // Repeating the boundary sequence with lastSequence = 5L produces zero duplicates.
        val (dupDeltas, dupTouched) = SyncPrivacyBalanceHistoryJob.accumulateOutputDeltas(
            outputs = outputs,
            lastSequence = 5L,
        )
        assertTrue(dupDeltas.isEmpty())
        assertTrue(dupTouched.isEmpty())
    }

    @Test
    fun allRangeSyncsMultiYearHistoryWithoutPruningAndCapsDisplayPoints() = runBlocking {
        val now = base + 15 * MINUTE
        val twoYearsAgo = base - 104 * 7 * day
        val cache = PriceCache()
        val requestedTypes = mutableListOf<String>()
        val repo = createRepository(
            cache = cache,
            privacySyncState = completedState,
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "1", "100", "0", false)),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", twoYearsAgo, "1")),
            unspentOutputs = listOf(OutputAmount("k-btc", "1")),
            pricesFor = { _, type ->
                requestedTypes.add(type)
                (0..104).map { weekOffset ->
                    val ts = twoYearsAgo + weekOffset * 7 * day
                    Price((50 + weekOffset).toString(), ts)
                }
            },
            clock = { now },
        )

        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(listOf("ALL"), requestedTypes)
        assertTrue(cache.rows(GRANULARITY_ALL).size > 52)
        assertEquals(base, cache.states["btc"]?.allSyncedTo)

        val detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertTrue(detail.valuePoints.size in 2..53)
        assertEquals(twoYearsAgo, detail.valuePoints.first().timestamp)
        assertEquals(now, detail.valuePoints.last().timestamp)
        assertAmount("50", detail.valuePoints.first().valueUsd)
        assertAmount("100", detail.valuePoints.last().valueUsd)
    }

    @Test
    fun reconcileDiffsCountsAssetsAndInscriptionsAndReconcilesSpentAssetsToZero() {
        val deltas = listOf(
            PrivacyBalanceHourlyDelta("k-btc", BASELINE_BUCKET, "2"),
            PrivacyBalanceHourlyDelta("k-eth", BASELINE_BUCKET, "5"),
            PrivacyBalanceHourlyDelta("k-nft", BASELINE_BUCKET, "1"),
        )
        val liveBalances = SyncPrivacyBalanceHistoryJob.sumOutputAmountsByKernel(
            listOf(
                OutputAmount("k-btc", "1.0"),
                OutputAmount("k-btc", "0.25"),
                OutputAmount("k-nft", "1"),
                OutputAmount("k-new", "3"),
            ),
        )
        val diffs = SyncPrivacyBalanceHistoryJob.computeReconcileDiffs(deltas, liveBalances)
        assertAmount("-0.75", diffs["k-btc"])
        assertAmount("-5", diffs["k-eth"])
        assertNull(diffs["k-nft"])
        assertAmount("3", diffs["k-new"])
    }

    @Test
    fun inscriptionsIncludedInLiveSeriesSpotHoldingsAndReconcileCheck() = runBlocking {
        val cache = PriceCache()
        val t0 = base - hour
        cache.put(AssetPriceHistory("xin", GRANULARITY_HOURLY, t0, "100"))
        cache.put(AssetPriceHistory("xin", GRANULARITY_HOURLY, base, "110"))
        cache.states["xin"] = AssetPriceSyncState("xin", base, 0L, 0L, 0L)

        // Normal fungible balance in tokens_extra is 1 XIN, while local outputs also include a 2 XIN inscription UTXO.
        val xinMeta = PrivacyAssetMeta("xin", "k-xin", balance = "1", priceUsd = "110", changeUsd = "0.10", hidden = false)
        val xinDeltas = listOf(PrivacyBalanceHourlyDelta("k-xin", BASELINE_BUCKET, "3"))
        val repository = createRepository(
            cache = cache,
            privacyMetas = listOf(xinMeta),
            privacyAssets = listOf(AssetBalance("xin", "1", "110", "0.10")),
            privacyDeltas = xinDeltas,
            privacySyncState = completedState,
            unspentOutputs = listOf(
                OutputAmount("k-xin", "1", inscriptionHash = null),
                OutputAmount("k-xin", "2", inscriptionHash = "ins-hash"),
            ),
            clock = { base },
        )

        assertFalse(repository.shouldScheduleHistorySync(userId))
        val detail = repository.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertAmount("330", detail.currentTotalUsd)
        assertAmount("30", detail.todayChange?.first)
        assertEquals(24, detail.valuePoints.size)
        assertAmount("300", detail.valuePoints.first { it.timestamp == t0 }.valueUsd)
        assertAmount("330", detail.valuePoints.last().valueUsd)
        assertEquals(listOf(WalletAssetCategory.ASSETS), detail.categoryBreakdown.map { it.category })
        val assetsSummary = detail.categoryBreakdown.single()
        assertAmount("330", assetsSummary.valueUsd)
        assertAmount("100", assetsSummary.percentage)
        assertAmount("30", assetsSummary.todayChangeUsd)
    }

    @Test
    fun categoryBreakdownOmitsCollectiblesWhenAbsentOrZeroValue() {
        val emptyBreakdown = WalletBalanceCalculator.buildCategoryBreakdown(
            mapOf(
                WalletAssetCategory.ASSETS to listOf(WalletAssetHolding("btc", BigDecimal("1"), BigDecimal("100"), BigDecimal("0.1"))),
                WalletAssetCategory.COLLECTIBLES to emptyList(),
            ),
        )
        assertEquals(listOf(WalletAssetCategory.ASSETS), emptyBreakdown.map { it.category })
        assertAmount("100.00", emptyBreakdown.single().percentage)

        val unpricedBreakdown = WalletBalanceCalculator.buildCategoryBreakdown(
            mapOf(
                WalletAssetCategory.ASSETS to listOf(WalletAssetHolding("btc", BigDecimal("1"), BigDecimal("100"), BigDecimal("0.1"))),
                WalletAssetCategory.COLLECTIBLES to listOf(WalletAssetHolding("nft", BigDecimal("1"), BigDecimal.ZERO, null)),
            ),
        )
        assertEquals(listOf(WalletAssetCategory.ASSETS), unpricedBreakdown.map { it.category })
        assertAmount("100.00", unpricedBreakdown.single().percentage)
    }

    @Test
    fun syncStoresFourGranularitiesFillsGapsAndCapsRowsPerAsset() = runBlocking {
        var now = base + 30 * MINUTE
        val cache = PriceCache()
        cache.put(AssetPriceHistory("btc", GRANULARITY_HOURLY, base - 100 * hour, "1"))
        cache.put(AssetPriceHistory("btc", GRANULARITY_WEEKLY, base - 80 * week, "1"))
        val requests = mutableListOf<String>()
        val repository = createRepository(
            cache = cache,
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            pricesFor = { _, type ->
                requests.add(type)
                hourlyQuotes(now)
            },
            clock = { now },
        )

        for (range in BalanceHistoryRange.entries) {
            assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, range))
        }
        assertEquals(listOf("1D", "1W", "1M", "1Y", "ALL"), requests)
        assertEquals(24, cache.rows(GRANULARITY_HOURLY).size)
        assertEquals(28, cache.rows(GRANULARITY_HOUR_6).size)
        assertEquals(30, cache.rows(GRANULARITY_DAILY).size)
        assertEquals(52, cache.rows(GRANULARITY_WEEKLY).size)
        assertEquals(52, cache.rows(GRANULARITY_ALL).size)
        assertEquals(186, cache.assetRows("btc").size)
        assertEquals(AssetPriceSyncState("btc", base, base, base, base, base, base - 51 * week), cache.states["btc"])
        assertEquals((0..23).map { base - (23 - it) * hour }, cache.rows(GRANULARITY_HOURLY).map { it.bucketAt })
        assertEquals((0..51).map { base - (51 - it) * week }, cache.rows(GRANULARITY_WEEKLY).map { it.bucketAt })

        now = base + 3 * hour + 30 * MINUTE
        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(listOf("1D", "1W", "1M", "1Y", "ALL", "1D"), requests)
        val lastHour = base + 3 * hour
        assertEquals((0..23).map { lastHour - (23 - it) * hour }, cache.rows(GRANULARITY_HOURLY).map { it.bucketAt })
        assertEquals(lastHour, cache.states["btc"]?.hourlySyncedTo)
        assertTrue(cache.assetRows("btc").size <= 186)
    }

    @Test
    fun localSeriesRespectPointCapsAndCalendarBoundariesPerRange() = runBlocking {
        val now = base + 30 * MINUTE
        val cache = PriceCache()
        val repository = createRepository(
            cache = cache,
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            pricesFor = { _, _ -> hourlyQuotes(now) },
            clock = { now },
        )
        BalanceHistoryRange.entries.forEach { repository.syncMissingPrivacyPricesIfNeeded(userId, it) }
        // Rows older than each window must never leak into the chart.
        cache.put(AssetPriceHistory("btc", GRANULARITY_HOURLY, base - 40 * hour, "1"))
        cache.put(AssetPriceHistory("btc", GRANULARITY_DAILY, base - 60 * day, "1"))

        val caps = mapOf(
            BalanceHistoryRange.D1 to 25,
            BalanceHistoryRange.W1 to 29,
            BalanceHistoryRange.M1 to 31,
            BalanceHistoryRange.Y1 to 53,
        )
        for ((range, cap) in caps) {
            val detail = repository.loadLocalPrivacyBalanceDetail(userId, range)
            assertEquals(cap, detail.valuePoints.size, "value points of $range")
            assertEquals(cap, detail.pnlPoints.size, "pnl points of $range")
            assertEquals(now, detail.valuePoints.last().timestamp)
            if (range == BalanceHistoryRange.M1) {
                detail.valuePoints.dropLast(1).forEach { assertEquals(0L, it.timestamp % day) }
            }
            if (range == BalanceHistoryRange.Y1) {
                detail.valuePoints.dropLast(1).forEach { assertEquals(0L, it.timestamp % week) }
            }
        }
        assertEquals(25, repository.privacySparkline(userId).size)
    }

    @Test
    fun uninitializedHistoryReturnsEmptySeriesAndRequestsSchedule() = runBlocking {
        val now = base + 30 * MINUTE
        val repository = createRepository(
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState.copy(completed = false),
            pricesFor = { _, _ -> hourlyQuotes(now) },
            clock = { now },
        )
        assertTrue(repository.shouldScheduleHistorySync(userId))
        assertTrue(repository.privacySparkline(userId).isEmpty())
        val detail = repository.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertAmount("246", detail.currentTotalUsd)
        assertTrue(detail.valuePoints.isEmpty())
        assertFalse(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
    }

    @Test
    fun previouslyHeldSoldAssetStillSyncsPricesAndHiddenAssetExcludedAtRender() = runBlocking {
        val now = base + 30 * MINUTE
        val soldMeta = PrivacyAssetMeta("sol", "k-sol", "0", "50", "0", false)
        val hiddenMeta = PrivacyAssetMeta("doge", "k-doge", "100", "1", "0", true)
        val requests = mutableListOf<String>()
        val repository = createRepository(
            privacyMetas = listOf(soldMeta, hiddenMeta),
            privacyAssets = emptyList(),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-sol", BASELINE_BUCKET, "2"),
                PrivacyBalanceHourlyDelta("k-sol", base - 2 * hour, "-2"),
                PrivacyBalanceHourlyDelta("k-doge", BASELINE_BUCKET, "100"),
            ),
            privacySyncState = completedState,
            pricesFor = { assetId, _ ->
                requests.add(assetId)
                hourlyQuotes(now)
            },
            clock = { now },
        )

        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(listOf("sol"), requests)
        val detail = repository.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertAmount("200", detail.valuePoints.first().valueUsd)
        assertAmount("0", detail.valuePoints.last().valueUsd)
    }

    @Test
    fun completeLocalDataNeedsNoPriceHistoryRequest() = runBlocking {
        val now = base + 30 * MINUTE
        var allowRequests = true
        val requests = mutableListOf<String>()
        val repository = createRepository(
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            pricesFor = { _, type ->
                check(allowRequests) { "Unexpected $type request" }
                requests.add(type)
                hourlyQuotes(now)
            },
            clock = { now },
        )
        BalanceHistoryRange.entries.forEach { repository.syncMissingPrivacyPricesIfNeeded(userId, it) }
        assertEquals(5, requests.size)

        allowRequests = false
        assertEquals(25, repository.privacySparkline(userId).size)
        for (range in BalanceHistoryRange.entries) {
            assertTrue(repository.loadLocalPrivacyBalanceDetail(userId, range).valuePoints.size >= 2)
            assertFalse(repository.syncMissingPrivacyPricesIfNeeded(userId, range))
        }
        assertEquals(5, requests.size)
    }

    @Test
    fun newHourFetchesAuthoritativeHourlyQuoteInsteadOfStaleLocalPrice() = runBlocking {
        var now = base + 30 * MINUTE
        val cache = PriceCache()
        val requests = mutableListOf<String>()
        var remotePrice = "100"
        val repository = createRepository(
            cache = cache,
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            pricesFor = { _, type ->
                requests.add(type)
                listOf(Price(remotePrice, base), Price(remotePrice, base + hour))
            },
            clock = { now },
        )
        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(listOf("1D"), requests)

        now += hour
        remotePrice = "150"
        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(listOf("1D", "1D"), requests)
        val tick = cache.prices[Triple("btc", GRANULARITY_HOURLY, base + hour)]
        assertEquals("150", tick?.priceUsd)
        assertEquals(base + hour, cache.states["btc"]?.hourlySyncedTo)
    }

    @Test
    fun weekSyncWritesHourlyAndHour6AndYearSyncWritesDailyAndWeekly() = runBlocking {
        val now = base + 30 * MINUTE
        val weekCache = PriceCache()
        val weekRequests = mutableListOf<String>()
        createRepository(
            cache = weekCache,
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            pricesFor = { _, type ->
                weekRequests.add(type)
                hourlyQuotes(now)
            },
            clock = { now },
        ).syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.W1)
        assertEquals(listOf("1W"), weekRequests)
        assertEquals(24, weekCache.rows(GRANULARITY_HOURLY).size)
        assertEquals(28, weekCache.rows(GRANULARITY_HOUR_6).size)
        assertTrue(weekCache.rows(GRANULARITY_DAILY).isEmpty())
        assertTrue(weekCache.rows(GRANULARITY_WEEKLY).isEmpty())
        assertEquals(AssetPriceSyncState("btc", base, base, 0L, 0L), weekCache.states["btc"])

        val yearCache = PriceCache()
        val yearRequests = mutableListOf<String>()
        createRepository(
            cache = yearCache,
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            pricesFor = { _, type ->
                yearRequests.add(type)
                hourlyQuotes(now)
            },
            clock = { now },
        ).syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.Y1)
        assertEquals(listOf("1Y"), yearRequests)
        assertEquals(30, yearCache.rows(GRANULARITY_DAILY).size)
        assertEquals(52, yearCache.rows(GRANULARITY_WEEKLY).size)
        assertTrue(yearCache.rows(GRANULARITY_HOURLY).isEmpty())
        assertTrue(yearCache.rows(GRANULARITY_HOUR_6).isEmpty())
        assertEquals(AssetPriceSyncState("btc", 0L, 0L, base, base), yearCache.states["btc"])
    }

    @Test
    fun forceRefreshRefetchesAndFailureWithoutUpdateThrows() = runBlocking {
        val now = base + 30 * MINUTE
        var failing = false
        val requests = mutableListOf<String>()
        val repository = createRepository(
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            pricesFor = { _, type ->
                requests.add(type)
                if (failing) throw IOException("offline")
                hourlyQuotes(now)
            },
            clock = { now },
        )
        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertFalse(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1, forceRefresh = true))
        assertEquals(listOf("1D", "1D"), requests)

        failing = true
        assertFailsWith<IOException> {
            repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1, forceRefresh = true)
        }
        assertFailsWith<IOException> {
            repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.M1)
        }
        assertEquals(listOf("1D", "1D", "1D", "1M"), requests)
    }

    @Test
    fun unpricedAndDustHoldingsSkipHistoryAndUseLiveValueThroughoutSeries() = runBlocking {
        val cache = PriceCache()
        cache.put(AssetPriceHistory("dust", GRANULARITY_HOURLY, base, "10"))
        val requests = mutableListOf<String>()
        val dustRepository = createRepository(
            cache = cache,
            privacyMetas = listOf(
                PrivacyAssetMeta("unpriced", "k-unpriced", "100", "0", "0", false),
                PrivacyAssetMeta("dust", "k-dust", "0.003", "3", "0", false),
            ),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-unpriced", BASELINE_BUCKET, "100"),
                PrivacyBalanceHourlyDelta("k-dust", BASELINE_BUCKET, "0.003"),
            ),
            privacySyncState = completedState,
            pricesFor = { assetId, _ ->
                requests.add(assetId)
                listOf(Price("2", base))
            },
            clock = { base + 30 * MINUTE },
        )
        assertFalse(dustRepository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertTrue(requests.isEmpty())
        val dust = dustRepository.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertTrue(dust.valuePoints.size >= 2)
        dust.valuePoints.forEach { assertAmount("0.009", it.valueUsd) }

        val mixedRepository = createRepository(
            cache = cache,
            privacyMetas = listOf(
                PrivacyAssetMeta("cent", "k-cent", "0.01", "1", "0", false),
                PrivacyAssetMeta("dust", "k-dust", "0.003", "3", "0", false),
            ),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-cent", BASELINE_BUCKET, "0.01"),
                PrivacyBalanceHourlyDelta("k-dust", BASELINE_BUCKET, "0.003"),
            ),
            privacySyncState = completedState,
            pricesFor = { assetId, _ ->
                requests.add(assetId)
                listOf(Price("2", base))
            },
            clock = { base + 30 * MINUTE },
        )
        assertTrue(mixedRepository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(listOf("cent"), requests)
        val detail = mixedRepository.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertAmount("0.029", detail.valuePoints.first().valueUsd)
        assertAmount("0.019", detail.valuePoints.last().valueUsd)
    }

    @Test
    fun http500LeavesSiblingsAndLaterChunksFreeToPersistPrices() = runBlocking {
        val cache = PriceCache()
        val metas = (1..6).map { PrivacyAssetMeta("asset-$it", "k-$it", "$it", "1", "0", false) }
        val deltas = (1..6).map { PrivacyBalanceHourlyDelta("k-$it", BASELINE_BUCKET, "$it") }
        val repository = createRepository(
            cache = cache,
            privacyMetas = metas,
            privacyDeltas = deltas,
            privacySyncState = completedState,
            pricesFor = { assetId, _ ->
                if (assetId == "asset-6") throw HttpException(Response.error<Any>(500, "".toResponseBody()))
                yield()
                listOf(Price("2", base))
            },
            clock = { base + 30 * MINUTE },
        )
        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertNull(cache.states["asset-6"])
        assertTrue(cache.assetRows("asset-6").isEmpty())
        for (meta in metas.dropLast(1)) {
            assertEquals(base, cache.states[meta.assetId]?.hourlySyncedTo)
            assertEquals("2", cache.prices[Triple(meta.assetId, GRANULARITY_HOURLY, base)]?.priceUsd)
        }
    }

    @Test
    fun http404PersistsWatermarkAndSkipsSubsequentRequest() = runBlocking {
        val cache = PriceCache()
        var requests = 0
        val repository = createRepository(
            cache = cache,
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            pricesFor = { _, _ ->
                requests++
                throw HttpException(Response.error<Any>(404, "".toResponseBody()))
            },
            clock = { base + 30 * MINUTE },
        )
        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(base, cache.states[btcMeta.assetId]?.hourlySyncedTo)
        assertTrue(cache.assetRows(btcMeta.assetId).isEmpty())
        assertFalse(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(1, requests)
    }

    @Test
    fun hasRenderableChartRequiresPositiveValueOrNonZeroPnl() {
        val allZero = WalletBalanceDetailData(
            currentTotalUsd = BigDecimal.ZERO,
            todayChange = null,
            valuePoints = listOf(
                BalanceHistoryPoint(1L, BigDecimal.ZERO),
                BalanceHistoryPoint(2L, BigDecimal.ZERO),
            ),
            pnlPoints = listOf(
                BalanceHistoryPoint(1L, BigDecimal.ZERO),
                BalanceHistoryPoint(2L, BigDecimal.ZERO),
            ),
        )
        assertFalse(allZero.hasRenderableChart(BalanceChartMode.VALUE))
        assertFalse(allZero.hasRenderableChart(BalanceChartMode.PNL))

        val positiveValueFlatPnl = allZero.copy(
            valuePoints = listOf(
                BalanceHistoryPoint(1L, BigDecimal("100")),
                BalanceHistoryPoint(2L, BigDecimal("100")),
            ),
        )
        assertTrue(positiveValueFlatPnl.hasRenderableChart(BalanceChartMode.VALUE))
        assertTrue(positiveValueFlatPnl.hasRenderableChart(BalanceChartMode.PNL))

        val zeroValueNonZeroPnl = allZero.copy(
            pnlPoints = listOf(
                BalanceHistoryPoint(1L, BigDecimal.ZERO),
                BalanceHistoryPoint(2L, BigDecimal("-5.25")),
            ),
        )
        assertFalse(zeroValueNonZeroPnl.hasRenderableChart(BalanceChartMode.VALUE))
        assertTrue(zeroValueNonZeroPnl.hasRenderableChart(BalanceChartMode.PNL))
    }

    @Test
    fun normalizeFiatDisplayChangePreventsNegativeZero() {
        assertAmount("0", normalizeFiatDisplayChange(BigDecimal("-0.001"), BigDecimal.ONE))
        assertAmount("0", normalizeFiatDisplayChange(BigDecimal("-0.009"), BigDecimal.ONE))
        assertAmount("-0.01", normalizeFiatDisplayChange(BigDecimal("-0.01"), BigDecimal.ONE))
        assertAmount("-0.072", normalizeFiatDisplayChange(BigDecimal("-0.01"), BigDecimal("7.2")))
        assertAmount("0.05", normalizeFiatDisplayChange(BigDecimal("0.05"), BigDecimal.ONE))
    }

    @Test
    fun shouldScheduleHistorySyncSkipsReconcileWhenLocalOutputsLag() = runBlocking {
        val now = base + 30 * MINUTE
        val syncState = PrivacyBalanceSyncState(
            userId = userId,
            lastSequence = 10L,
            anchorHour = 0L,
            syncedToHour = base,
            lastPrunedAt = 0L,
            completed = true,
        )
        val laggingRepo = createRepository(
            privacyMetas = listOf(btcMeta),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", base, "2")),
            privacySyncState = syncState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1", null)),
            latestOutputSequence = 9L,
            clock = { now },
        )
        assertFalse(laggingRepo.shouldScheduleHistorySync(userId))

        val caughtUpRepo = createRepository(
            privacyMetas = listOf(btcMeta),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", base, "2")),
            privacySyncState = syncState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1", null)),
            latestOutputSequence = 10L,
            clock = { now },
        )
        assertTrue(caughtUpRepo.shouldScheduleHistorySync(userId))
    }

    @Test
    fun allRangeBackfillsWhenWindowStartMovesEarlier() = runBlocking {
        val week = 7 * day
        val now = base + 30 * MINUTE
        val lastWeek = Math.floorDiv(now, week) * week
        val laterStart = lastWeek - 10 * week
        val earlierStart = lastWeek - 20 * week
        val cache = PriceCache()
        val requests = mutableListOf<String>()
        var deltas = listOf(PrivacyBalanceHourlyDelta("k-btc", laterStart, "1"))

        fun buildRepo() = createRepository(
            cache = cache,
            privacyMetas = listOf(btcMeta),
            privacyDeltas = deltas,
            privacySyncState = completedState,
            pricesFor = { _, type ->
                requests.add(type)
                listOf(Price("50", earlierStart), Price("100", laterStart))
            },
            clock = { now },
        )

        assertTrue(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(listOf("ALL"), requests)
        assertEquals(laterStart, cache.states["btc"]?.allSyncedFrom)
        assertNull(cache.prices[Triple("btc", GRANULARITY_ALL, earlierStart)])

        // Same week, but windowStart moves earlier: must backfill instead of skipping.
        deltas = listOf(PrivacyBalanceHourlyDelta("k-btc", earlierStart, "1"))
        assertTrue(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(listOf("ALL", "ALL"), requests)
        assertEquals(earlierStart, cache.states["btc"]?.allSyncedFrom)
        assertEquals("50", cache.prices[Triple("btc", GRANULARITY_ALL, earlierStart)]?.priceUsd)
        assertFalse(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
    }

    @Test
    fun allRangeComputesPnlOnFullWeeklyGridBeforeDownsampling() = runBlocking {
        val week = 7 * day
        val now = base + 30 * MINUTE
        val lastWeek = Math.floorDiv(now, week) * week
        val startWeek = lastWeek - 103 * week // 104 weekly buckets -> triggers downsampling (> 52)
        val buyWeek = startWeek + week // odd week skipped by 2x downsampling
        val cache = PriceCache()
        for (i in 0..103) {
            val bucket = startWeek + i * week
            val price = if (i <= 1) "100" else "200"
            cache.put(AssetPriceHistory("btc", GRANULARITY_ALL, bucket, price))
        }
        cache.states["btc"] = AssetPriceSyncState("btc", 0L, 0L, 0L, 0L, lastWeek, startWeek)

        val repo = createRepository(
            cache = cache,
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "1", "200", "0", false)),
            privacyDeltas = listOf(
                // Anchor earliest delta at startWeek with dust, then buy 1 BTC on skipped week buyWeek at $100 -> $200.
                PrivacyBalanceHourlyDelta("k-btc", startWeek, "0.0001"),
                PrivacyBalanceHourlyDelta("k-btc", startWeek + hour, "-0.0001"),
                PrivacyBalanceHourlyDelta("k-btc", buyWeek, "1"),
            ),
            privacySyncState = completedState,
            clock = { now },
        )

        val detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertEquals(53, detail.valuePoints.size)
        assertEquals(53, detail.pnlPoints.size)
        // Bought 1 BTC at buyWeek ($100) and price rose to $200 at startWeek + 2*week -> cumulative PnL must be +$100.
        assertAmount("100", detail.pnlPoints.last().valueUsd)
    }

    @Test
    fun hiddenCollectibleBackingTokenOmitsZeroValueCollectiblesRow() = runBlocking {
        val now = base + 30 * MINUTE
        val repo = createRepository(
            privacyMetas = listOf(
                PrivacyAssetMeta("btc", "k-btc", "1", "100", "0", false),
                PrivacyAssetMeta("nft-backing", "k-nft", "1", "50", "0", true),
            ),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", BASELINE_BUCKET, "1")),
            privacySyncState = completedState,
            unspentOutputs = listOf(
                OutputAmount("k-btc", "1", null),
                OutputAmount("k-nft", "1", "inscription-hash-1"),
            ),
            clock = { now },
        )

        val detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertAmount("100", detail.currentTotalUsd)
        assertEquals(listOf(WalletAssetCategory.ASSETS), detail.categoryBreakdown.map { it.category })
        val assetsRow = detail.categoryBreakdown.single()
        assertAmount("100", assetsRow.valueUsd)
        assertAmount("100.00", assetsRow.percentage)
    }

    @Test
    fun pnlAxisStepAndDecimalRatioLabels() {
        assertEquals(0.10f, nicePnlAxisStep(0f))
        assertEquals(0.10f, nicePnlAxisStep(0.16f))
        assertEquals(0.05f, nicePnlAxisStep(0.08f))
        assertEquals(0.01f, nicePnlAxisStep(0.013f))
        assertEquals(0.002f, nicePnlAxisStep(0.003f))
        assertEquals(0.0002f, nicePnlAxisStep(0.0003f))

        assertEquals("0.00", formatPnlAxisLabel(0f, 0.10f))
        assertEquals("0.00", formatPnlAxisLabel(-0.0000001f, 0.10f))
        assertEquals("0.000", formatPnlAxisLabel(0f, 0.002f))
        assertEquals("0.0000", formatPnlAxisLabel(0f, 0.0002f))
        assertEquals("0.000", formatPnlAxisLabel(Float.NaN, 0.002f))
        assertEquals("0", formatPnlAxisLabel(Float.POSITIVE_INFINITY, 10f))
        assertEquals("0.20", formatPnlAxisLabel(0.20f, 0.10f))
        assertEquals("0.10", formatPnlAxisLabel(0.10f, 0.10f))
        assertEquals("-0.10", formatPnlAxisLabel(-0.10f, 0.10f))
        assertEquals("-0.20", formatPnlAxisLabel(-0.20f, 0.10f))
        assertEquals("-0.01", formatPnlAxisLabel(-0.005f, 0.01f))
        assertEquals("0.004", formatPnlAxisLabel(0.004f, 0.002f))
        assertEquals("-0.002", formatPnlAxisLabel(-0.002f, 0.002f))
        assertEquals("0.0004", formatPnlAxisLabel(0.0004f, 0.0002f))

        assertEquals("1K", formatPnlAxisLabel(1000f, 500f))
        assertEquals("500", formatPnlAxisLabel(500f, 500f))
        assertEquals("0", formatPnlAxisLabel(0f, 500f))
        assertEquals("0", formatPnlAxisLabel(-0.4f, 10f))
        assertEquals("1K", formatPnlAxisLabel(999.5f, 10f))
        assertEquals("-1K", formatPnlAxisLabel(-999.5f, 10f))
        assertEquals("-1.5K", formatPnlAxisLabel(-1500f, 1000f))
        assertEquals("2.5M", formatPnlAxisLabel(2_500_000f, 1_000_000f))
        assertEquals("-1B", formatPnlAxisLabel(-1_000_000_000f, 1_000_000_000f))
        assertEquals("1M", formatPnlAxisLabel(999_960f, 500_000f))
        assertEquals("1B", formatPnlAxisLabel(999_960_000f, 500_000_000f))
    }

    private fun output(
        seq: Long,
        asset: String,
        amount: String,
        state: String,
        createdAt: String,
        spentAt: String = "0001-01-01T00:00:00Z",
        signedAt: String = "0001-01-01T00:00:00Z",
        updatedAt: String = createdAt,
        inscriptionHash: String? = null,
    ) = Output(
        outputId = "out-$seq",
        transactionHash = "tx-$seq",
        outputIndex = 0,
        asset = asset,
        sequence = seq,
        amount = amount,
        mask = "",
        keys = emptyList(),
        receivers = emptyList(),
        receiversHash = "",
        receiversThreshold = 1,
        extra = "",
        state = state,
        createdAt = createdAt,
        updatedAt = updatedAt,
        signedBy = "",
        signedAt = signedAt,
        spentAt = spentAt,
        inscriptionHash = inscriptionHash,
    )

    private fun assertAmount(expected: String, actual: BigDecimal?) {
        assertTrue(
            actual != null && expected.toBigDecimal().compareTo(actual) == 0,
            "Expected $expected, got $actual",
        )
    }

    private fun hourlyQuotes(now: Long): List<Price> {
        val start = now - 400 * day
        return (0..((now - start) / hour)).map { index -> Price("100", start + index * hour) }
    }

    private class PriceCache {
        val prices = mutableMapOf<Triple<String, Int, Long>, AssetPriceHistory>()
        val states = mutableMapOf<String, AssetPriceSyncState>()

        fun rows(granularity: Int) = prices.values.filter { it.granularity == granularity }.sortedBy { it.bucketAt }

        fun assetRows(assetId: String) = prices.values.filter { it.assetId == assetId }

        fun put(price: AssetPriceHistory) {
            prices[Triple(price.assetId, price.granularity, price.bucketAt)] = price
        }
    }

    private fun createRepository(
        cache: PriceCache = PriceCache(),
        privacyMetas: List<PrivacyAssetMeta> = emptyList(),
        privacyAssets: List<AssetBalance> = emptyList(),
        privacyDeltas: List<PrivacyBalanceHourlyDelta> = emptyList(),
        privacySyncState: PrivacyBalanceSyncState? = null,
        unspentOutputs: List<OutputAmount>? = null,
        latestOutputSequence: Long? = if (unspentOutputs != null) 1L else null,
        pricesFor: suspend (String, String) -> List<Price>? = { id, type -> error("Unexpected $type price request for $id") },
        clock: () -> Long,
    ) = WalletBalanceHistoryRepository(
        assetPriceHistoryDao = stub { method, args ->
            @Suppress("UNCHECKED_CAST")
            when (method) {
                "syncStates" -> (args[0] as List<String>).mapNotNull(cache.states::get)
                "pricesSince" -> {
                    val ids = args[0] as List<String>
                    cache.rows(args[1] as Int).filter { it.assetId in ids && it.bucketAt >= args[2] as Long }
                }
                "saveSyncResult" -> {
                    val assetId = args[0] as String
                    (args[1] as Set<Int>).forEach { granularity ->
                        cache.prices.values.removeAll { it.assetId == assetId && it.granularity == granularity }
                    }
                    (args[3] as List<AssetPriceHistory>).forEach { row ->
                        cache.prices.putIfAbsent(Triple(row.assetId, row.granularity, row.bucketAt), row)
                    }
                    (args[2] as List<AssetPriceHistory>).forEach(cache::put)
                    (args[4] as Map<Int, Long>).forEach { (granularity, cutoff) ->
                        cache.prices.values.removeAll { it.assetId == assetId && it.granularity == granularity && it.bucketAt < cutoff }
                    }
                    cache.states[assetId] = args[5] as AssetPriceSyncState
                    Unit
                }
                else -> error("Unexpected assetPriceHistoryDao call: $method")
            }
        },
        privacyBalanceHistoryDao = stub { method, args ->
            when (method) {
                "getSyncState" -> if (privacySyncState?.userId == args[0]) privacySyncState else null
                "allDeltas" -> privacyDeltas
                else -> error("Unexpected privacyBalanceHistoryDao call: $method")
            }
        },
        tokenDao = stub { method, args ->
            @Suppress("UNCHECKED_CAST")
            when (method) {
                "findVisibleAssetBalances" -> privacyAssets
                "findPrivacyAssetMetasByKernelIds" -> {
                    val ids = (args[0] as List<String>).toSet()
                    privacyMetas.filter { it.kernelAssetId in ids }
                }
                else -> error("Unexpected tokenDao call: $method")
            }
        },
        outputDao = stub { method, _ ->
            when (method) {
                "findLatestOutputSequence" -> latestOutputSequence
                "findUnspentOutputAmounts" -> unspentOutputs.orEmpty()
                else -> error("Unexpected outputDao call: $method")
            }
        },
        routeService = stub { method, args ->
            check(method == "priceHistory")
            val id = args[0] as String
            val type = args[1] as String
            val fetch: suspend () -> MixinResponse<HistoryPrice> = {
                try {
                    val prices = pricesFor(id, type)
                    if (prices == null) {
                        MixinResponse(ResponseError(404, 404, "Not found"))
                    } else {
                        MixinResponse<HistoryPrice>().apply { data = HistoryPrice(id, type, prices, "") }
                    }
                } catch (e: IOException) {
                    MixinResponse(e)
                }
            }
            @Suppress("UNCHECKED_CAST")
            fetch.startCoroutineUninterceptedOrReturn(args.last() as Continuation<MixinResponse<HistoryPrice>>)
        },
        clock = clock,
    )

    private inline fun <reified T> stub(
        crossinline call: (String, Array<out Any?>) -> Any? = { name, _ -> error("Unexpected call to $name") },
    ): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
        call(method.name, args.orEmpty())
    } as T

    private companion object {
        const val MINUTE = 60 * 1000L
    }
}
