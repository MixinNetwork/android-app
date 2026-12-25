package one.mixin.android.ui.home.web3

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.DialogInterface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.api.request.web3.EstimateFeeRequest
import one.mixin.android.api.response.web3.ParsedTx
import one.mixin.android.api.response.web3.WalletOutput
import one.mixin.android.crypto.TronKeyGenerator
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.db.web3.vo.getChainFromName
import one.mixin.android.extension.base64Encode
import one.mixin.android.extension.booleanFromAttribute
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.getParcelableCompat
import one.mixin.android.extension.getSafeAreaInsetsTop
import one.mixin.android.extension.isNightMode
import one.mixin.android.extension.putLong
import one.mixin.android.extension.toast
import one.mixin.android.extension.withArgs
import one.mixin.android.tip.wc.internal.Chain
import one.mixin.android.tip.wc.internal.TipGas
import one.mixin.android.tip.wc.internal.buildTipGas
import one.mixin.android.ui.common.MixinComposeBottomSheetDialogFragment
import one.mixin.android.ui.common.PinInputBottomSheetDialogFragment
import one.mixin.android.ui.common.biometric.BiometricInfo
import one.mixin.android.ui.home.web3.error.JupiterErrorHandler
import one.mixin.android.ui.home.web3.error.ProgramErrorHandler
import one.mixin.android.ui.home.web3.error.RaydiumErrorHandler
import one.mixin.android.ui.home.web3.error.SolanaErrorHandler
import one.mixin.android.ui.preview.TextPreviewActivity
import one.mixin.android.ui.tip.wc.WalletConnectActivity
import one.mixin.android.ui.tip.wc.WalletConnectBottomSheetDialogFragment.Step
import one.mixin.android.ui.url.UrlInterpreterActivity
import one.mixin.android.ui.wallet.CrossWalletFeeFreeBottomSheetDialogFragment
import one.mixin.android.util.ErrorHandler
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.SystemUIManager
import one.mixin.android.util.reportException
import one.mixin.android.util.tickerFlow
import one.mixin.android.vo.User
import one.mixin.android.vo.safe.Token
import one.mixin.android.web3.Rpc
import one.mixin.android.web3.js.JsSignMessage
import one.mixin.android.web3.js.SolanaTxSource
import one.mixin.android.web3.js.Web3Signer
import one.mixin.android.web3.js.WalletErrorCode
import one.mixin.android.web3.js.throwIfAnyMaliciousInstruction
import one.mixin.android.web3.send.UtxoTransactionSigner
import one.mixin.android.web3.eip712SigningChain
import one.mixin.android.widget.bottomSheetHeight
import org.json.JSONObject
import org.sol4k.exception.RpcException
import org.sol4kt.SignInException
import org.sol4kt.SignInInput
import org.sol4kt.VersionedTransactionCompat
import org.web3j.crypto.Hash
import org.web3j.utils.Convert
import org.web3j.utils.Numeric
import timber.log.Timber
import java.math.BigDecimal
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

@AndroidEntryPoint
class BrowserWalletBottomSheetDialogFragment : MixinComposeBottomSheetDialogFragment() {
    override val centerOnExpandedScreen = true

