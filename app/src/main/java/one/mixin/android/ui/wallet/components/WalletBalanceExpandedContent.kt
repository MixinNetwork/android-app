package one.mixin.android.ui.wallet.components

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import one.mixin.android.R
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.extension.findFragmentActivityOrNull
import one.mixin.android.extension.numberFormat2
import one.mixin.android.repository.BalanceChartMode
import one.mixin.android.repository.BalanceHistoryRange
import one.mixin.android.repository.WalletAssetCategory
import one.mixin.android.repository.WalletAssetCategorySummary
import one.mixin.android.repository.balanceChangeWithPercentage
import one.mixin.android.ui.home.web3.trade.perps.PerpsInfoBottomSheetDialogFragment
import one.mixin.android.vo.Fiats
import java.math.BigDecimal

private val ChartAreaHeight = 204.dp
private val RangeRowHeight = 32.dp
private val CompactTextStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))

/**
 * Header values of an expandable balance card. A null [valueUsd] means the card keeps showing its
 * own total balance.
 */
internal data class BalanceHeaderInfo(
    val valueUsd: BigDecimal?,
    val change: Pair<BigDecimal, BigDecimal>?,
    val label: String?,
)

internal fun BigDecimal.fiatAmount(signed: Boolean = false): String {
    val sign = when {
        signum() < 0 -> "-"
        signed && signum() > 0 -> "+"
        else -> ""
    }
    return "$sign${Fiats.getSymbol()}${abs().multiply(Fiats.getRate().toBigDecimal()).numberFormat2()}"
}

@Composable
private fun rangeLabel(range: BalanceHistoryRange): String = when (range) {
    BalanceHistoryRange.D1 -> stringResource(R.string.days_count_short, 1).uppercase()
    BalanceHistoryRange.W1 -> stringResource(R.string.weeks_count_short, 1).uppercase()
    BalanceHistoryRange.M1 -> stringResource(R.string.months_count_short, 1).uppercase()
    BalanceHistoryRange.Y1 -> stringResource(R.string.ytd)
    BalanceHistoryRange.ALL -> stringResource(R.string.All).uppercase()
}

@Composable
internal fun balanceHeaderInfo(state: WalletBalanceChartState, highlightedIndex: Int): BalanceHeaderInfo =
    balanceHeaderInfo(state, highlightedIndex, stringResource(R.string.Today))

internal fun balanceHeaderInfo(
    state: WalletBalanceChartState,
    highlightedIndex: Int,
    todayLabel: String,
): BalanceHeaderInfo {
    val data = state.data
    val valuePoints = data?.valuePoints.orEmpty()
    val pnlPoints = data?.pnlPoints.orEmpty()
    val activePoints = if (state.chartMode == BalanceChartMode.PNL) pnlPoints else valuePoints
    val isScrubbing = state.hasRenderableChart && highlightedIndex in activePoints.indices
    if (!state.expanded || !isScrubbing) {
        return BalanceHeaderInfo(
            valueUsd = null,
            change = data?.todayChange ?: state.todayChange,
            label = todayLabel,
        )
    }
    val isPnl = state.chartMode == BalanceChartMode.PNL
    // The PnL series has no bar for the first sample when there is nothing to compare it with.
    val valueIndex = if (isPnl) highlightedIndex + valuePoints.size - pnlPoints.size else highlightedIndex
    val valueUsd = valuePoints.getOrNull(valueIndex)?.valueUsd
    // Value mode shows the change over the selected range; PnL mode shows periodic PnL since the previous sample.
    val change = if (isPnl) {
        val previousValue = if (valueIndex == 0) data?.leadInValueUsd else valuePoints.getOrNull(valueIndex - 1)?.valueUsd
        balanceChangeWithPercentage(pnlPoints[highlightedIndex].valueUsd, previousValue)
    } else {
        val baseValue = data?.baselineValueUsd
        val hasLeadIn = (data?.leadInValueUsd?.signum() ?: 0) > 0
        val firstPositiveIndex = valuePoints.indexOfFirst { it.valueUsd.signum() > 0 }
        if (baseValue != null && valueUsd != null && (hasLeadIn || highlightedIndex >= firstPositiveIndex)) {
            balanceChangeWithPercentage(valueUsd - baseValue, baseValue)
        } else {
            null
        }
    }
    return BalanceHeaderInfo(valueUsd, change, null)
}

