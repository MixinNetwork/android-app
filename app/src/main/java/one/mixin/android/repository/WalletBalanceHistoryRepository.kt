package one.mixin.android.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import one.mixin.android.api.response.CashAccount
import one.mixin.android.api.response.EarnProduct
import one.mixin.android.api.service.RouteService
import one.mixin.android.db.TokenDao
import one.mixin.android.db.perps.PerpsPositionDao
import one.mixin.android.db.web3.WalletBalanceHistoryDao
import one.mixin.android.db.web3.Web3TokenDao
import one.mixin.android.db.web3.vo.AssetBalance
import one.mixin.android.db.web3.vo.WalletBalanceHistory
import one.mixin.android.vo.market.Price
import java.io.IOException
import java.math.BigDecimal
import javax.inject.Inject

class WalletBalanceHistoryRepository internal constructor(
    private val walletBalanceHistoryDao: WalletBalanceHistoryDao,
    private val tokenDao: TokenDao,
    private val web3TokenDao: Web3TokenDao,
    private val perpsPositionDao: PerpsPositionDao,
    private val routeService: RouteService,
    private val loadCashAccountRemote: suspend () -> CashAccount?,
    private val loadCashAccountCached: suspend () -> CashAccount?,
    private val loadEarnProductsRemote: suspend () -> List<EarnProduct>?,
    private val loadEarnProductsCached: suspend () -> List<EarnProduct>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject
    constructor(
        walletBalanceHistoryDao: WalletBalanceHistoryDao,
        tokenDao: TokenDao,
        web3TokenDao: Web3TokenDao,
        perpsPositionDao: PerpsPositionDao,
        routeService: RouteService,
        cashRepository: CashRepository,
    ) : this(
        walletBalanceHistoryDao = walletBalanceHistoryDao,
        tokenDao = tokenDao,
        web3TokenDao = web3TokenDao,
        perpsPositionDao = perpsPositionDao,
        routeService = routeService,
        loadCashAccountRemote = {
            val response = cashRepository.account()
            if (!response.isSuccess) throw IOException("cash account: ${response.errorCode}")
            response.data
        },
        loadCashAccountCached = {
            cashRepository.cachedAccount()
        },
        loadEarnProductsRemote = {
            val response = cashRepository.earnAccounts()
            if (!response.isSuccess) throw IOException("earn accounts: ${response.errorCode}")
            response.data.orEmpty()
        },
        loadEarnProductsCached = {
            cashRepository.cachedEarnAccounts()
        },
    )

    companion object {
        const val HOUR_MILLIS = 60 * 60 * 1000L
        const val HISTORY_HOURS = 30 * 24
        private const val PRICE_HISTORY_TYPE = "1M"
        private const val PRICE_FETCH_PARALLELISM = 4
        private const val CASH_ASSET_ID = "__cash_usd__"
        private const val PERPS_FALLBACK_ASSET_ID = "__perps_margin__"

        private const val PRICE_TTL_MILLIS = 5 * 60 * 1000L
        private const val ACCOUNT_FALLBACK_TTL_MILLIS = 30 * 1000L
        private val syncMutex = Mutex()
        private val priceMutex = Mutex()
        private val accountMutex = Mutex()
        private val cachedPrices = mutableMapOf<Pair<String, String>, CachedPrices>()
        private val cachedPrivacyAccounts = mutableMapOf<String, CachedPrivacyAccounts>()

        internal fun clearCaches() {
            cachedPrices.clear()
            cachedPrivacyAccounts.clear()
        }
    }

    private data class CachedPrices(val prices: List<Price>, val expiresAt: Long)

    private data class CachedPrivacyAccounts(
        val cashAccount: CashAccount?,
        val earnProducts: List<EarnProduct>,
        val expiresAt: Long,
    )

    /**
     * Synchronizes hourly USD balance histories per wallet:
     * - First run (no history yet): computes the past 30 days of hourly values from current holdings
     *   and historical prices (skipping empty wallets so unsynced wallets are not persisted as zeros).
     * - Subsequent runs: records current USD value for the latest completed hour if not yet stored.
     */
    suspend fun syncHistories(walletIds: List<String>, privacyWalletId: String?) {
        syncMutex.withLock {
            val now = clock()
            val lastHour = Math.floorDiv(now, HOUR_MILLIS) * HOUR_MILLIS
            val startHour = lastHour - HISTORY_HOURS * HOUR_MILLIS
            val timestamps = List(HISTORY_HOURS + 1) { startHour + it * HOUR_MILLIS }
            val priceCache = mutableMapOf<String, List<Price>>()
            walletIds.distinct().forEach { walletId ->
                val isPrivacy = walletId == privacyWalletId
                if (!walletBalanceHistoryDao.hasHistory(walletId)) {
                    val holdings = loadWalletHoldings(walletId, isPrivacy)
                    val activeHoldings = holdings.filter { it.amount.signum() > 0 }
                    if (activeHoldings.isEmpty()) return@forEach

                    val assetIds = activeHoldings
                        .filter { it.fetchPriceHistory }
                        .map { it.assetId }
                        .filterNot { it in priceCache.keys }
                        .distinct()
                    fetchPriceHistories(assetIds, PRICE_HISTORY_TYPE, priceCache)

                    val points = WalletBalanceCalculator.computeSeries(activeHoldings, priceCache, timestamps, lastHour)
                    if (points.isEmpty()) return@forEach
                    val histories = points.map { WalletBalanceHistory(walletId, it.timestamp, it.valueUsd.toPlainString()) }
                    walletBalanceHistoryDao.insertListSuspend(histories)
                } else {
                    if (walletBalanceHistoryDao.hasHistoryAt(walletId, lastHour)) return@forEach
                    val holdings = loadWalletHoldings(walletId, isPrivacy)
                    val currentValue = WalletBalanceCalculator.totalValueUsd(holdings)
                    walletBalanceHistoryDao.insertIgnoreSuspend(
                        WalletBalanceHistory(walletId, lastHour, currentValue.toPlainString()),
                    )
                }
            }
        }
    }

    suspend fun histories(walletIds: List<String>): List<WalletBalanceHistory> =
        walletBalanceHistoryDao.histories(walletIds)

    /**
     * Returns the USD value of open perpetual position margins for the given wallets,
     * valued using each position's settle asset price (falling back to 1 USD when unquoted).
     */
    suspend fun openPositionValueUsd(walletIds: List<String>, privacyWalletId: String?): BigDecimal {
        var total = BigDecimal.ZERO
        for (walletId in walletIds.distinct()) {
            val positions = perpsPositionDao.getOpenPositions(walletId)
            val marginsByAsset = linkedMapOf<String, BigDecimal>()
            var fallbackMargin = BigDecimal.ZERO
            for (position in positions) {
                val margin = position.margin?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: continue
                val assetId = position.settleAssetId?.takeIf { it.isNotBlank() }
                if (assetId == null) {
                    fallbackMargin += margin
                } else {
                    marginsByAsset[assetId] = (marginsByAsset[assetId] ?: BigDecimal.ZERO) + margin
                }
            }
            if (marginsByAsset.isEmpty() && fallbackMargin.signum() <= 0) continue
            val isPrivacy = walletId == privacyWalletId
            val quotes = resolveAssetQuotes(walletId, isPrivacy, marginsByAsset.keys.toList(), emptyMap())
            for ((assetId, margin) in marginsByAsset) {
                val price = quotes[assetId]?.first?.takeIf { it.signum() > 0 } ?: BigDecimal.ONE
                total += margin * price
            }
            total += fallbackMargin
        }
        return total
    }

    /**
     * Returns the combined USD value of privacy Earn (principal + redeemable earnings) and Cash accounts.
     */
    suspend fun privacyEarnAndCashValueUsd(privacyWalletId: String): BigDecimal {
        val accounts = loadPrivacyAccounts(privacyWalletId, refresh = false)
        var total = accounts.cashAccount?.balance?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: BigDecimal.ZERO
        val earnAmounts = aggregateEarnAmounts(accounts.earnProducts)
        if (earnAmounts.isNotEmpty()) {
            val quotes = resolvePrivacyTokenQuotes(earnAmounts.keys.toList())
            for ((assetId, amount) in earnAmounts) {
                val price = quotes[assetId]?.first?.takeIf { it.signum() > 0 } ?: continue
                total += amount * price
            }
        }
        return total
    }

    /**
     * Returns the 24h value change in USD and the current total in USD, derived from merged holdings.
     * Privacy token change_usd is a ratio while Web3 token change_usd is a percentage.
     */
    suspend fun todayChange(walletIds: List<String>, privacyWalletId: String?): Pair<BigDecimal, BigDecimal> {
        var change = BigDecimal.ZERO
        var total = BigDecimal.ZERO
        for (walletId in walletIds.distinct()) {
            val holdings = loadWalletHoldings(walletId, walletId == privacyWalletId)
            val (walletChange, walletTotal) = WalletBalanceCalculator.todayChange(holdings)
            change += walletChange
            total += walletTotal
        }
        return change to total
    }

    suspend fun loadBalanceDetail(
        walletIds: List<String>,
        privacyWalletId: String?,
        range: BalanceHistoryRange,
        refreshPrices: Boolean = false,
        onHeaderLoaded: suspend (WalletBalanceDetailData) -> Unit = {},
    ): WalletBalanceDetailData {
        val endTime = clock()
        val day = 24 * HOUR_MILLIS
        val (duration, sampleCount) = when (range) {
            BalanceHistoryRange.H1 -> HOUR_MILLIS to 13
            BalanceHistoryRange.D1 -> day to 49
            BalanceHistoryRange.W1 -> 7 * day to 85
            BalanceHistoryRange.M1 -> 30 * day to 91
            BalanceHistoryRange.Y1 -> 365 * day to 122
            BalanceHistoryRange.ALL -> 365 * day to 120
        }
        var startTime = endTime - duration
        val distinctWalletIds = walletIds.distinct()
        val allHoldings = distinctWalletIds.flatMap { walletId ->
            loadWalletHoldings(walletId, walletId == privacyWalletId, refreshAccounts = refreshPrices)
        }
        val (change, total) = WalletBalanceCalculator.todayChange(allHoldings)
        val header = WalletBalanceDetailData(total, WalletBalanceCalculator.todayChangeWithPercentage(change, total))
        onHeaderLoaded(header)
        if (distinctWalletIds.isEmpty()) return header

        val activeHoldings = allHoldings.filter { it.amount.signum() > 0 }
        if (activeHoldings.isEmpty()) return header

        val assetIds = activeHoldings
            .filter { it.fetchPriceHistory }
            .map { it.assetId }
            .distinct()
        val prices = mutableMapOf<String, List<Price>>()
        fetchPriceHistories(assetIds, range.priceHistoryType, prices, refreshPrices)
        if (range == BalanceHistoryRange.ALL) {
            val firstPrice = prices.values.mapNotNull { it.firstOrNull()?.unix }.filter { it > 0L }.minOrNull()
            startTime = (firstPrice ?: startTime).coerceAtMost(endTime - day)
        }
        val samples = List(sampleCount) { startTime + (endTime - startTime) * it / (sampleCount - 1) }
        val points = WalletBalanceCalculator.computeSeries(activeHoldings, prices, samples, endTime)
        return header.copy(points = points)
    }

    private suspend fun visibleHoldings(walletId: String, isPrivacy: Boolean): List<AssetBalance> =
        if (isPrivacy) tokenDao.findVisibleAssetBalances() else web3TokenDao.findVisibleAssetBalances(walletId)

    internal suspend fun loadWalletHoldings(
        walletId: String,
        isPrivacy: Boolean,
        refreshAccounts: Boolean = false,
    ): List<WalletAssetHolding> {
        val spotBalances = visibleHoldings(walletId, isPrivacy)
        val resolvedByAsset = linkedMapOf<String, WalletAssetHolding>()
        for (asset in spotBalances) {
            val balance = asset.balance.toBigDecimalOrNull() ?: BigDecimal.ZERO
            val price = asset.priceUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO
            val changeRatio = parseChangeRatio(asset.changeUsd, isPrivacy)
            val existing = resolvedByAsset[asset.assetId]
            resolvedByAsset[asset.assetId] = if (existing == null) {
                WalletAssetHolding(asset.assetId, balance, price, changeRatio, fetchPriceHistory = true)
            } else {
                existing.copy(
                    amount = existing.amount + balance,
                    priceUsd = existing.priceUsd.takeIf { it.signum() > 0 } ?: price,
                    changeRatio = existing.changeRatio ?: changeRatio,
                )
            }
        }

        if (isPrivacy) {
            val accounts = loadPrivacyAccounts(walletId, refresh = refreshAccounts)
            mergeEarnHoldings(resolvedByAsset, accounts.earnProducts)
            val cashBalance = accounts.cashAccount?.balance?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
            if (cashBalance != null) {
                resolvedByAsset[CASH_ASSET_ID] = WalletAssetHolding(
                    assetId = CASH_ASSET_ID,
                    amount = cashBalance,
                    priceUsd = BigDecimal.ONE,
                    changeRatio = BigDecimal.ZERO,
                    fetchPriceHistory = false,
                )
            }
        }

        mergePerpsHoldings(walletId, isPrivacy, resolvedByAsset)
        return resolvedByAsset.values.toList()
    }

    private suspend fun mergeEarnHoldings(
        resolvedByAsset: MutableMap<String, WalletAssetHolding>,
        earnProducts: List<EarnProduct>,
    ) {
        val earnAmounts = aggregateEarnAmounts(earnProducts)
        if (earnAmounts.isEmpty()) return

        val missingQuoteAssetIds = earnAmounts.keys.filter { assetId ->
            (resolvedByAsset[assetId]?.priceUsd?.signum() ?: 0) <= 0
        }
        val quotes = resolvePrivacyTokenQuotes(missingQuoteAssetIds)
        for ((assetId, earnAmount) in earnAmounts) {
            val existing = resolvedByAsset[assetId]
            val quote = quotes[assetId]
            if (existing != null) {
                val price = existing.priceUsd.takeIf { it.signum() > 0 } ?: quote?.first ?: BigDecimal.ZERO
                val changeRatio = existing.changeRatio ?: quote?.second
                resolvedByAsset[assetId] = existing.copy(
                    amount = existing.amount + earnAmount,
                    priceUsd = price,
                    changeRatio = changeRatio,
                )
            } else if (quote != null) {
                resolvedByAsset[assetId] = WalletAssetHolding(
                    assetId = assetId,
                    amount = earnAmount,
                    priceUsd = quote.first,
                    changeRatio = quote.second,
                    fetchPriceHistory = true,
                )
            }
        }
    }

    private suspend fun mergePerpsHoldings(
        walletId: String,
        isPrivacy: Boolean,
        resolvedByAsset: MutableMap<String, WalletAssetHolding>,
    ) {
        val positions = perpsPositionDao.getOpenPositions(walletId)
        val positionMargins = linkedMapOf<String, BigDecimal>()
        var fallbackMargin = BigDecimal.ZERO
        for (position in positions) {
            val margin = position.margin?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: continue
            val assetId = position.settleAssetId?.takeIf { it.isNotBlank() }
            if (assetId == null) {
                fallbackMargin += margin
            } else {
                positionMargins[assetId] = (positionMargins[assetId] ?: BigDecimal.ZERO) + margin
            }
        }
        if (positionMargins.isEmpty() && fallbackMargin.signum() <= 0) return

        val missingQuoteAssetIds = positionMargins.keys.filter { assetId ->
            (resolvedByAsset[assetId]?.priceUsd?.signum() ?: 0) <= 0
        }
        val fallbackQuotes = resolveAssetQuotes(walletId, isPrivacy, missingQuoteAssetIds, resolvedByAsset)

        for ((assetId, margin) in positionMargins) {
            val existing = resolvedByAsset[assetId]
            val quote = fallbackQuotes[assetId]
            val resolvedPrice = existing?.priceUsd?.takeIf { it.signum() > 0 }
                ?: quote?.first?.takeIf { it.signum() > 0 }
            if (resolvedPrice != null) {
                if (existing != null) {
                    resolvedByAsset[assetId] = existing.copy(
                        amount = existing.amount + margin,
                        priceUsd = resolvedPrice,
                        changeRatio = existing.changeRatio ?: quote?.second,
                    )
                } else {
                    resolvedByAsset[assetId] = WalletAssetHolding(
                        assetId = assetId,
                        amount = margin,
                        priceUsd = resolvedPrice,
                        changeRatio = quote?.second,
                        fetchPriceHistory = true,
                    )
                }
            } else {
                // Unquoted settle assets fall back to 1 USD with 0 change and no price-history request.
                fallbackMargin += margin
            }
        }

        if (fallbackMargin.signum() > 0) {
            val existingFallback = resolvedByAsset[PERPS_FALLBACK_ASSET_ID]
            resolvedByAsset[PERPS_FALLBACK_ASSET_ID] = if (existingFallback == null) {
                WalletAssetHolding(
                    assetId = PERPS_FALLBACK_ASSET_ID,
                    amount = fallbackMargin,
                    priceUsd = BigDecimal.ONE,
                    changeRatio = BigDecimal.ZERO,
                    fetchPriceHistory = false,
                )
            } else {
                existingFallback.copy(amount = existingFallback.amount + fallbackMargin)
            }
        }
    }

    private fun aggregateEarnAmounts(earnProducts: List<EarnProduct>): Map<String, BigDecimal> {
        val amounts = linkedMapOf<String, BigDecimal>()
        for (product in earnProducts) {
            val assetId = product.assetId.takeIf { it.isNotBlank() } ?: continue
            val principal = product.account.totalPrincipal.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: BigDecimal.ZERO
            val redeemable = product.account.redeemableEarnings.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: BigDecimal.ZERO
            val amount = principal + redeemable
            if (amount.signum() <= 0) continue
            amounts[assetId] = (amounts[assetId] ?: BigDecimal.ZERO) + amount
        }
        return amounts
    }

    private suspend fun loadPrivacyAccounts(privacyWalletId: String, refresh: Boolean): CachedPrivacyAccounts {
        return accountMutex.withLock {
            val now = clock()
            if (!refresh) {
                val cached = cachedPrivacyAccounts[privacyWalletId]
                if (cached != null && cached.expiresAt > now) {
                    return@withLock cached
                }
            }
            var remoteSucceeded = true
            val (cashAccount, earnProducts) = coroutineScope {
                val cashDeferred = async {
                    try {
                        loadCashAccountRemote() to true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        val cached = try {
                            loadCashAccountCached()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            null
                        }
                        cached to false
                    }
                }
                val earnDeferred = async {
                    try {
                        (loadEarnProductsRemote() ?: emptyList()) to true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        val cached = try {
                            loadEarnProductsCached()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            emptyList()
                        }
                        cached to false
                    }
                }
                val (cash, cashOk) = cashDeferred.await()
                val (earn, earnOk) = earnDeferred.await()
                remoteSucceeded = cashOk && earnOk
                cash to earn
            }
            val ttl = if (remoteSucceeded) PRICE_TTL_MILLIS else ACCOUNT_FALLBACK_TTL_MILLIS
            val entry = CachedPrivacyAccounts(cashAccount, earnProducts, clock() + ttl)
            cachedPrivacyAccounts[privacyWalletId] = entry
            entry
        }
    }

    private suspend fun resolvePrivacyTokenQuotes(assetIds: List<String>): Map<String, Pair<BigDecimal, BigDecimal?>> {
        if (assetIds.isEmpty()) return emptyMap()
        val quotes = mutableMapOf<String, Pair<BigDecimal, BigDecimal?>>()
        for (asset in tokenDao.findAssetBalancesByIds(assetIds)) {
            val price = asset.priceUsd.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: continue
            quotes[asset.assetId] = price to parseChangeRatio(asset.changeUsd, isPrivacy = true)
        }
        return quotes
    }

    private suspend fun resolveAssetQuotes(
        walletId: String,
        isPrivacy: Boolean,
        assetIds: List<String>,
        existing: Map<String, WalletAssetHolding>,
    ): Map<String, Pair<BigDecimal, BigDecimal?>> {
        if (assetIds.isEmpty()) return emptyMap()
        val quotes = mutableMapOf<String, Pair<BigDecimal, BigDecimal?>>()
        if (!isPrivacy) {
            for (asset in web3TokenDao.findAssetBalancesByIds(walletId, assetIds)) {
                val price = asset.priceUsd.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: continue
                quotes[asset.assetId] = price to parseChangeRatio(asset.changeUsd, isPrivacy = false)
            }
        }
        val remaining = assetIds.filter { assetId ->
            assetId !in quotes && !(isPrivacy && assetId in existing)
        }
        if (remaining.isNotEmpty()) {
            quotes.putAll(resolvePrivacyTokenQuotes(remaining))
        }
        return quotes
    }

    private fun parseChangeRatio(changeUsd: String, isPrivacy: Boolean): BigDecimal? {
        val raw = changeUsd.toBigDecimalOrNull() ?: return null
        return if (isPrivacy) raw else raw.movePointLeft(2)
    }

    private suspend fun fetchPriceHistories(
        assetIds: List<String>,
        priceHistoryType: String,
        priceCache: MutableMap<String, List<Price>>,
        refreshPrices: Boolean = false,
    ) {
        if (assetIds.isEmpty()) return
        priceMutex.withLock {
            val now = clock()
            cachedPrices.entries.removeAll { it.value.expiresAt <= now }
            val missing = assetIds.filter { assetId ->
                val cached = if (refreshPrices) null else cachedPrices[assetId to priceHistoryType]
                if (cached != null) priceCache[assetId] = cached.prices
                cached == null
            }
            missing.chunked(PRICE_FETCH_PARALLELISM).forEach { chunk ->
                coroutineScope {
                    chunk.map { assetId ->
                        async {
                            val response = routeService.priceHistory(assetId, priceHistoryType)
                            val prices = when {
                                response.isSuccess -> response.data?.data.orEmpty().sortedBy { it.unix }
                                response.errorCode == 404 -> emptyList()
                                else -> throw IOException("price history: ${response.errorCode}")
                            }
                            assetId to prices
                        }
                    }.awaitAll()
                }.forEach { (assetId, prices) ->
                    priceCache[assetId] = prices
                    cachedPrices[assetId to priceHistoryType] = CachedPrices(prices, clock() + PRICE_TTL_MILLIS)
                }
            }
        }
    }
}
