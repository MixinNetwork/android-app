package one.mixin.android.ui.home.web3.market

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import one.mixin.android.R
import one.mixin.android.api.response.WalletHomeBanner
import one.mixin.android.api.response.WalletHomeBannerAction
import one.mixin.android.ui.wallet.home.components.BannerPager
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.extension.numberFormat2
import one.mixin.android.ui.home.homeNavigationInset
import one.mixin.android.ui.home.homeNavigationScroll
import one.mixin.android.ui.wallet.components.AssetDistribution
import one.mixin.android.ui.wallet.components.MultiColorProgressBar
import one.mixin.android.widget.components.MixinButton
import one.mixin.android.vo.Fiats
import one.mixin.android.vo.market.GlobalMarket
import one.mixin.android.vo.market.MarketItem
import one.mixin.android.widget.HomeToolbarView
import java.math.BigDecimal
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Composable
fun MarketPage(
    state: MarketPageUiState,
    showDisplaySettings: Boolean,
    onSearch: () -> Unit,
    onScan: () -> Unit,
    onShowSettings: () -> Unit,
    onShowDisplaySettings: () -> Unit,
    onDismissDisplaySettings: () -> Unit,
    onApplyDisplaySettings: (MarketDisplaySettings) -> Unit,
    onSelectTopTab: (MarketTopTab) -> Unit,
    onSelectSubTab: (MarketSubTab) -> Unit,
    onSort: (MarketSortColumn) -> Unit,
    onFavorite: (MarketListEntry, (Boolean) -> Unit) -> Unit,
    onAddRecommendations: (List<MarketListEntry>) -> Unit,
    onEntryClick: (MarketListEntry) -> Unit,
    onBannerClick: (WalletHomeBanner) -> Unit,
    onBannerActionClick: (WalletHomeBanner, WalletHomeBannerAction) -> Unit,
    onBannerClose: (WalletHomeBanner) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MixinAppTheme.colors.background),
    ) {
        MarketToolbar(
            onSearch = onSearch,
            onScan = onScan,
            onShowSettings = onShowSettings,
        )
        TopTabs(
            selected = state.selectedTopTab,
            onSelect = onSelectTopTab,
        )
        MarketContent(
            state = state,
            onFavorite = onFavorite,
            onAddRecommendations = onAddRecommendations,
            onEntryClick = onEntryClick,
            header = {
                if (state.banners.isNotEmpty() || state.selectedTopTab == MarketTopTab.INDICATOR) {
                    Spacer(modifier = Modifier.height(10.dp))
                }
                if (state.banners.isNotEmpty()) {
                    key(state.selectedTopTab) {
                        BannerPager(
                            banners = state.banners,
                            onBannerClick = onBannerClick,
                            onActionClick = onBannerActionClick,
                            onBannerClose = onBannerClose,
                            bordered = true,
                            horizontalPadding = 10.dp,
                        )
                    }
                    if (state.selectedTopTab == MarketTopTab.INDICATOR) {
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }
            },
        ) {
            if (state.selectedTopTab != MarketTopTab.INDICATOR) {
                SubTabs(
                    topTab = state.selectedTopTab,
                    selected = state.selectedSubTab,
                    onSelect = onSelectSubTab,
                )
                if (!state.isShowingRecommendations && state.entries.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    MarketListHeader(
                        period = state.effectivePriceChangePeriod,
                        showMarketCap = state.showsMarketCapColumn,
                        sortState = state.sortState,
                        onSort = onSort,
                        onShowDisplaySettings = onShowDisplaySettings,
                    )
                }
            }
        }
    }

    if (showDisplaySettings) {
        MarketDisplayDialog(
            current = state.displaySettings,
            showPriceChange = !state.showsOnlyPerpetualMarkets,
            onDismiss = onDismissDisplaySettings,
            onApply = onApplyDisplaySettings,
        )
    }

}

@Composable
private fun MarketToolbar(
    onSearch: () -> Unit,
    onScan: () -> Unit,
    onShowSettings: () -> Unit,
) {
    val title = stringResource(R.string.Markets)
    AndroidView(
        factory = { context ->
            HomeToolbarView(context).apply {
                setTitle(title)
                setOnSearchClickListener { onSearch() }
                setOnScanClickListener { onScan() }
                setOnSettingsClickListener { onShowSettings() }
            }
        },
        update = { toolbar ->
            toolbar.setTitle(title)
            toolbar.setOnSearchClickListener { onSearch() }
            toolbar.setOnScanClickListener { onScan() }
            toolbar.setOnSettingsClickListener { onShowSettings() }
        },
        modifier =
            Modifier
                .fillMaxWidth()
                .height(56.dp),
    )
}

