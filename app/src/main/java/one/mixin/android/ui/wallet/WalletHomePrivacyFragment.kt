package one.mixin.android.ui.wallet

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.View.GONE
import android.view.View.VISIBLE
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.viewModels
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.asLiveData
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.switchMap
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import io.reactivex.android.schedulers.AndroidSchedulers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.Constants
import one.mixin.android.Constants.Account.PREF_HAS_USED_BUY
import one.mixin.android.Constants.Account.PREF_HAS_USED_SWAP
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.api.handleMixinResponse
import one.mixin.android.api.response.WalletHomeBanner
import one.mixin.android.api.response.WalletHomeBannerAction
import one.mixin.android.api.response.visibleWalletHomeBanners
import one.mixin.android.databinding.FragmentPrivacyWalletBinding
import one.mixin.android.databinding.ViewWalletFragmentHeaderBinding
import one.mixin.android.event.BadgeEvent
import one.mixin.android.event.QuoteColorEvent
import one.mixin.android.extension.addFragment
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.dp
import one.mixin.android.extension.dpToPx
import one.mixin.android.extension.isCompactWindow
import one.mixin.android.extension.mainThread
import one.mixin.android.extension.navTo
import one.mixin.android.extension.numberFormat2
import one.mixin.android.extension.numberFormat8
import one.mixin.android.extension.openAsUrlOrWeb
import one.mixin.android.extension.openCustomerService
import one.mixin.android.extension.openUrl
import one.mixin.android.extension.putBoolean
import one.mixin.android.job.MixinJobManager
import one.mixin.android.job.RefreshPerpsPositionsJob
import one.mixin.android.job.RefreshSnapshotsJob
import one.mixin.android.job.RefreshTokensJob
import one.mixin.android.job.SyncOutputJob
import one.mixin.android.session.Session
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.ui.common.NonMessengerUserBottomSheetDialogFragment
import one.mixin.android.ui.common.UserBottomSheetDialogFragment
import one.mixin.android.ui.common.recyclerview.HeaderAdapter
import one.mixin.android.ui.home.reminder.RecoveryReminderBottomSheetDialogFragment
import one.mixin.android.ui.home.bot.INTERNAL_REFERRAL_ID
import one.mixin.android.ui.home.inscription.CollectiblesFragment
import one.mixin.android.ui.home.inscription.InscriptionActivity
import one.mixin.android.ui.home.web3.trade.SwapActivity
import one.mixin.android.ui.home.web3.trade.TradeFragment
import one.mixin.android.ui.home.web3.trade.perps.PerpsActivity
import one.mixin.android.ui.home.web3.trade.perps.PerpetualViewModel
import one.mixin.android.ui.home.web3.trade.perps.topMoversPreview
import one.mixin.android.ui.wallet.home.WalletHomeBuilder
import one.mixin.android.ui.wallet.home.WalletHomeCallbacks
import one.mixin.android.ui.wallet.home.WalletHomeDataState
import one.mixin.android.ui.wallet.home.WalletHomeHolding
import one.mixin.android.ui.wallet.home.WalletHomePage
import one.mixin.android.ui.wallet.home.WalletHomePositionSummary
import one.mixin.android.ui.wallet.home.WalletHomeSection
import one.mixin.android.ui.wallet.home.WalletHomeState
import one.mixin.android.ui.wallet.home.WalletHomeBalanceHandoff
import one.mixin.android.ui.wallet.home.WalletHomeBalanceSnapshot
import one.mixin.android.ui.wallet.home.WalletHomeCashAccount
import one.mixin.android.ui.wallet.home.WalletHomeType
import one.mixin.android.ui.wallet.home.WalletHomeEarnAccount
import one.mixin.android.ui.wallet.home.calculateWalletHomeBtcTotal
import one.mixin.android.ui.wallet.home.calculateWalletHomeTodayPnl
import one.mixin.android.ui.wallet.home.calculateWalletHomeTokenFiat
import one.mixin.android.ui.wallet.home.calculateWalletHomeTotalFiat
import one.mixin.android.ui.wallet.home.formatWalletHomeBtcTotal
import one.mixin.android.ui.wallet.home.getWalletHomeBannerCache
import one.mixin.android.ui.wallet.home.getWalletHomeCashAccountCache
import one.mixin.android.ui.wallet.home.getWalletHomeCacheState
import one.mixin.android.ui.wallet.home.getLegacyWalletHomeCashAccountCache
import one.mixin.android.ui.wallet.home.mapBatchTickersPriceUsd
import one.mixin.android.ui.wallet.home.positionMarginUsdTotal
import one.mixin.android.ui.wallet.home.putWalletHomeBannerCache
import one.mixin.android.ui.wallet.home.putWalletHomeCashAccountCache
import one.mixin.android.ui.wallet.home.putWalletHomeCache
import one.mixin.android.ui.wallet.home.toWalletHomeCashAccount
import one.mixin.android.ui.wallet.home.toWalletHomePendingIndicator
import one.mixin.android.ui.wallet.home.walletHomeCashBalanceUsd
import one.mixin.android.ui.wallet.home.walletHomeCacheKey
import one.mixin.android.ui.wallet.home.withCashAccount
import one.mixin.android.ui.wallet.home.TODAY_PNL_DEBOUNCE_MS
import one.mixin.android.ui.wallet.home.TODAY_PNL_MIN_REFRESH_INTERVAL_MS
import one.mixin.android.ui.wallet.home.todayMidnightDateKey
import one.mixin.android.ui.wallet.home.walletHomeTodayPrices
import one.mixin.android.ui.wallet.home.withDynamicBanners
import one.mixin.android.ui.wallet.home.withEarnAccounts
import one.mixin.android.ui.wallet.home.toWalletHomeEarnAccounts
import one.mixin.android.ui.wallet.TokenListBottomSheetDialogFragment.Companion.TYPE_FROM_RECEIVE
import one.mixin.android.ui.wallet.TokenListBottomSheetDialogFragment.Companion.TYPE_FROM_SEND
import one.mixin.android.ui.wallet.adapter.WalletAssetAdapter
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.analytics.AnalyticsTracker.TradeSource
import one.mixin.android.util.analytics.AnalyticsTracker.TradeWallet
import one.mixin.android.util.reportException
import one.mixin.android.vo.Fiats
import one.mixin.android.vo.PendingDisplay
import one.mixin.android.vo.SnapshotItem
import one.mixin.android.vo.WalletHomeTokenSummary
import one.mixin.android.vo.notMessengerUser
import one.mixin.android.vo.safe.SafeCollectible
import one.mixin.android.vo.safe.TokenItem
import one.mixin.android.vo.safe.toSnapshot
import one.mixin.android.ui.web.WebActivity
import one.mixin.android.api.response.perps.PerpsMarket
import one.mixin.android.api.response.perps.PerpsPositionItem
import one.mixin.android.widget.PercentItemView
import one.mixin.android.widget.PercentView
import one.mixin.android.widget.calcPercent
import timber.log.Timber
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import kotlin.math.abs

