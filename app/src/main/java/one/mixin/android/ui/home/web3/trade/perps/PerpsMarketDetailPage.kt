package one.mixin.android.ui.home.web3.trade.perps

import android.content.SharedPreferences
import android.net.Uri
import android.text.Layout
import android.util.TypedValue
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import one.mixin.android.BuildConfig
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.api.response.perps.PerpsMarket
import one.mixin.android.api.response.perps.PerpsOrder
import one.mixin.android.api.response.perps.PerpsOrderItem
import one.mixin.android.api.response.perps.PerpsPosition
import one.mixin.android.api.response.perps.PerpsPositionItem
import one.mixin.android.compose.CoilImage
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.putBoolean
import one.mixin.android.extension.numberFormatCompact
import one.mixin.android.extension.putInt
import one.mixin.android.extension.toast
import one.mixin.android.session.Session
import one.mixin.android.ui.home.web3.components.PageScaffold
import one.mixin.android.ui.home.web3.market.MarketFavoriteAnimationIntent
import one.mixin.android.ui.home.web3.market.MarketFavoriteIcon
import one.mixin.android.ui.home.web3.market.shouldClearFavoriteAnimationIntent
import one.mixin.android.ui.home.web3.trade.CandleChart
import one.mixin.android.ui.home.web3.trade.RollingNumberText
import one.mixin.android.ui.wallet.MarketDescriptionTextView
import one.mixin.android.ui.wallet.alert.components.cardBackground
import one.mixin.android.ui.wallet.selectLocalizedMarketDescription
import one.mixin.android.ui.wallet.MarketShareBottomFragment
import one.mixin.android.ui.url.UrlInterpreterActivity
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.getMixinErrorStringByCode
import one.mixin.android.widget.components.MixinButton
import org.threeten.bp.Instant
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.compose.ui.layout.Layout as ComposeLayout

private const val DEFAULT_TIME_FRAME_INDEX = 2
private const val CLOSED_POSITION_PREVIEW_LIMIT = 100
private const val MARKET_REFRESH_INTERVAL_MS = 3_000L
private const val PREF_MARKET_DETAIL_MARK_PRICE = "perps_market_detail_mark_price"
private const val PREF_MARKET_DETAIL_TIME_FRAME = "perps_market_detail_time_frame"

