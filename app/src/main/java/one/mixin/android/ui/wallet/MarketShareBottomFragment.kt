package one.mixin.android.ui.wallet

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Density
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.doOnPreDraw
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.view.doOnAttach
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.uber.autodispose.android.lifecycle.scope
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.BuildConfig
import one.mixin.android.Constants
import one.mixin.android.Constants.Scheme.HTTPS_MARKET
import one.mixin.android.R
import one.mixin.android.api.referral.ReferralShareInfo
import one.mixin.android.api.referral.buildReferralCopyUrl
import one.mixin.android.api.referral.buildReferralShareUrl
import one.mixin.android.api.response.perps.PerpsMarket
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.databinding.FragmentMarketShareBottomBinding
import one.mixin.android.extension.dp
import one.mixin.android.extension.generateQRCode
import one.mixin.android.extension.getClipboardManager
import one.mixin.android.extension.getParcelableCompat
import one.mixin.android.extension.getSafeAreaInsetsTop
import one.mixin.android.extension.hasWritePermission
import one.mixin.android.extension.loadImage
import one.mixin.android.extension.marketPriceFormat
import one.mixin.android.extension.numberFormat2
import one.mixin.android.extension.numberFormatCompact
import one.mixin.android.extension.openPermissionSetting
import one.mixin.android.extension.priceFormat
import one.mixin.android.extension.roundTopOrBottom
import one.mixin.android.extension.savePngBitmapToUniqueCacheFile
import one.mixin.android.extension.savePngToPublicDownloads
import one.mixin.android.extension.setQuoteTextWithBackgroud
import one.mixin.android.extension.toast
import one.mixin.android.extension.withArgs
import one.mixin.android.repository.ShareCoverRepository
import one.mixin.android.repository.ReferralRepository
import one.mixin.android.session.Session
import one.mixin.android.ui.common.MixinComposeBottomSheetDialogFragment
import one.mixin.android.ui.common.applyReferralTitleTypeface
import one.mixin.android.ui.common.buildReferralDescription
import one.mixin.android.ui.common.drawShareBitmap
import one.mixin.android.ui.common.isZeroPercent
import one.mixin.android.ui.common.share.ShareMessageBottomSheetDialogFragment
import one.mixin.android.ui.home.market.Market
import one.mixin.android.ui.home.web3.trade.CandleChart
import one.mixin.android.ui.home.web3.trade.perps.changePercent
import one.mixin.android.ui.home.web3.trade.perps.formatPerpsPrice
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.rxpermission.RxPermissions
import one.mixin.android.util.viewBinding
import one.mixin.android.vo.ActionButtonData
import one.mixin.android.vo.AppCardData
import one.mixin.android.vo.Fiats
import one.mixin.android.vo.ForwardMessage
import one.mixin.android.vo.ShareCategory
import one.mixin.android.vo.market.MarketItem
import one.mixin.android.widget.bottomSheetHeight
import timber.log.Timber
import java.io.File
import java.math.BigDecimal
import javax.inject.Inject

@AndroidEntryPoint
class MarketShareBottomFragment : MixinComposeBottomSheetDialogFragment() {
    override val centerOnExpandedScreen = true

    companion object {
        const val TAG = "MarketShareBottomFragment"
        private const val ARGS_MARKET = "market"
        private const val ARGS_TYPE = "type"
        private const val ARGS_PERPS_MARKET = "perps_market"
        private const val SHARE_QR_URL = "https://mixin.one/mm"
        private const val POSTER_SIDE = 335
        private const val POSTER_MIN_SLOT = 200
        private const val POSTER_MIN_CHART = 96

        fun newInstance(
            marketItem: MarketItem,
            selectedType: String,
        ) = MarketShareBottomFragment().withArgs {
            putParcelable(ARGS_MARKET, marketItem)
            putString(ARGS_TYPE, selectedType)
        }

        fun newInstance(market: PerpsMarket, timeFrame: String) = MarketShareBottomFragment().withArgs {
            putString(ARGS_PERPS_MARKET, GsonHelper.customGson.toJson(market))
            putString(ARGS_TYPE, timeFrame)
        }
    }

    @Inject
    lateinit var referralRepository: ReferralRepository

