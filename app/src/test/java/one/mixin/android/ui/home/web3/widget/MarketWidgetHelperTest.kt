package one.mixin.android.ui.home.web3.widget

import kotlinx.coroutines.runBlocking
import one.mixin.android.R
import one.mixin.android.vo.market.MarketItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class MarketWidgetHelperTest {
    @Test
    fun resolveMarketQuoteColorRes_honorsDefaultAndReversedPreferences() {
        assertEquals(R.color.wallet_green, resolveMarketQuoteColorRes(BigDecimal("3.25"), quoteColorReversed = false))
        assertEquals(R.color.wallet_green, resolveMarketQuoteColorRes(BigDecimal.ZERO, quoteColorReversed = false))
        assertEquals(R.color.wallet_pink, resolveMarketQuoteColorRes(BigDecimal("-0.01"), quoteColorReversed = false))

        assertEquals(R.color.wallet_pink, resolveMarketQuoteColorRes(BigDecimal("3.25"), quoteColorReversed = true))
        assertEquals(R.color.wallet_pink, resolveMarketQuoteColorRes(BigDecimal("0.00"), quoteColorReversed = true))
        assertEquals(R.color.wallet_green, resolveMarketQuoteColorRes(BigDecimal("-0.01"), quoteColorReversed = true))
    }

    @Test
    fun resolveWatchlistLayoutMode_mapsWidgetWidthBreakpoints() {
        assertEquals(WatchlistWidgetLayoutMode.FULL, resolveWatchlistLayoutMode(0))
        assertEquals(WatchlistWidgetLayoutMode.FULL, resolveWatchlistLayoutMode(-10))
        assertEquals(WatchlistWidgetLayoutMode.COMPACT, resolveWatchlistLayoutMode(110))
        assertEquals(WatchlistWidgetLayoutMode.COMPACT, resolveWatchlistLayoutMode(209))
        assertEquals(WatchlistWidgetLayoutMode.MEDIUM, resolveWatchlistLayoutMode(210))
        assertEquals(WatchlistWidgetLayoutMode.MEDIUM, resolveWatchlistLayoutMode(279))
        assertEquals(WatchlistWidgetLayoutMode.FULL, resolveWatchlistLayoutMode(280))
        assertEquals(WatchlistWidgetLayoutMode.FULL, resolveWatchlistLayoutMode(360))
    }

    @Test
    fun parseWatchlistLayoutMode_defaultsToFullForUnknownValues() {
        assertEquals(WatchlistWidgetLayoutMode.COMPACT, parseWatchlistLayoutMode("COMPACT"))
        assertEquals(WatchlistWidgetLayoutMode.MEDIUM, parseWatchlistLayoutMode("MEDIUM"))
        assertEquals(WatchlistWidgetLayoutMode.FULL, parseWatchlistLayoutMode("FULL"))
        assertEquals(WatchlistWidgetLayoutMode.FULL, parseWatchlistLayoutMode(null))
        assertEquals(WatchlistWidgetLayoutMode.FULL, parseWatchlistLayoutMode("INVALID"))
    }

    @Test
    fun formatSinglePriceWidgetTitle_preservesLocalizedLabels() {
        assertEquals("BTC Price", formatSinglePriceWidgetTitle("BTC", "Price"))
        assertEquals("ETH 价格", formatSinglePriceWidgetTitle("ETH", "价格"))
        assertEquals("SOL 가격", formatSinglePriceWidgetTitle("SOL", "가격"))
    }

    @Test
    fun resolveMarketItemForWidgetClick_prefersFreshLocalState() =
        runBlocking {
            val localItem = marketItem(coinId = "bitcoin", isFavored = false)
            var fetchCalls = 0

            val resolved =
                resolveMarketItemForWidgetClick(
                    coinId = "bitcoin",
                    findLocalByCoinId = { localItem },
                    fetchByCoinId = {
                        fetchCalls += 1
                        marketItem(coinId = "bitcoin", isFavored = true)
                    },
                )

            assertEquals(localItem, resolved)
            assertEquals(0, fetchCalls)
        }

    @Test
    fun resolveMarketItemForWidgetClick_fetchesWhenUncachedAndRequeriesLocalFavoriteState() =
        runBlocking {
            var localItem: MarketItem? = null
            val fetchedItem = marketItem(coinId = "solana", isFavored = null)

            val resolved =
                resolveMarketItemForWidgetClick(
                    coinId = "solana",
                    findLocalByCoinId = { localItem },
                    fetchByCoinId = {
                        localItem = marketItem(coinId = "solana", isFavored = true)
                        fetchedItem
                    },
                )

            assertEquals(true, resolved?.isFavored)
            assertEquals("solana", resolved?.coinId)
        }

    @Test
    fun resolveMarketItemForWidgetClick_returnsNullWhenLocalAndRemoteMiss() =
        runBlocking {
            val resolved =
                resolveMarketItemForWidgetClick(
                    coinId = "unknown",
                    findLocalByCoinId = { null },
                    fetchByCoinId = { null },
                )

            assertNull(resolved)
        }

    private fun marketItem(
        coinId: String,
        isFavored: Boolean?,
    ): MarketItem =
        MarketItem(
            coinId = coinId,
            name = coinId.replaceFirstChar(Char::uppercaseChar),
            symbol = coinId.take(3).uppercase(),
            iconUrl = "",
            currentPrice = "100",
            marketCap = "1000",
            marketCapRank = "1",
            totalVolume = "500",
            high24h = "110",
            low24h = "90",
            priceChange24h = "5",
            priceChangePercentage1H = "0.5",
            priceChangePercentage24H = "5.0",
            priceChangePercentage7D = "10.0",
            priceChangePercentage30D = "20.0",
            marketCapChange24h = "50",
            marketCapChangePercentage24h = "5.0",
            circulatingSupply = "10",
            totalSupply = "10",
            maxSupply = "10",
            ath = "120",
            athChangePercentage = "-10",
            athDate = "",
            atl = "10",
            atlChangePercentage = "900",
            atlDate = "",
            assetIds = emptyList(),
            sparklineIn7d = "",
            sparklineIn24 = "",
            isFavored = isFavored,
        )
}
