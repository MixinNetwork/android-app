package one.mixin.android.ui.home.web3

import android.annotation.SuppressLint
import android.app.Dialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.View.GONE
import android.view.View.VISIBLE
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.api.request.web3.EstimateFeeRequest
import one.mixin.android.api.response.web3.SwapResponse
import one.mixin.android.api.response.web3.SwapToken
import one.mixin.android.databinding.FragmentBottomSheetBinding
import one.mixin.android.db.web3.vo.Web3TokenFeeItem
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.db.web3.vo.buildTransaction
import one.mixin.android.db.web3.vo.getChainFromName
import one.mixin.android.db.web3.vo.isTransferSupported
import one.mixin.android.db.web3.vo.isWeb3SwapSupported
import one.mixin.android.extension.dpToPx
import one.mixin.android.extension.getParcelableCompat
import one.mixin.android.extension.isNightMode
import one.mixin.android.tip.wc.internal.Chain
import one.mixin.android.tip.wc.internal.TipGas
import one.mixin.android.tip.wc.internal.WCEthereumTransaction
import one.mixin.android.tip.wc.internal.buildTipGas
import one.mixin.android.ui.wallet.SwapTransferBottomSheetDialogFragment
import one.mixin.android.ui.wallet.hasEnoughTrx
import one.mixin.android.ui.wallet.tronSpendAmount
import one.mixin.android.ui.wallet.transfer.TransferWeb3BalanceErrorBottomSheetDialogFragment
import one.mixin.android.util.ErrorHandler
import one.mixin.android.util.SystemUIManager
import one.mixin.android.util.viewBinding
import one.mixin.android.widget.AdaptiveBottomSheetDialog
import one.mixin.android.web3.Rpc
import one.mixin.android.web3.SOLANA_RENT_EXEMPTION
import one.mixin.android.web3.SOLANA_TOKEN_ACCOUNT_RENT_EXEMPTION
import one.mixin.android.web3.SolanaRecipientAccountState
import one.mixin.android.web3.isNativeSolAsset
import one.mixin.android.web3.js.JsSignMessage
import one.mixin.android.web3.js.Web3Signer
import one.mixin.android.web3.solanaRecipientAccountState
import one.mixin.android.web3.solanaTransferAmountRange
import org.sol4kt.VersionedTransactionCompat
import org.web3j.utils.Convert
import org.web3j.utils.Numeric
import timber.log.Timber
import java.math.BigDecimal
import javax.inject.Inject

internal fun resolveGasCheckSwapSenderAddress(
    chainId: String,
    solanaAddress: String,
    evmAddress: String,
    tronAddress: String,
): String = when (chainId) {
    Constants.ChainId.SOLANA_CHAIN_ID -> solanaAddress
    Constants.ChainId.TRON_CHAIN_ID -> tronAddress
    else -> evmAddress
}

@AndroidEntryPoint
class GasCheckBottomSheetDialogFragment : BottomSheetDialogFragment() {
    companion object {
        const val TAG = "GasCheckBottomSheetDialogFragment"
        private const val ARGS_MESSAGE = "args_message"
        private const val ARGS_URL = "args_url"
        private const val ARGS_TITLE = "args_title"
        private const val ARGS_AMOUNT = "args_amount"
        private const val ARGS_TOKEN = "args_token"
        private const val ARGS_CHAIN_TOKEN = "args_chain_token"
        private const val ARGS_TO_ADDRESS = "args_to_address"

        fun newInstance(
            jsSignMessage: JsSignMessage,
            url: String?,
            title: String?,
            amount: String? = null,
            token: Web3TokenItem? = null,
            chainToken: Web3TokenItem? = null,
            toAddress: String? = null,
        ) = GasCheckBottomSheetDialogFragment().apply {
            arguments = Bundle().apply {
                putParcelable(ARGS_MESSAGE, jsSignMessage)
                putString(ARGS_URL, url)
                putString(ARGS_TITLE, title)
                amount?.let { putString(ARGS_AMOUNT, it) }
                token?.let { putParcelable(ARGS_TOKEN, it) }
                chainToken?.let { putParcelable(ARGS_CHAIN_TOKEN, it) }
                toAddress?.let { putString(ARGS_TO_ADDRESS, it) }
            }
        }

        private const val ARGS_SWAP_RESULT = "args_result"
        private const val ARGS_FROM = "args_from"
        private const val ARGS_TO = "args_to"

        fun newInstance(swapResult: SwapResponse, inAsset: SwapToken, outAssetItem: SwapToken) =
            GasCheckBottomSheetDialogFragment().apply {
                arguments = Bundle().apply {
                    putParcelable(ARGS_SWAP_RESULT, swapResult)
                    putParcelable(ARGS_FROM, inAsset)
                    putParcelable(ARGS_TO, outAssetItem)
                }
            }
    }

