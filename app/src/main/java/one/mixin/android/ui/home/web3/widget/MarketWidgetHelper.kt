package one.mixin.android.ui.home.web3.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.repository.MarketFavoriteSyncGuard
import one.mixin.android.ui.home.MainActivity
import one.mixin.android.vo.market.MarketItem
import java.math.BigDecimal

internal enum class WatchlistWidgetLayoutMode {
    COMPACT,
    MEDIUM,
    FULL,
}

private const val WATCHLIST_MEDIUM_MIN_WIDTH_DP: Int = 210
private const val WATCHLIST_FULL_MIN_WIDTH_DP: Int = 280

internal fun resolveWatchlistLayoutMode(widthDp: Int): WatchlistWidgetLayoutMode =
    when {
        widthDp <= 0 -> WatchlistWidgetLayoutMode.FULL
        widthDp < WATCHLIST_MEDIUM_MIN_WIDTH_DP -> WatchlistWidgetLayoutMode.COMPACT
        widthDp < WATCHLIST_FULL_MIN_WIDTH_DP -> WatchlistWidgetLayoutMode.MEDIUM
        else -> WatchlistWidgetLayoutMode.FULL
    }

internal fun resolveWatchlistWidgetWidthDp(
    options: Bundle?,
    isLandscape: Boolean,
): Int {
    if (options == null) return 0
    val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
    val maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
    return if (isLandscape) {
        if (maxWidth > 0) maxWidth else minWidth
    } else {
        if (minWidth > 0) minWidth else maxWidth
    }
}

internal fun resolveWatchlistLayoutMode(
    context: Context,
    options: Bundle?,
): WatchlistWidgetLayoutMode {
    val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    return resolveWatchlistLayoutMode(resolveWatchlistWidgetWidthDp(options, isLandscape))
}

internal fun parseWatchlistLayoutMode(value: String?): WatchlistWidgetLayoutMode =
    WatchlistWidgetLayoutMode.entries.firstOrNull { it.name == value } ?: WatchlistWidgetLayoutMode.FULL

internal object MarketWidgetIntents {
    const val ACTION_OPEN_MARKET_TAB: String = "one.mixin.android.action.WIDGET_OPEN_MARKET_TAB"
    const val ACTION_OPEN_MARKET_DETAIL: String = "one.mixin.android.action.WIDGET_OPEN_MARKET_DETAIL"

    fun openMarketTabIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_MARKET_TAB
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_NAV_ITEM_ID, R.id.nav_market)
        }

    fun openMarketDetailTemplateIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_MARKET_DETAIL
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

    fun openMarketDetailFillInIntent(coinId: String): Intent =
        Intent().apply {
            putExtra(MainActivity.EXTRA_MARKET_COIN_ID, coinId)
        }

    fun openSinglePriceMarketIntent(
        context: Context,
        coinId: String,
    ): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = "$ACTION_OPEN_MARKET_DETAIL.$coinId"
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_MARKET_COIN_ID, coinId)
        }
}

@ColorRes
internal fun resolveMarketQuoteColorRes(
    percentageChange: BigDecimal,
    quoteColorReversed: Boolean,
): Int {
    val isRising = percentageChange >= BigDecimal.ZERO
    return when {
        isRising && !quoteColorReversed -> R.color.wallet_green
        isRising && quoteColorReversed -> R.color.wallet_pink
        !isRising && !quoteColorReversed -> R.color.wallet_pink
        else -> R.color.wallet_green
    }
}

internal fun resolveMarketQuoteColor(
    context: Context,
    percentageChange: BigDecimal,
    quoteColorReversed: Boolean =
        context.defaultSharedPreferences.getBoolean(Constants.Account.PREF_QUOTE_COLOR, false),
): Int = ContextCompat.getColor(context, resolveMarketQuoteColorRes(percentageChange, quoteColorReversed))

internal fun formatSinglePriceWidgetTitle(
    symbol: String,
    priceLabel: String,
): String = "$symbol $priceLabel"

internal fun buildSinglePriceWidgetTitle(
    context: Context,
    symbol: String,
): String = formatSinglePriceWidgetTitle(symbol, context.getString(R.string.Price))

internal suspend fun resolveMarketItemForWidgetClick(
    coinId: String,
    findLocalByCoinId: suspend (String) -> MarketItem?,
    fetchByCoinId: suspend (String) -> MarketItem?,
): MarketItem? {
    val local = findLocalByCoinId(coinId)
    if (local != null) return local
    val fetched = fetchByCoinId(coinId) ?: return null
    return findLocalByCoinId(fetched.coinId) ?: fetched
}

object MarketWidgetUpdater {
    fun invalidateAllWidgets(context: Context) {
        val appContext = context.applicationContext
        MarketFavoriteSyncGuard.invalidate()
        MarketWatchlistAppWidgetProvider.cancelOneTimeWork(appContext)
        MarketSinglePriceBtcAppWidgetProvider.cancelOneTimeWork(appContext)
        MarketSinglePriceEthAppWidgetProvider.cancelOneTimeWork(appContext)
        MarketSinglePriceSolAppWidgetProvider.cancelOneTimeWork(appContext)
        MarketWatchlistAppWidgetProvider.notifyWidgetDataChanged(appContext)
        MarketSinglePriceBtcAppWidgetProvider.notifyWidgetDataChanged(appContext)
        MarketSinglePriceEthAppWidgetProvider.notifyWidgetDataChanged(appContext)
        MarketSinglePriceSolAppWidgetProvider.notifyWidgetDataChanged(appContext)
    }

    fun refreshAllBoundWidgets(context: Context) {
        val appContext = context.applicationContext
        MarketFavoriteSyncGuard.invalidate()
        MarketWatchlistAppWidgetProvider.refreshBoundWidgets(appContext)
        MarketSinglePriceBtcAppWidgetProvider.refreshBoundWidgets(appContext)
        MarketSinglePriceEthAppWidgetProvider.refreshBoundWidgets(appContext)
        MarketSinglePriceSolAppWidgetProvider.refreshBoundWidgets(appContext)
    }
}
