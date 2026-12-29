package one.mixin.android.ui.home.web3.trade

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import kotlinx.coroutines.delay
import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.roundToInt

private const val ROLL_ANIMATION_DURATION_MS = 200L
private const val ROLL_ANIMATION_DURATION_NANOS = ROLL_ANIMATION_DURATION_MS * 1_000_000L
private const val FLASH_HOLD_DURATION_MS = 140L
private const val FLASH_FADE_DURATION_MS = 460
private const val UNSTARTED_NANOS = -1L
private const val SIGN_SLOT_KEY = Int.MIN_VALUE
private val RollEasing = LinearOutSlowInEasing

internal fun parseRollingNumber(text: String): BigDecimal? {
    val cleaned = buildString(text.length) {
        var seenDigit = false
        var seenDot = false
        for (ch in text) {
            when {
                ch.isDigit() -> {
                    append(ch)
                    seenDigit = true
                }
                ch == '.' && !seenDot -> {
                    append(ch)
                    seenDot = true
                }
                (ch == '-' || ch == '+') && !seenDigit && isEmpty() -> {
                    append(ch)
                }
            }
        }
    }
    return cleaned.toBigDecimalOrNull()
}

internal fun findChangedSuffixStart(previous: String, current: String): Int {
    if (previous.isEmpty() || previous == current) return current.length
    if (previous.length != current.length) {
        val dotIndex = current.indexOf('.')
        return if (dotIndex >= 0) dotIndex + 1 else 0
    }
    for (i in current.indices) {
        if (previous[i] != current[i]) return i
    }
    return current.length
}

private data class PlacedDigit(
    val index: Int,
    val place: Int,
    val digit: Char,
)

private fun placedDigits(text: String, decimalSeparator: Char): List<PlacedDigit> {
    val separatorIndex = text.indexOf(decimalSeparator)
    val intEnd = if (separatorIndex >= 0) separatorIndex else text.length
    val digits = ArrayList<PlacedDigit>(text.length)
    var place = 0
    for (index in intEnd - 1 downTo 0) {
        val ch = text[index]
        if (ch.isDigit()) {
            digits.add(PlacedDigit(index, place, ch))
            place++
        }
    }
    if (separatorIndex >= 0) {
        place = -1
        for (index in (separatorIndex + 1) until text.length) {
            val ch = text[index]
            if (ch.isDigit()) {
                digits.add(PlacedDigit(index, place, ch))
                place--
            }
        }
    }
    return digits
}

private fun normalizeForParsing(text: String, decimalSeparator: Char): String {
    val normalizedMinus = text.replace('−', '-')
    if (decimalSeparator == '.') return normalizedMinus
    return normalizedMinus.replace('.', ' ').replace(decimalSeparator, '.')
}

private fun isSignChar(ch: Char): Boolean = ch == '+' || ch == '-' || ch == '−'

private class SlotRollState(
    val fromChar: Char?,
    val toChar: Char,
    val direction: Int,
    var startTimeNanos: Long,
)

private class RollingNumberState(initialText: String) {
    var currentText: String = initialText
    var direction: Int = 0
    var changedSuffixStart: Int = initialText.length
    var version: Int = 0
    var indexToSlotKey: IntArray = IntArray(initialText.length) { Int.MAX_VALUE }
    val activeSlots: MutableMap<Int, SlotRollState> = HashMap()
    var hasActiveRoll by mutableStateOf(false)
    var frameClockNanos by mutableLongStateOf(0L)
    var lastFrameNanos: Long = UNSTARTED_NANOS

    init {
        rebuildSlotKeys(initialText, DecimalFormatSymbols.getInstance().decimalSeparator)
    }

