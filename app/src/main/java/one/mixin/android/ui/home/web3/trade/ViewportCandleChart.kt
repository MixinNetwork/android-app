package one.mixin.android.ui.home.web3.trade

import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.api.response.perps.CandleItem
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.extension.clickVibrate
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.heavyClickVibrate
import org.threeten.bp.Instant
import org.threeten.bp.ZoneId
import org.threeten.bp.format.DateTimeFormatter
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import androidx.compose.runtime.SideEffect
import one.mixin.android.widget.isExpandedSheetScreen

private const val DEFAULT_VISIBLE_CANDLES = 30f
private const val MIN_VISIBLE_CANDLES = 10f
private const val MAX_VISIBLE_CANDLES = 200f
internal const val ZOOM_IN_SWITCH_THRESHOLD = 14f
internal const val ZOOM_OUT_SWITCH_THRESHOLD = 90f
internal const val TIMEFRAME_SWITCH_COOLDOWN_MS = 280L
private const val TIMEFRAME_TRANSITION_DURATION_MS = 200
private const val AXIS_STEP_TRANSITION_DURATION_MS = 220
private const val LATEST_PRICE_ANIMATION_DURATION_MS = 180
private val LARGE_SCREEN_CANDLE_SPACING = 10.dp

// Empty slots kept to the right of the latest candle, in candle widths.
private const val RIGHT_PADDING_CANDLES = 0.3f
private const val GRID_LINE_COUNT = 4

// Space above the highest high and below the lowest low, as a fraction of the price span.
private const val PRICE_PADDING_RATIO = 0.08
private const val BODY_WIDTH_RATIO = 0.7f
private const val WICK_WIDTH_RATIO = 0.3f
private const val LONG_PRESS_TIMEOUT_MS = 200L

// Minimum gap between selection haptics so fast scrubbing over dense candles does not buzz continuously.
private const val SELECTION_HAPTIC_INTERVAL_MS = 40L
private val EDGE_SCROLL_ZONE = 24.dp

// Auto-scroll speed when the held selection is at the very edge of the plot.
private const val EDGE_SCROLL_CANDLES_PER_SECOND = 20f

@Immutable
internal data class ChartCandle(
    val timestamp: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
)

@Immutable
private data class PriceRange(val min: Double, val max: Double)

private data class PendingTimeFrameAnchor(
    val anchorTimestampMs: Long,
    val rightOffsetFraction: Float,
    val visibleDurationMs: Long,
    val followLatest: Boolean,
    val delta: Int,
)

private data class CandleTransitionSnapshot(
    val candles: List<ChartCandle>,
    val visibleCount: Float,
    val end: Float,
    val periodMs: Long,
    val pivotX: Float,
)

private fun candleTimestampMillis(timestamp: Long): Long =
    if (timestamp < 1_000_000_000_000L) timestamp * 1000L else timestamp

/**
 * Viewport over a candle series. Positions are in candle units: candle `i` occupies
 * `[i, i + 1)`, and [end] is the position at the right edge of the plot.
 */
@Stable
internal class CandleChartState {
    var candles by mutableStateOf<List<ChartCandle>>(emptyList())
        private set
    var timeFrame by mutableStateOf("")
        private set
    var visibleCount by mutableFloatStateOf(DEFAULT_VISIBLE_CANDLES)
        private set
    var end by mutableFloatStateOf(0f)
        private set
    var selectedIndex by mutableStateOf<Int?>(null)
        private set
    var selectedY by mutableStateOf<Float?>(null)
        private set

    /** True while a one-finger drag or its fling is moving the chart; the price axis holds still. */
    var isScrolling by mutableStateOf(false)
        private set

    private var followLatest = true
    private var flingJob: Job? = null
    internal var plotWidthPx = 1f
    private var spacingApplied = false
    private var pendingAnchor: PendingTimeFrameAnchor? = null
    private var lastTimeFrameSwitchMillis = Long.MIN_VALUE
    internal var lastZoomAnchorX: Float? = null
        private set

    private val maxEnd get() = candles.size + RIGHT_PADDING_CANDLES
    private val minEnd get() = min(visibleCount, maxEnd)
    private val maxVisibleCount get() = max(MIN_VISIBLE_CANDLES, min(MAX_VISIBLE_CANDLES, candles.size.toFloat()))
    private val step get() = plotWidthPx / visibleCount

    fun updateCandles(newCandles: List<ChartCandle>, newTimeFrame: String = timeFrame) {
        val old = candles
        val isTimeFrameChanged = newTimeFrame.isNotEmpty() && timeFrame.isNotEmpty() && newTimeFrame != timeFrame
        val selectedTimestamp = selectedIndex?.let { old.getOrNull(it)?.timestamp }
        candles = newCandles
        if (newTimeFrame.isNotEmpty()) {
            timeFrame = newTimeFrame
        }
        val anchor = pendingAnchor
        if (isTimeFrameChanged && newCandles.isNotEmpty()) {
            pendingAnchor = null
            clearSelection()
            if (anchor != null) {
                val newPeriodMs = timeFrameMillis(newTimeFrame)
                var mappedCount = if (newPeriodMs != null && newPeriodMs > 0L) {
                    (anchor.visibleDurationMs.toFloat() / newPeriodMs.toFloat())
                        .coerceIn(MIN_VISIBLE_CANDLES, maxVisibleCount)
                } else {
                    DEFAULT_VISIBLE_CANDLES.coerceIn(MIN_VISIBLE_CANDLES, maxVisibleCount)
                }
                // Keep a small hysteresis margin away from the threshold just crossed.
                if (anchor.delta < 0 && maxVisibleCount > ZOOM_IN_SWITCH_THRESHOLD + 4f) {
                    mappedCount = max(mappedCount, ZOOM_IN_SWITCH_THRESHOLD + 4f)
                } else if (anchor.delta > 0 && MIN_VISIBLE_CANDLES < ZOOM_OUT_SWITCH_THRESHOLD - 10f) {
                    mappedCount = min(mappedCount, ZOOM_OUT_SWITCH_THRESHOLD - 10f)
                }
                visibleCount = mappedCount.coerceIn(MIN_VISIBLE_CANDLES, maxVisibleCount)
                followLatest = anchor.followLatest
                end = if (anchor.followLatest) {
                    maxEnd
                } else {
                    val anchorPos = positionForTimestamp(newCandles, anchor.anchorTimestampMs)
                    (anchorPos + anchor.rightOffsetFraction * visibleCount).coerceIn(minEnd, maxEnd)
                }
            } else {
                visibleCount = visibleCount.coerceIn(MIN_VISIBLE_CANDLES, maxVisibleCount)
                followLatest = true
                end = maxEnd
            }
            return
        }

        visibleCount = visibleCount.coerceIn(MIN_VISIBLE_CANDLES, maxVisibleCount)
        end = if (followLatest || old.isEmpty()) {
            maxEnd
        } else {
            // Keep the same candles on screen when the window slides or grows.
            val anchorTimestamp = old.last().timestamp
            val newIndex = newCandles.indexOfLast { it.timestamp == anchorTimestamp }
            val shift = if (newIndex >= 0) newIndex - old.lastIndex else 0
            (end + shift).coerceIn(minEnd, maxEnd)
        }
        selectedIndex = selectedTimestamp?.let { timestamp ->
            newCandles.indexOfFirst { it.timestamp == timestamp }.takeIf { it >= 0 }
        }
        if (selectedIndex == null) selectedY = null
    }

