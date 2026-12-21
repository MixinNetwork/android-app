package one.mixin.android.ui.home.web3.trade.perps

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.LoadState
import androidx.paging.PagingData
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.api.response.perps.PerpsOrder
import one.mixin.android.api.response.perps.PerpsOrderItem
import one.mixin.android.api.response.perps.PerpsPosition
import one.mixin.android.api.response.perps.PerpsPositionItem
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.toast
import one.mixin.android.session.Session
import one.mixin.android.ui.components.Tooltip
import one.mixin.android.ui.home.web3.components.PageScaffold
import one.mixin.android.ui.wallet.alert.components.cardBackground
import one.mixin.android.widget.components.MixinButton
import java.math.BigDecimal

private const val POSITION_REFRESH_INTERVAL_MS = 3_000L
private const val CLOSED_POSITION_REFRESH_LIMIT = 100

enum class AllPositionsType {
    OPEN,
    CLOSED,
}

@Composable
fun AllPositionsPage(
    positionType: AllPositionsType,
    viewModel: PerpetualViewModel,
    onBack: () -> Unit,
    onSupport: () -> Unit,
    onShowTradingGuide: () -> Unit,
    onOpenPositionClick: (PerpsPositionItem) -> Unit,
    onCloseAllPositions: (List<PerpsPositionItem>) -> Unit,
    onClosedPositionClick: (PerpsOrderItem) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val walletId = Session.getAccountId().orEmpty()
    val quoteColorReversed = context.defaultSharedPreferences
        .getBoolean(Constants.Account.PREF_QUOTE_COLOR, false)
    val coroutineScope = rememberCoroutineScope()
    var isRefreshingBeforeCloseAll by remember(walletId) { mutableStateOf(false) }

    val openPositionsSnapshot by remember(walletId) {
        if (walletId.isNotEmpty()) {
            viewModel.observeOpenPositions(walletId)
        } else {
            flowOf(emptyList())
        }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val totalUnrealizedPnl by remember(walletId) {
        if (walletId.isNotEmpty()) {
            viewModel.observeTotalUnrealizedPnl(walletId)
        } else {
            flowOf(0.0)
        }
    }.collectAsStateWithLifecycle(initialValue = 0.0)
    val totalRealizedPnl by remember(walletId) {
        if (walletId.isNotEmpty()) {
            viewModel.observeTotalRealizedPnl(walletId)
        } else {
            flowOf(0.0)
        }
    }.collectAsStateWithLifecycle(initialValue = 0.0)
    val openPositionsPaging = remember(walletId) {
        if (walletId.isNotEmpty()) {
            viewModel.getOpenPositionsPaged(walletId)
        } else {
            flowOf(PagingData.empty<PerpsPositionItem>())
        }
    }.collectAsLazyPagingItems()
    val closedPositionsPaging = remember(walletId) {
        if (walletId.isNotEmpty()) {
            viewModel.getOrdersPaged(walletId)
        } else {
            flowOf(PagingData.empty<PerpsOrderItem>())
        }
    }.collectAsLazyPagingItems()
    var previousOpenPositionsCount by remember(walletId) { mutableStateOf<Int?>(null) }

    LaunchedEffect(walletId, lifecycleOwner) {
        if (walletId.isEmpty()) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.startRefreshOrders(walletId, intervalMs = POSITION_REFRESH_INTERVAL_MS)
            try {
                while (isActive) {
                    viewModel.refreshPositions(walletId)
                    delay(POSITION_REFRESH_INTERVAL_MS)
                }
            } finally {
                viewModel.stopRefreshOrders()
            }
        }
    }

    LaunchedEffect(walletId, openPositionsSnapshot.size) {
        if (walletId.isEmpty()) return@LaunchedEffect
        val currentCount = openPositionsSnapshot.size
        val lastCount = previousOpenPositionsCount
        if (lastCount != null && currentCount < lastCount) {
            viewModel.refreshOrders(walletId, limit = CLOSED_POSITION_REFRESH_LIMIT)
        }
        previousOpenPositionsCount = currentCount
    }

    val totalMargin = openPositionsSnapshot.fold(BigDecimal.ZERO) { total, position ->
        total + (position.margin?.toBigDecimalOrNull() ?: BigDecimal.ZERO)
    }
    val totalPnlAmount = BigDecimal.valueOf(totalUnrealizedPnl)
    val totalPnlPercent = calculateTotalPnlPercent(
        positionCount = openPositionsSnapshot.size,
        singlePositionRoe = openPositionsSnapshot.singleOrNull()?.roe,
        totalPnl = totalPnlAmount,
        totalMargin = totalMargin,
    )
    val titleRes = if (positionType == AllPositionsType.OPEN) {
        R.string.perps_positions
    } else {
        R.string.perps_activity
    }

    MixinAppTheme {
        PageScaffold(
            title = stringResource(titleRes),
            subtitleText = null,
            verticalScrollable = false,
            pop = onBack,
            actions = {
                IconButton(onClick = onSupport) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_support),
                        contentDescription = null,
                        tint = MixinAppTheme.colors.icon,
                    )
                }
            }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (positionType == AllPositionsType.OPEN) {
                    OpenPositionsContent(
                        positions = openPositionsPaging,
                        totalMargin = totalMargin,
                        totalPnl = totalPnlAmount,
                        totalPnlPercent = totalPnlPercent,
                        quoteColorReversed = quoteColorReversed,
                        tpSlTagColor = perpsTpSlTagColor(),
                        onShowTradingGuide = onShowTradingGuide,
                        onPositionClick = onOpenPositionClick,
                        openPositions = openPositionsSnapshot,
                        isCloseAllLoading = isRefreshingBeforeCloseAll,
                        onCloseAllPositions = {
                            if (!isRefreshingBeforeCloseAll) {
                                isRefreshingBeforeCloseAll = true
                                coroutineScope.launch {
                                    viewModel.refreshPositionsForBatchClose(walletId)
                                        .onSuccess { refreshedPositions ->
                                            isRefreshingBeforeCloseAll = false
                                            if (refreshedPositions.isNotEmpty()) {
                                                onCloseAllPositions(refreshedPositions)
                                            }
                                        }
                                        .onFailure {
                                            isRefreshingBeforeCloseAll = false
                                            toast(R.string.Data_error)
                                        }
                                }
                            }
                        },
                    )
                } else {
                    ClosedPositionsContent(
                        dateFormatter = rememberPerpsActivityDateFormatter(),
                        positions = closedPositionsPaging,
                        totalRealizedPnl = BigDecimal.valueOf(totalRealizedPnl),
                        quoteColorReversed = quoteColorReversed,
                        onPositionClick = onClosedPositionClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun OpenPositionsContent(
    positions: LazyPagingItems<PerpsPositionItem>,
    totalMargin: BigDecimal,
    totalPnl: BigDecimal,
    totalPnlPercent: BigDecimal,
    quoteColorReversed: Boolean,
    tpSlTagColor: Color,
    onShowTradingGuide: () -> Unit,
    onPositionClick: (PerpsPositionItem) -> Unit,
    openPositions: List<PerpsPositionItem>,
    isCloseAllLoading: Boolean,
    onCloseAllPositions: () -> Unit,
) {
    val refreshState = positions.loadState.refresh
    val isEmpty = refreshState is LoadState.NotLoading && positions.itemCount == 0
    val closeablePositionCount = openPositions.count { it.state == PerpsPosition.STATE_OPEN }

    Box(modifier = Modifier.fillMaxSize()) {
        if (!isEmpty) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 10.dp, top = 10.dp, end = 10.dp, bottom = 88.dp),
            ) {
                item(key = "total_position_value", contentType = "summary_card") {
                    TotalPositionValueCard(
                        totalMargin = totalMargin,
                        totalPnl = totalPnl,
                        totalPnlPercent = totalPnlPercent,
                        quoteColorReversed = quoteColorReversed,
                    )
                }
                item(key = "header_spacer", contentType = "spacer") {
                    Spacer(modifier = Modifier.height(10.dp))
                }
                openPositionItems(
                    positions = positions,
                    quoteColorReversed = quoteColorReversed,
                    tpSlTagColor = tpSlTagColor,
                    onPositionClick = onPositionClick,
                )
                appendLoadingItem(positions.loadState.append)
            }
        }

        when {
            refreshState is LoadState.Loading && positions.itemCount == 0 -> {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(32.dp)
                        .align(Alignment.Center),
                    color = MixinAppTheme.colors.accent,
                )
            }
            isEmpty -> {
                EmptyPositionsState(
                    text = stringResource(R.string.No_Position),
                    actionText = stringResource(R.string.how_perps_works),
                    onActionClick = onShowTradingGuide,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }

        if (closeablePositionCount > 0) {
            MixinButton(
                onClick = onCloseAllPositions,
                enabled = !isCloseAllLoading,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp)
                    .height(48.dp),
                shape = RoundedCornerShape(24.dp),
            ) {
                if (isCloseAllLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = Color.White,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.Close_All_Positions, closeablePositionCount),
                        fontSize = 16.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun ClosedPositionsContent(
    dateFormatter: PerpsActivityDateFormatter,
    positions: LazyPagingItems<PerpsOrderItem>,
    totalRealizedPnl: BigDecimal,
    quoteColorReversed: Boolean,
    onPositionClick: (PerpsOrderItem) -> Unit,
) {
    val refreshState = positions.loadState.refresh
    val isEmpty = refreshState is LoadState.NotLoading && positions.itemCount == 0

    Box(modifier = Modifier.fillMaxSize()) {
        if (!isEmpty) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
            ) {
                item(key = "total_realized_pnl", contentType = "summary_card") {
                    TotalRealizedPnlCard(
                        totalPnl = totalRealizedPnl,
                        quoteColorReversed = quoteColorReversed,
                    )
                }
                item(key = "header_spacer", contentType = "spacer") {
                    Spacer(modifier = Modifier.height(10.dp))
                }
                closedPositionItems(
                    dateFormatter = dateFormatter,
                    positions = positions,
                    quoteColorReversed = quoteColorReversed,
                    onPositionClick = onPositionClick,
                )
                appendLoadingItem(positions.loadState.append)
            }
        }

        when {
            refreshState is LoadState.Loading && positions.itemCount == 0 -> {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(32.dp)
                        .align(Alignment.Center),
                    color = MixinAppTheme.colors.accent,
                )
            }
            isEmpty -> {
                EmptyPositionsState(
                    text = stringResource(R.string.No_Activity),
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    }
}

private fun LazyListScope.openPositionItems(
    positions: LazyPagingItems<PerpsPositionItem>,
    quoteColorReversed: Boolean,
    tpSlTagColor: Color,
    onPositionClick: (PerpsPositionItem) -> Unit,
) {
    if (positions.itemCount == 0) return
    items(
        count = positions.itemCount,
        key = positions.itemKey { it.positionId },
        contentType = positions.itemContentType { "open_position" },
    ) { index ->
        val position = positions[index] ?: return@items
        val isFirst = index == 0
        val isLast = index == positions.itemCount - 1
        val shape = when {
            isFirst && isLast -> RoundedCornerShape(8.dp)
            isFirst -> RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
            isLast -> RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp)
            else -> RoundedCornerShape(0.dp)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .groupedItemBorder(
                    backgroundColor = MixinAppTheme.colors.background,
                    borderColor = MixinAppTheme.colors.borderColor,
                    isFirst = isFirst,
                    isLast = isLast,
                )
        ) {
            OpenPositionItem(
                position = position,
                quoteColorReversed = quoteColorReversed,
                tpSlTagColor = tpSlTagColor,
                onClick = { onPositionClick(position) },
            )
        }
    }
}

private fun Modifier.groupedItemBorder(
    backgroundColor: Color,
    borderColor: Color,
    isFirst: Boolean,
    isLast: Boolean,
    cornerRadius: Dp = 8.dp,
    borderWidth: Dp = 0.8.dp,
): Modifier = this.drawWithCache {
    // Rebuilt only when the size changes; drawing reuses the cached path and stroke.
    val r = cornerRadius.toPx()
    val sw = borderWidth.toPx()
    val half = sw / 2f
    val w = size.width
    val h = size.height
    val left = half
    val top = half
    val right = w - half
    val bottom = h - half
    val path = Path()
    val stroke = Stroke(width = sw)
    when {
        isFirst && isLast -> path.addRoundRect(
            RoundRect(Rect(left, top, right, bottom), CornerRadius(r, r)),
        )
        isFirst -> {
            path.moveTo(left, h)
            path.lineTo(left, top + r)
            path.arcTo(Rect(left, top, left + 2 * r, top + 2 * r), 180f, 90f, false)
            path.lineTo(right - r, top)
            path.arcTo(Rect(right - 2 * r, top, right, top + 2 * r), 270f, 90f, false)
            path.lineTo(right, h)
        }
        isLast -> {
            path.moveTo(left, 0f)
            path.lineTo(left, bottom - r)
            path.arcTo(Rect(left, bottom - 2 * r, left + 2 * r, bottom), 180f, -90f, false)
            path.lineTo(right - r, bottom)
            path.arcTo(Rect(right - 2 * r, bottom - 2 * r, right, bottom), 90f, -90f, false)
            path.lineTo(right, 0f)
        }
        else -> {
            path.moveTo(left, 0f)
            path.lineTo(left, h)
            path.moveTo(right, 0f)
            path.lineTo(right, h)
        }
    }
    onDrawBehind {
        drawRect(color = backgroundColor)
        drawPath(path, color = borderColor, style = stroke)
    }
}

private fun LazyListScope.closedPositionItems(
    dateFormatter: PerpsActivityDateFormatter,
    positions: LazyPagingItems<PerpsOrderItem>,
    quoteColorReversed: Boolean,
    onPositionClick: (PerpsOrderItem) -> Unit,
) {
    items(
        count = positions.itemCount,
        key = positions.itemKey { it.orderId },
        contentType = positions.itemContentType { order ->
            if (order.orderType == PerpsOrder.TYPE_CLOSE) "close" else "open"
        },
    ) { index ->
        val order = positions[index] ?: return@items
        val date = order.createdAtDateLabel(dateFormatter)
        val previousDate = if (index > 0) {
            positions.peek(index - 1)?.createdAtDateLabel(dateFormatter)
        } else {
            null
        }
        val showDateHeader = index == 0 || previousDate != date
        val isFirst = index == 0
        val isLast = index == positions.itemCount - 1
        val shape = when {
            isFirst && isLast -> RoundedCornerShape(8.dp)
            isFirst -> RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
            isLast -> RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp)
            else -> RoundedCornerShape(0.dp)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .groupedItemBorder(
                    backgroundColor = MixinAppTheme.colors.background,
                    borderColor = MixinAppTheme.colors.borderColor,
                    isFirst = isFirst,
                    isLast = isLast,
                ),
        ) {
            if (showDateHeader) {
                PerpsActivityDateHeader(
                    date = date,
                    modifier = Modifier.padding(
                        top = 12.dp,
                        start = 16.dp,
                        end = 16.dp,
                        bottom = 8.dp,
                    ),
                )
            }
            if (order.orderType == PerpsOrder.TYPE_CLOSE) {
                ClosedActivityItem(
                    order = order,
                    quoteColorReversed = quoteColorReversed,
                    onClick = { onPositionClick(order) },
                )
            } else {
                OpenedOrderItem(
                    order = order,
                    quoteColorReversed = quoteColorReversed,
                    onClick = { onPositionClick(order) },
                )
            }
        }
    }
}

@Composable
private fun TotalRealizedPnlCard(
    totalPnl: BigDecimal,
    quoteColorReversed: Boolean,
) {
    var showTooltip by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val gainColor = if (quoteColorReversed) MixinAppTheme.colors.walletRed else MixinAppTheme.colors.walletGreen
    val lossColor = if (quoteColorReversed) MixinAppTheme.colors.walletGreen else MixinAppTheme.colors.walletRed
    val pnlColor = when {
        totalPnl > BigDecimal.ZERO -> gainColor
        totalPnl < BigDecimal.ZERO -> lossColor
        else -> MixinAppTheme.colors.textAssist
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .cardBackground(
                backgroundColor = MixinAppTheme.colors.background,
                borderColor = MixinAppTheme.colors.borderColor,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.Total_Realized_PnL),
                fontSize = 13.sp,
                color = MixinAppTheme.colors.textAssist,
            )
            Spacer(modifier = Modifier.width(4.dp))
            Box {
                Icon(
                    painter = painterResource(R.drawable.ic_tip),
                    contentDescription = stringResource(R.string.Total_Realized_PnL),
                    tint = MixinAppTheme.colors.textAssist,
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { showTooltip = true },
                )
                if (showTooltip) {
                    Tooltip(
                        text = stringResource(R.string.perps_realized_pnl_tip),
                        onDismissRequest = { showTooltip = false },
                        offset = with(density) { IntOffset((-24).dp.roundToPx(), 4.dp.roundToPx()) },
                        arrowOffsetX = 24.dp,
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = formatPerpsSignedUsdDecimal(totalPnl),
            fontSize = 18.sp,
            fontWeight = FontWeight.W500,
            color = pnlColor,
        )
    }
}

private fun LazyListScope.appendLoadingItem(loadState: LoadState) {
    if (loadState is LoadState.Loading) {
        item(key = "append_loading", contentType = "loading") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = MixinAppTheme.colors.accent,
                )
            }
        }
    }
}

