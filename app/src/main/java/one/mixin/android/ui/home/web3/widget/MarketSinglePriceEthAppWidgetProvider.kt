package one.mixin.android.ui.home.web3.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

class MarketSinglePriceEthAppWidgetProvider : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        scheduleWidgetWork(context)
        scheduleWidgetWorkNow(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        cancelWidgetWork(context)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        scheduleWidgetWork(context)
        scheduleWidgetWorkNow(context)
        appWidgetIds.forEach { appWidgetId ->
            val views: RemoteViews = buildRemoteViews(context)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    companion object {
        private const val COIN_ID: String = "ethereum"
        private const val SYMBOL: String = "ETH"
        private const val UNIQUE_ONE_TIME_WORK_NAME: String = "MarketSinglePriceWidgetWorker.ETH.Once"
        private const val UNIQUE_PERIODIC_WORK_NAME: String = "MarketSinglePriceWidgetWorker.ETH"

        private fun buildRemoteViews(context: Context): RemoteViews =
            MarketSinglePriceWidgetRenderer.buildRemoteViews(
                context = context,
                coinId = COIN_ID,
                title = buildSinglePriceWidgetTitle(context, SYMBOL),
            )

        private fun scheduleWidgetWork(context: Context) {
            val constraints: Constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<MarketSinglePriceWidgetWorker>(30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setInputData(MarketSinglePriceWidgetWorker.buildInputData(COIN_ID))
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        private fun scheduleWidgetWorkNow(context: Context) {
            val constraints: Constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<MarketSinglePriceWidgetWorker>()
                .setConstraints(constraints)
                .setInputData(MarketSinglePriceWidgetWorker.buildInputData(COIN_ID))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_ONE_TIME_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }

        fun cancelOneTimeWork(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_ONE_TIME_WORK_NAME)
        }

        fun cancelWidgetWork(context: Context) {
            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK_NAME)
            workManager.cancelUniqueWork(UNIQUE_ONE_TIME_WORK_NAME)
        }

        fun refreshBoundWidgets(context: Context) {
            val appWidgetManager: AppWidgetManager = AppWidgetManager.getInstance(context) ?: return
            val componentName = ComponentName(context, MarketSinglePriceEthAppWidgetProvider::class.java)
            val appWidgetIds: IntArray = appWidgetManager.getAppWidgetIds(componentName)
            if (appWidgetIds.isEmpty()) return
            appWidgetIds.forEach { appWidgetId ->
                appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context))
            }
            scheduleWidgetWork(context)
            scheduleWidgetWorkNow(context)
        }

        fun notifyWidgetDataChanged(context: Context) {
            val appWidgetManager: AppWidgetManager = AppWidgetManager.getInstance(context) ?: return
            val componentName = ComponentName(context, MarketSinglePriceEthAppWidgetProvider::class.java)
            val appWidgetIds: IntArray = appWidgetManager.getAppWidgetIds(componentName)
            appWidgetIds.forEach { appWidgetId ->
                appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context))
            }
        }
    }
}
