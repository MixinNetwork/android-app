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
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import kotlinx.coroutines.delay
import java.math.BigDecimal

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

    val baseStyle = remember(fontSize, fontWeight) {
        TextStyle(
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontFeatureSettings = "tnum",
        )
    }

    Row(
        modifier = modifier.clipToBounds(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val changedSuffixStart = transition.changedSuffixStart
        text.forEachIndexed { index, ch ->
            val slotKey = text.length - 1 - index

            key(slotKey) {
                // Read flash state only in the draw phase so the fade animation does not recompose.
                val charColor = remember(index, changedSuffixStart, color) {
                    ColorProducer {
                        val flashColor = activeFlashColor
                        val progress = flashProgress.value
                        if (flashColor != null && index >= changedSuffixStart && progress > 0f) {
                            lerp(color, flashColor, progress)
                        } else {
                            color
                        }
                    }
                }
                if (ch.isDigit()) {
                    AnimatedContent(
                        targetState = ch,
                        transitionSpec = {
                            rollingDigitTransform(transition.direction)
                        },
                        label = "rolling_digit_$slotKey",
                    ) { targetChar ->
                        BasicText(
                            text = targetChar.toString(),
                            style = baseStyle,
                            color = charColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                } else {
                    BasicText(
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
