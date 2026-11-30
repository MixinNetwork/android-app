package one.mixin.android.ui.wallet.home

import android.content.SharedPreferences
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import one.mixin.android.util.GsonHelper
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class WalletHomeTodayPnl(
    val changeAmountText: String,
    val changePercentText: String,
    val isPositive: Boolean?,
)

internal data class WalletHomeHolding(
    val assetId: String,
    val balance: BigDecimal,
    val currentPriceUsd: BigDecimal,
) {
    companion object {
        fun from(assetId: String, balance: String, priceUsd: String): WalletHomeHolding? {
            val amount = balance.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: return null
            val price = priceUsd.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: return null
            return WalletHomeHolding(assetId, amount, price)
        }
    }
}

internal fun todayMidnightDateKey(now: Instant = Instant.now(), zoneId: ZoneId = ZoneId.systemDefault()): String =
    "${now.atZone(zoneId).toLocalDate()}@${zoneId.id}"

internal fun todayMidnightIsoOffset(now: Instant = Instant.now(), zoneId: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ISO_INSTANT.format(now.atZone(zoneId).toLocalDate().atStartOfDay(zoneId).toInstant())

internal fun parseBatchTickersPriceUsd(data: JsonElement?): Map<String, String> {
    fun price(value: JsonElement?): String? = (value as? JsonPrimitive)?.takeIf { it.isString || it.isNumber }?.asString
    fun assetId(value: JsonElement?): String? = (value as? JsonPrimitive)?.takeIf { it.isString }?.asString?.takeIf { it.isNotBlank() }

    return buildMap {
        when (data) {
            is JsonArray -> for (element in data) {
                val ticker = element as? JsonObject ?: continue
                val id = assetId(ticker["asset_id"]) ?: assetId(ticker["asset"]) ?: continue
                put(id, price(ticker["price_usd"]) ?: continue)
            }
            is JsonObject -> for ((id, value) in data.entrySet()) {
                if (id.isBlank()) continue
                val rawPrice = if (value is JsonObject) value["price_usd"] else value
                put(id, price(rawPrice) ?: continue)
            }
            else -> Unit
        }
    }
}

private data class MidnightPriceCachePayload(
    @SerializedName("dateKey") val dateKey: String,
    @SerializedName("pricesUsd") val pricesUsd: Map<String, String>,
)

internal object WalletHomeMidnightPriceCache {
    private const val PREF_KEY = "pref_wallet_home_midnight_prices"
    private const val BATCH_SIZE = 100
    private val RETRY_COOLDOWN: Duration = Duration.ofSeconds(60)

    private class Day(val prefs: SharedPreferences, val key: String) {
        val prices = ConcurrentHashMap<String, BigDecimal>()
        val failedAt = ConcurrentHashMap<String, Instant>()
        val fetchMutex = Mutex()

        fun persist() {
            val payload = MidnightPriceCachePayload(key, prices.mapValues { it.value.toPlainString() })
            prefs.edit().putString(PREF_KEY, GsonHelper.customGson.toJson(payload)).apply()
        }
    }

    private var activeDay: Day? = null

    @Synchronized
    private fun day(prefs: SharedPreferences, dateKey: String): Day {
        activeDay?.takeIf { it.key == dateKey && it.prefs === prefs }?.let { return it }
        val day = Day(prefs, dateKey)
        val stored = runCatching {
            GsonHelper.customGson.fromJson(prefs.getString(PREF_KEY, null), MidnightPriceCachePayload::class.java)
        }.getOrNull()
        if (stored?.dateKey == dateKey) {
            stored.pricesUsd.orEmpty().forEach { (id, value) ->
                value.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }?.let { day.prices[id] = it }
            }
        } else {
            day.persist()
        }
        activeDay = day
        return day
    }

    fun getCachedPrices(prefs: SharedPreferences, dateKey: String): Map<String, BigDecimal> =
        day(prefs, dateKey).prices.toMap()

    suspend fun fetchMissingPrices(
        prefs: SharedPreferences,
        assetIds: Collection<String>,
        now: Instant = Instant.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        fetchTickersPriceUsd: suspend (assetIds: List<String>, offset: String) -> Map<String, String>,
    ): Map<String, BigDecimal> {
        val day = day(prefs, todayMidnightDateKey(now, zoneId))
        return day.fetchMutex.withLock {
            val missing = assetIds.distinct().filter { id ->
                if (id.isBlank() || id in day.prices.keys) return@filter false
                val lastFailed = day.failedAt[id] ?: return@filter true
                !Duration.between(lastFailed, now).abs().let { it < RETRY_COOLDOWN }
            }
            if (missing.isEmpty()) return@withLock day.prices.toMap()
            val offset = todayMidnightIsoOffset(now, zoneId)
            val cachedCount = day.prices.size
            try {
                for (chunk in missing.chunked(BATCH_SIZE)) {
                    val prices = try {
                        fetchTickersPriceUsd(chunk, offset)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        chunk.forEach { day.failedAt[it] = now }
                        continue
                    }
                    for (id in chunk) {
                        val price = prices[id]?.toBigDecimalOrNull()
                        if (price != null && price.signum() > 0) {
                            day.prices[id] = price
                            day.failedAt.remove(id)
                        } else {
                            day.failedAt[id] = now
                        }
                    }
                }
            } finally {
                synchronized(this) {
                    if (day === activeDay && day.prices.size > cachedCount) day.persist()
                }
            }
            day.prices.toMap()
        }
    }
}

