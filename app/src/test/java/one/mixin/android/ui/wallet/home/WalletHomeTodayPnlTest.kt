package one.mixin.android.ui.wallet.home

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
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
    fun cachedPricesSurviveReloadAndExpireOnDateOrZoneChange() = runBlocking {
        val requests = mutableListOf<String>()
        suspend fun fetch(instant: Instant, zone: ZoneId) = cache.fetchMissingPrices(prefs, listOf("a", "a", " "), instant, zone) { id, offset ->
            assertEquals("a", id)
            requests.add(offset)
            requests.size.toString()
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
                oldPrice.await()
            }
        }
        started.await()
        val nextDay = now.plusSeconds(86_400)
        cache.fetchMissingPrices(prefs, listOf("a"), nextDay, utc) { _, _ -> "2" }
        oldPrice.complete("1")
        previous.await()
        val otherPrefs = RuntimeEnvironment.getApplication().getSharedPreferences("other", Context.MODE_PRIVATE)
        cache.getCachedPrices(otherPrefs, todayMidnightDateKey(nextDay, utc))
        assertEquals(mapOf("a" to 2.toBigDecimal()), cache.getCachedPrices(prefs, todayMidnightDateKey(nextDay, utc)))
    }

    @Test
    fun failedAndInvalidPricesCanBeRetried() = runBlocking {
        val ids = listOf("error", "null", "invalid", "zero", "negative", "good")
        val first = cache.fetchMissingPrices(prefs, ids, now, utc) { id, _ ->
            when (id) {
                "error" -> error("offline")
                "null" -> null
                "invalid" -> "?"
                "zero" -> "0"
                "negative" -> "-1"
                else -> "7"
            }
        }
        assertEquals(mapOf("good" to 7.toBigDecimal()), first)
        val retried = mutableSetOf<String>()
        val second = cache.fetchMissingPrices(prefs, ids, now, utc) { id, _ -> retried.add(id); "1" }
        assertEquals(ids.toSet() - "good", retried)
        assertEquals(ids.toSet(), second.keys)
    }

    @Test
    fun overlappingWalletsShareRequestsAndConcurrencyLimit() = runBlocking {
        val calls = mutableListOf<String>()
        var active = 0
        var peak = 0
        val ids = (1..8).map(Int::toString)
        suspend fun fetch(ids: List<String>) = cache.fetchMissingPrices(prefs, ids, now, utc) { id, _ ->
            calls.add(id)
            active++
            peak = maxOf(peak, active)
            yield()
            active--
            "1"
        }
        val first = async { fetch(ids) }
        val second = async { fetch(ids.reversed()) }
        assertEquals(ids.toSet(), first.await().keys)
        assertEquals(ids.toSet(), second.await().keys)
        assertEquals(ids.sorted(), calls.sorted())
        assertEquals(4, peak)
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
            cache.fetchMissingPrices(prefs, listOf("a"), now, utc) { _, _ -> "2" }
        }
        first.cancelAndJoin()
        assertEquals(mapOf("a" to 2.toBigDecimal()), second.await())
    }
}
