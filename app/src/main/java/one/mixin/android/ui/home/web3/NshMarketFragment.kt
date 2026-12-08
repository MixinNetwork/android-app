package one.mixin.android.ui.home.web3

import android.Manifest
import android.content.res.Configuration
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.longbridge.nsh.NshScrollHandle
import com.longbridge.nsh.NshScrollListener
import com.longbridge.nsh.NshView
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import io.reactivex.android.schedulers.AndroidSchedulers
import io.reactivex.disposables.CompositeDisposable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import one.mixin.android.BuildConfig
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.api.response.WalletHomeBanner
import one.mixin.android.event.GlobalMarketEvent
import one.mixin.android.event.MarketPageRefreshEvent
import one.mixin.android.event.QuoteColorEvent
import one.mixin.android.extension.addFragment
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.isNightMode
import one.mixin.android.extension.numberFormat2
import one.mixin.android.extension.numberFormatCompact
import one.mixin.android.extension.openPermissionSetting
import one.mixin.android.ui.common.Web3Fragment
import one.mixin.android.ui.home.MainActivity
import one.mixin.android.ui.home.web3.market.MarketDisplaySettings
import one.mixin.android.ui.home.web3.market.MarketListEntry
import one.mixin.android.ui.home.web3.market.MarketPageUiState
import one.mixin.android.ui.home.web3.market.MarketPageViewModel
import one.mixin.android.ui.home.web3.market.MarketPriceChangePeriod
import one.mixin.android.ui.home.web3.market.MarketSearchFragment
import one.mixin.android.ui.home.web3.market.MarketSortColumn
import one.mixin.android.ui.home.web3.market.MarketSubTab
import one.mixin.android.ui.home.web3.market.MarketTopTab
import one.mixin.android.ui.home.web3.market.changePercent
import one.mixin.android.ui.home.web3.market.changePercentValue
import one.mixin.android.ui.home.web3.market.formatMarketListPrice
import one.mixin.android.ui.home.web3.market.formatPerpsMarketListPrice
import one.mixin.android.ui.home.web3.market.marketSparklineCacheKey
import one.mixin.android.ui.home.web3.market.sparkline
import one.mixin.android.ui.home.web3.trade.perps.PerpsActivity
import one.mixin.android.ui.setting.SettingActivity
import one.mixin.android.ui.wallet.WalletActivity
import one.mixin.android.ui.wallet.WalletActivity.Destination
import one.mixin.android.ui.wallet.openWalletHomeBannerAction
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.analytics.AnalyticsTracker.TradeSource
import one.mixin.android.util.rxpermission.RxPermissions
import one.mixin.android.vo.Fiats
import one.mixin.android.vo.market.GlobalMarket
import one.mixin.android.widget.HomeToolbarView
import timber.log.Timber
import java.math.BigDecimal

@AndroidEntryPoint
class NshMarketFragment : Web3Fragment() {
    companion object {
        const val TAG = "NshMarketFragment"
        private const val MARKET_SCROLL_NATIVE_ID = "market.scroll"
    }

    private val viewModel by viewModels<MarketPageViewModel>()
    private val viewDisposables = CompositeDisposable()

    private var nshView: NshView? = null
    private var scrollHandle: NshScrollHandle? = null
    private var lastHomeInsetPx: Int = -1
    private var insetListener: View.OnLayoutChangeListener? = null
    private var isJsReady: Boolean = false
    private var hasSentStrings: Boolean = false
    private var lastSentState: MarketPageUiState? = null
    private var lastSentFiatKey: String? = null
    private var forceSendJob: Job? = null

    private val scrollListener =
        NshScrollListener { _, scrollY, _, dy ->
            val mainActivity = activity as? MainActivity ?: return@NshScrollListener
            if (scrollY <= 1) {
                mainActivity.setBottomNavigationCollapsed(false)
            } else if (dy != 0) {
                mainActivity.onHomeContentScrolled(dy)
            }
        }