    private fun positionForTimestamp(list: List<ChartCandle>, targetMs: Long): Float {
        if (list.size <= 1) return 0.5f
        val firstMs = candleTimestampMillis(list.first().timestamp)
        if (targetMs <= firstMs) return 0.5f
        val lastMs = candleTimestampMillis(list.last().timestamp)
        if (targetMs >= lastMs) return list.lastIndex + 0.5f
        var lo = 0
        var hi = list.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val midMs = candleTimestampMillis(list[mid].timestamp)
            when {
                midMs == targetMs -> return mid + 0.5f
                midMs < targetMs -> lo = mid + 1
                else -> hi = mid - 1
            }
        }
        val lower = hi.coerceIn(0, list.lastIndex)
        val upper = lo.coerceIn(0, list.lastIndex)
        val lowerMs = candleTimestampMillis(list[lower].timestamp)
        val upperMs = candleTimestampMillis(list[upper].timestamp)
        val span = (upperMs - lowerMs).coerceAtLeast(1L)
        val frac = ((targetMs - lowerMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
        return lower + frac + 0.5f
    }

    /** Large screens keep the phone's candle spacing instead of stretching the default count across a wide plot. */
    fun applyDefaultSpacing(spacingPx: Float) {
        if (spacingApplied || plotWidthPx <= 1f) return
        spacingApplied = true
        val count = max(DEFAULT_VISIBLE_CANDLES, plotWidthPx / spacingPx).coerceIn(MIN_VISIBLE_CANDLES, maxVisibleCount)
        if (count == visibleCount) return
        visibleCount = count
        end = end.coerceIn(minEnd, maxEnd)
    }

    fun xOf(position: Float): Float = plotWidthPx - (end - position) * step

    fun indexAt(x: Float): Int? {
        if (candles.isEmpty()) return null
        val position = end - (plotWidthPx - x) / step
        return floor(position).toInt().coerceIn(0, candles.lastIndex)
    }

    fun visibleIndices(): IntRange {
        if (candles.isEmpty()) return IntRange.EMPTY
        val first = floor(end - visibleCount).toInt().coerceAtLeast(0)
        val last = (ceil(end).toInt() - 1).coerceAtMost(candles.lastIndex)
        return first..last
    }

    /** Moves the candles by [deltaPx] with the finger: positive (rightward) reveals older candles. Returns false at a bound. */
    fun scrollByPx(deltaPx: Float): Boolean {
        val newEnd = (end - deltaPx / step).coerceIn(minEnd, maxEnd)
        val moved = newEnd != end
        end = newEnd
        followLatest = end >= maxEnd - 0.5f
        return moved
    }

    /**
     * Scrolls toward older candles when [x] is within [edgePx] of the left edge, or newer ones near the right edge,
     * faster the closer it is to the edge. Returns true when the chart moved.
     */
    fun scrollAtEdge(x: Float, edgePx: Float, frameSeconds: Float): Boolean {
        val depth = when {
            x < edgePx -> (edgePx - x) / edgePx
            x > plotWidthPx - edgePx -> (plotWidthPx - edgePx - x) / edgePx
            else -> return false
        }.coerceIn(-1f, 1f)
        return scrollByPx(depth * EDGE_SCROLL_CANDLES_PER_SECOND * step * frameSeconds)
    }

    /** Zooms by [factor] (> 1 zooms in) keeping the position under [anchorX] fixed. */
    fun zoom(factor: Float, anchorX: Float) {
        val anchorPosition = end - (plotWidthPx - anchorX) / step
        val newCount = (visibleCount / factor).coerceIn(MIN_VISIBLE_CANDLES, maxVisibleCount)
        if (newCount == visibleCount) return
        visibleCount = newCount
        end = if (followLatest) {
            maxEnd
        } else {
            (anchorPosition + (plotWidthPx - anchorX) / step).coerceIn(minEnd, maxEnd)
        }
    }

    /**
     * Zooms by [factor] and requests a timeframe step (-1 finer, +1 coarser) when crossing the
     * semantic zoom thresholds. Returns the applied delta (-1, +1) or 0 if unchanged.
     */
    fun zoomWithTimeFrame(
        factor: Float,
        anchorX: Float,
        uptimeMillis: Long,
        onTimeFrameStep: ((Int) -> Boolean)?,
    ): Int {
        zoom(factor, anchorX)
        if (onTimeFrameStep == null || candles.isEmpty()) return 0
        if (lastTimeFrameSwitchMillis != Long.MIN_VALUE && uptimeMillis - lastTimeFrameSwitchMillis < TIMEFRAME_SWITCH_COOLDOWN_MS) {
            return 0
        }
        val delta = when {
            factor > 1f && visibleCount <= ZOOM_IN_SWITCH_THRESHOLD -> -1
            factor < 1f && visibleCount >= ZOOM_OUT_SWITCH_THRESHOLD -> 1
            else -> return 0
        }
        val periodMs = timeFrameMillis(timeFrame) ?: return 0
        val anchorIndex = indexAt(anchorX) ?: candles.lastIndex
        val anchorTimestampMs = candleTimestampMillis(candles[anchorIndex].timestamp)
        val rightOffsetFraction = ((plotWidthPx - anchorX) / plotWidthPx).coerceIn(0f, 1f)
        pendingAnchor = PendingTimeFrameAnchor(
            anchorTimestampMs = anchorTimestampMs,
            rightOffsetFraction = rightOffsetFraction,
            visibleDurationMs = (visibleCount * periodMs).toLong().coerceAtLeast(periodMs),
            followLatest = followLatest,
            delta = delta,
        )
        return if (onTimeFrameStep(delta)) {
            lastTimeFrameSwitchMillis = uptimeMillis
            lastZoomAnchorX = anchorX
            delta
        } else {
            pendingAnchor = null
            0
        }
    }

    /** Moves the crosshair and returns true only when the selected candle changes. */
    fun select(x: Float, y: Float? = selectedY): Boolean {
        val previousSelectedIndex = selectedIndex
        val index = indexAt(x)
        selectedIndex = index
        selectedY = if (index != null && y != null && y.isFinite()) y else null
        return index != previousSelectedIndex
    }

    fun clearSelection() {
        selectedIndex = null
        selectedY = null
    }

    fun startScroll() {
        isScrolling = true
    }

    fun fling(scope: CoroutineScope, velocityPx: Float, decay: DecayAnimationSpec<Float>) {
        stopFling()
        isScrolling = true
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                var last = 0f
                AnimationState(initialValue = 0f, initialVelocity = velocityPx).animateDecay(decay) {
                    val delta = value - last
                    last = value
                    if (!scrollByPx(delta)) cancelAnimation()
                }
            } finally {
                if (flingJob === coroutineContext[Job]) {
                    flingJob = null
                    isScrolling = false
                }
            }
        }
        flingJob = job
        job.start()
    }

    fun stopFling() {
        flingJob?.cancel()
        flingJob = null
        isScrolling = false
    }
}

