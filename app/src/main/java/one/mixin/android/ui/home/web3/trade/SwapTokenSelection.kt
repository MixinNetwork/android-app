package one.mixin.android.ui.home.web3.trade

import com.google.gson.JsonParseException
import com.google.gson.reflect.TypeToken
import one.mixin.android.Constants
import one.mixin.android.api.response.web3.SwapChain
import one.mixin.android.api.response.web3.SwapToken
import one.mixin.android.db.web3.vo.isWeb3SwapSupported
import one.mixin.android.util.GsonHelper
import timber.log.Timber

internal data class SwapTokenPair(
    val from: SwapToken?,
    val to: SwapToken?,
)

internal fun parseSavedSwapTokens(json: String?): List<SwapToken?> {
    if (json == null) return emptyList()
    val tokens: List<SwapToken?>? = try {
        GsonHelper.customGson.fromJson(json, object : TypeToken<List<SwapToken?>>() {}.type)
    } catch (e: JsonParseException) {
        Timber.e(e)
        null
    }
    return tokens.orEmpty().map { token -> token?.takeUnless { (it.assetId as String?).isNullOrBlank() } }
}

internal fun resolveSavedSwapToken(
    saved: SwapToken,
    local: SwapToken?,
    walletId: String?,
    inMixin: Boolean,
): SwapToken? {
    // Gson can leave non-null Kotlin fields null when the saved JSON is old or incomplete.
    val chain: SwapChain? = saved.chain
    val isComplete = listOf<Any?>(
        saved.address, saved.name, saved.symbol, saved.icon,
        chain?.chainId, chain?.name, chain?.symbol, chain?.icon,
    ).all { it != null }
    val token = local ?: saved.takeIf { isComplete }?.copy(
        walletId = walletId.takeUnless { inMixin },
        balance = null,
        isWeb3 = !inMixin,
    )
    return token?.takeIf { inMixin || isWeb3SwapSupported(it.chain.chainId) }
}

internal fun resolveDefaultWeb3SwapTokenPair(
    tokens: List<SwapToken>,
    fromToken: SwapToken?,
    toToken: SwapToken?,
): SwapTokenPair {
    if (tokens.isEmpty()) return SwapTokenPair(fromToken, toToken)
    val resolvedFrom = fromToken ?: tokens[0]
    val resolvedTo = if (toToken == null || toToken.getUnique() == resolvedFrom.getUnique()) {
        tokens.firstOrNull { token -> token.assetId != resolvedFrom.assetId }
            ?: tokens.getOrNull(1)
            ?: tokens[0]
    } else {
        toToken
    }
    return SwapTokenPair(resolvedFrom, resolvedTo)
}

internal fun resolveDuplicateSwapTokenPair(
    tokens: List<SwapToken>,
    fromToken: SwapToken?,
    toToken: SwapToken?,
    keepToToken: Boolean,
): SwapTokenPair {
    if (fromToken?.getUnique() != toToken?.getUnique()) {
        return SwapTokenPair(fromToken, toToken)
    }

    val fallback = tokens.firstOrNull { t ->
        t.getUnique() != fromToken?.getUnique() && t.getUnique() in Constants.usdIds
    } ?: tokens.firstOrNull { t ->
        t.getUnique() != fromToken?.getUnique()
    }

    return if (keepToToken) {
        SwapTokenPair(fallback, toToken)
    } else {
        SwapTokenPair(fromToken, fallback)
    }
}
