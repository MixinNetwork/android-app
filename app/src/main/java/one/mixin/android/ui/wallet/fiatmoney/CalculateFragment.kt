package one.mixin.android.ui.wallet.fiatmoney

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withStarted
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import one.mixin.android.Constants
import one.mixin.android.Constants.RouteConfig.ROUTE_BOT_USER_ID
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.api.ClientErrorException
import one.mixin.android.api.DataErrorException
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.MixinResponseException
import one.mixin.android.api.request.RouteTickerRequest
import one.mixin.android.databinding.FragmentCalculateBinding
import one.mixin.android.db.property.PropertyHelper
import one.mixin.android.extension.clickVibrate
import one.mixin.android.extension.colorFromAttribute
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.getParcelableCompat
import one.mixin.android.extension.loadImage
import one.mixin.android.extension.numberFormat
import one.mixin.android.extension.numberFormat8
import one.mixin.android.extension.openCustomerService
import one.mixin.android.extension.openWebBottomSheet
import one.mixin.android.extension.putString
import one.mixin.android.extension.shaking
import one.mixin.android.extension.tickVibrate
import one.mixin.android.extension.toast
import one.mixin.android.extension.viewDestroyed
import one.mixin.android.session.Session
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.ui.home.reminder.VerifyMobileReminderBottomSheetDialogFragment
import one.mixin.android.ui.home.web3.Web3ViewModel
import one.mixin.android.ui.setting.Currency
import one.mixin.android.ui.setting.getCurrencyData
import one.mixin.android.ui.wallet.AssetListFixedBottomSheetDialogFragment
import one.mixin.android.ui.wallet.FiatListBottomSheetDialogFragment
import one.mixin.android.ui.wallet.LoadingProgressDialogFragment
import one.mixin.android.ui.wallet.WalletActivity
import one.mixin.android.ui.wallet.WalletBuyOptionsBottomSheetDialogFragment
import one.mixin.android.ui.web.WebActivity
import one.mixin.android.util.ErrorHandler
import one.mixin.android.util.getMixinErrorStringByCode
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.viewBinding
import one.mixin.android.vo.safe.TokenItem
import one.mixin.android.widget.Keyboard
import timber.log.Timber
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

@AndroidEntryPoint
class CalculateFragment : BaseFragment(R.layout.fragment_calculate) {
    companion object {
        const val TAG = "CalculateFragment"
        const val CALCULATE_STATE = "calculate_state"
        const val CURRENT_CURRENCY = "current_currency"
        const val CURRENT_ASSET_ID = "current_asset_id"
        const val ARGS_IS_WEB3 = "args_is_web3"
        const val ARGS_BUY_SOURCE = "args_buy_source"
        const val ARGS_WALLET_ID_FOR_CALCULATE = "args_wallet_id_for_calculate"

        fun newInstance() = CalculateFragment()
    }

    private val binding by viewBinding(FragmentCalculateBinding::bind)
    private val fiatMoneyViewModel by viewModels<FiatMoneyViewModel>()
    private val web3ViewModel by viewModels<Web3ViewModel>()

    private val isWeb3 by lazy { requireArguments().getBoolean(ARGS_IS_WEB3, false) }
    private val buySource by lazy {
        requireArguments().getString(ARGS_BUY_SOURCE) ?: AnalyticsTracker.TradeSource.WALLET_HOME
    }
    private val walletIdForCalculate by lazy { requireArguments().getString(ARGS_WALLET_ID_FOR_CALCULATE) }
    private fun bindingOrNull(): FragmentCalculateBinding? = view?.let(FragmentCalculateBinding::bind)