@Composable
internal fun BalanceChangeLine(
    info: BalanceHeaderInfo,
    reserveSpace: Boolean,
    onTodayClick: (() -> Unit)? = null,
) {
    val change = info.change
    val today = stringResource(R.string.Today)
    val isToday = info.label == today
    if (change != null || isToday || reserveSpace) {
        Spacer(modifier = Modifier.height(4.dp))
        if (change != null) {
            TodayChangeText(
                change = change.first,
                percentage = change.second,
                showToday = false,
                label = info.label,
                underlineLabel = isToday,
                onLabelClick = if (isToday) onTodayClick else null,
            )
        } else if (isToday) {
            BalanceChangeLabel(today, underline = true, onClick = onTodayClick)
        } else {
            TodayChangeText(
                change = BigDecimal.ZERO,
                percentage = BigDecimal.ZERO,
                showToday = false,
                modifier = Modifier.alpha(0f),
            )
        }
    }
}

internal fun showTodayPnlInfo(context: Context) {
    context.findFragmentActivityOrNull()?.supportFragmentManager?.let { manager ->
        PerpsInfoBottomSheetDialogFragment.newInstance(R.string.Today_PnL, R.string.today_pnl_desc)
            .show(manager, PerpsInfoBottomSheetDialogFragment.TAG)
    }
}

@Composable
internal fun BalanceChartModeToggle(selectedMode: BalanceChartMode, onModeSelected: (BalanceChartMode) -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MixinAppTheme.colors.backgroundWindow)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        BalanceChartMode.entries.forEach { mode ->
            val selected = mode == selectedMode
            val shape = RoundedCornerShape(6.dp)
            Box(
                modifier = Modifier
                    .clip(shape)
                    .background(if (selected) MixinAppTheme.colors.background else Color.Transparent)
                    .then(if (selected) Modifier.border(0.5.dp, MixinAppTheme.colors.borderColor, shape) else Modifier)
                    .clickable(
                        interactionSource = remember(mode) { MutableInteractionSource() },
                        indication = null,
                        onClick = { onModeSelected(mode) },
                    )
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(if (mode == BalanceChartMode.VALUE) R.string.Value else R.string.PnL),
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    style = CompactTextStyle,
                    fontWeight = FontWeight.Medium,
                    color = if (selected) MixinAppTheme.colors.textPrimary else MixinAppTheme.colors.textAssist,
                )
            }
        }
    }
}

@Composable
internal fun WalletBalanceExpandedBody(
    state: WalletBalanceChartState,
    highlightedIndex: Int,
    onHighlightChange: (Int) -> Unit,
    onRangeSelected: (BalanceHistoryRange) -> Unit,
    showCategoryBreakdown: Boolean = true,
) {
    val data = state.data
    val isPnl = state.chartMode == BalanceChartMode.PNL
    val valuePoints = data?.valuePoints.orEmpty()
    val points = if (isPnl) data?.pnlPoints.orEmpty() else valuePoints
    val hasRenderableChart = state.hasRenderableChart
    val timeLabel = if (hasRenderableChart) {
        points.getOrNull(highlightedIndex)?.let { formatBalanceTime(it.timestamp, state.selectedRange) }
    } else {
        null
    }
    Spacer(Modifier.height(12.dp))
    Box(Modifier.fillMaxWidth().height(ChartAreaHeight), contentAlignment = Alignment.Center) {
        when {
            hasRenderableChart && isPnl -> {
                val baseUsd = data?.baselineValueUsd?.toDouble()
                val series = remember(points, baseUsd) {
                    if (baseUsd == null || baseUsd <= 0.0) {
                        List(points.size) { 0f }
                    } else {
                        points.map { (it.valueUsd.toDouble() / baseUsd).toFloat() }
                    }
                }
                WalletPnlBarChart(series, highlightedIndex, timeLabel, onHighlightChange, Modifier.fillMaxSize())
            }
            hasRenderableChart -> {
                val series = remember(points) { points.map { it.valueUsd.toFloat() } }
                val fiatRate = Fiats.getRate()
                val fiatSymbol = Fiats.getSymbol()
                val (minLabel, maxLabel) = remember(points, fiatRate, fiatSymbol) {
                    val minPoint = points.minByOrNull { it.valueUsd }
                    val maxPoint = points.maxByOrNull { it.valueUsd }
                    if (minPoint != null && maxPoint != null && maxPoint.valueUsd > minPoint.valueUsd) {
                        minPoint.valueUsd.fiatAmount() to maxPoint.valueUsd.fiatAmount()
                    } else {
                        null to null
                    }
                }
                val firstPositive = series.firstOrNull { it > 0f } ?: series.first()
                val rising = if (state.selectedRange == BalanceHistoryRange.D1) {
                    (state.todayChange ?: data?.todayChange)?.first?.let { it.signum() >= 0 } ?: (series.last() >= firstPositive)
                } else {
                    series.last() >= firstPositive
                }
                WalletBalanceLineChart(
                    values = series,
                    rising = rising,
                    highlightedIndex = highlightedIndex,
                    timeLabel = timeLabel,
                    onHighlightChange = onHighlightChange,
                    modifier = Modifier.fillMaxSize(),
                    minLabel = minLabel,
                    maxLabel = maxLabel,
                )
            }
            state.isChartLoading -> CircularProgressIndicator(Modifier.size(24.dp), color = MixinAppTheme.colors.accent, strokeWidth = 2.dp)
            else -> Text(stringResource(R.string.wallet_balance_no_data), color = MixinAppTheme.colors.textAssist, fontSize = 13.sp)
        }
    }
    Spacer(Modifier.height(12.dp))
    Box(Modifier.fillMaxWidth().height(RangeRowHeight), contentAlignment = Alignment.Center) {
        if (hasRenderableChart && highlightedIndex in points.indices) {
            WalletBalanceTimeTicks(remember(points) { points.map { it.timestamp } }, state.selectedRange)
        } else {
            BalanceRangeRow(state.selectedRange, onRangeSelected)
        }
    }
    if (showCategoryBreakdown) {
        data?.categoryBreakdown?.takeIf { it.isNotEmpty() }?.let {
            Spacer(Modifier.height(16.dp))
            WalletBalanceBreakdown(it, (data.todayChange ?: state.todayChange)?.first)
        }
    }
}