@Composable
fun PerpsMarketDetailPage(
    marketId: String,
    marketSymbol: String,
    displaySymbol: String,
    tokenSymbol: String,
    initialMarket: PerpsMarket? = null,
    onBack: () -> Unit,
    onSharePosition: (PerpsPositionItem) -> Unit,
    source: String,
    leaderPositionId: String? = null,
) {
    val context = LocalContext.current
    val viewModel = hiltViewModel<PerpetualViewModel>()
    val preferences = remember(context) { context.defaultSharedPreferences }
    val lifecycleOwner = LocalLifecycleOwner.current
    var market by remember(marketId, initialMarket) { mutableStateOf(initialMarket) }
    var isLoading by remember(marketId, initialMarket) { mutableStateOf(initialMarket == null) }
    val favoriteMarketIds by viewModel.favoriteMarketIds.collectAsStateWithLifecycle()
    var isUpdatingFavorite by remember(marketId) { mutableStateOf(false) }
    var favoriteAnimationIntent by
        remember(marketId) {
            mutableStateOf<MarketFavoriteAnimationIntent?>(null)
        }
    var favoriteAnimationIntentId by remember(marketId) { mutableStateOf(0) }
    var completedFavoriteAnimationIntentId by remember(marketId) { mutableStateOf<Int?>(null) }
    var favoriteRequestResult by remember(marketId) { mutableStateOf<Boolean?>(null) }
    val isFavored = marketId in favoriteMarketIds
    val timeFramePreferenceKey = PREF_MARKET_DETAIL_TIME_FRAME
    val walletId = Session.getAccountId().orEmpty()
    val openPositions by remember(walletId) {
        if (walletId.isNotEmpty()) {
            viewModel.observeOpenPositions(walletId).map { it as List<PerpsPositionItem>? }
        } else {
            flowOf(emptyList<PerpsPositionItem>())
        }
    }.collectAsStateWithLifecycle(initialValue = null)
    val allClosedPositions by remember(walletId) {
        if (walletId.isNotEmpty()) {
            viewModel.observeOrders(walletId, CLOSED_POSITION_PREVIEW_LIMIT)
        } else {
            flowOf(emptyList())
        }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    var previousOpenPositionsCount by remember(walletId) { mutableStateOf<Int?>(null) }
    var isAddingProcessing by remember { mutableStateOf(false) }
    val currentPosition = openPositions?.firstOrNull { it.marketId == marketId }
    val activity = context as? FragmentActivity
    val onAdjustment by rememberUpdatedState { action: String ->
        val position = currentPosition
        if (activity != null && position?.state == PerpsPosition.STATE_OPEN && !isAddingProcessing) {
            when (action) {
                PerpsAdjustBottomSheetDialogFragment.ACTION_ADD_MARGIN,
                PerpsAdjustBottomSheetDialogFragment.ACTION_REDUCE_MARGIN -> {
                    if (action == PerpsAdjustBottomSheetDialogFragment.ACTION_REDUCE_MARGIN &&
                        position.maxDecreaseMargin?.toBigDecimalOrNull()?.signum() == 0
                    ) {
                        toast(R.string.perps_no_reducible_margin)
                    } else {
                        PerpsMarginBottomSheetDialogFragment.newInstance(
                            position,
                            increase = action == PerpsAdjustBottomSheetDialogFragment.ACTION_ADD_MARGIN,
                            source = AnalyticsTracker.PerpsSource.PERPS_MARKET_DETAIL_ADJUST,
                        ).show(activity.supportFragmentManager, PerpsMarginBottomSheetDialogFragment.TAG)
                    }
                }
                PerpsAdjustBottomSheetDialogFragment.ACTION_ADD_POSITION -> {
                    isAddingProcessing = true
                    activity.showPerpsAddPosition(
                        viewModel = viewModel,
                        position = position,
                        market = market,
                        source = AnalyticsTracker.PerpsSource.PERPS_MARKET_DETAIL_ADJUST,
                        onDismiss = { isAddingProcessing = false },
                    )
                }
            }
        }
    }
    val adjustmentResultKey = currentPosition?.positionId?.let { PerpsAdjustBottomSheetDialogFragment.resultKey(it) }
    if (activity != null && adjustmentResultKey != null) {
        DisposableEffect(activity, lifecycleOwner, adjustmentResultKey) {
            val manager = activity.supportFragmentManager
            manager.setFragmentResultListener(adjustmentResultKey, lifecycleOwner) { _, result ->
                onAdjustment(result.getString(PerpsAdjustBottomSheetDialogFragment.RESULT_ACTION).orEmpty())
            }
            onDispose { manager.clearFragmentResultListener(adjustmentResultKey) }
        }
    }
    val hasLoadedOpenPositions = openPositions != null
    val closedPositions = allClosedPositions.filter { it.marketId == marketId }
    val timeFrameValues = listOf("1m", "5m", "15m", "1h", "4h", "1d", "1w")
    val timeFrameLabels = listOf(
        stringResource(R.string.minutes_count_short, 1),
        stringResource(R.string.minutes_count_short, 5),
        stringResource(R.string.minutes_count_short, 15),
        stringResource(R.string.hours_count_short, 1),
        stringResource(R.string.hours_count_short, 4),
        stringResource(R.string.days_count_short, 1),
        stringResource(R.string.weeks_count_short, 1),
    )
    var selectedTimeFrame by remember(timeFramePreferenceKey, timeFrameValues.size) {
        val savedIndex = preferences.getInt(timeFramePreferenceKey, DEFAULT_TIME_FRAME_INDEX)
        mutableIntStateOf(savedIndex.takeIf { it in timeFrameValues.indices } ?: DEFAULT_TIME_FRAME_INDEX)
    }
    val quoteColorReversed = context.defaultSharedPreferences
        .getBoolean(Constants.Account.PREF_QUOTE_COLOR, false)
    val risingColor = if (quoteColorReversed) MixinAppTheme.colors.walletRed else MixinAppTheme.colors.walletGreen
    val fallingColor = if (quoteColorReversed) MixinAppTheme.colors.walletGreen else MixinAppTheme.colors.walletRed

    LaunchedEffect(marketId) {
        viewModel.refreshFavoriteMarkets()
    }

    LaunchedEffect(
        isFavored,
        favoriteAnimationIntent,
        favoriteRequestResult,
        completedFavoriteAnimationIntentId,
    ) {
        val intent = favoriteAnimationIntent ?: return@LaunchedEffect
        if (
            shouldClearFavoriteAnimationIntent(
                intent = intent,
                requestResult = favoriteRequestResult,
                isFavored = isFavored,
                completedIntentId = completedFavoriteAnimationIntentId,
            )
        ) {
            favoriteAnimationIntent = null
            favoriteRequestResult = null
            isUpdatingFavorite = false
        }
    }

    LaunchedEffect(marketId, walletId, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (walletId.isNotEmpty()) {
                viewModel.startRefreshOrders(walletId, intervalMs = MARKET_REFRESH_INTERVAL_MS)
            }
            try {
                while (isActive) {
                    viewModel.loadMarketDetail(
                        marketId = marketId,
                        onSuccess = { data ->
                            market = data
                            isLoading = false
                        },
                        onError = {
                            isLoading = false
                        }
                    )
                    delay(MARKET_REFRESH_INTERVAL_MS)
                }
            } finally {
                viewModel.stopRefreshOrders()
            }
        }
    }

    LaunchedEffect(walletId, openPositions?.size) {
        if (walletId.isEmpty()) return@LaunchedEffect
        val lastCount = previousOpenPositionsCount
        val currentCount = openPositions?.size ?: return@LaunchedEffect
        if (lastCount != null && currentCount < lastCount) {
            viewModel.refreshOrders(walletId, limit = CLOSED_POSITION_PREVIEW_LIMIT)
        }
        previousOpenPositionsCount = currentCount
    }

    PageScaffold(
        title = displaySymbol,
        subtitleText = stringResource(R.string.Perpetual),
        verticalScrollable = false,
        pop = onBack,
        actions = {
            IconButton(
                onClick = {
                    if (isUpdatingFavorite) return@IconButton
                    isUpdatingFavorite = true
                    favoriteAnimationIntentId += 1
                    val intent =
                        MarketFavoriteAnimationIntent(
                            id = favoriteAnimationIntentId,
                            targetFavored = !isFavored,
                        )
                    favoriteAnimationIntent = intent
                    favoriteRequestResult = null
                    viewModel.updateMarketFavorite(marketId, isFavored) { success ->
                        if (favoriteAnimationIntent?.id == intent.id) {
                            favoriteRequestResult = success
                        }
                        if (success) {
                            AnalyticsTracker.trackMarketWatchlist(
                                adding = !isFavored,
                                type = AnalyticsTracker.MarketType.PERPS,
                                source = AnalyticsTracker.MarketWatchlistSource.MARKET_DETAIL,
                            )
                            toast(
                                context.getString(
                                    if (isFavored) {
                                        R.string.watchlist_remove_desc
                                    } else {
                                        R.string.watchlist_add_desc
                                    },
                                    tokenSymbol,
                                ),
                            )
                        }
                    }
                },
                enabled = !isUpdatingFavorite,
            ) {
                MarketFavoriteIcon(
                    isFavored = isFavored,
                    unselectedIconRes = R.drawable.ic_title_favorites,
                    contentDescription =
                        stringResource(
                            if (isFavored) {
                                R.string.Remove_from_Watchlist
                            } else {
                                R.string.Add_to_Watchlist
                            },
                        ),
                    modifier = Modifier.size(24.dp),
                    animationIntent = favoriteAnimationIntent,
                    onAnimationFinished = { completedFavoriteAnimationIntentId = it },
                )
            }
            IconButton(
                enabled = market != null,
                onClick = {
                    val currentMarket = market ?: return@IconButton
                    val manager = activity?.supportFragmentManager ?: return@IconButton
                    MarketShareBottomFragment.newInstance(currentMarket, timeFrameValues[selectedTimeFrame])
                        .show(manager, MarketShareBottomFragment.TAG)
                },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_share_arrow),
                    modifier = Modifier.size(24.dp),
                    contentDescription = stringResource(R.string.Share),
                    tint = MixinAppTheme.colors.icon,
                )
            }
        }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp)
                    .padding(bottom = 80.dp)
            ) {

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
                        .padding(16.dp)
                ) {
                    if (market != null) {
                        MarketDetailCard(
                            market = market!!,
                            marketId = marketId,
                            selectedTimeFrame = selectedTimeFrame,
                            timeFrameValues = timeFrameValues,
                            timeFrameLabels = timeFrameLabels,
                            onTimeFrameChange = { index ->
                                selectedTimeFrame = index
                                preferences.putInt(timeFramePreferenceKey, index)
                            }
                        )
                    } else if (isLoading) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(340.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(40.dp),
                                color = MixinAppTheme.colors.accent
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (currentPosition != null && market != null) {
                    val pnl = currentPosition.unrealizedPnl?.toBigDecimalOrNull() ?: BigDecimal.ZERO
                    val hasTakeProfit = !currentPosition.takeProfitPrice.isNullOrBlank()
                    val hasStopLoss = !currentPosition.stopLossPrice.isNullOrBlank()
                    var hideTakeProfitGuideUntil by remember(preferences) {
                        mutableStateOf(preferences.getTpSlGuideHideUntil(TpSlGuideType.TAKE_PROFIT))
                    }
                    var hideStopLossGuideUntil by remember(preferences) {
                        mutableStateOf(preferences.getTpSlGuideHideUntil(TpSlGuideType.STOP_LOSS))
                    }
                    var guideType by remember(currentPosition.positionId) {
                        mutableStateOf(
                            resolveTpSlGuideType(
                                pnl = pnl,
                                hasTakeProfit = hasTakeProfit,
                                hasStopLoss = hasStopLoss,
                                hideTakeProfitGuideUntil = hideTakeProfitGuideUntil,
                                hideStopLossGuideUntil = hideStopLossGuideUntil,
                                now = System.currentTimeMillis(),
                            )
                        )
                    }

                    SideEffect(hasTakeProfit, hasStopLoss, guideType) {
                        if ((guideType == TpSlGuideType.TAKE_PROFIT && hasTakeProfit) ||
                            (guideType == TpSlGuideType.STOP_LOSS && hasStopLoss)
                        ) {
                            guideType = null
                        }
                    }

                    fun showTpSlBottomSheetFromGuide(mode: PerpsTpSlBottomSheetDialogFragment.Mode) {
                        val activity = context as? FragmentActivity ?: return
                        val existingPrice = when (mode) {
                            PerpsTpSlBottomSheetDialogFragment.Mode.TAKE_PROFIT -> currentPosition.takeProfitPrice.orEmpty()
                            PerpsTpSlBottomSheetDialogFragment.Mode.STOP_LOSS -> currentPosition.stopLossPrice.orEmpty()
                        }
                        val requestMarginAmount = currentPosition.margin ?: currentPosition.openPayAmount.orEmpty()
                        PerpsTpSlBottomSheetDialogFragment.newInstance(
                            mode = mode,
                            price = existingPrice,
                            currentPrice = market?.last,
                            isLong = currentPosition.side.equals("long", ignoreCase = true),
                            marketIconUrl = currentPosition.iconUrl.orEmpty(),
                            marketSymbol = currentPosition.tokenSymbol ?: "",
                            marginAmount = requestMarginAmount,
                            leverage = currentPosition.leverage,
                            entryPrice = currentPosition.entryPrice,
                            marketId = currentPosition.marketId,
                            priceScale = currentPosition.priceScale,
                            liquidationPrice = resolveTpSlLiquidationBound(currentPosition.liquidationPrice) ?: return,
                            positionQuantity = currentPosition.quantity,
                            feeRate = currentPosition.feeRate,
                        ).setOnApply { value ->
                            val normalizedValue = value?.trim().orEmpty()
                            if (normalizedValue == existingPrice) return@setOnApply
                            if (normalizedValue.isEmpty() && existingPrice.isEmpty()) return@setOnApply
                            val requestedValue = normalizedValue.ifEmpty { "" }
                            // TP/SL update API treats null as "keep existing value" and empty string as "clear this side".
                            viewModel.setPositionTpSl(
                                positionId = currentPosition.positionId,
                                takeProfitPrice = when (mode) {
                                    PerpsTpSlBottomSheetDialogFragment.Mode.TAKE_PROFIT -> requestedValue
                                    PerpsTpSlBottomSheetDialogFragment.Mode.STOP_LOSS -> null
                                },
                                stopLossPrice = when (mode) {
                                    PerpsTpSlBottomSheetDialogFragment.Mode.TAKE_PROFIT -> null
                                    PerpsTpSlBottomSheetDialogFragment.Mode.STOP_LOSS -> requestedValue
                                },
                                onSuccess = {
                                    toast(context.getString(R.string.Successful))
                                },
                                onError = { errorCode, errorMessage ->
                                    toast(context.getMixinErrorStringByCode(errorCode, errorMessage))
                                },
                            )
                        }.show(activity.supportFragmentManager, PerpsTpSlBottomSheetDialogFragment.TAG)
                    }

                    guideType?.let { currentGuideType ->
                        PerpsTpSlGuideCard(
                            guideType = currentGuideType,
                            onClose = {
                                val until = preferences.hideTpSlGuide(currentGuideType)
                                if (currentGuideType == TpSlGuideType.TAKE_PROFIT) {
                                    hideTakeProfitGuideUntil = until
                                } else {
                                    hideStopLossGuideUntil = until
                                }
                                guideType = null
                            },
                            actionText = stringResource(
                                if (currentGuideType == TpSlGuideType.TAKE_PROFIT) {
                                    R.string.Take_Profit
                                } else {
                                    R.string.Stop_Loss
                                }
                            ),
                            onActionClick = {
                                showTpSlBottomSheetFromGuide(
                                    if (currentGuideType == TpSlGuideType.TAKE_PROFIT) {
                                        PerpsTpSlBottomSheetDialogFragment.Mode.TAKE_PROFIT
                                    } else {
                                        PerpsTpSlBottomSheetDialogFragment.Mode.STOP_LOSS
                                    }
                                )
                            },
                            layout = PerpsTpSlGuideCardLayout.DETAIL,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    OpenPositionCard(
                        position = currentPosition,
                        lastPrice = market?.last,
                        viewModel = viewModel,
                        onShare = {
                            onSharePosition(currentPosition)
                        },
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }

                if (market != null) {
                    if (currentPosition == null) {
                        HowPerpsWorksCard(
                            onLearnClick = {
                                AnalyticsTracker.trackPerpsGuide(AnalyticsTracker.PerpsSource.PERPS_DETAIL_CARD)
                                val activity = context as? FragmentActivity ?: return@HowPerpsWorksCard
                                PerpetualGuideBottomSheetDialogFragment.newInstance(
                                    PerpetualGuideBottomSheetDialogFragment.TAB_OVERVIEW
                                ).show(activity.supportFragmentManager, PerpetualGuideBottomSheetDialogFragment.TAG)
                            }
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    MarketInfoCard(
                        market = market!!,
                        onFundingRateTipClick = {
                            val activity = context as? FragmentActivity ?: return@MarketInfoCard
                            PerpetualGuideBottomSheetDialogFragment.newInstance(
                                PerpetualGuideBottomSheetDialogFragment.TAB_FUNDING_RATE
                            ).show(activity.supportFragmentManager, PerpetualGuideBottomSheetDialogFragment.TAG)
                        }
                    )
                }

                if (closedPositions.isNotEmpty() && market != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    ClosedPositionsSection(
                        positions = closedPositions,
                        quoteColorReversed = quoteColorReversed,
                        onViewAll = {
                            val activity = context as? FragmentActivity ?: return@ClosedPositionsSection
                            activity.supportFragmentManager.navigateToPerpsRoute(
                                AllPositionsFragment.newClosedInstance(AnalyticsTracker.PerpsSource.PERPS_MARKET_DETAIL),
                                AllPositionsFragment.TAG,
                                android.R.id.content,
                                animate = false,
                            )
                        },
                        onPositionClick = { position ->
                            val activity = context as? FragmentActivity ?: return@ClosedPositionsSection
                            activity.supportFragmentManager.navigateToPerpsRoute(
                                PositionDetailFragment.newInstance(position, AnalyticsTracker.PerpsSource.PERPS_MARKET_DETAIL),
                                PositionDetailFragment.TAG,
                                android.R.id.content,
                            )
                        }
                    )
                }

                if (currentPosition != null && market != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    HowPerpsWorksCard(
                        onLearnClick = {
                            AnalyticsTracker.trackPerpsGuide(AnalyticsTracker.PerpsSource.PERPS_DETAIL_CARD)
                            val activity = context as? FragmentActivity ?: return@HowPerpsWorksCard
                            PerpetualGuideBottomSheetDialogFragment.newInstance(
                                PerpetualGuideBottomSheetDialogFragment.TAB_OVERVIEW
                            ).show(activity.supportFragmentManager, PerpetualGuideBottomSheetDialogFragment.TAG)
                        }
                    )
                }

                val description = market?.descriptions?.let { descriptions ->
                    selectLocalizedMarketDescription(descriptions, Locale.getDefault().language)
                }
                if (!description.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    MarketAboutSection(description)
                }

                Spacer(modifier = Modifier.height(16.dp))
            }

            val bottomActionsReady = market != null && hasLoadedOpenPositions
            val bottomActionAlpha = remember { Animatable(0f) }
            LaunchedEffect(bottomActionsReady) {
                if (bottomActionsReady) {
                    bottomActionAlpha.animateTo(1f, tween(durationMillis = 200))
                } else {
                    bottomActionAlpha.snapTo(0f)
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(MixinAppTheme.colors.background)
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp, top = 16.dp)
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    PerpsBottomActionPlaceholder()
                    if (bottomActionsReady) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer { alpha = bottomActionAlpha.value }
                                .background(MixinAppTheme.colors.background),
                        ) {
                if (currentPosition != null) {
                        val isOpen = currentPosition.state == PerpsPosition.STATE_OPEN
                        val isAdding = currentPosition.state == PerpsPosition.STATE_ADDING
                        val isPending = currentPosition.state == PerpsPosition.STATE_OPENING || isAdding
                        if (isPending) {
                            MixinButton(
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .fillMaxWidth()
                                    .height(48.dp),
                                enabled = false,
                                onClick = {},
                                backgroundColor = MixinAppTheme.colors.backgroundWindow,
                                contentColor = MixinAppTheme.colors.textAssist,
                                shape = RoundedCornerShape(32.dp),
                            ) {
                                Text(
                                    fontSize = 16.sp,
                                    text = stringResource(if (isAdding) R.string.adding_position else R.string.Pending),
                                )
                            }
                        } else if (isOpen) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                MixinButton(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                    enabled = !isAddingProcessing,
                                    onClick = {
                                        if (isAddingProcessing) return@MixinButton
                                        val activity = context as? FragmentActivity ?: return@MixinButton
                                        if (activity.supportFragmentManager.findFragmentByTag(PerpsAdjustBottomSheetDialogFragment.TAG) != null) return@MixinButton
                                        PerpsAdjustBottomSheetDialogFragment.newInstance(currentPosition.positionId)
                                            .show(activity.supportFragmentManager, PerpsAdjustBottomSheetDialogFragment.TAG)
                                    },
                                    backgroundColor = MixinAppTheme.colors.walletGreen,
                                    contentColor = Color.White,
                                    shape = RoundedCornerShape(32.dp),
                                ) {
                                    Text(
                                        fontSize = 16.sp,
                                        text = stringResource(R.string.perps_adjust),
                                    )
                                }

                                MixinButton(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                    enabled = true,
                                    onClick = {
                                        val activity = context as? FragmentActivity ?: return@MixinButton
                                        AnalyticsTracker.trackPerpsCloseStart(AnalyticsTracker.PerpsCloseType.SINGLE)
                                        PerpsReduceBottomSheetDialogFragment.newInstance(currentPosition)
                                            .show(activity.supportFragmentManager, PerpsReduceBottomSheetDialogFragment.TAG)
                                    },
                                    backgroundColor = MixinAppTheme.colors.accent,
                                    contentColor = Color.White,
                                    shape = RoundedCornerShape(32.dp),
                                ) {
                                    Text(
                                        fontSize = 16.sp,
                                        text = stringResource(R.string.Close_Position),
                                    )
                                }
                            }
                        } else {
                            MixinButton(
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .wrapContentWidth()
                                    .height(48.dp),
                                enabled = false,
                                onClick = {},
                                backgroundColor = MixinAppTheme.colors.backgroundWindow,
                                contentColor = MixinAppTheme.colors.textAssist,
                                shape = RoundedCornerShape(32.dp),
                                contentPadding = PaddingValues(horizontal = 32.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    fontSize = 16.sp,
                                    text = stringResource(R.string.Opening),
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            MixinButton(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                                onClick = {
                                    PerpsActivity.showOpenPosition(
                                        context = context,
                                        marketId = marketId,
                                        marketSymbol = marketSymbol,
                                        marketDisplaySymbol = market?.displaySymbol ?: marketSymbol,
                                        marketTokenSymbol = market?.tokenSymbol ?: "",
                                        isLong = true,
                                        source = AnalyticsTracker.PerpsSource.PERPS_MARKET_DETAIL,
                                        returnToDetail = true,
                                        leaderPositionId = leaderPositionId,
                                    )
                                },
                                backgroundColor = risingColor,
                                contentColor = Color.White,
                                shape = RoundedCornerShape(32.dp),
                            ) {
                                Text(
                                    fontSize = 16.sp,
                                    text = stringResource(R.string.Long),
                                )
                            }

                            MixinButton(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                                onClick = {
                                    PerpsActivity.showOpenPosition(
                                        context = context,
                                        marketId = marketId,
                                        marketSymbol = marketSymbol,
                                        marketDisplaySymbol = market?.displaySymbol ?: marketSymbol,
                                        marketTokenSymbol = market?.tokenSymbol ?: "",
                                        isLong = false,
                                        source = AnalyticsTracker.PerpsSource.PERPS_MARKET_DETAIL,
                                        returnToDetail = true,
                                        leaderPositionId = leaderPositionId,
                                    )
                                },
                                backgroundColor = fallingColor,
                                contentColor = Color.White,
                                shape = RoundedCornerShape(32.dp),
                            ) {
                                Text(
                                    fontSize = 16.sp,
                                    text = stringResource(R.string.Short),
                                )
                            }
                        }
                    }
                }
            }
                }
            }
        }
    }
}