    companion object {
        const val TAG = "BrowserWalletBottomSheetDialogFragment"

        const val ARGS_MESSAGE = "args_message"
        const val ARGS_URL = "args_url"
        private const val ARGS_PAGE_URL = "args_page_url"
        const val ARGS_TITLE = "args_title"
        const val ARGS_AMOUNT = "args_amount"
        const val ARGS_TOKEN = "args_token"
        const val ARGS_CHAIN_TOKEN = "args_chain_token"
        const val ARGS_TO_ADDRESS = "args_to_address"
        const val ARGS_TO_USER = "args_to_user"
        const val ARGS_IS_FEE_FREE = "args_is_fee_free"
        const val ARGS_FEE_AMOUNT = "args_fee_amount"
        const val ARGS_FEE_TOKEN = "args_fee_token"
        const val ARGS_TIP_GAS_LIMIT = "args_tip_gas_limit"
        const val ARGS_TIP_GAS_MAX_FEE_PER_GAS = "args_tip_gas_max_fee_per_gas"
        const val ARGS_TIP_GAS_MAX_PRIORITY_FEE_PER_GAS = "args_tip_gas_max_priority_fee_per_gas"

        fun newInstance(
            jsSignMessage: JsSignMessage,
            url: String?,
            title: String?,
            amount: String? = null,
            token: Web3TokenItem? = null,
            chainToken: Web3TokenItem? = null,
            feeAmount: String? = null,
            feeToken: Web3TokenItem? = null,
            toAddress: String? = null,
            toUser: User? = null,
            isFeeWaived: Boolean = false,
            tipGas: TipGas? = null,
        ) = BrowserWalletBottomSheetDialogFragment().withArgs {
            putParcelable(ARGS_MESSAGE, jsSignMessage)
            putString(
                ARGS_URL,
                url?.run {
                    Uri.parse(this).host
                },
            )
            putString(ARGS_PAGE_URL, url)
            putString(ARGS_TITLE, title)
            amount?.let { putString(ARGS_AMOUNT, it) }
            token?.let { putParcelable(ARGS_TOKEN, it) }
            chainToken?.let { putParcelable(ARGS_CHAIN_TOKEN, it) }
            feeAmount?.let { putString(ARGS_FEE_AMOUNT, it) }
            feeToken?.let { putParcelable(ARGS_FEE_TOKEN, it) }
            toAddress?.let { putString(ARGS_TO_ADDRESS, it) }
            toUser?.let { putParcelable(ARGS_TO_USER, it) }
            putBoolean(ARGS_IS_FEE_FREE, isFeeWaived)
            tipGas?.let {
                putString(ARGS_TIP_GAS_LIMIT, it.gasLimit.toString())
                putString(ARGS_TIP_GAS_MAX_FEE_PER_GAS, it.maxFeePerGas.toString())
                putString(ARGS_TIP_GAS_MAX_PRIORITY_FEE_PER_GAS, it.maxPriorityFeePerGas.toString())
            }
        }
    }

    override fun getTheme() = R.style.AppTheme_Dialog

    private val viewModel by viewModels<BrowserWalletBottomSheetViewModel>()

    private val solanaErrorHandler = SolanaErrorHandler()

    private val signMessage: JsSignMessage by lazy { requireArguments().getParcelableCompat(ARGS_MESSAGE, JsSignMessage::class.java)!! }
    private val url: String? by lazy { requireArguments().getString(ARGS_URL) }
    private val title: String? by lazy { requireArguments().getString(ARGS_TITLE) }
    private val toAddress: String? by lazy { requireArguments().getString(ARGS_TO_ADDRESS) }
    private val chainToken by lazy {
        requireArguments().getParcelableCompat(ARGS_CHAIN_TOKEN, Web3TokenItem::class.java)
    }

    private val toUser by lazy {
        requireArguments().getParcelableCompat(ARGS_TO_USER, User::class.java)
    }
    private val feeAmount by lazy { requireArguments().getString(ARGS_FEE_AMOUNT) }
    private val feeToken by lazy {
        requireArguments().getParcelableCompat(ARGS_FEE_TOKEN, Web3TokenItem::class.java)
    }
    private val isFeeWaived by lazy { requireArguments().getBoolean(ARGS_IS_FEE_FREE, false) }
    private val initialTipGas by lazy {
        val args = requireArguments()
        val gasLimit = args.getString(ARGS_TIP_GAS_LIMIT)?.toBigIntegerOrNull() ?: return@lazy null
        val maxFeePerGas = args.getString(ARGS_TIP_GAS_MAX_FEE_PER_GAS)?.toBigIntegerOrNull() ?: return@lazy null
        val maxPriorityFeePerGas = args.getString(ARGS_TIP_GAS_MAX_PRIORITY_FEE_PER_GAS)?.toBigIntegerOrNull() ?: return@lazy null
        TipGas(currentChain.chainId, gasLimit, maxFeePerGas, maxPriorityFeePerGas)
    }
    private val currentChain by lazy {
        if (signMessage.isTronMessage()) Chain.Tron else token?.getChainFromName() ?: signMessage.transactionChain ?: typedDataChain ?: Web3Signer.currentChain
    }
    // Typed data is signed for its domain's chain, which the page shows;
    // null for other messages, or typed data that names no supported chain.
    private val typedDataChain by lazy {
        if (signMessage.type != JsSignMessage.TYPE_TYPED_MESSAGE) return@lazy null
        runCatching { eip712SigningChain(requireNotNull(signMessage.data), Web3Signer.currentChain, "") }.getOrNull()
    }
    private val utxoChainId: String
        get() = signMessage.utxoChainId?.takeIf { it in Constants.Web3UtxoChainIds }
            ?: token?.chainId?.takeIf { it in Constants.Web3UtxoChainIds }
            ?: Constants.ChainId.BITCOIN_CHAIN_ID