@Composable
private fun TopTabs(
    selected: MarketTopTab,
    onSelect: (MarketTopTab) -> Unit,
) {
    val tabs = MarketTopTab.entries
    val listState = rememberLazyListState()
    LaunchedEffect(selected) {
        listState.animateScrollToCenteredItem(tabs.indexOf(selected))
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(
            items = tabs,
            key = { it.name },
            contentType = { "top_tab" },
        ) { tab ->
            MarketChip(
                text = topTabLabel(tab),
                selected = selected == tab,
                onClick = { onSelect(tab) },
            )
        }
    }
}

@Composable
private fun SubTabs(
    topTab: MarketTopTab,
    selected: MarketSubTab?,
    onSelect: (MarketSubTab) -> Unit,
) {
    val tabs = marketSubTabs(topTab)
    val listState = rememberLazyListState()
    LaunchedEffect(topTab, selected) {
        listState.animateScrollToCenteredItem(selected?.let(tabs::indexOf) ?: -1)
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = if (topTab == MarketTopTab.STOCK) 10.dp else 6.dp, end = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(
            items = tabs,
            key = { it.name },
            contentType = { if (it == MarketSubTab.FAVORITE) "favorite_tab" else "text_tab" },
        ) { tab ->
            if (tab == MarketSubTab.FAVORITE) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(
                                if (selected == tab) {
                                    MixinAppTheme.colors.accent.copy(alpha = 0.10f)
                                } else {
                                    Color.Transparent
                                },
                            ).clickable { onSelect(tab) }
                            .padding(horizontal = 7.dp, vertical = 5.dp),
                ) {
                    Icon(
                        painter =
                            painterResource(R.drawable.ic_title_favorites),
                        contentDescription = stringResource(R.string.Watchlist),
                        tint =
                            if (selected == tab) {
                                MixinAppTheme.colors.accent
                            } else {
                                MixinAppTheme.colors.textAssist
                            },
                        modifier = Modifier.size(MarketListFavoriteIconSize),
                    )
                }
            } else {
                Text(
                    text = subTabLabel(tab),
                    color = if (selected == tab) MixinAppTheme.colors.accent else MixinAppTheme.colors.textAssist,
                    fontSize = 14.sp,
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(
                                if (selected == tab) {
                                    MixinAppTheme.colors.accent.copy(alpha = 0.10f)
                                } else {
                                    Color.Transparent
                                },
                            ).clickable { onSelect(tab) }
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

internal suspend fun LazyListState.animateScrollToCenteredItem(index: Int) {
    if (index < 0) return
    var itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    if (itemInfo == null) {
        animateScrollToItem(index)
        itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    }
    itemInfo ?: return
    val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
    val itemCenter = itemInfo.offset + itemInfo.size / 2
    animateScrollBy((itemCenter - viewportCenter).toFloat())
}

@Composable
internal fun MarketChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    height: Dp? = null,
) {
    Surface(
        color =
            if (selected) {
                MixinAppTheme.colors.accent.copy(alpha = 0.10f)
            } else {
                MixinAppTheme.colors.background
            },
        contentColor = if (selected) MixinAppTheme.colors.accent else MixinAppTheme.colors.textMinor,
        shape = CircleShape,
        border =
            androidx.compose.foundation.BorderStroke(
                1.dp,
                if (selected) MixinAppTheme.colors.accent else MixinAppTheme.colors.borderPrimary,
            ),
        modifier =
            Modifier
                .clip(CircleShape)
                .clickable(onClick = onClick),
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            modifier = Modifier
                .then(if (height != null) Modifier.height(height).wrapContentHeight() else Modifier.padding(vertical = 7.dp))
                .padding(horizontal = 14.dp),
        )
    }
}

@Composable
private fun MarketListHeader(
    period: MarketPriceChangePeriod,
    showMarketCap: Boolean,
    sortState: MarketSortState,
    onSort: (MarketSortColumn) -> Unit,
    onShowDisplaySettings: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = MarketHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .size(24.dp)
                    .offset(x = -MarketLeadingIconInset)
                    .clip(CircleShape)
                    .clickable(onClick = onShowDisplaySettings),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_config),
                contentDescription = stringResource(R.string.market_display),
                tint = Color.Unspecified,
            )
        }
        MarketHeaderSortLabels(
            period = period,
            showMarketCap = showMarketCap,
            sortState = sortState,
            onSort = onSort,
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MarketContent(
    state: MarketPageUiState,
    onFavorite: (MarketListEntry, (Boolean) -> Unit) -> Unit,
    onAddRecommendations: (List<MarketListEntry>) -> Unit,
    onEntryClick: (MarketListEntry) -> Unit,
    header: @Composable () -> Unit,
    filters: @Composable () -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.selectedTopTab, state.selectedSubTab, state.sortState) {
        listState.scrollToItem(0)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().homeNavigationScroll(),
        contentPadding = PaddingValues(bottom = homeNavigationInset()),
    ) {
        item(key = "header", contentType = "header") {
            Column { header() }
        }
        if (state.selectedTopTab != MarketTopTab.INDICATOR) {
            stickyHeader(key = "filters", contentType = "filters") {
                Column(modifier = Modifier.fillMaxWidth().background(MixinAppTheme.colors.background).padding(top = 16.dp)) {
                    filters()
                }
            }
        }
        when {
            state.selectedTopTab == MarketTopTab.INDICATOR -> {
                item(key = "indicator", contentType = "indicator") {
                    IndicatorPage(
                        indicator = state.indicator,
                        quoteColorReversed = state.displaySettings.quoteColorReversed,
                        isLoading = state.isLoading,
                        emptyModifier = Modifier.fillParentMaxHeight(),
                    )
                }
            }

            state.showsMarketLoading -> {
                item(key = "loading", contentType = "loading") {
                    Box(
                        modifier = Modifier.fillMaxWidth().fillParentMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = MixinAppTheme.colors.accent)
                    }
                }
            }

            state.isShowingRecommendations -> {
                item(key = "recommendations", contentType = "recommendations") {
                    MarketRecommendations(
                        entries = state.entries,
                        isAdding = state.isAddingRecommendations,
                        quoteColorReversed = state.displaySettings.quoteColorReversed,
                        onAdd = onAddRecommendations,
                    )
                }
            }

            state.entries.isEmpty() && state.hasLoadedLocalData -> {
                item(key = "empty", contentType = "empty") {
                    Box(
                        modifier = Modifier.fillMaxWidth().fillParentMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text =
                                stringResource(
                                    when {
                                        state.hasError -> R.string.Network_error
                                        state.selectedTopTab == MarketTopTab.WATCHLIST -> R.string.watchlist_empty
                                        else -> R.string.No_Markets
                                    },
                                ),
                            color = MixinAppTheme.colors.textAssist,
                            fontSize = 14.sp,
                        )
                    }
                }
            }

            else -> {
                items(
                    items = state.entries,
                    key = MarketListEntry::stableId,
                    contentType = { if (it is MarketListEntry.Spot) "spot_market_row" else "perps_market_row" },
                ) { entry ->
                    MarketRow(
                        entry = entry,
                        settings = state.displaySettings,
                        showMarketCap = state.showsMarketCapColumn,
                        onFavorite = { onResult -> onFavorite(entry, onResult) },
                        onClick = { onEntryClick(entry) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MarketRecommendations(
    entries: List<MarketListEntry>,
    isAdding: Boolean,
    quoteColorReversed: Boolean,
    onAdd: (List<MarketListEntry>) -> Unit,
) {
    val recommendations = entries.take(8)
    val recommendationIds = recommendations.map(MarketListEntry::stableId)
    var selectedIds by remember(recommendationIds) { mutableStateOf(recommendationIds.toSet()) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        recommendations.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { entry ->
                    key(entry.stableId) {
                        Box(modifier = Modifier.weight(1f)) {
                            val selected = entry.stableId in selectedIds
                            MarketRecommendationCard(
                                entry = entry,
                                selected = selected,
                                quoteColorReversed = quoteColorReversed,
                                perpetualBadgeStyle = PerpetualMarketBadgeStyle.LEVERAGE,
                                onSelect = {
                                    selectedIds =
                                        if (selected) {
                                            selectedIds - entry.stableId
                                        } else {
                                            selectedIds + entry.stableId
                                        }
                                },
                            )
                        }
                    }
                }
                if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            MixinButton(
                onClick = { onAdd(recommendations.filter { it.stableId in selectedIds }) },
                backgroundColor = MixinAppTheme.colors.accent,
                contentColor = Color.White,
                enabled = selectedIds.isNotEmpty() && !isAdding,
                disabledBackgroundColor = MixinAppTheme.colors.backgroundGray,
                disabledContentColor = MixinAppTheme.colors.textAssist,
                modifier =
                    Modifier
                        .wrapContentWidth()
                        .height(42.dp),
            ) {
                Text(
                    text = stringResource(R.string.Add_to_Watchlist),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.W400,
                )
            }
        }
    }
}

@Composable
private fun MarketRow(
    entry: MarketListEntry,
    settings: MarketDisplaySettings,
    showMarketCap: Boolean,
    onFavorite: ((Boolean) -> Unit) -> Unit,
    onClick: () -> Unit,
) {
    when (entry) {
        is MarketListEntry.Spot ->
            MarketListRowFrame(
                stableId = entry.stableId,
                isFavored = entry.isFavored,
                onFavorite = onFavorite,
                onClick = onClick,
            ) {
                SpotMarketRowContent(
                    market = entry.market,
                    settings = settings,
                    showMarketCap = showMarketCap,
                )
            }

        is MarketListEntry.Perpetual ->
            PerpsMarketListItem(
                market = entry.market,
                isFavored = entry.isFavored,
                quoteColorReversed = settings.quoteColorReversed,
                badgeStyle = PerpetualMarketBadgeStyle.LEVERAGE,
                onFavorite = onFavorite,
                onClick = onClick,
            )
    }
}

@Composable
private fun RowScope.SpotMarketRowContent(
    market: MarketItem,
    settings: MarketDisplaySettings,
    showMarketCap: Boolean,
) {
    val fiatSymbol = Fiats.getSymbol()
    val fiatRate = Fiats.getRate()
    val change =
        remember(
            settings.priceChangePeriod,
            market.priceChangePercentage24H,
            market.priceChangePercentage7D,
        ) {
            market.changePercent(settings.priceChangePeriod)
        }
    val volumeText =
        remember(
            showMarketCap,
            market.marketCap,
            market.totalVolume,
            fiatSymbol,
            fiatRate,
        ) {
            formatSpotVolume(
                if (showMarketCap) market.marketCap else market.totalVolume,
                fiatSymbol,
                fiatRate,
            )
        }
    val priceText = remember(market.currentPrice, fiatSymbol, fiatRate) {
        formatMarketListPrice(market.currentPrice, fiatSymbol, fiatRate)
    }
    MarketIcon(url = market.iconUrl, size = 38.dp)
    Spacer(modifier = Modifier.width(10.dp))
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = market.symbol,
            color = MixinAppTheme.colors.textPrimary,
            fontSize = 14.sp,
            lineHeight = 14.sp,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showMarketCap) {
                Text(
                    text = market.marketCapRank.ifBlank { "-" },
                    color = MixinAppTheme.colors.textAssist,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    style =
                        TextStyle(
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                        ),
                    modifier =
                        Modifier
                            .background(
                                MixinAppTheme.colors.marketBadgeBackground,
                                RoundedCornerShape(4.dp),
                            )
                            .padding(horizontal = 4.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            Text(
                text = if (showMarketCap) volumeText else stringResource(R.string.volume_label, volumeText),
                color = MixinAppTheme.colors.textAssist,
                fontSize = 12.sp,
                lineHeight = 12.sp,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                maxLines = 1,
            )
        }
    }
    MarketPriceText(text = priceText)
    Spacer(modifier = Modifier.width(MarketPriceChangeGap))
    MarketChangeColumn(
        change = change,
        sparkline = market.sparkline(settings.priceChangePeriod),
        quoteColorReversed = settings.quoteColorReversed,
        sparklineCacheKey = marketSparklineCacheKey(market.coinId, settings.priceChangePeriod, market.updatedAt),
        modifier = Modifier.width(MarketChangeColumnWidth),
    )
}

@Composable
private fun IndicatorPage(
    indicator: GlobalMarket?,
    quoteColorReversed: Boolean,
    isLoading: Boolean,
    emptyModifier: Modifier,
) {
    when {
        indicator == null && isLoading -> {
            Box(
                modifier = emptyModifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = MixinAppTheme.colors.accent)
            }
        }

        indicator == null -> {
            Box(
                modifier = emptyModifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.No_Markets),
                    color = MixinAppTheme.colors.textAssist,
                )
            }
        }

        else -> {
            val sentiment =
                remember(indicator.fearAndGreedIndex) {
                    parseMarketSentiment(indicator.fearAndGreedIndex)
                }
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (sentiment != null) {
                    MarketSentimentCard(sentiment = sentiment)
                }
                MarketOverviewCard(
                    indicator = indicator,
                    quoteColorReversed = quoteColorReversed,
                )
                BitcoinDominanceCard(indicator = indicator)
            }
        }
    }
}

