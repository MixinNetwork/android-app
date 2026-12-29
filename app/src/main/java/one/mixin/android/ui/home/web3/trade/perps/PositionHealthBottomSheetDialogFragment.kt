package one.mixin.android.ui.home.web3.trade.perps

import android.os.Bundle
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import one.mixin.android.R
import one.mixin.android.api.response.perps.PerpsMarket
import one.mixin.android.api.response.perps.PerpsPosition
import one.mixin.android.api.response.perps.PerpsPositionItem
import one.mixin.android.compose.CoilImage
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.getParcelableCompat
import one.mixin.android.extension.getSafeAreaInsetsTop
import one.mixin.android.extension.toast
import one.mixin.android.extension.withArgs
import one.mixin.android.ui.common.MixinComposeBottomSheetDialogFragment
import one.mixin.android.ui.wallet.alert.components.cardBackground
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.getMixinErrorStringByCode
import one.mixin.android.widget.bottomSheetHeight
import one.mixin.android.widget.components.MixinButton
import java.math.BigDecimal
import kotlin.math.roundToInt

private const val POSITION_HEALTH_REFRESH_INTERVAL_MS = 3_000L

private sealed interface ObservedPositionState {
    data object Loading : ObservedPositionState
    data class Loaded(val position: PerpsPositionItem?) : ObservedPositionState
}

@AndroidEntryPoint
class PositionHealthBottomSheetDialogFragment : MixinComposeBottomSheetDialogFragment() {
    override val centerOnExpandedScreen = true

    companion object {
        const val TAG = "PositionHealthBottomSheetDialogFragment"
        const val RESULT_ACTION = "action"
        const val RESULT_RECOMMENDED_MARGIN = "recommended_margin"

        private const val ARGS_POSITION = "args_position"
        private const val ARGS_MARK_PRICE = "args_mark_price"
        private const val ARGS_PRICE_SCALE = "args_price_scale"

        fun newInstance(
            position: PerpsPositionItem,
            markPrice: String? = null,
            priceScale: Int = position.priceScale,
        ): PositionHealthBottomSheetDialogFragment =
            PositionHealthBottomSheetDialogFragment().withArgs {
                putParcelable(ARGS_POSITION, position)
                putString(ARGS_MARK_PRICE, markPrice)
                putInt(ARGS_PRICE_SCALE, priceScale)
            }

        fun resultKey(positionId: String): String = "$TAG:$positionId"
    }

    private val initialPosition: PerpsPositionItem by lazy {
        requireNotNull(requireArguments().getParcelableCompat(ARGS_POSITION, PerpsPositionItem::class.java))
    }
    private val initialMarkPrice: String? by lazy {
        requireArguments().getString(ARGS_MARK_PRICE)
    }
    private val initialPriceScale: Int by lazy {
        requireArguments().getInt(ARGS_PRICE_SCALE, initialPosition.priceScale)
    }

    private var onInfoClickListener: (() -> Unit)? = null
    private var onActionListener: ((PositionHealthAction, PerpsPositionItem, BigDecimal?) -> Unit)? = null

    fun setOnInfoClick(listener: () -> Unit): PositionHealthBottomSheetDialogFragment {
        onInfoClickListener = listener
        return this
    }

    fun setOnAction(
        listener: (PositionHealthAction, PerpsPositionItem, BigDecimal?) -> Unit,
    ): PositionHealthBottomSheetDialogFragment {
        onActionListener = listener
        return this
    }

    override fun getTheme(): Int = R.style.AppTheme_Dialog

    override fun getBottomSheetHeight(view: View): Int =
        requireContext().bottomSheetHeight() - view.getSafeAreaInsetsTop()

