package one.mixin.android.ui.wallet.home

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [33])
class WalletHomeTodayPnlTest {
    private val now = Instant.parse("2026-11-29T17:00:00Z")
    private val utc = ZoneId.of("UTC")
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val cache = WalletHomeMidnightPriceCache
    private val prefs: SharedPreferences get() = RuntimeEnvironment.getApplication().getSharedPreferences("prices", Context.MODE_PRIVATE)

    @Test
    fun midnightUsesTheLocalCalendarDayAndItsOffset() {
        assertEquals("2026-11-30@Asia/Shanghai", todayMidnightDateKey(now, shanghai))
        assertEquals("2026-11-29T16:00:00Z", todayMidnightIsoOffset(now, shanghai))
        assertEquals("2026-11-29@UTC", todayMidnightDateKey(now, utc))
        assertEquals("2026-11-29T00:00:00Z", todayMidnightIsoOffset(now, utc))
        assertEquals("2026-03-08T05:00:00Z", todayMidnightIsoOffset(Instant.parse("2026-03-08T12:00:00Z"), ZoneId.of("America/New_York")))
    }

    private fun pnl(current: String, midnight: String = "100", rate: String = "1", symbol: String = "$", stable: String = "0") =
        calculateWalletHomeTodayPnl(
            listOf(WalletHomeHolding("a", BigDecimal.ONE, current.toBigDecimal())),
            mapOf("a" to midnight.toBigDecimal()), rate.toBigDecimal(), symbol, stable.toBigDecimal(),
        )

    @Test
    fun gainsLossesFlatAndFiatUseRoundedAmounts() {
        assertEquals(WalletHomeTodayPnl("+$1.30", "(1.3%)", true), pnl("101.30"))
        assertEquals(WalletHomeTodayPnl("-$12.50", "(12.5%)", false), pnl("87.5"))
        assertEquals(WalletHomeTodayPnl("$0.00", "(0.0%)", null), pnl("100"))
        assertEquals(WalletHomeTodayPnl("$0.00", "(0.0%)", null), pnl("99.999"))
        assertEquals(WalletHomeTodayPnl("+¥9.00", "(1.25%)", true), pnl("101.25", rate = "7.2", symbol = "¥"))
        assertEquals(WalletHomeTodayPnl("+$0.01", "(0.01%)", true), pnl("100.005", rate = "0"))
    }

    @Test
    fun stableBalanceOnlyAffectsPercentage() {
        assertEquals(WalletHomeTodayPnl("+$10.00", "(2.5%)", true), pnl("110", stable = "300"))
        assertEquals(WalletHomeTodayPnl("+$10.00", "(10.0%)", true), pnl("110", stable = "-1"))
    }

    @Test
    fun sumsOnlyHoldingsWithPositiveBalanceAndBothPrices() {
        val holdings = listOf(
            WalletHomeHolding("a", 2.toBigDecimal(), 110.toBigDecimal()),
            WalletHomeHolding("b", 3.toBigDecimal(), 55.toBigDecimal()),
            WalletHomeHolding("missing", BigDecimal.TEN, BigDecimal.TEN),
            WalletHomeHolding("zero-midnight", BigDecimal.TEN, BigDecimal.TEN),
            WalletHomeHolding("a", BigDecimal.TEN, BigDecimal.ZERO),
            WalletHomeHolding("a", BigDecimal.ONE.negate(), BigDecimal.TEN),
        )
        val prices = mapOf("a" to 100.toBigDecimal(), "b" to 50.toBigDecimal(), "zero-midnight" to BigDecimal.ZERO)
        assertEquals(WalletHomeTodayPnl("+$35.00", "(10.0%)", true), calculateWalletHomeTodayPnl(holdings, prices, BigDecimal.ONE, "$"))
        assertNull(calculateWalletHomeTodayPnl(holdings, emptyMap(), BigDecimal.ONE, "$", BigDecimal.TEN))
    }