/**
 * Candles refresh less often than the market price, so fold the live price into the
 * current candle. Skipped once that candle's period is over, since the live price then
 * belongs to a candle the next refresh will add.
 */
private fun List<ChartCandle>.withLivePrice(price: Double?, timeFrame: String): List<ChartCandle> {
    val last = lastOrNull() ?: return this
    if (price == null) return this
    val period = timeFrameMillis(timeFrame) ?: return this
    val start = if (last.timestamp < 1_000_000_000_000L) last.timestamp * 1000 else last.timestamp
    if (System.currentTimeMillis() >= start + period) return this
    return dropLast(1) + last.copy(close = price, high = max(last.high, price), low = min(last.low, price))
}

private fun timeFrameMillis(timeFrame: String): Long? {
    val value = timeFrame.dropLast(1).toLongOrNull() ?: return null
    val unit = when (timeFrame.last().lowercaseChar()) {
        'm' -> 60_000L
        'h' -> 3_600_000L
        'd' -> 86_400_000L
        'w' -> 604_800_000L
        else -> return null
    }
    return value * unit
}

internal fun List<CandleItem>.toChartCandles(): List<ChartCandle> = mapNotNull { item ->
    ChartCandle(
        timestamp = item.timestamp,
        open = item.open.toDoubleOrNull() ?: return@mapNotNull null,
        high = item.high.toDoubleOrNull() ?: return@mapNotNull null,
        low = item.low.toDoubleOrNull() ?: return@mapNotNull null,
        close = item.close.toDoubleOrNull() ?: return@mapNotNull null,
    )
}

@Composable
internal fun ViewportCandleChart(
    items: List<CandleItem>,
    timeFrame: String,
    marketPriceText: String?,
    priceScale: Int?,
    interactive: Boolean = true,
    onRequestTimeFrameStep: ((Int) -> Boolean)? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Float>()
    val textMeasurer = rememberTextMeasurer()
    val state = remember { CandleChartState() }
    val expandedScreen = context.isExpandedSheetScreen()
    val priceRange = remember { PriceRangeAnimator() }
    val axisStepAnimator = remember { PriceAxisStepAnimator() }
    val latestPriceAnimator = remember { LatestPriceAnimator() }
    var previousSnapshot by remember { mutableStateOf<CandleTransitionSnapshot?>(null) }
    val transitionProgress = remember { Animatable(1f) }
    var transitionJob by remember { mutableStateOf<Job?>(null) }
    val onRequestTimeFrameStepState = rememberUpdatedState(onRequestTimeFrameStep)

    LaunchedEffect(items, marketPriceText, timeFrame) {
        val livePrice = marketPriceText?.toDoubleOrNull()
        val switchingTimeFrame = state.candles.isNotEmpty() && state.timeFrame.isNotEmpty() && state.timeFrame != timeFrame
        if (switchingTimeFrame) {
            val oldPeriod = timeFrameMillis(state.timeFrame) ?: 0L
            previousSnapshot = CandleTransitionSnapshot(
                candles = state.candles,
                visibleCount = state.visibleCount,
                end = state.end,
                periodMs = oldPeriod,
                pivotX = (state.lastZoomAnchorX ?: state.plotWidthPx).coerceIn(0f, state.plotWidthPx),
            )
            transitionJob?.cancel()
            transitionJob = scope.launch {
                try {
                    transitionProgress.snapTo(0f)
                    transitionProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = TIMEFRAME_TRANSITION_DURATION_MS, easing = FastOutSlowInEasing),
                    )
                } finally {
                    if (transitionProgress.value >= 0.99f) {
                        previousSnapshot = null
                    }
                }
            }
        }
        state.updateCandles(items.toChartCandles().withLivePrice(livePrice, timeFrame), timeFrame)
    }

    val candles = state.candles
    if (candles.isEmpty()) return

    val priceDecimals = remember(items, priceScale) {
        priceScale?.coerceIn(0, 18)
            ?: items.maxOfOrNull { it.close.toBigDecimalOrNull()?.stripTrailingZeros()?.scale() ?: 0 }?.coerceIn(0, 10)
            ?: 2
    }
    val locale = Locale.getDefault()
    val formatter = remember(priceDecimals, timeFrame, locale) { ChartFormatter(priceDecimals, timeFrame, locale) }
    val latestPrice = marketPriceText?.toDoubleOrNull() ?: candles.last().close
    val latestPriceText = formatter.price(latestPrice)

    // Scroll and zoom state is only read in the draw phase and snapshotFlow, so dragging redraws without recomposing.
    val latestPriceState = rememberUpdatedState(latestPrice)
    if (!latestPriceAnimator.initialized) {
        latestPriceAnimator.snapTo(latestPrice)
    }
    LaunchedEffect(latestPrice) {
        latestPriceAnimator.animateTo(latestPrice)
    }
    if (!priceRange.initialized) {
        priceRange.snapTo(Snapshot.withoutReadObservation { visiblePriceRange(candles, state.visibleIndices(), latestPrice) })
    }
    LaunchedEffect(state) {
        snapshotFlow { visiblePriceRange(state.candles, state.visibleIndices(), latestPriceState.value) to state.isScrolling }
            .collectLatest { (target, hold) -> priceRange.animateTo(target, hold) }
    }
    LaunchedEffect(priceRange) {
        snapshotFlow { nicePriceStep(priceRange.value.max - priceRange.value.min, GRID_LINE_COUNT) }
            .collectLatest { step -> axisStepAnimator.animateTo(step) }
    }
    // Size the axis from all candles so scrolling never changes the plot width (and candle width).
    val axisTexts = remember(candles, latestPriceText, formatter) {
        listOf(
            formatter.price(candles.maxOf { it.high }),
            formatter.price(candles.minOf { it.low }),
            latestPriceText,
        )
    }

    val quoteColorPref = context.defaultSharedPreferences.getBoolean(Constants.Account.PREF_QUOTE_COLOR, false)
    val green = MixinAppTheme.colors.marketGreen
    val red = MixinAppTheme.colors.marketRed
    val colors = ChartColors(
        up = if (quoteColorPref) red else green,
        down = if (quoteColorPref) green else red,
        upText = if (quoteColorPref) MixinAppTheme.colors.walletRed else MixinAppTheme.colors.walletGreen,
        downText = if (quoteColorPref) MixinAppTheme.colors.walletGreen else MixinAppTheme.colors.walletRed,
        grid = MixinAppTheme.colors.textAssist.copy(alpha = 0.3f),
        label = MixinAppTheme.colors.textAssist,
        crosshair = MixinAppTheme.colors.textAssist.copy(alpha = 0.7f),
        crosshairTagBackground = Color(0xFF3A3A3C),
        cardBackground = Color(0xF03A3A3C),
        cardLabel = Color(0xFFAEAEB2),
        cardValue = Color.White,
    )
    val labels = CandleLabels(
        open = stringResource(R.string.Candle_Open),
        close = stringResource(R.string.Candle_Close),
        high = stringResource(R.string.Candle_High),
        low = stringResource(R.string.Candle_Low),
        date = stringResource(R.string.Date),
    )
    val labelStyle = TextStyle(fontSize = 11.sp, color = colors.label)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val axisWidthPx = with(density) {
            val widest = axisTexts.maxOf { textMeasurer.measure(it, labelStyle).size.width }
            max(widest + 16.dp.toPx(), 48.dp.toPx())
        }
        state.plotWidthPx = (constraints.maxWidth - axisWidthPx).coerceAtLeast(1f)
        if (expandedScreen) {
            SideEffect { state.applyDefaultSpacing(with(density) { LARGE_SCREEN_CANDLE_SPACING.toPx() }) }
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (interactive) {
                        Modifier.pointerInput(state) {
                            detectChartGestures(
                                state = state,
                                scope = scope,
                                decay = decay,
                                onLongPress = context::heavyClickVibrate,
                                onSelectionMove = context::clickVibrate,
                                onTimeFrameStep = { delta -> onRequestTimeFrameStepState.value?.invoke(delta) ?: false },
                                onTimeFrameSwitched = context::clickVibrate,
                            )
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            drawChart(
                state = state,
                range = priceRange.value,
                timeFrame = timeFrame,
                formatter = formatter,
                latestPrice = latestPriceAnimator.value,
                latestPriceText = latestPriceText,
                colors = colors,
                labels = labels,
                textMeasurer = textMeasurer,
                labelStyle = labelStyle,
                axisStepAnimator = axisStepAnimator,
                previousSnapshot = previousSnapshot,
                transitionProgress = transitionProgress.value,
            )
        }
    }
}