@Composable
private fun PerpsBottomActionPlaceholder() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(2) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .background(MixinAppTheme.colors.backgroundWindow, RoundedCornerShape(32.dp)),
            )
        }
    }
}

@Composable
private fun MarketAboutSection(description: String) {
    val textAssist = MixinAppTheme.colors.textAssist.toArgb()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Text(
            text = stringResource(R.string.About),
            fontSize = 14.sp,
            color = MixinAppTheme.colors.textMinor,
        )
        Spacer(modifier = Modifier.height(10.dp))
        AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = { context ->
                MarketDescriptionTextView(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(textAssist)
                    breakStrategy = Layout.BREAK_STRATEGY_HIGH_QUALITY
                    hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
                }
            },
            update = { view ->
                view.setTextColor(textAssist)
                view.setMarketDescription(description)
            },
        )
    }
}

@Composable
private fun HowPerpsWorksCard(
    onLearnClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .clickable { onLearnClick() }
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(painter = painterResource(id = R.drawable.ic_perps_help), contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.how_perps_works),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = MixinAppTheme.colors.textPrimary
                )
                Text(
                    text = stringResource(R.string.learn_how_to_trade_perps),
                    fontSize = 14.sp,
                    color = MixinAppTheme.colors.textAssist
                )
            }
        }
    }
}