    private suspend fun checkSolanaBalanceOrShowError() {
        if (!signMessage.isSolMessage()) {
            showBrowserWalletBottomSheet()
            return
        }
        if (signMessage.type != JsSignMessage.TYPE_RAW_TRANSACTION) {
            showBrowserWalletBottomSheet()
            return
        }
        val rawTx: String = signMessage.data ?: run {
            showError(getString(R.string.Data_error))
            return
        }
        val tx = runCatching { VersionedTransactionCompat.from(rawTx) }.getOrNull() ?: run {
            showError(getString(R.string.Data_error))
            return
        }
        val requiredFee: BigDecimal = tx.calcFee(Web3Signer.address)
        val solAsset = viewModel.web3TokenItemById(Web3Signer.currentWalletId, Chain.Solana.assetId)
        val solBalance: BigDecimal = solAsset?.balance?.toBigDecimalOrNull() ?: BigDecimal.ZERO
        if (solBalance >= requiredFee) {
            showBrowserWalletBottomSheet()
            return
        }
        val solTokenItem: Web3TokenItem? = chainToken ?: viewModel.web3TokenItemById(Web3Signer.currentWalletId, Chain.Solana.assetId)
        if (solTokenItem == null) {
            showError(getString(R.string.Data_error))
            return
        }
        TransferWeb3BalanceErrorBottomSheetDialogFragment
            .newInstance(
                Web3TokenFeeItem(
                    solTokenItem,
                    BigDecimal.ZERO,
                    requiredFee
                )
            ).showNow(
                parentFragmentManager,
                TransferWeb3BalanceErrorBottomSheetDialogFragment.TAG
            )
        dismiss()
    }

    private val binding by viewBinding(FragmentBottomSheetBinding::inflate)

    private lateinit var contentView: View

    override fun dismiss() {
        val adaptiveDialog = dialog as? AdaptiveBottomSheetDialog
        if (adaptiveDialog?.isCentered == true) adaptiveDialog.dismiss() else super.dismiss()
    }

