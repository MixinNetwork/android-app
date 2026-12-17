package one.mixin.android.ui.home.web3.trade

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Row
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import kotlinx.coroutines.delay
import java.math.BigDecimal
import kotlin.math.roundToInt

private const val ROLL_ANIMATION_DURATION_MS = 220
private const val FLASH_HOLD_DURATION_MS = 140L
private const val FLASH_FADE_DURATION_MS = 460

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
    val tracker = remember { RollingTextTracker(text) }
    val transition = tracker.update(text, highlightChangedSuffix)
    var activeFlashColor by remember { mutableStateOf<Color?>(null) }
    val flashProgress = remember { Animatable(0f) }

    LaunchedEffect(text, transition.version) {
        if (transition.version == 0) return@LaunchedEffect
        val targetFlash = when {
            transition.direction > 0 -> flashUpColor
            transition.direction < 0 -> flashDownColor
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

    val baseStyle = style.merge(
        TextStyle(
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            fontFeatureSettings = "tnum",
        ),
    )
    val textMeasurer = rememberTextMeasurer()
    val sampleLayout = remember(baseStyle, textMeasurer) {
        textMeasurer.measure("0", style = baseStyle)
    }

    Row(
        modifier = modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val baseline = (placeable.height - sampleLayout.size.height) / 2 + sampleLayout.firstBaseline.roundToInt()
                layout(placeable.width, placeable.height, mapOf(FirstBaseline to baseline)) {
                    placeable.placeRelative(0, 0)
                }
            }
            .clipToBounds(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        text.forEachIndexed { index, ch ->
            val slotKey = text.length - 1 - index
            val isHighlighted = activeFlashColor != null && index >= transition.changedSuffixStart && flashProgress.value > 0f
            val charColor = if (isHighlighted) {
                lerp(color, activeFlashColor!!, flashProgress.value)
            } else {
                color
            }

            key(slotKey) {
                if (ch.isDigit()) {
                    AnimatedContent(
                        targetState = ch,
                        transitionSpec = {
                            rollingDigitTransform(transition.direction)
                        },
                        label = "rolling_digit_$slotKey",
                    ) { targetChar ->
                        Text(
                            text = targetChar.toString(),
                            style = baseStyle,
                            color = charColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                } else {
                    Text(
                        text = ch.toString(),
                        style = baseStyle,
                        color = charColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

private data class RollingTransition(
    val direction: Int,
    val changedSuffixStart: Int,
    val version: Int,
)

private class RollingTextTracker(initialText: String) {
    private var lastText: String = initialText
    private var current = RollingTransition(direction = 0, changedSuffixStart = initialText.length, version = 0)

    fun update(newText: String, highlightChangedSuffix: Boolean): RollingTransition {
        if (newText == lastText) return current
        val oldVal = parseRollingNumber(lastText)
        val newVal = parseRollingNumber(newText)
        val direction = if (oldVal != null && newVal != null) newVal.compareTo(oldVal) else 0
        val suffixStart = if (highlightChangedSuffix) findChangedSuffixStart(lastText, newText) else 0
        lastText = newText
        current = RollingTransition(
            direction = direction,
            changedSuffixStart = suffixStart,
            version = current.version + 1,
        )
        return current
    }
}

private fun rollingDigitTransform(direction: Int): ContentTransform {
    val enterOffset: (Int) -> Int = { height ->
        if (direction >= 0) height else -height
    }
    val exitOffset: (Int) -> Int = { height ->
        if (direction >= 0) -height else height
    }
    val slideSpec = tween<IntOffset>(durationMillis = ROLL_ANIMATION_DURATION_MS, easing = FastOutSlowInEasing)
    val fadeSpec = tween<Float>(durationMillis = ROLL_ANIMATION_DURATION_MS, easing = FastOutSlowInEasing)
    return ContentTransform(
        targetContentEnter = slideInVertically(animationSpec = slideSpec, initialOffsetY = enterOffset) + fadeIn(fadeSpec),
        initialContentExit = slideOutVertically(animationSpec = slideSpec, targetOffsetY = exitOffset) + fadeOut(fadeSpec),
        sizeTransform = SizeTransform(clip = false),
    )
}
