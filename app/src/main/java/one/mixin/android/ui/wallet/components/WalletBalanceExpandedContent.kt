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
private fun periodLabel(range: BalanceHistoryRange): String = stringResource(
    when (range) {
        BalanceHistoryRange.D1 -> R.string.Today
        BalanceHistoryRange.W1 -> R.string.This_Week
        BalanceHistoryRange.M1 -> R.string.This_Month
        BalanceHistoryRange.Y1 -> R.string.This_Year
        BalanceHistoryRange.ALL -> R.string.All
    },
)

@Composable
private fun rangeLabel(range: BalanceHistoryRange): String = when (range) {
    BalanceHistoryRange.D1 -> stringResource(R.string.wallet_balance_range_1d)
    BalanceHistoryRange.W1 -> stringResource(R.string.wallet_balance_range_1w)
    BalanceHistoryRange.M1 -> stringResource(R.string.wallet_balance_range_1m)
    BalanceHistoryRange.Y1 -> stringResource(R.string.wallet_balance_range_1y)
    BalanceHistoryRange.ALL -> stringResource(R.string.All).uppercase()
}

@Composable
internal fun balanceHeaderInfo(state: WalletBalanceChartState, highlightedIndex: Int): BalanceHeaderInfo {
    if (!state.expanded) return BalanceHeaderInfo(null, state.todayChange, stringResource(R.string.Today))
    val data = state.data
    val valuePoints = data?.valuePoints.orEmpty()
    val start = valuePoints.firstOrNull()?.valueUsd
    val point = valuePoints.getOrNull(highlightedIndex)
    if (point == null) {
        val change = if (state.selectedRange == BalanceHistoryRange.D1) {
            data?.todayChange ?: state.todayChange
        } else if (state.chartMode == BalanceChartMode.PNL) {
            val pnl = data?.pnlPoints?.lastOrNull()?.valueUsd
            if (pnl != null) balanceChangeWithPercentage(pnl, start) ?: (pnl to BigDecimal.ZERO) else null
        } else {
            val end = valuePoints.lastOrNull()?.valueUsd
            if (start != null && end != null) balanceChangeWithPercentage(end - start, start) else null
        }
        return BalanceHeaderInfo(null, change, periodLabel(state.selectedRange))
    }
    val timeLabel = formatBalanceTime(point.timestamp, state.selectedRange)
    return if (state.chartMode == BalanceChartMode.PNL) {
        val pnl = data?.pnlPoints?.getOrNull(highlightedIndex)?.valueUsd ?: BigDecimal.ZERO
        BalanceHeaderInfo(null, balanceChangeWithPercentage(pnl, start) ?: (pnl to BigDecimal.ZERO), timeLabel)
    } else {
        val diff = point.valueUsd - (start ?: point.valueUsd)
        BalanceHeaderInfo(point.valueUsd, balanceChangeWithPercentage(diff, start) ?: (diff to BigDecimal.ZERO), timeLabel)
    }
}

@Composable
internal fun BalanceChangeLine(
    info: BalanceHeaderInfo,
    reserveSpace: Boolean,
    onTodayClick: (() -> Unit)? = null,
) {
    val change = info.change
    val isToday = info.label == stringResource(R.string.Today)
    if (change != null || reserveSpace) {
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
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(if (mode == BalanceChartMode.VALUE) R.string.Value else R.string.PnL),
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    style = CompactTextStyle,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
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
) {
    val data = state.data
    val isPnl = state.chartMode == BalanceChartMode.PNL
    val valuePoints = data?.valuePoints.orEmpty()
    val points = if (isPnl) data?.pnlPoints.orEmpty() else valuePoints
    val timeLabel = points.getOrNull(highlightedIndex)?.let { formatBalanceTime(it.timestamp, state.selectedRange) }
    Spacer(Modifier.height(12.dp))
    Box(Modifier.fillMaxWidth().height(ChartAreaHeight), contentAlignment = Alignment.Center) {
        when {
            points.size >= 2 && isPnl -> {
                val rate = Fiats.getRate().toFloat()
                val series = remember(points, rate) { points.map { it.valueUsd.toFloat() * rate } }
                WalletPnlBarChart(series, highlightedIndex, timeLabel, onHighlightChange, Modifier.fillMaxSize())
            }
            points.size >= 2 -> {
                val series = remember(points) { points.map { it.valueUsd.toFloat() } }
                val rising = if (state.selectedRange == BalanceHistoryRange.D1) {
                    (state.todayChange ?: data?.todayChange)?.first?.let { it.signum() >= 0 } ?: (series.last() >= series.first())
                } else {
                    series.last() >= series.first()
                }
                WalletBalanceLineChart(series, rising, highlightedIndex, timeLabel, onHighlightChange, Modifier.fillMaxSize())
            }
            state.isChartLoading -> CircularProgressIndicator(Modifier.size(24.dp), color = MixinAppTheme.colors.accent, strokeWidth = 2.dp)
            else -> Text(stringResource(R.string.wallet_balance_no_data), color = MixinAppTheme.colors.textAssist, fontSize = 13.sp)
        }
    }
    Spacer(Modifier.height(12.dp))
    Box(Modifier.fillMaxWidth().height(RangeRowHeight), contentAlignment = Alignment.Center) {
        if (highlightedIndex in points.indices) {
            WalletBalanceTimeTicks(remember(points) { points.map { it.timestamp } }, state.selectedRange)
        } else {
            BalanceRangeRow(state.selectedRange, onRangeSelected)
        }
    }
    data?.categoryBreakdown?.takeIf { it.isNotEmpty() }?.let {
        Spacer(Modifier.height(16.dp))
        WalletBalanceBreakdown(it)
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
                    lineHeight = 16.sp,
                    style = CompactTextStyle,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    color = if (selected) MixinAppTheme.colors.textPrimary else MixinAppTheme.colors.textAssist,
                )
            }
        }
    }
}

@Composable
private fun WalletBalanceBreakdown(items: List<WalletAssetCategorySummary>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        items.forEach { item -> BreakdownRow(item) }
    }
}

@Composable
private fun BreakdownRow(item: WalletAssetCategorySummary) {
    val (iconRes, nameRes) = when (item.category) {
        WalletAssetCategory.ASSETS -> R.drawable.ic_wallet_category_assets to R.string.Assets
        WalletAssetCategory.COLLECTIBLES -> R.drawable.ic_wallet_category_collectibles to R.string.Collectibles
    }
    val changeColor = quoteColor(item.todayChangeUsd.signum() >= 0)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MixinAppTheme.colors.textPrimary,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(nameRes),
                color = MixinAppTheme.colors.textPrimary,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                style = CompactTextStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "${item.percentage.numberFormat2()}%",
                color = MixinAppTheme.colors.textAssist,
                fontSize = 12.sp,
                lineHeight = 14.sp,
                style = CompactTextStyle,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = item.todayChangeUsd.fiatAmount(signed = true).let { if (item.todayChangeUsd.signum() == 0) "+$it" else it },
                color = changeColor,
                fontSize = 12.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.W400,
                style = CompactTextStyle,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(changeColor.copy(alpha = 0.1f))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = item.valueUsd.fiatAmount(),
                color = MixinAppTheme.colors.textPrimary,
                fontSize = 14.sp,
                lineHeight = 18.sp,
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