    fun update(newText: String, decimalSeparator: Char, highlightChangedSuffix: Boolean) {
        if (newText == currentText) return
        val previous = currentText
        val oldNormalized = normalizeForParsing(previous, decimalSeparator)
        val newNormalized = normalizeForParsing(newText, decimalSeparator)
        val oldVal = parseRollingNumber(oldNormalized)
        val newVal = parseRollingNumber(newNormalized)
        val nextDirection = if (oldVal != null && newVal != null) newVal.compareTo(oldVal) else 0
        val suffixStart = if (highlightChangedSuffix) findChangedSuffixStart(oldNormalized, newNormalized) else 0

        val oldPlaced = placedDigits(previous, decimalSeparator)
        val newPlaced = placedDigits(newText, decimalSeparator)
        val oldByPlace = HashMap<Int, Char>(oldPlaced.size * 2)
        for (item in oldPlaced) {
            oldByPlace[item.place] = item.digit
        }
        val newPlaces = HashSet<Int>(newPlaced.size * 2)
        val initialStartNanos = if (hasActiveRoll && lastFrameNanos != UNSTARTED_NANOS) lastFrameNanos else UNSTARTED_NANOS

        for (item in newPlaced) {
            newPlaces.add(item.place)
            val oldDigit = oldByPlace[item.place]
            if (oldDigit == null) {
                if (previous.isNotEmpty() && nextDirection != 0) {
                    activeSlots[item.place] = SlotRollState(
                        fromChar = null,
                        toChar = item.digit,
                        direction = nextDirection,
                        startTimeNanos = initialStartNanos,
                    )
                } else {
                    activeSlots.remove(item.place)
                }
            } else if (oldDigit != item.digit) {
                if (nextDirection != 0) {
                    activeSlots[item.place] = SlotRollState(
                        fromChar = oldDigit,
                        toChar = item.digit,
                        direction = nextDirection,
                        startTimeNanos = initialStartNanos,
                    )
                } else {
                    activeSlots.remove(item.place)
                }
            }
            // If oldDigit == item.digit, leave any in-flight roll at this place uninterrupted
            // so high-order digits finish smoothly during rapid wide-range scrubbing.
        }

        val oldFirst = previous.firstOrNull()
        val newFirst = newText.firstOrNull()
        if (oldFirst != null && newFirst != null && isSignChar(oldFirst) && isSignChar(newFirst) && oldFirst != newFirst && nextDirection != 0) {
            activeSlots[SIGN_SLOT_KEY] = SlotRollState(
                fromChar = oldFirst,
                toChar = newFirst,
                direction = nextDirection,
                startTimeNanos = initialStartNanos,
            )
            newPlaces.add(SIGN_SLOT_KEY)
        } else if (newFirst != null && isSignChar(newFirst)) {
            if (SIGN_SLOT_KEY in activeSlots) {
                newPlaces.add(SIGN_SLOT_KEY)
            }
        } else {
            activeSlots.remove(SIGN_SLOT_KEY)
        }

        activeSlots.keys.retainAll(newPlaces)
        currentText = newText
        direction = nextDirection
        changedSuffixStart = suffixStart
        version++
        rebuildSlotKeys(newText, decimalSeparator)
        if (activeSlots.isNotEmpty()) {
            hasActiveRoll = true
        }
    }

    private fun rebuildSlotKeys(text: String, decimalSeparator: Char) {
        val keys = IntArray(text.length) { Int.MAX_VALUE }
        if (text.isNotEmpty() && isSignChar(text[0])) {
            keys[0] = SIGN_SLOT_KEY
        }
        for (item in placedDigits(text, decimalSeparator)) {
            keys[item.index] = item.place
        }
        indexToSlotKey = keys
    }
}