    @Composable
    override fun ComposeContent() {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val viewModel = hiltViewModel<PerpetualViewModel>()
        val observedState by remember(initialPosition.positionId) {
            viewModel.observePosition(initialPosition.positionId)
                .map<PerpsPositionItem?, ObservedPositionState> { ObservedPositionState.Loaded(it) }
        }.collectAsStateWithLifecycle(initialValue = ObservedPositionState.Loading)
        val observedPosition = (observedState as? ObservedPositionState.Loaded)?.position
        val shouldDismissClosedPosition = observedState is ObservedPositionState.Loaded &&
            (observedPosition == null || observedPosition.state != PerpsPosition.STATE_OPEN)
        val currentPosition = observedPosition ?: initialPosition
        var liveMarket by remember(currentPosition.marketId) { mutableStateOf<PerpsMarket?>(null) }

        LaunchedEffect(shouldDismissClosedPosition) {
            if (shouldDismissClosedPosition) {
                dismiss()
            }
        }

        LaunchedEffect(currentPosition.positionId, currentPosition.marketId, lifecycleOwner) {
            liveMarket = viewModel.getMarketFromDb(currentPosition.marketId)
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    viewModel.refreshSinglePosition(currentPosition.positionId, currentPosition.walletId)
                    viewModel.loadMarketDetail(
                        marketId = currentPosition.marketId,
                        onSuccess = { liveMarket = it },
                        onError = {},
                    )
                    delay(POSITION_HEALTH_REFRESH_INTERVAL_MS)
                }
            }
        }

        val effectiveMarkPrice = resolvePositionHealthMarkPrice(
            currentPosition.markPrice,
            liveMarket?.markPrice,
            initialMarkPrice,
        )
        val effectivePriceScale = liveMarket?.priceScale ?: initialPriceScale
        val metrics = remember(currentPosition, effectiveMarkPrice) {
            calculatePositionHealth(currentPosition, effectiveMarkPrice)
        }
        val guideStore = remember(context) {
            PositionHealthGuideStore(context.defaultSharedPreferences)
        }
        var dismissalVersion by remember { mutableIntStateOf(0) }
        val hasTakeProfit = !currentPosition.takeProfitPrice.isNullOrBlank()
        val hasStopLoss = !currentPosition.stopLossPrice.isNullOrBlank()
        val visibleGuideCards = remember(
            metrics?.level,
            metrics?.unrealizedPnl,
            hasTakeProfit,
            hasStopLoss,
            dismissalVersion,
        ) {
            metrics?.let {
                guideStore.visibleCards(
                    level = it.level,
                    unrealizedPnl = it.unrealizedPnl,
                    hasTakeProfit = hasTakeProfit,
                    hasStopLoss = hasStopLoss,
                )
            }.orEmpty()
        }

        MixinAppTheme {
            if (shouldDismissClosedPosition || metrics == null) {
                LaunchedEffect(Unit) { dismiss() }
                return@MixinAppTheme
            }
            PositionHealthBottomSheetContent(
                position = currentPosition,
                metrics = metrics,
                priceScale = effectivePriceScale,
                visibleGuideCards = visibleGuideCards,
                onClose = { dismiss() },
                onInfoClick = {
                    val customListener = onInfoClickListener
                    if (customListener != null) {
                        customListener.invoke()
                    } else if (parentFragmentManager.findFragmentByTag(HealthScoreInfoBottomSheetDialogFragment.TAG) == null) {
                        HealthScoreInfoBottomSheetDialogFragment.newInstance()
                            .show(parentFragmentManager, HealthScoreInfoBottomSheetDialogFragment.TAG)
                    }
                },
                onDismissGuideCard = { card ->
                    guideStore.dismiss(card)
                    dismissalVersion += 1
                },
                onAction = { action ->
                    dispatchAction(
                        action = action,
                        position = currentPosition,
                        recommendedMargin = metrics.recommendedAddMarginDisplay,
                    )
                },
            )
        }
    }

    private fun dispatchAction(
        action: PositionHealthAction,
        position: PerpsPositionItem,
        recommendedMargin: BigDecimal?,
    ) {
        val marginArg = recommendedMargin?.stripTrailingZeros()?.toPlainString()
        parentFragmentManager.setFragmentResult(
            resultKey(position.positionId),
            Bundle().apply {
                putString(RESULT_ACTION, action.name)
                if (marginArg != null) {
                    putString(RESULT_RECOMMENDED_MARGIN, marginArg)
                }
            },
        )
        onActionListener?.invoke(action, position, recommendedMargin)
        dismiss()
    }

    override fun showError(error: String) = Unit
}

internal enum class PositionHealthActionDestination {
    TAKE_PROFIT,
    STOP_LOSS,
    ADD_POSITION,
    REDUCE_POSITION,
    ADD_MARGIN,
}

internal fun resolvePositionHealthActionDestination(
    action: PositionHealthAction,
): PositionHealthActionDestination =
    when (action) {
        PositionHealthAction.TAKE_PROFIT -> PositionHealthActionDestination.TAKE_PROFIT
        PositionHealthAction.STOP_LOSS -> PositionHealthActionDestination.STOP_LOSS
        PositionHealthAction.ADD_POSITION -> PositionHealthActionDestination.ADD_POSITION
        PositionHealthAction.REDUCE_POSITION,
        PositionHealthAction.ADJUST_POSITION -> PositionHealthActionDestination.REDUCE_POSITION
        PositionHealthAction.ADD_MARGIN -> PositionHealthActionDestination.ADD_MARGIN
    }

