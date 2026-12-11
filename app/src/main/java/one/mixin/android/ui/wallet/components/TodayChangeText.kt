package one.mixin.android.ui.wallet.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.numberFormat2
import one.mixin.android.vo.Fiats
import java.math.BigDecimal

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
    val isRising = change.signum() >= 0
    val changeColor = quoteColor(isRising)
    val sign = if (isRising) "+" else "-"
    val labelColor = MixinAppTheme.colors.textRemarks
    val labelStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
    val underlineModifier = Modifier.drawBehind {
        drawLine(
            color = labelColor,
            start = Offset(0f, size.height - 0.5.dp.toPx()),
            end = Offset(size.width, size.height - 0.5.dp.toPx()),
            strokeWidth = 1.dp.toPx(),
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 2.dp.toPx()), 0f),
        )
    }.padding(bottom = 2.dp)
    val clickableUnderlineModifier = if (onLabelClick != null) {
        Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onLabelClick,
            )
            .then(underlineModifier)
    } else {
        underlineModifier
    }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "$sign${Fiats.getSymbol()}${change.abs().multiply(Fiats.getRate().toBigDecimal()).numberFormat2()} (${percentage.abs().numberFormat2()}%)",
            color = changeColor,
            fontSize = 12.sp,
            lineHeight = 14.sp,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(changeColor.copy(alpha = 0.1f))
                .padding(horizontal = 4.dp, vertical = 2.dp),
        )
        if (showToday) {
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                stringResource(R.string.Today),
                color = labelColor,
                fontSize = 12.sp,
                lineHeight = 12.sp,
                style = labelStyle,
                maxLines = 1,
                modifier = clickableUnderlineModifier,
            )
        }
        if (label != null) {
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                label,
                color = labelColor,
                fontSize = 12.sp,
                lineHeight = 12.sp,
                style = labelStyle,
                maxLines = 1,
                modifier = if (underlineLabel) clickableUnderlineModifier else Modifier,
            )
        }
    }
}

@Composable
fun quoteColor(isRising: Boolean): Color {
    val quoteColorPref = LocalContext.current.defaultSharedPreferences.getBoolean(Constants.Account.PREF_QUOTE_COLOR, false)
    return if (isRising != quoteColorPref) MixinAppTheme.colors.walletGreen else MixinAppTheme.colors.walletRed
}