@Composable
private fun MarketSentimentCard(sentiment: MarketSentiment) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MixinAppTheme.colors.background,
        border = androidx.compose.foundation.BorderStroke(1.dp, MixinAppTheme.colors.borderPrimary),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 20.dp, top = 16.dp, bottom = 16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.market_sentiment),
                    color = MixinAppTheme.colors.textAssist,
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(sentiment.level.titleRes),
                    color = Color(sentiment.level.colorHex),
                    fontSize = 22.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.W500,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = sentiment.value.toString(),
                    color = MixinAppTheme.colors.textAssist,
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            MarketSentimentGauge(
                value = sentiment.value,
                modifier =
                    Modifier
                        .padding(top = 4.dp)
                        .size(width = 84.dp, height = 52.dp),
            )
        }
    }
}

@Composable
private fun MarketSentimentGauge(
    value: Int,
    modifier: Modifier = Modifier,
) {
    val backgroundColor = MixinAppTheme.colors.background
    val isDark = backgroundColor.luminance() < 0.5f
    val trackColor = if (isDark) Color(0xFF52575E) else Color(0xFFBCBEC3)
    val needleColor = Color(0xFFB8BDC7)
    val clamped = value.coerceIn(0, 100)

    Canvas(modifier = modifier) {
        val scale = min(size.width / 84f, size.height / 52f)
        val offsetX = (size.width - 84f * scale) / 2f
        val offsetY = (size.height - 52f * scale) / 2f

        val cx = offsetX + 42f * scale
        val cy = offsetY + 42.42f * scale
        val outerRadius = 42f * scale
        val innerRadius = 32.79f * scale
        val midRadius = (outerRadius + innerRadius) / 2f
        val cornerRadius = 2.0f * scale

        val startDeg = 167.32f
        val totalSweepDeg = 205.22f
        val endDeg = startDeg + totalSweepDeg
        val gapDeg = 2.4f
        val progress = clamped / 100f
        val splitDeg = startDeg + totalSweepDeg * progress
        val sweepFraction = totalSweepDeg / 360f

        val gradientBrush =
            Brush.sweepGradient(
                colorStops =
                    arrayOf(
                        0f to Color(0xFFDB4444),
                        (0.30f * sweepFraction) to Color(0xFFE88D02),
                        (0.55f * sweepFraction) to Color(0xFFF4D22B),
                        (0.75f * sweepFraction) to Color(0xFF8ACC00),
                        sweepFraction to Color(0xFF15C983),
                        0.85f to Color(0xFF15C983),
                        1f to Color(0xFFDB4444),
                    ),
                center = Offset(cx, cy),
            )

        when {
            clamped <= 0 -> {
                val trackPath =
                    buildRoundedAnnularSectorPath(
                        cx = cx,
                        cy = cy,
                        innerRadius = innerRadius,
                        outerRadius = outerRadius,
                        startDeg = startDeg,
                        sweepDeg = totalSweepDeg,
                        cornerRadius = cornerRadius,
                    )
                drawPath(path = trackPath, color = trackColor)
            }

            clamped >= 100 -> {
                rotate(degrees = startDeg, pivot = Offset(cx, cy)) {
                    val activePath =
                        buildRoundedAnnularSectorPath(
                            cx = cx,
                            cy = cy,
                            innerRadius = innerRadius,
                            outerRadius = outerRadius,
                            startDeg = 0f,
                            sweepDeg = totalSweepDeg,
                            cornerRadius = cornerRadius,
                        )
                    drawPath(path = activePath, brush = gradientBrush)
                }
            }

            else -> {
                val activeSweep = (splitDeg - gapDeg / 2f) - startDeg
                if (activeSweep > 1f) {
                    rotate(degrees = startDeg, pivot = Offset(cx, cy)) {
                        val activePath =
                            buildRoundedAnnularSectorPath(
                                cx = cx,
                                cy = cy,
                                innerRadius = innerRadius,
                                outerRadius = outerRadius,
                                startDeg = 0f,
                                sweepDeg = activeSweep,
                                cornerRadius = cornerRadius,
                            )
                        drawPath(path = activePath, brush = gradientBrush)
                    }
                }
                val trackStart = splitDeg + gapDeg / 2f
                val trackSweep = endDeg - trackStart
                if (trackSweep > 1f) {
                    val trackPath =
                        buildRoundedAnnularSectorPath(
                            cx = cx,
                            cy = cy,
                            innerRadius = innerRadius,
                            outerRadius = outerRadius,
                            startDeg = trackStart,
                            sweepDeg = trackSweep,
                            cornerRadius = cornerRadius,
                        )
                    drawPath(path = trackPath, color = trackColor)
                }
            }
        }

        val pivotX = cx
        val pivotY = offsetY + 48.13f * scale
        val splitRad = splitDeg * (PI.toFloat() / 180f)
        val targetX = cx + midRadius * cos(splitRad)
        val targetY = cy + midRadius * sin(splitRad)
        val needleAngle = atan2(targetY - pivotY, targetX - pivotX)
        val needleLength = 27.64f * scale
        val baseHalfWidth = 2.47f * scale

        val tipX = pivotX + needleLength * cos(needleAngle)
        val tipY = pivotY + needleLength * sin(needleAngle)
        val perpAngle = needleAngle + (PI.toFloat() / 2f)
        val dx = baseHalfWidth * cos(perpAngle)
        val dy = baseHalfWidth * sin(perpAngle)

        val needlePath =
            Path().apply {
                moveTo(pivotX - dx, pivotY - dy)
                lineTo(tipX, tipY)
                lineTo(pivotX + dx, pivotY + dy)
                close()
            }
        drawPath(path = needlePath, color = needleColor)

        val pivotCenter = Offset(pivotX, pivotY)
        drawCircle(color = backgroundColor, radius = 5.0f * scale, center = pivotCenter)
        drawCircle(color = needleColor, radius = 3.0f * scale, center = pivotCenter)
    }
}