    @Test
    fun parsesTickerArrayWithAssetIdOrAsset() {
        val data = JsonParser.parseString(
            """[{"asset_id":"a","asset":"unused","price_usd":"1.00"},{"asset":"b","price_usd":2},{"asset_id":" ","asset":"c","price_usd":"3"}]""",
        )
        assertEquals(mapOf("a" to "1.00", "b" to "2", "c" to "3"), parseBatchTickersPriceUsd(data))
    }

    @Test
    fun parsesTickerMapWithNestedOrPrimitivePrices() {
        val data = JsonParser.parseString("""{"a":{"price_usd":"1.00"},"b":2.5,"c":"3"}""")
        assertEquals(mapOf("a" to "1.00", "b" to "2.5", "c" to "3"), parseBatchTickersPriceUsd(data))
    }

    @Test
    fun ignoresMissingAndMalformedTickers() {
        assertEquals(emptyMap<String, String>(), parseBatchTickersPriceUsd(null))
        for (json in listOf(
            "null", "false",
            """[null,1,{},[],{"asset_id":2,"price_usd":"1"},{"asset":"a","price_usd":[]},{"asset_id":" ","price_usd":1}]""",
            """{"a":null,"b":[],"c":true,"d":{},"e":{"price_usd":{}}," ":"1"}""",
        )) {
            assertEquals(emptyMap<String, String>(), parseBatchTickersPriceUsd(JsonParser.parseString(json)))
        }
    }

    @Test
    fun cachedPricesSurviveReloadAndExpireOnDateOrZoneChange() = runBlocking {
        val requests = mutableListOf<String>()
        suspend fun fetch(instant: Instant, zone: ZoneId) = cache.fetchMissingPrices(prefs, listOf("a", "a", " "), instant, zone) { ids, offset ->
            assertEquals(listOf("a"), ids)
            requests.add(offset)
            mapOf("a" to requests.size.toString())
        }
        assertEquals(mapOf("a" to BigDecimal.ONE), fetch(now, utc))
        val otherPrefs = RuntimeEnvironment.getApplication().getSharedPreferences("other", Context.MODE_PRIVATE)
        cache.getCachedPrices(otherPrefs, todayMidnightDateKey(now, utc))
        assertEquals(mapOf("a" to BigDecimal.ONE), fetch(now, utc))
        val nextDay = now.plusSeconds(86_400)
        assertEquals(mapOf("a" to 2.toBigDecimal()), fetch(nextDay, utc))
        assertEquals(mapOf("a" to 3.toBigDecimal()), fetch(nextDay, shanghai))
        assertEquals(listOf("2026-11-29T00:00:00Z", "2026-11-30T00:00:00Z", "2026-11-30T16:00:00Z"), requests)
    }