    private val lifecycleObserver =
        LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (!isHidden) {
                        viewModel.startRefresh()
                    }
                }
                Lifecycle.Event.ON_PAUSE -> viewModel.stopRefresh()
                else -> Unit
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val context = inflater.context
        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
            }

        val toolbarHeightPx =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                56f,
                context.resources.displayMetrics,
            ).toInt()

        val toolbar =
            HomeToolbarView(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, toolbarHeightPx)
                setTitle("${context.getString(R.string.Markets)} (NSH)")
                setOnSearchClickListener { showSearch() }
                setOnScanClickListener { showScan() }
                setOnSettingsClickListener { SettingActivity.show(requireContext(), compose = false) }
            }
        root.addView(toolbar)

        val currentState = viewModel.uiState.value
        val nsh =
            NshView(context).apply {
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        0,
                        1f,
                    )
                setErrorListener { message ->
                    Timber.e("NshMarketFragment error: %s", message)
                }
                setParams(
                    mapOf(
                        "mode" to "host",
                        "nativeImage" to true,
                        "theme" to if (context.isNightMode()) "dark" else "light",
                        "quoteColorReversed" to currentState.displaySettings.quoteColorReversed,
                        "priceChangePeriod" to currentState.displaySettings.priceChangePeriod.name,
                    ),
                )
                registerComponent(NshCoilImageComponent.NAME, NshCoilImageComponent.FACTORY)
                registerHostHandlers(this)
                watchScroll(
                    MARKET_SCROLL_NATIVE_ID,
                    object : NshView.ScrollWatcher {
                        override fun onAttached(handle: NshScrollHandle) {
                            scrollHandle?.removeScrollListener(scrollListener)
                            scrollHandle = handle
                            handle.addScrollListener(scrollListener)
                        }

                        override fun onDetached() {
                            scrollHandle?.removeScrollListener(scrollListener)
                            scrollHandle = null
                        }
                    },
                )
                val devServerUrl = BuildConfig.NSH_DEV_SERVER_URL
                if (devServerUrl.isNotBlank()) {
                    connectDevServer(devServerUrl)
                } else {
                    loadAssetBundle("nsh")
                }
            }

        nshView = nsh
        isJsReady = false
        hasSentStrings = false
        root.addView(nsh)
        return root
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)

        syncBottomInset()
        val listener =
            View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                syncBottomInset()
            }
        insetListener = listener
        view.addOnLayoutChangeListener(listener)

        viewLifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        if (!isHidden && viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            viewModel.startRefresh()
        }

        RxBus.listen(GlobalMarketEvent::class.java)
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe { viewModel.loadIndicator() }
            .let(viewDisposables::add)
        RxBus.listen(QuoteColorEvent::class.java)
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe {
                viewModel.reloadQuoteColor()
                sendHostTheme()
            }
            .let(viewDisposables::add)
        RxBus.listen(MarketPageRefreshEvent::class.java)
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe(viewModel::onRefreshCompleted)
            .let(viewDisposables::add)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collectLatest { state ->
                    // Coalesce synchronous double-updates in selectTopTab/selectSubTab before sending
                    yield()
                    sendMarketStateAsync(state, force = false)
                }
            }
        }

        updateUI()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) {
            viewModel.stopRefresh()
        } else {
            syncBottomInset()
            sendHostTheme()
            scheduleMarketStateSync(viewModel.uiState.value, force = false)
            viewModel.startRefresh()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        hasSentStrings = false
        sendHostTheme()
        scheduleMarketStateSync(viewModel.uiState.value, force = true)
    }

    override fun onDestroyView() {
        forceSendJob?.cancel()
        forceSendJob = null
        viewLifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
        viewModel.stopRefresh()
        viewDisposables.clear()
        insetListener?.let { view?.removeOnLayoutChangeListener(it) }
        insetListener = null
        lastHomeInsetPx = -1
        scrollHandle?.removeScrollListener(scrollListener)
        scrollHandle = null
        isJsReady = false
        hasSentStrings = false
        lastSentState = null
        lastSentFiatKey = null
        nshView?.watchScroll(MARKET_SCROLL_NATIVE_ID, null)
        nshView?.destroy()
        nshView = null
        super.onDestroyView()
    }

    override fun updateUI() {
        syncBottomInset()
        sendHostTheme()
        viewModel.loadIndicator()
        scheduleMarketStateSync(viewModel.uiState.value, force = false)
        if (!isHidden && viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            viewModel.refreshNow()
        }
    }

    private fun registerHostHandlers(nsh: NshView) {
        nsh.handle("market.ready") { _, _ ->
            isJsReady = true
            hasSentStrings = false
            sendHostTheme()
            scheduleMarketStateSync(viewModel.uiState.value, force = true)
        }

        nsh.handle("market.selectTopTab") { data, _ ->
            val map = data as? Map<*, *> ?: return@handle
            val name = map["topTab"] as? String ?: return@handle
            val tab = MarketTopTab.entries.firstOrNull { it.name == name } ?: return@handle
            viewModel.selectTopTab(tab)
        }

        nsh.handle("market.selectSubTab") { data, _ ->
            val map = data as? Map<*, *> ?: return@handle
            val name = map["subTab"] as? String ?: return@handle
            val subTab = MarketSubTab.entries.firstOrNull { it.name == name } ?: return@handle
            viewModel.selectSubTab(subTab)
        }

        nsh.handle("market.sort") { data, _ ->
            val map = data as? Map<*, *> ?: return@handle
            val name = map["column"] as? String ?: return@handle
            val column = MarketSortColumn.entries.firstOrNull { it.name == name } ?: return@handle
            viewModel.updateSort(column)
        }

        nsh.handle("market.toggleFavorite") { data, _ ->
            val map = data as? Map<*, *> ?: return@handle
            val stableId = map["stableId"] as? String ?: return@handle
            val entry = viewModel.uiState.value.entries.firstOrNull { it.stableId == stableId } ?: return@handle
            viewModel.toggleFavorite(entry)
        }

        nsh.handle("market.addRecommendations") { data, _ ->
            val map = data as? Map<*, *> ?: return@handle
            val rawItems = map["items"] as? List<*> ?: return@handle
            val stableIds =
                rawItems.mapNotNull { item ->
                    (item as? Map<*, *>)?.get("stableId") as? String
                }.toSet()
            if (stableIds.isEmpty()) return@handle
            val entries = viewModel.uiState.value.entries.filter { it.stableId in stableIds }
            if (entries.isNotEmpty()) {
                viewModel.addRecommendations(entries)
            }
        }

        nsh.handle("market.applyDisplaySettings") { data, _ ->
            val map = data as? Map<*, *> ?: return@handle
            val current = viewModel.uiState.value.displaySettings
            val reversed = (map["quoteColorReversed"] as? Boolean) ?: current.quoteColorReversed
            val periodName = map["priceChangePeriod"] as? String
            val period =
                MarketPriceChangePeriod.entries.firstOrNull { it.name == periodName }
                    ?: current.priceChangePeriod
            viewModel.applyDisplaySettings(
                MarketDisplaySettings(
                    quoteColorReversed = reversed,
                    priceChangePeriod = period,
                ),
            )
        }

        nsh.handle("market.openEntry") { data, _ ->
            val map = data as? Map<*, *> ?: return@handle
            val stableId = map["stableId"] as? String ?: return@handle
            val state = viewModel.uiState.value
            val entry = state.entries.firstOrNull { it.stableId == stableId } ?: return@handle
            openMarket(entry, state.selectedTopTab)
        }

        nsh.handle("market.bannerClick") { data, _ ->
            val map = data as? Map<*, *> ?: return@handle
            val bannerId = map["id"] as? String ?: return@handle
            val banner = viewModel.uiState.value.banners.firstOrNull { it.key == bannerId }
            if (banner != null) {
                openBanner(banner.actionUrl, banner.trackingKey, banner.placement, AnalyticsTracker.AdBannerSource.BACKGROUND)
            } else {
                val actionUrl = map["actionUrl"] as? String
                val trackingKey = (map["trackingKey"] as? String).orEmpty()
                val placement = (map["placement"] as? String).orEmpty()
                openBanner(actionUrl, trackingKey, placement, AnalyticsTracker.AdBannerSource.BACKGROUND)
            }
        }

        nsh.handle("market.bannerAction") { data, _ ->
            val map = data as? Map<*, *> ?: return@handle
            val bannerId = map["bannerId"] as? String
            val actionUrl = map["actionUrl"] as? String
            val banner = bannerId?.let { id -> viewModel.uiState.value.banners.firstOrNull { it.key == id } }
            val trackingKey = banner?.trackingKey ?: (map["trackingKey"] as? String).orEmpty()
            val placement = banner?.placement ?: (map["placement"] as? String).orEmpty()
            openBanner(actionUrl, trackingKey, placement, AnalyticsTracker.AdBannerSource.BUTTON)
        }

        nsh.handle("market.bannerClose") { data, _ ->
            val map = data as? Map<*, *> ?: return@handle
            val bannerId = map["id"] as? String ?: return@handle
            val banner = viewModel.uiState.value.banners.firstOrNull { it.key == bannerId } ?: return@handle
            viewModel.closeBanner(banner)
        }

        nsh.handle("market.refresh") { _, _ ->
            viewModel.refreshNow()
        }
    }

    private fun syncBottomInset() {
        val mainActivity = activity as? MainActivity ?: return
        val insetPx = mainActivity.homeContentInset
        if (insetPx != lastHomeInsetPx) {
            lastHomeInsetPx = insetPx
            nshView?.setAdditionalSafeAreaInsets(0, 0, 0, insetPx)
        }
    }

    private fun sendHostTheme() {
        val ctx = context ?: return
        val quoteColorReversed =
            ctx.defaultSharedPreferences.getBoolean(Constants.Account.PREF_QUOTE_COLOR, false)
        nshView?.send(
            "market.theme",
            mapOf(
                "scheme" to if (ctx.isNightMode()) "dark" else "light",
                "quoteColorReversed" to quoteColorReversed,
            ),
        )
    }

    private fun scheduleMarketStateSync(
        state: MarketPageUiState,
        force: Boolean,
    ) {
        if (!isAdded || view == null) return
        forceSendJob?.cancel()
        forceSendJob =
            viewLifecycleOwner.lifecycleScope.launch {
                sendMarketStateAsync(state, force)
            }
    }

    private suspend fun sendMarketStateAsync(
        state: MarketPageUiState,
        force: Boolean,
    ) {
        val view = nshView ?: return
        val ctx = context ?: return
        val fiatSymbol = Fiats.getSymbol()
        val fiatRate = Fiats.getRate()
        val fiatKey = "$fiatSymbol:$fiatRate"
        if (!force && lastSentState === state && lastSentFiatKey == fiatKey) {
            return
        }
        val needStrings = !hasSentStrings
        val stringsPayload = if (needStrings) buildLocalizedStrings(ctx) else null
        val appContext = ctx.applicationContext
        val bannersByTabSnapshot = viewModel.visibleBannersByTab()
        val statePayload =
            withContext(Dispatchers.Default) {
                serializeState(appContext, state, bannersByTabSnapshot, fiatSymbol, fiatRate)
            }
        if (nshView !== view) return
        if (stringsPayload != null) {
            hasSentStrings = true
            view.send("market.strings", stringsPayload)
        }
        lastSentState = state
        lastSentFiatKey = fiatKey
        withContext(Dispatchers.Default) {
            view.send("market.state", statePayload)
        }
    }

    private fun buildLocalizedStrings(context: android.content.Context): Map<String, String> =
        mapOf(
            "topWatchlist" to context.getString(R.string.Watchlist),
            "topCrypto" to context.getString(R.string.Crypto),
            "topPerpetual" to context.getString(R.string.Perpetual),
            "topStock" to context.getString(R.string.market_stock),
            "topIndicator" to context.getString(R.string.Indicator),
            "subFavorite" to context.getString(R.string.Watchlist),
            "subTrending" to context.getString(R.string.Trending),
            "subStocks" to context.getString(R.string.Stocks),
            "subTopGainers" to context.getString(R.string.top_gainers),
            "subTopLosers" to context.getString(R.string.top_losers),
            "subAll" to context.getString(R.string.All),
            "subCrypto" to context.getString(R.string.Crypto),
            "subPerpetual" to context.getString(R.string.Perpetual),
            "subIndices" to context.getString(R.string.perps_category_indices),
            "subCommodities" to context.getString(R.string.perps_category_commodities),
            "subForex" to context.getString(R.string.perps_category_forex),
            "subMeme" to context.getString(R.string.perps_category_meme),
            "marketCap" to context.getString(R.string.Market_Cap),
            "vol" to context.getString(R.string.market_volume_short),
            "price" to context.getString(R.string.Price),
            "period24hShort" to context.getString(R.string.hours_count_short, 24),
            "period7dShort" to context.getString(R.string.days_count_short, 7),
            "period24hLong" to context.getString(R.string.hours_count_long, 24),
            "period7dLong" to context.getString(R.string.days_count_long, 7),
            "addToWatchlist" to context.getString(R.string.Add_to_Watchlist),
            "globalMarketCap" to context.getString(R.string.Global_Market_Cap),
            "volume24h" to context.getString(R.string.volume_24h),
            "bitcoinDominance" to context.getString(R.string.Bitcoin_Dominance),
            "other" to context.getString(R.string.OTHER),
            "networkError" to context.getString(R.string.Network_error),
            "watchlistEmpty" to context.getString(R.string.watchlist_empty),
            "noMarkets" to context.getString(R.string.No_Markets),
            "loading" to context.getString(R.string.Loading),
            "marketDisplay" to context.getString(R.string.market_display),
            "quoteColor" to context.getString(R.string.quote_color),
            "greenUpRedDown" to context.getString(R.string.green_up_red_down),
            "redUpGreenDown" to context.getString(R.string.red_up_green_down),
            "priceChange" to context.getString(R.string.Price_Change),
        )

    private fun serializeState(
        context: android.content.Context,
        state: MarketPageUiState,
        bannersByTab: Map<MarketTopTab, List<WalletHomeBanner>>,
        fiatSymbol: String,
        fiatRate: Double,
    ): Map<String, Any?> {
        val showMarketCap = state.showsMarketCapColumn
        val period = state.effectivePriceChangePeriod

        val selectedSubTabsMap =
            MarketTopTab.entries.associate { tab ->
                tab.name to state.selectedSubTabs[tab]?.name
            }

        val entriesList =
            state.entries.map { entry ->
                serializeEntry(
                    context = context,
                    entry = entry,
                    period = period,
                    showMarketCap = showMarketCap,
                    fiatSymbol = fiatSymbol,
                    fiatRate = fiatRate,
                )
            }

        val bannersList = state.banners.map(::serializeBanner)
        val bannersByTabMap =
            bannersByTab.entries.associate { (tab, list) ->
                tab.name to list.map(::serializeBanner)
            }
        val indicatorMap = state.indicator?.let { serializeIndicator(it, fiatSymbol, fiatRate) }

        return mapOf(
            "mode" to "host",
            "selectedTopTab" to state.selectedTopTab.name,
            "selectedSubTabs" to selectedSubTabsMap,
            "entries" to entriesList,
            "banners" to bannersList,
            "bannersByTab" to bannersByTabMap,
            "displaySettings" to
                mapOf(
                    "quoteColorReversed" to state.displaySettings.quoteColorReversed,
                    "priceChangePeriod" to state.displaySettings.priceChangePeriod.name,
                ),
            "sortState" to
                mapOf(
                    "column" to state.sortState.column?.name,
                    "direction" to state.sortState.direction.name,
                ),
            "indicator" to indicatorMap,
            "isLoading" to state.isLoading,
            "hasLoadedLocalData" to state.hasLoadedLocalData,
            "hasError" to state.hasError,
            "isShowingRecommendations" to state.isShowingRecommendations,
            "isAddingRecommendations" to state.isAddingRecommendations,
        )
    }

    private fun serializeEntry(
        context: android.content.Context,
        entry: MarketListEntry,
        period: MarketPriceChangePeriod,
        showMarketCap: Boolean,
        fiatSymbol: String,
        fiatRate: Double,
    ): Map<String, Any?> =
        when (entry) {
            is MarketListEntry.Spot -> {
                val market = entry.market
                val change = market.changePercent(period)
                val change24h = market.priceChangePercentage24H.toBigDecimalOrNull()?.toDouble()
                val change7d = market.priceChangePercentage7D.toBigDecimalOrNull()?.toDouble()
                val formattedMarketCap = formatSpotFiatCompact(market.marketCap, fiatSymbol, fiatRate)
                val formattedVolume = formatSpotFiatCompact(market.totalVolume, fiatSymbol, fiatRate)
                val subtitleText =
                    if (showMarketCap) {
                        formattedMarketCap
                    } else {
                        context.getString(R.string.volume_label, formattedVolume)
                    }
                val sparklineUrl = market.sparkline(period).takeIf { it.isNotBlank() }
                val sparklineCacheKey =
                    sparklineUrl?.let {
                        marketSparklineCacheKey(market.coinId, period, market.updatedAt)
                    }
                mapOf(
                    "kind" to "spot",
                    "stableId" to entry.stableId,
                    "favoriteId" to entry.favoriteId,
                    "symbol" to market.symbol,
                    "name" to market.name,
                    "iconUrl" to market.iconUrl.takeIf { it.isNotBlank() },
                    "isFavored" to entry.isFavored,
                    "priceText" to formatMarketListPrice(market.currentPrice, fiatSymbol, fiatRate),
                    "priceValue" to (market.currentPrice.toDoubleOrNull() ?: 0.0),
                    "volumeText" to formattedVolume,
                    "volumeValue" to (market.totalVolume.toDoubleOrNull() ?: 0.0),
                    "marketCapText" to formattedMarketCap,
                    "marketCapValue" to (market.marketCap.toDoubleOrNull() ?: 0.0),
                    "marketCapRank" to market.marketCapRank.ifBlank { "-" },
                    "subtitleText" to subtitleText,
                    "recommendationSubtitle" to formattedMarketCap,
                    "change24h" to change24h,
                    "change7d" to change7d,
                    "changeText" to (change?.let(::formatPercent) ?: "--"),
                    "sparklineUrl" to sparklineUrl,
                    "sparklineCacheKey" to sparklineCacheKey,
                    "spotType" to entry.type.name,
                )
            }

            is MarketListEntry.Perpetual -> {
                val market = entry.market
                val change = market.changePercentValue()
                val compactVolume =
                    runCatching { BigDecimal(market.volume).numberFormatCompact() }.getOrDefault(market.volume)
                val changeText = change?.let(::formatPercent) ?: "--"
                mapOf(
                    "kind" to "perpetual",
                    "stableId" to entry.stableId,
                    "favoriteId" to entry.favoriteId,
                    "symbol" to market.tokenSymbol,
                    "name" to market.displaySymbol,
                    "iconUrl" to market.iconUrl.takeIf { it.isNotBlank() },
                    "isFavored" to entry.isFavored,
                    "priceText" to formatPerpsMarketListPrice(market.last),
                    "priceValue" to (market.last.toDoubleOrNull() ?: 0.0),
                    "volumeText" to compactVolume,
                    "volumeValue" to (market.volume.toDoubleOrNull() ?: 0.0),
                    "subtitleText" to context.getString(R.string.volume_label, compactVolume),
                    "recommendationSubtitle" to changeText,
                    "change24h" to change?.toDouble(),
                    "changeText" to changeText,
                    "leverage" to market.leverage,
                )
            }
        }

    private fun serializeBanner(banner: WalletHomeBanner): Map<String, Any?> {
        val action =
            banner.visibleActions.firstOrNull()?.let { a ->
                mapOf(
                    "id" to a.action,
                    "label" to a.label,
                    "actionUrl" to a.action,
                )
            }
        return mapOf(
            "id" to banner.key,
            "placement" to banner.placement,
            "title" to banner.title,
            "subtitle" to banner.description,
            "iconUrl" to banner.iconUrl.takeIf { it.isNotBlank() },
            "trackingKey" to banner.trackingKey,
            "actionUrl" to banner.actionUrl?.takeIf { it.isNotBlank() },
            "action" to action,
            "canClose" to true,
        )
    }

    private fun serializeIndicator(
        indicator: GlobalMarket,
        fiatSymbol: String,
        fiatRate: Double,
    ): Map<String, Any?> {
        val capChange = indicator.marketCapChangePercentage.toBigDecimalOrNull()
        val volChange = indicator.volumeChangePercentage.toBigDecimalOrNull()
        val dominance =
            indicator.dominancePercentage
                .toBigDecimalOrNull()
                ?.coerceIn(BigDecimal.ZERO, BigDecimal(100))
        val btcPercent = dominance?.toDouble() ?: 0.0
        val otherPercent = (100.0 - btcPercent).coerceAtLeast(0.0)
        return mapOf(
            "marketCapText" to formatSpotFiatCompact(indicator.marketCap, fiatSymbol, fiatRate),
            "marketCapChangePercent" to capChange?.toDouble(),
            "marketCapChangeText" to (capChange?.let(::formatPercent) ?: "--"),
            "volume24hText" to formatSpotFiatCompact(indicator.volume, fiatSymbol, fiatRate),
            "volume24hChangePercent" to volChange?.toDouble(),
            "volume24hChangeText" to (volChange?.let(::formatPercent) ?: "--"),
            "btcDominancePercent" to btcPercent,
            "btcDominanceText" to "${dominance?.numberFormat2() ?: indicator.dominancePercentage}%",
            "otherDominanceText" to "${BigDecimal.valueOf(otherPercent).numberFormat2()}%",
        )
    }

    private fun formatSpotFiatCompact(
        value: String,
        fiatSymbol: String,
        fiatRate: Double,
    ): String =
        runCatching {
            "$fiatSymbol${BigDecimal(value).multiply(BigDecimal(fiatRate)).numberFormatCompact()}"
        }.getOrDefault(value)

    private fun formatPercent(change: BigDecimal): String {
        val prefix = if (change > BigDecimal.ZERO) "+" else ""
        return "$prefix${change.numberFormat2()}%"
    }

    private fun openBanner(
        url: String?,
        trackingKey: String,
        placement: String,
        source: String,
    ) {
        if (url.isNullOrBlank()) return
        AnalyticsTracker.trackAdBanner(trackingKey, placement, source)
        openWalletHomeBannerAction(url, TradeSource.MARKET_BANNER, AnalyticsTracker.PerpsSource.MARKET_BANNER) {
            MainActivity.showWallet(requireContext(), buy = true, buySource = TradeSource.MARKET_BANNER)
        }
    }

    private fun showSearch() {
        activity?.addFragment(
            this,
            MarketSearchFragment(),
            MarketSearchFragment.TAG,
            id = R.id.internal_container,
        )
    }

    private fun showScan() {
        RxPermissions(requireActivity())
            .request(Manifest.permission.CAMERA)
            .autoDispose(stopScope)
            .subscribe { granted ->
                if (granted) {
                    (requireActivity() as? MainActivity)?.showCapture(true)
                } else {
                    context?.openPermissionSetting()
                }
            }
    }

    private fun openMarket(
        entry: MarketListEntry,
        sourceTab: MarketTopTab,
    ) {
        when (entry) {
            is MarketListEntry.Spot ->
                WalletActivity.showWithMarket(
                    requireActivity(),
                    entry.market,
                    Destination.Market,
                    if (sourceTab == MarketTopTab.WATCHLIST) {
                        AnalyticsTracker.MarketSource.MORE_FAVORITES
                    } else {
                        AnalyticsTracker.MarketSource.MORE_MARKET_CAP
                    },
                )

            is MarketListEntry.Perpetual ->
                PerpsActivity.showDetail(
                    context = requireContext(),
                    marketId = entry.market.marketId,
                    marketSymbol = entry.market.displaySymbol,
                    marketDisplaySymbol = entry.market.displaySymbol,
                    marketTokenSymbol = entry.market.tokenSymbol,
                    source = AnalyticsTracker.PerpsSource.MORE_EXPLORE,
                )
        }
    }
}