    private suspend fun initData() {
        var currencyName = getDefaultCurrency(requireContext(), getCurrencyData(requireContext().resources))
        val assetId = requireContext().defaultSharedPreferences.getString(CURRENT_ASSET_ID, null)

        if (assetId != null) {
            val currency = getCurrencyData(requireContext().resources).find { it.name == currencyName }
            val asset = fiatMoneyViewModel.findAssetsById(assetId)
            if (currency != null && asset != null) {
                updateUI(currency, asset)
            }
        }

        var routeProfile = (requireActivity() as WalletActivity).routeProfile
        if (routeProfile == null || routeProfile.supportCurrencies.isEmpty()) {
            if (assetId == null) {
                showLoadingDialog()
            }
            routeProfile = loadRouteProfile() ?: return
        }
        if (fiatMoneyViewModel.asset != null && fiatMoneyViewModel.currency != null) {
            loadTicker()
            return
        }
        val supportCurrencies = routeProfile.supportCurrencies
        currencyName = runCatching { getDefaultCurrency(requireContext(), supportCurrencies) }.getOrDefault("")

        fiatMoneyViewModel.currency = supportCurrencies.find {
            it.name == currencyName
        } ?: supportCurrencies.lastOrNull()
        fiatMoneyViewModel.asset =
            fiatMoneyViewModel.findAssetsByIds(routeProfile.supportAssetIds).let { list ->
                val defaultAssetId = routeProfile.supportAssetIds.firstOrNull()
                if (assetId == null && defaultAssetId != null) {
                    requireContext().defaultSharedPreferences.putString(CURRENT_ASSET_ID, defaultAssetId)
                }
                list.find { it.assetId == assetId }
                    ?: list.find { it.assetId == defaultAssetId }
                    ?: list.firstOrNull()
            }

        val binding = bindingOrNull()
        fiatMoneyViewModel.asset?.let { asset ->
            binding?.assetIv?.loadImage(asset.iconUrl)
            binding?.assetName?.text = asset.symbol
        }
        fiatMoneyViewModel.currency?.let { currency ->
            binding?.flagIv?.setImageResource(currency.flag)
            binding?.fiatName?.text = currency.name
        }

        if (fiatMoneyViewModel.calculateState == null) {
            fiatMoneyViewModel.calculateState =
                requireArguments().getParcelableCompat(
                    CALCULATE_STATE,
                    FiatMoneyViewModel.CalculateState::class.java,
                )
        }
        if (fiatMoneyViewModel.currency == null || fiatMoneyViewModel.asset == null) {
            showError(DataErrorException())
        } else if (fiatMoneyViewModel.calculateState == null) {
            loadTicker()
        }
    }

    private var isLoading = false
    private var loadingDialogRequested = false

    private fun setLoading(loading: Boolean, selectable: Boolean = !loading) {
        isLoading = !selectable
        if (!loading) {
            dismissLoadingDialog()
        }
        val binding = bindingOrNull() ?: return
        binding.fiatLoading.isVisible = loading
        binding.assetLoading.isVisible = loading
        binding.fiatExpandIv.isVisible = !loading
        binding.assetDesc.isVisible = !loading
        binding.fiatRl.isEnabled = selectable
        binding.assetRl.isEnabled = selectable
        if (!loading) {
            updateUI()
        }
    }

    private fun showLoadingDialog() {
        loadingDialogRequested = true
        view?.post {
            if (!loadingDialogRequested || !isAdded || viewDestroyed() || parentFragmentManager.isStateSaved) {
                return@post
            }
            if (parentFragmentManager.findFragmentByTag(LoadingProgressDialogFragment.TAG) != null) {
                return@post
            }
            runCatching {
                LoadingProgressDialogFragment().showNow(parentFragmentManager, LoadingProgressDialogFragment.TAG)
            }.onFailure {
                Timber.e(it)
            }
        }
    }

    private fun dismissLoadingDialog() {
        loadingDialogRequested = false
        if (!isAdded) return
        runCatching {
            (parentFragmentManager.findFragmentByTag(LoadingProgressDialogFragment.TAG) as? LoadingProgressDialogFragment)
                ?.dismissAllowingStateLoss()
        }.onFailure {
            Timber.e(it)
        }
    }

    private suspend fun <T : Any> requestWithRetry(request: suspend () -> MixinResponse<T>): T =
        retryTransientRouteError(
            awaitVisible = { viewLifecycleOwner.lifecycle.withStarted {} },
            onFirstFailure = {
                dismissLoadingDialog()
                showError(it)
            },
        ) {
            requestRouteAPI(
                invokeNetwork = request,
                defaultErrorHandle = { throw MixinResponseException(it.errorCode, it.errorDescription) },
                defaultExceptionHandle = { throw it },
                successBlock = { it.data },
                requestSession = { fiatMoneyViewModel.fetchSessionsSuspend(listOf(ROUTE_BOT_USER_ID)) },
            ) ?: throw DataErrorException()
        }

