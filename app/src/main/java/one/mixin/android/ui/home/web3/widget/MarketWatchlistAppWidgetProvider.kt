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
import android.os.Bundle
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import one.mixin.android.R
import java.util.concurrent.TimeUnit

class MarketWatchlistAppWidgetProvider : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        scheduleWidgetWork(context)
        enqueueRefreshNow(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        cancelWidgetWorkIfUnbound(context)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        scheduleWidgetWork(context)
        enqueueRefreshNow(context)
        appWidgetIds.forEach { appWidgetId ->
            val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
            updateWidget(context, appWidgetManager, appWidgetId, options)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        updateWidget(context, appWidgetManager, appWidgetId, newOptions)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
    }

    private fun updateWidget(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        options: Bundle?,
    ) {
        val layoutMode = resolveWatchlistLayoutMode(context, options)
        val views = buildRemoteViews(context, appWidgetId, layoutMode)
        appWidgetManager.updateAppWidget(appWidgetId, views)
        appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.market_watchlist_list)
    }

    private fun buildRemoteViews(
        context: Context,
        appWidgetId: Int,
        layoutMode: WatchlistWidgetLayoutMode,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_market_watchlist)
        val serviceIntent = Intent(context, MarketWatchlistRemoteViewsService::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            putExtra(EXTRA_LAYOUT_MODE, layoutMode.name)
            data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
        }
        views.setRemoteAdapter(R.id.market_watchlist_list, serviceIntent)
        views.setEmptyView(R.id.market_watchlist_list, R.id.market_watchlist_empty)

        val openAppPendingIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE_HEADER_BASE + appWidgetId,
            MarketWidgetIntents.openMarketTabIntent(context),
            pendingIntentImmutableFlags(PendingIntent.FLAG_UPDATE_CURRENT),
        )
        views.setOnClickPendingIntent(R.id.market_watchlist_header, openAppPendingIntent)

        val templatePendingIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE_ITEM_BASE + appWidgetId,
            MarketWidgetIntents.openMarketDetailTemplateIntent(context),
            pendingIntentFillInTemplateFlags(PendingIntent.FLAG_UPDATE_CURRENT),
        )
        views.setPendingIntentTemplate(R.id.market_watchlist_list, templatePendingIntent)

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
        internal const val EXTRA_LAYOUT_MODE: String = "extra_layout_mode"
        private const val REQUEST_CODE_HEADER_BASE: Int = 10_000
        private const val REQUEST_CODE_ITEM_BASE: Int = 20_000
        internal const val UNIQUE_WORK_NAME: String = "MarketWatchlistWidgetWorker"
        internal const val UNIQUE_ONE_TIME_WORK_NAME: String = "MarketWatchlistWidgetWorker.Once"

        fun scheduleWidgetWork(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val periodicWorkRequest = PeriodicWorkRequestBuilder<MarketWatchlistWidgetWorker>(30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                periodicWorkRequest,
            )
        }

        fun enqueueRefreshNow(context: Context) {
            val constraints: Constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val oneTimeWorkRequest = OneTimeWorkRequestBuilder<MarketWatchlistWidgetWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_ONE_TIME_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                oneTimeWorkRequest,
            )
        }

        fun cancelOneTimeWork(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_ONE_TIME_WORK_NAME)
        }

        fun cancelWidgetWorkIfUnbound(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context) ?: return
            val watchlistIds = appWidgetManager.getAppWidgetIds(
                ComponentName(context, MarketWatchlistAppWidgetProvider::class.java),
            )
            if (watchlistIds.isEmpty()) {
                val workManager = WorkManager.getInstance(context)
                workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
                workManager.cancelUniqueWork(UNIQUE_ONE_TIME_WORK_NAME)
            }
        }

        fun refreshBoundWidgets(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context) ?: return
            val watchlistIds = appWidgetManager.getAppWidgetIds(
                ComponentName(context, MarketWatchlistAppWidgetProvider::class.java),
            )
            if (watchlistIds.isEmpty()) return
            notifyWidgetDataChanged(context)
            scheduleWidgetWork(context)
            enqueueRefreshNow(context)
        }

        fun notifyWidgetDataChanged(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context) ?: return
            val componentName = ComponentName(context, MarketWatchlistAppWidgetProvider::class.java)
            val appWidgetIds = appWidgetManager.getAppWidgetIds(componentName)
            appWidgetIds.forEach { appWidgetId ->
                appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.market_watchlist_list)
            }
        }
    }
}
