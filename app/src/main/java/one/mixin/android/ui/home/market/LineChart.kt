package one.mixin.android.ui.home.market

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import one.mixin.android.Constants
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.heavyClickVibrate
import one.mixin.android.extension.marketPriceFormat
import one.mixin.android.vo.Fiats
import org.threeten.bp.Instant
import org.threeten.bp.ZoneId
import org.threeten.bp.format.DateTimeFormatter
import java.math.BigDecimal
import java.util.Locale

internal fun lineChartGradientColors(color: Color, startAlpha: Float = 0.7f): List<Color> =
    listOf(color.copy(alpha = startAlpha), color.copy(alpha = 0f))

@Composable
fun normalizeValues(values: List<Float>, minRange: Float = 0.2f, normalizedMaxRange: Float? = null): Triple<List<Float>, Int, Int> {
    if (values.isEmpty()) return Triple(emptyList(), -1, -1)
    val maxRange = normalizedMaxRange ?: maxRange()

    return remember(values, minRange, maxRange) {
        val minValue = values.minOrNull() ?: 0f
        val maxValue = values.maxOrNull() ?: 0f

        if (minValue == maxValue) {
            return@remember Triple(values.map { 0.5f }, 0, values.size - 1)
        }

        val minIndex = values.indexOf(minValue)
        val maxIndex = values.indexOf(maxValue)

        val normalizedValues = values.map { value ->
            val normalizedValue = (value - minValue) / (maxValue - minValue) * (maxRange - minRange) + minRange
            1f - normalizedValue
        }

        Triple(normalizedValues, minIndex, maxIndex)
    }
}

@Composable
private fun maxRange(): Float {
    val heightInDp = 204.dp
    val fontSizeInSp = 34.sp
    val fontSizeInDp = fontSizeInSp.let { with(LocalDensity.current) { it.toDp() } }
    return 1f - (fontSizeInDp.value / heightInDp.value)
}