internal fun walletHomeTodayPrices(
    prefs: SharedPreferences,
    now: Instant,
    zoneId: ZoneId,
    loadHoldings: suspend () -> List<WalletHomeHolding>,
    fetchTickersPriceUsd: suspend (List<String>, String) -> Map<String, String>,
) = flow {
    val holdings = loadHoldings()
    val cached = WalletHomeMidnightPriceCache.getCachedPrices(prefs, todayMidnightDateKey(now, zoneId))
    emit(holdings to cached)
    val missing = holdings.map { it.assetId }.filterNot(cached::containsKey)
    if (missing.isNotEmpty()) {
        val prices = WalletHomeMidnightPriceCache.fetchMissingPrices(prefs, missing, now, zoneId, fetchTickersPriceUsd)
        if (prices != cached) emit(holdings to prices)
    }
}.flowOn(Dispatchers.IO)

internal fun calculateWalletHomeTodayPnl(
    holdings: List<WalletHomeHolding>,
    midnightPricesUsd: Map<String, BigDecimal>,
    fiatRate: BigDecimal,
    fiatSymbol: String,
    stableUsd: BigDecimal = BigDecimal.ZERO,
): WalletHomeTodayPnl? {
    var currentUsd = BigDecimal.ZERO
    var midnightUsd = BigDecimal.ZERO
    for (holding in holdings) {
        val midnightPrice = midnightPricesUsd[holding.assetId] ?: continue
        if (holding.balance.signum() <= 0 || holding.currentPriceUsd.signum() <= 0 || midnightPrice.signum() <= 0) continue
        currentUsd += holding.balance * holding.currentPriceUsd
        midnightUsd += holding.balance * midnightPrice
    }
    if (midnightUsd.signum() == 0) return null
    val delta = currentUsd - midnightUsd
    val base = midnightUsd + stableUsd.coerceAtLeast(BigDecimal.ZERO)
    val amount = (delta * (fiatRate.takeIf { it.signum() > 0 } ?: BigDecimal.ONE)).setScale(2, RoundingMode.HALF_UP)
    val percent = delta.movePointRight(2).divide(base, 4, RoundingMode.HALF_UP)
    val symbols = DecimalFormatSymbols(Locale.US)
    val amountText = DecimalFormat("#,##0.00", symbols).format(amount.abs())
    val percentText = DecimalFormat("0.0#", symbols).apply { roundingMode = RoundingMode.HALF_UP }.format(percent.abs())
    val sign = amount.signum()
    val prefix = when (sign) {
        1 -> "+"
        -1 -> "-"
        else -> ""
    }
    return WalletHomeTodayPnl("$prefix$fiatSymbol$amountText", "($percentText%)", (sign > 0).takeIf { sign != 0 })
}
