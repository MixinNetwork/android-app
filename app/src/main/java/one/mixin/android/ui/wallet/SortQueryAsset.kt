package one.mixin.android.ui.wallet

import one.mixin.android.Constants
import one.mixin.android.util.assetListComparator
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
    val localById = localAssets.orEmpty().associateBy { it.assetId }
    val mergedRemote = remoteAssets
        .distinctBy { it.assetId }
        .map { remote ->
            val local = localById[remote.assetId]
            if (local != null) {
                remote.copy(
                    balance = local.balance,
                    hidden = remote.hidden ?: local.hidden,
                    level = remote.level ?: local.level,
                )
            } else {
                remote
            }
        }
    val remoteIds = mergedRemote.mapTo(HashSet()) { it.assetId }
    val localOnly = localAssets.orEmpty()
        .filterNot { it.assetId in remoteIds }
        .distinctBy { it.assetId }
        .sortedWith(tokenItemDefaultComparator)
    return (mergedRemote + localOnly)
        .filter {
            it.primitiveAssetId.isNullOrEmpty() &&
                ((it.level ?: Constants.AssetLevel.VERIFIED) >= Constants.AssetLevel.UNKNOWN || it.hidden != true)
        }
}