@Composable
fun LineChart(
    dataPointsData: List<Float>,
    timePointsData: List<Long>? = null,
    type: String? = null,
    onHighlightChange: ((Int) -> Unit)? = null,
    showMinMaxMarkers: Boolean = onHighlightChange != null,
    smooth: Boolean = true,
    valueFormatter: ((Float) -> String)? = null,
    isRisingOverride: Boolean? = null,
    gradientStartAlpha: Float = 0.7f,
    strokeWidth: Dp = 1.5.dp,
    strokeCap: StrokeCap = StrokeCap.Butt,
    strokeJoin: StrokeJoin = StrokeJoin.Miter,
    leftFadeWidth: Dp = 0.dp,
) {
    val (dataPoints, minIndex, maxIndex) = normalizeValues(dataPointsData, normalizedMaxRange = if (showMinMaxMarkers) null else 1f)
    MixinAppTheme {
        val textPrimary = MixinAppTheme.colors.textPrimary
        val background = MixinAppTheme.colors.background
        var highlightPointIndex by remember { mutableIntStateOf(-1) }
        val context = LocalContext.current
        val quoteColorPref = context.defaultSharedPreferences
            .getBoolean(Constants.Account.PREF_QUOTE_COLOR, false)
        val isRising = isRisingOverride ?: (dataPointsData.isEmpty() || dataPointsData.last() >= dataPointsData.first())
        val color = if (isRising != quoteColorPref) MixinAppTheme.colors.marketGreen else MixinAppTheme.colors.marketRed
        val textColor = if (isRising != quoteColorPref) MixinAppTheme.colors.marketGreen else MixinAppTheme.colors.marketRed
        val circleColor = MixinAppTheme.colors.background
        val timeFormatter = remember(type) { timestampFormatter(type) }

        Box(modifier = Modifier.fillMaxSize()) {
            val pointCount by rememberUpdatedState(dataPoints.size)
            val onHighlight by rememberUpdatedState(onHighlightChange)
            Spacer(modifier = Modifier
                .fillMaxSize()
                .then(if (onHighlightChange != null) {
                    Modifier
                        .pointerInput(Unit) {
                            val clearHighlight: () -> Unit = {
                                highlightPointIndex = -1
                                onHighlight?.invoke(-1)
                            }
                            detectDragGestures(onDragEnd = clearHighlight, onDragCancel = clearHighlight) { change, _ ->
                                if (pointCount < 2 || size.width == 0) return@detectDragGestures
                                val spacing = size.width.toFloat() / (pointCount - 1)
                                val draggedIndex = (change.position.x.div(spacing)).toInt()
                                highlightPointIndex = if (draggedIndex in 0 until pointCount) draggedIndex else -1
                                onHighlight?.invoke(highlightPointIndex)
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(onPress = {
                                if (pointCount < 2 || size.width == 0) return@detectTapGestures
                                context.heavyClickVibrate()
                                val spacing = size.width.toFloat() / (pointCount - 1)
                                val startIndex = (it.x / spacing).toInt()
                                highlightPointIndex = if (startIndex in 0 until pointCount) startIndex else -1
                                onHighlight?.invoke(highlightPointIndex)

                                tryAwaitRelease()
                                highlightPointIndex = -1
                                onHighlight?.invoke(highlightPointIndex)
                            })
                        }
                } else {
                    Modifier
                })
                .drawWithCache {
                    val pathBefore = Path()
                    val pathAfter = Path()
                    val gradientPath = Path()
                    val gradientBrush = Brush.verticalGradient(colors = lineChartGradientColors(color, gradientStartAlpha), endY = size.height)
                    val strokePx = strokeWidth.toPx()
                    val lineStroke = Stroke(width = strokePx, cap = strokeCap, join = strokeJoin)
                    val leftFadePx = leftFadeWidth.toPx()
                    val leftFadeBrush = if (leftFadePx > 0f) {
                        Brush.horizontalGradient(
                            colors = listOf(background, background.copy(alpha = 0f)),
                            startX = 0f,
                            endX = leftFadePx,
                        )
                    } else {
                        null
                    }
                    val dashPathEffect = PathEffect.dashPathEffect(floatArrayOf(15f, 15f), 0f)
                    onDrawBehind {
                        if (dataPoints.size < 2) return@onDrawBehind
                        val index = highlightPointIndex.takeIf { it in dataPoints.indices } ?: -1
                        pathBefore.rewind()
                        pathAfter.rewind()
                        gradientPath.rewind()
                        val spacing = size.width / (dataPoints.size - 1)
                        val startY = size.height * dataPoints[0]
                        pathBefore.moveTo(0f, startY)
                        gradientPath.moveTo(0f, startY)

                        for (i in 0 until dataPoints.lastIndex) {
                            val x1 = i * spacing
                            val y1 = size.height * dataPoints[i]
                            val x2 = (i + 1) * spacing
                            val y2 = size.height * dataPoints[i + 1]
                            val controlX = (x1 + x2) / 2
                            if (index == -1 || i <= index) {
                                if (smooth) {
                                    pathBefore.cubicTo(controlX, y1, controlX, y2, x2, y2)
                                    gradientPath.cubicTo(controlX, y1, controlX, y2, x2, y2)
                                } else {
                                    pathBefore.lineTo(x2, y2)
                                    gradientPath.lineTo(x2, y2)
                                }
                                if (i == index) pathAfter.moveTo(x2, y2)
                            } else if (smooth) {
                                pathAfter.cubicTo(controlX, y1, controlX, y2, x2, y2)
                            } else {
                                pathAfter.lineTo(x2, y2)
                            }
                        }

                        val endIndex = if (index == -1) dataPoints.lastIndex else index
                        gradientPath.lineTo(endIndex * spacing, size.height)
                        gradientPath.lineTo(0f, size.height)
                        gradientPath.close()

                        drawPath(path = gradientPath, brush = gradientBrush)
                        drawPath(path = pathBefore, color = color, style = lineStroke)
                        if (leftFadeBrush != null) {
                            drawRect(
                                brush = leftFadeBrush,
                                topLeft = Offset(-strokePx, -strokePx),
                                size = Size(leftFadePx + strokePx, size.height + strokePx * 2f),
                            )
                        }

                        if (index != -1) {
                            drawPath(
                                path = pathAfter, color = Color(0xFFD9D9D9), style = lineStroke
                            )
                            drawLine(
                                color = textPrimary, start = Offset(index * spacing, 0f), end = Offset(index * spacing, size.height), strokeWidth = lineStroke.width, pathEffect = dashPathEffect
                            )

                            drawLine(
                                color = textPrimary, start = Offset(0f, startY), end = Offset(size.width, startY), strokeWidth = lineStroke.width, pathEffect = dashPathEffect
                            )

                            val circleCenter = Offset(
                                index * spacing, size.height * dataPoints[index]
                            )

                            drawCircle(
                                color = circleColor, radius = 10f, center = circleCenter
                            )

                            drawCircle(
                                color = color, radius = 8f, center = circleCenter
                            )
                        }
                        if (showMinMaxMarkers && minIndex != -1 && maxIndex != -1) {
                            val minCircleCenter = Offset(
                                minIndex * spacing, size.height * dataPoints[minIndex]
                            )

                            val maxCircleCenter = Offset(
                                maxIndex * spacing, size.height * dataPoints[maxIndex]
                            )

                            if (index != minIndex) {
                                drawCircle(
                                    color = circleColor, radius = 10f, center = minCircleCenter
                                )
                                drawCircle(
                                    color = color, radius = 8f, center = minCircleCenter
                                )
                            }
                            if (index != maxIndex) {
                                drawCircle(
                                    color = circleColor, radius = 10f, center = maxCircleCenter
                                )
                                drawCircle(
                                    color = color, radius = 8f, center = maxCircleCenter
                                )
                            }
                        }
                    }
                })

            if (showMinMaxMarkers && minIndex != -1 && maxIndex != -1 && dataPoints.size >= 2) {
                val rate = Fiats.getRate()
                val symbol = Fiats.getSymbol()
                val minText = remember(dataPointsData, minIndex, rate, symbol, valueFormatter) {
                    valueFormatter?.invoke(dataPointsData[minIndex])
                        ?: (symbol + BigDecimal(dataPointsData[minIndex].toDouble()).multiply(BigDecimal(rate)).marketPriceFormat())
                }
                val maxText = remember(dataPointsData, maxIndex, rate, symbol, valueFormatter) {
                    valueFormatter?.invoke(dataPointsData[maxIndex])
                        ?: (symbol + BigDecimal(dataPointsData[maxIndex].toDouble()).multiply(BigDecimal(rate)).marketPriceFormat())
                }
                Layout(
                    content = {
                        Text(
                            modifier = Modifier.padding(top = 2.dp),
                            text = minText,
                            style = TextStyle(
                                fontSize = 12.sp,
                                lineHeight = 12.sp,
                            ),
                            color = textColor,
                        )
                        Text(
                            modifier = Modifier.padding(bottom = 2.dp),
                            text = maxText,
                            style = TextStyle(
                                fontSize = 12.sp,
                                lineHeight = 12.sp,
                            ),
                            color = textColor,
                        )
                    },
                ) { measurables, constraints ->
                    val minTextPlaceable = measurables[0].measure(constraints)
                    val maxTextPlaceable = measurables[1].measure(constraints)
                    val chartWidth = constraints.maxWidth.toFloat()
                    val chartHeight = constraints.maxHeight.toFloat()
                    val spacing = chartWidth / (dataPoints.size - 1)
                    val minXPosition = minIndex * spacing
                    val minYPosition = chartHeight * dataPoints[minIndex]
                    val maxXPosition = maxIndex * spacing
                    val maxYPosition = chartHeight * dataPoints[maxIndex]
                    val minTextWidth = minTextPlaceable.width.toFloat()
                    val minTextHeight = minTextPlaceable.height.toFloat()

                    val maxTextWidth = maxTextPlaceable.width.toFloat()
                    val maxTextHeight = maxTextPlaceable.height.toFloat()

                    // Adjust positions
                    val minXPositionAdjusted = if (chartWidth > minTextWidth) {
                        val minBound = 0f
                        val maxBound = (chartWidth - minTextWidth).coerceAtLeast(minBound)
                        (minXPosition - minTextWidth / 2).coerceIn(minBound, maxBound)
                    } else {
                        0f
                    }
                    val minYPositionAdjusted = (minYPosition).let {
                        if (it + minTextHeight > chartHeight) {
                            minYPosition - minTextHeight
                        } else {
                            it
                        }
                    }

                    val maxXPositionAdjusted = if (chartWidth > maxTextWidth) {
                        val minBound = 0f
                        val maxBound = (chartWidth - maxTextWidth).coerceAtLeast(minBound)
                        (maxXPosition - maxTextWidth / 2).coerceIn(minBound, maxBound)
                    } else {
                        0f
                    }
                    val maxYPositionAdjusted = (maxYPosition - maxTextHeight).let {
                        if (it < 0) {
                            maxYPosition + maxTextHeight
                        } else {
                            it
                        }
                    }

                    layout(constraints.maxWidth, constraints.maxHeight) {
                        minTextPlaceable.place(
                            x = minXPositionAdjusted.toInt(), y = minYPositionAdjusted.toInt()
                        )
                        maxTextPlaceable.place(
                            x = maxXPositionAdjusted.toInt(), y = maxYPositionAdjusted.toInt()
                        )
                    }
                }
            }

            val index = highlightPointIndex
            if (dataPoints.size >= 2 && index in dataPoints.indices && timePointsData != null && index in timePointsData.indices) {
                val text = formatTimestamp(timePointsData[index], timeFormatter)
                Layout(
                    content = {
                        Box(
                            modifier = Modifier.background(color = background)
                        ) {
                            Text(
                                text = text, style = TextStyle(
                                    fontSize = 14.sp,
                                    lineHeight = 14.sp,
                                ), color = textPrimary, modifier = Modifier.padding(horizontal = 2.dp)
                            )
                        }
                    },
                ) { measurables, constraints ->
                    val textPlaceable = measurables[0].measure(constraints)
                    val chartWidth = constraints.maxWidth.toFloat()
                    val spacing = chartWidth / (dataPoints.size - 1)
                    val xPosition = index * spacing
                    val horizontalPadding = 2.dp.toPx()

                    val textWidth = textPlaceable.width.toFloat()

                    // Adjust x position to ensure the Text is within bounds
                    val xPositionAdjusted = if (chartWidth > textWidth + horizontalPadding * 2) {
                        val minBound = horizontalPadding
                        val maxBound = (chartWidth - textWidth - horizontalPadding).coerceAtLeast(minBound)
                        (xPosition - textWidth / 2).coerceIn(minBound, maxBound)
                    } else {
                        horizontalPadding
                    }

                    layout(constraints.maxWidth, constraints.maxHeight) {
                        textPlaceable.place(
                            x = xPositionAdjusted.toInt(), y = 0
                        )
                    }
                }
            }
        }
    }
}

private fun timestampFormatter(type: String?): DateTimeFormatter {
    val pattern = when (type) {
        "1H", "1D" -> "HH:mm"
        "1W", "1M" -> "M/d, HH:mm"
        "1Y", "ALL", "All" -> "M/d, yyyy"
        else -> "M/d, HH:mm"
    }
    return DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
}

private fun formatTimestamp(unix: Long, formatter: DateTimeFormatter): String =
    formatter.format(Instant.ofEpochMilli(unix).atZone(ZoneId.systemDefault()))
