package one.mixin.android.repository

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okhttp3.ResponseBody.Companion.toResponseBody
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.ResponseError
import one.mixin.android.api.request.TickersRequest
import one.mixin.android.db.AssetPriceHistoryDao
import one.mixin.android.db.MixinDatabase
import one.mixin.android.vo.AssetBalance
import one.mixin.android.vo.AssetPriceHistory
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_ALL
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_DAILY
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_HOURLY
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_HOUR_6
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_WEEKLY
import one.mixin.android.vo.AssetPriceSyncState
import one.mixin.android.vo.OutputAmount
import one.mixin.android.vo.PrivacyAssetMeta
import one.mixin.android.vo.PrivacyBalanceHourlyDelta
import one.mixin.android.vo.PrivacyBalanceHourlyDelta.Companion.BASELINE_BUCKET
import one.mixin.android.vo.PrivacyBalanceSyncState
import one.mixin.android.job.SyncPrivacyBalanceHistoryJob
import one.mixin.android.ui.wallet.components.WalletBalanceChartController
import one.mixin.android.ui.wallet.components.WalletBalanceChartState
import one.mixin.android.ui.wallet.components.balanceHeaderInfo
import one.mixin.android.ui.wallet.components.formatPnlAxisLabel
import one.mixin.android.ui.wallet.components.hasRenderableChart
import one.mixin.android.ui.wallet.components.normalizeFiatDisplayChange
import one.mixin.android.vo.Property
import one.mixin.android.vo.ReplaceAssetDeltasResult
import one.mixin.android.vo.Ticker
import one.mixin.android.vo.market.Price
import one.mixin.android.vo.safe.Output
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WalletBalanceCalculatorTest {
    private val hour = WalletBalanceHistoryRepository.HOUR_MILLIS
    private val day = WalletBalanceHistoryRepository.DAY_MILLIS
    private val week = WalletBalanceHistoryRepository.WEEK_MILLIS

    // Aligned to every bucket size so all five granularities share the same last bucket.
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
    fun computeValueSeriesTracksAmountAndPrice() {
        val t0 = base - 2 * hour
        val t1 = base - hour
        val t2 = base
        val timestamps = listOf(t0, t1, t2)
        // Hold 1 BTC from baseline, add +1 BTC at t1 (price $120), price moves $100 -> $120 -> $130.
        val assets = listOf(
            AssetBalanceSeries(
                assetId = "btc",
                liveAmount = BigDecimal("2"),
                livePriceUsd = BigDecimal("130"),
                sortedDeltas = listOf(
                    BASELINE_BUCKET to BigDecimal("1"),
                    t1 - hour to BigDecimal("1"),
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

        val values = WalletBalanceCalculator.computeValueSeries(assets, prices, timestamps, t2)
        assertEquals(3, values.size)
        assertAmount("100", values[0].valueUsd)
        assertAmount("240", values[1].valueUsd)
        assertAmount("260", values[2].valueUsd)
    }

    @Test
    fun fullWithdrawalReflectsZeroValue() {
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
                    t1 - hour to BigDecimal("-1"),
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

        val values = WalletBalanceCalculator.computeValueSeries(assets, prices, listOf(t0, t1, t2), t2)
        assertAmount("100", values[0].valueUsd)
        assertAmount("0", values[1].valueUsd)
        assertAmount("0", values[2].valueUsd)
    }

    @Test
    fun utxoAccumulationStartsFromSequenceZeroExcludesInscriptionsAndRetainsFullHistory() {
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
            // Inscription output -> excluded to match CheckBalanceJob / tokens_extra.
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
        assertEquals(setOf("k-btc", "k-eth"), touched)
        assertAmount("7.0", deltas["k-btc" to (twoYearsAgo - 2 * hour)])
        assertAmount("-5", deltas["k-btc" to (twoYearsAgo - hour)])
        assertAmount("-0.5", deltas["k-btc" to (base - hour)])
        assertNull(deltas["k-nft" to (base - 3 * hour)])
        assertAmount("3", deltas["k-eth" to (base - 3 * hour)])
        assertAmount("-3", deltas["k-eth" to (base - hour)])
        assertEquals(5, deltas.size)

        // Repeating the boundary sequence with lastSequence = 5L produces zero duplicates.
        val (dupDeltas, dupTouched) = SyncPrivacyBalanceHistoryJob.accumulateOutputDeltas(
            outputs = outputs,
            lastSequence = 5L,
        )
        assertTrue(dupDeltas.isEmpty())
        assertTrue(dupTouched.isEmpty())
    }

    @Test
    fun allRangeSamplesTheSameWeeksForSyncAndDisplayAndBackfillsNewSamplesWhenRolling() = runBlocking {
        var now = base + 15 * MINUTE
        val start = base - 104 * week
        val cache = PriceCache()
        val requests = mutableListOf<Long>()
        val repo = createRepository(
            cache = cache,
            privacySyncState = completedState,
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "1", "100", "0", false)),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", start - hour, "1")),
            unspentOutputs = listOf(OutputAmount("k-btc", "1")),
            tickers = {
                requests.add(it.bucket)
                it.reply((50 + (it.bucket - start) / week).toString())
            },
            clock = { now },
        )

        val first = (0..51).map { start + (it * 104 / 51) * week }
        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(first, requests.sorted())
        assertEquals(first, cache.rows(GRANULARITY_ALL).map { it.bucketAt })
        assertEquals(base, cache.states["btc"]?.allSyncedTo)
        assertEquals(start, cache.states["btc"]?.allSyncedFrom)
        val detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertEquals(first + now, detail.valuePoints.map { it.timestamp })
        assertAmount("50", detail.valuePoints.first().valueUsd)
        assertAmount("100", detail.valuePoints.last().valueUsd)

        now = base + week
        requests.clear()
        val second = (0..51).map { start + (it * 105 / 51) * week }
        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(second - first.toSet(), requests.sorted())
        assertTrue(requests.any { it < base })
        assertEquals(now, cache.states["btc"]?.allSyncedTo)
        assertEquals(start, cache.states["btc"]?.allSyncedFrom)
        val rolled = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertEquals(second, rolled.valuePoints.map { it.timestamp })
        assertEquals(second, rolled.pnlPoints.map { it.timestamp })
    }

    @Test
    fun reconcileDiffsExcludesInscriptionsAndReconcilesSpentAssetsToZero() {
        val deltas = listOf(
            PrivacyBalanceHourlyDelta("k-btc", BASELINE_BUCKET, "2"),
            PrivacyBalanceHourlyDelta("k-eth", BASELINE_BUCKET, "5"),
        )
        val liveBalances = SyncPrivacyBalanceHistoryJob.sumOutputAmountsByKernel(
            listOf(
                OutputAmount("k-btc", "1.0"),
                OutputAmount("k-btc", "0.25"),
                OutputAmount("k-btc", "2.0", inscriptionHash = "ins-btc"),
                OutputAmount("k-nft", "1", inscriptionHash = "ins-nft"),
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
    fun inscriptionsExcludedFromLiveSeriesSpotHoldingsAndReconcileCheck() = runBlocking {
        val cache = PriceCache()
        val t0 = base - hour
        cache.put(AssetPriceHistory("xin", GRANULARITY_HOURLY, t0, "100"))
        cache.put(AssetPriceHistory("xin", GRANULARITY_HOURLY, base, "110"))
        cache.states["xin"] = AssetPriceSyncState("xin", base, 0L, 0L, 0L)

        // Normal fungible balance in tokens_extra is 1 XIN, while local outputs also include a 2 XIN inscription UTXO.
        val xinMeta = PrivacyAssetMeta("xin", "k-xin", balance = "1", priceUsd = "110", changeUsd = "0.10", hidden = false)
        val xinDeltas = listOf(PrivacyBalanceHourlyDelta("k-xin", BASELINE_BUCKET, "1"))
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
        val (todayChangeUsd, todayTotalUsd) = repository.privacyTodayChange()
        assertAmount("10", todayChangeUsd)
        assertAmount("110", todayTotalUsd)
        val detail = repository.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertAmount("110", detail.currentTotalUsd)
        assertAmount("0", detail.todayChange?.first)
        assertEquals(25, detail.valuePoints.size)
        assertAmount("100", detail.valuePoints.first { it.timestamp == t0 }.valueUsd)
        assertAmount("110", detail.valuePoints.last().valueUsd)
        assertEquals(listOf(WalletAssetCategory.ASSETS), detail.categoryBreakdown.map { it.category })
        val assetsSummary = detail.categoryBreakdown.single()
        assertAmount("110", assetsSummary.valueUsd)
        assertAmount("100", assetsSummary.percentage)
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
    fun preSyncReusesAllOverlappingBucketsAndPrunesEachFixedWindow() = runBlocking {
        var now = base + 30 * MINUTE
        val cache = PriceCache()
        cache.put(AssetPriceHistory("btc", GRANULARITY_HOURLY, base - 100 * hour, "1"))
        cache.put(AssetPriceHistory("btc", GRANULARITY_WEEKLY, base - 80 * week, "1"))
        val requests = mutableListOf<Long>()
        val repository = createRepository(
            cache = cache,
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            tickers = {
                requests.add(it.bucket)
                it.reply()
            },
            clock = { now },
        )

        val ranges = WalletBalanceHistoryRepository.PRE_SYNC_RANGES
        assertEquals(
            listOf(
                BalanceHistoryRange.W1,
                BalanceHistoryRange.D1,
                BalanceHistoryRange.M1,
                BalanceHistoryRange.Y1,
                BalanceHistoryRange.ALL,
            ),
            ranges,
        )
        val expectedMonthBuckets = run {
            val start = WalletBalanceCalculator.calendarBucketBefore(base, CalendarUnit.MONTH) - day
            List(((base - start) / day).toInt() + 1) { start + it * day }
        }
        val expectedYearBuckets = WalletBalanceCalculator.lastYearBuckets(base)
        val fetched = mutableSetOf<Long>()
        for (range in ranges) {
            requests.clear()
            assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, range))
            val targets = cache.rows(range.granularity).map { it.bucketAt }
            assertEquals(targets - fetched, requests.sorted(), range.label)
            fetched.addAll(targets)
            if (range == BalanceHistoryRange.W1) assertEquals(30, repository.privacySparkline(userId).size)
            if (range == BalanceHistoryRange.D1) assertEquals(26, repository.privacySparkline(userId, BalanceHistoryRange.D1).size)
        }
        assertTrue(requests.isEmpty())
        assertEquals(26, cache.rows(GRANULARITY_HOURLY).size)
        assertEquals(30, cache.rows(GRANULARITY_HOUR_6).size)
        assertEquals(expectedMonthBuckets.size, cache.rows(GRANULARITY_DAILY).size)
        assertEquals(expectedYearBuckets.size, cache.rows(GRANULARITY_WEEKLY).size)
        assertEquals(52, cache.rows(GRANULARITY_ALL).size)
        assertEquals(AssetPriceSyncState("btc", base, base, base, base, base, base - 51 * week), cache.states["btc"])
        assertEquals((0..25).map { base - (25 - it) * hour }, cache.rows(GRANULARITY_HOURLY).map { it.bucketAt })
        assertEquals(expectedMonthBuckets, cache.rows(GRANULARITY_DAILY).map { it.bucketAt })
        assertEquals(expectedYearBuckets, cache.rows(GRANULARITY_WEEKLY).map { it.bucketAt })

        now = base + 3 * hour + 30 * MINUTE
        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals((1..3).map { base + it * hour }, requests.sorted())
        val lastHour = base + 3 * hour
        assertEquals((0..25).map { lastHour - (25 - it) * hour }, cache.rows(GRANULARITY_HOURLY).map { it.bucketAt })
        assertEquals(lastHour, cache.states["btc"]?.hourlySyncedTo)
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
            tickers = { it.reply() },
            clock = { now },
        )
        BalanceHistoryRange.entries.forEach { repository.syncMissingPrivacyPricesIfNeeded(userId, it) }
        // Rows older than each window must never leak into the chart.
        cache.put(AssetPriceHistory("btc", GRANULARITY_HOURLY, base - 40 * hour, "1"))
        cache.put(AssetPriceHistory("btc", GRANULARITY_DAILY, base - 60 * day, "1"))

        val expectedMonthPoints = ((base - WalletBalanceCalculator.calendarBucketBefore(base, CalendarUnit.MONTH)) / day).toInt() + 2
        val expectedYearPoints = WalletBalanceCalculator.lastYearBuckets(base).size
        val caps = mapOf(
            BalanceHistoryRange.D1 to 26,
            BalanceHistoryRange.W1 to 30,
            BalanceHistoryRange.M1 to expectedMonthPoints,
            BalanceHistoryRange.Y1 to expectedYearPoints,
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
                assertEquals(WalletBalanceCalculator.calendarBucketBefore(base, CalendarUnit.YEAR), detail.valuePoints.first().timestamp)
                detail.valuePoints.drop(1).dropLast(1).forEach { assertEquals(0L, it.timestamp % week) }
            }
        }
        assertEquals(30, repository.privacySparkline(userId).size)
        assertEquals(26, repository.privacySparkline(userId, BalanceHistoryRange.D1).size)
        assertEquals(expectedMonthPoints, repository.privacySparkline(userId, BalanceHistoryRange.M1).size)
    }

    @Test
    fun controllerSparklineDefaultsToWeekAndFollowsSelectedRange() = runBlocking {
        val now = base + 30 * MINUTE
        val cache = PriceCache()
        val repository = createRepository(
            cache = cache,
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            tickers = { it.reply() },
            clock = { now },
        )
        BalanceHistoryRange.entries.forEach { repository.syncMissingPrivacyPricesIfNeeded(userId, it) }

        val expectedMonthPoints = ((base - WalletBalanceCalculator.calendarBucketBefore(base, CalendarUnit.MONTH)) / day).toInt() + 2
        val controllerScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val controller = WalletBalanceChartController(controllerScope, repository)
            controller.bindPrivacy(userId)
            val initialSparkline = controller.refreshSummary()
            assertEquals(BalanceHistoryRange.W1, controller.state.value.selectedRange)
            assertEquals(30, initialSparkline.size)
            assertEquals(30, controller.state.value.sparkline.size)

            controller.toggleExpanded()
            controller.selectRange(BalanceHistoryRange.M1)
            repeat(50) {
                if (controller.state.value.sparkline.size == expectedMonthPoints && !controller.state.value.isChartLoading) return@repeat
                delay(10)
            }
            assertEquals(BalanceHistoryRange.M1, controller.state.value.selectedRange)
            assertEquals(expectedMonthPoints, controller.state.value.sparkline.size)

            controller.toggleExpanded()
            assertFalse(controller.state.value.expanded)
            assertEquals(expectedMonthPoints, controller.state.value.sparkline.size)
        } finally {
            controllerScope.cancel()
        }
    }

    @Test
    fun selectingEmptyRangeKeepsExpandableWhenAnotherRangeHasHistory() = runBlocking {
        val now = base + 30 * MINUTE
        val cache = PriceCache()
        val clearedMeta = btcMeta.copy(balance = "0")
        val repository = createRepository(
            cache = cache,
            privacyMetas = listOf(clearedMeta),
            privacyAssets = emptyList(),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-btc", BASELINE_BUCKET, "1"),
                PrivacyBalanceHourlyDelta("k-btc", base - 2 * day, "-1"),
            ),
            privacySyncState = completedState,
            unspentOutputs = emptyList(),
            tickers = { it.reply("100") },
            clock = { now },
        )
        BalanceHistoryRange.entries.forEach { repository.syncMissingPrivacyPricesIfNeeded(userId, it) }

        val controllerScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val controller = WalletBalanceChartController(controllerScope, repository)
            controller.bindPrivacy(userId)
            controller.refreshSummary()
            assertTrue(controller.state.value.expandable)
            assertEquals(30, controller.state.value.sparkline.size)

            controller.toggleExpanded()
            assertTrue(controller.state.value.expanded)

            controller.selectRange(BalanceHistoryRange.D1)
            repeat(50) {
                if (controller.state.value.selectedRange == BalanceHistoryRange.D1 &&
                    controller.state.value.data != null &&
                    !controller.state.value.isChartLoading
                ) {
                    return@repeat
                }
                delay(10)
            }
            assertEquals(BalanceHistoryRange.D1, controller.state.value.selectedRange)
            assertTrue(controller.state.value.expandable)
            assertTrue(controller.state.value.expanded)
            assertFalse(controller.state.value.hasRenderableChart)
            assertTrue(controller.state.value.sparkline.isEmpty())

            controller.toggleExpanded()
            assertFalse(controller.state.value.expanded)
            assertTrue(controller.state.value.expandable)

            controller.refreshSummary()
            assertTrue(controller.state.value.expandable)

            controller.toggleExpanded()
            assertTrue(controller.state.value.expanded)
            controller.selectRange(BalanceHistoryRange.W1)
            repeat(50) {
                if (controller.state.value.selectedRange == BalanceHistoryRange.W1 &&
                    controller.state.value.sparkline.size == 30 &&
                    !controller.state.value.isChartLoading
                ) {
                    return@repeat
                }
                delay(10)
            }
            assertTrue(controller.state.value.hasRenderableChart)
            assertEquals(30, controller.state.value.sparkline.size)
        } finally {
            controllerScope.cancel()
        }
    }

    @Test
    fun concurrentControllersRefreshSparklineWhenSecondWaitsOnSyncMutex() = runBlocking {
        val now = base + 30 * MINUTE
        val cache = PriceCache()
        val repository = createRepository(
            cache = cache,
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            tickers = {
                delay(5)
                it.reply("100")
            },
            clock = { now },
        )

        val scopeA = CoroutineScope(coroutineContext + SupervisorJob())
        val scopeB = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val homeController = WalletBalanceChartController(scopeA, repository)
            val assetsController = WalletBalanceChartController(scopeB, repository)
            homeController.bindPrivacy(userId)
            assetsController.bindPrivacy(userId)

            val jobs = listOf(
                async { homeController.refreshSummary() },
                async { assetsController.refreshSummary() },
            )
            jobs.awaitAll()

            repeat(100) {
                if (homeController.state.value.sparkline.size == 30 &&
                    assetsController.state.value.sparkline.size == 30
                ) {
                    return@repeat
                }
                delay(20)
            }
            assertEquals(30, homeController.state.value.sparkline.size)
            assertEquals(30, assetsController.state.value.sparkline.size)
            assertTrue(assetsController.state.value.expandable)
        } finally {
            scopeA.cancel()
            scopeB.cancel()
        }
    }

    @Test
    fun collapsingImmediatelyAfterRangeSwitchUpdatesSparklineToSelectedRange() = runBlocking {
        val now = base + 30 * MINUTE
        val cache = PriceCache()
        val repository = createRepository(
            cache = cache,
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            tickers = { it.reply("100") },
            clock = { now },
        )
        BalanceHistoryRange.entries.forEach { repository.syncMissingPrivacyPricesIfNeeded(userId, it) }

        val expectedMonthPoints = ((base - WalletBalanceCalculator.calendarBucketBefore(base, CalendarUnit.MONTH)) / day).toInt() + 2
        val controllerScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val controller = WalletBalanceChartController(controllerScope, repository)
            controller.bindPrivacy(userId)
            controller.refreshSummary()
            assertEquals(30, controller.state.value.sparkline.size)

            controller.toggleExpanded()
            controller.selectRange(BalanceHistoryRange.M1)
            controller.toggleExpanded()
            assertFalse(controller.state.value.expanded)
            assertEquals(BalanceHistoryRange.M1, controller.state.value.selectedRange)

            repeat(50) {
                if (controller.state.value.sparkline.size == expectedMonthPoints) return@repeat
                delay(10)
            }
            assertFalse(controller.state.value.expanded)
            assertEquals(BalanceHistoryRange.M1, controller.state.value.selectedRange)
            assertEquals(expectedMonthPoints, controller.state.value.sparkline.size)
        } finally {
            controllerScope.cancel()
        }
    }

    @Test
    fun homeAndAssetsControllersSyncRangeAndChartModeBidirectionally() = runBlocking {
        val now = base + 30 * MINUTE
        val cache = PriceCache()
        val repository = createRepository(
            cache = cache,
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            tickers = { it.reply("100") },
            clock = { now },
        )
        BalanceHistoryRange.entries.forEach { repository.syncMissingPrivacyPricesIfNeeded(userId, it) }

        val expectedMonthPoints = ((base - WalletBalanceCalculator.calendarBucketBefore(base, CalendarUnit.MONTH)) / day).toInt() + 2
        var sharedRange = BalanceHistoryRange.W1
        var sharedMode = BalanceChartMode.VALUE
        val scopeHome = CoroutineScope(coroutineContext + SupervisorJob())
        val scopeAssets = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val homeController = WalletBalanceChartController(
                scope = scopeHome,
                historyRepository = repository,
                initialRange = { sharedRange },
                onRangeChanged = { sharedRange = it },
                initialChartMode = { sharedMode },
                onChartModeChanged = { sharedMode = it },
            )
            homeController.bindPrivacy(userId)
            homeController.refreshSummary()
            homeController.toggleExpanded()
            homeController.selectRange(BalanceHistoryRange.M1)
            homeController.selectChartMode(BalanceChartMode.PNL)

            val assetsController = WalletBalanceChartController(
                scope = scopeAssets,
                historyRepository = repository,
                initialRange = { sharedRange },
                onRangeChanged = { sharedRange = it },
                initialChartMode = { sharedMode },
                onChartModeChanged = { sharedMode = it },
            )
            assetsController.bindPrivacy(userId)
            assetsController.refreshSummary()
            assertEquals(BalanceHistoryRange.M1, assetsController.state.value.selectedRange)
            assertEquals(BalanceChartMode.PNL, assetsController.state.value.chartMode)
            assertEquals(expectedMonthPoints, assetsController.state.value.sparkline.size)

            assetsController.toggleExpanded()
            assetsController.selectRange(BalanceHistoryRange.D1)
            assetsController.selectChartMode(BalanceChartMode.VALUE)

            homeController.bindPrivacy(userId)
            homeController.refreshSummary()
            repeat(50) {
                if (homeController.state.value.selectedRange == BalanceHistoryRange.D1 &&
                    homeController.state.value.chartMode == BalanceChartMode.VALUE &&
                    homeController.state.value.sparkline.size == 26 &&
                    homeController.state.value.data?.valuePoints?.size == 26
                ) {
                    return@repeat
                }
                delay(10)
            }
            assertEquals(BalanceHistoryRange.D1, homeController.state.value.selectedRange)
            assertEquals(BalanceChartMode.VALUE, homeController.state.value.chartMode)
            assertEquals(26, homeController.state.value.sparkline.size)
            assertEquals(26, homeController.state.value.data?.valuePoints?.size)
        } finally {
            WalletBalanceHistoryRepository.clearSessionState()
            scopeHome.cancel()
            scopeAssets.cancel()
        }
    }

    @Test
    fun uninitializedHistoryReturnsEmptySeriesAndRequestsSchedule() = runBlocking {
        val now = base + 30 * MINUTE
        val repository = createRepository(
            privacyMetas = listOf(btcMeta),
            privacyAssets = listOf(btcBalance),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState.copy(completed = false),
            tickers = { it.reply() },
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
            tickers = {
                requests.addAll(it.assetIds)
                it.reply()
            },
            clock = { now },
        )

        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(List(26) { "sol" }, requests)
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
            tickers = {
                check(allowRequests) { "Unexpected request $it" }
                requests.add(it.offset)
                it.reply()
            },
            clock = { now },
        )
        BalanceHistoryRange.entries.forEach { repository.syncMissingPrivacyPricesIfNeeded(userId, it) }
        val initialRequests = requests.size
        assertTrue(initialRequests > 0)

        allowRequests = false
        assertEquals(30, repository.privacySparkline(userId).size)
        assertEquals(26, repository.privacySparkline(userId, BalanceHistoryRange.D1).size)
        for (range in BalanceHistoryRange.entries) {
            assertTrue(repository.loadLocalPrivacyBalanceDetail(userId, range).valuePoints.size >= 2)
            assertFalse(repository.syncMissingPrivacyPricesIfNeeded(userId, range))
        }
        assertEquals(initialRequests, requests.size)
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
            tickers = {
                requests.add(it.offset)
                it.reply(remotePrice)
            },
            clock = { now },
        )
        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(26, requests.size)
        requests.clear()

        now += hour
        remotePrice = "150"
        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(listOf(Instant.ofEpochMilli(base + hour).toString()), requests)
        val tick = cache.prices[Triple("btc", GRANULARITY_HOURLY, base + hour)]
        assertEquals("150", tick?.priceUsd)
        assertEquals(base + hour, cache.states["btc"]?.hourlySyncedTo)
    }

    @Test
    fun successfulZeroQuotesAreNotRequestedAgainWhenTheWindowAdvances() = runBlocking {
        val periods = mapOf(
            BalanceHistoryRange.D1 to hour,
            BalanceHistoryRange.W1 to 6 * hour,
            BalanceHistoryRange.M1 to day,
            BalanceHistoryRange.Y1 to week,
            BalanceHistoryRange.ALL to week,
        )
        for ((range, period) in periods) {
            var now = base + MINUTE
            val cache = PriceCache()
            val requests = mutableListOf<TickersRequest>()
            val repo = createRepository(
                cache = cache,
                privacyMetas = listOf(btcMeta),
                privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", base - 5 * week - hour, "2")),
                privacySyncState = completedState,
                tickers = {
                    requests.add(it)
                    it.reply(if (it.bucket < base - period) "0" else "10")
                },
                clock = { now },
            )
            assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, range))
            assertTrue(requests.any { it.bucket == base - 2 * period })
            assertEquals(listOf(base - period, base), cache.rows(range.granularity).map { it.bucketAt })
            val state = assertNotNull(cache.states["btc"])
            val syncedTo = when (range) {
                BalanceHistoryRange.D1 -> state.hourlySyncedTo
                BalanceHistoryRange.W1 -> state.hour6SyncedTo
                BalanceHistoryRange.M1 -> state.dailySyncedTo
                BalanceHistoryRange.Y1 -> state.weeklySyncedTo
                BalanceHistoryRange.ALL -> state.allSyncedTo
            }
            assertEquals(base, syncedTo, range.label)
            requests.clear()
            cache.bucketQueries.clear()
            now += period
            assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, range))
            if (range == BalanceHistoryRange.Y1) {
                // 1Y shifts its two calendar-year leading samples alongside the new weekly bucket.
                assertTrue(requests.any { it.bucket == base + period }, range.label)
            } else {
                val offset = Instant.ofEpochMilli(base + period).toString()
                assertEquals(listOf(TickersRequest(listOf("btc"), offset)), requests, range.label)
                assertEquals(listOf(base + period), cache.bucketQueries.single().second, range.label)
            }
            assertFalse(repo.syncMissingPrivacyPricesIfNeeded(userId, range))
        }
    }

    @Test
    fun forceRefreshBypassesCacheAndOnlyReplacesPricesOnSuccess() = runBlocking {
        val cache = PriceCache()
        var requests = 0
        var remotePrice = "100"
        val repository = createRepository(
            cache = cache,
            privacyMetas = listOf(btcMeta),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            tickers = {
                requests++
                if (remotePrice.isEmpty()) {
                    // Resume with the network error instead of throwing a checked exception through Proxy.
                    yield()
                    throw IOException("offline")
                }
                it.reply(remotePrice)
            },
            clock = { base + MINUTE },
        )
        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertFalse(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        remotePrice = "200"
        assertTrue(repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1, forceRefresh = true))
        assertEquals(52, requests)
        val rows = cache.rows(GRANULARITY_HOURLY)
        assertTrue(rows.all { it.priceUsd == "200" })
        remotePrice = ""
        assertFailsWith<IOException> {
            repository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1, forceRefresh = true)
        }
        assertEquals(78, requests)
        assertEquals(rows, cache.rows(GRANULARITY_HOURLY))
        assertEquals(base, cache.states["btc"]?.hourlySyncedTo)
    }

    @Test
    fun partialForceRefreshDoesNotOverwriteExistingRowsOrAddLiveFallback() = runBlocking {
        val cache = PriceCache()
        val existing = AssetPriceHistory("btc", GRANULARITY_HOURLY, base - hour, "7")
        cache.put(existing)
        val repo = priceRepository(cache) {
            if (it.bucket == base) throw HttpException(Response.error<Any>(500, "".toResponseBody()))
            it.reply("20")
        }
        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1, forceRefresh = true))
        assertEquals(25, cache.assetRows("btc").size)
        assertTrue(existing in cache.assetRows("btc"))
        assertNull(cache.prices[Triple("btc", GRANULARITY_HOURLY, base)])
        assertTrue(cache.states.isEmpty())
        assertFailsWith<IOException> {
            repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1, forceRefresh = true)
        }
        assertTrue(existing in cache.assetRows("btc"))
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
            tickers = {
                requests.addAll(it.assetIds)
                it.reply("2")
            },
            clock = { base + 30 * MINUTE },
        )
        assertFalse(dustRepository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertTrue(requests.isEmpty())
        val dust = dustRepository.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertTrue(dust.valuePoints.size >= 2)
        // Historical samples never backfill livePrice; only `now` uses live value.
        dust.valuePoints.dropLast(1).forEach { assertAmount("0", it.valueUsd) }
        assertAmount("0.009", dust.valuePoints.last().valueUsd)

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
            tickers = {
                requests.addAll(it.assetIds)
                it.reply("2")
            },
            clock = { base + 30 * MINUTE },
        )
        assertTrue(mixedRepository.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(List(26) { "cent" }, requests)
        val detail = mixedRepository.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertAmount("0.02", detail.valuePoints.first().valueUsd)
        assertAmount("0.019", detail.valuePoints.last().valueUsd)
    }

    @Test
    fun batchesMergeByUtcBucketAndMapEachPositionAcrossLargeAssetSets() = runBlocking {
        val cache = PriceCache()
        val metas = (1..1001).map { btcMeta.copy(assetId = "asset-$it", kernelAssetId = "k-$it") }
        val requests = mutableListOf<TickersRequest>()
        var active = 0
        var peak = 0
        val repo = createRepository(
            cache = cache,
            privacyMetas = metas + metas.first() + btcMeta.copy(assetId = ""),
            privacyDeltas = metas.map { PrivacyBalanceHourlyDelta(it.kernelAssetId, base - 2 * hour, "2") } + btcBaseline,
            privacySyncState = completedState,
            tickers = { request ->
                requests.add(request)
                peak = maxOf(peak, ++active)
                yield()
                active--
                MixinResponse<List<Ticker>>().apply {
                    data = request.assetIds.map { Ticker(it.removePrefix("asset-"), "0") }
                }
            },
            clock = { base + MINUTE },
        )
        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(4, peak)
        assertEquals(22, requests.size)
        assertEquals(listOf(498, 498, 5), cache.bucketQueries.map { it.first })
        assertTrue(cache.bucketQueries.all { it.second == listOf(base - hour, base) })
        for (time in listOf(base - hour, base)) {
            val batches = requests.filter { it.offset == Instant.ofEpochMilli(time).toString() }
            assertEquals(List(10) { 100 } + 1, batches.map { it.assetIds.size }.sortedDescending())
            assertEquals(metas.map { it.assetId }.sorted(), batches.flatMap { it.assetIds }.sorted())
            for (meta in metas) {
                val row = cache.prices[Triple(meta.assetId, GRANULARITY_ALL, time)]
                assertEquals(meta.assetId.removePrefix("asset-"), row?.priceUsd)
            }
        }
    }

    @Test
    fun malformedTickerListsAndNonRateLimitErrorsNeverAdvanceState() = runBlocking {
        for (case in listOf("null", "short", "long", "http404", "business500")) {
            val cache = PriceCache()
            var calls = 0
            val repo = priceRepository(cache, metas = listOf(btcMeta, btcMeta.copy(assetId = "eth"))) {
                calls++
                when (case) {
                    "http404" -> throw HttpException(Response.error<Any>(404, "".toResponseBody()))
                    "business500" -> MixinResponse(ResponseError(500, 500, "server error"))
                    else -> MixinResponse<List<Ticker>>().apply {
                        data = when (case) {
                            "short" -> listOf(Ticker("123", "0"))
                            "long" -> List(3) { Ticker("456", "0") }
                            else -> null
                        }
                    }
                }
            }
            assertFailsWith<IOException>(case) { repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1) }
            assertEquals(26, calls)
            assertTrue(cache.prices.isEmpty())
            assertTrue(cache.states.isEmpty())
        }
    }

    @Test
    fun invalidPricesAreSkippedWithoutShiftingValidEntriesOrInventingHistory() = runBlocking {
        val cache = PriceCache()
        val metas = listOf("zero", "negative", "invalid", "valid", "fallback").map { btcMeta.copy(assetId = it) }
        val repo = priceRepository(cache, metas) { request ->
            val quotes = listOf("0", "-1", "invalid", "1.25", if (request.bucket == base) "0" else "9")
            MixinResponse<List<Ticker>>().apply { data = quotes.map { Ticker(it, "0") } }
        }
        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        for (meta in metas) assertEquals(base, cache.states[meta.assetId]?.hourlySyncedTo)
        for (meta in metas.take(3)) assertTrue(cache.assetRows(meta.assetId).isEmpty())
        assertEquals(List(26) { "1.25" }, cache.assetRows("valid").map { it.priceUsd })
        assertEquals("123", cache.prices[Triple("fallback", GRANULARITY_HOURLY, base)]?.priceUsd)
        assertFalse(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
    }

    @Test
    fun failedBucketPreservesOldRowsAndStateWhileOtherAssetsFinishAndRetryOnlyFillsTheGap() = runBlocking {
        val cache = PriceCache()
        val old = AssetPriceHistory("btc", GRANULARITY_HOURLY, base - 30 * hour, "7")
        val gap = base - 8 * hour
        val previous = AssetPriceSyncState("btc", gap - hour, 0L, 0L, 0L)
        cache.put(old)
        cache.put(AssetPriceHistory("btc", GRANULARITY_DAILY, base - 12 * hour, "8"))
        cache.put(AssetPriceHistory("eth", GRANULARITY_DAILY, gap, "42"))
        cache.states["btc"] = previous
        val requests = mutableListOf<TickersRequest>()
        var fail = true
        val repo = priceRepository(cache, listOf(btcMeta, btcMeta.copy(assetId = "eth"))) {
            requests.add(it)
            if (fail && it.bucket == gap) throw HttpException(Response.error<Any>(500, "".toResponseBody()))
            it.reply("10")
        }
        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(previous, cache.states["btc"])
        assertTrue(old in cache.assetRows("btc"))
        assertEquals((0..8).map { base - it * hour }, requests.filter { "btc" in it.assetIds }.map { it.bucket }.sortedDescending())
        assertEquals(17, requests.count { it.assetIds == listOf("eth") })
        assertEquals(8, requests.count { it.assetIds == listOf("btc", "eth") })
        assertEquals(9, cache.assetRows("btc").count { it.granularity == GRANULARITY_HOURLY })
        assertNull(cache.prices[Triple("btc", GRANULARITY_HOURLY, base - 12 * hour)])
        assertNull(cache.prices[Triple("btc", GRANULARITY_HOURLY, gap)])
        assertEquals(base, cache.states["eth"]?.hourlySyncedTo)
        assertEquals("42", cache.prices[Triple("eth", GRANULARITY_HOURLY, gap)]?.priceUsd)
        requests.clear()
        assertFailsWith<IOException> { repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1) }
        assertEquals(listOf(TickersRequest(listOf("btc"), Instant.ofEpochMilli(gap).toString())), requests)
        requests.clear()
        fail = false
        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        assertEquals(listOf(gap), requests.map { it.bucket })
        assertEquals(base, cache.states["btc"]?.hourlySyncedTo)
        assertFalse(old in cache.assetRows("btc"))
        assertEquals("10", cache.prices[Triple("btc", GRANULARITY_HOURLY, gap)]?.priceUsd)
    }

    @Test
    fun rateLimitRetriesAreBoundedForBothHttpAndBusinessErrors() = runBlocking {
        for (http in listOf(true, false)) {
            for (recover in listOf(true, false)) {
                val cache = PriceCache()
                val delays = mutableListOf<Long>()
                var attempts = 0
                val repo = priceRepository(cache, retryDelay = { delays.add(it) }) {
                    attempts++
                    if (attempts == 4 && recover) {
                        it.reply()
                    } else if (http) {
                        throw HttpException(Response.error<Any>(429, "".toResponseBody()))
                    } else {
                        MixinResponse(ResponseError(429, 429, "rate limited"))
                    }
                }
                if (recover) {
                    assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
                    assertEquals(base, cache.states["btc"]?.allSyncedTo)
                } else {
                    assertFailsWith<IOException> { repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL) }
                    assertTrue(cache.states.isEmpty())
                }
                assertEquals(4, attempts)
                assertEquals(listOf(1000L, 2000L, 4000L), delays)
            }
        }
    }

    @Test
    fun cancellationPropagatesWithoutCompletingTheWindow() = runBlocking {
        val cache = PriceCache()
        val repo = priceRepository(cache) { throw CancellationException("stop") }
        assertFailsWith<CancellationException> { repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1) }
        assertTrue(cache.states.isEmpty())
        assertTrue(cache.prices.isEmpty())
    }

    @Test
    fun roomResetsOnlyOldPricesAndExactStateKeysBeforeReadingOrSyncing() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MixinDatabase::class.java)
            .setDriver(AndroidSQLiteDriver()).allowMainThreadQueries().build()
        try {
            val dao = db.assetPriceHistoryDao()
            val history = db.privacyBalanceHistoryDao()
            history.insertListSuspend(btcBaseline)
            history.upsertSyncState(completedState)
            val savedOutput = output(1L, "btc", "2", "unspent", "2026-01-01T00:00:00Z")
            db.outputDao().insertSuspend(savedOutput)
            val preserved = listOf(
                "assetXpriceXsyncXstate:btc",
                "asset_price_sync_state",
                "Asset_price_sync_state:btc",
                "other:asset_price_sync_state:btc",
                "privacy_balance_marker",
                "unrelated",
            ).map { Property(it, "keep", "old") }
            for (property in preserved) dao.upsertProperty(property)
            val versionKey = "asset_price_cache_version"
            val old = AssetPriceHistory("btc", GRANULARITY_HOURLY, base, "999")
            val state = AssetPriceSyncState("btc", base, 0L, 0L, 0L)
            val requests = mutableListOf<Long>()
            val repo = createRepository(
                priceDao = dao,
                privacyMetas = listOf(btcMeta),
                privacyDeltas = btcBaseline,
                privacySyncState = completedState,
                tickers = {
                    requests.add(it.bucket)
                    it.reply("10")
                },
                clock = { base + MINUTE },
            )

            dao.saveSyncResult("btc", upsertItems = listOf(old), syncState = state)
            assertTrue(repo.privacySparkline(userId).isEmpty())
            assertEquals("5", dao.priceCacheVersion(versionKey))
            assertTrue(dao.pricesAtBuckets(listOf("btc"), listOf(base)).isEmpty())
            assertTrue(dao.syncStates(listOf("btc")).isEmpty())

            dao.upsertProperty(Property(versionKey, "1", "old"))
            dao.saveSyncResult("btc", upsertItems = listOf(old, old.copy(granularity = GRANULARITY_ALL)), syncState = state)
            dao.upsertProperty(Property("asset_price_sync_state:eth", "legacy", "old"))
            assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
            assertEquals(26, requests.size)
            assertEquals("5", dao.priceCacheVersion(versionKey))
            assertTrue(dao.findPropertiesByKeys(listOf("asset_price_sync_state:eth")).isEmpty())
            val fresh = old.copy(priceUsd = "10")
            assertEquals(listOf(fresh), dao.pricesAtBuckets(listOf("btc"), listOf(base)))
            assertEquals(listOf(-1L), dao.insertIgnoreListSuspend(listOf(old)))
            assertTrue(dao.hasPrices("btc", GRANULARITY_HOURLY))

            dao.upsertProperty(Property(versionKey, "1", "old"))
            List(8) {
                async {
                    dao.ensurePriceCacheVersion()
                    val row = fresh.copy(assetId = "asset-$it")
                    dao.insertSuspend(row)
                }
            }.awaitAll()
            val ids = List(8) { "asset-$it" }
            assertEquals(ids.toSet(), dao.pricesAtBuckets(ids, listOf(base)).map { it.assetId }.toSet())
            assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
            assertFalse(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
            assertEquals(listOf(state), dao.syncStates(listOf("btc")))
            assertEquals(listOf(fresh), dao.pricesAtBuckets(listOf("btc"), listOf(base)))
            assertEquals(preserved.toSet(), dao.findPropertiesByKeys(preserved.map { it.key }).toSet())
            assertEquals(completedState, history.getSyncState(userId))
            assertEquals(btcBaseline, history.allDeltas())
            assertEquals(listOf(OutputAmount("btc", "2", null)), db.outputDao().findUnspentOutputAmounts())
        } finally {
            db.close()
        }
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
                BalancePnlPoint(1L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                BalancePnlPoint(2L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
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
                BalancePnlPoint(1L, BigDecimal.ZERO, BigDecimal("-5.25"), BigDecimal("-5.25"), BigDecimal("5.25")),
            ),
            leadInValueUsd = BigDecimal("5.25"),
        )
        assertFalse(zeroValueNonZeroPnl.hasRenderableChart(BalanceChartMode.VALUE))
        assertTrue(zeroValueNonZeroPnl.hasRenderableChart(BalanceChartMode.PNL))
    }

    @Test
    fun balanceHeaderInfoUsesRangeChangeInValueModeAndWaterfallPnlInPnlMode() {
        val data = WalletBalanceDetailData(
            currentTotalUsd = BigDecimal("260"),
            todayChange = BigDecimal("5") to BigDecimal("2.00"),
            valuePoints = listOf(
                BalanceHistoryPoint(1L, BigDecimal("100")),
                BalanceHistoryPoint(2L, BigDecimal("240")),
                BalanceHistoryPoint(3L, BigDecimal("260")),
            ),
            pnlPoints = listOf(
                BalancePnlPoint(1L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal("100")),
                BalancePnlPoint(2L, BigDecimal.ZERO, BigDecimal("140"), BigDecimal("140"), BigDecimal("100")),
                BalancePnlPoint(3L, BigDecimal("140"), BigDecimal("160"), BigDecimal("20"), BigDecimal("100")),
            ),
        )
        val valueState = WalletBalanceChartState(
            expandable = true,
            expanded = true,
            chartMode = BalanceChartMode.VALUE,
            data = data,
        )
        val pnlState = valueState.copy(chartMode = BalanceChartMode.PNL)

        val valueHeader = balanceHeaderInfo(valueState, highlightedIndex = 2, todayLabel = "Today")
        assertAmount("260", valueHeader.valueUsd)
        assertFalse(valueHeader.isIntervalPnl)
        assertNotNull(valueHeader.change)
        assertAmount("160", valueHeader.change.first)
        assertAmount("160.00", valueHeader.change.second)
        assertNull(valueHeader.label)

        val pnlStartHeader = balanceHeaderInfo(pnlState, highlightedIndex = 1, todayLabel = "Today")
        assertAmount("140", pnlStartHeader.valueUsd)
        assertTrue(pnlStartHeader.isIntervalPnl)
        assertNotNull(pnlStartHeader.change)
        assertAmount("140", pnlStartHeader.change.first)
        assertAmount("140.00", pnlStartHeader.change.second)
        assertNull(pnlStartHeader.label)

        val periodicPnlHeader = balanceHeaderInfo(pnlState, highlightedIndex = 2, todayLabel = "Today")
        assertAmount("20", periodicPnlHeader.valueUsd)
        assertTrue(periodicPnlHeader.isIntervalPnl)
        assertNotNull(periodicPnlHeader.change)
        assertAmount("160", periodicPnlHeader.change.first)
        assertAmount("160.00", periodicPnlHeader.change.second)
        assertNull(periodicPnlHeader.label)

        val zeroCostBasisState = pnlState.copy(
            data = data.copy(
                pnlPoints = listOf(
                    BalancePnlPoint(2L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                ),
            ),
        )
        val zeroCostBasisHeader = balanceHeaderInfo(zeroCostBasisState, highlightedIndex = 0, todayLabel = "Today")
        assertAmount("0", zeroCostBasisHeader.valueUsd)
        assertTrue(zeroCostBasisHeader.isIntervalPnl)
        assertNotNull(zeroCostBasisHeader.change)
        assertAmount("0", zeroCostBasisHeader.change.first)
        assertAmount("0", zeroCostBasisHeader.change.second)

        val leadingZeroData = data.copy(
            valuePoints = listOf(
                BalanceHistoryPoint(1L, BigDecimal.ZERO),
                BalanceHistoryPoint(2L, BigDecimal.ZERO),
                BalanceHistoryPoint(3L, BigDecimal("100")),
                BalanceHistoryPoint(4L, BigDecimal("120")),
                BalanceHistoryPoint(5L, BigDecimal("80")),
            ),
        )
        val leadingZeroValueState = valueState.copy(data = leadingZeroData)
        val beforeFirstPositive = balanceHeaderInfo(leadingZeroValueState, highlightedIndex = 1, todayLabel = "Today")
        assertAmount("0", beforeFirstPositive.valueUsd)
        assertNull(beforeFirstPositive.change)

        val atFirstPositive = balanceHeaderInfo(leadingZeroValueState, highlightedIndex = 2, todayLabel = "Today")
        assertAmount("100", atFirstPositive.valueUsd)
        assertNotNull(atFirstPositive.change)
        assertAmount("0", atFirstPositive.change.first)
        assertAmount("0.00", atFirstPositive.change.second)

        val afterFirstPositiveUp = balanceHeaderInfo(leadingZeroValueState, highlightedIndex = 3, todayLabel = "Today")
        assertAmount("120", afterFirstPositiveUp.valueUsd)
        assertNotNull(afterFirstPositiveUp.change)
        assertAmount("20", afterFirstPositiveUp.change.first)
        assertAmount("20.00", afterFirstPositiveUp.change.second)

        val afterFirstPositiveDown = balanceHeaderInfo(leadingZeroValueState, highlightedIndex = 4, todayLabel = "Today")
        assertAmount("80", afterFirstPositiveDown.valueUsd)
        assertNotNull(afterFirstPositiveDown.change)
        assertAmount("-20", afterFirstPositiveDown.change.first)
        assertAmount("-20.00", afterFirstPositiveDown.change.second)

        // Verify WaterfallChartYAxis scaling across positive and negative cumulative ranges.
        val axis = WaterfallChartYAxis.make(
            points = listOf(
                BalancePnlPoint(1L, BigDecimal.ZERO, BigDecimal("40"), BigDecimal("40"), BigDecimal("100")),
                BalancePnlPoint(2L, BigDecimal("40"), BigDecimal("-10"), BigDecimal("-50"), BigDecimal("100")),
            ),
            fiatRate = 2.0,
        )
        assertEquals(-20.0, axis.minValue, 1e-6)
        assertEquals(80.0, axis.maxValue, 1e-6)
        assertEquals(0.8, axis.zeroFractionFromTop, 1e-6)
        assertEquals(0.0, axis.yFractionFromTop(80.0), 1e-6)
        assertEquals(1.0, axis.yFractionFromTop(-20.0), 1e-6)
        assertEquals(0.8, axis.yFractionFromTop(0.0), 1e-6)
    }

    @Test
    fun firstPointComparesWithSampleBeforeWindowExceptAll() = runBlocking {
        val leadIns = mapOf(
            BalanceHistoryRange.D1 to (base - 25 * hour),
            BalanceHistoryRange.W1 to (base - 29 * 6 * hour),
            BalanceHistoryRange.M1 to (WalletBalanceCalculator.calendarBucketBefore(base, CalendarUnit.MONTH) - day),
            BalanceHistoryRange.Y1 to (WalletBalanceCalculator.calendarBucketBefore(base, CalendarUnit.YEAR) - day),
        )
        for (range in BalanceHistoryRange.entries) {
            val leadIn = leadIns[range]
            val repo = createRepository(
                cache = PriceCache(),
                privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "1", "150", "0", false)),
                privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", base - 60 * week - hour, "1")),
                privacySyncState = completedState,
                unspentOutputs = listOf(OutputAmount("k-btc", "1")),
                tickers = { it.reply(if (it.bucket == leadIn) "100" else "120") },
                clock = { base + 30 * MINUTE },
            )
            assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, range))
            val detail = repo.loadLocalPrivacyBalanceDetail(userId, range)
            val state = WalletBalanceChartState(expandable = true, expanded = true, selectedRange = range, data = detail)
            val expectedFirst = if (leadIn == null) "0" else "20"
            assertEquals(detail.valuePoints.size, detail.pnlPoints.size)
            val firstValue = balanceHeaderInfo(state.copy(chartMode = BalanceChartMode.VALUE), highlightedIndex = 0, todayLabel = "Today")
            assertAmount("120", firstValue.valueUsd)
            assertAmount(expectedFirst, firstValue.change?.first)
            assertAmount(expectedFirst, firstValue.change?.second)
            val firstPnl = balanceHeaderInfo(state.copy(chartMode = BalanceChartMode.PNL), highlightedIndex = 0, todayLabel = "Today")
            assertAmount(expectedFirst, firstPnl.valueUsd)
            assertAmount(expectedFirst, firstPnl.change?.first)
            assertAmount(expectedFirst, firstPnl.change?.second)
            val last = balanceHeaderInfo(state, highlightedIndex = detail.valuePoints.lastIndex, todayLabel = "Today")
            assertAmount(if (leadIn == null) "30" else "50", last.change?.first)
            assertAmount(expectedFirst, detail.pnlPoints.first().intervalPnlUsd)
        }
    }

    @Test
    fun computeValueSeriesKeepsLeadingZerosWithoutTrimming() {
        val t0 = base - 3 * hour
        val t1 = base - 2 * hour
        val t2 = base - hour
        val t3 = base
        val assets = listOf(
            AssetBalanceSeries(
                assetId = "btc",
                liveAmount = BigDecimal("1"),
                livePriceUsd = BigDecimal("80"),
                sortedDeltas = listOf(t1 - hour to BigDecimal("1")),
            ),
        )
        val prices = mapOf(
            "btc" to listOf(
                AssetPriceHistory("btc", GRANULARITY_HOURLY, t0, "100"),
                AssetPriceHistory("btc", GRANULARITY_HOURLY, t1, "100"),
                AssetPriceHistory("btc", GRANULARITY_HOURLY, t2, "120"),
                AssetPriceHistory("btc", GRANULARITY_HOURLY, t3, "80"),
            ),
        )

        val values = WalletBalanceCalculator.computeValueSeries(
            assets = assets,
            storedPricesByAsset = prices,
            timestamps = listOf(t0, t1, t2, t3),
            endTime = t3,
            trimLeadingZeroValues = false,
        )
        assertEquals(4, values.size)
        assertAmount("0", values[0].valueUsd)
        assertAmount("100", values[1].valueUsd)
        assertAmount("120", values[2].valueUsd)
        assertAmount("80", values[3].valueUsd)
    }

    @Test
    fun privacyTodayChangeUsesLocalMidnightBaselineWhileChartsStayUtc() = runBlocking {
        // base is UTC 00:00; in Asia/Shanghai (UTC+8), local midnight is base - 8h (16:00Z previous day).
        // Simulate 10:30 UTC (18:30+08:00) so 1D starts at yesterday 11:00Z while Today starts at 16:00Z.
        val utcMidnight = base
        val localMidnight = utcMidnight - 8 * hour
        val now = utcMidnight + 10 * hour + 30 * MINUTE
        val yesterdayHour = utcMidnight - 13 * hour
        val depositBeforeLocalMidnight = localMidnight - 2 * hour
        val depositBetweenLocalAndUtcMidnight = localMidnight + 2 * hour
        val depositAfterUtcMidnight = utcMidnight + 4 * hour
        val cache = PriceCache()
        val repo = createRepository(
            cache = cache,
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", balance = "4", priceUsd = "100", changeUsd = "0.05", hidden = false)),
            privacyAssets = listOf(AssetBalance("btc", "4", "100", "0.05")),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-btc", yesterdayHour - hour, "1"),
                PrivacyBalanceHourlyDelta("k-btc", depositBeforeLocalMidnight, "1"),
                PrivacyBalanceHourlyDelta("k-btc", depositBetweenLocalAndUtcMidnight, "1"),
                PrivacyBalanceHourlyDelta("k-btc", depositAfterUtcMidnight, "1"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "4")),
            tickers = { it.reply("100") },
            clock = { now },
            zoneId = ZoneId.of("Asia/Shanghai"),
        )

        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        val d1Detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        val w1Detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.W1)
        val (summaryChange, summaryTotal) = repo.privacyTodaySummary(userId)

        // 1D chart keeps UTC hourly buckets: $100 (yesterday 11:00Z) -> $400 (now), change = +$300 (+300.00%).
        assertEquals(0L, d1Detail.valuePoints.first().timestamp % hour)
        val d1State = WalletBalanceChartState(
            expandable = true,
            expanded = true,
            selectedRange = BalanceHistoryRange.D1,
            chartMode = BalanceChartMode.VALUE,
            data = d1Detail,
        )
        val lastPointHeader = balanceHeaderInfo(d1State, highlightedIndex = d1Detail.valuePoints.lastIndex, todayLabel = "Today")
        assertNotNull(lastPointHeader.change)
        assertAmount("300", lastPointHeader.change.first)
        assertAmount("300.00", lastPointHeader.change.second)

        // Today subtitle compares now ($400) against local 00:00 ($200 at 16:00Z): +$200 (+100.00%).
        assertAmount("400", summaryTotal)
        assertNotNull(summaryChange)
        assertAmount("200", summaryChange.first)
        assertAmount("100.00", summaryChange.second)
        assertEquals(summaryChange, d1Detail.todayChange)
        assertEquals(summaryChange, w1Detail.todayChange)
    }

    @Test
    fun privacyTodayChangeUsesLeadInBucketForHalfHourTimezoneLateAtNight() = runBlocking {
        // Asia/Kolkata is UTC+05:30; at 18:20Z (23:50 IST), local midnight is prev day 18:30Z whose floored UTC hour
        // is prev day 18:00Z == lastBucket - 24h (leadInValueUsd).
        val lastBucket = base + 18 * hour
        val now = lastBucket + 20 * MINUTE
        val localMidnightFloored = lastBucket - 24 * hour
        val repo = createRepository(
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "3", "100", "0", false)),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-btc", localMidnightFloored - hour, "2"),
                PrivacyBalanceHourlyDelta("k-btc", localMidnightFloored + hour, "1"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "3")),
            tickers = { it.reply("100") },
            clock = { now },
            zoneId = ZoneId.of("Asia/Kolkata"),
        )
        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        val detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertAmount("100", detail.todayChange?.first)
        assertAmount("50.00", detail.todayChange?.second)
    }

    @Test
    fun transferInFirstLocalHourCountsTowardTodayChange() = runBlocking {
        // Asia/Shanghai local midnight is base - 8h (16:00Z previous day).
        val localMidnight = base - 8 * hour
        val now = base + 2 * hour + 30 * MINUTE
        val repo = createRepository(
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "1.5", "100", "0", false)),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-btc", BASELINE_BUCKET, "1"),
                // Deposited between 00:00 and 01:00 local time.
                PrivacyBalanceHourlyDelta("k-btc", localMidnight, "0.5"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1.5")),
            tickers = { it.reply("100") },
            clock = { now },
            zoneId = ZoneId.of("Asia/Shanghai"),
        )
        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        val detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertAmount("50", detail.todayChange?.first)
        assertAmount("50.00", detail.todayChange?.second)
        assertAmount("100", detail.valuePoints.first { it.timestamp == localMidnight }.valueUsd)
        assertAmount("150", detail.valuePoints.first { it.timestamp == localMidnight + hour }.valueUsd)
    }

    @Test
    fun privacyTodayChangeIsNullWhenLocalMidnightValueIsZero() = runBlocking {
        val localMidnight = base - 8 * hour
        val now = base + 6 * hour + 30 * MINUTE
        val depositAfterLocalMidnight = localMidnight + 2 * hour
        val cache = PriceCache()
        val repo = createRepository(
            cache = cache,
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", balance = "1", priceUsd = "100", changeUsd = "0.10", hidden = false)),
            privacyAssets = listOf(AssetBalance("btc", "1", "100", "0.10")),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", depositAfterLocalMidnight, "1")),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1")),
            tickers = { it.reply("100") },
            clock = { now },
            zoneId = ZoneId.of("Asia/Shanghai"),
        )

        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        val d1Detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        val (summaryChange, _) = repo.privacyTodaySummary(userId)

        assertNull(d1Detail.todayChange)
        assertNull(summaryChange)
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
        val requests = mutableListOf<Long>()
        var deltas = listOf(PrivacyBalanceHourlyDelta("k-btc", laterStart - hour, "1"))

        fun buildRepo() = createRepository(
            cache = cache,
            privacyMetas = listOf(btcMeta),
            privacyDeltas = deltas,
            privacySyncState = completedState,
            tickers = {
                requests.add(it.bucket)
                it.reply(when {
                    it.bucket < laterStart -> "50"
                    it.bucket == laterStart -> "0"
                    else -> "100"
                })
            },
            clock = { now },
        )

        assertTrue(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(11, requests.size)
        assertEquals(laterStart, cache.states["btc"]?.allSyncedFrom)
        assertNull(cache.prices[Triple("btc", GRANULARITY_ALL, earlierStart)])
        assertNull(cache.prices[Triple("btc", GRANULARITY_ALL, laterStart)])
        requests.clear()
        cache.bucketQueries.clear()

        // Same week, but windowStart moves earlier: must backfill instead of skipping.
        deltas = listOf(PrivacyBalanceHourlyDelta("k-btc", earlierStart - hour, "1"))
        assertTrue(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        val earlierBuckets = (0..9).map { earlierStart + it * week }
        assertEquals(earlierBuckets, requests.sorted())
        assertEquals(earlierBuckets, cache.bucketQueries.single().second)
        assertEquals(earlierStart, cache.states["btc"]?.allSyncedFrom)
        assertEquals("50", cache.prices[Triple("btc", GRANULARITY_ALL, earlierStart)]?.priceUsd)
        assertFalse(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
    }

    @Test
    fun shortAllMissingOnlyTheStartMarkerSkipsEmptyBucketQueries() = runBlocking {
        val cache = PriceCache()
        cache.states["btc"] = AssetPriceSyncState("btc", 0L, 0L, 0L, 0L, allSyncedTo = base)
        val repo = priceRepository(cache) { error("Unexpected request $it") }
        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertTrue(cache.bucketQueries.isEmpty())
        assertEquals(base, cache.states["btc"]?.allSyncedFrom)
        assertFalse(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
    }

    @Test
    fun allRangeComputesPeriodicPnlBetweenDownsampledPoints() = runBlocking {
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
                PrivacyBalanceHourlyDelta("k-btc", startWeek - hour, "0.0001"),
                PrivacyBalanceHourlyDelta("k-btc", startWeek + hour, "-0.0001"),
                PrivacyBalanceHourlyDelta("k-btc", buyWeek, "1"),
            ),
            privacySyncState = completedState,
            clock = { now },
        )

        val detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertEquals(53, detail.valuePoints.size)
        assertEquals(53, detail.pnlPoints.size)
        // Transfers are priced at their own time, so depositing 1 BTC does not inflate PnL;
        // only price appreciation after the deposit counts as PnL ($100 -> $200 = +$100 for 1 BTC).
        val totalPnl = detail.pnlPoints.last().cumulativePnlUsd
        assertTrue(totalPnl > BigDecimal.ZERO && totalPnl <= BigDecimal("100.01"), "Expected positive price PnL <= 100.01, got $totalPnl")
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
    fun pnlAxisFormattingHandlesSmallNegativeAndCompactThresholds() {
        assertEquals("0.00", formatPnlAxisLabel(0.0))
        assertEquals("0.00", formatPnlAxisLabel(Double.NaN))
        assertEquals("0.00", formatPnlAxisLabel(Double.POSITIVE_INFINITY))
        assertEquals("<0.01", formatPnlAxisLabel(0.005))
        assertEquals("<0.01", formatPnlAxisLabel(0.0001))
        assertEquals(">-0.01", formatPnlAxisLabel(-0.005))
        assertEquals(">-0.01", formatPnlAxisLabel(-0.0001))
        assertEquals("0.01", formatPnlAxisLabel(0.01))
        assertEquals("-0.01", formatPnlAxisLabel(-0.01))
        assertEquals("12.35", formatPnlAxisLabel(12.346))
        assertEquals("-12.35", formatPnlAxisLabel(-12.346))
        assertEquals("999.99", formatPnlAxisLabel(999.99))
        assertEquals("1.00K", formatPnlAxisLabel(999.996))
        assertEquals("-1.00K", formatPnlAxisLabel(-999.996))
        assertEquals("1.50K", formatPnlAxisLabel(1500.0))
        assertEquals("-1.50K", formatPnlAxisLabel(-1500.0))
        assertEquals("1.00M", formatPnlAxisLabel(999_996.0))
        assertEquals("2.50M", formatPnlAxisLabel(2_500_000.0))
        assertEquals("1.00B", formatPnlAxisLabel(999_996_000.0))
        assertEquals("-1.00B", formatPnlAxisLabel(-1_000_000_000.0))
    }

    @Test
    fun allRangeSkipsUnpricedAssetWhenResolvingWindowStart() = runBlocking {
        val now = base + 30 * MINUTE
        val cnbStart = base - 200 * week
        val btcStart = base - 5 * week
        val cache = PriceCache()
        val requests = mutableListOf<TickersRequest>()
        val cnbMeta = PrivacyAssetMeta("cnb", "k-cnb", "100000", "0", "0", false)
        val pricedBtcMeta = PrivacyAssetMeta("btc", "k-btc", "1", "100", "0", false)

        val repo = createRepository(
            cache = cache,
            privacyMetas = listOf(cnbMeta, pricedBtcMeta),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-cnb", cnbStart - hour, "100000"),
                PrivacyBalanceHourlyDelta("k-btc", btcStart - hour, "1"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-cnb", "100000"), OutputAmount("k-btc", "1")),
            tickers = {
                requests.add(it)
                it.reply("100")
            },
            clock = { now },
        )

        val expectedBuckets = (0..5).map { btcStart + it * week }
        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(expectedBuckets, requests.map { it.bucket }.sorted())
        assertTrue(requests.all { it.assetIds == listOf("btc") })
        assertEquals(btcStart, cache.states["btc"]?.allSyncedFrom)

        val detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertEquals(expectedBuckets + now, detail.valuePoints.map { it.timestamp })
        assertAmount("100", detail.valuePoints.first().valueUsd)

        // An asset with livePriceUsd == 0 that already has positive cached ALL history still anchors the window.
        val delistedStart = base - 6 * week
        cache.put(AssetPriceHistory("old", GRANULARITY_ALL, delistedStart, "50"))
        val delistedRepo = createRepository(
            cache = cache,
            privacyMetas = listOf(
                cnbMeta,
                pricedBtcMeta,
                PrivacyAssetMeta("old", "k-old", "2", "0", "0", false),
            ),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-cnb", cnbStart - hour, "100000"),
                PrivacyBalanceHourlyDelta("k-old", delistedStart - hour, "2"),
                PrivacyBalanceHourlyDelta("k-btc", btcStart - hour, "1"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(
                OutputAmount("k-cnb", "100000"),
                OutputAmount("k-old", "2"),
                OutputAmount("k-btc", "1"),
            ),
            tickers = { it.reply("100") },
            clock = { now },
        )
        assertTrue(delistedRepo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(delistedStart, cache.states["btc"]?.allSyncedFrom)
        val withDelisted = delistedRepo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertEquals(delistedStart, withDelisted.valuePoints.first().timestamp)
        assertAmount("100", withDelisted.valuePoints.first().valueUsd)
    }

    @Test
    fun allRangeNonThursdayDepositStartsAtFirstPositiveSampleAndProducesNegativePnlBars() = runBlocking {
        val now = base + 30 * MINUTE
        val week0 = base - 5 * week
        val week1 = base - 4 * week
        val week2 = base - 3 * week
        val week3 = base - 2 * week
        val week4 = base - week
        val depositAt = week0 + 2 * day
        val firstPositiveSample = depositAt + hour
        val cache = PriceCache()
        val quotes = mapOf(
            firstPositiveSample to "100",
            week1 to "120",
            week2 to "90",
            week3 to "100",
            week4 to "110",
            base to "110",
        )
        val repo = createRepository(
            cache = cache,
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "1", "100", "0", false)),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", depositAt, "1")),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1")),
            tickers = { it.reply(quotes.getValue(it.bucket)) },
            clock = { now },
        )

        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(firstPositiveSample, cache.states["btc"]?.allSyncedFrom)

        val detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertEquals(listOf(firstPositiveSample, week1, week2, week3, week4, base, now), detail.valuePoints.map { it.timestamp })
        assertEquals(listOf(firstPositiveSample, week1, week2, week3, week4, base, now), detail.pnlPoints.map { it.timestamp })
        assertAmount("100", detail.valuePoints[0].valueUsd)
        assertAmount("120", detail.valuePoints[1].valueUsd)
        assertAmount("90", detail.valuePoints[2].valueUsd)
        assertAmount("100", detail.valuePoints[3].valueUsd)
        assertAmount("110", detail.valuePoints[4].valueUsd)
        assertAmount("110", detail.valuePoints[5].valueUsd)
        assertAmount("100", detail.valuePoints[6].valueUsd)
        assertAmount("0", detail.pnlPoints[0].intervalPnlUsd)
        assertAmount("20", detail.pnlPoints[1].intervalPnlUsd)
        assertAmount("-30", detail.pnlPoints[2].intervalPnlUsd)
        assertAmount("10", detail.pnlPoints[3].intervalPnlUsd)
        assertAmount("10", detail.pnlPoints[4].intervalPnlUsd)
        assertAmount("0", detail.pnlPoints[5].intervalPnlUsd)
        assertAmount("-10", detail.pnlPoints[6].intervalPnlUsd)
        assertAmount("0", detail.pnlPoints[0].cumulativePnlUsd)
        assertAmount("20", detail.pnlPoints[1].cumulativePnlUsd)
        assertAmount("-10", detail.pnlPoints[2].cumulativePnlUsd)
        assertAmount("0", detail.pnlPoints[3].cumulativePnlUsd)
        assertAmount("10", detail.pnlPoints[4].cumulativePnlUsd)
        assertAmount("10", detail.pnlPoints[5].cumulativePnlUsd)
        assertAmount("0", detail.pnlPoints[6].cumulativePnlUsd)
        assertEquals(listOf(100f, 120f, 90f, 100f, 110f, 110f, 100f), repo.privacySparkline(userId, BalanceHistoryRange.ALL))
    }

    @Test
    fun allRangeDoesNotPeekFutureHistoricalPricesAndTrimsLeadingZeros() = runBlocking {
        val now = base + 30 * MINUTE
        val start = base - 6 * week
        val firstQuoted = base - 2 * week
        val cache = PriceCache()
        val quotes = mapOf(
            start to "0",
            base - 5 * week to "0",
            base - 4 * week to "0",
            base - 3 * week to "0",
            firstQuoted to "100",
            base - week to "80",
            base to "60",
        )
        val repo = createRepository(
            cache = cache,
            privacyMetas = listOf(PrivacyAssetMeta("new", "k-new", "1", "50", "0", false)),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-new", start - hour, "1")),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-new", "1")),
            tickers = { it.reply(quotes.getValue(it.bucket)) },
            clock = { now },
        )

        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        val detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertEquals(listOf(firstQuoted, base - week, base, now), detail.valuePoints.map { it.timestamp })
        assertAmount("100", detail.valuePoints[0].valueUsd)
        assertAmount("80", detail.valuePoints[1].valueUsd)
        assertAmount("60", detail.valuePoints[2].valueUsd)
        assertAmount("50", detail.valuePoints[3].valueUsd)
        assertAmount("0", detail.pnlPoints[0].intervalPnlUsd)
        assertAmount("-20", detail.pnlPoints[1].intervalPnlUsd)
        assertAmount("-20", detail.pnlPoints[2].intervalPnlUsd)
        assertAmount("-10", detail.pnlPoints[3].intervalPnlUsd)
        assertAmount("-50", detail.pnlPoints[3].cumulativePnlUsd)

        // Direct calculator check: neither ALL nor fixed ranges ever borrow future or live prices for historical timestamps.
        val timestamps = listOf(start, firstQuoted, now)
        val trackedNoHistory = AssetBalanceSeries(
            assetId = "tracked",
            liveAmount = BigDecimal("1"),
            livePriceUsd = BigDecimal("50"),
            sortedDeltas = listOf(start - hour to BigDecimal("1")),
        )
        val dust = AssetBalanceSeries(
            assetId = "dust",
            liveAmount = BigDecimal("0.003"),
            livePriceUsd = BigDecimal("3"),
            sortedDeltas = listOf(start - hour to BigDecimal("0.003")),
        )
        val allValues = WalletBalanceCalculator.computeValueSeries(
            assets = listOf(trackedNoHistory, dust),
            storedPricesByAsset = emptyMap(),
            timestamps = timestamps,
            endTime = now,
            trackedAssetIds = setOf("tracked"),
            trimLeadingZeroValues = true,
        )
        assertTrue(allValues.isEmpty())

        val nonAllValues = WalletBalanceCalculator.computeValueSeries(
            assets = listOf(trackedNoHistory),
            storedPricesByAsset = mapOf("tracked" to listOf(AssetPriceHistory("tracked", GRANULARITY_WEEKLY, firstQuoted, "100"))),
            timestamps = timestamps,
            endTime = now,
            trackedAssetIds = setOf("tracked"),
            trimLeadingZeroValues = false,
        )
        assertEquals(3, nonAllValues.size)
        assertAmount("0", nonAllValues[0].valueUsd)
        assertAmount("100", nonAllValues[1].valueUsd)
        assertAmount("50", nonAllValues[2].valueUsd)
    }

    @Test
    fun allRangeScrubBalanceHeaderInfoAlwaysShowsChangeAndPercentage() = runBlocking {
        val now = base + 30 * MINUTE
        val week0 = base - 5 * week
        val week1 = base - 4 * week
        val week2 = base - 3 * week
        val week3 = base - 2 * week
        val week4 = base - week
        val depositAt = week0 + 2 * day
        val firstPositiveSample = depositAt + hour
        val cache = PriceCache()
        val quotes = mapOf(
            firstPositiveSample to "100",
            week1 to "120",
            week2 to "90",
            week3 to "100",
            week4 to "110",
            base to "110",
        )
        val repo = createRepository(
            cache = cache,
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "1", "100", "0", false)),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", depositAt, "1")),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1")),
            tickers = { it.reply(quotes.getValue(it.bucket)) },
            clock = { now },
        )

        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        val detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        val valueState = WalletBalanceChartState(
            expandable = true,
            expanded = true,
            selectedRange = BalanceHistoryRange.ALL,
            chartMode = BalanceChartMode.VALUE,
            data = detail,
        )
        val pnlState = valueState.copy(chartMode = BalanceChartMode.PNL)

        val expectedValue = listOf(
            Triple("100", "0", "0.00"),
            Triple("120", "20", "20.00"),
            Triple("90", "-10", "-10.00"),
            Triple("100", "0", "0.00"),
            Triple("110", "10", "10.00"),
            Triple("110", "10", "10.00"),
            Triple("100", "0", "0.00"),
        )
        val expectedPnl = listOf(
            Triple("0", "0", "0.00"),
            Triple("20", "20", "20.00"),
            Triple("-30", "-10", "-10.00"),
            Triple("10", "0", "0.00"),
            Triple("10", "10", "10.00"),
            Triple("0", "10", "10.00"),
            Triple("-10", "0", "0.00"),
        )
        assertEquals(expectedValue.size, detail.valuePoints.size)
        for (idx in expectedValue.indices) {
            val (expVal, expChange, expPct) = expectedValue[idx]
            val valueHeader = balanceHeaderInfo(valueState, highlightedIndex = idx, todayLabel = "Today")
            assertAmount(expVal, valueHeader.valueUsd)
            assertNotNull(valueHeader.change)
            assertAmount(expChange, valueHeader.change.first)
            assertAmount(expPct, valueHeader.change.second)
            assertNull(valueHeader.label)
        }
        assertEquals(expectedPnl.size, detail.pnlPoints.size)
        for (idx in expectedPnl.indices) {
            val (expIntervalPnl, expCumPnl, expCumPct) = expectedPnl[idx]
            val pnlHeader = balanceHeaderInfo(pnlState, highlightedIndex = idx, todayLabel = "Today")
            assertAmount(expIntervalPnl, pnlHeader.valueUsd)
            assertTrue(pnlHeader.isIntervalPnl)
            assertNotNull(pnlHeader.change)
            assertAmount(expCumPnl, pnlHeader.change.first)
            assertAmount(expCumPct, pnlHeader.change.second)
            assertNull(pnlHeader.label)
        }
    }

    @Test
    fun allRangeWindowChangeBackfillsMissingBucketsWithoutInfiniteLoop() = runBlocking {
        val now = base + 30 * MINUTE
        val wideStart = base - 104 * week
        val narrowStart = base - 10 * week
        val cache = PriceCache()
        val requests = mutableListOf<Long>()
        var deltas = listOf(PrivacyBalanceHourlyDelta("k-btc", wideStart - hour, "1"))

        fun buildRepo() = createRepository(
            cache = cache,
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "1", "100", "0", false)),
            privacyDeltas = deltas,
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1")),
            tickers = {
                requests.add(it.bucket)
                it.reply(if (it.bucket < wideStart + 4 * week) "0" else "100")
            },
            clock = { now },
        )

        assertTrue(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(52, requests.size)
        assertEquals(wideStart, cache.states["btc"]?.allSyncedFrom)
        assertEquals(base, cache.states["btc"]?.allSyncedTo)

        // Zero-quoted early buckets must not trigger repeated fetches once allSyncedFrom == windowStart.
        requests.clear()
        assertFalse(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertTrue(requests.isEmpty())

        // Shrinking from a 105-week sparse window to an 11-week dense window backfills only missing buckets.
        val cachedNarrowBefore = cache.rows(GRANULARITY_ALL)
            .map { it.bucketAt }
            .filter { it in narrowStart..base }
            .toSet()
        val fullNarrowBuckets = (0..10).map { narrowStart + it * week }
        val expectedMissing = fullNarrowBuckets.filter { it !in cachedNarrowBefore }
        assertTrue(expectedMissing.isNotEmpty())

        deltas = listOf(PrivacyBalanceHourlyDelta("k-btc", narrowStart - hour, "1"))
        requests.clear()
        assertTrue(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(expectedMissing, requests.sorted())
        assertEquals(narrowStart, cache.states["btc"]?.allSyncedFrom)

        requests.clear()
        assertFalse(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun allRangeHidingAndUnhidingOlderAssetSwitchesWindowAndWaitsForSync() = runBlocking {
        val now = base + 30 * MINUTE
        val oldStart = base - 104 * week
        val newStart = base - 10 * week
        val cache = PriceCache()
        val requests = mutableListOf<TickersRequest>()
        var hideEth = false

        fun buildRepo() = createRepository(
            cache = cache,
            privacyMetas = listOf(
                PrivacyAssetMeta("eth", "k-eth", "1", "200", "0", hideEth),
                PrivacyAssetMeta("btc", "k-btc", "1", "100", "0", false),
            ),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-eth", oldStart - hour, "1"),
                PrivacyBalanceHourlyDelta("k-btc", newStart - hour, "1"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-eth", "1"), OutputAmount("k-btc", "1")),
            tickers = {
                requests.add(it)
                it.reply("100")
            },
            clock = { now },
        )

        assertTrue(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(oldStart, cache.states["btc"]?.allSyncedFrom)
        assertEquals(53, buildRepo().loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL).valuePoints.size)

        // Hide older ETH -> windowStart moves to newStart; local read waits (empty) until missing buckets sync.
        hideEth = true
        val pendingDetail = buildRepo().loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertTrue(pendingDetail.valuePoints.isEmpty())
        assertTrue(pendingDetail.pnlPoints.isEmpty())

        requests.clear()
        assertTrue(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertTrue(requests.isNotEmpty())
        assertTrue(requests.all { it.assetIds == listOf("btc") })
        assertEquals(newStart, cache.states["btc"]?.allSyncedFrom)

        val narrowedDetail = buildRepo().loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertEquals(12, narrowedDetail.valuePoints.size)
        assertEquals(newStart, narrowedDetail.valuePoints.first().timestamp)
        assertFalse(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))

        // Unhide ETH -> windowStart expands back to oldStart; cached sparse buckets are reused without re-fetching.
        hideEth = false
        requests.clear()
        assertTrue(buildRepo().syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertTrue(requests.isEmpty())
        assertEquals(oldStart, cache.states["btc"]?.allSyncedFrom)
        assertEquals(53, buildRepo().loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL).valuePoints.size)
    }

    @Test
    fun allRangeEmptyZeroAndSingleNowPointReturnEmptySeries() = runBlocking {
        // 1. Empty wallet.
        val emptyRepo = createRepository(
            privacyMetas = emptyList(),
            privacyDeltas = emptyList(),
            privacySyncState = completedState,
            unspentOutputs = emptyList(),
            clock = { base + 30 * MINUTE },
        )
        val emptyDetail = emptyRepo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertTrue(emptyDetail.valuePoints.isEmpty())
        assertTrue(emptyDetail.pnlPoints.isEmpty())
        assertFalse(emptyDetail.hasRenderableChart(BalanceChartMode.VALUE))
        assertFalse(emptyDetail.hasRenderableChart(BalanceChartMode.PNL))
        assertTrue(emptyRepo.privacySparkline(userId, BalanceHistoryRange.ALL).isEmpty())

        // 2. All historical values are zero (unpriced asset only).
        val zeroRepo = createRepository(
            privacyMetas = listOf(PrivacyAssetMeta("cnb", "k-cnb", "100", "0", "0", false)),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-cnb", base - 3 * week - hour, "100")),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-cnb", "100")),
            clock = { base + 30 * MINUTE },
        )
        val zeroDetail = zeroRepo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertTrue(zeroDetail.valuePoints.isEmpty())
        assertTrue(zeroDetail.pnlPoints.isEmpty())
        assertFalse(zeroDetail.hasRenderableChart(BalanceChartMode.VALUE))
        assertFalse(zeroDetail.hasRenderableChart(BalanceChartMode.PNL))
        assertTrue(zeroRepo.privacySparkline(userId, BalanceHistoryRange.ALL).isEmpty())

        // 3. First deposit happened in the latest hour (firstPositiveSample == now) -> no historical sample before `now`.
        val cache = PriceCache()
        val afterLastBucketNow = base + 2 * hour
        val singlePointRepo = createRepository(
            cache = cache,
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "1", "100", "0", false)),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", base + hour, "1")),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1")),
            tickers = { it.reply("100") },
            clock = { afterLastBucketNow },
        )
        assertFalse(singlePointRepo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        val singlePointDetail = singlePointRepo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertTrue(singlePointDetail.valuePoints.isEmpty())
        assertTrue(singlePointDetail.pnlPoints.isEmpty())
        assertFalse(singlePointDetail.hasRenderableChart(BalanceChartMode.VALUE))
        assertFalse(singlePointDetail.hasRenderableChart(BalanceChartMode.PNL))
        assertTrue(singlePointRepo.privacySparkline(userId, BalanceHistoryRange.ALL).isEmpty())
    }

    @Test
    fun reconcileExcludesNewerAndPendingOutputsAndSchedulesWhenLocalAdvances() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MixinDatabase::class.java)
            .setDriver(AndroidSQLiteDriver()).allowMainThreadQueries().build()
        try {
            val outputDao = db.outputDao()
            val created = Instant.ofEpochMilli(base - 10 * hour).toString()
            outputDao.insertList(
                listOf(
                    // Valid unspent <= lastSequence (10)
                    output(seq = 5L, asset = "k-btc", amount = "2", state = "unspent", createdAt = created),
                    // Newer output written during token fetch (seq 11 > 10) -> must be excluded from reconcile
                    output(seq = 11L, asset = "k-btc", amount = "3", state = "unspent", createdAt = created),
                    // Local pending change output (seq 0) -> must be excluded from reconcile
                    output(seq = 0L, asset = "k-btc", amount = "1", state = "pending", createdAt = created, updatedAt = ""),
                    // Local consolidation placeholder (seq 0, empty updatedAt) -> must be excluded from reconcile
                    output(seq = 0L, asset = "k-btc", amount = "4", state = "unspent", createdAt = created, updatedAt = ""),
                    // Inscription -> excluded
                    output(seq = 6L, asset = "k-btc", amount = "9", state = "unspent", createdAt = created, inscriptionHash = "ins"),
                ),
            )
            val bounded = outputDao.findUnspentOutputAmountsUpTo(10L)
            assertEquals(listOf(OutputAmount("k-btc", "2", null)), bounded)
            val liveBalances = SyncPrivacyBalanceHistoryJob.sumOutputAmountsByKernel(bounded)
            val diffs = SyncPrivacyBalanceHistoryJob.computeReconcileDiffs(
                allDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", base - 10 * hour, "2")),
                liveBalancesByKernel = liveBalances,
            )
            // Zero drift: seq 11 (+3) is NOT double-counted by reconcile.
            assertTrue(diffs.isEmpty())

            // When localLatestSequence > state.lastSequence, shouldScheduleHistorySync returns true so incremental sync picks up seq 11.
            val syncState = completedState.copy(lastSequence = 10L, syncedToHour = base)
            val aheadRepo = createRepository(
                privacyMetas = listOf(btcMeta),
                privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", base - 10 * hour, "2")),
                privacySyncState = syncState,
                unspentOutputs = bounded,
                latestOutputSequence = 11L,
                clock = { base + 30 * MINUTE },
            )
            assertTrue(aheadRepo.shouldScheduleHistorySync(userId))
        } finally {
            db.close()
        }
    }

    @Test
    fun reconcileRebuildsDriftedAssetsBySpentAtClearsStaleInitDeltasAndRespectsHistoryVersion() = runBlocking {
        val currentHour = base + 9 * hour
        val createdMs = base - 48 * hour
        val spentAtMs = base - 4 * hour + 15 * MINUTE
        val signedAtMs = base - 3 * hour + 40 * MINUTE
        val updatedAtMs = base - 2 * hour + 5 * MINUTE

        // 1. accumulateOutputDeltas respects maxSequence and buckets spent outputs at spent_at -> signed_at -> updated_at.
        val serverOutputs = listOf(
            output(
                seq = 10L,
                asset = "k-btc",
                amount = "1.5",
                state = "spent",
                createdAt = Instant.ofEpochMilli(createdMs).toString(),
                spentAt = Instant.ofEpochMilli(spentAtMs).toString(),
            ),
            output(
                seq = 11L,
                asset = "k-btc",
                amount = "0.5",
                state = "unspent", // signed_at present also marks output as spent
                createdAt = Instant.ofEpochMilli(createdMs).toString(),
                signedAt = Instant.ofEpochMilli(signedAtMs).toString(),
            ),
            output(
                seq = 12L,
                asset = "k-btc",
                amount = "0.25",
                state = "spent",
                createdAt = Instant.ofEpochMilli(createdMs).toString(),
                updatedAt = Instant.ofEpochMilli(updatedAtMs).toString(),
            ),
            // Beyond maxSequence=12 -> must be ignored during asset rebuild up to lastSequence
            output(
                seq = 13L,
                asset = "k-btc",
                amount = "9",
                state = "unspent",
                createdAt = Instant.ofEpochMilli(currentHour).toString(),
            ),
        )
        val (rebuiltDeltas, _) = SyncPrivacyBalanceHistoryJob.accumulateOutputDeltas(
            outputs = serverOutputs,
            lastSequence = -1L,
            maxSequence = 12L,
        )
        assertAmount("2.25", rebuiltDeltas["k-btc" to createdMs])
        assertAmount("-1.5", rebuiltDeltas["k-btc" to (base - 4 * hour)])
        assertAmount("-0.5", rebuiltDeltas["k-btc" to (base - 3 * hour)])
        assertAmount("-0.25", rebuiltDeltas["k-btc" to (base - 2 * hour)])
        assertNull(rebuiltDeltas["k-btc" to currentHour])

        // 2. Room verification: ensureHistoryVersion resets v1 state, applyPageDeltas(stored==null) clears stale deltas,
        //    replaceAssetDeltas atomically replaces drifted asset deltas without touching currentHour or other assets.
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MixinDatabase::class.java)
            .setDriver(AndroidSQLiteDriver()).allowMainThreadQueries().build()
        try {
            val historyDao = db.privacyBalanceHistoryDao()
            // Legacy state without history version -> needsHistoryVersionReset is true; ensureHistoryVersion clears & sets "2".
            historyDao.insertSuspend(PrivacyBalanceHourlyDelta("k-stale", base - 10 * hour, "99"))
            historyDao.upsertSyncState(completedState)
            assertTrue(historyDao.needsHistoryVersionReset())
            historyDao.ensureHistoryVersion()
            assertFalse(historyDao.needsHistoryVersionReset())
            assertTrue(historyDao.allDeltas().isEmpty())
            assertNull(historyDao.getSyncState(userId))

            // Simulate orphaned deltas remaining when syncState is null -> applyPageDeltas(stored==null) must clear them (no 200% doubling).
            historyDao.insertSuspend(PrivacyBalanceHourlyDelta("k-btc", createdMs, "2.25"))
            val initState = completedState.copy(lastSequence = 12L, syncedToHour = base - 12 * hour)
            assertTrue(
                historyDao.applyPageDeltas(
                    pageDeltas = mapOf(("k-btc" to createdMs) to BigDecimal("2.25")),
                    expectedLastSequence = -1L,
                    state = initState,
                ),
            )
            assertEquals(1, historyDao.allDeltas().size)
            assertAmount("2.25", historyDao.allDeltas().single().deltaAmount.toBigDecimal())

            // Replace drifted k-btc deltas with server-rebuilt deltas up to sequence 12 -> UPDATED; second call -> UNCHANGED; mismatched seq -> ABORTED.
            assertEquals(
                ReplaceAssetDeltasResult.UPDATED,
                historyDao.replaceAssetDeltas("k-btc", rebuiltDeltas, currentHour, userId, expectedLastSequence = 12L),
            )
            val stored = historyDao.allDeltas().associate { (it.kernelAssetId to it.bucketHour) to it.deltaAmount.toBigDecimal() }
            assertAmount("2.25", stored["k-btc" to createdMs])
            assertAmount("-1.5", stored["k-btc" to (base - 4 * hour)])
            assertAmount("-0.5", stored["k-btc" to (base - 3 * hour)])
            assertAmount("-0.25", stored["k-btc" to (base - 2 * hour)])
            assertNull(stored["k-btc" to currentHour])
            assertEquals(currentHour, historyDao.getSyncState(userId)?.syncedToHour)

            assertEquals(
                ReplaceAssetDeltasResult.UNCHANGED,
                historyDao.replaceAssetDeltas("k-btc", rebuiltDeltas, currentHour, userId, expectedLastSequence = 12L),
            )
            assertEquals(
                ReplaceAssetDeltasResult.ABORTED,
                historyDao.replaceAssetDeltas("k-btc", rebuiltDeltas, currentHour, userId, expectedLastSequence = 999L),
            )

            // updateUtxoToSigned populates signed_at and updated_at.
            val signedIso = Instant.ofEpochMilli(signedAtMs).toString()
            db.outputDao().insertSuspend(output(seq = 20L, asset = "k-btc", amount = "1", state = "unspent", createdAt = Instant.ofEpochMilli(createdMs).toString()))
            assertEquals(1, db.outputDao().updateUtxoToSigned(listOf("out-20"), signedIso))
        } finally {
            db.close()
        }

        // 3. No-op reconcile cooldown suppresses immediate re-scheduling, and needsHistoryVersionReset always schedules.
        val nowMs = base + 30 * MINUTE
        val syncState = completedState.copy(lastSequence = 10L, syncedToHour = base)
        val driftedRepo = createRepository(
            privacyMetas = listOf(btcMeta),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", base - 10 * hour, "2")),
            privacySyncState = syncState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1")),
            latestOutputSequence = 10L,
            clock = { nowMs },
        )
        SyncPrivacyBalanceHistoryJob.clearReconcileCooldown()
        assertTrue(driftedRepo.shouldScheduleHistorySync(userId))
        SyncPrivacyBalanceHistoryJob.markNoOpReconcileCooldown(userId, nowMs)
        assertFalse(driftedRepo.shouldScheduleHistorySync(userId))
        SyncPrivacyBalanceHistoryJob.clearReconcileCooldown()

        val needsResetRepo = createRepository(
            privacyMetas = listOf(btcMeta),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", base - 10 * hour, "2")),
            privacySyncState = syncState,
            unspentOutputs = listOf(OutputAmount("k-btc", "2")),
            latestOutputSequence = 10L,
            needsHistoryVersionReset = true,
            clock = { nowMs },
        )
        assertTrue(needsResetRepo.shouldScheduleHistorySync(userId))
    }

    @Test
    fun missingHistoricalPriceNeverUsesFutureOrLiveAndHidesTodayPnl() = runBlocking {
        // Asia/Shanghai local midnight = base - 8h (16:00Z previous day), now = base + 2h + 30m.
        val localMidnight = base - 8 * hour
        val now = base + 2 * hour + 30 * MINUTE
        val cache = PriceCache()

        // BTC has full hourly history ($100 at midnight -> $110 live).
        // NEWTOKEN was held before midnight, has live price $50, but ONLY has quotes starting AFTER midnight (base - 6h).
        val repo = createRepository(
            cache = cache,
            privacyMetas = listOf(
                PrivacyAssetMeta("btc", "k-btc", "1", "110", "0.10", false),
                PrivacyAssetMeta("new", "k-new", "10", "50", "0", false),
            ),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-btc", BASELINE_BUCKET, "1"),
                PrivacyBalanceHourlyDelta("k-new", localMidnight - 2 * hour, "10"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1"), OutputAmount("k-new", "10")),
            tickers = { req ->
                MixinResponse<List<Ticker>>().apply {
                    data = req.assetIds.map { id ->
                        val p = when {
                            id == "btc" -> "100"
                            req.bucket <= localMidnight -> "0" // Missing quote at and before local midnight!
                            else -> "40"
                        }
                        Ticker(p, "0")
                    }
                }
            },
            clock = { now },
            zoneId = ZoneId.of("Asia/Shanghai"),
        )

        assertTrue(repo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        val detail = repo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        val midnightPoint = detail.valuePoints.first { it.timestamp == localMidnight }
        // NEWTOKEN must NOT borrow future ($40) or live ($50) price at midnight; only BTC ($100) is priced.
        assertAmount("100", midnightPoint.valueUsd)
        // Because a tracked asset held at midnight is missing its midnight baseline price, Today PnL must be hidden.
        assertNull(detail.todayChange)
        assertNull(repo.privacyTodaySummary(userId).first)

        // If NEWTOKEN was bought AFTER midnight (amount at midnight == 0), missing midnight price does NOT hide Today PnL.
        val boughtLaterRepo = createRepository(
            cache = cache,
            privacyMetas = listOf(
                PrivacyAssetMeta("btc", "k-btc", "1", "110", "0.10", false),
                PrivacyAssetMeta("new", "k-new", "10", "50", "0", false),
            ),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-btc", BASELINE_BUCKET, "1"),
                PrivacyBalanceHourlyDelta("k-new", localMidnight + hour, "10"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1"), OutputAmount("k-new", "10")),
            tickers = { error("Should reuse cache") },
            clock = { now },
            zoneId = ZoneId.of("Asia/Shanghai"),
        )
        val boughtLaterDetail = boughtLaterRepo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertNotNull(boughtLaterDetail.todayChange)
        assertAmount("510", boughtLaterDetail.todayChange.first)
        assertAmount("510.00", boughtLaterDetail.todayChange.second)
    }

    @Test
    fun todayPnlExcludesSmallUnpricedLongTailAndHidesAtFivePercentOrZeroStart() = runBlocking {
        val localMidnight = base - 8 * hour
        val now = base + 2 * hour + 30 * MINUTE

        // 1. Unquoted long-tail asset (< 5% of portfolio) is excluded from today's delta instead of hiding Today's PnL.
        val longTailRepo = createRepository(
            privacyMetas = listOf(
                PrivacyAssetMeta("btc", "k-btc", "1", "1100", "0.10", false),
                PrivacyAssetMeta("tail", "k-tail", "1", "20", "0", false),
            ),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-btc", BASELINE_BUCKET, "1"),
                PrivacyBalanceHourlyDelta("k-tail", BASELINE_BUCKET, "1"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1"), OutputAmount("k-tail", "1")),
            tickers = { req ->
                MixinResponse<List<Ticker>>().apply {
                    data = req.assetIds.map { id ->
                        Ticker(if (id == "btc") "1000" else "0", "0")
                    }
                }
            },
            clock = { now },
            zoneId = ZoneId.of("Asia/Shanghai"),
        )
        assertTrue(longTailRepo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        val longTailDetail = longTailRepo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertNotNull(longTailDetail.todayChange)
        assertAmount("100", longTailDetail.todayChange.first)
        assertAmount("10.00", longTailDetail.todayChange.second)

        // 2. Boundary: 4.9% unpriced share keeps Today's PnL visible; 5.0% hides it.
        val belowThresholdRepo = createRepository(
            privacyMetas = listOf(
                PrivacyAssetMeta("btc", "k-btc", "1", "951", "0", false),
                PrivacyAssetMeta("tail", "k-tail", "1", "49", "0", false),
            ),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-btc", BASELINE_BUCKET, "1"),
                PrivacyBalanceHourlyDelta("k-tail", BASELINE_BUCKET, "1"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1"), OutputAmount("k-tail", "1")),
            tickers = { req ->
                MixinResponse<List<Ticker>>().apply {
                    data = req.assetIds.map { id ->
                        Ticker(if (id == "btc") "951" else "0", "0")
                    }
                }
            },
            clock = { now },
            zoneId = ZoneId.of("Asia/Shanghai"),
        )
        assertTrue(belowThresholdRepo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        val belowThresholdDetail = belowThresholdRepo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertNotNull(belowThresholdDetail.todayChange)
        assertAmount("0", belowThresholdDetail.todayChange.first)
        assertAmount("0.00", belowThresholdDetail.todayChange.second)

        val atThresholdRepo = createRepository(
            privacyMetas = listOf(
                PrivacyAssetMeta("btc", "k-btc", "1", "950", "0", false),
                PrivacyAssetMeta("tail", "k-tail", "1", "50", "0", false),
            ),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-btc", BASELINE_BUCKET, "1"),
                PrivacyBalanceHourlyDelta("k-tail", BASELINE_BUCKET, "1"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1"), OutputAmount("k-tail", "1")),
            tickers = { req ->
                MixinResponse<List<Ticker>>().apply {
                    data = req.assetIds.map { id ->
                        Ticker(if (id == "btc") "950" else "0", "0")
                    }
                }
            },
            clock = { now },
            zoneId = ZoneId.of("Asia/Shanghai"),
        )
        assertTrue(atThresholdRepo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        val atThresholdDetail = atThresholdRepo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertNull(atThresholdDetail.todayChange)

        // 3. Selling an unpriced >= 5% holding intraday still hides Today's PnL based on midnight unpriced exposure.
        val soldIntradayRepo = createRepository(
            privacyMetas = listOf(
                PrivacyAssetMeta("btc", "k-btc", "1", "950", "0", false),
                PrivacyAssetMeta("tail", "k-tail", "0", "50", "0", false),
            ),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-btc", BASELINE_BUCKET, "1"),
                PrivacyBalanceHourlyDelta("k-tail", BASELINE_BUCKET, "1"),
                PrivacyBalanceHourlyDelta("k-tail", localMidnight + hour, "-1"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1")),
            tickers = { req ->
                MixinResponse<List<Ticker>>().apply {
                    data = req.assetIds.map { id ->
                        Ticker(if (id == "btc") "950" else "0", "0")
                    }
                }
            },
            clock = { now },
            zoneId = ZoneId.of("Asia/Shanghai"),
        )
        assertTrue(soldIntradayRepo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        val soldIntradayDetail = soldIntradayRepo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertNull(soldIntradayDetail.todayChange)

        // 4. Holding only an asset with future quotes (> local midnight) leaves startValue == 0 and hides Today's PnL.
        val zeroStartFutureQuoteRepo = createRepository(
            privacyMetas = listOf(
                PrivacyAssetMeta("new", "k-new", "10", "50", "0", false),
            ),
            privacyDeltas = listOf(
                PrivacyBalanceHourlyDelta("k-new", BASELINE_BUCKET, "10"),
            ),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-new", "10")),
            tickers = { req ->
                MixinResponse<List<Ticker>>().apply {
                    data = req.assetIds.map {
                        Ticker(if (req.bucket <= localMidnight) "0" else "40", "0")
                    }
                }
            },
            clock = { now },
            zoneId = ZoneId.of("Asia/Shanghai"),
        )
        assertTrue(zeroStartFutureQuoteRepo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.D1))
        val zeroStartDetail = zeroStartFutureQuoteRepo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.D1)
        assertNull(zeroStartDetail.todayChange)
        assertAmount("0", zeroStartDetail.valuePoints.first { it.timestamp == localMidnight }.valueUsd)
    }

    @Test
    fun allRangePreservesFirstWeekAndUsesUnifiedSamplingGrid() = runBlocking {
        // 1. Deposit <= 1D -> hourly step; <= 1W -> 6-hour step; <= 1M -> daily step.
        val hourlyBuckets = WalletBalanceCalculator.allBuckets(base, base + 5 * hour + 30 * MINUTE, 52)
        assertEquals((1..5).map { base + it * hour }, hourlyBuckets)

        val shortNow = base + 4 * day + 30 * MINUTE
        val shortDeposit = base + 1 * day
        val shortFirstSample = shortDeposit + hour
        val shortCache = PriceCache()
        val shortRequests = mutableListOf<Long>()
        val shortRepo = createRepository(
            cache = shortCache,
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "1", "120", "0", false)),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", shortDeposit, "1")),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1")),
            tickers = {
                shortRequests.add(it.bucket)
                it.reply("100")
            },
            clock = { shortNow },
        )
        val expectedShortBuckets = WalletBalanceCalculator.allBuckets(shortDeposit, shortNow, 52)
        assertTrue(expectedShortBuckets.size > 10, "3-day span should use 6-hour adaptive step, got ${expectedShortBuckets.size}")
        assertEquals(shortFirstSample, expectedShortBuckets.first())
        assertTrue(shortRepo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(expectedShortBuckets, shortRequests.sorted())
        val shortDetail = shortRepo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        assertEquals(expectedShortBuckets + shortNow, shortDetail.valuePoints.map { it.timestamp })
        assertAmount("100", shortDetail.valuePoints.first().valueUsd)
        assertAmount("120", shortDetail.valuePoints.last().valueUsd)

        val dailyBuckets = WalletBalanceCalculator.allBuckets(base, base + 15 * day + 30 * MINUTE, 52)
        assertEquals(base + hour, dailyBuckets.first())
        assertEquals(base + 15 * day, dailyBuckets.last())
        assertEquals(16, dailyBuckets.size)

        // 2. Long history (> 52 weeks) with leading zero-price samples -> display never resamples off the synced bucket grid.
        val longNow = base + 30 * MINUTE
        val longStart = base - 104 * week
        val longCache = PriceCache()
        val syncedBuckets = mutableSetOf<Long>()
        val longRepo = createRepository(
            cache = longCache,
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "1", "150", "0", false)),
            privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", longStart - hour, "1")),
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1")),
            tickers = {
                syncedBuckets.add(it.bucket)
                it.reply(if (it.bucket < longStart + 6 * week) "0" else "100")
            },
            clock = { longNow },
        )
        assertTrue(longRepo.syncMissingPrivacyPricesIfNeeded(userId, BalanceHistoryRange.ALL))
        assertEquals(52, syncedBuckets.size)
        val longDetail = longRepo.loadLocalPrivacyBalanceDetail(userId, BalanceHistoryRange.ALL)
        val displayedHistorical = longDetail.valuePoints.dropLast(1).map { it.timestamp }
        assertTrue(displayedHistorical.isNotEmpty())
        assertTrue(syncedBuckets.containsAll(displayedHistorical), "Displayed timestamps must be a subset of synced buckets")
    }

    @Test
    fun pnlPricesTransfersAtTheirOwnTimeAndStopsAccruingAfterWithdrawal() {
        val t0 = base - 4 * hour
        val t1 = base
        // Hold 1 BTC at t0 ($100), withdraw 1 BTC at t0 + 1h (transfer midpoint = t0 + 1.5h), price rises to $120 at t0 + 2h and $200 at t1.
        // Finer hourly prices: t0=$100, t0+1h=$105, t0+2h=$115 -> midpoint (t0+1.5h) interpolates to $110.
        // Expected PnL = 1 * ($110 - $100) = +$10 (stops accruing after leaving wallet!).
        val withdrawAsset = AssetBalanceSeries(
            assetId = "btc",
            liveAmount = BigDecimal.ZERO,
            livePriceUsd = BigDecimal("200"),
            sortedDeltas = listOf(
                BASELINE_BUCKET to BigDecimal("1"),
                t0 + hour to BigDecimal("-1"),
            ),
        )
        val coarsePrices = mapOf(
            "btc" to listOf(
                AssetPriceHistory("btc", GRANULARITY_HOUR_6, t0, "100"),
                AssetPriceHistory("btc", GRANULARITY_HOUR_6, t1, "200"),
            ),
        )
        val finerPrices = mapOf(
            "btc" to listOf(
                AssetPriceHistory("btc", GRANULARITY_HOURLY, t0 + hour, "105"),
                AssetPriceHistory("btc", GRANULARITY_HOURLY, t0 + 2 * hour, "115"),
            ),
        )
        val withdrawSeries = WalletBalanceCalculator.computeValueAndPnlSeries(
            assets = listOf(withdrawAsset),
            storedPricesByAsset = coarsePrices,
            finerPricesByAsset = finerPrices,
            timestamps = listOf(t0, t1),
            endTime = t1,
            trackedAssetIds = setOf("btc"),
            hasLeadIn = true,
        )
        assertEquals(1, withdrawSeries.pnlPoints.size)
        assertAmount("10", withdrawSeries.pnlPoints.single().intervalPnlUsd)
        assertAmount("10", withdrawSeries.pnlPoints.single().cumulativePnlUsd)
        assertAmount("100", withdrawSeries.pnlPoints.single().cumulativeCostBasisUsd)

        // Deposit 1 BTC at t0 + 1h (midpoint interpolates to $110), end price $200 -> PnL = 1 * ($200 - $110) = +$90 (not +$200).
        val depositAsset = AssetBalanceSeries(
            assetId = "btc",
            liveAmount = BigDecimal("1"),
            livePriceUsd = BigDecimal("200"),
            sortedDeltas = listOf(t0 + hour to BigDecimal("1")),
        )
        val depositSeries = WalletBalanceCalculator.computeValueAndPnlSeries(
            assets = listOf(depositAsset),
            storedPricesByAsset = coarsePrices,
            finerPricesByAsset = finerPrices,
            timestamps = listOf(t0, t1),
            endTime = t1,
            trackedAssetIds = setOf("btc"),
            hasLeadIn = true,
        )
        assertAmount("90", depositSeries.pnlPoints.single().intervalPnlUsd)
        assertAmount("90", depositSeries.pnlPoints.single().cumulativePnlUsd)
        assertAmount("110", depositSeries.pnlPoints.single().cumulativeCostBasisUsd)
    }

    @Test
    fun controllerDefersRefreshWhileScrubbingAndPersistsExpandedState() = runBlocking {
        val now = base + 30 * MINUTE
        var livePrice = "100"
        val cache = PriceCache()
        val repo = createRepository(
            cache = cache,
            privacyMetas = listOf(PrivacyAssetMeta("btc", "k-btc", "1", livePrice, "0", false)),
            privacyDeltas = btcBaseline,
            privacySyncState = completedState,
            unspentOutputs = listOf(OutputAmount("k-btc", "1")),
            tickers = { it.reply("100") },
            clock = { now },
        )
        BalanceHistoryRange.entries.forEach { repo.syncMissingPrivacyPricesIfNeeded(userId, it) }

        var persistedExpanded = false
        val scopeHome = CoroutineScope(coroutineContext + SupervisorJob())
        val scopeAssets = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val home = WalletBalanceChartController(
                scope = scopeHome,
                historyRepository = repo,
                initialExpanded = { persistedExpanded },
                onExpandedChanged = { persistedExpanded = it },
            )
            home.bindPrivacy(userId)
            home.refreshSummary()
            assertFalse(home.state.value.expanded)

            home.toggleExpanded()
            assertTrue(persistedExpanded)
            assertTrue(home.state.value.expanded)
            repeat(50) {
                if (home.state.value.data != null && !home.state.value.isChartLoading) return@repeat
                delay(10)
            }
            val dataBeforeScrub = assertNotNull(home.state.value.data)

            // While scrubbing, refreshSummary must defer without mutating state.
            home.setScrubbing(true)
            home.refreshSummary()
            assertEquals(dataBeforeScrub, home.state.value.data)
            home.setScrubbing(false)

            // Cold-start / second controller restores persisted expanded state and loads detail automatically.
            val assets = WalletBalanceChartController(
                scope = scopeAssets,
                historyRepository = repo,
                initialExpanded = { persistedExpanded },
                onExpandedChanged = { persistedExpanded = it },
            )
            assets.bindPrivacy(userId)
            assets.refreshSummary()
            assertTrue(assets.state.value.expanded)
            repeat(50) {
                if (assets.state.value.data != null && !assets.state.value.isChartLoading) return@repeat
                delay(10)
            }
            assertNotNull(assets.state.value.data)

            // Collapsing on Assets syncs back to Home on bindPrivacy.
            assets.toggleExpanded()
            assertFalse(persistedExpanded)
            home.bindPrivacy(userId)
            assertFalse(home.state.value.expanded)
        } finally {
            scopeHome.cancel()
            scopeAssets.cancel()
        }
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

    private val TickersRequest.bucket: Long get() = Instant.parse(offset).toEpochMilli()

    private fun TickersRequest.reply(price: String = "100") = MixinResponse<List<Ticker>>().apply {
        data = assetIds.map { Ticker(price, "0") }
    }

    private class PriceCache {
        val prices = mutableMapOf<Triple<String, Int, Long>, AssetPriceHistory>()
        val states = mutableMapOf<String, AssetPriceSyncState>()
        val bucketQueries = mutableListOf<Pair<Int, List<Long>>>()

        fun rows(granularity: Int) = prices.values.filter { it.granularity == granularity }.sortedBy { it.bucketAt }

        fun assetRows(assetId: String) = prices.values.filter { it.assetId == assetId }

        fun put(price: AssetPriceHistory) {
            prices[Triple(price.assetId, price.granularity, price.bucketAt)] = price
        }
    }

    private fun priceRepository(
        cache: PriceCache,
        metas: List<PrivacyAssetMeta> = listOf(btcMeta),
        retryDelay: suspend (Long) -> Unit = { error("Unexpected delay $it") },
        tickers: suspend (TickersRequest) -> MixinResponse<List<Ticker>>,
    ) = createRepository(
        cache = cache,
        privacyMetas = metas,
        privacyDeltas = listOf(PrivacyBalanceHourlyDelta("k-btc", base - hour, "2")),
        privacySyncState = completedState,
        tickers = tickers,
        retryDelay = retryDelay,
        clock = { base + MINUTE },
    )

    private fun createRepository(
        cache: PriceCache = PriceCache(),
        privacyMetas: List<PrivacyAssetMeta> = emptyList(),
        privacyAssets: List<AssetBalance> = emptyList(),
        privacyDeltas: List<PrivacyBalanceHourlyDelta> = emptyList(),
        privacySyncState: PrivacyBalanceSyncState? = null,
        needsHistoryVersionReset: Boolean = false,
        unspentOutputs: List<OutputAmount>? = null,
        latestOutputSequence: Long? = if (unspentOutputs != null) 1L else null,
        priceDao: AssetPriceHistoryDao? = null,
        tickers: suspend (TickersRequest) -> MixinResponse<List<Ticker>> = { error("Unexpected request $it") },
        retryDelay: suspend (Long) -> Unit = { error("Unexpected delay $it") },
        clock: () -> Long,
        zoneId: ZoneId = ZoneId.of("UTC"),
    ) = WalletBalanceHistoryRepository(
        assetPriceHistoryDao = priceDao ?: stub { method, args ->
            @Suppress("UNCHECKED_CAST")
            when (method) {
                "ensurePriceCacheVersion" -> Unit
                "pricesAtBuckets" -> {
                    val ids = args[0] as List<String>
                    val buckets = args[1] as List<Long>
                    assertTrue(buckets.isNotEmpty())
                    assertTrue(ids.size + buckets.size <= 500)
                    cache.bucketQueries.add(ids.size to buckets)
                    cache.prices.values.filter { it.assetId in ids && it.bucketAt in buckets }
                }
                "hasPrices" -> cache.prices.values.any { it.assetId == args[0] && it.granularity == args[1] }
                "insertIgnoreListSuspend" -> (args[0] as List<AssetPriceHistory>).map { row ->
                    val old = cache.prices.putIfAbsent(Triple(row.assetId, row.granularity, row.bucketAt), row)
                    if (old == null) 1L else -1L
                }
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
                "needsHistoryVersionReset" -> needsHistoryVersionReset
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
                "findUnspentOutputAmounts", "findUnspentOutputAmountsUpTo" -> unspentOutputs.orEmpty()
                else -> error("Unexpected outputDao call: $method")
            }
        },
        tokenService = stub { method, args ->
            check(method == "tickers")
            val fetch: suspend () -> MixinResponse<List<Ticker>> = { tickers(args[0] as TickersRequest) }
            @Suppress("UNCHECKED_CAST")
            fetch.startCoroutineUninterceptedOrReturn(args.last() as Continuation<MixinResponse<List<Ticker>>>)
        },
        retryDelay = retryDelay,
        clock = clock,
        zoneId = zoneId,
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