@Immutable
private data class ChartColors(
    val up: Color,
    val down: Color,
    val upText: Color,
    val downText: Color,
    val grid: Color,
    val label: Color,
    val crosshair: Color,
    val crosshairTagBackground: Color,
    val cardBackground: Color,
    val cardLabel: Color,
    val cardValue: Color,
)

@Immutable
private data class CandleLabels(
    val open: String,
    val close: String,
    val high: String,
    val low: String,
    val date: String,
)

private fun visiblePriceRange(candles: List<ChartCandle>, visible: IntRange, latestPrice: Double): PriceRange {
    var low = Double.MAX_VALUE
    var high = -Double.MAX_VALUE
    for (i in visible) {
        low = min(low, candles[i].low)
        high = max(high, candles[i].high)
    }
    // Only stretch the axis to the live price while the latest candle is on screen.
    if (visible.last == candles.lastIndex) {
        low = min(low, latestPrice)
        high = max(high, latestPrice)
    }
    if (low > high) return PriceRange(0.0, 1.0)
    if (high == low) {
        val pad = max(abs(high) * 0.001, 1e-8)
        return PriceRange(low - pad, high + pad)
    }
    val pad = (high - low) * PRICE_PADDING_RATIO
    return PriceRange(low - pad, high + pad)
}

@Stable
private class PriceRangeAnimator {
    private var from = PriceRange(0.0, 1.0)
    private var to = from
    private val progress = Animatable(1f)
    var initialized = false
        private set

    val value: PriceRange get() = lerp(from, to, progress.value)

    fun snapTo(target: PriceRange) {
        from = target
        to = target
        initialized = true
    }

    // While held, only grow the range so candles scrolled into view are never clipped;
    // once released, animate to the latest target.
    suspend fun animateTo(target: PriceRange, hold: Boolean) {
        val current = value
        val next = if (hold) PriceRange(min(current.min, target.min), max(current.max, target.max)) else target
        if (next == to || (hold && next == current)) return
        from = current
        to = next
        progress.snapTo(0f)
        progress.animateTo(1f, tween(durationMillis = 220, easing = FastOutSlowInEasing))
    }
}

private fun lerp(from: PriceRange, to: PriceRange, fraction: Float): PriceRange = PriceRange(
    min = from.min + (to.min - from.min) * fraction,
    max = from.max + (to.max - from.max) * fraction,
)

@Stable
private class LatestPriceAnimator {
    private var from = 0.0
    private var to = 0.0
    private val progress = Animatable(1f)
    var initialized = false
        private set

    val value: Double get() = from + (to - from) * progress.value

    fun snapTo(target: Double) {
        from = target
        to = target
        initialized = true
    }

    suspend fun animateTo(target: Double) {
        if (!initialized) {
            snapTo(target)
            return
        }
        if (target == to) return
        from = value
        to = target
        progress.snapTo(0f)
        progress.animateTo(1f, tween(durationMillis = LATEST_PRICE_ANIMATION_DURATION_MS, easing = FastOutSlowInEasing))
    }
}

@Stable
private class PriceAxisStepAnimator {
    var currentStep by mutableStateOf(0.0)
        private set
    var previousStep by mutableStateOf<Double?>(null)
        private set
    private val progress = Animatable(1f)

    val transitionProgress: Float get() = progress.value

    suspend fun animateTo(step: Double) {
        if (step <= 0.0 || step == currentStep) return
        if (currentStep <= 0.0) {
            currentStep = step
            previousStep = null
            progress.snapTo(1f)
            return
        }
        previousStep = currentStep
        currentStep = step
        progress.snapTo(0f)
        progress.animateTo(1f, tween(durationMillis = AXIS_STEP_TRANSITION_DURATION_MS, easing = FastOutSlowInEasing))
        previousStep = null
    }
}

internal fun nicePriceStep(span: Double, targetLines: Int = GRID_LINE_COUNT): Double {
    if (!span.isFinite() || span <= 0.0) return 1.0
    val rawStep = span / max(1, targetLines).toDouble()
    val magnitude = 10.0.pow(floor(log10(rawStep)))
    val normalized = rawStep / magnitude
    val niceNormalized = when {
        normalized <= 1.25 -> 1.0
        normalized <= 2.25 -> 2.0
        normalized <= 3.5 -> 2.5
        normalized <= 7.0 -> 5.0
        else -> 10.0
    }
    return niceNormalized * magnitude
}

