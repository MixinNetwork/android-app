package one.mixin.android.util

import one.mixin.android.Constants
import one.mixin.android.crypto.TronKeyGenerator

enum class TronTokenType {
    NATIVE_TRX,
    TRC10,
    TRC20,
}

fun resolveTronTokenType(
    assetId: String?,
    chainId: String?,
    assetKey: String?,
): TronTokenType? {
    if (chainId != Constants.ChainId.TRON_CHAIN_ID) return null
    if (assetId == Constants.ChainId.TRON_CHAIN_ID) return TronTokenType.NATIVE_TRX
    if (assetKey.isNullOrBlank()) return null
    if (assetKey.all { it in '0'..'9' }) return TronTokenType.TRC10
    if (TronKeyGenerator.isAddressValid(assetKey)) return TronTokenType.TRC20
    return null
}

private val chainNetworks by lazy {
    mapOf(
        Constants.ChainId.PEARL_CHAIN_ID to "Pearl",
        Constants.ChainId.Litecoin to "Litecoin",
        Constants.ChainId.ETHEREUM_CHAIN_ID to "ERC-20",
        Constants.ChainId.BinanceBeaconChain to "BEP-2",
        Constants.ChainId.BinanceSmartChain to "BEP-20",
        Constants.ChainId.EOS_CHAIN_ID to "Vaulta",
        Constants.ChainId.Polygon to "Polygon",
        Constants.ChainId.Solana to "Solana",
        Constants.ChainId.Base to "Base",
        Constants.ChainId.LIGHTNING_NETWORK_CHAIN_ID to "Lightning",
        Constants.ChainId.Optimism to "Optimism",
        Constants.ChainId.Arbitrum to "Arbitrum",
        Constants.ChainId.HyperEVM to "HyperEVM",
        Constants.ChainId.XLayer to "X Layer",
        Constants.ChainId.Robinhood to "Robinhood",
        Constants.ChainId.Arc to "Arc",
    )
}

private val bepChains by lazy {
    arrayOf(
        Constants.ChainId.BinanceBeaconChain,
        Constants.ChainId.BinanceSmartChain,
    )
}

fun getChainNetwork(
    assetId: String,
    chainId: String,
    assetKey: String?,
): String? {
    if (chainId == Constants.ChainId.MixinVirtualMachine) {
        return "MVM"
    } else if (chainId == Constants.ChainId.PEARL_CHAIN_ID) {
        return "Pearl"
    } else if (chainId == Constants.ChainId.Base) {
        return "Base"
    } else if (chainId == Constants.ChainId.Arbitrum) {
        return "Arbitrum"
    } else if (chainId == Constants.ChainId.Optimism) {
        return "Optimism"
    } else if (chainId == Constants.ChainId.XLayer) {
        return "X Layer"
    } else if (chainId == Constants.ChainId.Robinhood) {
        return "Robinhood"
    } else if (chainId == Constants.ChainId.Arc) {
        return "Arc"
    }

    if (assetId == chainId && !bepChains.contains(chainId) && assetId != Constants.ChainId.LIGHTNING_NETWORK_CHAIN_ID) return null

    if (chainId == Constants.ChainId.TRON_CHAIN_ID) {
        return when (resolveTronTokenType(assetId, chainId, assetKey)) {
            TronTokenType.TRC10 -> "TRC-10"
            TronTokenType.TRC20 -> "TRC-20"
            TronTokenType.NATIVE_TRX, null -> null
        }
    }
    return chainNetworks[chainId]
}

private val chainNames by lazy {
    mapOf(
        Constants.ChainId.PEARL_CHAIN_ID to "Pearl",
        Constants.ChainId.Litecoin to "Litecoin",
        Constants.ChainId.ETHEREUM_CHAIN_ID to "Ethereum (ERC-20)",
        Constants.ChainId.BinanceBeaconChain to "BNB Beacon Chain (BEP-2)",
        Constants.ChainId.BitShares to "BitShares",
        Constants.ChainId.BinanceSmartChain to "BNB Smart Chain (BEP-20)",
        Constants.ChainId.LIGHTNING_NETWORK_CHAIN_ID to "Lightning",
        Constants.ChainId.XLayer to "X Layer",
        Constants.ChainId.Robinhood to "Robinhood",
        Constants.ChainId.Arc to "Arc",
    )
}

fun getChainName(
    chainId: String?,
    chainName: String?,
    assetKey: String?,
    assetId: String? = null,
): String? {
    if (chainId == Constants.ChainId.TRON_CHAIN_ID) {
        return when (resolveTronTokenType(assetId, chainId, assetKey)) {
            TronTokenType.NATIVE_TRX -> chainName ?: "TRON"
            TronTokenType.TRC10 -> "TRON (TRC-10)"
            TronTokenType.TRC20 -> "TRON (TRC-20)"
            null -> chainName ?: "TRON"
        }
    }
    return chainNames[chainId] ?: chainName
}