@Composable
private fun MarketInfoCard(
    market: PerpsMarket,
    onFundingRateTipClick: () -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val nextFundingAtMillis = remember(market.nextFundingAt) {
        market.nextFundingAt
            .takeIf { it.isNotBlank() }
            ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
    }
    var fundingRemainingSeconds by remember(nextFundingAtMillis) {
        mutableStateOf(nextFundingAtMillis?.let { calculateFundingRemainingSeconds(it, System.currentTimeMillis()) })
    }

    LaunchedEffect(nextFundingAtMillis, lifecycleOwner) {
        val targetMillis = nextFundingAtMillis ?: return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                val remainingSeconds = calculateFundingRemainingSeconds(targetMillis, System.currentTimeMillis())
                fundingRemainingSeconds = remainingSeconds
                if (remainingSeconds == 0L) break
                delay(1_000L)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(R.string.Volume_24H).uppercase(),
            fontSize = 14.sp,
            color = MixinAppTheme.colors.textAssist
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = formatVolume(market.volume),
            fontSize = 16.sp,
            color = MixinAppTheme.colors.textPrimary
        )

        if (market.openInterest.toBigDecimalOrNull()?.let { it.signum() != 0 } == true) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.Open_Interest).uppercase(),
                fontSize = 14.sp,
                color = MixinAppTheme.colors.textAssist
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = formatOpenInterest(market.openInterest, market.markPrice),
                fontSize = 16.sp,
                color = MixinAppTheme.colors.textPrimary
            )
        }

        if (BuildConfig.DEBUG) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.Debug_Mark_Price).uppercase(),
                fontSize = 14.sp,
                color = MixinAppTheme.colors.textAssist
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = formatPerpsPrice(market.markPrice, market.priceScale),
                fontSize = 16.sp,
                color = MixinAppTheme.colors.textPrimary
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        val fundingRateTitle = if (market.fundingIntervalHours > 0) {
            stringResource(R.string.perps_funding_title_interval, market.fundingIntervalHours)
        } else {
            stringResource(R.string.Funding_Rate)
        }
        PerpsInfoLabel(
            text = fundingRateTitle.uppercase(),
            onTipClick = onFundingRateTipClick,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = formatFundingRate(market.fundingRate),
            fontSize = 16.sp,
            color = MixinAppTheme.colors.textPrimary
        )
        fundingRemainingSeconds?.takeIf { it > 0L }?.let { remainingSeconds ->
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val intervalSeconds = market.fundingIntervalHours.toLong() * 60L * 60L
                val progress = if (intervalSeconds > 0L) {
                    (1f - remainingSeconds.toFloat() / intervalSeconds).coerceIn(0f, 1f)
                } else {
                    0f
                }
                CircularProgressIndicator(
                    progress = progress,
                    modifier = Modifier.size(14.dp),
                    color = MixinAppTheme.colors.textAssist,
                    backgroundColor = MixinAppTheme.colors.borderColor,
                    strokeWidth = 2.dp,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = formatFundingCountdown(remainingSeconds),
                    fontSize = 14.sp,
                    color = MixinAppTheme.colors.textAssist,
                )
            }
        }
    }
}