private fun buildRoundedAnnularSectorPath(
    cx: Float,
    cy: Float,
    innerRadius: Float,
    outerRadius: Float,
    startDeg: Float,
    sweepDeg: Float,
    cornerRadius: Float,
): Path {
    val path = Path()
    if (sweepDeg <= 0.1f) return path

    val endDeg = startDeg + sweepDeg
    var cr = min(cornerRadius, (outerRadius - innerRadius) * 0.45f)
    val radToDeg = 180f / PI.toFloat()
    val maxDelta = maxOf((cr / outerRadius) * radToDeg, (cr / innerRadius) * radToDeg)
    if (sweepDeg < maxDelta * 2.5f) {
        cr *= sweepDeg / (maxDelta * 2.5f)
    }
    val outerDelta = (cr / outerRadius) * radToDeg
    val innerDelta = (cr / innerRadius) * radToDeg

    fun point(
        deg: Float,
        radius: Float,
    ): Offset {
        val rad = deg * (PI.toFloat() / 180f)
        return Offset(cx + radius * cos(rad), cy + radius * sin(rad))
    }

    val outerStartRadial = point(startDeg, outerRadius - cr)
    val outerStartCorner = point(startDeg, outerRadius)
    val outerStartArc = point(startDeg + outerDelta, outerRadius)
    val outerEndCorner = point(endDeg, outerRadius)
    val outerEndRadial = point(endDeg, outerRadius - cr)
    val innerEndRadial = point(endDeg, innerRadius + cr)
    val innerEndCorner = point(endDeg, innerRadius)
    val innerEndArc = point(endDeg - innerDelta, innerRadius)
    val innerStartCorner = point(startDeg, innerRadius)
    val innerStartRadial = point(startDeg, innerRadius + cr)

    path.moveTo(outerStartRadial.x, outerStartRadial.y)
    path.quadraticTo(outerStartCorner.x, outerStartCorner.y, outerStartArc.x, outerStartArc.y)
    path.arcTo(
        rect = Rect(cx - outerRadius, cy - outerRadius, cx + outerRadius, cy + outerRadius),
        startAngleDegrees = startDeg + outerDelta,
        sweepAngleDegrees = sweepDeg - 2f * outerDelta,
        forceMoveTo = false,
    )
    path.quadraticTo(outerEndCorner.x, outerEndCorner.y, outerEndRadial.x, outerEndRadial.y)
    path.lineTo(innerEndRadial.x, innerEndRadial.y)
    path.quadraticTo(innerEndCorner.x, innerEndCorner.y, innerEndArc.x, innerEndArc.y)
    path.arcTo(
        rect = Rect(cx - innerRadius, cy - innerRadius, cx + innerRadius, cy + innerRadius),
        startAngleDegrees = endDeg - innerDelta,
        sweepAngleDegrees = -(sweepDeg - 2f * innerDelta),
        forceMoveTo = false,
    )
    path.quadraticTo(innerStartCorner.x, innerStartCorner.y, innerStartRadial.x, innerStartRadial.y)
    path.close()
    return path
}