/**
 * Connects all 6 [PositionHealthAction] callbacks to existing perpetual position flows.
 */
internal fun FragmentActivity.handlePositionHealthAction(
    action: PositionHealthAction,
    position: PerpsPositionItem,
    market: PerpsMarket?,
    viewModel: PerpetualViewModel,
    recommendedMargin: BigDecimal? = null,
    onAddPositionBusyChange: (Boolean) -> Unit = {},
) {
    if (position.state != PerpsPosition.STATE_OPEN) return
    val isLong = position.side.equals("long", ignoreCase = true)
    when (resolvePositionHealthActionDestination(action)) {
        PositionHealthActionDestination.TAKE_PROFIT -> {
            showPositionHealthTpSl(
                mode = PerpsTpSlBottomSheetDialogFragment.Mode.TAKE_PROFIT,
                position = position,
                market = market,
                isLong = isLong,
                viewModel = viewModel,
            )
        }
        PositionHealthActionDestination.STOP_LOSS -> {
            showPositionHealthTpSl(
                mode = PerpsTpSlBottomSheetDialogFragment.Mode.STOP_LOSS,
                position = position,
                market = market,
                isLong = isLong,
                viewModel = viewModel,
            )
        }
        PositionHealthActionDestination.ADD_POSITION -> {
            if (supportFragmentManager.findFragmentByTag(PerpsAddBottomSheetDialogFragment.TAG) != null) return
            onAddPositionBusyChange(true)
            showPerpsAddPosition(
                viewModel = viewModel,
                position = position,
                market = market,
                source = AnalyticsTracker.PerpsSource.PERPS_MARKET_DETAIL_ADJUST,
                onDismiss = { onAddPositionBusyChange(false) },
            )
        }
        PositionHealthActionDestination.REDUCE_POSITION -> {
            if (supportFragmentManager.findFragmentByTag(PerpsReduceBottomSheetDialogFragment.TAG) != null) return
            AnalyticsTracker.trackPerpsCloseStart(AnalyticsTracker.PerpsCloseType.SINGLE)
            PerpsReduceBottomSheetDialogFragment.newInstance(position)
                .show(supportFragmentManager, PerpsReduceBottomSheetDialogFragment.TAG)
        }
        PositionHealthActionDestination.ADD_MARGIN -> {
            if (supportFragmentManager.findFragmentByTag(PerpsMarginBottomSheetDialogFragment.TAG) != null) return
            val initialMargin = recommendedMargin?.takeIf { it > BigDecimal.ZERO }
                ?.stripTrailingZeros()
                ?.toPlainString()
            PerpsMarginBottomSheetDialogFragment.newInstance(
                position = position,
                increase = true,
                source = AnalyticsTracker.PerpsSource.PERPS_MARKET_DETAIL_ADJUST,
                initialMargin = initialMargin,
            ).show(supportFragmentManager, PerpsMarginBottomSheetDialogFragment.TAG)
        }
    }
}

private fun FragmentActivity.showPositionHealthTpSl(
    mode: PerpsTpSlBottomSheetDialogFragment.Mode,
    position: PerpsPositionItem,
    market: PerpsMarket?,
    isLong: Boolean,
    viewModel: PerpetualViewModel,
) {
    if (supportFragmentManager.findFragmentByTag(PerpsTpSlBottomSheetDialogFragment.TAG) != null) return
    val liquidationBound = resolveTpSlLiquidationBound(position.liquidationPrice) ?: return
    val existingPrice = when (mode) {
        PerpsTpSlBottomSheetDialogFragment.Mode.TAKE_PROFIT -> position.takeProfitPrice.orEmpty()
        PerpsTpSlBottomSheetDialogFragment.Mode.STOP_LOSS -> position.stopLossPrice.orEmpty()
    }
    val requestMarginAmount = position.margin ?: position.openPayAmount.orEmpty()
    PerpsTpSlBottomSheetDialogFragment.newInstance(
        mode = mode,
        price = existingPrice,
        currentPrice = market?.last ?: position.markPrice,
        isLong = isLong,
        marketIconUrl = position.iconUrl.orEmpty(),
        marketSymbol = position.tokenSymbol.orEmpty(),
        marginAmount = requestMarginAmount,
        leverage = position.leverage,
        entryPrice = position.entryPrice,
        marketId = position.marketId,
        priceScale = market?.priceScale ?: position.priceScale,
        liquidationPrice = liquidationBound,
        positionQuantity = position.quantity,
        feeRate = market?.feeRate ?: position.feeRate,
    ).setOnApply { value ->
        val normalizedValue = value?.trim().orEmpty()
        if (normalizedValue == existingPrice) return@setOnApply
        if (normalizedValue.isEmpty() && existingPrice.isEmpty()) return@setOnApply
        val requestedValue = normalizedValue.ifEmpty { "" }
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
            onSuccess = { toast(getString(R.string.Successful)) },
            onError = { errorCode, errorMessage ->
                toast(getMixinErrorStringByCode(errorCode, errorMessage))
            },
        )
    }.show(supportFragmentManager, PerpsTpSlBottomSheetDialogFragment.TAG)
}

