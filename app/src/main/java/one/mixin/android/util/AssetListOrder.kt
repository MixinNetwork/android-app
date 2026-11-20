package one.mixin.android.util

import one.mixin.android.Constants
import java.math.BigDecimal

fun <T> assetListComparator(
    balance: (T) -> BigDecimal,
    price: (T) -> BigDecimal,
    level: (T) -> Int?,
    name: (T) -> String,
    chainName: (T) -> String,
): Comparator<T> =
    compareByDescending<T> { balance(it) * price(it) }
        .thenByDescending { level(it) ?: Constants.AssetLevel.UNKNOWN }
        .thenByDescending(balance)
        .thenByDescending(price)
        .thenBy(name)
        .thenBy(chainName)

fun <T> List<T>.sortAssetSearchResults(
    balance: (T) -> BigDecimal,
    price: (T) -> BigDecimal,
    level: (T) -> Int?,
    name: (T) -> String,
    chainName: (T) -> String,
): List<T> {
    val (valued, unvalued) = partition { (balance(it) * price(it)).signum() > 0 }
    return valued.sortedWith(
        assetListComparator(
            balance = balance,
            price = price,
            level = level,
            name = name,
            chainName = chainName,
        ),
    ) + unvalued
}