@Composable
private fun MarketOverviewCard(
    indicator: GlobalMarket,
    quoteColorReversed: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MixinAppTheme.colors.background,
        border = androidx.compose.foundation.BorderStroke(1.dp, MixinAppTheme.colors.borderPrimary),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            IndicatorMetric(
                title = stringResource(R.string.Global_Market_Cap),
                value = formatSpotVolume(indicator.marketCap),
                change = indicator.marketCapChangePercentage.toBigDecimalOrNull(),
                quoteColorReversed = quoteColorReversed,
                modifier = Modifier.weight(1f),
            )
            IndicatorMetric(
                title = stringResource(R.string.volume_24h),
                value = formatSpotVolume(indicator.volume),
                change = indicator.volumeChangePercentage.toBigDecimalOrNull(),
                quoteColorReversed = quoteColorReversed,
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.End,
            )
        }
    }
}

@Composable
private fun IndicatorMetric(
    title: String,
    value: String,
    change: BigDecimal?,
    quoteColorReversed: Boolean,
    modifier: Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
) {
    val changeColor =
        if (change == null) {
            MixinAppTheme.colors.textAssist
        } else if (change >= BigDecimal.ZERO) {
            if (quoteColorReversed) MixinAppTheme.colors.marketRed else MixinAppTheme.colors.marketGreen
        } else {
            if (quoteColorReversed) MixinAppTheme.colors.marketGreen else MixinAppTheme.colors.marketRed
        }
    Column(
        modifier = modifier,
        horizontalAlignment = horizontalAlignment,
    ) {
        Text(
            text = title,
            color = MixinAppTheme.colors.textAssist,
            fontSize = 14.sp,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = value,
            color = MixinAppTheme.colors.textPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.W500,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = change?.let(::formatPercent) ?: "--",
            color = changeColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.W500,
        )
    }
}

