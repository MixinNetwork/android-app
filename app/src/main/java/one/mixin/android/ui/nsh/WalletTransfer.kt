package one.mixin.android.ui.nsh

import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import one.mixin.android.Constants
import one.mixin.android.db.web3.vo.toWeb3Wallet
import one.mixin.android.repository.Web3Repository
import one.mixin.android.ui.address.TransferDestinationInputFragment
import one.mixin.android.ui.nsh.WalletHost.WalletSession
import one.mixin.android.ui.wallet.InputFragment
import one.mixin.android.ui.wallet.WalletActivity

@Serializable
private class BalanceRequest(val assetId: String)

@Serializable
internal class TransferRequest(val assetId: String, val destination: String, val amount: String) {
    fun validate(precision: Int) {
        require(destination.matches(evmAddress) && destination != ZERO_ADDRESS)
        require(amount.matches(Regex("[0-9]+(\\.[0-9]+)?")))
        val value = amount.toBigDecimal()
        require(value.signum() > 0 && value.scale() <= precision)
    }
}

internal fun WalletHost.installTransfers(activity: NshActivity, repo: Web3Repository) {
    handle<BalanceRequest>("wallet.getBalance") { request, session ->
        val token = withContext(Dispatchers.IO) {
            repo.web3TokenItemById(session.owner.wallet, request.assetId)
        }
        token?.balance?.toBigDecimal()?.stripTrailingZeros()?.toPlainString() ?: "0"
    }
    handle<TransferRequest>("wallet.openTransfer") { request, session ->
        activity.openTransfer(request, session, repo)
    }
}

private suspend fun NshActivity.openTransfer(request: TransferRequest, session: WalletSession, repo: Web3Repository): Map<String, Boolean> {
    val owner = session.owner
    val (token, wallet, gas) = withContext(Dispatchers.IO) {
        val token = requireNotNull(repo.web3TokenItemById(owner.wallet, request.assetId))
        require(token.walletId == owner.wallet && token.assetId == request.assetId && token.chainId in Constants.Web3EvmChainIds)
        request.validate(token.precision)
        val wallet = requireNotNull(repo.findWalletById(owner.wallet))
        val gas = requireNotNull(repo.getTokenByWalletAndAssetId(owner.wallet, token.chainId))
        require(gas.assetId == token.chainId && gas.walletId == owner.wallet)
        Triple(token, wallet, gas)
    }
    session.checkSelected()
    startActivity(Intent(this, WalletActivity::class.java).apply {
        putExtra(WalletActivity.DESTINATION, WalletActivity.Destination.Input)
        putExtra(InputFragment.ARGS_FROM_ADDRESS, owner.address)
        putExtra(InputFragment.ARGS_TO_ADDRESS, request.destination)
        putExtra(InputFragment.ARGS_WEB3_TOKEN, token)
        putExtra(InputFragment.ARGS_WEB3_CHAIN_TOKEN, gas)
        putExtra(InputFragment.ARGS_WEB3_AMOUNT, request.amount)
        putExtra(TransferDestinationInputFragment.ARGS_WALLET, wallet.toWeb3Wallet())
    })
    return mapOf("opened" to true)
}