@Composable
internal fun PositionHealthBottomSheetContent(
    position: PerpsPositionItem,
    metrics: PositionHealthMetrics,
    priceScale: Int,
    visibleGuideCards: List<PositionHealthGuideCard>,
    onClose: () -> Unit,
    onInfoClick: () -> Unit,
    onDismissGuideCard: (PositionHealthGuideCard) -> Unit,
    onAction: (PositionHealthAction) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val actualFraction = metrics.score / POSITION_HEALTH_MAX_SCORE.toFloat()
    val sliderAnimatable = remember { Animatable(actualFraction) }
    var isDraggingSlider by remember { mutableStateOf(false) }
    var isReturningFromDrag by remember { mutableStateOf(false) }
    var dragReturnTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(actualFraction, isDraggingSlider, dragReturnTrigger) {
        if (!isDraggingSlider) {
            try {
                sliderAnimatable.animateTo(
                    targetValue = actualFraction,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                )
            } finally {
                if (!isDraggingSlider) {
                    isReturningFromDrag = false
                }
            }
        }
    }

    val animatedScore = (sliderAnimatable.value * POSITION_HEALTH_MAX_SCORE)
        .roundToInt()
        .coerceIn(POSITION_HEALTH_MIN_SCORE, POSITION_HEALTH_MAX_SCORE)
    val isPreviewing = isDraggingSlider || isReturningFromDrag
    val previewState = PositionHealthSliderPreviewState(
        actualScore = metrics.score,
        actualDistancePercent = metrics.liquidationDistancePercent,
        draggedScore = if (isPreviewing) animatedScore else null,
    )

    val displayLevel = previewState.displayLevel
    val displayColor = healthLevelColor(displayLevel)
    val displayTextColor = healthLevelTextColor(displayLevel)
    val sideText = stringResource(if (metrics.isLong) R.string.Long else R.string.Short)
    val marketSymbol = position.displaySymbol?.takeIf { it.isNotBlank() }
        ?: position.tokenSymbol?.takeIf { it.isNotBlank() }?.let { "$it - USD" }
        ?: ""
    val subtitle = if (marketSymbol.isNotBlank()) {
        "$marketSymbol · $sideText ${position.leverage}x"
    } else {
        "$sideText ${position.leverage}x"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MixinAppTheme.colors.background),
    ) {
        PositionHealthHeader(
            iconUrl = position.iconUrl,
            subtitle = subtitle,
            onClose = onClose,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 12.dp),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 16.dp),
        ) {
            PositionHealthScoreCard(
                displayScore = previewState.displayScore,
                displayLevel = displayLevel,
                displayColor = displayColor,
                displayTextColor = displayTextColor,
                sliderFraction = sliderAnimatable.value,
                markPriceText = formatPerpsPrice(metrics.markPrice, priceScale),
                entryPriceText = metrics.entryPrice?.let { formatPerpsPrice(it, priceScale) } ?: "--",
                liquidationPriceText = formatPerpsPrice(metrics.liquidationPrice, priceScale),
                onInfoClick = onInfoClick,
                onDragStart = { fraction ->
                    isDraggingSlider = true
                    isReturningFromDrag = false
                    scope.launch { sliderAnimatable.snapTo(fraction.coerceIn(0f, 1f)) }
                },
                onDragFraction = { fraction ->
                    scope.launch { sliderAnimatable.snapTo(fraction.coerceIn(0f, 1f)) }
                },
                onDragEnd = {
                    isReturningFromDrag = true
                    isDraggingSlider = false
                    dragReturnTrigger += 1
                },
            )

            Spacer(modifier = Modifier.height(10.dp))

            PositionHealthDistanceHint(
                level = displayLevel,
                distanceText = previewState.displayDistancePercentText,
                accentColor = displayTextColor,
            )

            if (shouldShowPositionHealthGuideSection(visibleGuideCards)) {
                Spacer(modifier = Modifier.height(30.dp))
                Text(
                    text = stringResource(R.string.perps_health_manage_position),
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.W500,
                    color = MixinAppTheme.colors.textAssist,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                visibleGuideCards.forEachIndexed { index, card ->
                    key(card) {
                        PositionHealthGuideCardItem(
                            card = card,
                            onClose = { onDismissGuideCard(card) },
                            onActionClick = { onAction(card.action) },
                        )
                    }
                    if (index != visibleGuideCards.lastIndex) {
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }

        PositionHealthBottomBar(
            level = metrics.level,
            recommendedAddMargin = metrics.recommendedAddMarginDisplay,
            onDone = onClose,
            onAddMargin = { onAction(PositionHealthAction.ADD_MARGIN) },
        )
    }
}

@Composable
private fun PositionHealthHeader(
    iconUrl: String?,
    subtitle: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoilImage(
            model = iconUrl,
            placeholder = R.drawable.ic_avatar_place_holder,
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape),
            contentScale = ContentScale.Crop,
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.perps_health_title),
                fontSize = 16.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.W500,
                color = MixinAppTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MixinAppTheme.colors.textAssist,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onClose) {
            Icon(
                painter = painterResource(id = R.drawable.ic_circle_close),
                contentDescription = stringResource(R.string.close),
                tint = Color.Unspecified,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
private fun PositionHealthScoreCard(
    displayScore: Int,
    displayLevel: PositionHealthLevel,
    displayColor: Color,
    displayTextColor: Color,
    sliderFraction: Float,
    markPriceText: String,
    entryPriceText: String,
    liquidationPriceText: String,
    onInfoClick: () -> Unit,
    onDragStart: (Float) -> Unit,
    onDragFraction: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .padding(horizontal = 16.dp, vertical = 20.dp),
    ) {
        PerpsInfoLabel(
            text = stringResource(R.string.perps_health_score),
            onTipClick = onInfoClick,
            fontSize = 14.sp,
            color = MixinAppTheme.colors.textMinor,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = displayScore.toString(),
            fontSize = 28.sp,
            lineHeight = 34.sp,
            fontWeight = FontWeight.Bold,
            color = displayColor,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(healthLevelStatusRes(displayLevel)),
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.W400,
            color = displayTextColor,
        )
        Spacer(modifier = Modifier.height(12.dp))
        PositionHealthSegmentedSlider(
            fraction = sliderFraction,
            thumbColor = displayColor,
            onDragStart = onDragStart,
            onDragFraction = onDragFraction,
            onDragEnd = onDragEnd,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.perps_health_high_risk),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MixinAppTheme.colors.textAssist,
            )
            Text(
                text = stringResource(R.string.perps_health_low_risk),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MixinAppTheme.colors.textAssist,
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Divider(
            color = MixinAppTheme.colors.borderColor,
            thickness = 0.5.dp,
        )
        Spacer(modifier = Modifier.height(12.dp))
        PositionHealthPriceRow(
            label = stringResource(R.string.perps_mark_price),
            value = markPriceText,
        )
        Spacer(modifier = Modifier.height(12.dp))
        PositionHealthPriceRow(
            label = stringResource(R.string.Entry_Price),
            value = entryPriceText,
        )
        Spacer(modifier = Modifier.height(12.dp))
        PositionHealthPriceRow(
            label = stringResource(R.string.Liquidation_Price),
            value = liquidationPriceText,
        )
    }
}

@Composable
private fun PositionHealthSegmentedSlider(
    fraction: Float,
    thumbColor: Color,
    onDragStart: (Float) -> Unit,
    onDragFraction: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val redColor = MixinAppTheme.colors.walletRed
    val orangeColor = MixinAppTheme.colors.warning
    val greenColor = MixinAppTheme.colors.walletGreen
    val thumbBorderColor = MixinAppTheme.colors.background
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragFraction by rememberUpdatedState(onDragFraction)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)
    var trackWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val thumbHalfInsetPx = with(density) { (8.dp / 2 + 2.dp).toPx() }
    fun xToFraction(x: Float): Float {
        if (trackWidthPx <= 0) return 0f
        val minCenter = thumbHalfInsetPx
        val maxCenter = (trackWidthPx.toFloat() - thumbHalfInsetPx).coerceAtLeast(minCenter)
        val span = maxCenter - minCenter
        return if (span <= 0f) 0f else ((x - minCenter) / span).coerceIn(0f, 1f)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp)
            .onSizeChanged { trackWidthPx = it.width }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (trackWidthPx > 0) {
                            latestOnDragStart(xToFraction(offset.x))
                        }
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        if (trackWidthPx > 0) {
                            latestOnDragFraction(xToFraction(change.position.x))
                        }
                    },
                    onDragEnd = { latestOnDragEnd() },
                    onDragCancel = { latestOnDragEnd() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp),
        ) {
            val totalWidth = size.width
            if (totalWidth <= 0f) return@Canvas
            val centerY = size.height / 2f
            val trackHeight = 8.dp.toPx()
            val trackTop = centerY - trackHeight / 2f
            val cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f)
            val gapPx = 4.dp.toPx()

            // Boundaries align with score thresholds 29|30 and 59|60 so the thumb matches its segment color.
            val redEnd = (totalWidth * 0.295f - gapPx / 2f).coerceAtLeast(0f)
            val orangeStart = (totalWidth * 0.295f + gapPx / 2f).coerceAtMost(totalWidth)
            val orangeEnd = (totalWidth * 0.595f - gapPx / 2f).coerceAtLeast(orangeStart)
            val greenStart = (totalWidth * 0.595f + gapPx / 2f).coerceAtMost(totalWidth)

            drawRoundRect(
                color = redColor,
                topLeft = Offset(0f, trackTop),
                size = Size(redEnd, trackHeight),
                cornerRadius = cornerRadius,
            )
            drawRoundRect(
                color = orangeColor,
                topLeft = Offset(orangeStart, trackTop),
                size = Size((orangeEnd - orangeStart).coerceAtLeast(0f), trackHeight),
                cornerRadius = cornerRadius,
            )
            drawRoundRect(
                color = greenColor,
                topLeft = Offset(greenStart, trackTop),
                size = Size((totalWidth - greenStart).coerceAtLeast(0f), trackHeight),
                cornerRadius = cornerRadius,
            )

            val thumbWidth = 8.dp.toPx()
            val thumbHeight = 20.dp.toPx()
            val thumbStroke = 2.dp.toPx()
            val minCenter = thumbWidth / 2f + thumbStroke
            val maxCenter = (totalWidth - thumbWidth / 2f - thumbStroke).coerceAtLeast(minCenter)
            val thumbCenterX = (minCenter + (maxCenter - minCenter) * fraction.coerceIn(0f, 1f))
            val thumbTopLeft = Offset(
                x = thumbCenterX - thumbWidth / 2f,
                y = centerY - thumbHeight / 2f,
            )
            val thumbSize = Size(thumbWidth, thumbHeight)
            val thumbRadius = CornerRadius(thumbWidth / 2f, thumbWidth / 2f)

            drawRoundRect(
                color = thumbBorderColor,
                topLeft = thumbTopLeft,
                size = thumbSize,
                cornerRadius = thumbRadius,
                style = Stroke(width = thumbStroke * 2f),
            )
            drawRoundRect(
                color = thumbColor,
                topLeft = thumbTopLeft,
                size = thumbSize,
                cornerRadius = thumbRadius,
            )
        }
    }
}