@Composable
private fun BitcoinDominanceCard(indicator: GlobalMarket) {
    val dominance =
        indicator.dominancePercentage
            .toBigDecimalOrNull()
            ?.coerceIn(BigDecimal.ZERO, BigDecimal(100))
    val btcPercentage = dominance?.divide(BigDecimal(100))?.toFloat() ?: 0f
    val otherPercentage = 1f - btcPercentage
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MixinAppTheme.colors.background,
        border = androidx.compose.foundation.BorderStroke(1.dp, MixinAppTheme.colors.borderPrimary),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.Bitcoin_Dominance),
                color = MixinAppTheme.colors.textAssist,
                fontSize = 14.sp,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "${dominance?.numberFormat2() ?: indicator.dominancePercentage}%",
                color = MixinAppTheme.colors.textPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.W500,
            )
            Spacer(modifier = Modifier.height(12.dp))
            MultiColorProgressBar(
                distributions =
                    listOf(
                        AssetDistribution(symbol = "BTC", percentage = btcPercentage, icons = emptyList()),
                        AssetDistribution(symbol = "OTHER", percentage = otherPercentage, icons = emptyList()),
                    ),
                segmentColors =
                    listOf(
                        MixinAppTheme.colors.walletYellow,
                        MixinAppTheme.colors.borderPrimary,
                    ),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                DominanceLegendItem(
                    label = "BTC",
                    percentage = btcPercentage,
                    color = MixinAppTheme.colors.walletYellow,
                    modifier = Modifier.weight(1f),
                )
                DominanceLegendItem(
                    label = stringResource(R.string.OTHER),
                    percentage = otherPercentage,
                    color = MixinAppTheme.colors.borderPrimary,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DominanceLegendItem(
    label: String,
    percentage: Float,
    color: Color,
    modifier: Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(width = 3.dp, height = 9.dp)
                    .background(color, RoundedCornerShape(2.dp)),
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = "$label ${BigDecimal.valueOf(percentage.toDouble() * 100).numberFormat2()}%",
            color = MixinAppTheme.colors.textAssist,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun MarketDisplayDialog(
    current: MarketDisplaySettings,
    showPriceChange: Boolean,
    onDismiss: () -> Unit,
    onApply: (MarketDisplaySettings) -> Unit,
) {
    var pending by remember(current) { mutableStateOf(current) }
    fun applySettings(settings: MarketDisplaySettings) {
        pending = settings
        onApply(settings)
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Spacer(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss,
                        ),
            )
            Surface(
                color = MixinAppTheme.colors.backgroundWindow,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                modifier =
                    Modifier
                        .fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.market_display),
                            color = MixinAppTheme.colors.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_circle_close),
                                contentDescription = stringResource(R.string.Close),
                                tint = Color.Unspecified,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    DisplaySettingRow(
                        title = stringResource(R.string.quote_color),
                        value =
                            stringResource(
                                if (pending.quoteColorReversed) {
                                    R.string.red_up_green_down
                                } else {
                                    R.string.green_up_red_down
                                },
                            ),
                        options =
                            listOf(
                                stringResource(R.string.green_up_red_down) to false,
                                stringResource(R.string.red_up_green_down) to true,
                            ),
                        selectedOption = pending.quoteColorReversed,
                        optionIcon = {
                            if (it) {
                                R.drawable.ic_queto_color_red
                            } else {
                                R.drawable.ic_queto_color_green
                            }
                        },
                        onSelect = {
                            applySettings(pending.copy(quoteColorReversed = it))
                        },
                    )
                    if (showPriceChange) {
                        Spacer(modifier = Modifier.height(8.dp))
                        DisplaySettingRow(
                            title = stringResource(R.string.Price_Change),
                            value = priceChangePeriodLabel(pending.priceChangePeriod),
                            options =
                                listOf(
                                    priceChangePeriodMenuLabel(MarketPriceChangePeriod.TWENTY_FOUR_HOURS) to MarketPriceChangePeriod.TWENTY_FOUR_HOURS,
                                    priceChangePeriodMenuLabel(MarketPriceChangePeriod.SEVEN_DAYS) to MarketPriceChangePeriod.SEVEN_DAYS,
                                ),
                            selectedOption = pending.priceChangePeriod,
                            onSelect = {
                                applySettings(pending.copy(priceChangePeriod = it))
                            },
                        )
                    }
                    Spacer(modifier = Modifier.height(120.dp))
                }
            }
        }
    }
}