    var step by mutableStateOf(Step.Input)
        private set
    private var amount: String? by mutableStateOf(null)
    private var address: String by mutableStateOf("")
    private var token: Web3TokenItem? by mutableStateOf(null)
    private var errorInfo: String? by mutableStateOf(null)
    private var tipGas: TipGas? by mutableStateOf(null)
    private var asset: Token? by mutableStateOf(null)
    private var insufficientGas by mutableStateOf(false)
    private var solanaTx: VersionedTransactionCompat? by mutableStateOf(null)
    private var parsedTx: ParsedTx? by mutableStateOf(null)
    private var solanaSignInInput: SignInInput? by mutableStateOf(null)
    private var requestSettled = false

    @Inject
    lateinit var rpc: Rpc

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        token = requireArguments().getParcelableCompat(ARGS_TOKEN, Web3TokenItem::class.java)
        amount = requireArguments().getString(ARGS_AMOUNT)
        tipGas = initialTipGas
        if (isAccountUnavailable()) {
            val message = getString(R.string.not_support_network, currentChain.symbol)
            settleError(WalletErrorCode.UNSUPPORTED_METHOD, message)
            toast(message)
            dismiss()
            return
        }
        if (signMessage.type == JsSignMessage.TYPE_TYPED_MESSAGE) {
            try {
                eip712SigningChain(requireNotNull(signMessage.data), Web3Signer.currentChain, getString(R.string.eip712_invalid_chain_id))
            } catch (e: Exception) {
                val message = getString(R.string.eip712_invalid_chain_id)
                settleError(WalletErrorCode.INTERNAL_ERROR, message)
                toast(message)
                dismiss()
                return
            }
        }
        if (address.isBlank()) {
            lifecycleScope.launch {
                address = when {
                    signMessage.isTronMessage() -> Web3Signer.tronAddress
                    signMessage.type == JsSignMessage.TYPE_MESSAGE -> Web3Signer.address
                    signMessage.isEvmMessage() -> Web3Signer.evmAddress
                    signMessage.isSolMessage() -> Web3Signer.solanaAddress
                    signMessage.isUtxoMessage() -> if (utxoChainId == Constants.ChainId.PEARL_CHAIN_ID) Web3Signer.pearlAddress else Web3Signer.btcAddress
                    signMessage.isGaslessTransfer() && currentChain == Chain.Solana -> Web3Signer.solanaAddress
                    signMessage.isGaslessTransfer() -> Web3Signer.evmAddress
                    currentChain == Chain.Solana -> Web3Signer.solanaAddress
                    else -> throw IllegalArgumentException("invalid signMessage type $currentChain ${GsonHelper.customGson.toJson(signMessage)}")
                }
            }
        }
        refreshEstimatedGasAndAsset(currentChain)
    }

    @Composable
    override fun ComposeContent() {
        BrowserPage(
                address,
                currentChain,
                amount,
                token,
                feeAmount,
                feeToken,
                toAddress,
                toUser,
                signMessage.type,
                step,
                signMessage.isCancelTx,
                signMessage.isSpeedUp,
                tipGas,
                solanaTx?.calcFee(Web3Signer.address),
                signMessage.fee,
                parsedTx,
                signMessage.solanaTxSource,
                asset,
                signMessage.wcEthereumTransaction,
                if (signMessage.type == JsSignMessage.TYPE_TRON_TRANSACTION) {
                    signMessage.data?.let(TronKeyGenerator::formatTransactionReview)
                } else {
                    solanaSignInInput?.toMessage() ?: signMessage.reviewData
                },
                url,
                title,
                errorInfo,
                insufficientGas,
                isFeeWaived = isFeeWaived,
                onFreeClick = {
                    CrossWalletFeeFreeBottomSheetDialogFragment
                        .newInstance()
                        .show(parentFragmentManager, CrossWalletFeeFreeBottomSheetDialogFragment.TAG)
                },
                onPreviewMessage = { TextPreviewActivity.show(requireContext(), it) },
                showPin = { showPin() },
                onDismissRequest = {
                    rejectRequest()
                    dismiss()
                },
                onRejectAction = {
                    rejectRequest()
                    dismiss()
                },
            )
    }

    override fun getBottomSheetHeight(view: View): Int {
        return requireContext().bottomSheetHeight() - view.getSafeAreaInsetsTop()
    }

    override fun showError(error: String) {
    }

    @SuppressLint("RestrictedApi")
    override fun setupDialog(
        dialog: Dialog,
        style: Int,
    ) {
        super.setupDialog(dialog, R.style.MixinBottomSheet)
        dialog.window?.let { window ->
            SystemUIManager.lightUI(window, requireContext().isNightMode())
        }
        dialog.window?.setGravity(Gravity.BOTTOM)
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.let { window ->
            SystemUIManager.lightUI(
                window,
                !requireContext().booleanFromAttribute(R.attr.flag_night),
            )
        }
    }

    override fun onDetach() {
        super.onDetach()
        if (activity is WalletConnectActivity || activity is UrlInterpreterActivity) {
            var realFragmentCount = 0
            parentFragmentManager.fragments.forEach { f ->
                realFragmentCount++
            }
            if (realFragmentCount <= 0) {
                activity?.finish()
            }
        }
    }

    override fun dismiss() {
        dismissAllowingStateLoss()
    }

    private fun refreshEstimatedGasAndAsset(chain: Chain) {
        if (signMessage.isTronMessage()) {
            lifecycleScope.launch {
                if (signMessage.type == JsSignMessage.TYPE_TRON_TRANSACTION && parsedTx == null) {
                    val rawTx = signMessage.data
                    if (!rawTx.isNullOrBlank()) {
                        try {
                            parsedTx = viewModel.simulateWeb3Tx(
                                rawTx,
                                Constants.ChainId.TRON_CHAIN_ID,
                                Web3Signer.tronAddress,
                                toAddress,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Timber.e(e)
                        }
                    }
                }
                asset = viewModel.refreshAsset(Constants.ChainId.TRON_CHAIN_ID)
            }
            return
        }
        if (signMessage.isGaslessTransfer()) {
            lifecycleScope.launch {
                asset = viewModel.refreshAsset(feeToken?.assetId ?: chain.getWeb3ChainId())
            }
            return
        }
        if (chain == Chain.Solana) {
            refreshSolana()
            return
        }
        val assetId = chain.getWeb3ChainId()
        val transaction = signMessage.wcEthereumTransaction ?: return
        val cachedTipGas = tipGas
        var useCachedTipGas = cachedTipGas != null
        tickerFlow(15.seconds)
            .onEach {
                asset = viewModel.refreshAsset(assetId)
                try {
                    val currentTipGas = if (useCachedTipGas) {
                        useCachedTipGas = false
                        cachedTipGas
                    } else {
                        withContext(Dispatchers.IO) {
                            val r = runCatching {
                                viewModel.estimateFee(
                                    EstimateFeeRequest(
                                        assetId,
                                        null,
                                        transaction.data,
                                        transaction.from,
                                        transaction.to,
                                        transaction.value,
                                    )
                                )
                            }.getOrNull()
                            if (r?.isSuccess != true) {
                                step = Step.Error
                                ErrorHandler.handleMixinError(r?.errorCode ?: 0, r?.errorDescription ?: "")
                                return@withContext null
                            }
                            buildTipGas(chain.chainId, r.data!!)
                        }
                    } ?: return@onEach
                    tipGas = currentTipGas
                    insufficientGas = checkGas(token, chainToken, currentTipGas, transaction.value, transaction.maxFeePerGas)
                    if (insufficientGas) {
                        handleException(IllegalArgumentException(requireContext().getString(R.string.insufficient_gas, chainToken?.symbol ?: currentChain.symbol)))
                    }
                    val hex = Web3Signer.ethPreviewTransaction(
                        Web3Signer.evmAddress,
                        transaction,
                        currentTipGas,
                        chain = chain
                    ) { _ ->
                        val nonce = rpc.nonceAt(currentChain.assetId, Web3Signer.evmAddress) ?: throw IllegalArgumentException("failed to get nonce")
                        return@ethPreviewTransaction nonce
                    }
                    if (parsedTx == null) {
                        parsedTx = viewModel.simulateWeb3Tx(hex, assetId, from = Web3Signer.evmAddress, toAddress)
                    }
                } catch (e: Exception) {
                    Timber.e(e)
                }
            }
            .launchIn(lifecycleScope)
    }

    private fun refreshSolana() {
        tickerFlow(15.seconds)
            .onEach {
                try {
                    if (signMessage.type == JsSignMessage.TYPE_RAW_TRANSACTION) {
                        val tx =
                            solanaTx ?: VersionedTransactionCompat.from(signMessage.data ?: "").apply {
                                val tx = if (this.onlyOneSigner()) {
                                    updateTxPriorityFee(this, signMessage.solanaTxSource)
                                } else {
                                    this
                                }
                                solanaTx = tx
                            }
                        if (parsedTx == null) {
                            parsedTx = viewModel.simulateWeb3Tx(tx.serialize().base64Encode(), Constants.ChainId.Solana, Web3Signer.solanaAddress, toAddress)
                        }
                        tx.throwIfAnyMaliciousInstruction()
                    } else if (signMessage.type == JsSignMessage.TYPE_SIGN_IN) {
                        solanaSignInInput = SignInInput.from(signMessage.data ?: "", Web3Signer.solanaAddress, requireArguments().getString(ARGS_PAGE_URL))
                    }
                } catch (e: Exception) {
                    handleException(e)
                }
                asset = viewModel.refreshAsset(Chain.Solana.assetId)
            }.launchIn(lifecycleScope)
    }

    private fun doAfterPinComplete(pin: String) =
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                step = Step.Loading
                errorInfo = null
                customPinAction?.let { action ->
                    withContext(Dispatchers.Main.immediate) {
                        action(pin)
                        step = Step.Done
                        defaultSharedPreferences.putLong(
                            Constants.BIOMETRIC_PIN_CHECK,
                            System.currentTimeMillis(),
                        )
                    }
                    return@launch
                }
                if (signMessage.type == JsSignMessage.TYPE_TRON_TRANSACTION) {
                    require(signMessage.broadcast) { "Tron dApp signing is not supported" }
                    val priv = viewModel.getWeb3Priv(requireContext(), pin, Constants.ChainId.TRON_CHAIN_ID)
                    val rawTx = requireNotNull(signMessage.data)
                    val isInnerTronTransfer = url == null &&
                        token != null && !toAddress.isNullOrBlank() && !amount.isNullOrBlank()
                    val unsignedTx = if (isInnerTronTransfer && TronKeyGenerator.isTransactionExpiringSoon(rawTx)) {
                        rpc.createTronTransaction(
                            token = token!!,
                            fromAddress = Web3Signer.tronAddress,
                            toAddress = toAddress!!,
                            amount = amount!!,
                            feeLimitSun = signMessage.tronFeeLimit?.toBigIntegerOrNull(),
                        )
                    } else {
                        rawTx
                    }
                    if (isInnerTronTransfer) {
                        val transferToken = token!!
                        TronKeyGenerator.requireMatchingTransfer(
                            transactionJson = unsignedTx,
                            toAddress = toAddress!!,
                            rawAmount = BigDecimal(amount!!).movePointRight(transferToken.precision).toBigIntegerExact(),
                            contractAddress = transferToken.assetKey.takeIf { transferToken.assetId != Constants.ChainId.TRON_CHAIN_ID },
                        )
                    } else if (TronKeyGenerator.isTransactionExpired(unsignedTx)) {
                        throw IllegalStateException("Tron transaction has expired")
                    }
                    val signedTransaction = TronKeyGenerator.signTransaction(priv, unsignedTx)
                    step = Step.Sending
                    viewModel.postRawTx(
                        signedTransaction,
                        Constants.ChainId.TRON_CHAIN_ID,
                        Web3Signer.tronAddress,
                        toAddress,
                        token?.assetId,
                        if (isFeeWaived) "free" else null,
                    )
                    settleSuccess(JSONObject(signedTransaction).optString("txID"))
                } else if (signMessage.type == JsSignMessage.TYPE_UTXO_TRANSACTION) {
                    val rawHex = signMessage.data ?: throw IllegalArgumentException("empty UTXO transaction hex")
                    val chainId = utxoChainId
                    val priv = viewModel.getWeb3Priv(requireContext(), pin, chainId)
                    val fromAddress = UtxoTransactionSigner.address(priv, chainId)
                    val localUtxos: List<WalletOutput> = if (signMessage.isSpeedUp || signMessage.isCancelTx) {
                        viewModel.outputsByAddressForSigning(fromAddress, chainId)
                    } else {
                        viewModel.outputsByAddress(fromAddress, chainId)
                    }
                    val signedResult = UtxoTransactionSigner.sign(rawHex, priv, chainId, localUtxos)
                    viewModel.postRawTx(signedResult.signedHex, chainId, signedResult.fromAddress, toAddress, token?.assetId, if (isFeeWaived) "free" else null, rate = signMessage.rate)
                    if (!signMessage.isSpeedUp && !signMessage.isCancelTx) {
                        onTransferSuccess?.invoke()
                    }
                    viewModel.markOutputsToSigned(Web3Signer.currentWalletId, signedResult.fromAddress, signedResult.signedHex, signedResult.consumedOutputIds, chainId)
                    settleSuccess("")
                } else if (signMessage.type == JsSignMessage.TYPE_TRANSACTION) {
                    val transaction = requireNotNull(signMessage.wcEthereumTransaction)
                    val priv = viewModel.getWeb3Priv(requireContext(), pin, currentChain.assetId)
                    val pair = Web3Signer.ethSignTransaction(priv, transaction, tipGas!!, chain = currentChain) { address ->
                        val nonce = rpc.nonceAt(currentChain.assetId, address) ?: throw IllegalArgumentException("failed to get nonce")
                        return@ethSignTransaction nonce
                    }
                    step = Step.Sending
                    val hex = pair.first
                    val hash = Hash.sha3(hex)
                    viewModel.postRawTx(hex, currentChain.getWeb3ChainId(), pair.second, toAddress, token?.assetId, if (isFeeWaived) "free" else null)
                    onTransferSuccess?.invoke()
                    settleSuccess(hash)
                } else if (signMessage.type == JsSignMessage.TYPE_RAW_TRANSACTION) {
                    val priv = viewModel.getWeb3Priv(requireContext(), pin, Web3Signer.currentChain.assetId)
                    val tx = Web3Signer.signSolanaTransaction(priv, requireNotNull(solanaTx) { "required solana tx can not be null" }) {
                        val blockhash = rpc.getLatestBlockhash() ?: throw IllegalArgumentException("failed to get blockhash")
                        return@signSolanaTransaction blockhash
                    }
                    step = Step.Sending
                    val sig = tx.signatureFor(Web3Signer.solanaAddress)
                    val rawTx = tx.serialize().base64Encode()
                    if (tx.allSignerSigned() && (signMessage.solanaTxSource != SolanaTxSource.Web || signMessage.broadcast)) {
                        viewModel.postRawTx(rawTx, Constants.ChainId.Solana, Web3Signer.solanaAddress, toAddress, token?.assetId, if (isFeeWaived) "free" else null)
                        onTransferSuccess?.invoke()
                        onTxhash?.invoke(tx.signatures.first(), rawTx)
                    }
                    settleSuccess(sig)
                } else if (signMessage.type == JsSignMessage.TYPE_TYPED_MESSAGE || signMessage.type == JsSignMessage.TYPE_MESSAGE || signMessage.type == JsSignMessage.TYPE_PERSONAL_MESSAGE) {
                    val priv = viewModel.getWeb3Priv(requireContext(), pin, Web3Signer.currentChain.assetId)
                    val hex = Web3Signer.signMessage(priv, requireNotNull(signMessage.data), signMessage.type)
                    settleSuccess(hex)
                } else if (signMessage.type == JsSignMessage.TYPE_SIGN_IN) {
                    val priv = viewModel.getWeb3Priv(requireContext(), pin, Web3Signer.currentChain.assetId)
                    val output = Web3Signer.solanaSignIn(priv, solanaSignInInput!!)
                    settleSuccess(output)
                } else {
                    throw IllegalArgumentException("invalid signMessage type ${signMessage.type}")
                }
                step = Step.Done
                defaultSharedPreferences.putLong(
                    Constants.BIOMETRIC_PIN_CHECK,
                    System.currentTimeMillis(),
                )
            } catch (e: Exception) {
                settleError(WalletErrorCode.INTERNAL_ERROR, e.message ?: "Signing failed")
                handleException(e)
            }
        }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        onDismissAction?.invoke(step == Step.Done)
    }

    override fun onCancel(dialog: DialogInterface) {
        rejectRequest()
        super.onCancel(dialog)
    }

    private suspend fun updateTxPriorityFee(tx: VersionedTransactionCompat, solanaTxSource: SolanaTxSource): VersionedTransactionCompat {
        // The provider attaches our signature to the original message for every version.
        if (solanaTxSource == SolanaTxSource.Web) return tx
        // External V1 callers assemble the signature with their original message bytes.
        if (tx.isV1 && !solanaTxSource.isInnerTx()) return tx
        if (solanaTxSource.isConnectDapp() && tx.calcPriorityFee() != BigDecimal.ZERO) {
            return tx
        }
        val priorityFeeResp = viewModel.getPriorityFee(tx.serialize().base64Encode())
        if (priorityFeeResp != null && priorityFeeResp.unitPrice != null && priorityFeeResp.unitLimit != null) {
            tx.setPriorityFee(priorityFeeResp.unitPrice, priorityFeeResp.unitLimit)
        }
        return tx
    }

    private fun checkGas(
        web3Token: Web3TokenItem?,
        chainToken: Web3TokenItem?,
        tipGas: TipGas?,
        value: String?,
        maxFeePerGas: String?,
    ): Boolean {
        return if (web3Token != null) {
            if (chainToken == null) {
                true
            } else if (tipGas != null) {
                val maxGas = tipGas.displayValue(maxFeePerGas) ?: BigDecimal.ZERO
                if (web3Token.assetId == chainToken.assetId && web3Token.chainId == chainToken.chainId) {
                    Convert.fromWei(Numeric.decodeQuantity(value ?: "0x0").toBigDecimal(), Convert.Unit.ETHER) + maxGas > BigDecimal(chainToken.balance)
                } else {
                    maxGas > BigDecimal(chainToken.balance)
                }
            } else {
                false
            }
        } else {
            false
        }
    }

    private fun handleException(e: Throwable) {
        Timber.e(e)
        val msg =
            if (e is SignInException) {
                getString(R.string.invalid_solana_sign_in)
            } else if (e is RpcException) {
                solanaErrorHandler.reset()
                    .addHandler(JupiterErrorHandler(e.rawResponse))
                    .addHandler(RaydiumErrorHandler(e.rawResponse))
                    .addHandler(ProgramErrorHandler(e.rawResponse))
                    .start(requireContext())
            } else {
                null
            }
        errorInfo = msg ?: ErrorHandler.getErrorMessage(e)
        reportException("$TAG handleException", e)
        step = Step.Error
    }

    private fun isAccountUnavailable(): Boolean =
        when {
            signMessage.isTronMessage() -> Web3Signer.tronAddress.isBlank()
            signMessage.type == JsSignMessage.TYPE_MESSAGE -> Web3Signer.address.isBlank()
            signMessage.isSolMessage() || (signMessage.isGaslessTransfer() && currentChain == Chain.Solana) -> Web3Signer.solanaAddress.isBlank()
            signMessage.isEvmMessage() || (signMessage.isGaslessTransfer() && currentChain != Chain.Solana) -> Web3Signer.evmAddress.isBlank()
            else -> false
        }

    private fun settleSuccess(result: String) {
        settleRequest(
            "mixinwallet.${Web3Signer.currentNetwork}.sendResponse(${signMessage.callbackId}, ${JSONObject.quote(result)});",
        )
    }

    private fun settleError(
        code: Int,
        message: String,
    ) {
        settleRequest(
            "mixinwallet.${Web3Signer.currentNetwork}.sendError(${signMessage.callbackId}, {code: $code, message: ${JSONObject.quote(message)}});",
        )
    }

    private fun settleRequest(callback: String) {
        if (requestSettled) return
        requestSettled = true
        onDone?.invoke(callback)
    }

    private fun rejectRequest() {
        if (requestSettled) return
        if (onRejectAction == null) {
            settleError(WalletErrorCode.USER_REJECTED_REQUEST, "User rejected the request")
        } else {
            requestSettled = true
            onRejectAction?.invoke()
        }
    }


    fun setOnDone(callback: (String?) -> Unit): BrowserWalletBottomSheetDialogFragment {
        onDone = callback
        return this
    }

    fun setOnReject(callback: () -> Unit): BrowserWalletBottomSheetDialogFragment {
        onRejectAction = callback
        return this
    }

    fun setOnDismiss(callback: (Boolean) -> Unit): BrowserWalletBottomSheetDialogFragment {
        onDismissAction = callback
        return this
    }

    fun setOnTxhash(callback: (String, String) -> Unit): BrowserWalletBottomSheetDialogFragment {
        onTxhash = callback
        return this
    }

    fun setOnTransferSuccess(callback: () -> Unit): BrowserWalletBottomSheetDialogFragment {
        onTransferSuccess = callback
        return this
    }

    private var onDone: ((String?) -> Unit)? = null
    private var onRejectAction: (() -> Unit)? = null
    private var onDismissAction: ((Boolean) -> Unit)? = null
    private var onTxhash: ((String, String) -> Unit)? = null
    private var onTransferSuccess: (() -> Unit)? = null
    private var customPinAction: (suspend (String) -> Unit)? = null

    fun getBiometricInfo() =
        BiometricInfo(
            getString(R.string.Verify_by_Biometric),
            "",
            "",
        )

    private fun showPin() {
        PinInputBottomSheetDialogFragment.newInstance(biometricInfo = getBiometricInfo(), from = 1).setOnPinComplete { pin ->
            lifecycleScope.launch(
                CoroutineExceptionHandler { _, error ->
                    settleError(WalletErrorCode.INTERNAL_ERROR, error.message ?: "Signing failed")
                    handleException(error)
                },
            ) {
                doAfterPinComplete(pin)
            }
        }.showNow(parentFragmentManager, PinInputBottomSheetDialogFragment.TAG)
    }

    private fun deposit() {
        dismiss()
    }

    fun setOnCustomPinAction(callback: suspend (String) -> Unit): BrowserWalletBottomSheetDialogFragment {
        customPinAction = callback
        return this
    }
}