@Composable
private fun BalanceRangeRow(selectedRange: BalanceHistoryRange, onRangeSelected: (BalanceHistoryRange) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BalanceHistoryRange.entries.forEach { range ->
            val selected = range == selectedRange
            Box(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (selected) MixinAppTheme.colors.backgroundWindow else Color.Transparent)
                    .clickable { onRangeSelected(range) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = rangeLabel(range),
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    style = CompactTextStyle,
                    fontWeight = FontWeight.Normal,
                    color = if (selected) MixinAppTheme.colors.textPrimary else MixinAppTheme.colors.textAssist,
                )
            }
        }
    }
}

@Composable
private fun WalletBalanceBreakdown(items: List<WalletAssetCategorySummary>, todayChangeUsd: BigDecimal?) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEach { item ->
            // The balance history only tracks fungible assets, so today's change belongs to the Assets row.
            BreakdownRow(item, todayChangeUsd.takeIf { item.category == WalletAssetCategory.ASSETS })
        }
    }
}

@Composable
private fun BreakdownRow(item: WalletAssetCategorySummary, todayChangeUsd: BigDecimal?) {
    val (iconRes, nameRes) = when (item.category) {
        WalletAssetCategory.ASSETS -> R.drawable.ic_wallet_category_assets to R.string.Assets
        WalletAssetCategory.COLLECTIBLES -> R.drawable.ic_wallet_category_collectibles to R.string.Collectibles
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MixinAppTheme.colors.textAssist,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(nameRes),
                color = MixinAppTheme.colors.textMinor,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                style = CompactTextStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "${item.percentage.numberFormat2()}%",
                color = MixinAppTheme.colors.textRemarks,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                style = CompactTextStyle,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (todayChangeUsd != null) {
                val displayFiatChange = normalizeFiatDisplayChange(todayChangeUsd)
                val isRising = displayFiatChange.signum() >= 0
                val changeColor = quoteColor(isRising)
                val sign = if (isRising) "+" else "-"
                Text(
                    text = "$sign${Fiats.getSymbol()}${displayFiatChange.abs().numberFormat2()}",
                    color = changeColor,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Normal,
                    style = CompactTextStyle,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(changeColor.copy(alpha = 0.1f))
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = item.valueUsd.fiatAmount(),
                color = MixinAppTheme.colors.textPrimary,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                style = CompactTextStyle,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun WalletBalanceCollapseArrow(onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(40.dp, 28.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_wallet_balance_collapse),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MixinAppTheme.colors.iconGray,
            )
        }
    }
}