@Composable
private fun <T> DisplaySettingRow(
    title: String,
    value: String,
    options: List<Pair<String, T>>,
    selectedOption: T,
    optionIcon: (T) -> Int? = { null },
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MixinAppTheme.colors.background)
                .clickable { expanded = true }
                .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = MixinAppTheme.colors.textPrimary,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier.width(180.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = value,
                    color = MixinAppTheme.colors.textAssist,
                    fontSize = 14.sp,
                    textAlign = TextAlign.End,
                )
                Box {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_gray_right),
                        contentDescription = null,
                        tint = Color.Unspecified,
                        modifier = Modifier.size(16.dp),
                    )
                    DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                    ) {
                        options.forEach { (label, option) ->
                            DropdownMenuItem(
                                onClick = {
                                    onSelect(option)
                                    expanded = false
                                },
                            ) {
                                if (option == selectedOption) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_check_black_24dp),
                                        contentDescription = null,
                                        tint = Color.Unspecified,
                                        modifier = Modifier.size(20.dp),
                                    )
                                } else {
                                    Spacer(modifier = Modifier.size(20.dp))
                                }
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = label,
                                    color = MixinAppTheme.colors.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                optionIcon(option)?.let { icon ->
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Icon(
                                        painter = painterResource(icon),
                                        contentDescription = null,
                                        tint = Color.Unspecified,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun topTabLabel(tab: MarketTopTab): String =
    stringResource(
        when (tab) {
            MarketTopTab.WATCHLIST -> R.string.Watchlist
            MarketTopTab.CRYPTO -> R.string.Crypto
            MarketTopTab.PERPETUAL -> R.string.Perpetual
            MarketTopTab.STOCK -> R.string.market_stock
            MarketTopTab.INDICATOR -> R.string.Indicator
        },
    )

@Composable
private fun subTabLabel(tab: MarketSubTab): String =
    stringResource(
        when (tab) {
            MarketSubTab.FAVORITE -> R.string.Watchlist
            MarketSubTab.TRENDING -> R.string.Trending
            MarketSubTab.STOCKS -> R.string.Stocks
            MarketSubTab.TOP_GAINERS -> R.string.top_gainers
            MarketSubTab.TOP_LOSERS -> R.string.top_losers
            MarketSubTab.ALL -> R.string.All
            MarketSubTab.CRYPTO -> R.string.Crypto
            MarketSubTab.PERPETUAL -> R.string.Perpetual
            MarketSubTab.INDICES -> R.string.perps_category_indices
            MarketSubTab.COMMODITIES -> R.string.perps_category_commodities
            MarketSubTab.FOREX -> R.string.perps_category_forex
            MarketSubTab.MEME -> R.string.perps_category_meme
        },
    )

@Composable
private fun priceChangePeriodLabel(period: MarketPriceChangePeriod): String =
    when (period) {
        MarketPriceChangePeriod.TWENTY_FOUR_HOURS -> stringResource(R.string.hours_count_short, 24)
        MarketPriceChangePeriod.SEVEN_DAYS -> stringResource(R.string.days_count_short, 7)
    }

@Composable
private fun priceChangePeriodMenuLabel(period: MarketPriceChangePeriod): String =
    when (period) {
        MarketPriceChangePeriod.TWENTY_FOUR_HOURS -> stringResource(R.string.hours_count_long, 24)
        MarketPriceChangePeriod.SEVEN_DAYS -> stringResource(R.string.days_count_long, 7)
    }

private fun formatPercent(change: BigDecimal): String {
    val prefix = if (change > BigDecimal.ZERO) "+" else ""
    return "$prefix${change.numberFormat2()}%"
}
