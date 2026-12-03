package one.mixin.android.ui.wallet.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
) {
    val isRising = change.signum() >= 0
    val quoteColorPref = LocalContext.current.defaultSharedPreferences.getBoolean(Constants.Account.PREF_QUOTE_COLOR, false)
    val changeColor = if (isRising != quoteColorPref) MixinAppTheme.colors.walletGreen else MixinAppTheme.colors.walletRed
    val sign = if (isRising) "+" else "-"
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "$sign${Fiats.getSymbol()}${change.abs().multiply(Fiats.getRate().toBigDecimal()).numberFormat2()} (${percentage.abs().numberFormat2()}%)",
            color = changeColor,
            fontSize = 12.sp,
            maxLines = 1,
        )
        if (showToday) {
            Spacer(modifier = Modifier.width(4.dp))
            Text(stringResource(R.string.Today), color = MixinAppTheme.colors.textAssist, fontSize = 12.sp, maxLines = 1)
        }
    }
}
