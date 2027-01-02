package one.mixin.android.ui.wallet.components

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.repository.BalanceHistoryRange
import one.mixin.android.repository.BalancePnlPoint
import one.mixin.android.repository.WaterfallChartYAxis
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

private val ScrubLabelHeight = 20.dp
private val ScrubLabelGap = 4.dp
private val ExtremumLabelHeight = 24.dp
private val ExtremumDotOuterRadius = 5.dp
private val ExtremumDotInnerRadius = 3.dp
private val ExtremumLabelGap = 2.dp
private const val TIME_TICK_COUNT = 5
private const val SCRUB_LONG_PRESS_TIMEOUT_MS = 250L

/**
 * Tracks a horizontal drag or a long press on the chart and reports the touched index. Vertical
 * movement before the drag is recognized is left to the outer scroll container.
 */
@Composable
private fun Modifier.chartScrubbing(
    pointCount: Int,
    hapticFeedback: HapticFeedback,
    indexAt: (x: Float, width: Float, count: Int) -> Int,
    onIndexChange: (Int) -> Unit,
): Modifier {
    val currentPointCount by rememberUpdatedState(pointCount)
    val currentIndexAt by rememberUpdatedState(indexAt)
    val currentOnIndexChange by rememberUpdatedState(onIndexChange)
    return pointerInput(hapticFeedback) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (currentPointCount < 1) return@awaitEachGesture
            val isDrag = withTimeoutOrNull(SCRUB_LONG_PRESS_TIMEOUT_MS) {
                awaitHorizontalDrag(down.id, viewConfiguration.touchSlop)
            }
            if (isDrag == false) return@awaitEachGesture
            var lastIndex = -1
            fun emitIndex(nextIndex: Int) {
                if (nextIndex != lastIndex) {
                    lastIndex = nextIndex
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    currentOnIndexChange(nextIndex)
                }
            }
            try {
                val count = currentPointCount
                if (count < 1) return@awaitEachGesture
                emitIndex(currentIndexAt(down.position.x, size.width.toFloat(), count))
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        change.consume()
                        break
                    }
                    val activeCount = currentPointCount
                    if (activeCount < 1) break
                    emitIndex(currentIndexAt(change.position.x, size.width.toFloat(), activeCount))
                    change.consume()
                }
            } finally {
                if (lastIndex != -1) {
                    currentOnIndexChange(-1)
                }
            }
        }
    }
}

private suspend fun AwaitPointerEventScope.awaitHorizontalDrag(pointerId: PointerId, touchSlop: Float): Boolean {
    var dx = 0f
    var dy = 0f
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == pointerId } ?: return false
        if (!change.pressed || change.isConsumed) return false
        val delta = change.positionChange()
        dx += delta.x
        dy += delta.y
        if (abs(dx) > touchSlop && abs(dx) > abs(dy)) {
            change.consume()
            return true
        }
        if (abs(dy) > touchSlop) return false
    }
}

private fun lineIndexAt(x: Float, width: Float, count: Int, horizontalInset: Float): Int {
    val plotWidth = width - horizontalInset * 2f
    if (plotWidth <= 0f || count <= 1) return 0
    return ((x - horizontalInset) / plotWidth * (count - 1)).roundToInt().coerceIn(0, count - 1)
}