@Composable
private fun TotalPositionValueCard(
    totalMargin: BigDecimal,
    totalPnl: BigDecimal,
    totalPnlPercent: BigDecimal,
    quoteColorReversed: Boolean,
) {
    val gainColor = if (quoteColorReversed) MixinAppTheme.colors.walletRed else MixinAppTheme.colors.walletGreen
    val lossColor = if (quoteColorReversed) MixinAppTheme.colors.walletGreen else MixinAppTheme.colors.walletRed
    val pnlColor = when {
        totalPnl > BigDecimal.ZERO -> gainColor
        totalPnl < BigDecimal.ZERO -> lossColor
        else -> MixinAppTheme.colors.textAssist
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .cardBackground(
                backgroundColor = MixinAppTheme.colors.background,
                borderColor = MixinAppTheme.colors.borderColor,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = stringResource(R.string.Total_Position_Value),
            fontSize = 13.sp,
            color = MixinAppTheme.colors.textAssist,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = formatPerpsUsdDecimal(totalMargin.abs()),
            fontSize = 18.sp,
            fontWeight = FontWeight.W500,
            color = MixinAppTheme.colors.textPrimary,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "${formatPerpsSignedUsdDecimal(totalPnl)} (${formatPerpsSignedPercent(totalPnlPercent, withSign = false)})",
            fontSize = 13.sp,
            color = pnlColor,
        )
    }
}

@Composable
private fun EmptyPositionsState(
    text: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_empty_transaction),
            contentDescription = null,
            tint = MixinAppTheme.colors.backgroundGrayLight,
            modifier = Modifier.size(78.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = text,
            fontSize = 14.sp,
            color = MixinAppTheme.colors.textAssist,
            textAlign = TextAlign.Center,
        )
        if (!actionText.isNullOrBlank() && onActionClick != null) {
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = actionText,
                fontSize = 14.sp,
                color = MixinAppTheme.colors.accent,
                modifier = Modifier.clickable(onClick = onActionClick),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TotalPositionValueCardPreview() {
    MixinAppTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.White)
                .padding(16.dp)
        ) {
            TotalPositionValueCard(
                totalMargin = BigDecimal("1234.56"),
                totalPnl = BigDecimal("78.90"),
                totalPnlPercent = BigDecimal("6.39"),
                quoteColorReversed = false,
            )
            Spacer(modifier = Modifier.height(16.dp))
            EmptyPositionsState(
                text = "No Position",
                actionText = "How perps works",
                onActionClick = {},
            )
        }
    }
}