    private fun showError(e: Throwable) {
        if (activity?.isFinishing != false || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        toast(
            when (e) {
                is MixinResponseException -> requireContext().getMixinErrorStringByCode(e.errorCode, e.errorDescription)
                is ClientErrorException -> requireContext().getMixinErrorStringByCode(e.code, "")
                else -> ErrorHandler.getErrorMessage(e)
            },
        )
    }

    private var tickerJob: Job? = null

    private fun loadTicker() {
        val currency = fiatMoneyViewModel.currency ?: return
        val asset = fiatMoneyViewModel.asset ?: return
        tickerJob?.cancel()
        fiatMoneyViewModel.calculateState = null
        setLoading(true, selectable = true)
        updateUI()
        tickerJob =
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val ticker = requestWithRetry { fiatMoneyViewModel.ticker(RouteTickerRequest(currency.name, asset.assetId)) }
                    if (!fiatMoneyViewModel.applyTicker(currency.name, asset.assetId, ticker)) return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    showError(e)
                }
                setLoading(false)
            }
    }

    @SuppressLint("SetTextI18n")
    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        val viewLifecycleScope = viewLifecycleOwner.lifecycleScope
        val walletActivity = requireActivity() as WalletActivity
        walletActivity.routeProfile = walletActivity.routeProfile ?: fiatMoneyViewModel.routeProfile
        AnalyticsTracker.trackBuyStart(
            wallet = if (isWeb3) AnalyticsTracker.TradeWallet.WEB3 else AnalyticsTracker.TradeWallet.MAIN,
            source = buySource
        )
        viewLifecycleScope.launch {
            binding.apply {
                titleView.leftIb.setOnClickListener {
                    activity?.onBackPressedDispatcher?.onBackPressed()
                }
                titleView.rightIb.setOnClickListener {
                    openCustomerService(
                        source = AnalyticsTracker.CustomerServiceSource.DEPOSIT,
                        wallet = if (isWeb3) AnalyticsTracker.TradeWallet.WEB3 else AnalyticsTracker.TradeWallet.MAIN,
                    )
                }
                if (isWeb3) {
                    val wallet = walletIdForCalculate?.let { web3ViewModel.findWalletById(it) }
                    if (wallet != null) {
                        titleView.setSubTitle(
                            getString(R.string.Buy),
                            wallet.name.takeIf { it.isNotEmpty() } ?: getString(R.string.Common_Wallet)
                        )
                    } else {
                        titleView.setSubTitle(getString(R.string.Buy), getString(R.string.Common_Wallet))
                    }
                } else {
                    titleView.setSubTitle(
                        getString(R.string.Buy),
                        getString(R.string.Privacy_Wallet),
                        R.drawable.ic_wallet_privacy
                    )
                }
                titleView.setWalletNameSubTitleStyle()
                assetRl.setOnClickListener {
                    if (isLoading) return@setOnClickListener
                    val routeProfile = (requireActivity() as WalletActivity).routeProfile
                    val supportAssetIds = routeProfile?.supportAssetIds ?: return@setOnClickListener
                    AssetListFixedBottomSheetDialogFragment.newInstance(
                        ArrayList(supportAssetIds),
                    ).setOnAssetClick { asset ->
                        viewLifecycleScope.launch {
                            AnalyticsTracker.trackBuyTokenSelect()
                            fiatMoneyViewModel.asset = asset
                            requireContext().defaultSharedPreferences.putString(
                                CURRENT_ASSET_ID,
                                asset.assetId
                            )
                            loadTicker()
                        }
                    }.showNow(parentFragmentManager, AssetListFixedBottomSheetDialogFragment.TAG)
                }
                fiatRl.setOnClickListener {
                    if (isLoading) return@setOnClickListener
                    val routeProfile = (requireActivity() as WalletActivity).routeProfile
                    val supportCurrencies =
                        routeProfile?.supportCurrencies ?: return@setOnClickListener
                    FiatListBottomSheetDialogFragment.newInstance(
                        fiatMoneyViewModel.currency!!,
                        supportCurrencies
                    ).apply {
                        callback =
                            object : FiatListBottomSheetDialogFragment.Callback {
                                override fun onCurrencyClick(currency: Currency) {
                                    viewLifecycleScope.launch {
                                        AnalyticsTracker.trackBuyFiatSelect()
                                        fiatMoneyViewModel.currency = currency
                                        v = "0"
                                        requireContext().defaultSharedPreferences.putString(
                                            CURRENT_CURRENCY,
                                            currency.name
                                        )
                                        loadTicker()
                                    }
                                }
                            }
                    }.showNow(parentFragmentManager, FiatListBottomSheetDialogFragment.TAG)
                }
                keyboard.tipTitleEnabled = false
                keyboard.disableNestedScrolling()
                keyboard.setOnClickKeyboardListener(
                    object : Keyboard.OnClickKeyboardListener {
                        override fun onKeyClick(
                            position: Int,
                            value: String,
                        ) {
                            context?.tickVibrate()
                            val currencyName = fiatMoneyViewModel.currency?.name ?: return
                            if (position == 11) {
                                v =
                                    if (v == "0") {
                                        "0"
                                    } else if (v.length == 1) {
                                        "0"
                                    } else {
                                        v.substring(0, v.length - 1)
                                    }
                            } else {
                                if (v == "0" && value != ".") {
                                    v = value
                                } else if (hasMaxDecimals(v, currencyName)) {
                                    // do nothing
                                    return
                                } else if (value == "." && (v.contains(".") || AmountUtil.fullCurrency(
                                        currencyName
                                    ))
                                ) {
                                    // do nothing
                                    return
                                } else if (AmountUtil.illegal(
                                        v,
                                        currencyName
                                    )
                                ) {
                                    binding.primaryTv.shaking()
                                    return
                                } else {
                                    v += value
                                }
                            }
                            updateValue()
                        }

                        override fun onLongClick(
                            position: Int,
                            value: String,
                        ) {
                            context?.clickVibrate()
                        }
                    },
                )
                keyboard.initPinKeys(
                    requireContext(),
                    listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "0", "<<"),
                    force = true,
                    white = true,
                )
                continueVa.setOnClickListener {
                    AnalyticsTracker.trackBuyPreview()
                    val proceedToBuy: () -> Unit = {
                        viewLifecycleScope.launch {
                            if (VerifyMobileReminderBottomSheetDialogFragment.shouldShowForBuy(requireContext()) && isFragmentVisible()) {
                                VerifyMobileReminderBottomSheetDialogFragment.showSafely(
                                    parentFragmentManager,
                                    enableSnooze = false,
                                    addPhoneSource = AnalyticsTracker.AddPhoneSource.BUY_GUIDE,
                                )
                                setLoading(false)
                                return@launch
                            }

                            val value =
                                if (v.endsWith(".")) {
                                    v.substring(0, v.length)
                                } else {
                                    v
                                }
                            val feePercent = fiatMoneyViewModel.calculateState?.feePercent ?: 0f
                            val assetPrice = fiatMoneyViewModel.calculateState?.assetPrice ?: 1f
                            val amount =
                                if (fiatMoneyViewModel.isReverse) {
                                    getPayAmount(value.toFloat(), assetPrice, feePercent, AmountUtil.decimalPlaces(fiatMoneyViewModel.currency?.name.orEmpty()))
                                } else {
                                    value
                                }
                            viewLifecycleScope.launch inner@{
                                    if (viewDestroyed()) throw IllegalStateException("View has been destroyed")
                                    try {
                                        val asset = fiatMoneyViewModel.asset ?: throw IllegalStateException("Asset is null")
                                        val destination = if (isWeb3) {
                                            val walletId = walletIdForCalculate ?: throw IllegalStateException("Wallet ID for calculate is null")
                                            val address = web3ViewModel.getAddressesByChainId(walletId, asset.chainId)?.destination
                                            if (address.isNullOrEmpty()) {
                                                toast(R.string.Alert_Not_Support)
                                                return@inner
                                            }
                                            address
                                        } else {
                                            fiatMoneyViewModel.findAndSyncDepositEntry(asset.chainId, asset.assetId)?.destination ?: throw IllegalStateException("Destination address is null")
                                        }
                                        val binding = bindingOrNull() ?: return@inner
                                        binding.continueVa.displayedChild = 1
                                        val response = fiatMoneyViewModel.rampWebUrl(
                                            amount,
                                            asset.assetId,
                                            fiatMoneyViewModel.currency?.name ?: throw IllegalStateException("Currency name is null"),
                                            destination
                                        )
                                        if (response.isSuccess) {
                                            openWebBottomSheet(
                                                response.data?.url ?: "",
                                                getString(R.string.Buy_asset, asset.symbol)
                                            )
                                        } else {
                                            ErrorHandler.handleMixinError(response.errorCode, response.errorDescription)
                                        }
                                        bindingOrNull()?.continueVa?.displayedChild = 0
                                    } catch (e: Exception) {
                                        bindingOrNull()?.continueVa?.displayedChild = 0
                                        ErrorHandler.handleError(e)
                                    }
                                }
                        }
                    }
                    if (isWeb3 || fiatMoneyViewModel.currency?.name.equals("CNY", ignoreCase = true)) {
                        proceedToBuy()
                    } else {
                        viewLifecycleScope.launch {
                            val cashRewardApy = PropertyHelper.findCashAccount()?.rewardApy
                            if (parentFragmentManager.findFragmentByTag(WalletBuyOptionsBottomSheetDialogFragment.TAG) != null) return@launch
                            WalletBuyOptionsBottomSheetDialogFragment.newInstance(
                                walletName = getString(R.string.Privacy_Wallet),
                                walletIconRes = R.drawable.ic_wallet_privacy,
                                cashRewardApy = cashRewardApy,
                            )
                                .setOnGooglePayOrCard(proceedToBuy)
                                .setOnBankTransfer { openBankTransfer() }
                                .showNow(parentFragmentManager, WalletBuyOptionsBottomSheetDialogFragment.TAG)
                        }
                    }
                }
                switchIv.setOnClickListener {
                    fiatMoneyViewModel.isReverse = !fiatMoneyViewModel.isReverse
                    updateUI()
                }
            }
            if (fiatMoneyViewModel.calculateState == null) {
                initData()
                updateUI()
            } else {
                dismissLoadingDialog()
                binding.primaryTv.text = v
                updateUI()
            }
        }
    }

    override fun onDestroyView() {
        dismissLoadingDialog()
        super.onDestroyView()
    }

    private fun openBankTransfer() {
        viewLifecycleOwner.lifecycleScope.launch {
            val app = fiatMoneyViewModel.findOrSyncApp(Constants.MIXIN_CASH_USER_ID)
            val homeUri = app?.homeUri.takeUnless { it.isNullOrBlank() } ?: Constants.API.CASH_HOME_URL
            val url = Uri.parse(homeUri).buildUpon()
                .appendQueryParameter("page", "add-cash-bank")
                .build()
                .toString()
            WebActivity.show(requireActivity(), url = url, app = app, conversationId = null)
        }
    }

    private fun hasMaxDecimals(value: String, currency: String): Boolean {
        return value.substringAfter('.', "").length >= AmountUtil.decimalPlaces(currency)
    }

    private var v = "0"

    private fun updateContinueEnabled(enabled: Boolean) {
        val binding = bindingOrNull() ?: return
        binding.continueVa.isEnabled = enabled
        binding.continueTv.isEnabled = enabled
    }

    @SuppressLint("SetTextI18n")
    private fun updateUI(currency: Currency? = null, asset: TokenItem? = null) {
        if (viewDestroyed()) return
        val binding = bindingOrNull() ?: return
        val currency = currency ?: fiatMoneyViewModel.currency ?: return
        val asset = asset ?: fiatMoneyViewModel.asset ?: return
        if (fiatMoneyViewModel.isReverse) {
            binding.apply {
                primaryUnit.text = asset.symbol
            }
        } else {
            binding.apply {
                primaryUnit.text = currency.name
            }
        }
        binding.flagIv.setImageResource(currency.flag)
        binding.assetIv.loadImage(asset.iconUrl)
        binding.fiatName.text = currency.name
        binding.assetName.text = asset.symbol
        binding.continueTv.text = "${getString(R.string.Buy)} ${asset.symbol}"
        updateValue(currency, asset)
    }

    @SuppressLint("SetTextI18n")
    private fun updateValue(currency: Currency? = null, asset: TokenItem? = null) {
        if (viewDestroyed()) return
        val binding = bindingOrNull() ?: return
        val currency = currency ?: fiatMoneyViewModel.currency ?: return
        val asset = asset ?: fiatMoneyViewModel.asset ?: return
        val state = fiatMoneyViewModel.calculateState
        if (state == null) {
            val minorSymbol = if (fiatMoneyViewModel.isReverse) currency.name else asset.symbol
            binding.primaryTv.text = if (v == "0") v else AmountUtil.formatInput(v)
            binding.minorTv.text = if (v == "0") "0 $minorSymbol" else ""
            binding.info.text = ""
            updatePrimarySize()
            updateContinueEnabled(false)
            return
        }
        val feePercent = fiatMoneyViewModel.calculateState?.feePercent ?: 0f
        if (!isAdded) return
        val decimals = AmountUtil.decimalPlaces(currency.name)
        binding.apply {
            val value =
                if (v.endsWith(".")) {
                    v.substring(0, v.length)
                } else {
                    v
                }
            if (fiatMoneyViewModel.isReverse) {
                val currentValue = value.toFloat() * state.assetPrice * (1f + feePercent)
                if (value == "0") {
                    primaryTv.text = "0"
                    minorTv.text = "0 ${currency.name}"
                } else {
                    primaryTv.text = AmountUtil.formatInput(value)
                    minorTv.text =
                        "≈ ${String.format(Locale.US, "%.${decimals}f", currentValue).numberFormat(decimals)} ${currency.name}"
                }
                updateContinueEnabled(currentValue >= state.minimum)
                info.setTextColor(requireContext().colorFromAttribute(R.attr.text_assist))
            } else {
                val currentValue = value.toFloat()
                if (value == "0") {
                    primaryTv.text = "0"
                    minorTv.text = "0 ${asset.symbol}"
                } else {
                    primaryTv.text = AmountUtil.formatInput(value)
                    minorTv.text =
                        "≈ ${BigDecimal((currentValue / state.assetPrice).toDouble()).numberFormat8()} ${asset.symbol}"
                }
                updateContinueEnabled(currentValue >= state.minimum)
                info.setTextColor(requireContext().colorFromAttribute(R.attr.text_assist))
            }
            updatePrimarySize()
            binding.info.text = getString(
                R.string.Value_info,
                state.minimum,
                currency.name,
            )
        }
    }

    private fun updatePrimarySize() {
        if (viewDestroyed()) return
        val binding = bindingOrNull() ?: return
        binding.apply {
            val length = primaryTv.text.length
            val size =
                if (length <= 4) {
                    56f
                } else {
                    56f - 2 * (length - 4)
                }
            primaryTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        }
    }

    private fun getPayAmount(
        assetAmount: Float,
        assetPrice: Float,
        feePercent: Float,
        decimals: Int,
    ): String {
        val merchant = assetAmount * assetPrice
        val total = merchant / (1 - feePercent)
        val fee = total - merchant
        val roundedFee = BigDecimal(fee.toDouble()).setScale(decimals, RoundingMode.UP)
        val payingAmount =
            roundedFee.plus(BigDecimal(merchant.toDouble())).setScale(decimals, RoundingMode.UP)
        return payingAmount.toPlainString()
    }

    private fun isFragmentVisible(): Boolean {
        if (!isVisible || isHidden || view == null || view?.visibility != View.VISIBLE) {
            return false
        }

        if (!isAdded || isDetached || isRemoving) {
            return false
        }

        val fragments = parentFragmentManager.fragments
        val visibleFragments = fragments.filter {
            it.isVisible && !it.isHidden && it.view?.visibility == View.VISIBLE
        }

        return visibleFragments.lastOrNull() == this
    }

    private suspend fun loadRouteProfile(): RouteProfile? {
        setLoading(true)
        try {
            val profile = requestWithRetry { fiatMoneyViewModel.profile() }
            val supportCurrencies = getCurrencyData(requireContext().resources).filter { profile.currencies.contains(it.name) }
            if (supportCurrencies.isEmpty() || profile.assetIds.isEmpty()) throw DataErrorException()
            fiatMoneyViewModel.syncNoExistAsset(profile.assetIds)
            val routeProfile = RouteProfile(supportCurrencies, profile.assetIds)
            fiatMoneyViewModel.routeProfile = routeProfile
            (requireActivity() as WalletActivity).routeProfile = routeProfile
            setLoading(false)
            return routeProfile
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            setLoading(false)
            showError(e)
            activity?.finish()
            return null
        }
    }
}