@Composable
fun RollingNumberText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color,
    fontSize: TextUnit,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    style: TextStyle = TextStyle.Default,
    flashUpColor: Color? = null,
    flashDownColor: Color? = null,
    highlightChangedSuffix: Boolean = true,
) {
    val decimalSeparator = remember(Locale.getDefault()) {
        DecimalFormatSymbols.getInstance().decimalSeparator
    }
    val state = remember { RollingNumberState(text) }
    state.update(text, decimalSeparator, highlightChangedSuffix)

    var activeFlashColor by remember { mutableStateOf<Color?>(null) }
    val flashProgress = remember { Animatable(0f) }

    LaunchedEffect(state.hasActiveRoll) {
        if (!state.hasActiveRoll) return@LaunchedEffect
        while (state.hasActiveRoll) {
            withFrameNanos { frameTimeNanos ->
                state.lastFrameNanos = frameTimeNanos
                val iterator = state.activeSlots.entries.iterator()
                while (iterator.hasNext()) {
                    val slot = iterator.next().value
                    if (slot.startTimeNanos == UNSTARTED_NANOS) {
                        slot.startTimeNanos = frameTimeNanos
                    } else if (frameTimeNanos - slot.startTimeNanos >= ROLL_ANIMATION_DURATION_NANOS) {
                        iterator.remove()
                    }
                }
                state.frameClockNanos = frameTimeNanos
                if (state.activeSlots.isEmpty()) {
                    state.hasActiveRoll = false
                }
            }
        }
        state.lastFrameNanos = UNSTARTED_NANOS
    }

    LaunchedEffect(state.version) {
        if (state.version == 0) return@LaunchedEffect
        val targetFlash = when {
            state.direction > 0 -> flashUpColor
            state.direction < 0 -> flashDownColor
            else -> null
        }
        if (targetFlash != null) {
            activeFlashColor = targetFlash
            flashProgress.snapTo(1f)
            delay(FLASH_HOLD_DURATION_MS)
            flashProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = FLASH_FADE_DURATION_MS, easing = FastOutSlowInEasing),
            )
            activeFlashColor = null
        }
    }

    val baseStyle = remember(style, fontSize, lineHeight, fontWeight, fontFamily) {
        style.merge(
            TextStyle(
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = fontWeight,
                fontFamily = fontFamily,
                fontFeatureSettings = "tnum",
            ),
        )
    }
    val textMeasurer = rememberTextMeasurer()
    val glyphCache = remember(baseStyle, textMeasurer) { HashMap<Char, TextLayoutResult>(16) }
    fun measureChar(ch: Char): TextLayoutResult = glyphCache.getOrPut(ch) {
        textMeasurer.measure(ch.toString(), style = baseStyle, maxLines = 1, softWrap = false)
    }

    val sampleLayout = measureChar('0')
    val referenceBaseline = sampleLayout.firstBaseline
    val lineHeightPx = sampleLayout.size.height
    val baselinePx = referenceBaseline.roundToInt()

    var totalWidthPx = 0
    for (ch in text) {
        totalWidthPx += measureChar(ch).size.width
    }

    Box(
        modifier = modifier
            .layout { measurable, constraints ->
                val width = totalWidthPx.coerceIn(constraints.minWidth, constraints.maxWidth)
                val height = lineHeightPx.coerceIn(constraints.minHeight, constraints.maxHeight)
                val placeable = measurable.measure(Constraints.fixed(width, height))
                layout(width, height, mapOf(FirstBaseline to baselinePx)) {
                    placeable.placeRelative(0, 0)
                }
            }
            .clipToBounds()
            .semantics { contentDescription = text }
            .drawBehind {
                val nowNanos = state.frameClockNanos
                val travel = lineHeightPx.toFloat()
                val flashColor = activeFlashColor
                val flashFraction = if (flashColor != null) flashProgress.value else 0f
                val slotKeys = state.indexToSlotKey
                var x = 0f

                for (index in text.indices) {
                    val ch = text[index]
                    val currentGlyph = measureChar(ch)
                    val drawColor = if (flashColor != null && index >= state.changedSuffixStart && flashFraction > 0f) {
                        lerp(color, flashColor, flashFraction)
                    } else {
                        color
                    }
                    val slotKey = if (index < slotKeys.size) slotKeys[index] else Int.MAX_VALUE
                    val slot = if (slotKey != Int.MAX_VALUE) state.activeSlots[slotKey] else null

                    if (slot != null && slot.toChar == ch) {
                        val rawProgress = if (slot.startTimeNanos == UNSTARTED_NANOS || nowNanos <= slot.startTimeNanos) {
                            0f
                        } else {
                            ((nowNanos - slot.startTimeNanos).toFloat() / ROLL_ANIMATION_DURATION_NANOS).coerceIn(0f, 1f)
                        }
                        val t = RollEasing.transform(rawProgress)
                        if (t < 1f) {
                            val offset = if (slot.direction < 0) -travel else travel
                            val fromChar = slot.fromChar
                            if (fromChar != null) {
                                val previousGlyph = measureChar(fromChar)
                                val previousY = referenceBaseline - previousGlyph.firstBaseline
                                val previousX = x + (currentGlyph.size.width - previousGlyph.size.width) * 0.5f
                                drawText(
                                    textLayoutResult = previousGlyph,
                                    color = drawColor,
                                    topLeft = Offset(previousX, previousY - offset * t),
                                    alpha = 1f - t,
                                )
                            }
                            val currentY = referenceBaseline - currentGlyph.firstBaseline
                            drawText(
                                textLayoutResult = currentGlyph,
                                color = drawColor,
                                topLeft = Offset(x, currentY + offset * (1f - t)),
                                alpha = t,
                            )
                        } else {
                            val currentY = referenceBaseline - currentGlyph.firstBaseline
                            drawText(
                                textLayoutResult = currentGlyph,
                                color = drawColor,
                                topLeft = Offset(x, currentY),
                            )
                        }
                    } else {
                        val currentY = referenceBaseline - currentGlyph.firstBaseline
                        drawText(
                            textLayoutResult = currentGlyph,
                            color = drawColor,
                            topLeft = Offset(x, currentY),
                        )
                    }
                    x += currentGlyph.size.width
                }
            },
    )
}