@Composable
private fun scrubLabelStyle() = TextStyle(
    color = MixinAppTheme.colors.textAssist,
    fontSize = 12.sp,
    fontWeight = FontWeight.Normal,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

private fun extremumLabelStyle(color: Color) = TextStyle(
    color = color,
    fontSize = 12.sp,
    fontWeight = FontWeight.Normal,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

private fun DrawScope.drawScrubMarker(
    x: Float,
    y: Float,
    dotColor: Color,
    ringColor: Color,
    timeLabel: String?,
    textMeasurer: TextMeasurer,
    labelStyle: TextStyle,
    lineColor: Color,
    lineTop: Float = ScrubLabelHeight.toPx(),
    lineBottom: Float = size.height,
) {
    drawLine(
        color = lineColor,
        start = Offset(x, lineTop),
        end = Offset(x, lineBottom),
        strokeWidth = 1.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
    )
    drawCircle(ringColor, radius = 5.dp.toPx(), center = Offset(x, y))
    drawCircle(dotColor, radius = 3.dp.toPx(), center = Offset(x, y))
    if (timeLabel != null) {
        val layout = textMeasurer.measure(timeLabel, labelStyle)
        val left = (x - layout.size.width / 2f).coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
        val top = (lineTop - ScrubLabelGap.toPx() - layout.size.height).coerceAtLeast(0f)
        drawText(layout, topLeft = Offset(left, top))
    }
}

@Composable
internal fun WalletBalanceLineChart(
    values: List<Float>,
    rising: Boolean,
    highlightedIndex: Int,
    timeLabel: String?,
    onHighlightChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    minLabel: String? = null,
    maxLabel: String? = null,
) {
    val color = quoteColor(rising)
    val ringColor = MixinAppTheme.colors.background
    val scrubLineColor = MixinAppTheme.colors.textRemarks
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = scrubLabelStyle()
    val extremumStyle = remember(color) { extremumLabelStyle(color) }
    val hapticFeedback = LocalHapticFeedback.current
    val currentOnHighlightChange by rememberUpdatedState(onHighlightChange)
    val dotOuterRadiusPx = with(LocalDensity.current) { ExtremumDotOuterRadius.toPx() }
    val indexAt = remember(dotOuterRadiusPx) {
        { x: Float, width: Float, count: Int ->
            lineIndexAt(x, width, count, dotOuterRadiusPx)
        }
    }
    Canvas(modifier.chartScrubbing(values.size, hapticFeedback, indexAt) { currentOnHighlightChange(it) }) {
        if (values.size < 2) return@Canvas
        val stroke = 1.5.dp.toPx()
        val plotLeft = ExtremumDotOuterRadius.toPx()
        val plotRight = (size.width - plotLeft).coerceAtLeast(plotLeft + 1f)
        val plotWidth = (plotRight - plotLeft).coerceAtLeast(1f)
        val top = ExtremumLabelHeight.toPx()
        val bottom = (size.height - ExtremumLabelHeight.toPx()).coerceAtLeast(top + 1f)
        val chartHeight = (bottom - top).coerceAtLeast(1f)
        val min = values.min()
        val max = values.max()
        val span = max - min
        val stepX = plotWidth / (values.size - 1)
        fun x(index: Int) = plotLeft + index * stepX
        fun y(value: Float) = top + if (span > 0f) (max - value) / span * chartHeight else chartHeight / 2f

        val line = Path()
        values.forEachIndexed { index, value ->
            if (index == 0) line.moveTo(x(0), y(value)) else line.lineTo(x(index), y(value))
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(plotRight, size.height)
            lineTo(plotLeft, size.height)
            close()
        }
        drawPath(
            fill,
            Brush.verticalGradient(listOf(color.copy(alpha = 0.16f), color.copy(alpha = 0f)), startY = top, endY = size.height),
        )
        drawPath(line, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val highlightedValue = values.getOrNull(highlightedIndex)
        if (highlightedValue != null) {
            drawScrubMarker(
                x = x(highlightedIndex),
                y = y(highlightedValue),
                dotColor = color,
                ringColor = ringColor,
                timeLabel = timeLabel,
                textMeasurer = textMeasurer,
                labelStyle = labelStyle,
                lineColor = scrubLineColor,
                lineTop = top,
                lineBottom = size.height,
            )
        } else if (span > 0f) {
            val dotOuterRadius = ExtremumDotOuterRadius.toPx()
            val dotInnerRadius = ExtremumDotInnerRadius.toPx()
            val labelGap = ExtremumLabelGap.toPx()
            if (maxLabel != null) {
                val maxIndex = values.indexOfFirst { it == max }
                if (maxIndex >= 0) {
                    val center = Offset(x(maxIndex), top)
                    drawCircle(ringColor, radius = dotOuterRadius, center = center)
                    drawCircle(color, radius = dotInnerRadius, center = center)
                    val layout = textMeasurer.measure(maxLabel, extremumStyle)
                    val left = (center.x - layout.size.width / 2f).coerceIn(plotLeft, (plotRight - layout.size.width).coerceAtLeast(plotLeft))
                    val labelTop = (center.y - dotOuterRadius - labelGap - layout.size.height).coerceAtLeast(0f)
                    drawText(layout, topLeft = Offset(left, labelTop))
                }
            }
            if (minLabel != null) {
                val minIndex = values.indexOfFirst { it == min }
                if (minIndex >= 0) {
                    val center = Offset(x(minIndex), bottom)
                    drawCircle(ringColor, radius = dotOuterRadius, center = center)
                    drawCircle(color, radius = dotInnerRadius, center = center)
                    val layout = textMeasurer.measure(minLabel, extremumStyle)
                    val left = (center.x - layout.size.width / 2f).coerceIn(plotLeft, (plotRight - layout.size.width).coerceAtLeast(plotLeft))
                    val labelTop = (center.y + dotOuterRadius + labelGap).coerceAtMost((size.height - layout.size.height).coerceAtLeast(0f))
                    drawText(layout, topLeft = Offset(left, labelTop))
                }
            }
        }
    }
}

@Composable
internal fun WalletPnlBarChart(
    points: List<BalancePnlPoint>,
    fiatRate: Double,
    highlightedIndex: Int,
    timeLabel: String?,
    onHighlightChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val riseColor = quoteColor(true)
    val fallColor = quoteColor(false)
    val ringColor = MixinAppTheme.colors.background
    val gridColor = MixinAppTheme.colors.textAssist.copy(alpha = 0.3f)
    val zeroColor = Color(0xFF999999)
    val dimmedColor = MixinAppTheme.colors.textAssist.copy(alpha = 0.25f)
    val axisStyle = TextStyle(
        color = MixinAppTheme.colors.textAssist,
        fontSize = 10.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
    val zeroAxisStyle = axisStyle.copy(color = MixinAppTheme.colors.textPrimary)
    val scrubLineColor = MixinAppTheme.colors.textRemarks
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = scrubLabelStyle()
    val hapticFeedback = LocalHapticFeedback.current
    val axis = remember(points, fiatRate) { WaterfallChartYAxis.make(points, fiatRate) }
    val ticks = remember(axis, textMeasurer, axisStyle, zeroAxisStyle) {
        buildList {
            add(0.0 to true)
            if (axis.maxValue > 0.0) add(axis.maxValue to false)
            if (axis.minValue < 0.0) add(axis.minValue to false)
        }.map { (tick, isZero) ->
            Triple(
                tick,
                isZero,
                textMeasurer.measure(formatPnlAxisLabel(tick), if (isZero) zeroAxisStyle else axisStyle),
            )
        }
    }
    val maxLabelWidthPx = ticks.maxOf { (_, _, layout) -> layout.size.width }
    val labelPaddingPx = with(LocalDensity.current) { 6.dp.toPx() }
    val axisWidthPx = maxLabelWidthPx + labelPaddingPx
    val indexAt = remember(axisWidthPx) {
        { x: Float, width: Float, count: Int ->
            val plotWidth = (width - axisWidthPx).coerceAtLeast(1f)
            floor(x / plotWidth * count).toInt().coerceIn(0, count - 1)
        }
    }
    Canvas(modifier.chartScrubbing(points.size, hapticFeedback, indexAt, onHighlightChange)) {
        if (points.isEmpty()) return@Canvas
        val top = ScrubLabelHeight.toPx()
        val bottomInset = 6.dp.toPx()
        val plotWidth = (size.width - axisWidthPx).coerceAtLeast(1f)
        val plotHeight = (size.height - top - bottomInset).coerceAtLeast(1f)
        val plotBottom = top + plotHeight
        val zeroY = top + axis.zeroFractionFromTop.toFloat() * plotHeight
        fun y(value: Double): Float = top + axis.yFractionFromTop(value).toFloat() * plotHeight

        val lineStrokeWidth = 1.dp.toPx()
        val gridDashEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        val hasPositive = axis.maxValue > 0.0
        val hasNegative = axis.minValue < 0.0
        val zeroLayout = ticks.first { it.second }.third
        val labelHeight = zeroLayout.size.height.toFloat()
        val bottomLabelTop = minOf(plotBottom - labelHeight / 2f, size.height - labelHeight).coerceAtLeast(0f)
        val zeroLabelTop = (zeroY - labelHeight / 2f).coerceIn(
            if (hasPositive) labelHeight else 0f,
            (bottomLabelTop - if (hasNegative) labelHeight else 0f).coerceAtLeast(0f),
        )

        ticks.forEach { (tick, isZero, layout) ->
            val tickY = when {
                isZero -> zeroY
                tick > 0.0 -> top
                else -> plotBottom
            }
            if (!isZero) {
                drawLine(
                    color = gridColor,
                    start = Offset(0f, tickY),
                    end = Offset(plotWidth, tickY),
                    strokeWidth = lineStrokeWidth,
                    pathEffect = gridDashEffect,
                )
            }
            val labelLeft = (size.width - layout.size.width).coerceAtLeast(0f)
            val labelTop = when {
                isZero -> zeroLabelTop
                tick > 0.0 -> minOf(top - layout.size.height / 2f, zeroLabelTop - layout.size.height).coerceAtLeast(0f)
                else -> maxOf(bottomLabelTop, zeroLabelTop + labelHeight).coerceAtMost((size.height - layout.size.height).coerceAtLeast(0f))
            }
            drawText(layout, topLeft = Offset(labelLeft, labelTop))
        }

        drawLine(
            color = zeroColor,
            start = Offset(0f, zeroY),
            end = Offset(plotWidth, zeroY),
            strokeWidth = lineStrokeWidth,
        )

        val slot = plotWidth / points.size
        val barWidth = (slot * 0.65f).coerceIn(2.dp.toPx(), 10.dp.toPx())
        val minZeroBarHeight = 1.5.dp.toPx()
        val hasHighlight = highlightedIndex in points.indices
        points.forEachIndexed { index, point ->
            val startValue = point.startCumulativePnlUsd.toDouble() * fiatRate
            val endValue = point.cumulativePnlUsd.toDouble() * fiatRate
            val yStart = y(startValue)
            val yEnd = y(endValue)
            val topY = minOf(yStart, yEnd)
            val bottomY = maxOf(yStart, yEnd)
            val rawHeight = bottomY - topY
            val centerX = slot * (index + 0.5f)
            val barLeft = centerX - barWidth / 2f
            val barRight = centerX + barWidth / 2f
            val barTop: Float
            val barBottom: Float
            if (rawHeight < minZeroBarHeight) {
                barTop = (yEnd - minZeroBarHeight / 2f).coerceIn(
                    top,
                    (plotBottom - minZeroBarHeight).coerceAtLeast(top),
                )
                barBottom = barTop + minZeroBarHeight
            } else {
                barTop = topY
                barBottom = bottomY
            }
            val barHeight = barBottom - barTop
            val radius = minOf(2.dp.toPx(), barWidth / 2f, barHeight / 2f)
            val corner = CornerRadius(radius, radius)
            val rect = RoundRect(barLeft, barTop, barRight, barBottom, corner)
            val barColor = if (hasHighlight && index > highlightedIndex) {
                dimmedColor
            } else if (point.intervalPnlUsd.signum() >= 0) {
                riseColor
            } else {
                fallColor
            }
            drawPath(Path().apply { addRoundRect(rect) }, barColor)
        }

        points.getOrNull(highlightedIndex)?.let { point ->
            val x = slot * (highlightedIndex + 0.5f)
            val endY = y(point.cumulativePnlUsd.toDouble() * fiatRate)
            val accentColor = if (point.intervalPnlUsd.signum() >= 0) riseColor else fallColor
            drawScrubMarker(
                x = x,
                y = endY,
                dotColor = accentColor,
                ringColor = ringColor,
                timeLabel = timeLabel,
                textMeasurer = textMeasurer,
                labelStyle = labelStyle,
                lineColor = scrubLineColor,
                lineTop = top,
                lineBottom = size.height,
            )
        }
    }
}

@Composable
internal fun WalletBalanceTimeTicks(timestamps: List<Long>, range: BalanceHistoryRange, modifier: Modifier = Modifier) {
    val labels = remember(timestamps, range) {
        if (timestamps.isEmpty()) {
            emptyList()
        } else if (timestamps.size < TIME_TICK_COUNT) {
            timestamps.map { formatBalanceTime(it, range, tick = true) }
        } else {
            List(TIME_TICK_COUNT) { index ->
                val position = (index * (timestamps.size - 1) / (TIME_TICK_COUNT - 1).toFloat()).roundToInt()
                formatBalanceTime(timestamps[position], range, tick = true)
            }
        }
    }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        labels.forEach { label ->
            Text(
                label,
                color = MixinAppTheme.colors.textAssist,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                maxLines = 1,
            )
        }
    }
}

internal fun formatBalanceTime(timestamp: Long, range: BalanceHistoryRange, tick: Boolean = false): String {
    val skeleton = when (range) {
        BalanceHistoryRange.D1 -> if (tick) "Hm" else "MMMd Hm"
        BalanceHistoryRange.W1 -> if (tick) "Md" else "MMMd Hm"
        BalanceHistoryRange.M1 -> if (tick) "Md" else "yMMMd"
        BalanceHistoryRange.Y1, BalanceHistoryRange.ALL -> if (tick) "yM" else "yMMMd"
    }
    val locale = Locale.getDefault()
    return SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(Date(timestamp))
}

internal fun formatPnlAxisLabel(value: Double): String {
    if (!value.isFinite() || value == 0.0) return "0.00"
    val magnitude = abs(value)
    if (magnitude < 0.01) {
        return if (value > 0.0) "<0.01" else ">-0.01"
    }
    // Thresholds account for rounding so 999.996 formats as 1.00K instead of 1000.00.
    val (divisor, suffix) = when {
        magnitude >= 999_995_000.0 -> 1_000_000_000.0 to "B"
        magnitude >= 999_995.0 -> 1_000_000.0 to "M"
        magnitude >= 999.995 -> 1_000.0 to "K"
        else -> 1.0 to ""
    }
    return String.format(Locale.US, "%.2f", value / divisor) + suffix
}

internal fun formatPnlAxisLabel(value: Float): String = formatPnlAxisLabel(value.toDouble())