@Composable
private fun PositionHealthPriceRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            color = MixinAppTheme.colors.textAssist,
        )
        Text(
            text = value,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.W400,
            color = MixinAppTheme.colors.textPrimary,
        )
    }
}

@Composable
private fun PositionHealthDistanceHint(
    level: PositionHealthLevel,
    distanceText: String,
    accentColor: Color,
) {
    val messageRes = when (level) {
        PositionHealthLevel.HEALTHY -> R.string.perps_health_distance_healthy
        PositionHealthLevel.MODERATE -> R.string.perps_health_distance_moderate
        PositionHealthLevel.CRITICAL -> R.string.perps_health_distance_critical
    }
    val fullText = stringResource(messageRes, distanceText)
    Text(
        text = buildAnnotatedString {
            append(fullText)
            val start = fullText.indexOf(distanceText)
            if (start >= 0) {
                addStyle(
                    style = SpanStyle(color = accentColor, fontWeight = FontWeight.W500),
                    start = start,
                    end = start + distanceText.length,
                )
            }
        },
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = MixinAppTheme.colors.textAssist,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    )
}

@Composable
private fun PositionHealthGuideCardItem(
    card: PositionHealthGuideCard,
    onClose: () -> Unit,
    onActionClick: () -> Unit,
) {
    val spec = guideCardUiSpec(card)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp),
        ) {
            PositionHealthGuideIcon(spec.iconType)
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f).padding(end = 24.dp)) {
                Text(
                    text = stringResource(spec.titleRes),
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.W400,
                    color = MixinAppTheme.colors.textPrimary,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(spec.descriptionRes),
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    color = MixinAppTheme.colors.textAssist,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(spec.actionRes),
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.W500,
                    color = MixinAppTheme.colors.accent,
                    modifier = Modifier.clickable(
                        role = Role.Button,
                        onClick = onActionClick,
                    ),
                )
            }
        }

        IconButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(40.dp),
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_wallet_close),
                contentDescription = stringResource(R.string.close),
                tint = Color.Unspecified,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

