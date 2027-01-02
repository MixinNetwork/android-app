package one.mixin.android.ui.home.web3.trade.perps

import android.content.res.Configuration
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dagger.hilt.android.AndroidEntryPoint
import one.mixin.android.R
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.ui.common.MixinComposeBottomSheetDialogFragment
import one.mixin.android.widget.components.MixinButton

@AndroidEntryPoint
class HealthScoreInfoBottomSheetDialogFragment : MixinComposeBottomSheetDialogFragment() {
    override val centerOnExpandedScreen = true

    companion object {
        const val TAG = "HealthScoreInfoBottomSheetDialogFragment"

        fun newInstance() = HealthScoreInfoBottomSheetDialogFragment()
    }

    override fun getTheme() = R.style.AppTheme_Dialog

    @Composable
    override fun ComposeContent() {
        MixinAppTheme {
            HealthScoreInfoContent(onDismiss = { dismiss() })
        }
    }

    override fun getBottomSheetHeight(view: View): Int = view.measuredHeight

    override fun showError(error: String) = Unit
}

@Composable
internal fun HealthScoreInfoContent(
    onDismiss: () -> Unit,
) {
    val colors = MixinAppTheme.colors

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(start = 32.dp, top = 36.dp, end = 32.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_perps_health_heart_outline),
            contentDescription = null,
            tint = colors.walletGreen,
            modifier = Modifier.size(70.dp),
        )
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.perps_health_score),
            fontSize = 18.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.W600,
            color = colors.textPrimary,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.perps_health_score_description),
            fontSize = 14.sp,
            lineHeight = 21.sp,
            color = colors.textMinor,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(24.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            PositionHealthTier.entries.forEach { tier ->
                HealthScoreTierRow(tier = tier)
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.perps_health_score_disclaimer),
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = colors.textAssist,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(40.dp))
        MixinButton(
            onClick = onDismiss,
            shape = RoundedCornerShape(40.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp),
        ) {
            Text(
                text = stringResource(R.string.Got_it),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.W500,
            )
        }
    }
}

@Composable
private fun HealthScoreTierRow(
    tier: PositionHealthTier,
) {
    val colors = MixinAppTheme.colors

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .background(color = tier.colorSemantic.iconColor(colors), shape = CircleShape),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(tier.labelRes),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.W500,
                color = colors.textMinor,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(tier.descriptionRes),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = colors.textAssist,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = tier.scoreRangeLabel,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.W500,
            color = tier.colorSemantic.textColor(colors),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Preview(name = "Health Score Light", widthDp = 393, locale = "en")
@Preview(name = "Health Score Dark", widthDp = 393, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "健康度评分", widthDp = 393, locale = "zh")
@Composable
private fun HealthScoreInfoContentPreview() {
    MixinAppTheme {
        HealthScoreInfoContent(onDismiss = {})
    }
}
