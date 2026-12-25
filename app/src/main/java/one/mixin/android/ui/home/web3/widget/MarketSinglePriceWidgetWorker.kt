package one.mixin.android.ui.home.web3.widget

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import one.mixin.android.Constants
import one.mixin.android.api.service.RouteService
import one.mixin.android.api.service.UserService
import one.mixin.android.db.MarketDao
import one.mixin.android.ui.wallet.fiatmoney.requestRouteAPI
import one.mixin.android.vo.market.Market
import timber.log.Timber

@HiltWorker
class MarketSinglePriceWidgetWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val routeService: RouteService,
    private val userService: UserService,
    private val marketDao: MarketDao,
) : one.mixin.android.worker.BaseWork(appContext, params) {

    override suspend fun onRun(): Result {
        val coinId: String = inputData.getString(EXTRA_COIN_ID) ?: return Result.failure()
        val response = requestRouteAPI(
            invokeNetwork = { routeService.fetchMarket(listOf(coinId)) },
            defaultErrorHandle = {
                Timber.w("MarketSinglePriceWidgetWorker: fetch market failed for coinId=%s", coinId)
            },
            defaultExceptionHandle = { t ->
                Timber.w(t, "MarketSinglePriceWidgetWorker: fetch market exception for coinId=%s", coinId)
            },
            successBlock = { resp ->
                val markets: List<Market> = resp.data ?: return@requestRouteAPI Result.failure()
                marketDao.upsertList(markets)
                val market: Market? = markets.firstOrNull { it.coinId == coinId } ?: markets.firstOrNull()
                if (market != null) {
                    val iconSizePx: Int = dpToPx(ICON_SIZE_DP)
                    MarketWidgetImageCache.cacheImage(
                        context = applicationContext,
                        dir = MarketWidgetImageCache.cacheDir(applicationContext),
                        coinId = coinId,
                        suffix = MarketWidgetImageCache.CACHE_SUFFIX_ICON,
                        url = market.iconUrl,
                        widthPx = iconSizePx,
                        heightPx = iconSizePx,
                        circleCrop = true,
                    )
                }
                notifyWidgets(coinId)
                Result.success()
            },
            requestSession = {
                userService.fetchSessionsSuspend(listOf(Constants.RouteConfig.ROUTE_BOT_USER_ID))
            },
        )
        return response ?: Result.failure()
    }

    private fun notifyWidgets(coinId: String) {
        when (coinId) {
            COIN_ID_BITCOIN -> MarketSinglePriceBtcAppWidgetProvider.notifyWidgetDataChanged(applicationContext)
            COIN_ID_ETHEREUM -> MarketSinglePriceEthAppWidgetProvider.notifyWidgetDataChanged(applicationContext)
            COIN_ID_SOLANA -> MarketSinglePriceSolAppWidgetProvider.notifyWidgetDataChanged(applicationContext)
        }
    }

    private fun dpToPx(dp: Int): Int {
        val density: Float = applicationContext.resources.displayMetrics.density
        return (dp * density).toInt().coerceAtLeast(1)
    }

    companion object {
        private const val EXTRA_COIN_ID: String = "extra_coin_id"
        private const val ICON_SIZE_DP: Int = 32

        private const val COIN_ID_BITCOIN: String = "bitcoin"
        private const val COIN_ID_ETHEREUM: String = "ethereum"
        private const val COIN_ID_SOLANA: String = "solana"

        fun buildInputData(coinId: String): Data {
            return Data.Builder()
                .putString(EXTRA_COIN_ID, coinId)
                .build()
        }
    }
}