@AndroidEntryPoint
class WalletHomePrivacyFragment : BaseFragment(R.layout.fragment_privacy_wallet), HeaderAdapter.OnItemListener {
    companion object {
        const val TAG = "WalletHomePrivacyFragment"
        private const val PERPS_POSITION_REFRESH_INTERVAL_MS = 3_000L

        fun newInstance(): WalletHomePrivacyFragment = WalletHomePrivacyFragment()
    }

    @Inject
    lateinit var jobManager: MixinJobManager

    private var _binding: FragmentPrivacyWalletBinding? = null
    private val binding get() = requireNotNull(_binding)
    private var _headBinding: ViewWalletFragmentHeaderBinding? = null

    private val walletViewModel by viewModels<WalletViewModel>()
    private var assets: List<TokenItem> = listOf()
    private var collectibles: List<SafeCollectible> = emptyList()
    private var tokenSummary = WalletHomeTokenSummary()
    private var midnightPricesUsd: Map<String, BigDecimal> = emptyMap()
    private var holdingsForTodayPnl: List<WalletHomeHolding> = emptyList()
    private var todayPnlDateKey: String? = null
    private var lastTodayPnlRefreshAtMs: Long = 0L
    private var todayPnlJob: Job? = null
    private var recentSnapshots: List<SnapshotItem> = emptyList()
    private var positions: List<PerpsPositionItem> = emptyList()
    private var topMovers: List<PerpsMarket> = emptyList()
    private var pendingDisplays: List<PendingDisplay> = emptyList()
    private var dynamicBanners: List<WalletHomeBanner> = emptyList()
    private var isDynamicBannerLoaded = false
    private var closedDynamicBannerIds: Set<String> = emptySet()
    private var walletHomeBannerRefreshJob: Job? = null
    private var walletHomeCacheJob: Job? = null
    private var perpsPositionsRefreshJob: Job? = null
    private var cachedCashAccountLoaded = false
    private var cachedCashAccountJob: Job? = null
    private var cashAccount: WalletHomeCashAccount? = null
    private var earnAccounts: List<WalletHomeEarnAccount> = emptyList()
    private var earnAssetIds: Set<String> = emptySet()
    private val assetsAdapter by lazy { WalletAssetAdapter(false) }
    private val perpetualViewModel by viewModels<PerpetualViewModel>()
    private var walletHomeDataState = WalletHomeDataState.EMPTY
    private val _homeState = MutableStateFlow(
        WalletHomeState(
            walletType = WalletHomeType.PRIVACY,
            isLoading = true,
            showImportSafetyFooter = false,
        )
    )
    private val _walletId = MutableLiveData<String>()
    private val positionsLiveData by lazy {
        _walletId.switchMap { walletId ->
            if (walletId.isNullOrEmpty()) {
                MutableLiveData<List<PerpsPositionItem>>(emptyList())
            } else {
                perpetualViewModel.observeOpenPositions(walletId).asLiveData()
            }
        }
    }
    private val marketsLiveData by lazy {
        perpetualViewModel.observeMarkets().asLiveData()
    }

