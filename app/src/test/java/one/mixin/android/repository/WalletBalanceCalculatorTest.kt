package one.mixin.android.repository

import kotlinx.coroutines.runBlocking
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.response.CashAccount
import one.mixin.android.api.response.EarnAccountSummary
import one.mixin.android.api.response.EarnProduct
import one.mixin.android.api.response.perps.PerpsPositionItem
import one.mixin.android.db.web3.vo.AssetBalance
import one.mixin.android.db.web3.vo.WalletBalanceHistory
import one.mixin.android.vo.market.HistoryPrice
import one.mixin.android.vo.market.Price
import java.io.IOException
import java.lang.reflect.Proxy
import java.math.BigDecimal
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WalletBalanceCalculatorTest {

    @BeforeTest
    fun setUp() {
        WalletBalanceHistoryRepository.clearCaches()
    }

    private fun assertAmount(expected: String, actual: BigDecimal?) {
        assertTrue(
            actual != null && expected.toBigDecimal().compareTo(actual) == 0,
            "Expected $expected, got $actual",
        )
    }

    @Test
    fun todayChangeFormulaHandlesRatioPercentZeroChangeAndBoundaries() {
        // Asset A: value = 2 * 60 = 120, r = +0.20 => opening = 100, change = +20
        // Asset B (Cash / fixed): value = 100 * 1 = 100, r = 0 => opening = 100, change = 0
        // Asset C (invalid 1+r <= 0): value = 50, r = -1.0 => change = 0, still counts in total/opening
        // Total = 270, Change = 20, Opening = 250, Percentage = (20 / 250) * 100 = 8.00%
        val holdings = listOf(
            WalletAssetHolding("a", "2".toBigDecimal(), "60".toBigDecimal(), "0.20".toBigDecimal()),
            WalletAssetHolding("cash", "100".toBigDecimal(), BigDecimal.ONE, BigDecimal.ZERO, fetchPriceHistory = false),
            WalletAssetHolding("bad-r", "1".toBigDecimal(), "50".toBigDecimal(), "-1.0".toBigDecimal()),
            WalletAssetHolding("zero-bal", BigDecimal.ZERO, "100".toBigDecimal(), "0.5".toBigDecimal()),
        )
        val (change, total) = WalletBalanceCalculator.todayChange(holdings)
        assertAmount("20", change)
        assertAmount("270", total)

        val result = WalletBalanceCalculator.todayChangeWithPercentage(change, total)
        assertNotNull(result)
        assertAmount("20", result.first)
        assertAmount("8.00", result.second)

        // Total <= 0 -> null
        assertNull(WalletBalanceCalculator.todayChangeWithPercentage(BigDecimal.ZERO, BigDecimal.ZERO))
        // Opening <= 0 (change >= total) -> null
        assertNull(WalletBalanceCalculator.todayChangeWithPercentage("100".toBigDecimal(), "100".toBigDecimal()))
        assertNull(WalletBalanceCalculator.todayChangeWithPercentage("120".toBigDecimal(), "100".toBigDecimal()))
    }

    @Test
    fun aggregateHistoriesUsesExactTimestampIntersectionAcrossWallets() {
        // Wallet 1 has hours 100, 200, 300, 400
        // Wallet 2 misses middle hour 200 and starts at 100: 100, 300, 400, 500
        // Wallet 3 has 100, 200, 300
        // Exact intersection is {100, 300} - no drop-off at hour 200 or 400
        val histories = listOf(
            WalletBalanceHistory("w1", 100L, "10"),
            WalletBalanceHistory("w1", 200L, "20"),
            WalletBalanceHistory("w1", 300L, "30"),
            WalletBalanceHistory("w1", 400L, "40"),
            WalletBalanceHistory("w2", 100L, "100"),
            WalletBalanceHistory("w2", 300L, "300"),
            WalletBalanceHistory("w2", 400L, "400"),
            WalletBalanceHistory("w2", 500L, "500"),
            WalletBalanceHistory("w3", 100L, "1"),
            WalletBalanceHistory("w3", 200L, "2"),
            WalletBalanceHistory("w3", 300L, "3"),
        )
        val aggregated = WalletBalanceCalculator.aggregateHistories(histories)
        assertEquals(listOf(100L, 300L), aggregated.map { it.timestamp })
        assertAmount("111", aggregated[0].valueUsd)
        assertAmount("333", aggregated[1].valueUsd)

        // Disjoint timestamps produce empty list
        val disjoint = listOf(
            WalletBalanceHistory("w1", 100L, "10"),
            WalletBalanceHistory("w2", 200L, "20"),
        )
        assertTrue(WalletBalanceCalculator.aggregateHistories(disjoint).isEmpty())
    }

    @Test
    fun computeSeriesFallsBackToCurrentPriceWhenHistoryMissingOrEarlierThanFirstQuote() {
        val times = listOf(1000L, 2000L, 3000L, 4000L)
        val holdings = listOf(
            WalletAssetHolding("btc", "2".toBigDecimal(), "50".toBigDecimal(), BigDecimal.ZERO),
            WalletAssetHolding("cash", "10".toBigDecimal(), BigDecimal.ONE, BigDecimal.ZERO, fetchPriceHistory = false),
        )
        // Historical prices only start at t=2000; t=1000 has no historical price and must fall back to current price (50).
        // t=4000 == endTime always uses current price (50).
        val prices = mapOf("btc" to listOf(Price("30", 2000L), Price("40", 3000L)))
        val points = WalletBalanceCalculator.computeSeries(holdings, prices, times, 4000L)

        assertEquals(times, points.map { it.timestamp })
        assertAmount("110", points[0].valueUsd) // 2*50 + 10
        assertAmount("70", points[1].valueUsd)  // 2*30 + 10
        assertAmount("90", points[2].valueUsd)  // 2*40 + 10
        assertAmount("110", points[3].valueUsd) // 2*50 + 10

        assertFailsWith<IllegalArgumentException> {
            WalletBalanceCalculator.computeSeries(holdings, emptyMap(), listOf(40L, 40L), 40L)
        }
    }

    @Test
    fun firstInitWrites30DaysHourlyValuesWithPriceFallbackAndSkipsFixedPriceFetches() = runBlocking {
        val hour = WalletBalanceHistoryRepository.HOUR_MILLIS
        val fixedNow = 1000L * hour + 25 * 60 * 1000L // 25 minutes past hour 1000
        val expectedLastHour = 1000L * hour
        val expectedStartHour = expectedLastHour - WalletBalanceHistoryRepository.HISTORY_HOURS * hour
        val midHour = expectedLastHour - 10 * hour

        val privacyId = "privacy-init"
        val emptyWalletId = "empty-wallet"
        val requestedPriceIds = mutableListOf<String>()
        val stored = mutableMapOf<Pair<String, Long>, WalletBalanceHistory>()

        val repository = createRepository(
            storedHistories = stored,
            privacyAssets = listOf(AssetBalance("eth", "2", "100", "0.25")),
            web3Assets = mapOf(emptyWalletId to emptyList()),
            cashRemote = { CashAccount(balance = "50", minAmount = "1") },
            earnRemote = {
                listOf(
                    EarnProduct(
                        productionId = "prod-1",
                        assetId = "eth",
                        chainId = "eth-chain",
                        iconUrl = "",
                        account = EarnAccountSummary(
                            totalPrincipal = "1",
                            totalEarnings = "0.5",
                            redeemableEarnings = "0.5",
                        ),
                    ),
                )
            },
            positions = mapOf(
                privacyId to listOf(
                    perpsPosition(id = "pos-unquoted", settleAssetId = "unquoted-token", margin = "25"),
                    perpsPosition(id = "pos-blank", settleAssetId = "", margin = "5"),
                ),
            ),
            pricesFor = { assetId ->
                requestedPriceIds.add(assetId)
                // Only provide price from midHour onwards so earlier hours fall back to current price (100)
                listOf(Price("80", midHour))
            },
            clock = { fixedNow },
        )

        repository.syncHistories(listOf(privacyId, emptyWalletId), privacyId)

        // Empty wallet must not be written as permanent zeros
        assertTrue(stored.keys.none { it.first == emptyWalletId })

        // Cash and unquoted perps fallback must NOT request price history
        assertEquals(listOf("eth"), requestedPriceIds)

        val privacyEntries = stored.values.filter { it.walletId == privacyId }.sortedBy { it.hourAt }
        assertEquals(WalletBalanceHistoryRepository.HISTORY_HOURS + 1, privacyEntries.size)
        assertEquals(expectedStartHour, privacyEntries.first().hourAt)
        assertEquals(expectedLastHour, privacyEntries.last().hourAt)

        // Merged ETH amount = 2 (spot) + 1 (earn principal) + 0.5 (earn redeemable) = 3.5
        // Fixed USD holdings = 50 (cash) + 25 (unquoted perps) + 5 (blank perps) = 80
        // Before midHour (missing historical price -> fallback 100): 3.5 * 100 + 80 = 430
        assertAmount("430", privacyEntries.first().valueUsd.toBigDecimal())
        // At midHour (historical price 80): 3.5 * 80 + 80 = 360
        val midEntry = stored[privacyId to midHour]
        assertNotNull(midEntry)
        assertAmount("360", midEntry.valueUsd.toBigDecimal())
        // At lastHour (current price 100): 3.5 * 100 + 80 = 430
        assertAmount("430", privacyEntries.last().valueUsd.toBigDecimal())
    }

    @Test
    fun subsequentSyncAppendsOnlyMissingLastHourAndSkipsWhenAlreadyPresent() = runBlocking {
        val hour = WalletBalanceHistoryRepository.HOUR_MILLIS
        var now = 2000L * hour + 10 * 60 * 1000L
        val walletId = "classic-wallet"
        val stored = mutableMapOf(
            (walletId to 1999L * hour) to WalletBalanceHistory(walletId, 1999L * hour, "100"),
            (walletId to 2000L * hour) to WalletBalanceHistory(walletId, 2000L * hour, "120"),
        )
        var currentPrice = "150"
        var priceHistoryCalls = 0

        val repository = createRepository(
            storedHistories = stored,
            web3AssetsProvider = { id ->
                if (id == walletId) listOf(AssetBalance("sol", "1", currentPrice, "10")) else emptyList()
            },
            pricesFor = {
                priceHistoryCalls++
                emptyList()
            },
            clock = { now },
        )

        // Same hour (2000): already exists -> skip, preserve 120, no priceHistory fetch
        repository.syncHistories(listOf(walletId), privacyWalletId = "privacy")
        assertEquals(2, stored.size)
        assertAmount("120", stored[walletId to 2000L * hour]?.valueUsd?.toBigDecimal())
        assertEquals(0, priceHistoryCalls)

        // Advance to next hour (2001): missing -> append current USD value (150), no priceHistory fetch
        now = 2001L * hour + 5 * 60 * 1000L
        repository.syncHistories(listOf(walletId), privacyWalletId = "privacy")
        assertEquals(3, stored.size)
        assertAmount("150", stored[walletId to 2001L * hour]?.valueUsd?.toBigDecimal())
        assertEquals(0, priceHistoryCalls)

        // Call again in hour 2001 with changed price -> idempotent skip, keeps 150
        currentPrice = "180"
        repository.syncHistories(listOf(walletId), privacyWalletId = "privacy")
        assertEquals(3, stored.size)
        assertAmount("150", stored[walletId to 2001L * hour]?.valueUsd?.toBigDecimal())
        assertEquals(0, priceHistoryCalls)
    }

    @Test
    fun mergesSpotEarnCashAndPerpsByAssetAndNormalizesUnits() = runBlocking {
        val privacyId = "privacy-merged"
        val web3Id = "web3-merged"
        val btcId = "asset-btc"
        val ethId = "asset-eth"
        val usdcId = "asset-usdc"

        val repository = createRepository(
            privacyAssets = listOf(
                // Privacy change_usd is a ratio: 0.25 = +25%
                AssetBalance(btcId, "1", "100", "0.25"),
            ),
            tokenQuotesById = mapOf(
                // Hidden/non-spot Earn underlying asset priced via tokens table (ratio 0.10 = +10%)
                ethId to AssetBalance(ethId, "0", "50", "0.10"),
            ),
            web3Assets = mapOf(
                // Web3 change_usd is a percentage: 25 = +25%
                web3Id to listOf(AssetBalance(usdcId, "2", "10", "25")),
            ),
            cashRemote = { CashAccount(balance = "40", minAmount = "1") },
            earnRemote = {
                listOf(
                    EarnProduct(
                        productionId = "p1",
                        assetId = btcId,
                        chainId = "btc",
                        iconUrl = "",
                        account = EarnAccountSummary(totalPrincipal = "0.5", totalEarnings = "0.5", redeemableEarnings = "0.5"),
                    ),
                    EarnProduct(
                        productionId = "p2",
                        assetId = ethId,
                        chainId = "eth",
                        iconUrl = "",
                        account = EarnAccountSummary(totalPrincipal = "2", totalEarnings = "1", redeemableEarnings = "0.2"),
                    ),
                )
            },
            positions = mapOf(
                privacyId to listOf(
                    perpsPosition(id = "pos-btc", settleAssetId = btcId, margin = "1"),
                    perpsPosition(id = "pos-unquoted", settleAssetId = "unknown-settle", margin = "30"),
                ),
                web3Id to listOf(
                    perpsPosition(id = "pos-web3-usdc", settleAssetId = usdcId, margin = "3"),
                ),
            ),
        )

        // Privacy merged holdings:
        // - BTC: 1 (spot) + 1 (earn 0.5+0.5) + 1 (perps) = 3 @ 100 = 300, r = 0.25 => change = 300 - 240 = 60
        // - ETH: 2.2 (earn 2+0.2) @ 50 = 110, r = 0.10 => change = 110 - 100 = 10
        // - Cash: 40 @ 1 = 40, r = 0 => change = 0
        // - Unquoted perps: 30 @ 1 = 30, r = 0 => change = 0
        // Privacy total = 480, change = 70
        //
        // Web3 merged holdings:
        // - USDC: 2 (spot) + 3 (perps) = 5 @ 10 = 50, r = 0.25 (from 25%) => change = 50 - 40 = 10
        // Combined total = 530, change = 80, opening = 450
        val (change, total) = repository.todayChange(listOf(privacyId, web3Id), privacyId)
        assertAmount("80", change)
        assertAmount("530", total)

        val todayWithPct = WalletBalanceCalculator.todayChangeWithPercentage(change, total)
        assertNotNull(todayWithPct)
        assertAmount("80", todayWithPct.first)
        assertAmount("17.78", todayWithPct.second) // 80 / 450 * 100 = 17.777... -> 17.78

        // Earn + Cash helper for TotalAssetsCard:
        // Earn = 1*100 (BTC) + 2.2*50 (ETH) = 210; Cash = 40 => 250
        assertAmount("250", repository.privacyEarnAndCashValueUsd(privacyId))

        // Open positions helper:
        // Privacy: 1*100 + 30*1 = 130; Web3: 3*10 = 30 => 160
        assertAmount("160", repository.openPositionValueUsd(listOf(privacyId, web3Id), privacyId))
    }

    @Test
    fun privacyAccountsFallBackToCachedDataWhenRemoteFails() = runBlocking {
        val privacyId = "privacy-offline"
        val repository = createRepository(
            privacyAssets = listOf(AssetBalance("usdt", "10", "1", "0")),
            cashRemote = { throw IOException("offline") },
            cashCached = { CashAccount(balance = "25", minAmount = "1") },
            earnRemote = { throw IOException("offline") },
            earnCached = {
                listOf(
                    EarnProduct(
                        productionId = "p-cached",
                        assetId = "usdt",
                        chainId = "usdt",
                        iconUrl = "",
                        account = EarnAccountSummary(totalPrincipal = "15", totalEarnings = "5", redeemableEarnings = "5"),
                    ),
                )
            },
        )

        val (_, total) = repository.todayChange(listOf(privacyId), privacyId)
        // 10 (spot) + 20 (cached earn) + 25 (cached cash) = 55
        assertAmount("55", total)
    }

    @Test
    fun safeWalletSupportsHistoryInitTodayChangeAndDetailChart() = runBlocking {
        val hour = WalletBalanceHistoryRepository.HOUR_MILLIS
        val fixedNow = 3000L * hour
        val safeWalletId = "safe-wallet-1"
        val stored = mutableMapOf<Pair<String, Long>, WalletBalanceHistory>()

        val repository = createRepository(
            storedHistories = stored,
            web3Assets = mapOf(
                safeWalletId to listOf(AssetBalance("btc-safe", "2", "100", "25")),
            ),
            pricesFor = { listOf(Price("80", 1L)) },
            clock = { fixedNow },
        )

        repository.syncHistories(listOf(safeWalletId), privacyWalletId = "privacy")
        assertEquals(WalletBalanceHistoryRepository.HISTORY_HOURS + 1, stored.size)
        assertAmount("160", stored[safeWalletId to (fixedNow - hour)]?.valueUsd?.toBigDecimal())
        assertAmount("200", stored[safeWalletId to fixedNow]?.valueUsd?.toBigDecimal())

        val detail = repository.loadBalanceDetail(listOf(safeWalletId), privacyWalletId = "privacy", range = BalanceHistoryRange.D1)
        assertAmount("200", detail.currentTotalUsd)
        assertAmount("40", detail.todayChange?.first)
        assertAmount("25.00", detail.todayChange?.second)
        assertEquals(49, detail.points.size)
        assertAmount("160", detail.points.first().valueUsd)
        assertAmount("200", detail.points.last().valueUsd)
    }

    @Test
    fun failedPriceRefreshPreservesLastSuccessfulPriceSeries() = runBlocking {
        var calls = 0
        val repository = createRepository(
            web3Assets = mapOf("wallet" to listOf(AssetBalance("refresh-asset", "1", "10", "0"))),
            pricesFor = {
                if (++calls > 1) throw IOException("offline")
                listOf(Price("5", 1L))
            },
        )
        val wallets = listOf("wallet")
        val first = repository.loadBalanceDetail(wallets, null, BalanceHistoryRange.D1, refreshPrices = true)
        assertFailsWith<IOException> {
            repository.loadBalanceDetail(wallets, null, BalanceHistoryRange.D1, refreshPrices = true)
        }
        val cached = repository.loadBalanceDetail(wallets, null, BalanceHistoryRange.D1)
        assertEquals(2, calls)
        assertAmount("5", first.points.first().valueUsd)
        assertAmount("5", cached.points.first().valueUsd)
        assertAmount("10", cached.points.last().valueUsd)
    }

    private fun perpsPosition(
        id: String,
        settleAssetId: String?,
        margin: String?,
    ) = PerpsPositionItem(
        positionId = id,
        marketId = "market-1",
        side = "long",
        quantity = "1",
        entryPrice = "100",
        leverage = 2,
        settleAssetId = settleAssetId,
        margin = margin,
    )

    private fun createRepository(
        storedHistories: MutableMap<Pair<String, Long>, WalletBalanceHistory> = mutableMapOf(),
        privacyAssets: List<AssetBalance> = emptyList(),
        tokenQuotesById: Map<String, AssetBalance> = emptyMap(),
        web3Assets: Map<String, List<AssetBalance>> = emptyMap(),
        web3AssetsProvider: ((String) -> List<AssetBalance>)? = null,
        web3QuotesByWallet: Map<String, List<AssetBalance>> = emptyMap(),
        positions: Map<String, List<PerpsPositionItem>> = emptyMap(),
        cashRemote: suspend () -> CashAccount? = { null },
        cashCached: suspend () -> CashAccount? = { null },
        earnRemote: suspend () -> List<EarnProduct>? = { emptyList() },
        earnCached: suspend () -> List<EarnProduct> = { emptyList() },
        pricesFor: (String) -> List<Price> = { error("Unexpected price request for $it") },
        clock: () -> Long = System::currentTimeMillis,
    ) = WalletBalanceHistoryRepository(
        walletBalanceHistoryDao = stub { method, args ->
            when (method) {
                "hasHistory" -> {
                    val walletId = args[0] as String
                    storedHistories.keys.any { it.first == walletId }
                }
                "hasHistoryAt" -> {
                    val walletId = args[0] as String
                    val hourAt = args[1] as Long
                    (walletId to hourAt) in storedHistories
                }
                "insertListSuspend" -> {
                    @Suppress("UNCHECKED_CAST")
                    for (entry in args[0] as List<WalletBalanceHistory>) {
                        storedHistories[entry.walletId to entry.hourAt] = entry
                    }
                    Unit
                }
                "insertIgnoreSuspend" -> {
                    val entry = args[0] as WalletBalanceHistory
                    storedHistories.putIfAbsent(entry.walletId to entry.hourAt, entry)
                    Unit
                }
                "histories" -> {
                    @Suppress("UNCHECKED_CAST")
                    val ids = (args[0] as List<String>).toSet()
                    storedHistories.values.filter { it.walletId in ids }.sortedBy { it.hourAt }
                }
                else -> error("Unexpected walletBalanceHistoryDao call: $method")
            }
        },
        tokenDao = stub { method, args ->
            when (method) {
                "findVisibleAssetBalances" -> privacyAssets
                "findAssetBalancesByIds" -> {
                    @Suppress("UNCHECKED_CAST")
                    val ids = (args[0] as List<String>).toSet()
                    val combined = privacyAssets.associateBy { it.assetId } + tokenQuotesById
                    combined.filterKeys { it in ids }.values.toList()
                }
                else -> error("Unexpected tokenDao call: $method")
            }
        },
        web3TokenDao = stub { method, args ->
            when (method) {
                "findVisibleAssetBalances" -> {
                    val walletId = args[0] as String
                    web3AssetsProvider?.invoke(walletId) ?: web3Assets[walletId].orEmpty()
                }
                "findAssetBalancesByIds" -> {
                    val walletId = args[0] as String
                    @Suppress("UNCHECKED_CAST")
                    val ids = (args[1] as List<String>).toSet()
                    val explicit = web3QuotesByWallet[walletId].orEmpty()
                    val visible = web3AssetsProvider?.invoke(walletId) ?: web3Assets[walletId].orEmpty()
                    (visible + explicit).filter { it.assetId in ids }
                }
                else -> error("Unexpected web3TokenDao call: $method")
            }
        },
        perpsPositionDao = stub { method, args ->
            check(method == "getOpenPositions")
            positions[args[0] as String].orEmpty()
        },
        routeService = stub { method, args ->
            check(method == "priceHistory")
            val id = args[0] as String
            try {
                MixinResponse<HistoryPrice>().apply {
                    data = HistoryPrice(id, args[1] as String, pricesFor(id), "")
                }
            } catch (e: IOException) {
                MixinResponse<HistoryPrice>(e)
            }
        },
        loadCashAccountRemote = cashRemote,
        loadCashAccountCached = cashCached,
        loadEarnProductsRemote = earnRemote,
        loadEarnProductsCached = earnCached,
        clock = clock,
    )

    private inline fun <reified T> stub(
        crossinline call: (String, Array<out Any?>) -> Any? = { name, _ -> error("Unexpected call to $name") },
    ): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
        call(method.name, args.orEmpty())
    } as T
}