@Composable
private fun PositionHealthGuideIcon(iconType: GuideCardIconType) {
    when (iconType) {
        GuideCardIconType.TAKE_PROFIT -> {
            TintedCircleIcon(
                iconRes = R.drawable.ic_perps_health_take_profit,
                tint = MixinAppTheme.colors.walletGreen,
            )
        }
        GuideCardIconType.STOP_LOSS -> {
            TintedCircleIcon(
                iconRes = R.drawable.ic_perps_health_stop_loss,
                tint = MixinAppTheme.colors.walletRed,
            )
        }
        GuideCardIconType.ADD_POSITION -> {
            TintedCircleIcon(
                iconRes = R.drawable.ic_perps_add_margin,
                tint = MixinAppTheme.colors.walletGreen,
            )
        }
        GuideCardIconType.REDUCE_POSITION -> {
            TintedCircleIcon(
                iconRes = R.drawable.ic_perps_reduce_margin,
                tint = MixinAppTheme.colors.walletRed,
            )
        }
    }
}

@Composable
private fun TintedCircleIcon(
    @DrawableRes iconRes: Int,
    tint: Color,
) {
    Box(
        modifier = Modifier
            .padding(top = 2.dp)
            .size(42.dp)
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.1f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(id = iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun PositionHealthBottomBar(
    level: PositionHealthLevel,
    recommendedAddMargin: BigDecimal?,
    onDone: () -> Unit,
    onAddMargin: () -> Unit,
) {
    val isHealthy = level == PositionHealthLevel.HEALTHY
    val titleText = when {
        isHealthy -> stringResource(R.string.perps_health_status_healthy)
        recommendedAddMargin != null -> stringResource(
            R.string.perps_health_add_margin_amount,
            formatPerpsUsdDecimal(recommendedAddMargin),
        )
        else -> stringResource(R.string.perps_add_margin)
    }
    val titleColor = if (level == PositionHealthLevel.CRITICAL) {
        MixinAppTheme.colors.badgeRed
    } else {
        MixinAppTheme.colors.textPrimary
    }
    val subtitleText = stringResource(
        if (isHealthy) {
            R.string.perps_health_no_action_required
        } else {
            R.string.perps_health_reach_healthy_position
        },
    )
    val buttonText = stringResource(
        if (isHealthy) R.string.Done else R.string.perps_add_margin,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MixinAppTheme.colors.background)
            .navigationBarsPadding(),
    ) {
        Divider(
            color = MixinAppTheme.colors.borderColor,
            thickness = 0.5.dp,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = titleText,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.W500,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitleText,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MixinAppTheme.colors.textAssist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            MixinButton(
                onClick = if (isHealthy) onDone else onAddMargin,
                modifier = Modifier
                    .widthIn(min = 128.dp)
                    .height(44.dp),
                backgroundColor = MixinAppTheme.colors.accent,
                contentColor = Color.White,
                shape = RoundedCornerShape(40.dp),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
            ) {
                Text(
                    text = buttonText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.W400,
                )
            }
        }
    }
}

internal enum class GuideCardIconType {
    TAKE_PROFIT,
    STOP_LOSS,
    ADD_POSITION,
    REDUCE_POSITION,
}

internal data class GuideCardUiSpec(
    @param:StringRes val titleRes: Int,
    @param:StringRes val descriptionRes: Int,
    @param:StringRes val actionRes: Int,
    val iconType: GuideCardIconType,
)

internal fun guideCardUiSpec(card: PositionHealthGuideCard): GuideCardUiSpec =
    when (card) {
        PositionHealthGuideCard.HEALTHY_PROFIT_TAKE_PROFIT -> GuideCardUiSpec(
            titleRes = R.string.perps_health_guide_tp_title,
            descriptionRes = R.string.perps_health_guide_tp_desc,
            actionRes = R.string.Take_Profit,
            iconType = GuideCardIconType.TAKE_PROFIT,
        )
        PositionHealthGuideCard.HEALTHY_PROFIT_ADD_POSITION -> GuideCardUiSpec(
            titleRes = R.string.perps_health_guide_add_position_title,
            descriptionRes = R.string.perps_health_guide_add_position_desc,
            actionRes = R.string.perps_health_guide_add_position_action,
            iconType = GuideCardIconType.ADD_POSITION,
        )
        PositionHealthGuideCard.HEALTHY_LOSS_STOP_LOSS -> GuideCardUiSpec(
            titleRes = R.string.perps_health_guide_sl_title,
            descriptionRes = R.string.perps_health_guide_sl_desc,
            actionRes = R.string.Stop_Loss,
            iconType = GuideCardIconType.STOP_LOSS,
        )
        PositionHealthGuideCard.HEALTHY_LOSS_REDUCE_POSITION -> GuideCardUiSpec(
            titleRes = R.string.perps_health_guide_reduce_exposure_title,
            descriptionRes = R.string.perps_health_guide_reduce_exposure_desc,
            actionRes = R.string.perps_reduce_position,
            iconType = GuideCardIconType.REDUCE_POSITION,
        )
        PositionHealthGuideCard.MODERATE_STOP_LOSS -> GuideCardUiSpec(
            titleRes = R.string.perps_health_guide_sl_title,
            descriptionRes = R.string.perps_health_guide_sl_desc,
            actionRes = R.string.Stop_Loss,
            iconType = GuideCardIconType.STOP_LOSS,
        )
        PositionHealthGuideCard.MODERATE_ADJUST_POSITION -> GuideCardUiSpec(
            titleRes = R.string.perps_health_guide_reduce_exposure_title,
            descriptionRes = R.string.perps_health_guide_moderate_adjust_desc,
            actionRes = R.string.perps_health_guide_adjust_position_action,
            iconType = GuideCardIconType.REDUCE_POSITION,
        )
        PositionHealthGuideCard.CRITICAL_REDUCE_POSITION -> GuideCardUiSpec(
            titleRes = R.string.perps_health_guide_critical_reduce_title,
            descriptionRes = R.string.perps_health_guide_critical_reduce_desc,
            actionRes = R.string.perps_reduce_position,
            iconType = GuideCardIconType.REDUCE_POSITION,
        )
        PositionHealthGuideCard.CRITICAL_STOP_LOSS -> GuideCardUiSpec(
            titleRes = R.string.perps_health_guide_critical_sl_title,
            descriptionRes = R.string.perps_health_guide_critical_sl_desc,
            actionRes = R.string.Stop_Loss,
            iconType = GuideCardIconType.STOP_LOSS,
        )
    }

@Composable
private fun healthLevelColor(level: PositionHealthLevel): Color =
    when (level) {
        PositionHealthLevel.HEALTHY -> MixinAppTheme.colors.walletGreen
        PositionHealthLevel.MODERATE -> MixinAppTheme.colors.warning
        PositionHealthLevel.CRITICAL -> MixinAppTheme.colors.walletRed
    }

@Composable
private fun healthLevelTextColor(level: PositionHealthLevel): Color =
    when (level) {
        PositionHealthLevel.HEALTHY -> MixinAppTheme.colors.walletGreen
        PositionHealthLevel.MODERATE -> MixinAppTheme.colors.warning
        PositionHealthLevel.CRITICAL -> MixinAppTheme.colors.badgeRed
    }

@StringRes
private fun healthLevelStatusRes(level: PositionHealthLevel): Int =
    when (level) {
        PositionHealthLevel.HEALTHY -> R.string.perps_health_status_healthy
        PositionHealthLevel.MODERATE -> R.string.perps_health_status_moderate
        PositionHealthLevel.CRITICAL -> R.string.perps_health_status_critical
    }

@Preview(name = "Position Health Healthy", widthDp = 375, locale = "en")
@Preview(name = "Position Health Critical", widthDp = 375, locale = "zh")
@Composable
private fun PositionHealthPreview() {
    val samplePosition = PerpsPositionItem(
        positionId = "preview",
        marketId = "eth-usd",
        side = "long",
        quantity = "0.1",
        entryPrice = "3017.10",
        leverage = 2,
        margin = "150",
        markPrice = "3598.56",
        liquidationPrice = "3317.87",
        unrealizedPnl = "58.15",
        displaySymbol = "ETH - USD",
        tokenSymbol = "ETH",
        priceScale = 2,
    )
    val metrics = calculatePositionHealth(samplePosition)!!
    MixinAppTheme {
        PositionHealthBottomSheetContent(
            position = samplePosition,
            metrics = metrics,
            priceScale = 2,
            visibleGuideCards = resolvePositionHealthGuideCards(metrics.level, metrics.unrealizedPnl),
            onClose = {},
            onInfoClick = {},
            onDismissGuideCard = {},
            onAction = {},
        )
    }
}
