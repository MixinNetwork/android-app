package one.mixin.android.web3.swap

import one.mixin.android.Constants
import one.mixin.android.api.response.web3.SwapToken
import one.mixin.android.db.web3.vo.isWeb3TransferSupported
import one.mixin.android.util.TronTokenType
import one.mixin.android.util.resolveTronTokenType

internal fun isSwapSearchChainAvailable(
    chainId: String,
    addressChainIds: Set<String>,
): Boolean =
    chainId in addressChainIds ||
        (chainId in Constants.Web3EvmChainIds &&
            Constants.ChainId.ETHEREUM_CHAIN_ID in addressChainIds)

internal fun SwapToken.isWeb3SwapSupported(): Boolean =
    if (chain.chainId == Constants.ChainId.TRON_CHAIN_ID) {
        val type = resolveTronTokenType(assetId, chain.chainId, address)
        type == TronTokenType.NATIVE_TRX || type == TronTokenType.TRC20
    } else {
        isWeb3TransferSupported(chain.chainId)
    }

/** TRON tokens additionally need a wallet with a TRON address, null [addressChainIds] means the wallet has none. */
internal fun SwapToken.isWeb3SwapAvailable(addressChainIds: Set<String>?): Boolean =
    isWeb3SwapSupported() &&
        (chain.chainId != Constants.ChainId.TRON_CHAIN_ID ||
            Constants.ChainId.TRON_CHAIN_ID in addressChainIds.orEmpty())

internal fun filterSwapTokensByWalletChains(
    tokens: List<SwapToken>,
    addressChainIds: Set<String>?,
    inMixin: Boolean,
): List<SwapToken> =
    tokens.filter { token ->
        inMixin ||
            (token.isWeb3SwapAvailable(addressChainIds) &&
                (addressChainIds == null || isSwapSearchChainAvailable(token.chain.chainId, addressChainIds)))
    }

internal fun mergeSwapTokenSearchResults(
    localMatches: List<SwapToken>,
    remoteMatches: List<SwapToken>,
): List<SwapToken> =
    (remoteMatches + localMatches).distinctBy { it.chain.chainId to it.assetId }
