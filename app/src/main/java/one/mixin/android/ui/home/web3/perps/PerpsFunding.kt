package one.mixin.android.ui.home.web3.perps

import android.content.Intent
import one.mixin.android.Constants
import one.mixin.android.db.web3.vo.toWeb3Wallet
import one.mixin.android.repository.Web3Repository
import one.mixin.android.ui.address.TransferDestinationInputFragment
import one.mixin.android.ui.home.web3.trade.SwapActivity
import one.mixin.android.ui.wallet.InputFragment
import one.mixin.android.ui.wallet.WalletActivity
import one.mixin.android.ui.web.WebActivity
import one.mixin.android.web3.js.Web3Signer

private const val USDC = "d2d80f2c-0ac5-3d8c-82c2-e0a1aa25f928"
private const val BRIDGE = "0x2df1c51e09aecf9cacb7bc98cb1742757f163df7"

internal suspend fun NshPerpsActivity.fund(
    swap: Boolean,
    request: Map<*, *>,
    owner: Owner,
    network: String,
    repo: Web3Repository,
    checkCurrent: suspend () -> Unit,
): Fields {
    require(request["asset"] == "USDC")
    val amount = if (swap && request["amount"] == null) null else request.str("amount").usdc()
    if (swap) require(request["direction"] in setOf("in", "out"))
    if (network == "testnet") {
        if (swap) return mapOf("opened" to false)
        checkCurrent()
        WebActivity.show(this, "https://hyperliquid.gitbook.io/hyperliquid-docs/onboarding/testnet-faucet", null)
        return mapOf("opened" to true)
    }
    val token = repo.getTokenByWalletAndAssetId(owner.wallet, USDC)
    val chain = Constants.ChainId.Arbitrum
    val wallet = requireNotNull(repo.findWalletById(owner.wallet))
    val gas = repo.getTokenByWalletAndAssetId(owner.wallet, chain)
    if (!swap) require(requireNotNull(amount).toBigDecimal() >= 5.toBigDecimal())
    val exchange = swap || token == null || token.balance.toBigDecimal() < requireNotNull(amount).toBigDecimal()
    if (Web3Signer.currentWalletIdSnapshot() != owner.wallet ||
        !Web3Signer.addressByChainId(chain).equals(owner.address, true)
    ) fail("STALE_SESSION", "Select the embedded wallet first")
    checkCurrent()
    if (exchange) {
        val sell = swap && request["direction"] == "out"
        SwapActivity.show(this, input = if (sell) USDC else null, output = if (sell) null else USDC,
            inMixin = false, walletId = owner.wallet)
    } else {
        require(token.chainId == chain && token.walletId == owner.wallet && token.assetId == USDC)
        require(gas != null && gas.assetId == chain && gas.walletId == owner.wallet)
        startActivity(Intent(this, WalletActivity::class.java).apply {
            putExtra(WalletActivity.DESTINATION, WalletActivity.Destination.Input)
            putExtra(InputFragment.ARGS_FROM_ADDRESS, owner.address)
            putExtra(InputFragment.ARGS_TO_ADDRESS, BRIDGE)
            putExtra(InputFragment.ARGS_WEB3_TOKEN, token)
            putExtra(InputFragment.ARGS_WEB3_CHAIN_TOKEN, gas)
            putExtra(InputFragment.ARGS_WEB3_AMOUNT, amount)
            putExtra(TransferDestinationInputFragment.ARGS_WALLET, wallet.toWeb3Wallet())
        })
    }
    return mapOf("opened" to true)
}