internal fun nicePriceTicks(minPrice: Double, maxPrice: Double, step: Double): List<Double> {
    if (!step.isFinite() || step <= 0.0 || maxPrice <= minPrice) return emptyList()
    val firstIndex = ceil(minPrice / step).toLong()
    val lastIndex = floor(maxPrice / step).toLong()
    if (lastIndex < firstIndex || lastIndex - firstIndex > 20L) return emptyList()
    return (firstIndex..lastIndex).map { it * step }
}

private fun isMultipleOfStep(value: Double, step: Double): Boolean {
    if (step <= 0.0) return false
    val ratio = value / step
    return abs(ratio - ratio.roundToLong()) < 1e-4
}

private enum class GestureMode { Cancelled, Drag, Pinch, Select }

internal suspend fun PointerInputScope.detectChartGestures(
    state: CandleChartState,
    scope: CoroutineScope,
    decay: DecayAnimationSpec<Float>,
    onLongPress: () -> Unit,
    onSelectionMove: () -> Unit,
    onTimeFrameStep: ((Int) -> Boolean)? = null,
    onTimeFrameSwitched: () -> Unit = {},
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        state.stopFling()
        val tracker = VelocityTracker().apply { addPointerInputChange(down) }
        val longPressTimeout = min(viewConfiguration.longPressTimeoutMillis, LONG_PRESS_TIMEOUT_MS)
        val longPressDeadline = down.uptimeMillis + longPressTimeout
        var lastPosition = down.position
        var totalDrag = Offset.Zero

        // Keep a single timeout across all pending pointer events so high-frequency micro-moves
        // cannot repeatedly reset Compose's 8ms timeout micro-delay and starve long press.
        val initialMode = withTimeoutOrNull(longPressTimeout) {
            while (true) {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) return@withTimeoutOrNull GestureMode.Cancelled

                val primary = pressed.first()
                lastPosition = primary.position

                // A parent (the page's vertical scroll) claimed the gesture.
                if (event.changes.any { it.isConsumed }) return@withTimeoutOrNull GestureMode.Cancelled
                if (pressed.size > 1) {
                    state.clearSelection()
                    return@withTimeoutOrNull GestureMode.Pinch
                }

                totalDrag += primary.positionChange()
                if (totalDrag.getDistance() > viewConfiguration.touchSlop) {
                    if (abs(totalDrag.x) < abs(totalDrag.y)) return@withTimeoutOrNull GestureMode.Cancelled
                    tracker.addPointerInputChange(primary)
                    primary.consume()
                    return@withTimeoutOrNull GestureMode.Drag
                }

                if (primary.uptimeMillis >= longPressDeadline) {
                    primary.consume()
                    return@withTimeoutOrNull GestureMode.Select
                }
            }
        } ?: GestureMode.Select

        if (initialMode == GestureMode.Cancelled) return@awaitEachGesture

        var mode = initialMode
        var finishedNormally = false
        var selectX = lastPosition.x
        var selectY = lastPosition.y
        var lastSelectionHapticMillis = down.uptimeMillis - SELECTION_HAPTIC_INTERVAL_MS
        fun moveSelection(uptimeMillis: Long) {
            if (state.select(selectX, selectY) && uptimeMillis - lastSelectionHapticMillis >= SELECTION_HAPTIC_INTERVAL_MS) {
                lastSelectionHapticMillis = uptimeMillis
                onSelectionMove()
            }
        }

        var edgeScrollJob: Job? = null
        try {
            when (mode) {
                GestureMode.Drag -> {
                    state.clearSelection()
                    state.startScroll()
                    // Apply the movement spent crossing touch slop so the candle under the finger stays under it.
                    state.scrollByPx(totalDrag.x)
                }
                GestureMode.Select -> {
                    // Long press: scrub through candles; the chart only scrolls while the finger rests near an edge.
                    state.stopFling()
                    if (state.select(selectX, selectY)) onLongPress()
                    val edgePx = EDGE_SCROLL_ZONE.toPx()
                    edgeScrollJob = scope.launch {
                        var lastFrameNanos = withFrameNanos { it }
                        while (true) {
                            val frameNanos = withFrameNanos { it }
                            val frameSeconds = (frameNanos - lastFrameNanos) / 1_000_000_000f
                            lastFrameNanos = frameNanos
                            if (state.scrollAtEdge(selectX, edgePx, frameSeconds)) moveSelection(frameNanos / 1_000_000L)
                        }
                    }
                }
                GestureMode.Pinch, GestureMode.Cancelled -> Unit
            }

            while (true) {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) {
                    finishedNormally = true
                    when (mode) {
                        GestureMode.Drag -> state.fling(scope, tracker.calculateVelocity().x, decay)
                        // The detail card is only shown while the finger is held down.
                        GestureMode.Select -> state.clearSelection()
                        GestureMode.Pinch, GestureMode.Cancelled -> Unit
                    }
                    break
                }

                val primary = pressed.first()
                when (mode) {
                    GestureMode.Drag -> {
                        if (pressed.size > 1) {
                            mode = GestureMode.Pinch
                            state.stopFling()
                        } else {
                            tracker.addPointerInputChange(primary)
                            state.scrollByPx(primary.positionChange().x)
                            primary.consume()
                        }
                    }
                    GestureMode.Pinch -> {
                        val zoom = event.pressedZoom()
                        if (zoom != 1f) {
                            val switched = state.zoomWithTimeFrame(
                                factor = zoom,
                                anchorX = event.pressedCentroid().x,
                                uptimeMillis = primary.uptimeMillis,
                                onTimeFrameStep = onTimeFrameStep,
                            )
                            if (switched != 0) onTimeFrameSwitched()
                        }
                        state.scrollByPx(event.pressedPan().x)
                        pressed.forEach { it.consume() }
                    }
                    GestureMode.Select -> {
                        selectX = primary.position.x
                        selectY = primary.position.y
                        moveSelection(primary.uptimeMillis)
                        pressed.forEach { it.consume() }
                    }
                    GestureMode.Cancelled -> break
                }
            }
        } finally {
            edgeScrollJob?.cancel()
            if (!finishedNormally) {
                state.clearSelection()
                state.stopFling()
            }
        }
    }
}

private fun PointerEvent.pressedChanges(): List<PointerInputChange> = changes.filter { it.pressed }

private fun PointerEvent.pressedCentroid(): Offset {
    val pressed = pressedChanges()
    if (pressed.isEmpty()) return Offset.Zero
    return Offset(
        pressed.sumOf { it.position.x.toDouble() }.toFloat() / pressed.size,
        pressed.sumOf { it.position.y.toDouble() }.toFloat() / pressed.size,
    )
}