    private var distance = 0
    private var snackBar: Snackbar? = null
    private var bitcoinPriceUsd: BigDecimal? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentPrivacyWalletBinding.inflate(inflater, container, false)
        val cacheKey = privacyWalletHomeCacheKey()
        defaultSharedPreferences.getWalletHomeCacheState(cacheKey)?.let {
            _homeState.value = it
            earnAccounts = it.earnAccounts
            walletHomeDataState = WalletHomeDataState.CACHE
            isLoading = false
        }
        loadLocalCashAccountCache(cacheKey)
        binding.compose.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        binding.compose.setContent {
            val homeState = _homeState.collectAsState().value
            WalletHomePage(
                state = homeState,
                callbacks = walletHomeCallbacks,
            )
        }
        return binding.root
    }

    @SuppressLint("NotifyDataSetChanged")
    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        Timber.e("onViewCreated called in WalletHomePrivacyFragment")
        walletViewModel.collectibles().observe(viewLifecycleOwner) {
            collectibles = it
            renderHome()
        }
        _walletId.value = Session.getAccountId().orEmpty()
        loadCachedCashAccount()
        refreshBitcoinPrice()
        refreshWalletHomeBanners()

        binding.apply {
            _headBinding =
                ViewWalletFragmentHeaderBinding.bind(layoutInflater.inflate(R.layout.view_wallet_fragment_header, coinsRv, false)).apply {
                    sendReceiveView.isVisible = true
                    sendReceiveView.enableBuy()
                    sendReceiveView.buy.setOnClickListener {
                        showBuy()
                    }
                    sendReceiveView.send.setOnClickListener {
                        if (
                            showRecoveryReminderForRiskAction {
                                TokenListBottomSheetDialogFragment.newInstance(TYPE_FROM_SEND)
                                    .setOnAssetClick {
                                        WalletActivity.navigateToWalletActivity(this@WalletHomePrivacyFragment.requireActivity(), it)
                                    }.setOnDepositClick {
                                        // do nothing
                                    }
                                    .showNow(parentFragmentManager, TokenListBottomSheetDialogFragment.TAG)
                            }
                        ) {
                            return@setOnClickListener
                        }
                        TokenListBottomSheetDialogFragment.newInstance(TYPE_FROM_SEND)
                            .setOnAssetClick {
                                WalletActivity.navigateToWalletActivity(this@WalletHomePrivacyFragment.requireActivity(), it)
                            }.setOnDepositClick {
                                // do nothing
                            }
                            .showNow(parentFragmentManager, TokenListBottomSheetDialogFragment.TAG)
                    }
                    sendReceiveView.receive.setOnClickListener {
                        if (showRecoveryReminderForRiskAction { showReceiveAssetList() }) return@setOnClickListener
                        showReceiveAssetList()
                    }
                    sendReceiveView.swap.setOnClickListener {
                        if (
                            showRecoveryReminderForRiskAction {
                                AnalyticsTracker.trackTradeStart(TradeWallet.MAIN, TradeSource.WALLET_HOME)
                                SwapActivity.show(
                                    requireActivity(),
                                    inMixin = true,
                                    entrySource = TradeSource.WALLET_HOME,
                                    entryType = AnalyticsTracker.SpotTradeType.SIMPLE,
                                )
                                defaultSharedPreferences.putBoolean(PREF_HAS_USED_SWAP, false)
                                RxBus.publish(BadgeEvent(PREF_HAS_USED_SWAP))
                                sendReceiveView.swapBadge.isVisible = false
                            }
                        ) {
                            return@setOnClickListener
                        }
                        AnalyticsTracker.trackTradeStart(TradeWallet.MAIN, TradeSource.WALLET_HOME)
                        SwapActivity.show(
                            requireActivity(),
                            inMixin = true,
                            entrySource = TradeSource.WALLET_HOME,
                            entryType = AnalyticsTracker.SpotTradeType.SIMPLE,
                        )
                        defaultSharedPreferences.putBoolean(PREF_HAS_USED_SWAP, false)
                        RxBus.publish(BadgeEvent(PREF_HAS_USED_SWAP))
                        sendReceiveView.swapBadge.isVisible = false
                    }
                }
            assetsAdapter.headerView = _headBinding!!.root
            coinsRv.itemAnimator = null
            coinsRv.setHasFixedSize(true)
            assetsAdapter.onItemListener = this@WalletHomePrivacyFragment

            coinsRv.adapter = assetsAdapter
            coinsRv.addOnScrollListener(
                object : RecyclerView.OnScrollListener() {
                    override fun onScrolled(
                        recyclerView: RecyclerView,
                        dx: Int,
                        dy: Int,
                    ) {
                        if (abs(distance) > 50.dp && snackBar?.isShown == true) {
                            snackBar?.dismiss()
                            distance = 0
                        }
                        distance += dy
                    }
                },
            )
        }

        walletViewModel.walletHomeAssetItemsNotHiddenLimit(WalletHomeSection.PREVIEW_LIMIT).observe(viewLifecycleOwner) {
            Timber.e("observe walletHomeAssetItemsNotHiddenLimit data size: ${it.size}")
            if (it.isEmpty()) {
                setEmpty()
                assets = emptyList()
                renderHome()
            } else {
                assets = it
                assetsAdapter.setAssetList(it)
                // Refresh the entire list when the fiat currency changes
                if (lastFiatCurrency != Session.getFiatCurrency()) {
                    lastFiatCurrency = Session.getFiatCurrency()
                    assetsAdapter.notifyDataSetChanged()
                }
                renderHome()
            }
        }

        walletViewModel.walletHomeTokenSummary().observe(viewLifecycleOwner) {
            tokenSummary = it
            refreshTodayPnl(debounceMs = TODAY_PNL_DEBOUNCE_MS)
            walletHomeDataState = WalletHomeDataState.DATABASE
            isLoading = false
            renderHome()
        }

        walletViewModel.recentSnapshotsLimit().observe(viewLifecycleOwner) {
            recentSnapshots = it.take(WalletHomeSection.MORE_DETECTION_LIMIT)
            renderHome()
        }

        marketsLiveData.observe(viewLifecycleOwner) {
            topMovers = it.topMoversPreview()
            renderHome()
        }

        positionsLiveData.observe(viewLifecycleOwner) {
            positions = it
            renderHome()
        }

        walletViewModel.getPendingDisplays().observe(viewLifecycleOwner) {
            pendingDisplays = it
            _headBinding?.apply {
                pendingView.isVisible = it.isNotEmpty()
                pendingView.updateTokens(it)
                pendingView.setOnClickListener { v ->
                    if (it.size == 1) {
                        lifecycleScope.launch {
                            val token = walletViewModel.simpleAssetItem(it[0].assetId) ?: return@launch
                            WalletActivity.showWithToken(requireActivity(), token, WalletActivity.Destination.Transactions)
                        }
                    } else {
                        WalletActivity.show(requireActivity(), WalletActivity.Destination.AllTransactions, true)
                    }
                }
            }
            renderHome()
        }

        RxBus.listen(QuoteColorEvent::class.java)
            .observeOn(AndroidSchedulers.mainThread())
            .autoDispose(destroyScope)
            .subscribe { _ ->
                assetsAdapter.notifyDataSetChanged()
                renderHome()
            }

        val swap = defaultSharedPreferences.getBoolean(PREF_HAS_USED_SWAP, true)
        _headBinding?.sendReceiveView?.swapBadge?.isVisible = swap
        val buy = defaultSharedPreferences.getBoolean(PREF_HAS_USED_BUY, true)
        _headBinding?.sendReceiveView?.buyBadge?.isVisible = buy

        renderHome()
    }

    private fun renderHome() {
        if (_binding == null) return
        if (todayPnlDateKey != null && todayPnlDateKey != todayMidnightDateKey()) {
            refreshTodayPnl()
        }
        if (assets.isNotEmpty() || recentSnapshots.isNotEmpty() || topMovers.isNotEmpty() || positions.isNotEmpty()) {
            isLoading = false
        }
        val state = buildHomeState()
        val renderedState = if (state.cards.isEmpty()) state.copy(isLoading = true) else state
        _homeState.value = renderedState
        renderHeaderTotals(renderedState)
    }

    private var isLoading = true

    private fun buildHomeState(): WalletHomeState {
        val fiatRate = Fiats.getRate().toBigDecimal()
        val tokenFiat = calculateWalletHomeTokenFiat(
            totalUsd = BigDecimal.valueOf(tokenSummary.totalUsd),
            fiatRate = fiatRate,
        )
        val currentCashAccount = cashAccount.takeIf {
            defaultSharedPreferences.getBoolean(Constants.Debug.SHOW_CASH_ACCOUNT, true)
        }
        val currentEarnAccounts = earnAccounts.takeIf {
            defaultSharedPreferences.getBoolean(Constants.Debug.SHOW_EARN_ACCOUNT, true)
        }.orEmpty()
        val earnUsd = earnAccounts.fold(BigDecimal.ZERO) { total, account ->
            total + account.balanceUsd
        }
        val totalFiat = calculateWalletHomeTotalFiat(
            tokenFiat = tokenFiat,
            positionUsd = positions.positionMarginUsdTotal(),
            fiatRate = fiatRate,
            cashUsd = walletHomeCashBalanceUsd(cashAccount),
            earnUsd = earnUsd,
        )
        val tokenBtc = calculateWalletHomeBtcTotal(
            tokenFiat = tokenFiat,
            tokenBtc = BigDecimal.valueOf(tokenSummary.totalBtc),
            bitcoinPriceUsd = homeBitcoinPriceUsd(),
            fiatRate = fiatRate,
        )
        val totalBtc = calculateWalletHomeBtcTotal(
            tokenFiat = totalFiat,
            tokenBtc = tokenBtc,
            bitcoinPriceUsd = homeBitcoinPriceUsd(),
            fiatRate = fiatRate,
        )
        val showAddWalletBanner = !defaultSharedPreferences.getBoolean(PREF_WALLET_HOME_ADD_WALLET_BANNER_CLOSED, false)
        val visibleDynamicBanners = dynamicBanners.visibleWalletHomeBanners(closedDynamicBannerIds)
        val showBanner = shouldShowWalletHomeBannerCard(
            showAddWalletBanner = showAddWalletBanner,
            isDynamicBannerLoaded = isDynamicBannerLoaded,
            hasVisibleDynamicBanners = visibleDynamicBanners.isNotEmpty(),
        )
        val showReferral = !defaultSharedPreferences.getBoolean(PREF_WALLET_HOME_REFERRAL_CLOSED, false)
        val cards = WalletHomeBuilder.build(
            walletType = WalletHomeType.PRIVACY,
            hasAssetValue = totalFiat > BigDecimal.ZERO,
            showBanner = showBanner,
            showReferral = showReferral,
            hasPositions = positions.isNotEmpty(),
            hasCashAccount = currentCashAccount != null,
            hasEarnAccount = currentEarnAccounts.isNotEmpty(),
            hasTopMovers = topMovers.isNotEmpty(),
            hasTransactions = recentSnapshots.isNotEmpty(),
            hasCollectibles = collectibles.isNotEmpty(),
            hasPendingIndicator = pendingDisplays.isNotEmpty(),
            isLoading = isLoading,
        )
        val state = WalletHomeState(
            walletType = WalletHomeType.PRIVACY,
            cards = cards,
            fiatTotal = totalFiat.numberFormat2(),
            tokenFiatTotal = tokenFiat.numberFormat2(),
            btcTotal = formatWalletHomeBtcTotal(totalBtc),
            todayPnl = calculateWalletHomeTodayPnl(
                holdings = holdingsForTodayPnl,
                midnightPricesUsd = midnightPricesUsd,
                fiatRate = fiatRate,
                fiatSymbol = Fiats.getSymbol(),
                stableUsd = positions.positionMarginUsdTotal() + walletHomeCashBalanceUsd(cashAccount) + earnUsd,
            ),
            fiatSymbol = Fiats.getSymbol(),
            privacyTokens = assets.take(WalletHomeSection.PREVIEW_LIMIT),
            collectibles = collectibles.take(WalletHomeSection.PREVIEW_LIMIT),
            totalCollectibleCount = collectibles.size,
            privacyTransactions = recentSnapshots.take(WalletHomeSection.PREVIEW_LIMIT),
            positions = positions.take(WalletHomeSection.PREVIEW_LIMIT),
            positionSummary = positions.toWalletHomePositionSummary(),
            cashAccount = currentCashAccount,
            earnAccounts = currentEarnAccounts,
            earnAssetIds = earnAssetIds,
            totalTokenCount = tokenSummary.tokenCount,
            totalTransactionCount = recentSnapshots.size,
            totalPositionCount = positions.size,
            isLoading = isLoading,
            topMovers = topMovers,
            allTokensHidden = tokenSummary.hasOnlyHiddenTokens(),
            pendingIndicator = pendingDisplays.toWalletHomePendingIndicator(),
            quoteColorReversed = defaultSharedPreferences.getBoolean(Constants.Account.PREF_QUOTE_COLOR, false),
            showAddWalletBanner = showAddWalletBanner,
            isDynamicBannerLoaded = isDynamicBannerLoaded,
            dynamicBanners = visibleDynamicBanners,
            showReferralBanner = showReferral,
            showBuyBadge = defaultSharedPreferences.getBoolean(PREF_HAS_USED_BUY, true),
            showSwapBadge = defaultSharedPreferences.getBoolean(PREF_HAS_USED_SWAP, true),
            showImportSafetyFooter = !isLoading,
        ).withEarnAccounts(currentEarnAccounts)
        if (walletHomeDataState == WalletHomeDataState.DATABASE) {
            val cacheState = state.copy(
                cashAccount = cashAccount,
                earnAccounts = earnAccounts,
            )
            walletHomeCacheJob?.cancel()
            walletHomeCacheJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                defaultSharedPreferences.putWalletHomeCache(
                    privacyWalletHomeCacheKey(),
                    cacheState,
                )
            }
        }
        return state
    }

    private fun renderHeaderTotals(state: WalletHomeState) {
        _headBinding?.apply {
            totalAsTv.text = state.btcTotal
            totalTv.text = state.fiatTotal
            symbol.text = state.fiatSymbol
        }
    }

    private fun refreshTodayPnl(
        onlyIfDateChanged: Boolean = false,
        debounceMs: Long = 0L,
    ) {
        if (view == null) return
        val now = Instant.now()
        val zoneId = ZoneId.systemDefault()
        val dateKey = todayMidnightDateKey(now, zoneId)
        val dateChanged = dateKey != todayPnlDateKey
        val elapsedMs = SystemClock.elapsedRealtime()
        if (onlyIfDateChanged && !dateChanged) {
            val hasMissingPrice = holdingsForTodayPnl.any { it.assetId !in midnightPricesUsd }
            if (!hasMissingPrice || elapsedMs - lastTodayPnlRefreshAtMs < TODAY_PNL_MIN_REFRESH_INTERVAL_MS) return
        }
        val effectiveDebounceMs = if (dateChanged || todayPnlDateKey == null) 0L else debounceMs
        if (dateChanged) {
            todayPnlDateKey = dateKey
            lastTodayPnlRefreshAtMs = 0L
            if (midnightPricesUsd.isNotEmpty()) {
                midnightPricesUsd = emptyMap()
                renderHome()
            }
        }
        lastTodayPnlRefreshAtMs = elapsedMs
        todayPnlJob?.cancel()
        todayPnlJob = viewLifecycleOwner.lifecycleScope.launch {
            if (effectiveDebounceMs > 0L) delay(effectiveDebounceMs)
            Timber.d("TodayPnl privacy refresh dateKey=%s onlyIfDateChanged=%s", dateKey, onlyIfDateChanged)
            walletHomeTodayPrices(
                prefs = defaultSharedPreferences,
                now = now,
                zoneId = zoneId,
                loadHoldings = {
                    walletViewModel.allAssetItems().mapNotNull { token ->
                        if (token.hidden == true) null else WalletHomeHolding.from(token.assetId, token.balance, token.priceUsd)
                    }
                },
                fetchTickersPriceUsd = { ids, offset ->
                    val response = walletViewModel.tickers(ids, offset)
                    if (response.isSuccess) mapBatchTickersPriceUsd(ids, response.data) else emptyMap()
                },
            ).collect { (holdings, prices) ->
                if (dateKey != todayMidnightDateKey()) {
                    refreshTodayPnl()
                } else {
                    holdingsForTodayPnl = holdings
                    midnightPricesUsd = prices
                    renderHome()
                }
            }
        }
    }

    private fun refreshBitcoinPrice() {
        lifecycleScope.launch {
            bitcoinPriceUsd = walletViewModel.findOrSyncAsset(Constants.ChainId.BITCOIN_CHAIN_ID)
                ?.priceUsd
                ?.toBigDecimalOrNull()
                ?.takeIf { it > BigDecimal.ZERO }
            renderHome()
        }
    }

    private fun refreshCashAccount() {
        lifecycleScope.launch {
            runCatching {
                walletViewModel.cashAccount()
            }.onSuccess { response ->
                if (response.isSuccess) {
                    response.data.toWalletHomeCashAccount()?.let {
                        applyCashAccount(it)
                    }
                } else {
                    Timber.w("Fetch cash account failed code=%s message=%s", response.errorCode, response.errorDescription)
                }
            }.onFailure {
                Timber.w(it, "Fetch cash account failed")
            }
        }
    }

    private fun refreshEarnAccounts() {
        lifecycleScope.launch {
            runCatching {
                walletViewModel.earnAccounts()
            }.onSuccess { response ->
                if (response.isSuccess) {
                    earnAssetIds = response.data.orEmpty().map { it.assetId }.toSet()
                    val products = response.data.orEmpty()
                    val assetItems = products
                        .map { it.assetId }
                        .distinct()
                        .mapNotNull { assetId ->
                            walletViewModel.findOrSyncAsset(assetId)?.let { assetId to it }
                        }
                        .toMap()
                    applyEarnAccounts(products.toWalletHomeEarnAccounts(assetItems))
                } else {
                    Timber.w(
                        "Fetch earn accounts failed code=%s message=%s",
                        response.errorCode,
                        response.errorDescription,
                    )
                }
            }.onFailure {
                Timber.w(it, "Fetch earn accounts failed")
            }
        }
    }

    private fun loadCachedCashAccount() {
        if (cachedCashAccountLoaded || cachedCashAccountJob?.isActive == true) return
        cachedCashAccountJob = lifecycleScope.launch {
            applyCachedCashAccount()
        }
    }

    private suspend fun applyCachedCashAccount() {
        runCatching {
            walletViewModel.cachedCashAccount()
        }.onSuccess { account ->
            cachedCashAccountLoaded = true
            account.toWalletHomeCashAccount()?.let {
                applyCashAccount(it)
            }
        }.onFailure {
            Timber.w(it, "Read cached cash account failed")
        }
    }

    private fun loadLocalCashAccountCache(cacheKey: String) {
        val cachedCashAccount = defaultSharedPreferences.getWalletHomeCashAccountCache(cacheKey)
            ?: defaultSharedPreferences.getLegacyWalletHomeCashAccountCache(cacheKey)
        cachedCashAccount?.let(::applyCashAccount)
    }

    private fun applyCashAccount(account: WalletHomeCashAccount) {
        cashAccount = account
        defaultSharedPreferences.putWalletHomeCashAccountCache(privacyWalletHomeCacheKey(), account)
        _homeState.value = _homeState.value.withCashAccount(account)
        renderHome()
    }

    private fun applyEarnAccounts(accounts: List<WalletHomeEarnAccount>) {
        earnAccounts = accounts
        _homeState.value = _homeState.value.withEarnAccounts(accounts)
        renderHome()
    }

    private fun homeBitcoinPriceUsd(): BigDecimal? =
        tokenSummary.bitcoinPriceUsd
            ?.toBigDecimalOrNull()
            ?.takeIf { it > BigDecimal.ZERO }
            ?: bitcoinPriceUsd

    fun refreshWalletHomeBanners() {
        walletHomeBannerRefreshJob?.cancel()
        if (!isAdded) return
        walletHomeBannerRefreshJob = lifecycleScope.launch {
            applyCachedWalletHomeBanners(privacyWalletHomeCacheKey())
            val remoteBanners = try {
                walletViewModel.walletHomeBanners()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Timber.w(t, "Fetch wallet home banners failed")
                null
            } ?: return@launch
            defaultSharedPreferences.putWalletHomeBannerCache(privacyWalletHomeCacheKey(), remoteBanners)
            runCatching {
                syncClosedDynamicBannerIds()
            }.onFailure {
                Timber.w(it, "Sync wallet home banner closed ids failed")
            }
            updateDynamicBanners(remoteBanners)
        }
    }

    private suspend fun applyCachedWalletHomeBanners(cacheKey: String) {
        val cachedBanners = defaultSharedPreferences.getWalletHomeBannerCache(cacheKey) ?: return
        updateDynamicBanners(cachedBanners)
        runCatching {
            syncClosedDynamicBannerIds()
        }.onFailure {
            Timber.w(it, "Sync cached wallet home banner closed ids failed")
        }
        updateDynamicBanners(cachedBanners)
    }

    private fun updateDynamicBanners(banners: List<WalletHomeBanner>) {
        dynamicBanners = banners
        isDynamicBannerLoaded = true
        _homeState.value = _homeState.value.withDynamicBanners(
            dynamicBanners = banners.visibleWalletHomeBanners(closedDynamicBannerIds),
            showAddWalletBanner = !defaultSharedPreferences.getBoolean(
                PREF_WALLET_HOME_ADD_WALLET_BANNER_CLOSED,
                false,
            ),
        )
        renderHome()
    }

    private suspend fun syncClosedDynamicBannerIds() {
        val savedIds = findWalletHomeDynamicBannerClosedIds()
        closedDynamicBannerIds = closedDynamicBannerIds + savedIds
    }

    private fun privacyWalletHomeCacheKey(): String =
        walletHomeCacheKey(WalletHomeType.PRIVACY, Session.getAccountId().orEmpty())

    private fun List<PerpsPositionItem>.toWalletHomePositionSummary(): WalletHomePositionSummary? {
        if (isEmpty()) return null
        val totalMargin = positionMarginUsdTotal()
        val totalPnl = fold(BigDecimal.ZERO) { total, position ->
            total + (position.unrealizedPnl?.toBigDecimalOrNull() ?: BigDecimal.ZERO)
        }
        val isProfit = when {
            totalPnl > BigDecimal.ZERO -> true
            totalPnl < BigDecimal.ZERO -> false
            else -> null
        }
        val absPnlText = "\$${totalPnl.abs().numberFormat2()}"
        return WalletHomePositionSummary(
            valueText = "\$${totalMargin.abs().numberFormat2()}",
            pnlText = when {
                totalPnl > BigDecimal.ZERO -> "+$absPnlText"
                totalPnl < BigDecimal.ZERO -> "-$absPnlText"
                else -> absPnlText
            },
            isProfit = isProfit,
        )
    }

    private val walletHomeCallbacks = object : WalletHomeCallbacks {
        override fun onAddWalletClicked() {
            AddWalletBottomSheetDialogFragment.show(this@WalletHomePrivacyFragment)
        }

        override fun onBannerClosed() {
            defaultSharedPreferences.putBoolean(PREF_WALLET_HOME_ADD_WALLET_BANNER_CLOSED, true)
            renderHome()
        }

        override fun onDynamicBannerClicked(banner: WalletHomeBanner) {
            AnalyticsTracker.trackAdBanner(
                banner.trackingKey,
                banner.placement,
                AnalyticsTracker.AdBannerSource.BACKGROUND,
            )
            banner.actionUrl
                ?.takeIf { it.isNotBlank() }
                ?.let { openWalletHomeBannerAction(it, TradeSource.WALLET_HOME, AnalyticsTracker.PerpsSource.WALLET_HOME, ::showBuy) }
        }

        override fun onDynamicBannerActionClicked(banner: WalletHomeBanner, action: WalletHomeBannerAction) {
            AnalyticsTracker.trackAdBanner(
                banner.trackingKey,
                banner.placement,
                AnalyticsTracker.AdBannerSource.BUTTON,
            )
            action.action
                .takeIf { it.isNotBlank() }
                ?.let { openWalletHomeBannerAction(it, TradeSource.WALLET_HOME, AnalyticsTracker.PerpsSource.WALLET_HOME, ::showBuy) }
        }

        override fun onDynamicBannerClosed(banner: WalletHomeBanner) {
            closedDynamicBannerIds = closedDynamicBannerIds + banner.key
            updateDynamicBanners(dynamicBanners)
            lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    updateWalletHomeDynamicBannerClosedIds(setOf(banner.key))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Save closed wallet banner failed")
                }
            }
        }

        override fun onReferralClicked() {
            lifecycleScope.launch {
                walletViewModel.findOrSyncApp(INTERNAL_REFERRAL_ID)?.let { app ->
                    WebActivity.show(requireActivity(), url = app.homeUri, app = app, conversationId = null)
                }
            }
        }

        override fun onReferralClosed() {
            defaultSharedPreferences.putBoolean(PREF_WALLET_HOME_REFERRAL_CLOSED, true)
            renderHome()
        }

        override fun onCashClicked() {
            openCashHome()
        }

        override fun onEarnAccountClicked() {
            openEarnHome()
        }

        override fun onSupportClicked() {
            openCustomerService()
        }

        override fun onHelpCenterClicked() {
            context?.openUrl(getString(R.string.wallet_home_help_center_url))
        }

        override fun onBuyClicked() {
            showBuy()
        }

        override fun onReceiveClicked() {
            _headBinding?.sendReceiveView?.receive?.performClick()
        }

        override fun onSendClicked() {
            _headBinding?.sendReceiveView?.send?.performClick()
        }

        override fun onSwapClicked() {
            _headBinding?.sendReceiveView?.swap?.performClick()
            renderHome()
        }

        override fun onPendingIndicatorClicked() {
            if (pendingDisplays.size == 1) {
                lifecycleScope.launch {
                    val token = walletViewModel.simpleAssetItem(pendingDisplays[0].assetId) ?: return@launch
                    WalletActivity.showWithToken(requireActivity(), token, WalletActivity.Destination.Transactions)
                }
            } else if (pendingDisplays.size > 1) {
                WalletActivity.show(requireActivity(), WalletActivity.Destination.AllTransactions, true)
            }
        }

        override fun onWatchIndicatorClicked() = Unit

        override fun onImportKeyClicked() = Unit

        override fun onImportKeyLearnMoreClicked() = Unit

        override fun onViewMoreCollectiblesClicked() {
            navTo(CollectiblesFragment.newInstance(), CollectiblesFragment.TAG)
            defaultSharedPreferences.putBoolean(Constants.Account.PREF_HAS_USED_MARKET, false)
            RxBus.publish(BadgeEvent(Constants.Account.PREF_HAS_USED_MARKET))
        }

        override fun onCollectibleClicked(inscriptionHash: String) {
            InscriptionActivity.show(requireContext(), inscriptionHash)
        }

        override fun onViewMoreTokensClicked() {
            val state = _homeState.value
            val snapshot = WalletHomeBalanceSnapshot(
                fiatTotal = state.tokenFiatTotal ?: state.fiatTotal,
                tokenFiatTotal = state.tokenFiatTotal,
                btcTotal = state.btcTotal,
                fiatSymbol = state.fiatSymbol,
                totalTokenCount = state.totalTokenCount,
            )
            WalletHomeBalanceHandoff.savePrivacyBalance(snapshot)
            WalletActivity.show(requireActivity(), WalletActivity.Destination.AllTokens)
        }

        override fun onAllTokensBackClicked() = Unit

        override fun onViewMoreTransactionsClicked() {
            WalletActivity.show(requireActivity(), WalletActivity.Destination.AllTransactions)
        }

        override fun onViewMorePositionsClicked() {
            AnalyticsTracker.trackTradeStart(TradeWallet.MAIN, TradeSource.WALLET_HOME)
            SwapActivity.show(
                requireActivity(),
                inMixin = true,
                entrySource = TradeSource.WALLET_HOME,
                entryType = AnalyticsTracker.SpotTradeType.SIMPLE,
                initialTab = TradeFragment.TAB_PERPETUAL,
            )
        }

        override fun onTokenClicked(index: Int) {
            assets.getOrNull(index)?.let {
                WalletActivity.showWithToken(requireActivity(), it, WalletActivity.Destination.Transactions)
            }
        }

        override fun onTransactionClicked(index: Int) {
            val snapshot = recentSnapshots.getOrNull(index) ?: return
            lifecycleScope.launch {
                val asset = walletViewModel.simpleAssetItem(snapshot.assetId) ?: return@launch
                if (!isAdded) return@launch
                activity?.addFragment(
                    this@WalletHomePrivacyFragment,
                    TransactionFragment.newInstance(snapshot, asset),
                    TransactionFragment.TAG,
                )
            }
        }

        override fun onTransactionUserClicked(userId: String) {
            lifecycleScope.launch {
                val user =
                    withContext(Dispatchers.IO) {
                        walletViewModel.getUser(userId)
                    } ?: return@launch
                if (user.notMessengerUser()) {
                    NonMessengerUserBottomSheetDialogFragment.newInstance(user)
                        .showNow(parentFragmentManager, NonMessengerUserBottomSheetDialogFragment.TAG)
                } else {
                    val f = UserBottomSheetDialogFragment.newInstance(user)
                    f?.show(parentFragmentManager, UserBottomSheetDialogFragment.TAG)
                }
            }
        }

        override fun onPositionClicked(index: Int) {
            val position = positions.getOrNull(index) ?: return
            lifecycleScope.launch {
                val market = perpetualViewModel.getMarketFromDb(position.marketId)
                val activity = activity ?: return@launch
                PerpsActivity.showDetail(
                    activity,
                    position.marketId,
                    market?.displaySymbol ?: position.displaySymbol.orEmpty(),
                    market?.displaySymbol ?: position.displaySymbol.orEmpty(),
                    market?.tokenSymbol ?: position.tokenSymbol.orEmpty(),
                    AnalyticsTracker.PerpsSource.WALLET_HOME,
                )
            }
        }

        override fun onTopMoverClicked(index: Int) {
            topMovers.getOrNull(index)?.let(::onTopMoverMarketClicked) ?: onViewMoreTopMoversClicked()
        }

        override fun onTopMoverMarketClicked(market: PerpsMarket) {
            PerpsActivity.showDetail(
                requireActivity(),
                market.marketId,
                market.displaySymbol,
                market.displaySymbol,
                market.tokenSymbol,
                AnalyticsTracker.PerpsSource.PERPS_HOME_LIST,
            )
        }

        override fun onViewMoreTopMoversClicked() {
            AnalyticsTracker.trackTradeStart(TradeWallet.MAIN, TradeSource.WALLET_HOME)
            SwapActivity.show(
                requireActivity(),
                inMixin = true,
                entrySource = TradeSource.WALLET_HOME,
                initialTab = TradeFragment.TAB_PERPETUAL,
            )
        }
    }

    private fun showAddWalletDialog() {
        AddWalletBottomSheetDialogFragment.newInstance().showNow(parentFragmentManager, AddWalletBottomSheetDialogFragment.TAG)
    }

    private fun showBuy() {
        defaultSharedPreferences.putBoolean(PREF_HAS_USED_BUY, false)
        RxBus.publish(BadgeEvent(PREF_HAS_USED_BUY))
        _headBinding?.sendReceiveView?.buyBadge?.isVisible = false
        renderHome()
        WalletActivity.showBuy(requireActivity(), false, null, null)
    }

    private fun openCashHome() {
        "${Constants.Scheme.APPS}/${Constants.MIXIN_CASH_USER_ID}?page=add-cash-ban"
            .openAsUrlOrWeb(requireActivity(), null, parentFragmentManager, lifecycleScope)
    }

    private fun openEarnHome() {
        "${Constants.Scheme.APPS}/${Constants.MIXIN_EARN_USER_ID}?action=open"
            .openAsUrlOrWeb(requireActivity(), null, parentFragmentManager, lifecycleScope)
    }

    override fun onResume() {
        super.onResume()
        refreshTodayPnl(onlyIfDateChanged = true)
        renderHome()
        _walletId.value = Session.getAccountId().orEmpty()
        startPerpsPositionsRefresh()
        jobManager.addJobInBackground(RefreshTokensJob())
        jobManager.addJobInBackground(RefreshSnapshotsJob())
        jobManager.addJobInBackground(SyncOutputJob())
        perpetualViewModel.loadMarkets(
            onSuccess = { },
            onError = { error -> Timber.e(error) },
        )
        refreshAllPendingDeposit()
        if (!isHidden) {
            refreshCashAccount()
            refreshEarnAccounts()
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) {
            refreshTodayPnl(onlyIfDateChanged = true)
            if (requireContext().isCompactWindow()) {
                _walletId.value = Session.getAccountId().orEmpty()
                startPerpsPositionsRefresh()
                jobManager.addJobInBackground(RefreshTokensJob())
                jobManager.addJobInBackground(RefreshSnapshotsJob())
                jobManager.addJobInBackground(SyncOutputJob())
                refreshAllPendingDeposit()
                refreshCashAccount()
                refreshEarnAccounts()
            }
            refreshWalletHomeBanners()
        } else {
            stopPerpsPositionsRefresh()
        }
    }

    fun update() {
        refreshTodayPnl(onlyIfDateChanged = true)
        _walletId.value = Session.getAccountId().orEmpty()
        startPerpsPositionsRefresh()
    }

    fun stopUpdate() {
        stopPerpsPositionsRefresh()
    }

    private fun startPerpsPositionsRefresh() {
        val walletId = Session.getAccountId().orEmpty()
        if (walletId.isBlank() || !isResumed || isHidden) {
            stopPerpsPositionsRefresh()
            return
        }
        if (perpsPositionsRefreshJob?.isActive == true) return
        perpsPositionsRefreshJob = lifecycleScope.launch {
            while (isActive) {
                jobManager.addJobInBackground(RefreshPerpsPositionsJob(walletId))
                delay(PERPS_POSITION_REFRESH_INTERVAL_MS)
            }
        }
    }

    private fun stopPerpsPositionsRefresh() {
        perpsPositionsRefreshJob?.cancel()
        perpsPositionsRefreshJob = null
    }

    private fun refreshAllPendingDeposit() =
        lifecycleScope.launch {
            handleMixinResponse(
                invokeNetwork = { walletViewModel.allPendingDeposit() },
                exceptionBlock = { e ->
                    reportException(e)
                    false
                },
                successBlock = {
                    val pendingDeposits = it.data ?: emptyList()
                    val destinationTags = walletViewModel.findDepositEntryDestinations()
                    pendingDeposits
                        .filter { pd ->
                            destinationTags.any { dt ->
                                dt.destination == pd.destination && (dt.tag.isNullOrBlank() || dt.tag == pd.tag)
                            }
                        }
                        .map { pd -> pd.toSnapshot() }.let { snapshots ->
                            // If there are no pending deposit snapshots belonging to the current user, clear all pending deposits
                            if (snapshots.isEmpty()) {
                                walletViewModel.clearAllPendingDeposits()
                                return@let
                            }
                            lifecycleScope.launch {
                                snapshots.map { it.assetId }.distinct().forEach {
                                    walletViewModel.findOrSyncAsset(it)
                                }
                                walletViewModel.insertPendingDeposit(snapshots)
                            }
                        }
                },
            )
        }

    private var lastFiatCurrency :String? = null

    override fun onStop() {
        super.onStop()
        snackBar?.dismiss()
    }

    override fun onPause() {
        stopPerpsPositionsRefresh()
        super.onPause()
    }

    override fun onDestroyView() {
        walletHomeBannerRefreshJob?.cancel()
        walletHomeBannerRefreshJob = null
        stopPerpsPositionsRefresh()
        assetsAdapter.headerView = null
        assetsAdapter.onItemListener = null
        _binding = null
        _headBinding = null
        super.onDestroyView()
    }

    private fun renderPie(
        assets: List<TokenItem>,
        bitcoin: TokenItem?,
    ) {
        var totalBTC = BigDecimal.ZERO
        var totalFiat = BigDecimal.ZERO
        assets.map {
            totalFiat = totalFiat.add(it.fiat())
            if (bitcoin == null) {
                totalBTC = totalBTC.add(it.btc())
            }
        }
        if (bitcoin != null) {
            totalBTC =
                totalFiat.divide(BigDecimal(Fiats.getRate()), 16, RoundingMode.HALF_UP)
                    .divide(BigDecimal(bitcoin.priceUsd), 16, RoundingMode.HALF_UP)
        }
        _headBinding?.apply {
            totalAsTv.text =
                try {
                    if (totalBTC.numberFormat8().toFloat() == 0f) {
                        "0.00"
                    } else {
                        totalBTC.numberFormat8()
                    }
                } catch (ignored: NumberFormatException) {
                    totalBTC.numberFormat8()
                }
            totalTv.text =
                try {
                    if (totalFiat.numberFormat2().toFloat() == 0f) {
                        "0.00"
                    } else {
                        totalFiat.numberFormat2()
                    }
                } catch (ignored: NumberFormatException) {
                    totalFiat.numberFormat2()
                }
            symbol.text = Fiats.getSymbol()

            if (totalFiat.compareTo(BigDecimal.ZERO) == 0) {
                pieItemContainer.visibility = GONE
                percentView.visibility = GONE
                btcRl.updateLayoutParams<LinearLayout.LayoutParams> {
                    bottomMargin = requireContext().dpToPx(32f)
                }
                return
            }

            btcRl.updateLayoutParams<LinearLayout.LayoutParams> {
                bottomMargin = requireContext().dpToPx(16f)
            }
            pieItemContainer.visibility = VISIBLE
            percentView.visibility = VISIBLE
            setPieView(assets, totalFiat)
        }
    }

    @SuppressLint("SetTextI18n")
    private fun setEmpty() {
        _headBinding?.apply {
            pieItemContainer.visibility = GONE
            percentView.visibility = GONE
            assetsAdapter.setAssetList(emptyList())
            totalAsTv.text = "0.00"
            totalTv.text = "0.00"
        }
    }

    private fun setPieView(
        r: List<TokenItem>,
        totalUSD: BigDecimal,
    ) {
        val list =
            r.asSequence().filter {
                (it.balance.toBigDecimalOrNull() ?: BigDecimal.ZERO).compareTo(BigDecimal.ZERO) != 0
            }.map {
                val p = it.fiat().calcPercent(totalUSD)
                PercentView.PercentItem(it.symbol, p)
            }.toMutableList()
        if (list.isNotEmpty()) {
            _headBinding?.pieItemContainer?.removeAllViews()
            list.sortWith { o1, o2 -> ((o2.percent - o1.percent) * 100).toInt() }
            mainThread {
                _headBinding?.percentView?.setPercents(list)
            }
            when {
                list.size == 1 -> {
                    val p = list[0]
                    addItem(PercentView.PercentItem(p.name, 1f), 0)
                }
                list.size == 2 -> {
                    addItem(list[0], 0)
                    val p1 = list[1]
                    val newP1 = PercentView.PercentItem(p1.name, 1 - list[0].percent)
                    addItem(newP1, 1)
                }
                list[1].percent < 0.01f && list[1].percent > 0f -> {
                    addItem(list[0], 0)
                    addItem(PercentView.PercentItem(getString(R.string.OTHER), 0.01f), 1)
                }
                list.size == 3 -> {
                    addItem(list[0], 0)
                    addItem(list[1], 1)
                    val p2 = list[2]
                    val p2Percent = 1 - list[0].percent - list[1].percent
                    val newP2 = PercentView.PercentItem(p2.name, p2Percent)
                    addItem(newP2, 2)
                }
                else -> {
                    var pre = 0
                    for (i in 0 until 2) {
                        val p = list[i]
                        addItem(p, i)
                        pre += (p.percent * 100).toInt()
                    }
                    val other = (100 - pre) / 100f
                    val item = PercentItemView(requireContext())
                    item.setPercentItem(PercentView.PercentItem(getString(R.string.OTHER), other), 2)
                    _headBinding?.pieItemContainer?.addView(item)
                }
            }

            _headBinding?.pieItemContainer?.visibility = VISIBLE
        }
    }

    private fun addItem(
        p: PercentView.PercentItem,
        index: Int,
    ) {
        val item = PercentItemView(requireContext())
        item.setPercentItem(p, index)
        _headBinding?.pieItemContainer?.addView(item)
    }

    private fun showReceiveAssetList() {
        TokenListBottomSheetDialogFragment.newInstance(TYPE_FROM_RECEIVE)
            .setOnAssetClick { asset ->
                WalletActivity.showWithToken(requireActivity(), asset, WalletActivity.Destination.Deposit)
            }.showNow(parentFragmentManager, TokenListBottomSheetDialogFragment.TAG)
    }

    private fun showRecoveryReminderForRiskAction(onContinue: (() -> Unit)? = null): Boolean {
        return RecoveryReminderBottomSheetDialogFragment.showForRiskAction(parentFragmentManager, onContinue)
    }

    override fun <T> onNormalItemClick(item: T) {
        WalletActivity.showWithToken(
            requireActivity(),
            item as TokenItem,
            WalletActivity.Destination.Transactions,
            source = AnalyticsTracker.AssetSource.TOKEN_LIST,
        )
    }
}
