package one.mixin.android.ui.wallet

import one.mixin.android.Constants
import one.mixin.android.util.assetListComparator
import one.mixin.android.util.sortAssetSearchResults
import one.mixin.android.vo.safe.TokenItem
import java.math.BigDecimal

private val tokenItemDefaultComparator =
    assetListComparator<TokenItem>(
        balance = { it.balance.toBigDecimalOrNull() ?: BigDecimal.ZERO },
        price = { it.priceUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO },
        level = { it.level },
        name = { it.name },
        chainName = { it.chainName.orEmpty() },
    )

fun sortQueryAsset(
    query: String,
    localAssets: List<TokenItem>?,
    remoteAssets: List<TokenItem>,
): List<TokenItem> {
    val remoteIds = remoteAssets.mapTo(HashSet()) { it.assetId }
    val localOnly = localAssets.orEmpty()
        .filterNot { it.assetId in remoteIds }
        .sortedWith(tokenItemDefaultComparator)
    return (remoteAssets + localOnly)
        .filter {
            it.primitiveAssetId.isNullOrEmpty() &&
                ((it.level ?: Constants.AssetLevel.VERIFIED) >= Constants.AssetLevel.UNKNOWN || it.hidden != true)
        }
        .sortAssetSearchResults(
            balance = { it.balance.toBigDecimalOrNull() ?: BigDecimal.ZERO },
            price = { it.priceUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO },
            level = { it.level },
            name = { it.name },
            chainName = { it.chainName.orEmpty() },
        )
}
