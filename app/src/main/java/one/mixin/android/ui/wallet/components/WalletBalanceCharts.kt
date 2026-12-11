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
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.repository.BalanceHistoryRange
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

private val ScrubLabelHeight = 20.dp
private val PnlAxisWidth = 44.dp
private const val TIME_TICK_COUNT = 5

/**
 * Tracks a horizontal drag or a long press on the chart and reports the touched index. Vertical
 * movement before the drag is recognized is left to the outer scroll container.
 */
private fun Modifier.chartScrubbing(
    pointCount: Int,
    indexAt: (x: Float, width: Float, count: Int) -> Int,
    onIndexChange: (Int) -> Unit,
): Modifier = pointerInput(pointCount) {
    if (pointCount < 2) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val isDrag = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            awaitHorizontalDrag(down.id, viewConfiguration.touchSlop)
        }
        if (isDrag == false) return@awaitEachGesture
        try {
            onIndexChange(indexAt(down.position.x, size.width.toFloat(), pointCount))
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    change.consume()
                    break
                }
                onIndexChange(indexAt(change.position.x, size.width.toFloat(), pointCount))
                change.consume()
            }
        } finally {
            onIndexChange(-1)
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

private fun lineIndexAt(x: Float, width: Float, count: Int): Int =
    if (width <= 0f) 0 else (x / width * (count - 1)).roundToInt().coerceIn(0, count - 1)

@Composable
private fun scrubLabelStyle() = TextStyle(color = MixinAppTheme.colors.textAssist, fontSize = 12.sp, fontWeight = FontWeight.Normal)

private fun DrawScope.drawScrubMarker(
    x: Float,
    y: Float,
    dotColor: Color,
    ringColor: Color,
    timeLabel: String?,
    textMeasurer: TextMeasurer,
    labelStyle: TextStyle,
    lineColor: Color,
) {
    val top = ScrubLabelHeight.toPx()
    drawLine(
        color = lineColor,
        start = Offset(x, top),
        end = Offset(x, size.height),
        strokeWidth = 1.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
    )
    drawCircle(ringColor, radius = 5.dp.toPx(), center = Offset(x, y))
    drawCircle(dotColor, radius = 3.dp.toPx(), center = Offset(x, y))
    if (timeLabel != null) {
        val layout = textMeasurer.measure(timeLabel, labelStyle)
        val left = (x - layout.size.width / 2f).coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
        drawText(layout, topLeft = Offset(left, ((top - layout.size.height) / 2f).coerceAtLeast(0f)))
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
) {
    val color = quoteColor(rising)
    val ringColor = MixinAppTheme.colors.background
    val scrubLineColor = MixinAppTheme.colors.textRemarks
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = scrubLabelStyle()
    val currentOnHighlightChange by rememberUpdatedState(onHighlightChange)
    Canvas(modifier.chartScrubbing(values.size, ::lineIndexAt) { currentOnHighlightChange(it) }) {
        if (values.size < 2) return@Canvas
        val stroke = 1.5.dp.toPx()
        val top = ScrubLabelHeight.toPx() + stroke
        val chartHeight = (size.height - top - stroke).coerceAtLeast(1f)
        val min = values.min()
        val max = values.max()
        val span = max - min
        val stepX = size.width / (values.size - 1)
        fun y(value: Float) = top + if (span > 0f) (max - value) / span * chartHeight else chartHeight / 2f

        val line = Path()
        values.forEachIndexed { index, value ->
            if (index == 0) line.moveTo(0f, y(value)) else line.lineTo(index * stepX, y(value))
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(
            fill,
            Brush.verticalGradient(listOf(color.copy(alpha = 0.16f), color.copy(alpha = 0f)), startY = top, endY = size.height),
        )
        drawPath(line, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        values.getOrNull(highlightedIndex)?.let { value ->
            drawScrubMarker(highlightedIndex * stepX, y(value), color, ringColor, timeLabel, textMeasurer, labelStyle, scrubLineColor)
        }
    }
}

@Composable
internal fun WalletPnlBarChart(
    values: List<Float>,
    highlightedIndex: Int,
    timeLabel: String?,
    onHighlightChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val riseColor = quoteColor(true)
    val fallColor = quoteColor(false)
    val ringColor = MixinAppTheme.colors.background
    val gridColor = MixinAppTheme.colors.borderColor.copy(alpha = 0.35f)
    val zeroColor = MixinAppTheme.colors.textAssist.copy(alpha = 0.8f)
    val axisStyle = TextStyle(color = MixinAppTheme.colors.textAssist, fontSize = 10.sp)
    val zeroAxisStyle = TextStyle(color = MixinAppTheme.colors.textPrimary, fontSize = 10.sp)
    val scrubLineColor = MixinAppTheme.colors.textRemarks
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = scrubLabelStyle()
    val step = remember(values) { niceAxisStep(values.maxOfOrNull { abs(it) } ?: 0f) }
    val ticks = remember(step) { listOf(2 * step, step, 0f, -step, -2 * step) }
    val axisWidthPx = with(LocalDensity.current) { PnlAxisWidth.toPx() }
    val indexAt = remember(axisWidthPx) {
        { x: Float, width: Float, count: Int ->
            val plotWidth = width - axisWidthPx
            if (plotWidth <= 0f) 0 else floor(x / plotWidth * count).toInt().coerceIn(0, count - 1)
        }
    }
    val currentOnHighlightChange by rememberUpdatedState(onHighlightChange)
    Canvas(modifier.chartScrubbing(values.size, indexAt) { currentOnHighlightChange(it) }) {
        if (values.isEmpty()) return@Canvas
        val top = ScrubLabelHeight.toPx()
        val bottomInset = 6.dp.toPx()
        val plotWidth = size.width - axisWidthPx
        val halfHeight = (size.height - top - bottomInset) / 2f
        val zeroY = top + halfHeight
        fun y(value: Float) = zeroY - value / (2 * step) * halfHeight

        ticks.forEach { tick ->
            val tickY = y(tick)
            drawLine(
                color = if (tick == 0f) zeroColor else gridColor,
                start = Offset(0f, tickY),
                end = Offset(plotWidth, tickY),
                strokeWidth = if (tick == 0f) 1.dp.toPx() else 0.5.dp.toPx(),
            )
            val layout = textMeasurer.measure(compactAxisLabel(tick, step), if (tick == 0f) zeroAxisStyle else axisStyle)
            drawText(layout, topLeft = Offset(plotWidth + 6.dp.toPx(), tickY - layout.size.height / 2f))
        }

        val slot = plotWidth / values.size
        val barWidth = (slot * 0.6f).coerceIn(1.dp.toPx(), 8.dp.toPx())
        values.forEachIndexed { index, value ->
            if (value == 0f) return@forEachIndexed
            val centerX = slot * (index + 0.5f)
            val valueY = y(value.coerceIn(-2 * step, 2 * step))
            val height = abs(zeroY - valueY)
            val radius = minOf(2.5.dp.toPx(), barWidth / 2f, height)
            val corner = CornerRadius(radius, radius)
            val rect = if (value > 0f) {
                RoundRect(centerX - barWidth / 2f, valueY, centerX + barWidth / 2f, zeroY, topLeftCornerRadius = corner, topRightCornerRadius = corner)
            } else {
                RoundRect(centerX - barWidth / 2f, zeroY, centerX + barWidth / 2f, valueY, bottomLeftCornerRadius = corner, bottomRightCornerRadius = corner)
            }
            drawPath(Path().apply { addRoundRect(rect) }, if (value > 0f) riseColor else fallColor)
        }

        values.getOrNull(highlightedIndex)?.let { value ->
            val x = slot * (highlightedIndex + 0.5f)
            drawScrubMarker(x, zeroY, if (value >= 0f) riseColor else fallColor, ringColor, timeLabel, textMeasurer, labelStyle, scrubLineColor)
        }
    }
}

@Composable
internal fun WalletBalanceTimeTicks(timestamps: List<Long>, range: BalanceHistoryRange, modifier: Modifier = Modifier) {
    val labels = remember(timestamps, range) {
        if (timestamps.isEmpty()) {
            emptyList()
        } else {
            List(TIME_TICK_COUNT) { index ->
                val position = (index * (timestamps.size - 1) / (TIME_TICK_COUNT - 1).toFloat()).roundToInt()
                formatBalanceTime(timestamps[position], range, tick = true)
            }
        }
    }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        labels.forEach { label ->
            Text(label, color = MixinAppTheme.colors.textAssist, fontSize = 12.sp, maxLines = 1)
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

private fun niceAxisStep(maxAbs: Float): Float {
    val raw = maxAbs / 2f
    if (raw <= 0f || raw.isNaN()) return 0.1f
    val magnitude = 10.0.pow(floor(log10(raw.toDouble()))).toFloat()
    val nice = when (val fraction = raw / magnitude) {
        in 0f..1f -> 1f
        in 1f..2f -> 2f
        in 2f..2.5f -> 2.5f
        in 2.5f..5f -> 5f
        else -> if (fraction <= 10f) 10f else fraction
    }
    return nice * magnitude
}

private fun compactAxisLabel(value: Float, step: Float): String {
    if (value == 0f) return "0"
    val absValue = abs(value)
    val (scaled, suffix) = when {
        absValue >= 1e9f -> value / 1e9f to "B"
        absValue >= 1e6f -> value / 1e6f to "M"
        absValue >= 1e3f -> value / 1e3f to "K"
        else -> value to ""
    }
    val scale = when {
        suffix.isNotEmpty() -> 1
        step < 0.01f -> 4
        step < 1f -> 2
        else -> 0
    }
    val text = BigDecimal(scaled.toDouble()).setScale(scale, RoundingMode.HALF_UP)
    return (if (suffix.isNotEmpty()) text.stripTrailingZeros().toPlainString() else text.toPlainString()) + suffix
}