fun showGasCheckAndBrowserBottomSheetDialogFragment(
    fragmentActivity: FragmentActivity,
    signMessage: JsSignMessage,
    amount: String? = null,
    token: Web3TokenItem? = null,
    chainToken: Web3TokenItem? = null,
    toAddress: String? = null,
    currentUrl: String? = null,
    currentTitle: String? = null,
    onReject: (() -> Unit)? = null,
    onDone: ((String?) -> Unit)? = null,
    onDismiss: ((Boolean) -> Unit)? = null,
    onTxhash: ((String, String) -> Unit)? = null,
) {
    val wcBottomSheet = GasCheckBottomSheetDialogFragment.newInstance(signMessage, currentUrl, currentTitle, amount, token, chainToken, toAddress)
    onDismiss?.let {
        wcBottomSheet.setOnDismiss(it)
    }
    onDone?.let {
        wcBottomSheet.setOnDone(onDone)
    }
    onReject?.let {
        wcBottomSheet.setOnReject(onReject)
    }
    onTxhash?.let {
        wcBottomSheet.setOnTxhash(onTxhash)
    }
    wcBottomSheet.showNow(
        fragmentActivity.supportFragmentManager,
        GasCheckBottomSheetDialogFragment.TAG,
    )
}

fun showBrowserBottomSheetDialogFragment(
    fragmentActivity: FragmentActivity,
    signMessage: JsSignMessage,
    amount: String? = null,
    token: Web3TokenItem? = null,
    chainToken: Web3TokenItem? = null,
    feeAmount: String? = null,
    feeToken: Web3TokenItem? = null,
    toAddress: String? = null,
    currentUrl: String? = null,
    currentTitle: String? = null,
    onReject: (() -> Unit)? = null,
    onDone: ((String?) -> Unit)? = null,
    onDismiss: ((Boolean) -> Unit)? = null,
    onTxhash: ((String, String) -> Unit)? = null,
    onTransferSuccess: (() -> Unit)? = null,
    onCustomPinAction: (suspend (String) -> Unit)? = null,
    toUser: User? = null,
    isFeeWaived: Boolean = false,
) {
    val wcBottomSheet = BrowserWalletBottomSheetDialogFragment.newInstance(signMessage, currentUrl, currentTitle, amount, token, chainToken, feeAmount, feeToken, toAddress, toUser, isFeeWaived)
    onDismiss?.let {
        wcBottomSheet.setOnDismiss(onDismiss)
    }
    onDone?.let {
        wcBottomSheet.setOnDone(onDone)
    }
    onReject?.let {
        wcBottomSheet.setOnReject(onReject)
    }
    onTxhash?.let {
        wcBottomSheet.setOnTxhash(onTxhash)
    }
    onTransferSuccess?.let {
        wcBottomSheet.setOnTransferSuccess(onTransferSuccess)
    }
    onCustomPinAction?.let {
        wcBottomSheet.setOnCustomPinAction(onCustomPinAction)
    }
    wcBottomSheet.showNow(
        fragmentActivity.supportFragmentManager,
        BrowserWalletBottomSheetDialogFragment.TAG,
    )
}
