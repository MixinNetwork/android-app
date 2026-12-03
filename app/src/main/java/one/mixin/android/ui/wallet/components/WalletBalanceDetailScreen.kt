package one.mixin.android.ui.wallet.components

import android.view.ContextThemeWrapper
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import one.mixin.android.R
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.databinding.ViewWalletTransactionsBottomBinding
import one.mixin.android.extension.numberFormat2
import one.mixin.android.repository.BalanceHistoryRange
import one.mixin.android.repository.balanceChangeWithPercentage
import one.mixin.android.ui.home.market.LineChart
import one.mixin.android.ui.home.web3.components.PageScaffold
import one.mixin.android.ui.wallet.alert.components.cardBackground
import one.mixin.android.vo.Fiats
import one.mixin.android.vo.WalletCategory
import one.mixin.android.widget.BottomSheet
import java.math.BigDecimal

@Composable
fun WalletBalanceDetailScreen(selectedCategory: String?, viewModel: WalletBalanceDetailViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(selectedCategory) { viewModel.initCategory(selectedCategory) }
    val title = when (selectedCategory) {
        WalletCategory.CLASSIC.value -> R.string.Wallet_Created
        "import" -> R.string.Wallet_Imported
        "watch" -> R.string.Wallet_Watching
        WalletCategory.MIXIN_SAFE.value -> R.string.Wallet_Safe
        else -> R.string.My_Wallet
    }
    val context = LocalContext.current
    PageScaffold(title = stringResource(title), pop = onBack, verticalScrollable = false, actions = {
        IconButton(onClick = {
            val binding = ViewWalletTransactionsBottomBinding.bind(
                View.inflate(ContextThemeWrapper(context, R.style.Custom), R.layout.view_wallet_transactions_bottom, null),
            )
            val sheet = BottomSheet.Builder(context).setCustomView(binding.root).create()
            binding.hide.setText(R.string.Refresh)
            binding.hide.setOnClickListener {
                sheet.dismiss()
                viewModel.refresh()
            }
            binding.cancel.setOnClickListener { sheet.dismiss() }
            sheet.show()
        }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.More), tint = MixinAppTheme.colors.icon) }
    }) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DetailCard { BalanceChart(state, viewModel::selectRange, viewModel::refresh) }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun DetailCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .padding(16.dp),
        content = content,
    )
}

private fun BigDecimal.fiatAmount(): String {
    val sign = if (signum() < 0) "-" else ""
    return "$sign${Fiats.getSymbol()}${abs().multiply(Fiats.getRate().toBigDecimal()).numberFormat2()}"
}

@Composable
private fun BalanceChart(state: WalletBalanceDetailUiState, onRangeSelected: (BalanceHistoryRange) -> Unit, onRetry: () -> Unit) {
    val data = state.data
    val points = data?.points.orEmpty()
    val isToday = state.selectedRange == BalanceHistoryRange.D1
    var highlightedIndex by remember(state.selectedRange, data) { mutableIntStateOf(-1) }
    val highlighted = points.getOrNull(highlightedIndex)
    val value = highlighted?.valueUsd ?: data?.currentTotalUsd
    Text(
        text = value?.fiatAmount() ?: "—",
        color = MixinAppTheme.colors.textPrimary,
        fontSize = 30.sp,
        fontWeight = FontWeight.W400,
        fontFamily = FontFamily(Font(R.font.mixin_font)),
    )

    val start = points.firstOrNull()?.valueUsd
    val today = data?.todayChange?.takeIf { isToday && highlighted == null }
    val periodChange = if (value != null && start != null) value - start else null
    val changeAndPercent = today ?: periodChange?.let { balanceChangeWithPercentage(it, start) }
    changeAndPercent?.let { (diff, percent) ->
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TodayChangeText(diff, percent, showToday = isToday && highlighted == null)
            if (!isToday && highlighted == null) {
                Spacer(Modifier.width(4.dp))
                Text(state.selectedRange.label, color = MixinAppTheme.colors.textAssist, fontSize = 12.sp)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Box(Modifier.fillMaxWidth().height(210.dp), contentAlignment = Alignment.Center) {
        when {
            points.size >= 2 -> {
                val series = remember(points) { points.map { it.valueUsd.toFloat() } }
                val rising = data?.todayChange?.takeIf { isToday }?.first?.let { it.signum() >= 0 }
                    ?: (series.last() >= series.first())
                key(state.selectedRange, data) {
                    LineChart(
                        series,
                        remember(points) { points.map { it.timestamp } },
                        state.selectedRange.label,
                        onHighlightChange = { highlightedIndex = it },
                        showMinMaxMarkers = true,
                        smooth = false,
                        valueFormatter = { BigDecimal.valueOf(it.toDouble()).fiatAmount() },
                        isRisingOverride = rising,
                    )
                }
            }
            state.isLoading -> CircularProgressIndicator(Modifier.size(32.dp), color = MixinAppTheme.colors.accent)
            state.errorMessage != null -> Column(Modifier.clickable(onClick = onRetry), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(state.errorMessage, color = MixinAppTheme.colors.textAssist, fontSize = 13.sp)
                Text(stringResource(R.string.Retry), color = MixinAppTheme.colors.accent, modifier = Modifier.padding(6.dp))
            }
            else -> Text(stringResource(R.string.wallet_balance_no_data), color = MixinAppTheme.colors.textAssist, fontSize = 13.sp)
        }
    }
    Spacer(Modifier.height(16.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        BalanceHistoryRange.entries.forEach { range ->
            val selected = range == state.selectedRange
            Text(
                range.label,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (selected) MixinAppTheme.colors.bgClip else Color.Transparent)
                    .clickable { onRangeSelected(range) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                color = if (selected) MixinAppTheme.colors.textPrimary else MixinAppTheme.colors.textAssist,
            )
        }
    }
}
