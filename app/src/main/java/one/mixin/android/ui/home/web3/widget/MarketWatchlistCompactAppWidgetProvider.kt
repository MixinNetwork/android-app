@file:Suppress("DEPRECATION")

package one.mixin.android.ui.home.web3.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.RemoteViews
import one.mixin.android.R

class MarketWatchlistCompactAppWidgetProvider : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        MarketWatchlistAppWidgetProvider.scheduleWidgetWork(context)
        MarketWatchlistAppWidgetProvider.enqueueRefreshNow(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        MarketWatchlistAppWidgetProvider.cancelWidgetWorkIfUnbound(context)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        MarketWatchlistAppWidgetProvider.scheduleWidgetWork(context)
        MarketWatchlistAppWidgetProvider.enqueueRefreshNow(context)
        appWidgetIds.forEach { appWidgetId ->
            val views: RemoteViews = buildRemoteViews(context, appWidgetId)
            appWidgetManager.updateAppWidget(appWidgetId, views)
            appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.market_watchlist_compact_list)
        }
    }

    private fun buildRemoteViews(context: Context, appWidgetId: Int): RemoteViews {
        val views: RemoteViews = RemoteViews(context.packageName, R.layout.widget_market_watchlist_compact)

        val headerPendingIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE_HEADER_BASE + appWidgetId,
            MarketWidgetIntents.openMarketTabIntent(context),
            pendingIntentImmutableFlags(PendingIntent.FLAG_UPDATE_CURRENT),
        )
        views.setOnClickPendingIntent(R.id.market_watchlist_compact_header, headerPendingIntent)

        val serviceIntent = Intent(context, MarketWatchlistRemoteViewsService::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            putExtra(EXTRA_IS_COMPACT, true)
            data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
        }
        views.setRemoteAdapter(R.id.market_watchlist_compact_list, serviceIntent)
        views.setEmptyView(R.id.market_watchlist_compact_list, R.id.market_watchlist_compact_empty)

        val pendingIntentTemplate = PendingIntent.getActivity(
            context,
            REQUEST_CODE_ITEM_BASE + appWidgetId,
            MarketWidgetIntents.openMarketDetailTemplateIntent(context),
            pendingIntentFillInTemplateFlags(PendingIntent.FLAG_UPDATE_CURRENT),
        )
        views.setPendingIntentTemplate(R.id.market_watchlist_compact_list, pendingIntentTemplate)
        return views
    }

    private fun pendingIntentImmutableFlags(flags: Int): Int {
        return flags or PendingIntent.FLAG_IMMUTABLE
    }

    private fun pendingIntentFillInTemplateFlags(flags: Int): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags or PendingIntent.FLAG_MUTABLE
        } else {
            flags
        }
    }

    companion object {
        const val EXTRA_IS_COMPACT: String = "extra_is_compact"
        private const val REQUEST_CODE_HEADER_BASE: Int = 30_000
        private const val REQUEST_CODE_ITEM_BASE: Int = 40_000

        fun notifyWidgetDataChanged(context: Context) {
            val appWidgetManager: AppWidgetManager = AppWidgetManager.getInstance(context) ?: return
            val componentName = ComponentName(context, MarketWatchlistCompactAppWidgetProvider::class.java)
            val appWidgetIds: IntArray = appWidgetManager.getAppWidgetIds(componentName)
            appWidgetIds.forEach { appWidgetId ->
                appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.market_watchlist_compact_list)
            }
        }
    }
}