    override fun dismissAllowingStateLoss() {
        val adaptiveDialog = dialog as? AdaptiveBottomSheetDialog
        if (adaptiveDialog?.isCentered == true) adaptiveDialog.dismiss() else super.dismissAllowingStateLoss()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        AdaptiveBottomSheetDialog(requireContext(), theme, centerOnExpandedScreen = true)

    @Inject
    lateinit var rpc: Rpc

    @SuppressLint("RestrictedApi")
    override fun setupDialog(dialog: Dialog, style: Int) {
        super.setupDialog(dialog, style)
        dialog.window?.let { window ->
            SystemUIManager.lightUI(window, requireContext().isNightMode())
        }
        contentView = binding.root
        dialog.setContentView(contentView)
        val behavior =
            ((contentView.parent as View).layoutParams as? CoordinatorLayout.LayoutParams)?.behavior
        if (behavior != null && behavior is BottomSheetBehavior<*>) {
            behavior.peekHeight = requireContext().dpToPx(300f)
            behavior.addBottomSheetCallback(mBottomSheetBehaviorCallback)
            dialog.window?.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                requireContext().dpToPx(300f)
            )
            dialog.window?.setGravity(Gravity.BOTTOM)
        }
        binding.linkLoadingInfo.text = ""
        lifecycleScope.launch {
            if (token?.isTransferSupported() == false) {
                showError(getString(R.string.Not_support))
                return@launch
            }
            if (swapResult != null) {
                val web3TokenItem = viewModel.web3TokenItemById(Web3Signer.currentWalletId, fromToken.assetId)
                val chainTokenItem = viewModel.web3TokenItemById(Web3Signer.currentWalletId, fromToken.chain.chainId)
                if (web3TokenItem != null) {
                    if (!web3TokenItem.isWeb3SwapSupported()) {
                        showError(getString(R.string.Not_support))
                        return@launch
                    }
                    if (web3TokenItem.chainId == Constants.ChainId.TRON_CHAIN_ID) {
                        checkTronBalance(web3TokenItem, chainTokenItem)
                        return@launch
                    }
                    val fromAddress = resolveGasCheckSwapSenderAddress(
                        chainId = web3TokenItem.chainId,
                        solanaAddress = Web3Signer.solanaAddress,
                        evmAddress = Web3Signer.evmAddress,
                        tronAddress = Web3Signer.tronAddress,
                    )
                    val jsSignMessage = web3TokenItem.buildTransaction(
                        rpc, fromAddress,
                        swapResult!!.depositDestination!!,
                        swapResult!!.quote.inAmount
                    )
                    val transaction = jsSignMessage.wcEthereumTransaction
                    val chain = web3TokenItem.getChainFromName()
                    refreshEstimatedGasAndAsset(transaction, chain, web3TokenItem, chainTokenItem)
                } else {
                    showError("Token not found")
                }
            } else {
                refreshEstimatedGasAndAsset(signMessage.wcEthereumTransaction, currentChain, token, chainToken)
            }
        }
    }

    private val swapResult: SwapResponse? by lazy {
        requireArguments().getParcelableCompat(
            ARGS_SWAP_RESULT,
            SwapResponse::class.java
        )
    }

    private val fromToken: SwapToken by lazy {
        requireArguments().getParcelableCompat(
            ARGS_FROM,
            SwapToken::class.java
        )!!
    }

    private val toToken: SwapToken by lazy {
        requireArguments().getParcelableCompat(
            ARGS_TO,
            SwapToken::class.java
        )!!
    }

    private val signMessage: JsSignMessage by lazy {
        requireArguments().getParcelableCompat(
            ARGS_MESSAGE,
            JsSignMessage::class.java
        )!!
    }
    private val url: String? by lazy { arguments?.getString(ARGS_URL) }
    private val title: String? by lazy { arguments?.getString(ARGS_TITLE) }
    private val amount: String? by lazy { arguments?.getString(ARGS_AMOUNT) }
    private val token: Web3TokenItem? by lazy {
        requireArguments().getParcelableCompat(
            ARGS_TOKEN,
            Web3TokenItem::class.java
        )
    }
    private val chainToken: Web3TokenItem? by lazy {
        requireArguments().getParcelableCompat(
            ARGS_CHAIN_TOKEN,
            Web3TokenItem::class.java
        )
    }
    private val toAddress: String? by lazy { requireArguments().getString(ARGS_TO_ADDRESS) }
    private val currentChain by lazy {
        token?.getChainFromName() ?: signMessage.transactionChain ?: Web3Signer.currentChain
    }

    private val viewModel by viewModels<BrowserWalletBottomSheetViewModel>()
    private val web3ViewModel by viewModels<Web3ViewModel>()