private fun PointerEvent.previousPressedCentroid(): Offset {
    val pressed = pressedChanges()
    if (pressed.isEmpty()) return Offset.Zero
    return Offset(
        pressed.sumOf { it.previousPosition.x.toDouble() }.toFloat() / pressed.size,
        pressed.sumOf { it.previousPosition.y.toDouble() }.toFloat() / pressed.size,
    )
}

private fun PointerEvent.pressedPan(): Offset = pressedCentroid() - previousPressedCentroid()

private fun PointerEvent.pressedZoom(): Float {
    val pressed = pressedChanges()
    if (pressed.size < 2) return 1f
    val current = pressedCentroid()
    val previous = previousPressedCentroid()
    val currentSpan = pressed.map { hypot(it.position.x - current.x, it.position.y - current.y) }.average()
    val previousSpan = pressed.map { hypot(it.previousPosition.x - previous.x, it.previousPosition.y - previous.y) }.average()
    return if (previousSpan > 0) (currentSpan / previousSpan).toFloat() else 1f
}

internal fun priceAtY(y: Float, plotTop: Float, plotBottom: Float, minPrice: Double, maxPrice: Double): Double {
    val plotHeight = plotBottom - plotTop
    if (plotHeight <= 0f || maxPrice <= minPrice) return minPrice
    val clampedY = y.coerceIn(plotTop, plotBottom)
    val fraction = (plotBottom - clampedY).toDouble() / plotHeight
    return (minPrice + fraction * (maxPrice - minPrice)).coerceIn(minPrice, maxPrice)
}

private fun DrawScope.drawChart(
    state: CandleChartState,
    range: PriceRange,
    timeFrame: String,
    formatter: ChartFormatter,
    latestPrice: Double,
    latestPriceText: String,
    colors: ChartColors,
    labels: CandleLabels,
    textMeasurer: TextMeasurer,
    labelStyle: TextStyle,
    axisStepAnimator: PriceAxisStepAnimator,
    previousSnapshot: CandleTransitionSnapshot? = null,
    transitionProgress: Float = 1f,
) {
    val candles = state.candles
    val plotWidth = state.plotWidthPx
    val plotTop = 8.dp.toPx()
    val plotBottom = size.height - 24.dp.toPx()
    val plotHeight = plotBottom - plotTop
    val axisTextX = plotWidth + 8.dp.toPx()
    val priceSpan = range.max - range.min
    if (plotHeight <= 0f || priceSpan <= 0.0) return
    fun yOf(price: Double): Float = plotBottom - ((price - range.min) / priceSpan * plotHeight).toFloat()

    // Current price line and pill tag, computed first so nearby axis labels fade cleanly behind it.
    val latestColor = if (latestPrice >= candles.last().open) colors.up else colors.down
    val latestY = yOf(latestPrice)
    val showLatest = latestY in plotTop..plotBottom
    val tagStyle = labelStyle.copy(color = Color.White)
    val latestLayout = textMeasurer.measure(latestPriceText, tagStyle)
    val tagPadH = 6.dp.toPx()
    val tagPadV = 2.dp.toPx()
    val latestTagHeight = latestLayout.size.height + tagPadV * 2

    // Sliding nice-step grid lines and right-side price labels.
    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
    val edgeFadePx = 14.dp.toPx()
    val currentStep = axisStepAnimator.currentStep.takeIf { it > 0.0 } ?: nicePriceStep(priceSpan, GRID_LINE_COUNT)
    val previousStep = axisStepAnimator.previousStep
    val stepProgress = axisStepAnimator.transitionProgress.coerceIn(0f, 1f)

    fun drawTick(price: Double, baseAlpha: Float) {
        if (baseAlpha <= 0.01f) return
        val y = yOf(price)
        if (y < plotTop || y > plotBottom) return
        val distToEdge = min(y - plotTop, plotBottom - y)
        val edgeAlpha = (distToEdge / edgeFadePx).coerceIn(0f, 1f)
        val lineAlpha = baseAlpha * edgeAlpha
        if (lineAlpha <= 0.01f) return

        drawLine(
            color = colors.grid.copy(alpha = colors.grid.alpha * lineAlpha),
            start = Offset(0f, y),
            end = Offset(plotWidth, y),
            strokeWidth = 1.dp.toPx(),
            pathEffect = dash,
        )

        val priceText = formatter.price(price)
        val layout = textMeasurer.measure(priceText, labelStyle)
        val labelHeight = layout.size.height.toFloat()
        if (y - labelHeight / 2 < 0f || y + labelHeight / 2 > size.height) return
        var textAlpha = lineAlpha
        if (showLatest) {
            val minGap = (latestTagHeight + labelHeight) / 2 + 2.dp.toPx()
            val dist = abs(y - latestY)
            if (dist < minGap) {
                textAlpha *= (dist / minGap).coerceIn(0f, 1f) * 0.25f
            }
        }
        if (textAlpha <= 0.02f) return
        val tickLayout = if (textAlpha >= 0.99f) {
            layout
        } else {
            textMeasurer.measure(
                priceText,
                labelStyle.copy(color = labelStyle.color.copy(alpha = labelStyle.color.alpha * textAlpha)),
            )
        }
        drawText(tickLayout, topLeft = Offset(axisTextX, y - labelHeight / 2))
    }

    if (previousStep != null && stepProgress < 1f) {
        for (tick in nicePriceTicks(range.min, range.max, previousStep)) {
            if (!isMultipleOfStep(tick, currentStep)) {
                drawTick(tick, 1f - stepProgress)
            }
        }
    }
    for (tick in nicePriceTicks(range.min, range.max, currentStep)) {
        val alpha = if (previousStep != null && stepProgress < 1f && !isMultipleOfStep(tick, previousStep)) {
            stepProgress
        } else {
            1f
        }
        drawTick(tick, alpha)
    }

    // Candles with merge/split horizontal morph when switching timeframes.
    val visible = state.visibleIndices()
    val currentAlpha = transitionProgress.coerceIn(0f, 1f)
    clipRect(left = 0f, top = plotTop, right = plotWidth, bottom = plotBottom) {
        if (previousSnapshot != null && currentAlpha < 1f) {
            val newPeriodMs = timeFrameMillis(timeFrame) ?: 0L
            val zoomingIn = newPeriodMs > 0L && previousSnapshot.periodMs > 0L && newPeriodMs < previousSnapshot.periodMs
            val oldScaleX = if (zoomingIn) 1f + 0.25f * currentAlpha else 1f - 0.20f * currentAlpha
            val newScaleX = if (zoomingIn) 0.84f + 0.16f * currentAlpha else 1.18f - 0.18f * currentAlpha
            val oldAlpha = ((1f - currentAlpha * 2.2f).coerceIn(0f, 1f)) * 0.35f
            val newAlpha = (currentAlpha * 1.4f).coerceIn(0f, 1f)
            val pivot = Offset(previousSnapshot.pivotX.coerceIn(0f, plotWidth), 0f)

            if (oldAlpha > 0.01f) {
                scale(scaleX = oldScaleX, scaleY = 1f, pivot = pivot) {
                    drawCandleSeries(
                        candles = previousSnapshot.candles,
                        visibleCount = previousSnapshot.visibleCount,
                        end = previousSnapshot.end,
                        plotWidth = plotWidth,
                        plotBottom = plotBottom,
                        plotHeight = plotHeight,
                        range = range,
                        colors = colors,
                        alpha = oldAlpha,
                    )
                }
            }
            scale(scaleX = newScaleX, scaleY = 1f, pivot = pivot) {
                drawCandleSeries(
                    candles = candles,
                    visibleCount = state.visibleCount,
                    end = state.end,
                    plotWidth = plotWidth,
                    plotBottom = plotBottom,
                    plotHeight = plotHeight,
                    range = range,
                    colors = colors,
                    alpha = newAlpha,
                )
            }
        } else {
            drawCandleSeries(
                candles = candles,
                visibleCount = state.visibleCount,
                end = state.end,
                plotWidth = plotWidth,
                plotBottom = plotBottom,
                plotHeight = plotHeight,
                range = range,
                colors = colors,
                alpha = 1f,
            )
        }
    }

    fun tagBounds(layout: TextLayoutResult, y: Float): Rect {
        val width = layout.size.width + tagPadH * 2
        val height = layout.size.height + tagPadV * 2
        val left = (axisTextX - tagPadH).coerceIn(0f, max(0f, size.width - width))
        val top = (y - height / 2).coerceIn(0f, max(0f, size.height - height))
        return Rect(Offset(left, top), Size(width, height))
    }

    val selection = state.selectedIndex?.let { index ->
        val candle = candles.getOrNull(index) ?: return@let null
        val crosshairY = (state.selectedY ?: yOf(candle.close)).coerceIn(plotTop, plotBottom)
        val crosshairPriceText = formatter.price(priceAtY(crosshairY, plotTop, plotBottom, range.min, range.max))
        val layout = textMeasurer.measure(crosshairPriceText, tagStyle)
        CandleSelection(
            candle = candle,
            centerX = state.xOf(index + 0.5f),
            crosshairY = crosshairY,
            tagLayout = layout,
            tagBounds = tagBounds(layout, crosshairY),
        )
    }

    if (showLatest) {
        val latestBounds = tagBounds(latestLayout, latestY)
        val crosshairBounds = selection?.tagBounds
        val gap = 1.dp.toPx()
        val overlapsCrosshairTag = crosshairBounds != null &&
            crosshairBounds.top < latestBounds.bottom + gap && latestBounds.top < crosshairBounds.bottom + gap
        drawLine(latestColor.copy(alpha = 0.6f), Offset(0f, latestY), Offset(plotWidth, latestY), strokeWidth = 1.dp.toPx(), pathEffect = dash)
        if (!overlapsCrosshairTag) {
            drawTag(latestLayout, latestBounds.topLeft, tagPadH, tagPadV, latestColor)
        }
    }

    // First and last visible times.
    val timeY = plotBottom + 6.dp.toPx()
    val first = visible.first.coerceAtLeast(ceil(state.end - state.visibleCount).toInt()).coerceAtMost(visible.last)
    val startLayout = textMeasurer.measure(formatter.candleTime(candles[first].timestamp), labelStyle)
    val endLayout = textMeasurer.measure(formatter.candleTime(candles[visible.last].timestamp), labelStyle)
    drawText(startLayout, topLeft = Offset(0f, timeY))
    drawText(endLayout, topLeft = Offset(max(startLayout.size.width + 8.dp.toPx(), plotWidth - endLayout.size.width), timeY))

    if (selection == null) return
    drawSelection(
        selection = selection,
        plotWidth = plotWidth,
        plotTop = plotTop,
        plotBottom = plotBottom,
        dash = dash,
        tagPadH = tagPadH,
        tagPadV = tagPadV,
        formatter = formatter,
        colors = colors,
        labels = labels,
        textMeasurer = textMeasurer,
    )
}