    @Inject
    lateinit var shareCoverRepository: ShareCoverRepository

    private val binding by viewBinding(FragmentMarketShareBottomBinding::inflate)
    private val marketItem: MarketItem by lazy {
        requireNotNull(requireArguments().getParcelableCompat(ARGS_MARKET, MarketItem::class.java))
    }
    private val perpsMarket: PerpsMarket? by lazy {
        arguments?.getString(ARGS_PERPS_MARKET)?.let {
            GsonHelper.customGson.fromJson(it, PerpsMarket::class.java)
        }
    }
    private val shareSymbol: String
        get() = perpsMarket?.tokenSymbol ?: marketItem.symbol
    private val marketLink: String
        get() = perpsMarket?.let { "${Constants.Scheme.HTTPS_TRADE}?type=perps&market=${it.marketId}" }
            ?: "$HTTPS_MARKET/$coinId"
    private val marketType: String
        get() = if (perpsMarket != null) AnalyticsTracker.MarketType.PERPS else AnalyticsTracker.MarketType.SPOT

    private var selectedType: String = "1D"
    private val coinId: String? by lazy {
        marketItem.coinId.ifBlank { marketItem.assetIds?.firstOrNull().orEmpty() }
    }
    private val chartAssetId: String
        get() = marketItem.coinId.ifBlank { marketItem.assetIds?.firstOrNull().orEmpty() }
    private val referralCode: String?
        get() = referralShareInfo?.code?.takeIf { it.isNotBlank() }

    private var referralShareInfo: ReferralShareInfo? = null
    private var isLoading = false
    private var isUploading = false
    private var isChartLoading = true
    private var isChartContentSet = false

    override fun getTheme() = R.style.AppTheme_Dialog

    @Composable
    override fun ComposeContent() {
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = binding.root.apply {
        roundTopOrBottom(11.dp.toFloat(), top = true, bottom = false)
    }

    @SuppressLint("RestrictedApi")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        selectedType = arguments?.getString(ARGS_TYPE) ?: "1D"
        bindMarketCard()
        setupMarketChart()
        binding.content.doOnPreDraw { updatePosterSlot() }
        binding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            binding.content.post { updatePosterSlot() }
        }
        bindMixinContact()

        binding.apply {
            close.setOnClickListener { dismiss() }
            share.setOnClickListener {
                if (isLoading) return@setOnClickListener
                AnalyticsTracker.trackMarketShare(
                    type = marketType,
                    target = AnalyticsTracker.MarketShareType.SHARE_IMAGE,
                )
                shareToSystem()
            }
            mixinContact.setOnClickListener {
                if (isLoading) return@setOnClickListener
                AnalyticsTracker.trackMarketShare(
                    type = marketType,
                    target = AnalyticsTracker.MarketShareType.MIXIN_CONTACT,
                )
                shareToMixinContact()
            }
            copy.setOnClickListener {
                if (isLoading) return@setOnClickListener
                AnalyticsTracker.trackMarketShare(
                    type = marketType,
                    target = AnalyticsTracker.MarketShareType.COPY_LINK,
                )
                copyLink()
            }
            save.setOnClickListener {
                if (isLoading) return@setOnClickListener
                AnalyticsTracker.trackMarketShare(
                    type = marketType,
                    target = AnalyticsTracker.MarketShareType.SAVE_TO_ALBUM,
                )
                saveToAlbum()
            }
        }