    private fun showBrowserWalletBottomSheet(tipGas: TipGas? = null) {
        if (!isAdded) return
        if (swapResult != null) {
            SwapTransferBottomSheetDialogFragment.newInstance(swapResult!!, fromToken, toToken)
                .apply {
                    onDone?.let {
                        setOnDone(it)
                    }
                    onDestroy?.let {
                        setOnDestroy(it)
                    }
                }
                .show(requireActivity().supportFragmentManager, SwapTransferBottomSheetDialogFragment.TAG)
        } else {
            val fragment = BrowserWalletBottomSheetDialogFragment.newInstance(
                jsSignMessage = signMessage,
                url = url,
                title = title,
                amount = amount,
                token = token,
                chainToken = chainToken,
                toAddress = toAddress,
                tipGas = tipGas,
            )
            onDismiss?.let { it ->
                fragment.setOnDismiss(it)
            }
            onDone?.let { it ->
                fragment.setOnDone(it)
            }
            onReject?.let { it ->
                fragment.setOnReject(it)
            }
            onTxhash?.let { it ->
                fragment.setOnTxhash(it)
            }
            fragment.show(requireActivity().supportFragmentManager, BrowserWalletBottomSheetDialogFragment.TAG)
        }
        dismissAllowingStateLoss()
    }

    private suspend fun refreshEstimatedGasAndAsset(
        transaction: WCEthereumTransaction?,
        chain: Chain,
        token: Web3TokenItem?,
        chainToken: Web3TokenItem?,
    ) {
        if (chain == Chain.Solana) {
            if (swapResult != null || token != null || amount != null || toAddress != null) {
                refreshSolanaEstimatedGasAndAsset(token, chainToken)
            } else {
                checkSolanaBalanceOrShowError()
            }
            return
        }
        if (chain == Chain.Tron && token != null) {
            checkTronBalance(token, chainToken)
            return
        }
        val chainId = chain.getWeb3ChainId()
        if (transaction == null) {
            Timber.e("Transaction is null")
            showBrowserWalletBottomSheet()
            return
        }
        try {
            val tipGas = withContext(Dispatchers.IO) {
                val r = runCatching {
                    viewModel.estimateFee(
                        EstimateFeeRequest(
                            chainId,
                            null,
                            transaction.data,
                            transaction.from,
                            transaction.to,
                            transaction.value,
                        )
                    )
                }.getOrNull()
                if (r?.isSuccess != true) {
                    ErrorHandler.handleMixinError(r?.errorCode ?: 0, r?.errorDescription ?: "")
                    return@withContext null
                }
                buildTipGas(chain.chainId, r.data!!)
            }
            if (tipGas == null) {
                Timber.e("Failed to estimate gas for chain: ${chain.chainId}")
                showBrowserWalletBottomSheet()
                return
            }
            val insufficientGas =
                checkGas(token, chainId = chainId, tipGas, transaction.value, transaction.maxFeePerGas)
            if (insufficientGas) {
                val c = chainToken ?: viewModel.web3TokenItemById(token?.walletId ?: Web3Signer.currentWalletId, chainId)
                if (c == null) {
                    Timber.e("Insufficient gas for chain: ${chain.chainId}")
                    showError(getString(R.string.Data_error))
                    return
                } else if (c.balance.toBigDecimal() <= BigDecimal.ZERO) {
                    Timber.e("Insufficient gas and zero balance for chain: ${c.assetId}")
                    TransferWeb3BalanceErrorBottomSheetDialogFragment.newInstance(
                        Web3TokenFeeItem(
                            c,
                            BigDecimal.ZERO,
                            tipGas.displayValue(transaction.maxFeePerGas) ?: BigDecimal.ZERO
                        )
                    ).showNow(
                        parentFragmentManager,
                        TransferWeb3BalanceErrorBottomSheetDialogFragment.TAG
                    )
                    dismiss()
                } else {
                    val fee = tipGas.displayValue(transaction.maxFeePerGas) ?: BigDecimal.ZERO
                    val amount = transaction.getMainTokenAmount()
                    Timber.e("Insufficient gas for chain: ${c.assetId}, fee: $fee, amount: $amount")
                    TransferWeb3BalanceErrorBottomSheetDialogFragment.newInstance(
                        Web3TokenFeeItem(
                            c,
                            amount,
                            fee
                        )
                    ).showNow(
                        parentFragmentManager,
                        TransferWeb3BalanceErrorBottomSheetDialogFragment.TAG
                    )
                    dismiss()
                }
            } else {
                Timber.e("Sufficient gas for chain: ${chain.chainId}, gas: ${tipGas.maxFeePerGas} ${tipGas.gasLimit}")
                showBrowserWalletBottomSheet(tipGas)
            }
        } catch (e: Exception) {
            showError(ErrorHandler.getErrorMessage(e))
        }
    }