private fun calculateFundingRemainingSeconds(targetMillis: Long, nowMillis: Long): Long {
    if (targetMillis <= nowMillis) return 0L
    return (targetMillis - nowMillis - 1L) / 1_000L + 1L
}

private fun formatFundingCountdown(remainingSeconds: Long): String {
    val seconds = remainingSeconds.coerceAtLeast(0L)
    val hours = seconds / 3_600L
    val minutes = seconds % 3_600L / 60L
    val secondsPart = seconds % 60L
    return listOf(hours, minutes, secondsPart).joinToString(":") { it.toString().padStart(2, '0') }
}

@Composable
private fun formatVolume(
    volume: String,
): String {
    return try {
        val vol = BigDecimal(volume)
        "$PERPS_USD_SYMBOL${vol.numberFormatCompact()}"
    } catch (e: NumberFormatException) {
        stringResource(R.string.N_A)
    }
}

@Composable
private fun formatOpenInterest(
    openInterest: String,
    markPrice: String,
): String {
    return try {
        val notionalValue = BigDecimal(openInterest).multiply(BigDecimal(markPrice))
        "$PERPS_USD_SYMBOL${notionalValue.numberFormatCompact()}"
    } catch (e: NumberFormatException) {
        stringResource(R.string.N_A)
    }
}

private fun formatFundingRate(fundingRate: String): String {
    return runCatching {
        BigDecimal(fundingRate).multiply(BigDecimal(100)).stripTrailingZeros().toPlainString() + "%"
    }.getOrElse { fundingRate }
}

