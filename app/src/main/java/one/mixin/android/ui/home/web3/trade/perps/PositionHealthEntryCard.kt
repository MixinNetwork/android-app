package one.mixin.android.ui.home.web3.trade.perps

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import one.mixin.android.R
import one.mixin.android.compose.theme.AppColors
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.ui.wallet.alert.components.cardBackground

enum class PositionHealthColorSemantic {
    GREEN,
    ORANGE,
    RED,
}

enum class PositionHealthTier(
    val scoreRangeLabel: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val descriptionRes: Int,
    val colorSemantic: PositionHealthColorSemantic,
) {
    HEALTHY(
        scoreRangeLabel = "60 - 100",
        labelRes = R.string.perps_health_healthy,
        descriptionRes = R.string.perps_health_tier_healthy_description,
        colorSemantic = PositionHealthColorSemantic.GREEN,
    ),
    MODERATE(
        scoreRangeLabel = "30 - 59",
        labelRes = R.string.perps_health_moderate,
        descriptionRes = R.string.perps_health_tier_moderate_description,
        colorSemantic = PositionHealthColorSemantic.ORANGE,
    ),
    CRITICAL(
        scoreRangeLabel = "0 - 29",
        labelRes = R.string.perps_health_critical,
        descriptionRes = R.string.perps_health_tier_critical_description,
        colorSemantic = PositionHealthColorSemantic.RED,
    ),
    ;

    companion object {
        const val MIN_SCORE = POSITION_HEALTH_MIN_SCORE
        const val MAX_SCORE = POSITION_HEALTH_MAX_SCORE
        const val MODERATE_MIN_SCORE = POSITION_HEALTH_MODERATE_THRESHOLD
        const val HEALTHY_MIN_SCORE = POSITION_HEALTH_HEALTHY_THRESHOLD

        fun fromScore(score: Int): PositionHealthTier {
            val clampedScore = score.coerceIn(MIN_SCORE, MAX_SCORE)
            return resolvePositionHealthLevel(clampedScore).toHealthTier()
        }
    }
}

internal fun PositionHealthLevel.toHealthTier(): PositionHealthTier =
    when (this) {
        PositionHealthLevel.HEALTHY -> PositionHealthTier.HEALTHY
        PositionHealthLevel.MODERATE -> PositionHealthTier.MODERATE
        PositionHealthLevel.CRITICAL -> PositionHealthTier.CRITICAL
    }

data class PositionHealthUiState(
    val score: Int,
    val tier: PositionHealthTier,
    val colorSemantic: PositionHealthColorSemantic,
    @param:StringRes val tierLabelRes: Int,
) {
    fun formatBadgeText(tierLabel: String): String = "$tierLabel · $score"
}

fun resolvePositionHealthUiState(
    score: Int,
    tier: PositionHealthTier = PositionHealthTier.fromScore(score),
): PositionHealthUiState {
    val clampedScore = score.coerceIn(PositionHealthTier.MIN_SCORE, PositionHealthTier.MAX_SCORE)
    return PositionHealthUiState(
        score = clampedScore,
        tier = tier,
        colorSemantic = tier.colorSemantic,
        tierLabelRes = tier.labelRes,
    )
}

internal fun PositionHealthColorSemantic.iconColor(colors: AppColors): Color =
    when (this) {
        PositionHealthColorSemantic.GREEN -> colors.walletGreen
        PositionHealthColorSemantic.ORANGE -> colors.warning
        PositionHealthColorSemantic.RED -> colors.walletRed
    }

internal fun PositionHealthColorSemantic.textColor(colors: AppColors): Color =
    when (this) {
        PositionHealthColorSemantic.GREEN -> colors.walletGreen
        PositionHealthColorSemantic.ORANGE -> colors.warning
        PositionHealthColorSemantic.RED -> colors.badgeRed
    }

internal fun PositionHealthColorSemantic.badgeBackgroundColor(colors: AppColors): Color =
    when (this) {
        PositionHealthColorSemantic.GREEN -> colors.walletGreen.copy(alpha = 0.1f)
        PositionHealthColorSemantic.ORANGE -> colors.warning.copy(alpha = 0.1f)
        PositionHealthColorSemantic.RED -> colors.walletRed.copy(alpha = 0.1f)
    }

@Composable
fun PositionHealthEntryCard(
    score: Int,
    tier: PositionHealthTier = PositionHealthTier.fromScore(score),
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MixinAppTheme.colors
    val uiState = resolvePositionHealthUiState(score = score, tier = tier)
    val tierLabel = stringResource(uiState.tierLabelRes)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(8.dp))
            .cardBackground(colors.background, colors.borderColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(24.dp)) {
            Icon(
                painter = painterResource(R.drawable.ic_perps_health_heart),
                contentDescription = null,
                tint = uiState.colorSemantic.iconColor(colors),
                modifier = Modifier.matchParentSize(),
            )
            Icon(
                painter = painterResource(R.drawable.ic_perps_health_heart_pulse),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.matchParentSize(),
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.perps_health_title),
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.W400,
            color = colors.textMinor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(uiState.colorSemantic.badgeBackgroundColor(colors))
                .padding(horizontal = 8.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = uiState.formatBadgeText(tierLabel),
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.W400,
                color = uiState.colorSemantic.textColor(colors),
                maxLines = 1,
                softWrap = false,
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Icon(
            painter = painterResource(R.drawable.ic_arrow_gray_right),
            contentDescription = null,
            tint = Color.Unspecified,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Preview(name = "Position Health Light", widthDp = 370, locale = "en")
@Preview(name = "Position Health Dark", widthDp = 370, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "仓位健康度", widthDp = 370, locale = "zh")
@Composable
private fun PositionHealthEntryCardPreview() {
    MixinAppTheme {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MixinAppTheme.colors.backgroundWindow)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PositionHealthEntryCard(score = 78, tier = PositionHealthTier.HEALTHY, onClick = {})
            PositionHealthEntryCard(score = 40, tier = PositionHealthTier.MODERATE, onClick = {})
            PositionHealthEntryCard(score = 18, tier = PositionHealthTier.CRITICAL, onClick = {})
        }
    }
}