    private suspend fun checkTronBalance(
        token: Web3TokenItem,
        chainToken: Web3TokenItem?,
    ) {
        val receiver = toAddress ?: swapResult?.depositDestination
        val rawAmount = amount ?: swapResult?.quote?.inAmount
        val transferAmount = rawAmount?.toBigDecimalOrNull()
        if (receiver.isNullOrBlank() || transferAmount == null) {
            showError(getString(R.string.Data_error))
            return
        }
        try {
            val sender = resolveGasCheckSwapSenderAddress(
                chainId = token.chainId,
                solanaAddress = Web3Signer.solanaAddress,
                evmAddress = Web3Signer.evmAddress,
                tronAddress = Web3Signer.tronAddress,
            )
            val fee = web3ViewModel.calcTronFee(token, sender, receiver, rawAmount).fee
            if (fee == null) {
                showError(getString(R.string.Network_error))
                return
            }
            val trxToken = chainToken ?: viewModel.web3TokenItemById(token.walletId, Constants.ChainId.TRON_CHAIN_ID)
            if (trxToken == null) {
                showError(getString(R.string.insufficient_gas, "TRX"))
            } else if (hasEnoughTrx(token, trxToken, transferAmount, fee)) {
                showBrowserWalletBottomSheet()
            } else {
                TransferWeb3BalanceErrorBottomSheetDialogFragment.newInstance(
                    Web3TokenFeeItem(trxToken, tronSpendAmount(token, transferAmount), fee)
                ).showNow(parentFragmentManager, TransferWeb3BalanceErrorBottomSheetDialogFragment.TAG)
                dismiss()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            showError(ErrorHandler.getErrorMessage(e))
        }
    }

    private suspend fun refreshSolanaEstimatedGasAndAsset(
        token: Web3TokenItem?,
        chainToken: Web3TokenItem?,
    ) {
        if (swapResult == null && signMessage.isGaslessTransfer()) {
            showBrowserWalletBottomSheet()
            return
        }

        val transferToken = token ?: run {
            showBrowserWalletBottomSheet()
            return
        }
        val senderAddress = Web3Signer.solanaAddress
        val receiverAddress = toAddress ?: swapResult?.depositDestination ?: run {
            showBrowserWalletBottomSheet()
            return
        }
        val rawAmount = amount ?: swapResult?.quote?.inAmount ?: run {
            showBrowserWalletBottomSheet()
            return
        }
        val transferAmount = rawAmount.toBigDecimalOrNull() ?: BigDecimal.ZERO
        val feeToken = if (transferToken.isNativeSolAsset()) {
            transferToken
        } else {
            chainToken ?: run {
                showBrowserWalletBottomSheet()
                return
            }
        }
        val solanaMessage = if (swapResult != null) {
            transferToken.buildTransaction(rpc, senderAddress, receiverAddress, rawAmount)
        } else {
            signMessage
        }
        val rawTransaction = solanaMessage.data ?: run {
            showBrowserWalletBottomSheet()
            return
        }
        val fee = runCatching {
            VersionedTransactionCompat.from(rawTransaction).calcFee(senderAddress)
        }.getOrDefault(BigDecimal.ZERO)
        val recipientState = runCatching {
            transferToken.solanaRecipientAccountState(rpc, receiverAddress)
        }.getOrDefault(SolanaRecipientAccountState.EXISTS)
        val range = solanaTransferAmountRange(
            token = transferToken,
            feeToken = feeToken,
            feeAmount = fee,
            recipientAccountState = recipientState,
            allowZeroBalance = transferToken.isNativeSolAsset(),
            includeAtaCreationReserve = !transferToken.isNativeSolAsset(),
        )

        if (transferAmount < range.minAmount) {
            showError(getString(R.string.send_sol_for_rent, SOLANA_RENT_EXEMPTION.stripTrailingZeros().toPlainString()))
            return
        }
        if (!range.canTransfer(transferAmount)) {
            val extraReserve = if (!transferToken.isNativeSolAsset() && recipientState == SolanaRecipientAccountState.NEEDS_TOKEN_ACCOUNT) {
                SOLANA_TOKEN_ACCOUNT_RENT_EXEMPTION
            } else {
                BigDecimal.ZERO
            }
            TransferWeb3BalanceErrorBottomSheetDialogFragment.newInstance(
                Web3TokenFeeItem(
                    feeToken,
                    if (transferToken.isNativeSolAsset()) transferAmount else BigDecimal.ZERO,
                    fee + SOLANA_RENT_EXEMPTION + extraReserve,
                )
            ).showNow(
                parentFragmentManager,
                TransferWeb3BalanceErrorBottomSheetDialogFragment.TAG
            )
            dismiss()
            return
        }

        showBrowserWalletBottomSheet()
    }

    @SuppressLint("SetTextI18n")
    fun showError(
        @StringRes errorRes: Int = R.string.Invalid_Link,
    ) {
        if (!isAdded) return

        binding.apply {
            if (errorRes == R.string.Invalid_Link) {
                linkErrorInfo.text = "${getString(R.string.Invalid_Link)}\n\n$url"
            } else {
                linkErrorInfo.setText(errorRes)
            }
            linkLoading.visibility = GONE
            linkErrorInfo.visibility = VISIBLE
            linkErrorInfo.setTextIsSelectable(true)
        }
    }

    fun showError(error: String) {
        if (!isAdded) return

        binding.apply {
            linkErrorInfo.text = error
            linkLoading.visibility = GONE
            linkErrorInfo.visibility = VISIBLE
        }
    }

    private suspend fun checkGas(
        web3Token: Web3TokenItem?,
        chainId: String,
        tipGas: TipGas?,
        value: String?,
        maxFeePerGas: String?
    ): Boolean {
        val assetId = web3Token?.assetId
        val walletId = web3Token?.walletId ?: Web3Signer.currentWalletId
        val c = viewModel.web3TokenItemById(walletId, chainId) ?: return true
        return if (tipGas != null) {
            val maxGas = tipGas.displayValue(maxFeePerGas) ?: BigDecimal.ZERO
            if (assetId == c.assetId && assetId == c.chainId) {
                Convert.fromWei(
                    Numeric.decodeQuantity(value ?: "0x0").toBigDecimal(),
                    Convert.Unit.ETHER
                ) + maxGas > BigDecimal(c.balance)
            } else {
                maxGas > BigDecimal(c.balance)
            }
        } else {
            false
        }
    }

    var onReject: (() -> Unit)? = null
    var onDestroy: (() -> Unit)? = null
    var onDone: ((String?) -> Unit)? = null
    var onDismiss: ((Boolean) -> Unit)? = null
    var onTxhash: ((String, String) -> Unit)? = null

    fun setOnDone(callback: (String?) -> Unit): GasCheckBottomSheetDialogFragment {
        onDone = callback
        return this
    }

    fun setOnDestroy(callback: () -> Unit): GasCheckBottomSheetDialogFragment {
        onDestroy = callback
        return this
    }

    fun setOnReject(callback: () -> Unit): GasCheckBottomSheetDialogFragment {
        onReject = callback
        return this
    }

    fun setOnDismiss(callback: (Boolean) -> Unit): GasCheckBottomSheetDialogFragment {
        onDismiss = callback
        return this
    }

    fun setOnTxhash(callback: (String, String) -> Unit): GasCheckBottomSheetDialogFragment {
        onTxhash = callback
        return this
    }

    fun close() {
        dismissAllowingStateLoss()
    }

    private val mBottomSheetBehaviorCallback =
        object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(
                bottomSheet: View,
                newState: Int,
            ) {
                if (newState == BottomSheetBehavior.STATE_HIDDEN) {
                    try {
                        dismissAllowingStateLoss()
                    } catch (e: IllegalStateException) {
                        Timber.w(e)
                    }
                }
            }

            override fun onSlide(
                bottomSheet: View,
                slideOffset: Float,
            ) {
            }
        }
}