@Composable
private fun MarketDetailCard(
    market: PerpsMarket,
    marketId: String,
    selectedTimeFrame: Int,
    timeFrameValues: List<String>,
    timeFrameLabels: List<String>,
    onTimeFrameChange: (Int) -> Unit,
) {
    val context = LocalContext.current
    val quoteColorReversed = context.defaultSharedPreferences
        .getBoolean(Constants.Account.PREF_QUOTE_COLOR, false)
    val risingColor = if (quoteColorReversed) MixinAppTheme.colors.marketRed else MixinAppTheme.colors.marketGreen
    val fallingColor = if (quoteColorReversed) MixinAppTheme.colors.marketGreen else MixinAppTheme.colors.marketRed

    val changePercent = market.changePercent()
    val isPositive = changePercent >= BigDecimal.ZERO
    val changeColor = if (isPositive) risingColor else fallingColor
    val changeText = formatPerpsSignedPercent(changePercent)
    val preferences = remember(context) { context.defaultSharedPreferences }
    var showMarkPrice by remember(preferences) {
        mutableStateOf(preferences.getBoolean(PREF_MARKET_DETAIL_MARK_PRICE, false))
    }
    var priceMenuExpanded by remember { mutableStateOf(false) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == PREF_MARKET_DETAIL_MARK_PRICE) {
                showMarkPrice = preferences.getBoolean(PREF_MARKET_DETAIL_MARK_PRICE, false)
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        showMarkPrice = preferences.getBoolean(PREF_MARKET_DETAIL_MARK_PRICE, false)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val displayPrice = if (showMarkPrice) market.markPrice else market.last

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Box {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { priceMenuExpanded = true }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(if (showMarkPrice) R.string.perps_mark_price else R.string.perps_last_price),
                            fontSize = 14.sp,
                            color = MixinAppTheme.colors.textAssist,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            painter = painterResource(R.drawable.ic_type_down),
                            contentDescription = null,
                            tint = MixinAppTheme.colors.iconGray,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = priceMenuExpanded,
                        onDismissRequest = { priceMenuExpanded = false },
                        modifier = Modifier.background(MixinAppTheme.colors.background),
                    ) {
                        listOf(false, true).forEach { markPrice ->
                            DropdownMenuItem(onClick = {
                                showMarkPrice = markPrice
                                preferences.putBoolean(PREF_MARKET_DETAIL_MARK_PRICE, markPrice)
                                priceMenuExpanded = false
                            }) {
                                if (showMarkPrice == markPrice) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_check_black_24dp),
                                        contentDescription = null,
                                        tint = MixinAppTheme.colors.textPrimary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                } else {
                                    Spacer(modifier = Modifier.size(20.dp))
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(if (markPrice) R.string.perps_mark_price else R.string.perps_last_price),
                                    color = MixinAppTheme.colors.textPrimary,
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(7.dp))
                RollingNumberText(
                    text = formatPerpsPrice(displayPrice, market.priceScale),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.W500,
                    color = MixinAppTheme.colors.textPrimary,
                    flashUpColor = risingColor,
                    flashDownColor = fallingColor,
                )
                Spacer(modifier = Modifier.height(8.dp))
                RollingNumberText(
                    text = changeText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = changeColor,
                )
            }

            CoilImage(
                model = market.iconUrl,
                placeholder = R.drawable.ic_avatar_place_holder,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape),
                contentScale = ContentScale.Crop
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .clipToBounds()
        ) {
            CandleChart(
                marketId = marketId,
                timeFrame = timeFrameValues[selectedTimeFrame],
                marketPrice = market.last,
                priceScale = market.priceScale,
                availableTimeFrames = timeFrameValues,
                onTimeFrameChange = { targetTimeFrame ->
                    val targetIndex = timeFrameValues.indexOf(targetTimeFrame)
                    if (targetIndex >= 0 && targetIndex != selectedTimeFrame) {
                        onTimeFrameChange(targetIndex)
                    }
                },
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        TimeFrameSelector(
            labels = timeFrameLabels,
            selectedIndex = selectedTimeFrame,
            onSelect = onTimeFrameChange,
        )
    }
}

private val TimeFrameIndicatorSpec = spring(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow,
    visibilityThreshold = 0.001f,
)

/**
 * Pill position for [TimeFrameSelector]. Item geometry is written by the selector's measure pass into plain
 * fields, so layout never feeds back into composition; [targetIndex] and [progress] are only read during layout.
 */
private class TimeFrameIndicatorState(selectedIndex: Int) {
    var itemLefts = IntArray(0)
        private set
    var itemWidths = IntArray(0)
        private set
    var targetIndex by mutableIntStateOf(selectedIndex)
        private set
    val progress = Animatable(1f)
    var displayedLeft = 0f
    var displayedWidth = 0f
    var measured = false
    private var fromLeft = 0f
    private var fromWidth = 0f

    fun ensureCapacity(count: Int) {
        if (itemLefts.size != count) {
            itemLefts = IntArray(count)
            itemWidths = IntArray(count)
        }
    }

    fun itemCenter(index: Int): Float? =
        if (measured && index in itemLefts.indices) itemLefts[index] + itemWidths[index] / 2f else null

    /** Interpolates from where the pill was when the selection changed toward the target item. */
    fun resolve(targetLeft: Int, targetWidth: Int, fraction: Float) {
        displayedLeft = fromLeft + (targetLeft - fromLeft) * fraction
        displayedWidth = fromWidth + (targetWidth - fromWidth) * fraction
    }

    suspend fun animateTo(index: Int) {
        if (index != targetIndex) {
            fromLeft = displayedLeft
            fromWidth = displayedWidth
            // Reset progress before moving the target so no frame shows the pill at the new item early.
            progress.snapTo(if (measured) 0f else 1f)
            targetIndex = index
        }
        progress.animateTo(1f, TimeFrameIndicatorSpec)
    }
}

/** Segmented time-frame picker: a grey track with a pill that slides to the selected option. */
@Composable
private fun TimeFrameSelector(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val indicator = remember { TimeFrameIndicatorState(selectedIndex) }

    LaunchedEffect(selectedIndex) {
        launch {
            snapshotFlow { scrollState.viewportSize to scrollState.maxValue }
                .collectLatest { (viewportWidth, maxScroll) ->
                    if (viewportWidth <= 0) return@collectLatest
                    val center = indicator.itemCenter(selectedIndex) ?: return@collectLatest
                    val centeredOffset = center + with(density) { 3.dp.toPx() } - viewportWidth / 2f
                    scrollState.animateScrollTo(centeredOffset.roundToInt().coerceIn(0, maxScroll))
                }
        }
        indicator.animateTo(selectedIndex)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(21.dp))
            .background(MixinAppTheme.colors.backgroundWindow),
    ) {
        // fillMaxWidth before horizontalScroll keeps the viewport width as the content's minWidth,
        // so items can share the track evenly within the same measure pass.
        ComposeLayout(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .padding(3.dp),
            content = {
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .background(MixinAppTheme.colors.background, RoundedCornerShape(18.dp))
                )
                labels.forEachIndexed { index, label ->
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onSelect(index) }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            fontSize = 14.sp,
                            fontWeight = if (index == selectedIndex) FontWeight.SemiBold else FontWeight.Medium,
                            color = MixinAppTheme.colors.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                for (index in 1 until labels.size) {
                    // Hide the divider next to the selected pill.
                    val showDivider = index != selectedIndex && index - 1 != selectedIndex
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(12.dp)
                            .background(if (showDivider) MixinAppTheme.colors.borderColor else Color.Transparent)
                    )
                }
            },
        ) { measurables, constraints ->
            val count = labels.size
            val dividerPlaceables = List(max(count - 1, 0)) { measurables[1 + count + it].measure(Constraints(maxHeight = constraints.maxHeight)) }
            val dividersWidth = dividerPlaceables.sumOf { it.width }
            // Share the track evenly when all options fit; narrower screens or large fonts fall back to horizontal scroll.
            val itemMinWidth = if (count > 0) ((constraints.minWidth - dividersWidth) / count).coerceAtLeast(0) else 0
            val itemConstraints = Constraints(minWidth = itemMinWidth, maxHeight = constraints.maxHeight)
            val itemPlaceables = List(count) { measurables[1 + it].measure(itemConstraints) }

            indicator.ensureCapacity(count)
            var x = 0
            var height = constraints.minHeight
            for (i in 0 until count) {
                if (i > 0) {
                    height = max(height, dividerPlaceables[i - 1].height)
                    x += dividerPlaceables[i - 1].width
                }
                indicator.itemLefts[i] = x
                indicator.itemWidths[i] = itemPlaceables[i].width
                height = max(height, itemPlaceables[i].height)
                x += itemPlaceables[i].width
            }
            val width = max(x, constraints.minWidth)

            val indicatorPlaceable = if (count > 0) {
                val target = indicator.targetIndex.coerceIn(0, count - 1)
                indicator.resolve(indicator.itemLefts[target], indicator.itemWidths[target], indicator.progress.value)
                indicator.measured = true
                val indicatorWidth = indicator.displayedWidth.roundToInt().coerceAtLeast(0)
                measurables[0].measure(Constraints(minWidth = indicatorWidth, maxWidth = indicatorWidth, maxHeight = constraints.maxHeight))
            } else {
                null
            }

            layout(width, height) {
                indicatorPlaceable?.placeRelative(indicator.displayedLeft.roundToInt(), 0)
                for (i in 0 until count) {
                    if (i > 0) {
                        val divider = dividerPlaceables[i - 1]
                        divider.placeRelative(indicator.itemLefts[i] - divider.width, (height - divider.height) / 2)
                    }
                    val item = itemPlaceables[i]
                    item.placeRelative(indicator.itemLefts[i], (height - item.height) / 2)
                }
            }
        }
    }
}

