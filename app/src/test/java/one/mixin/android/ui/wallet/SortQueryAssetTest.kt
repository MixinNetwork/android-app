package one.mixin.android.ui.wallet

import one.mixin.android.Constants
import one.mixin.android.vo.safe.TokenItem
import org.junit.Assert.assertEquals
import org.junit.Test

class SortQueryAssetTest {
    @Test
    fun searchPrioritizesValuedTokensAndPreservesRemoteOrderForRemaining() {
        val remoteFirst = tokenItem(assetId = "remote-1", symbol = "USDC", name = "USD Coin", priceUsd = "1", level = 10)
        val remoteSecondValued = tokenItem(assetId = "remote-2", symbol = "USDC", name = "USD Coin Base", balance = "5", priceUsd = "1", level = 10)
        val remoteThirdHigherLevel = tokenItem(assetId = "remote-3", symbol = "USD", name = "Alpha USD", priceUsd = "10", level = 12)
        val localValued = tokenItem(assetId = "local-valued", symbol = "USDT", name = "Tether", balance = "20", priceUsd = "1", level = 11)
        val localUnvaluedHigh = tokenItem(assetId = "local-unvalued-high", symbol = "USDX", name = "Zebra", priceUsd = "1", level = 12)
        val localUnvaluedLow = tokenItem(assetId = "local-unvalued-low", symbol = "USDY", name = "Alpha", priceUsd = "1", level = 10)

        val result = sortQueryAsset(
            query = "usd",
            localAssets = listOf(localUnvaluedLow, localValued, localUnvaluedHigh),
            remoteAssets = listOf(remoteFirst, remoteSecondValued, remoteThirdHigherLevel),
        )

        assertEquals(
            listOf(
                "local-valued",
                "remote-2",
                "remote-1",
                "remote-3",
                "local-unvalued-high",
                "local-unvalued-low",
            ),
            result.map { it.assetId },
        )
    }

    @Test
    fun searchFiltersHiddenLowLevelAndPrimitiveAssets() {
        val hiddenSpam = tokenItem(assetId = "spam", symbol = "USD", name = "Spam", hidden = true, level = Constants.AssetLevel.SPAM)
        val visibleSpam = tokenItem(assetId = "visible-spam", symbol = "USD", name = "Visible Spam", hidden = false, level = Constants.AssetLevel.SPAM)
        val hiddenNormal = tokenItem(assetId = "hidden-normal", symbol = "USD", name = "Hidden Normal", hidden = true, level = Constants.AssetLevel.UNKNOWN)
        val primitive = tokenItem(assetId = "primitive", symbol = "USD", name = "Primitive", primitiveAssetId = "base")

        val result = sortQueryAsset(
            query = "usd",
            localAssets = listOf(hiddenSpam, visibleSpam),
            remoteAssets = listOf(hiddenNormal, primitive),
        )

        assertEquals(listOf("hidden-normal", "visible-spam"), result.map { it.assetId })
    }

    private fun tokenItem(
        assetId: String,
        symbol: String,
        name: String,
        balance: String = "0",
        priceUsd: String = "0",
        hidden: Boolean? = false,
        level: Int? = Constants.AssetLevel.VERIFIED,
        primitiveAssetId: String? = null,
    ) =
        TokenItem(
            assetId = assetId,
            symbol = symbol,
            name = name,
            iconUrl = "",
            balance = balance,
            priceBtc = "0",
            priceUsd = priceUsd,
            chainId = "chain",
            changeUsd = "0",
            changeBtc = "0",
            hidden = hidden,
            confirmations = 1,
            chainIconUrl = null,
            chainSymbol = "CH",
            chainName = "Chain",
            assetKey = null,
            dust = null,
            withdrawalMemoPossibility = null,
            collectionHash = null,
            precision = 8,
            primitiveAssetId = primitiveAssetId,
            level = level,
        )
}
