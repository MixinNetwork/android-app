package one.mixin.android.ui.home.web3.widget

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import one.mixin.android.Constants
import one.mixin.android.api.service.RouteService
import one.mixin.android.api.service.UserService
import one.mixin.android.db.MarketCoinDao
import one.mixin.android.db.MarketDao
import one.mixin.android.db.MarketFavoredDao
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.withRoomTransaction
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.nowInUtc
import one.mixin.android.repository.MarketFavoriteSyncGuard
import one.mixin.android.ui.wallet.fiatmoney.requestRouteAPI
import one.mixin.android.vo.market.MarketCoin
import one.mixin.android.vo.market.MarketFavored
import one.mixin.android.vo.market.MarketItem
import timber.log.Timber
import java.math.BigDecimal

@HiltWorker
class MarketWatchlistWidgetWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val appDatabase: MixinDatabase,
    private val routeService: RouteService,
    private val userService: UserService,
    private val marketDao: MarketDao,
    private val marketFavoredDao: MarketFavoredDao,
    private val marketCoinDao: MarketCoinDao,
) : one.mixin.android.worker.BaseWork(context, parameters) {

    override suspend fun onRun(): Result {
        val limit: Int = 500
        val now = nowInUtc()
        val snapshotToken = MarketFavoriteSyncGuard.captureSnapshotToken()
        val response = requestRouteAPI(
            invokeNetwork = { routeService.markets(category = CATEGORY_FAVORITE, limit = limit) },
            defaultErrorHandle = {
                Timber.w("MarketWatchlistWidgetWorker: fetch markets failed")
            },
            defaultExceptionHandle = { t ->
                Timber.w(t, "MarketWatchlistWidgetWorker: fetch markets exception")
            },
            successBlock = { resp ->
                val list = resp.data ?: return@requestRouteAPI Result.failure()
                val favoredList: List<MarketFavored> = list.map { market ->
                    MarketFavored(
                        coinId = market.coinId,
                        isFavored = true,
                        createdAt = now,
                    )
                }
                val newMarketCoins: List<MarketCoin> = list.flatMap { market ->
                    market.assetIds?.map { assetId ->
                        MarketCoin(
                            coinId = market.coinId,
                            assetId = assetId,
                            createdAt = now,
                        )
                    } ?: emptyList()
                }
                val remoteAssetsByCoinId: Map<String, List<String>> = list.associate { market ->
                    market.coinId to (market.assetIds ?: emptyList())
                }
                val reconciled = MarketFavoriteSyncGuard.reconcileSnapshot(snapshotToken) {
                    appDatabase.withRoomTransaction {
                        marketDao.upsertList(list)
                        marketFavoredDao.replaceAll(favoredList)
                        syncMarketCoins(remoteAssetsByCoinId, newMarketCoins)
                    }
                }
                if (!reconciled) {
                    Timber.d("MarketWatchlistWidgetWorker: skipped stale favorite snapshot (token=%d)", snapshotToken)
                    appDatabase.withRoomTransaction {
                        marketDao.upsertList(list)
                        syncMarketCoins(remoteAssetsByCoinId, newMarketCoins)
                    }
                }
                val sortValue: Int = applicationContext.defaultSharedPreferences
                    .getInt(Constants.Account.PREF_MARKET_ORDER, 0)
                val sort: MarketSort = MarketSort.fromValue(sortValue)
                val orderedItems: List<MarketItem> = marketDao.getFavoredWeb3MarketsList(WIDGET_CACHE_LIMIT, sort.value)
                if (orderedItems.isEmpty()) {
                    Timber.w(
                        "MarketWatchlistWidgetWorker: ordered favored markets empty (fetched=%d sort=%s)",
                        list.size,
                        sort,
                    )
                }
                cacheWidgetImages(orderedItems)
                MarketWatchlistAppWidgetProvider.notifyWidgetDataChanged(applicationContext)
                MarketWatchlistCompactAppWidgetProvider.notifyWidgetDataChanged(applicationContext)
                Result.success()
            },
            requestSession = {
                userService.fetchSessionsSuspend(listOf(Constants.RouteConfig.ROUTE_BOT_USER_ID))
            },
        )
        return response ?: Result.failure()
    }

    private suspend fun syncMarketCoins(
        remoteAssetsByCoinId: Map<String, List<String>>,
        newMarketCoins: List<MarketCoin>,
    ) {
        for ((coinId, remoteAssetIds) in remoteAssetsByCoinId) {
            val localAssetIds: List<String> = marketCoinDao.findTokenIdsByCoinId(coinId)
            val assetIdsToDelete: List<String> = localAssetIds.filter { it !in remoteAssetIds }
            if (assetIdsToDelete.isNotEmpty()) {
                marketCoinDao.deleteByCoinIdAndAssetIds(coinId, assetIdsToDelete)
            }
        }
        if (newMarketCoins.isNotEmpty()) {
            marketCoinDao.insertIgnoreList(newMarketCoins)
        }
    }

    private suspend fun cacheWidgetImages(items: List<MarketItem>) {
        val dir = MarketWidgetImageCache.cacheDir(applicationContext)
        val shouldUseColorReversed: Boolean = applicationContext.defaultSharedPreferences
            .getBoolean(Constants.Account.PREF_QUOTE_COLOR, false)
        val iconSizePx: Int = dpToPx(ICON_SIZE_DP)
        val sparklineWidthPx: Int = dpToPx(SPARKLINE_WIDTH_DP)
        val sparklineHeightPx: Int = dpToPx(SPARKLINE_HEIGHT_DP)
        var iconSuccessCount = 0
        var sparklineSuccessCount = 0
        for (market in items) {
            if (
                MarketWidgetImageCache.cacheImage(
                    context = applicationContext,
                    dir = dir,
                    coinId = market.coinId,
                    suffix = MarketWidgetImageCache.CACHE_SUFFIX_ICON,
                    url = market.iconUrl,
                    widthPx = iconSizePx,
                    heightPx = iconSizePx,
                )
            ) {
                iconSuccessCount++
            }
            val percentageValue: BigDecimal = runCatching { BigDecimal(market.priceChangePercentage24H) }
                .getOrDefault(BigDecimal.ZERO)
            val tintColor: Int = resolveMarketQuoteColor(
                context = applicationContext,
                percentageChange = percentageValue,
                quoteColorReversed = shouldUseColorReversed,
            )
            if (
                MarketWidgetImageCache.cacheImage(
                    context = applicationContext,
                    dir = dir,
                    coinId = market.coinId,
                    suffix = MarketWidgetImageCache.CACHE_SUFFIX_SPARKLINE,
                    url = market.sparklineIn24,
                    widthPx = sparklineWidthPx,
                    heightPx = sparklineHeightPx,
                    tintColor = tintColor,
                )
            ) {
                sparklineSuccessCount++
            }
        }
        Timber.d(
            "MarketWatchlistWidgetWorker: cached images items=%d icons=%d sparklines=%d",
            items.size,
            iconSuccessCount,
            sparklineSuccessCount,
        )
    }

    private fun dpToPx(dp: Int): Int {
        val density: Float = applicationContext.resources.displayMetrics.density
        return (dp * density).toInt().coerceAtLeast(1)
    }

    private companion object {
        private const val CATEGORY_FAVORITE: String = "favorite"
        private const val WIDGET_CACHE_LIMIT: Int = 30
        private const val ICON_SIZE_DP: Int = 36
        private const val SPARKLINE_WIDTH_DP: Int = 60
        private const val SPARKLINE_HEIGHT_DP: Int = 24
    }
}