@Composable
private fun OpenPositionCard(
    position: PerpsPositionItem,
    lastPrice: String?,
    viewModel: PerpetualViewModel,
    onShare: () -> Unit,
) {
    val context = LocalContext.current
    val quoteColorReversed = context.defaultSharedPreferences
        .getBoolean(Constants.Account.PREF_QUOTE_COLOR, false)
    val risingColor = if (quoteColorReversed) MixinAppTheme.colors.marketRed else MixinAppTheme.colors.marketGreen
    val fallingColor = if (quoteColorReversed) MixinAppTheme.colors.marketGreen else MixinAppTheme.colors.marketRed
    val pnl = position.unrealizedPnl?.toBigDecimalOrNull() ?: BigDecimal.ZERO
    val roe = (position.roe?.toBigDecimalOrNull() ?: BigDecimal.ZERO).multiply(BigDecimal(100))
    val isProfit = pnl >= BigDecimal.ZERO
    val pnlColor = if (isProfit) risingColor else fallingColor

    val isLong = position.side.equals("long", ignoreCase = true)
    val directionColor = if (isLong) risingColor else fallingColor

    val quantity = position.quantity.toBigDecimalOrNull() ?: BigDecimal.ZERO
    val marginAmount = position.margin?.toBigDecimalOrNull() ?: BigDecimal.ZERO
    val amountValue = marginAmount
    val currentPrice = position.markPrice.orEmpty()
        .ifBlank { position.entryPrice }
        .toBigDecimalOrNull() ?: BigDecimal.ZERO
    val positionValue = quantity.abs().multiply(currentPrice)
    var tpSlLoadingMode by remember(position.positionId) {
        mutableStateOf<PerpsTpSlBottomSheetDialogFragment.Mode?>(null)
    }

    val entryPrice = position.entryPrice.toBigDecimalOrNull() ?: BigDecimal.ZERO
    val liquidationPriceText = position.liquidationPrice
        ?.takeIf { it.isNotBlank() }
        ?.let { formatPerpsPrice(it, position.priceScale) }
        ?: "--"
    val compactTextStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))

    fun showTpSlGuide() {
        val activity = context as? FragmentActivity ?: return
        PerpetualGuideBottomSheetDialogFragment.newInstance(
            PerpetualGuideBottomSheetDialogFragment.TAB_TP_SL
        ).show(activity.supportFragmentManager, PerpetualGuideBottomSheetDialogFragment.TAG)
    }

    fun showTpSlBottomSheet(mode: PerpsTpSlBottomSheetDialogFragment.Mode) {
        val activity = context as? FragmentActivity ?: return
        val existingPrice = when (mode) {
            PerpsTpSlBottomSheetDialogFragment.Mode.TAKE_PROFIT -> position.takeProfitPrice.orEmpty()
            PerpsTpSlBottomSheetDialogFragment.Mode.STOP_LOSS -> position.stopLossPrice.orEmpty()
        }
        val requestMarginAmount = position.margin ?: position.openPayAmount.orEmpty()

        PerpsTpSlBottomSheetDialogFragment.newInstance(
            mode = mode,
            price = existingPrice,
            currentPrice = lastPrice,
            isLong = isLong,
            marketIconUrl = position.iconUrl.orEmpty(),
            marketSymbol = position.tokenSymbol ?: "",
            marginAmount = requestMarginAmount,
            leverage = position.leverage,
            entryPrice = position.entryPrice,
            marketId = position.marketId,
            priceScale = position.priceScale,
            liquidationPrice = resolveTpSlLiquidationBound(position.liquidationPrice) ?: return,
            positionQuantity = position.quantity,
            feeRate = position.feeRate,
        ).setOnApply { value ->
            val normalizedValue = value?.trim().orEmpty()
            if (normalizedValue == existingPrice) {
                return@setOnApply
            }
            if (normalizedValue.isEmpty() && existingPrice.isEmpty()) {
                return@setOnApply
            }

            tpSlLoadingMode = mode
            val requestedValue = normalizedValue.ifEmpty { "" }
            // TP/SL update API treats null as "keep existing value" and empty string as "clear this side".
            viewModel.setPositionTpSl(
                positionId = position.positionId,
                takeProfitPrice = when (mode) {
                    PerpsTpSlBottomSheetDialogFragment.Mode.TAKE_PROFIT -> requestedValue
                    PerpsTpSlBottomSheetDialogFragment.Mode.STOP_LOSS -> null
                },
                stopLossPrice = when (mode) {
                    PerpsTpSlBottomSheetDialogFragment.Mode.TAKE_PROFIT -> null
                    PerpsTpSlBottomSheetDialogFragment.Mode.STOP_LOSS -> requestedValue
                },
                onSuccess = {
                    tpSlLoadingMode = null
                    toast(context.getString(R.string.Successful))
                },
                onError = { errorCode, errorMessage ->
                    tpSlLoadingMode = null
                    toast(context.getMixinErrorStringByCode(errorCode, errorMessage))
                },
            )
        }.show(activity.supportFragmentManager, PerpsTpSlBottomSheetDialogFragment.TAG)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.perps_position),
                fontSize = 14.sp,
                style = compactTextStyle,
                fontWeight = FontWeight.W400,
                color = MixinAppTheme.colors.textMinor
            )
            if (!position.leaderPositionId.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(4.dp))
                val copyingColor = colorResource(R.color.text_quote_orange)
                Text(
                    text = stringResource(R.string.perps_copy_trade),
                    color = copyingColor,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.W500,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(copyingColor.copy(alpha = 0.1f))
                        .clickable {
                            UrlInterpreterActivity.show(context, Uri.parse("mixin://users/44bef2fb-0d9d-44b1-bb1f-fef747f0d4ee?action=open&page=follow&position_id=${position.positionId}"))
                        }
                        .padding(horizontal = 3.dp, vertical = 1.dp),
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Icon(
                painter = painterResource(id = R.drawable.ic_share_arrow),
                contentDescription = null,
                tint = MixinAppTheme.colors.accent,
                modifier = Modifier
                    .size(24.dp)
                    .clickable(onClick = onShare),
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.perps_unrealized_pnl).uppercase(),
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    style = compactTextStyle,
                    color = MixinAppTheme.colors.textAssist
                )
                Text(
                    text = stringResource(R.string.Direction).uppercase(),
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    style = compactTextStyle,
                    color = MixinAppTheme.colors.textAssist
                )
            }
            Spacer(modifier = Modifier.height(7.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${formatPerpsSignedRawUsdDecimal(pnl)} (${formatPerpsSignedPercent(roe, withSign = false)})",
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    style = compactTextStyle,
                    color = pnlColor
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(directionColor)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (isLong) stringResource(R.string.Long) else stringResource(R.string.Short),
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            style = compactTextStyle,
                            color = Color.White
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "${position.leverage}x",
                        fontSize = 14.sp,
                        lineHeight = 17.sp,
                        style = compactTextStyle,
                        color = MixinAppTheme.colors.textPrimary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactPerpsInfoLabel(
                    text = stringResource(R.string.position_size).uppercase(),
                    compactTextStyle = compactTextStyle,
                    onTipClick = {
                        val activity = context as? FragmentActivity ?: return@CompactPerpsInfoLabel
                        PerpetualGuideBottomSheetDialogFragment.newInstance(
                            PerpetualGuideBottomSheetDialogFragment.TAB_POSITION
                        ).show(activity.supportFragmentManager, PerpetualGuideBottomSheetDialogFragment.TAG)
                    },
                )
                CompactPerpsInfoLabel(
                    text = stringResource(R.string.Margin).uppercase(),
                    compactTextStyle = compactTextStyle,
                    onTipClick = {
                        val activity = context as? FragmentActivity ?: return@CompactPerpsInfoLabel
                        PerpsInfoBottomSheetDialogFragment.newInstance(
                            R.string.Margin,
                            R.string.perps_margin_description,
                        ).show(activity.supportFragmentManager, PerpsInfoBottomSheetDialogFragment.TAG)
                    },
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${formatPerpsQuantity(quantity.abs())} ${position.tokenSymbol} (${formatPerpsUsdDecimal(positionValue)})",
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    style = compactTextStyle,
                    color = MixinAppTheme.colors.textPrimary
                )
                Text(
                    text = formatPerpsUsdDecimal(amountValue),
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    style = compactTextStyle,
                    color = MixinAppTheme.colors.textPrimary
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactPerpsInfoLabel(
                    text = stringResource(R.string.Take_Profit).uppercase(),
                    compactTextStyle = compactTextStyle,
                    onTipClick = ::showTpSlGuide,
                )
                CompactPerpsInfoLabel(
                    text = stringResource(R.string.Stop_Loss).uppercase(),
                    compactTextStyle = compactTextStyle,
                    onTipClick = ::showTpSlGuide,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TpSlActionCell(
                    modifier = Modifier.weight(1f),
                    value = formatMarketTpSlDisplayValue(position.takeProfitPrice, position.priceScale),
                    loading = tpSlLoadingMode == PerpsTpSlBottomSheetDialogFragment.Mode.TAKE_PROFIT,
                    compactTextStyle = compactTextStyle,
                    onClick = {
                        showTpSlBottomSheet(PerpsTpSlBottomSheetDialogFragment.Mode.TAKE_PROFIT)
                    },
                    onDelete = {
                        tpSlLoadingMode = PerpsTpSlBottomSheetDialogFragment.Mode.TAKE_PROFIT
                        viewModel.setPositionTpSl(
                            positionId = position.positionId,
                            takeProfitPrice = "",
                            stopLossPrice = null,
                            onSuccess = {
                                tpSlLoadingMode = null
                                toast(context.getString(R.string.Successful))
                            },
                            onError = { errorCode, errorMessage ->
                                tpSlLoadingMode = null
                                toast(context.getMixinErrorStringByCode(errorCode, errorMessage))
                            },
                        )
                    },
                )
                Spacer(modifier = Modifier.width(12.dp))
                TpSlActionCell(
                    modifier = Modifier.weight(1f),
                    value = formatMarketTpSlDisplayValue(position.stopLossPrice, position.priceScale),
                    loading = tpSlLoadingMode == PerpsTpSlBottomSheetDialogFragment.Mode.STOP_LOSS,
                    compactTextStyle = compactTextStyle,
                    alignment = Alignment.End,
                    onClick = {
                        showTpSlBottomSheet(PerpsTpSlBottomSheetDialogFragment.Mode.STOP_LOSS)
                    },
                    onDelete = {
                        tpSlLoadingMode = PerpsTpSlBottomSheetDialogFragment.Mode.STOP_LOSS
                        viewModel.setPositionTpSl(
                            positionId = position.positionId,
                            takeProfitPrice = null,
                            stopLossPrice = "",
                            onSuccess = {
                                tpSlLoadingMode = null
                                toast(context.getString(R.string.Successful))
                            },
                            onError = { errorCode, errorMessage ->
                                tpSlLoadingMode = null
                                toast(context.getMixinErrorStringByCode(errorCode, errorMessage))
                            },
                        )
                    },
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(10.dp))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(R.string.Details),
            fontSize = 14.sp,
            style = compactTextStyle,
            color = MixinAppTheme.colors.textMinor,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.Entry_Price).uppercase(),
            fontSize = 12.sp,
            lineHeight = 14.sp,
            style = compactTextStyle,
            color = MixinAppTheme.colors.textAssist,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = formatPerpsPrice(entryPrice, position.priceScale),
            fontSize = 14.sp,
            lineHeight = 17.sp,
            style = compactTextStyle,
            color = MixinAppTheme.colors.textPrimary,
        )
        Spacer(modifier = Modifier.height(16.dp))
        CompactPerpsInfoLabel(
            text = stringResource(R.string.Liquidation_Price).uppercase(),
            compactTextStyle = compactTextStyle,
            onTipClick = {
                val activity = context as? FragmentActivity ?: return@CompactPerpsInfoLabel
                PerpetualGuideBottomSheetDialogFragment.newInstance(
                    PerpetualGuideBottomSheetDialogFragment.TAB_LIQUIDATION,
                ).show(activity.supportFragmentManager, PerpetualGuideBottomSheetDialogFragment.TAG)
            },
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = liquidationPriceText,
            fontSize = 14.sp,
            lineHeight = 17.sp,
            style = compactTextStyle,
            color = MixinAppTheme.colors.textPrimary,
        )
        liquidationDistancePercent(position.liquidationPrice, position.markPrice)?.let { distance ->
            Spacer(Modifier.height(6.dp))
            val hint = stringResource(
                if (isLong) R.string.perps_liquidation_price_down_description else R.string.perps_liquidation_price_up_description,
                distance,
            )
            val distanceColor = MixinAppTheme.colors.textPrimary
            Text(
                text = buildAnnotatedString {
                    append(hint)
                    val start = hint.indexOf(distance)
                    if (start >= 0) addStyle(SpanStyle(color = distanceColor), start, start + distance.length)
                },
                fontSize = 12.sp,
                color = MixinAppTheme.colors.textAssist,
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        CompactPerpsInfoLabel(
            text = stringResource(R.string.perps_funding_payments).uppercase(),
            compactTextStyle = compactTextStyle,
            onTipClick = {
                val activity = context as? FragmentActivity ?: return@CompactPerpsInfoLabel
                PerpsInfoBottomSheetDialogFragment.newInstance(
                    R.string.perps_funding_payments,
                    R.string.perps_funding_payments_description,
                ).show(activity.supportFragmentManager, PerpsInfoBottomSheetDialogFragment.TAG)
            },
        )
        Spacer(modifier = Modifier.height(10.dp))
        val fundingAmount = position.fundingAmount?.toBigDecimalOrNull()
        Text(
            text = fundingAmount?.let(::formatPerpsSignedRawUsdDecimal) ?: "--",
            fontSize = 14.sp,
            lineHeight = 17.sp,
            style = compactTextStyle,
            color = when {
                fundingAmount == null || fundingAmount.signum() == 0 -> MixinAppTheme.colors.textPrimary
                fundingAmount.signum() > 0 -> risingColor
                else -> fallingColor
            },
        )

    }
}

@Composable
private fun CompactPerpsInfoLabel(
    text: String,
    compactTextStyle: TextStyle,
    onTipClick: () -> Unit,
) {
    PerpsInfoLabel(
        text = text,
        onTipClick = onTipClick,
        fontSize = 12.sp,
        style = compactTextStyle.copy(lineHeight = 14.sp),
    )
}

@Composable
private fun TpSlActionCell(
    modifier: Modifier = Modifier,
    value: String?,
    loading: Boolean,
    compactTextStyle: TextStyle,
    alignment: Alignment.Horizontal = Alignment.Start,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val hasValue = value != null
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = if (alignment == Alignment.End) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!hasValue && loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MixinAppTheme.colors.accent
                )
            } else {
                Text(
                    text = value ?: stringResource(R.string.Add),
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    style = compactTextStyle,
                    color = if (hasValue) MixinAppTheme.colors.textPrimary else MixinAppTheme.colors.accent,
                    modifier = if (!hasValue) Modifier.clickable(enabled = !loading, onClick = onClick) else Modifier,
                )
            }
            if (hasValue && loading) {
                Spacer(modifier = Modifier.width(4.dp))
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MixinAppTheme.colors.accent
                )
            } else if (hasValue) {
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    painter = painterResource(id = R.drawable.ic_action_delete),
                    contentDescription = null,
                    tint = MixinAppTheme.colors.textBlue,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable(enabled = !loading && onDelete != null) { onDelete?.invoke() }
                )
            } else if (!loading) {
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    painter = painterResource(id = R.drawable.ic_arrow_gray_right),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(16.dp).offset(x = 4.dp)
                )
            }
        }
    }
}

