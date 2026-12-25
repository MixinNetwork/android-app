package one.mixin.android.ui.wallet.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.numberFormat2
import one.mixin.android.ui.home.web3.trade.RollingNumberText
import one.mixin.android.vo.Fiats
import java.math.BigDecimal
import java.math.RoundingMode

private val BalanceChangeTextStyle = TextStyle(
    lineHeight = 16.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None,
    ),
)

@Composable
private fun balanceChangeRowHeight() = with(LocalDensity.current) { BalanceChangeTextStyle.lineHeight.toDp() + 4.dp }

internal fun normalizeFiatDisplayChange(
    changeUsd: BigDecimal,
    rate: BigDecimal = Fiats.getRate().toBigDecimal(),
): BigDecimal {
    val fiatChange = changeUsd.multiply(rate)
    return if (fiatChange.abs().setScale(2, RoundingMode.DOWN).signum() == 0) {
        BigDecimal.ZERO
    } else {
        fiatChange
    }
}

@Composable
fun TodayChangeText(
    change: BigDecimal,
    percentage: BigDecimal,
    showToday: Boolean,
    modifier: Modifier = Modifier,
    label: String? = null,
    underlineLabel: Boolean = false,
    onLabelClick: (() -> Unit)? = null,
) {
    val displayFiatChange = normalizeFiatDisplayChange(change)
    val isRising = displayFiatChange.signum() >= 0
    val changeColor by animateColorAsState(
        targetValue = quoteColor(isRising),
        animationSpec = tween(durationMillis = 160, easing = LinearOutSlowInEasing),
        label = "today_change_color",
    )
    val sign = if (isRising) "+" else "-"
    val amountText = "$sign${Fiats.getSymbol()}${displayFiatChange.abs().numberFormat2()}"
    val percentageSign = if (!isRising && percentage.signum() < 0) "-" else ""
    val percentageText = "$percentageSign${percentage.abs().numberFormat2()}%"
    Row(modifier = modifier.height(balanceChangeRowHeight()), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(changeColor.copy(alpha = 0.1f))
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RollingNumberText(
                text = amountText,
                color = changeColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                style = BalanceChangeTextStyle,
                highlightChangedSuffix = false,
            )
            Text(
                text = " (",
                color = changeColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                style = BalanceChangeTextStyle,
                maxLines = 1,
                softWrap = false,
            )
            RollingNumberText(
                text = percentageText,
                color = changeColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                style = BalanceChangeTextStyle,
                highlightChangedSuffix = false,
            )
            Text(
                text = ")",
                color = changeColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                style = BalanceChangeTextStyle,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (showToday) {
            Spacer(modifier = Modifier.width(4.dp))
            BalanceChangeLabel(stringResource(R.string.Today), underline = true, onClick = onLabelClick)
        }
        if (label != null) {
            Spacer(modifier = Modifier.width(4.dp))
            BalanceChangeLabel(label, underline = underlineLabel, onClick = onLabelClick)
        }
    }
}

@Composable
internal fun BalanceChangeLabel(text: String, underline: Boolean, onClick: (() -> Unit)?) {
    val labelColor = MixinAppTheme.colors.textAssist
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    val clickableModifier = if (underline && onClick != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick,
        )
    } else {
        Modifier
    }
    val paddedModifier = clickableModifier.height(balanceChangeRowHeight()).padding(vertical = 2.dp)
    val labelModifier = if (underline) {
        paddedModifier.drawBehind {
            val layout = textLayoutResult?.takeIf { it.lineCount > 0 }
            val left = layout?.getLineLeft(0) ?: 0f
            val right = layout?.getLineRight(0) ?: size.width
            val y = (layout?.getLineBottom(0) ?: size.height) - 0.5.dp.toPx()
            val strokeWidth = 1.dp.toPx()
            val dashWidth = 2.dp.toPx()
            val targetGap = 2.dp.toPx()
            val spanWidth = right - left
            if (spanWidth <= dashWidth) {
                drawLine(labelColor, Offset(left, y), Offset(right, y), strokeWidth, cap = StrokeCap.Butt)
                return@drawBehind
            }
            val count = ((spanWidth + targetGap) / (dashWidth + targetGap)).toInt().coerceAtLeast(2)
            val gap = (spanWidth - count * dashWidth) / (count - 1)
            for (i in 0 until count) {
                val startX = left + i * (dashWidth + gap)
                val endX = if (i == count - 1) right else startX + dashWidth
                drawLine(labelColor, Offset(startX, y), Offset(endX, y), strokeWidth, cap = StrokeCap.Butt)
            }
        }
    } else {
        paddedModifier
    }
    Text(
        text = text,
        color = labelColor,
        fontSize = 12.sp,
        style = BalanceChangeTextStyle,
        maxLines = 1,
        modifier = labelModifier,
        onTextLayout = { textLayoutResult = it },
    )
}

@Composable
fun quoteColor(isRising: Boolean): Color {
    val quoteColorPref = LocalContext.current.defaultSharedPreferences.getBoolean(Constants.Account.PREF_QUOTE_COLOR, false)
    return if (isRising != quoteColorPref) MixinAppTheme.colors.walletGreen else MixinAppTheme.colors.walletRed
}