private fun DrawScope.drawCandleSeries(
    candles: List<ChartCandle>,
    visibleCount: Float,
    end: Float,
    plotWidth: Float,
    plotBottom: Float,
    plotHeight: Float,
    range: PriceRange,
    colors: ChartColors,
    alpha: Float,
) {
    if (candles.isEmpty() || alpha <= 0f || visibleCount <= 0f) return
    val priceSpan = range.max - range.min
    if (priceSpan <= 0.0) return
    val step = plotWidth / visibleCount
    val bodyWidth = step * BODY_WIDTH_RATIO
    val wickWidth = (bodyWidth * WICK_WIDTH_RATIO).coerceIn(1.5.dp.toPx(), 3.dp.toPx())
    val first = floor(end - visibleCount).toInt().coerceAtLeast(0)
    val last = (ceil(end).toInt() - 1).coerceAtMost(candles.lastIndex)
    if (first > last) return
    fun yOf(price: Double): Float = plotBottom - ((price - range.min) / priceSpan * plotHeight).toFloat()
    for (i in first..last) {
        val candle = candles[i]
        val baseColor = if (candle.close >= candle.open) colors.up else colors.down
        val color = if (alpha >= 1f) baseColor else baseColor.copy(alpha = baseColor.alpha * alpha)
        val centerX = plotWidth - (end - (i + 0.5f)) * step
        val highY = yOf(candle.high)
        val lowY = yOf(candle.low)
        drawRoundRect(
            color = color,
            topLeft = Offset(centerX - wickWidth / 2, highY),
            size = Size(wickWidth, max(lowY - highY, wickWidth)),
            cornerRadius = CornerRadius(wickWidth / 2),
        )
        val bodyTop = min(yOf(candle.open), yOf(candle.close))
        val bodyHeight = max(abs(yOf(candle.open) - yOf(candle.close)), wickWidth)
        drawRoundRect(
            color = color,
            topLeft = Offset(centerX - bodyWidth / 2, bodyTop),
            size = Size(bodyWidth, bodyHeight),
            cornerRadius = CornerRadius(min(bodyWidth / 3, bodyHeight / 2)),
        )
    }
}

private class CandleSelection(
    val candle: ChartCandle,
    val centerX: Float,
    val crosshairY: Float,
    val tagLayout: TextLayoutResult,
    val tagBounds: Rect,
)

