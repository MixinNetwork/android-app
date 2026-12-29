package one.mixin.android.ui.wallet

import one.mixin.android.Constants
import one.mixin.android.vo.safe.TokenItem
import org.junit.Assert.assertEquals
import org.junit.Test

class SortQueryAssetTest {
    @Test
    fun searchMergesRemoteAndLocalInOrderWithLocalBalances() {
        val remoteA = tokenItem(assetId = "A", symbol = "USDA", name = "Remote A", priceUsd = "1", level = 10)
        val remoteB = tokenItem(assetId = "B", symbol = "USDB", name = "Remote B", priceUsd = "2", level = 10)
        val remoteC = tokenItem(assetId = "C", symbol = "USDC", name = "Remote C", priceUsd = "3", level = 12)
        val localC = tokenItem(assetId = "C", symbol = "USDC", name = "Local C", balance = "10", priceUsd = "3", level = 11)
        val localB = tokenItem(assetId = "B", symbol = "USDB", name = "Local B", balance = "5", priceUsd = "2", level = 10)
        val localD = tokenItem(assetId = "D", symbol = "USDD", name = "Local D", balance = "20", priceUsd = "1", level = 12)

        val result = sortQueryAsset(
            query = "usd",
            localAssets = listOf(localC, localB, localD),
            remoteAssets = listOf(remoteA, remoteB, remoteC),
        )

        assertEquals(listOf("A", "B", "C", "D"), result.map { it.assetId })
        assertEquals(listOf("Remote A", "Remote B", "Remote C", "Local D"), result.map { it.name })
        assertEquals(listOf("0", "5", "10", "20"), result.map { it.balance })
    }

    @Test
    fun localOnlySearchUsesDefaultListOrder() {
        val localValued = tokenItem(assetId = "local-valued", symbol = "USDT", name = "Tether", balance = "20", priceUsd = "1", level = 11)
        val localUnvaluedHigh = tokenItem(assetId = "local-unvalued-high", symbol = "USDX", name = "Zebra", priceUsd = "1", level = 12)
        val localUnvaluedLow = tokenItem(assetId = "local-unvalued-low", symbol = "USDY", name = "Alpha", priceUsd = "1", level = 10)

        val result = sortQueryAsset(
            query = "usd",
            localAssets = listOf(localUnvaluedLow, localUnvaluedHigh, localValued),
            remoteAssets = emptyList(),
        )

        assertEquals(
            listOf("local-valued", "local-unvalued-high", "local-unvalued-low"),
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