    @Test
    fun previousDaysLateResponseDoesNotOverwriteTodaysPrice() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val oldPrice = CompletableDeferred<String>()
        val previous = async {
            cache.fetchMissingPrices(prefs, listOf("a"), now, utc) { _, _ ->
                started.complete(Unit)
                mapOf("a" to oldPrice.await())
            }
        }
        started.await()
        val nextDay = now.plusSeconds(86_400)
        cache.fetchMissingPrices(prefs, listOf("a"), nextDay, utc) { _, _ -> mapOf("a" to "2") }
        oldPrice.complete("1")
        previous.await()
        val otherPrefs = RuntimeEnvironment.getApplication().getSharedPreferences("other", Context.MODE_PRIVATE)
        cache.getCachedPrices(otherPrefs, todayMidnightDateKey(nextDay, utc))
        assertEquals(mapOf("a" to 2.toBigDecimal()), cache.getCachedPrices(prefs, todayMidnightDateKey(nextDay, utc)))
    }

    @Test
    fun failedAndInvalidPricesRespectCooldownAndCanBeRetried() = runBlocking {
        val failedBatch = (1..100).map(Int::toString)
        val ids = failedBatch + listOf("missing", "invalid", "zero", "negative", "good")
        val first = cache.fetchMissingPrices(prefs, ids, now, utc) { batch, _ ->
            if (batch == failedBatch) error("offline")
            mapOf("invalid" to "?", "zero" to "0", "negative" to "-1", "good" to "7", "unrequested" to "9")
        }
        assertEquals(mapOf("good" to 7.toBigDecimal()), first)
        val skippedDuringCooldown = mutableListOf<String>()
        cache.fetchMissingPrices(prefs, ids, now.plusSeconds(30), utc) { batch, _ ->
            skippedDuringCooldown.addAll(batch)
            batch.associateWith { "1" }
        }
        assertEquals(emptyList<String>(), skippedDuringCooldown)
        val retried = mutableListOf<String>()
        val second = cache.fetchMissingPrices(prefs, ids, now.plusSeconds(61), utc) { batch, _ ->
            retried.addAll(batch)
            batch.associateWith { "1" }
        }
        assertEquals(ids - "good", retried)
        assertEquals(ids.toSet(), second.keys)
    }

    @Test
    fun newlyAddedAssetsFetchOnlyIncrementalIds() = runBlocking {
        val requested = mutableListOf<List<String>>()
        val first = cache.fetchMissingPrices(prefs, listOf("btc", "eth"), now, utc) { batch, _ ->
            requested.add(batch)
            mapOf("btc" to "60000", "eth" to "3000")
        }
        assertEquals(setOf("btc", "eth"), first.keys)
        val second = cache.fetchMissingPrices(prefs, listOf("btc", "eth", "sol"), now.plusSeconds(5), utc) { batch, _ ->
            requested.add(batch)
            mapOf("sol" to "150")
        }
        assertEquals(listOf(listOf("btc", "eth"), listOf("sol")), requested)
        assertEquals(setOf("btc", "eth", "sol"), second.keys)
    }

    @Test
    fun batchesAtMostOneHundredMissingAssetsPerRequest() = runBlocking {
        val ids = (1..205).map(Int::toString)
        val batches = mutableListOf<List<String>>()
        val prices = cache.fetchMissingPrices(prefs, ids, now, utc) { batch, offset ->
            assertEquals(todayMidnightIsoOffset(now, utc), offset)
            batches.add(batch)
            batch.associateWith { "1" }
        }
        assertEquals(listOf(100, 100, 5), batches.map { it.size })
        assertEquals(ids, batches.flatten())
        assertEquals(ids.toSet(), prices.keys)
    }

    @Test
    fun overlappingWalletsFetchOnlyMissingAssets() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val release = CompletableDeferred<Unit>()
        suspend fun fetch(ids: List<String>) = cache.fetchMissingPrices(prefs, ids, now, utc) { batch, _ ->
            calls.add(batch)
            release.await()
            batch.associateWith { "1" }
        }
        val first = async(start = CoroutineStart.UNDISPATCHED) { fetch(listOf("a", "b")) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { fetch(listOf("b", "c")) }
        release.complete(Unit)
        assertEquals(setOf("a", "b"), first.await().keys)
        assertEquals(setOf("a", "b", "c"), second.await().keys)
        assertEquals(listOf(listOf("a", "b"), listOf("c")), calls)
    }

    @Test
    fun cancellingOneWalletDoesNotCancelAnother() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val first = async {
            cache.fetchMissingPrices(prefs, listOf("a"), now, utc) { _, _ ->
                started.complete(Unit)
                awaitCancellation()
            }
        }
        started.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            cache.fetchMissingPrices(prefs, listOf("a"), now, utc) { _, _ -> mapOf("a" to "2") }
        }
        first.cancelAndJoin()
        assertEquals(mapOf("a" to 2.toBigDecimal()), second.await())
    }
}