private fun DrawScope.drawSelection(
    selection: CandleSelection,
    plotWidth: Float,
    plotTop: Float,
    plotBottom: Float,
    dash: PathEffect,
    tagPadH: Float,
    tagPadV: Float,
    formatter: ChartFormatter,
    colors: ChartColors,
    labels: CandleLabels,
    textMeasurer: TextMeasurer,
) {
    val centerX = selection.centerX
    val crosshairY = selection.crosshairY
    val strokeWidth = 1.dp.toPx()
    if (centerX in 0f..plotWidth) {
        drawLine(colors.crosshair, Offset(centerX, plotTop), Offset(centerX, plotBottom), strokeWidth = strokeWidth, pathEffect = dash)
    }
    drawLine(colors.crosshair, Offset(0f, crosshairY), Offset(plotWidth, crosshairY), strokeWidth = strokeWidth, pathEffect = dash)

    drawTag(selection.tagLayout, selection.tagBounds.topLeft, tagPadH, tagPadV, colors.crosshairTagBackground)

    // Detail card beside the crosshair, on the side with more room.
    val selected = selection.candle
    val labelStyle = TextStyle(fontSize = 11.sp, color = colors.cardLabel)
    val valueStyle = TextStyle(fontSize = 11.sp, color = colors.cardValue)
    val change = if (selected.open != 0.0) (selected.close - selected.open) / selected.open * 100 else 0.0
    val changeColor = if (selected.close >= selected.open) colors.upText else colors.downText
    val changeText = (if (change >= 0) "\u2191" else "\u2193") +
        BigDecimal(abs(change)).setScale(2, RoundingMode.HALF_UP).toPlainString() + "%"
    fun measureValue(value: String) = textMeasurer.measure(value, valueStyle)
    val rows = listOf(
        labels.open to measureValue(formatter.price(selected.open)),
        labels.close to measureValue(formatter.price(selected.close)),
        labels.high to measureValue(formatter.price(selected.high)),
        labels.low to measureValue(formatter.price(selected.low)),
        labels.date to measureValue(formatter.cardDate(selected.timestamp)),
    ).map { (label, value) -> textMeasurer.measure(label, labelStyle) to value }
    val changeLayout = textMeasurer.measure(changeText, valueStyle.copy(color = changeColor))

    val padH = 8.dp.toPx()
    val padV = 6.dp.toPx()
    val columnGap = 8.dp.toPx()
    val changeGap = 4.dp.toPx()
    val rowGap = 1.dp.toPx()
    val labelWidth = rows.maxOf { it.first.size.width }.toFloat()
    val valueWidth = rows.mapIndexed { i, (_, value) ->
        value.size.width + if (i == 1) changeGap + changeLayout.size.width else 0f
    }.maxOf { it.toFloat() }
    val rowHeight = rows.maxOf { max(it.first.size.height, it.second.size.height) }.toFloat()
    val cardSize = Size(
        padH * 2 + labelWidth + columnGap + valueWidth,
        padV * 2 + rowHeight * rows.size + rowGap * (rows.size - 1),
    )
    // Place the card fully left or right of the vertical crosshair, never on top of it.
    val gap = 8.dp.toPx()
    val cardMaxX = min(plotWidth, selection.tagBounds.left)
    val cardAnchorX = centerX.coerceIn(0f, cardMaxX)
    val leftX = cardAnchorX - gap - cardSize.width
    val rightX = cardAnchorX + gap
    val fitsLeft = leftX >= 0f
    val fitsRight = rightX + cardSize.width <= cardMaxX
    val preferLeft = centerX > plotWidth / 2
    val cardX = when {
        preferLeft && fitsLeft -> leftX
        !preferLeft && fitsRight -> rightX
        fitsLeft -> leftX
        fitsRight -> rightX
        // Too wide for either side: pin it to the edge farther from the finger.
        preferLeft -> 0f
        else -> max(0f, cardMaxX - cardSize.width)
    }
    val cardY = plotTop
    clipRect(right = cardMaxX) {
        drawRoundRect(colors.cardBackground, topLeft = Offset(cardX, cardY), size = cardSize, cornerRadius = CornerRadius(8.dp.toPx()))

        rows.forEachIndexed { i, (label, value) ->
            val y = cardY + padV + i * (rowHeight + rowGap)
            drawText(label, topLeft = Offset(cardX + padH + labelWidth - label.size.width, y))
            val valueX = cardX + padH + labelWidth + columnGap
            drawText(value, color = colors.cardValue, topLeft = Offset(valueX, y))
            if (i == 1) drawText(changeLayout, topLeft = Offset(valueX + value.size.width + changeGap, y))
        }
    }
}

private fun DrawScope.drawTag(
    layout: TextLayoutResult,
    topLeft: Offset,
    padH: Float,
    padV: Float,
    background: Color,
) {
    val tagSize = Size(layout.size.width + padH * 2, layout.size.height + padV * 2)
    drawRoundRect(background, topLeft = topLeft, size = tagSize, cornerRadius = CornerRadius(tagSize.height / 2))
    drawText(layout, topLeft = Offset(topLeft.x + padH, topLeft.y + padV))
}

/**
 * Formatters for one decimals/time frame/locale combination, built once and reused by every frame.
 * [DecimalFormat] is not thread-safe, so an instance must stay on the composition/draw (UI) thread.
 */
private class ChartFormatter(private val decimals: Int, timeFrame: String, locale: Locale) {
    // Same fixed-scale, locale-grouped format as formatPerpsPrice, so the chart matches the rest of the page.
    private val priceFormat = DecimalFormat(if (decimals == 0) ",##0" else ",##0.${"0".repeat(decimals)}")
    private val zone = ZoneId.systemDefault()
    private val cardDateFormatter: DateTimeFormatter? = runCatching {
        val skeleton = when (timeFrame.lowercase()) {
            "1d", "1w" -> "yMMMd"
            else -> "MMMdjmm"
        }
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    }.getOrNull()
    private val candleTimeFormatter = DateTimeFormatter.ofPattern(
        when (timeFrame.lowercase()) {
            "1m", "5m", "15m", "1h", "4h" -> "MM-dd HH:mm"
            else -> "yyyy-MM-dd"
        },
    )

    fun price(price: Double): String =
        runCatching { priceFormat.format(BigDecimal(price).setScale(decimals, RoundingMode.HALF_UP)) }.getOrDefault("--")

    fun cardDate(timestamp: Long): String {
        val formatter = cardDateFormatter ?: return "--"
        return runCatching { formatter.format(Instant.ofEpochMilli(candleTimestampMillis(timestamp)).atZone(zone)) }.getOrDefault("--")
    }

    fun candleTime(timestamp: Long): String =
        runCatching { candleTimeFormatter.format(Instant.ofEpochMilli(candleTimestampMillis(timestamp)).atZone(zone)) }.getOrDefault("--")
}