        lifecycleScope.launch {
            showLoading(true)
            try {
                referralShareInfo = withContext(Dispatchers.IO) {
                    referralRepository.fetchDefaultReferralShareInfoOrNull(logLabel = "market share")
                }
                val qrCode = withContext(Dispatchers.Default) {
                    val qrPadding = 5.dp
                    val qrSize = 72.dp
                    currentQrUrl().generateQRCode(
                        qrSize = qrSize,
                        padding = qrPadding,
                        innerPadding = 16.dp,
                        outputSize = qrSize,
                        cornerRadius = 6.dp.toFloat(),
                        minModulePx = 10,
                    ).first
                }
                bindFooter(qrCode)
                bindMixinContact()
            } finally {
                updateLoadingState()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        binding.content.post { updatePosterSlot() }
    }

    // The poster keeps its 1:1 design size and is scaled into a square slot that fits the sheet.
    private fun updatePosterSlot() {
        if (view == null) return
        val content = binding.content
        if (content.width == 0) return
        val sheet = binding.root.parent as? View ?: return
        val coordinator = sheet.parent as? View ?: return
        val side = fitPosterSide()
        val container = binding.shareCardContainer
        val pageMax = content.width - content.paddingStart - content.paddingEnd
        val maxHeight = behavior?.maxHeight?.takeIf { it > 0 } ?: Int.MAX_VALUE
        val cap = minOf(coordinator.height, maxHeight) - sheet.paddingTop - sheet.paddingBottom
        // The action row stays below the scroll view, so count it with the header.
        val other = binding.scroll.top + binding.scroll.getChildAt(0).height - container.height +
            binding.root.height - binding.scroll.bottom
        val slot = (cap - other).coerceIn(minOf(POSTER_MIN_SLOT.dp, pageMax), pageMax)
        if (container.layoutParams.width != slot || container.layoutParams.height != slot) {
            container.updateLayoutParams<LinearLayout.LayoutParams> {
                width = slot
                height = slot
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
        val poster = binding.llMarketShare
        val scale = slot.toFloat() / side
        poster.pivotX = if (container.layoutDirection == View.LAYOUT_DIRECTION_RTL) side.toFloat() else 0f
        poster.pivotY = 0f
        poster.scaleX = scale
        poster.scaleY = scale
    }

    // Grows the square when large fonts leave the chart less than its minimum height.
    private fun fitPosterSide(): Int {
        val poster = binding.llMarketShare
        val chartParams = binding.marketChartContainer.layoutParams
        val currentChart = chartParams.height
        fun restHeight(side: Int): Int {
            chartParams.height = 0
            poster.measure(
                View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            return poster.measuredHeight
        }
        var side = POSTER_SIDE.dp
        for (i in 0 until 3) {
            val shortage = POSTER_MIN_CHART.dp - (side - restHeight(side))
            if (shortage <= 0) break
            side += shortage
        }
        val chart = (side - restHeight(side)).coerceAtLeast(POSTER_MIN_CHART.dp)
        chartParams.height = chart
        if (currentChart != chart || poster.layoutParams.width != side || poster.layoutParams.height != side) {
            poster.updateLayoutParams<ViewGroup.LayoutParams> {
                width = side
                height = side
            }
            binding.marketChartContainer.requestLayout()
        } else {
            // Restore the measured state the probe above replaced.
            poster.measure(
                View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY),
            )
            poster.layout(poster.left, poster.top, poster.left + side, poster.top + side)
        }
        return side
    }

    override fun getBottomSheetHeight(view: View): Int {
        return requireContext().bottomSheetHeight() - view.getSafeAreaInsetsTop()
    }

    override fun showError(error: String) {
    }

    private fun bindMarketCard() {
        perpsMarket?.let { market ->
            binding.assetSymbol.text = market.displaySymbol
            binding.assetRank.isVisible = true
            binding.assetRank.setBackgroundResource(R.drawable.bg_market_badge_round_4dp)
            binding.assetRank.updatePadding(left = 3.dp, right = 3.dp)
            binding.assetRank.text = getString(R.string.Perpetual_Leverage_Format, market.leverage)
            binding.icon.badge.isVisible = false
            binding.icon.bg.loadImage(market.iconUrl, R.drawable.ic_avatar_place_holder)
            binding.priceValue.text = formatPerpsPrice(market.last, market.priceScale)
            bindRiseText(market.changePercent().toFloat(), useNumberFormat = true)
            return
        }
        binding.assetSymbol.text = marketItem.symbol
        binding.assetRank.isVisible = marketItem.marketCapRank.isNotBlank()
        binding.assetRank.text = "#${marketItem.marketCapRank}"
        binding.icon.loadToken(marketItem)
        binding.priceValue.text = formatMarketPrice(marketItem.currentPrice)
        bindRiseText(
            marketItem.priceChangePercentage24H.toFloatOrNull(),
            useNumberFormat = true,
        )
    }

    private fun setupMarketChart() {
        binding.marketChart.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    }

    override fun onStart() {
        super.onStart()
        binding.marketChart.doOnAttach {
            it.visibility = View.VISIBLE
            setChartContent()
        }
    }

    private fun setChartContent() {
        if (isChartContentSet) return
        isChartContentSet = true

        binding.marketChart.setContent {
            // The poster ignores the system font size, matching its XML text.
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
                val perps = perpsMarket
                if (perps != null) {
                    MixinAppTheme {
                        CandleChart(
                            marketId = perps.marketId,
                            timeFrame = selectedType,
                            marketPrice = perps.last,
                            priceScale = perps.priceScale,
                            interactive = false,
                            onLoading = { loading ->
                                isChartLoading = loading
                                updateLoadingState()
                            },
                        )
                    }
                } else {
                    Market(
                        selectedType,
                        chartAssetId,
                        dataChange = { percentageChange ->
                            val displayChange = if (selectedType == "1D") {
                                marketItem.priceChangePercentage24H.toFloatOrNull()
                            } else {
                                percentageChange
                            }
                            bindRiseText(displayChange)
                        },
                        onHighlightChange = { price, percentageChange ->
                            if (price == null) {
                                binding.priceValue.text = formatMarketPrice(marketItem.currentPrice)
                                val displayChange = if (selectedType == "1D") {
                                    marketItem.priceChangePercentage24H.toFloatOrNull()
                                } else {
                                    percentageChange
                                }
                                bindRiseText(displayChange)
                            } else {
                                binding.priceValue.text = formatMarketPrice(price)
                                bindRiseText(percentageChange)
                            }
                        },
                        onLoading = { loading ->
                            isChartLoading = loading
                            updateLoadingState()
                        },
                        interactive = false,
                    )
                }
            }
        }
    }

    override fun onDestroyView() {
        isChartContentSet = false
        super.onDestroyView()
    }

    private fun bindRiseText(
        percentageChange: Float?,
        useNumberFormat: Boolean = false,
    ) {
        if (percentageChange == null) {
            binding.priceRise.setQuoteTextWithBackgroud(getString(R.string.N_A))
            return
        }
        val text = if (useNumberFormat) {
            "${BigDecimal(percentageChange.toDouble()).numberFormat2()}%"
        } else {
            String.format("%.2f%%", percentageChange)
        }
        binding.priceRise.setQuoteTextWithBackgroud(text, percentageChange >= 0f)
    }

    private fun updateLoadingState() {
        showLoading(isUploading || isChartLoading || binding.qr.drawable == null)
    }

    private fun showLoading(show: Boolean) {
        isLoading = show
        binding.shareCardLoading.isVisible = isUploading
    }

    private fun bindFooter(qrCode: Bitmap) {
        val info = referralShareInfo
        if (info != null) {
            val rebatePercent = info.rebatePercent
            if (rebatePercent.isNullOrBlank()) {
                binding.shareDesc.isVisible = true
                binding.shareDesc.minLines = 1
                binding.title.text = getString(R.string.Mixin)
                binding.shareDesc.text = getString(R.string.share_desc)
            } else {
                binding.title.text = info.code
                binding.title.applyReferralTitleTypeface()
                binding.shareDesc.isVisible = true
                binding.shareDesc.minLines = if (rebatePercent.isZeroPercent()) 2 else 1
                binding.shareDesc.text = buildReferralDescription(requireContext(), rebatePercent)
            }
        } else {
            binding.shareDesc.isVisible = true
            binding.shareDesc.minLines = 1
            binding.title.text = getString(R.string.Mixin)
            binding.shareDesc.text = getString(R.string.share_desc)
        }
        binding.qr.setImageBitmap(qrCode)
    }

    private fun bindMixinContact() {
        val rebatePercent = referralShareInfo?.rebatePercent
        binding.mixinContactDesc.text = if (!rebatePercent.isNullOrBlank() && !rebatePercent.isZeroPercent()) {
            highlightPercent(getString(R.string.perps_share_mixin_contact_desc_with_percent, rebatePercent), rebatePercent)
        } else {
            getString(R.string.perps_share_mixin_contact_desc)
        }
    }

    private fun highlightPercent(text: String, percent: String): CharSequence {
        val start = text.indexOf(percent)
        if (start < 0) return text
        return SpannableString(text).apply {
            val end = start + percent.length
            setSpan(
                ForegroundColorSpan(ContextCompat.getColor(requireContext(), R.color.text_quote_purple)),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun currentQrUrl(): String = referralCode?.let(::buildReferralShareUrl) ?: SHARE_QR_URL

    private fun createShareBitmap(): Bitmap = binding.llMarketShare.drawShareBitmap()

    private fun shareToSystem() {
        if (shareJob?.isActive == true) return
        shareJob = lifecycleScope.launch {
            try {
                if (!isAdded) return@launch
                val file = createShareFile()
                if (!isAdded) return@launch
                val uri = FileProvider.getUriForFile(requireContext(), BuildConfig.APPLICATION_ID + ".provider", file)
                val share = android.content.Intent().apply {
                    action = android.content.Intent.ACTION_SEND
                    type = "image/png"
                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                dismiss()
                startActivity(android.content.Intent.createChooser(share, getString(R.string.Share)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to share market image")
                toast(R.string.Save_failure)
            }
        }
    }

    private fun shareToMixinContact() {
        viewLifecycleOwner.lifecycleScope.launch {
            if (binding.llMarketShare.width == 0 || binding.llMarketShare.height == 0) return@launch
            val bitmap = createShareBitmap()
            isUploading = true
            showLoading(true)
            try {
                val coverUrl = shareCoverRepository.upload(bitmap)
                val message = buildMarketAppCardMessage(coverUrl)
                lifecycle.withResumed {
                    ShareMessageBottomSheetDialogFragment.newInstance(message, null)
                        .show(parentFragmentManager, ShareMessageBottomSheetDialogFragment.TAG)
                    dismiss()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(R.string.Retry_upload_failed)
            } finally {
                bitmap.recycle()
                isUploading = false
                if (view != null) updateLoadingState()
            }
        }
    }

    private fun buildMarketAppCardMessage(coverUrl: String): ForwardMessage {
        perpsMarket?.let { market ->
            val appCard = AppCardData(
                appId = Constants.RouteConfig.ROUTE_BOT_USER_ID,
                iconUrl = market.iconUrl,
                coverUrl = coverUrl,
                cover = null,
                title = getString(R.string.market_share_card_title, market.displaySymbol),
                description = listOf(
                    getString(R.string.market_share_card_asset, market.displaySymbol, getString(R.string.Perpetual)),
                    getString(R.string.perps_share_card_max_leverage, market.leverage),
                    getString(R.string.market_share_card_price, formatPerpsPrice(market.last, market.priceScale)),
                    getString(R.string.perps_share_card_volume, market.volume.toBigDecimalOrNull()?.numberFormatCompact() ?: market.volume),
                ).joinToString("\n"),
                action = null,
                updatedAt = null,
                shareable = true,
                actions = listOf(
                    ActionButtonData(
                        label = getString(R.string.Long),
                        color = "#50BD5C",
                        action = "$marketLink&action=open&side=long",
                    ),
                    ActionButtonData(
                        label = getString(R.string.Short),
                        color = "#DB454F",
                        action = "$marketLink&action=open&side=short",
                    ),
                    ActionButtonData(
                        label = getString(R.string.Market),
                        color = "#3D75E3",
                        action = marketLink,
                    ),
                ),
            )
            return ForwardMessage(ShareCategory.AppCard, GsonHelper.customGson.toJson(appCard))
        }
        val referral = Session.getAccount()?.identityNumber
        val buildTradeUrl = { input: String, output: String ->
            "${Constants.Scheme.HTTPS_SWAP}?type=swap&input=$input&output=$output&referral=$referral"
        }
        val stableAssetId = Constants.AssetId.USDT_ASSET_ETH_ID
        val targetAssetId = marketItem.assetIds?.firstOrNull().orEmpty()
        val marketCap = runCatching {
            BigDecimal(marketItem.marketCap).multiply(BigDecimal(Fiats.getRate())).numberFormatCompact()
        }.getOrDefault(marketItem.marketCap)
        val price = runCatching {
            BigDecimal(marketItem.currentPrice).multiply(BigDecimal(Fiats.getRate())).priceFormat()
        }.getOrDefault(marketItem.currentPrice)
        val changeText = runCatching {
            "${BigDecimal(marketItem.priceChangePercentage24H).numberFormat2()}%"
        }.getOrDefault("N/A")
        val appCard = AppCardData(
            appId = Constants.RouteConfig.ROUTE_BOT_USER_ID,
            iconUrl = marketItem.iconUrl,
            coverUrl = coverUrl,
            cover = null,
            title = getString(R.string.market_share_card_title, marketItem.symbol),
            description = buildString {
                append(getString(R.string.market_share_card_asset, marketItem.name, marketItem.symbol))
                append('\n')
                append(getString(R.string.market_share_card_market_cap, "${Fiats.getSymbol()}$marketCap"))
                append('\n')
                append(getString(R.string.market_share_card_price, "${Fiats.getSymbol()}$price"))
                append('\n')
                append(getString(R.string.market_share_card_price_change, changeText))
            }.take(128),
            action = null,
            updatedAt = null,
            shareable = true,
            actions = listOfNotNull(
                targetAssetId.takeIf { it.isNotBlank() }?.let {
                    ActionButtonData(
                        label = getString(R.string.buy_token, marketItem.symbol),
                        color = "#00B86B",
                        action = buildTradeUrl(stableAssetId, it),
                    )
                },
                targetAssetId.takeIf { it.isNotBlank() }?.let {
                    ActionButtonData(
                        label = getString(R.string.sell_token, marketItem.symbol),
                        color = "#DB454F",
                        action = buildTradeUrl(it, stableAssetId),
                    )
                },
                ActionButtonData(
                    label = getString(R.string.Market),
                    color = "#3D75E3",
                    action = marketLink,
                ),
            ),
        )
        return ForwardMessage(ShareCategory.AppCard, GsonHelper.customGson.toJson(appCard))
    }

    private var saveJob: Job? = null
    private var shareJob: Job? = null

    private suspend fun createShareFile(): File {
        val context = requireContext()
        val bitmap = createShareBitmap()
        return withContext(Dispatchers.IO) {
            context.savePngBitmapToUniqueCacheFile(buildFileName(), bitmap)
        }
    }

    private fun copyLink() {
        val link = buildReferralCopyUrl(
            referralCode = referralCode,
            defaultUrl = marketLink,
            legacyReferralUrl = Session.getAccount()?.identityNumber?.let {
                if (perpsMarket != null) "$marketLink&referral=$it" else "$marketLink?ref=$it"
            },
        )
        requireContext().getClipboardManager().setPrimaryClip(ClipData.newPlainText(null, link))
        dismiss()
        toast(R.string.copied_to_clipboard)
    }

    private fun saveToAlbum() {
        if (saveJob?.isActive == true) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && !hasWritePermission()) {
            RxPermissions(requireActivity())
                .request(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                .autoDispose(scope(Lifecycle.Event.ON_STOP))
                .subscribe(
                    { granted ->
                        if (granted) {
                            performSaveToAlbum()
                        } else if (isAdded) {
                            requireContext().openPermissionSetting()
                        }
                    },
                    {
                        toast(R.string.Save_failure)
                    },
                )
        } else {
            performSaveToAlbum()
        }
    }

    private fun performSaveToAlbum() {
        if (saveJob?.isActive == true) return
        saveJob = lifecycleScope.launch {
            try {
                delay(100)
                if (!isAdded) return@launch
                val context = requireContext()
                val bitmap = createShareBitmap()
                val fileName = "${buildFileName()}.png"
                val savedPath =
                    withContext(Dispatchers.IO) {
                        context.savePngToPublicDownloads(bitmap, fileName)
                    }
                if (isAdded) {
                    dismiss()
                }
                toast(getString(R.string.Save_to, savedPath))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to save market share image")
                toast(R.string.Save_failure)
            }
        }
    }

    private fun buildFileName(): String = shareSymbol.replace("[^A-Za-z0-9._-]".toRegex(), "_").ifBlank { "market" }

    private fun formatMarketPrice(price: String): String {
        return runCatching {
            val formattedPrice = BigDecimal(price).multiply(BigDecimal(Fiats.getRate())).marketPriceFormat()
            "${Fiats.getSymbol()}$formattedPrice"
        }.getOrElse {
            getString(R.string.N_A)
        }
    }
}