private fun formatMarketTpSlDisplayValue(rawValue: String?, priceScale: Int): String? {
    val normalized = rawValue?.trim().orEmpty()
    if (normalized.isEmpty()) {
        return null
    }
    return normalized.toBigDecimalOrNull()?.let { formatPerpsPrice(it, priceScale) } ?: normalized
}

@Composable
private fun ClosedPositionsSection(
    positions: List<PerpsOrderItem>,
    quoteColorReversed: Boolean,
    onViewAll: () -> Unit,
    onPositionClick: (PerpsOrderItem) -> Unit,
) {
    val dateFormatter = rememberPerpsActivityDateFormatter()
    val displayPositions = positions.take(3)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .padding(bottom = 16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onViewAll)
                .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.perps_activity),
                fontSize = 14.sp,
                fontWeight = FontWeight.W400,
                color = MixinAppTheme.colors.textMinor
            )

            Icon(
                painter = painterResource(R.drawable.ic_arrow_gray_right),
                contentDescription = null,
                tint = Color.Unspecified,
                modifier = Modifier.size(16.dp).offset(x = 4.dp)
            )
        }

        var previousDate: String? = null
        displayPositions.forEach { order ->
            val date = order.createdAtDateLabel(dateFormatter)
            if (date != previousDate) {
                PerpsActivityDateHeader(
                    date = date,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            if (order.orderType == PerpsOrder.TYPE_CLOSE) {
                ClosedActivityItem(
                    order = order,
                    quoteColorReversed = quoteColorReversed,
                    onClick = { onPositionClick(order) },
                )
            } else {
                OpenedOrderItem(
                    order = order,
                    quoteColorReversed = quoteColorReversed,
                    onClick = { onPositionClick(order) },
                )
            }
            if (order != displayPositions.last()) {
                Spacer(modifier = Modifier.height(8.dp))
            }
            previousDate = date
        }
    }
}
