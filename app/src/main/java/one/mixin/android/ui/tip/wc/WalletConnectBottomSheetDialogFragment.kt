package one.mixin.android.ui.tip.wc

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.DialogInterface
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.gson.GsonBuilder
import com.reown.walletkit.client.Wallet
import com.uber.autodispose.android.lifecycle.scope
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import io.reactivex.android.schedulers.AndroidSchedulers
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.api.request.web3.EstimateFeeRequest
import one.mixin.android.extension.booleanFromAttribute
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.dp
import one.mixin.android.extension.getSafeAreaInsetsTop
import one.mixin.android.extension.isNightMode
import one.mixin.android.extension.putLong
import one.mixin.android.extension.putString
import one.mixin.android.widget.bottomSheetHeight
import one.mixin.android.extension.toast
import one.mixin.android.extension.withArgs
import one.mixin.android.tip.Tip
import one.mixin.android.tip.exception.TipNetworkException
import one.mixin.android.tip.wc.SessionRequestGuardResult
import one.mixin.android.tip.wc.SigningWalletPrecheck
import one.mixin.android.tip.wc.WCChangeEvent
import one.mixin.android.tip.wc.WCSessionDeleteEvent
import one.mixin.android.tip.wc.WalletConnect
import one.mixin.android.tip.wc.WalletConnect.RequestType
import one.mixin.android.tip.wc.WalletConnectTIP
import one.mixin.android.tip.wc.WalletConnectV2
import one.mixin.android.tip.wc.WalletConnectV2.getProposalChainIds
import one.mixin.android.tip.wc.WalletConnectV2.getNamespaceProposal
import one.mixin.android.tip.wc.internal.Chain
import one.mixin.android.tip.wc.internal.TipGas
import one.mixin.android.tip.wc.internal.WcBitcoinSendTransfer
import one.mixin.android.tip.wc.internal.WCEthereumSignMessage
import one.mixin.android.tip.wc.internal.WCEthereumTransaction
import one.mixin.android.tip.wc.internal.WalletConnectAddresses
import one.mixin.android.tip.wc.internal.WalletConnectException
import one.mixin.android.tip.wc.internal.buildTipGas
import one.mixin.android.tip.wc.internal.formatProposalAccountText
import one.mixin.android.tip.wc.internal.getChain
import one.mixin.android.tip.wc.internal.getChainByChainId
import one.mixin.android.ui.common.MixinComposeBottomSheetDialogFragment
import one.mixin.android.ui.common.PinInputBottomSheetDialogFragment
import one.mixin.android.ui.common.biometric.BiometricInfo
import one.mixin.android.ui.home.MainActivity
import one.mixin.android.ui.home.web3.error.JupiterErrorHandler
import one.mixin.android.ui.home.web3.error.ProgramErrorHandler
import one.mixin.android.ui.home.web3.error.RaydiumErrorHandler
import one.mixin.android.ui.home.web3.error.SolanaErrorHandler
import one.mixin.android.ui.preview.TextPreviewActivity
import one.mixin.android.ui.tip.wc.compose.Loading
import one.mixin.android.ui.tip.wc.sessionproposal.SessionProposalPage
import one.mixin.android.ui.tip.wc.sessionproposal.WalletConnectWalletSelectBottomSheetDialogFragment
import one.mixin.android.ui.tip.wc.sessionproposal.toWalletConnectAddresses
import one.mixin.android.ui.tip.wc.sessionrequest.SessionRequestPage
import one.mixin.android.ui.url.UrlInterpreterActivity
import one.mixin.android.ui.wallet.CrossWalletFeeFreeBottomSheetDialogFragment
import one.mixin.android.ui.wallet.components.walletDestinationForWallet
import one.mixin.android.ui.wallet.components.walletDestinationToJson
import one.mixin.android.ui.web.reloadWebViewInClips
import one.mixin.android.util.ErrorHandler
import one.mixin.android.util.SystemUIManager
import one.mixin.android.util.reportException
import one.mixin.android.util.tickerFlow
import one.mixin.android.vo.safe.Token
import one.mixin.android.web3.Rpc
import one.mixin.android.web3.eip712SigningChain
import one.mixin.android.web3.js.Web3Signer
import one.mixin.android.web3.js.throwIfAnyMaliciousInstruction
import org.sol4k.exception.RpcException
import org.sol4kt.VersionedTransactionCompat
import timber.log.Timber
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

@AndroidEntryPoint
class WalletConnectBottomSheetDialogFragment : MixinComposeBottomSheetDialogFragment() {
    override val centerOnExpandedScreen = true

    companion object {
        const val TAG = "WalletConnectBottomSheetDialogFragment"

        const val ARGS_REQUEST_TYPE = "args_request_type"
        const val ARGS_VERSION = "args_version"
        const val ARGS_TOPIC = "args_topic"
        private const val ARGS_BLOCKED_MESSAGE = "args_blocked_message"

        fun newInstance(
            requestType: RequestType,
            version: WalletConnect.Version,
            topic: String? = null,
        ) = WalletConnectBottomSheetDialogFragment().withArgs {
            putInt(ARGS_REQUEST_TYPE, requestType.ordinal)
            putInt(ARGS_VERSION, version.ordinal)
            topic?.let { putString(ARGS_TOPIC, it) }
        }

        fun newBlockedInstance(blockedMessage: String) =
            WalletConnectBottomSheetDialogFragment().withArgs {
                putInt(ARGS_REQUEST_TYPE, RequestType.SessionProposal.ordinal)
                putInt(ARGS_VERSION, WalletConnect.Version.V2.ordinal)
                putString(ARGS_BLOCKED_MESSAGE, blockedMessage)
            }
    }

    enum class Step {
        Connecting,
        Sign,
        Input,
        Loading,
        Sending,
        Done,
        Error,
    }

    override fun getTheme() = R.style.AppTheme_Dialog

    private val viewModel by viewModels<WalletConnectBottomSheetViewModel>()

    private val solanaErrorHandler = SolanaErrorHandler()
    private val destroyScope = scope(Lifecycle.Event.ON_DESTROY)

    @Volatile
    private var processCompleted = false

    private val requestType by lazy { RequestType.entries[requireArguments().getInt(ARGS_REQUEST_TYPE)] }
    private val version by lazy { WalletConnect.Version.entries[requireArguments().getInt(ARGS_VERSION)] }
    private val topic: String by lazy { requireArguments().getString(ARGS_TOPIC) ?: "" }
    private val initialBlockedMessage: String? by lazy { arguments?.getString(ARGS_BLOCKED_MESSAGE) }

    var step by mutableStateOf(Step.Input)
        private set
    var isSigningBlocked by mutableStateOf(false)
        private set
    private var isEligibilityChecked by mutableStateOf(false)
    private var initialWalletId: String = ""
    private var selectedWalletId: String by mutableStateOf("")
    private var chain: Chain by mutableStateOf(Chain.Ethereum)
    private var errorInfo: String? by mutableStateOf(null)
    private var tipGas: TipGas? by mutableStateOf(null)
    private var asset: Token? by mutableStateOf(null)
    private var signData: WalletConnect.WCSignData.V2SignData<*>? by mutableStateOf(null)
    private var sessionProposal: Wallet.Model.SessionProposal? by mutableStateOf(null)
    private var sessionRequest: Wallet.Model.SessionRequest? by mutableStateOf(null)
    private var account: String by mutableStateOf("")
    private var signedTransactionData: Any? = null
    private var estimateGasJob: Job? = null

    @Inject
    lateinit var rpc: Rpc

    @Composable
    override fun ComposeContent() {
        when (requestType) {
            RequestType.Connect -> {
                Loading()
            }

            RequestType.SessionProposal -> {
                SessionProposalPage(
                    version,
                    account,
                    step,
                    chain,
                    topic,
                    sessionProposal,
                    errorInfo,
                    selectedWalletId = selectedWalletId,
                    isSigningBlocked = isSigningBlocked,
                    isEligibilityChecked = isEligibilityChecked,
                    onSelectWalletClick = { openWalletSelector() },
                    onSwitchWallet = { switchWallet() },
                    onDismissRequest = { dismiss() },
                    showPin = { showPin() },
                )
            }

            RequestType.SessionRequest -> {
                val gson =
                    GsonBuilder()
                        .serializeNulls()
                        .setPrettyPrinting()
                        .create()
                SessionRequestPage(
                    gson,
                    version,
                    account,
                    step,
                    chain,
                    topic,
                    sessionRequest,
                    signData,
                    asset,
                    tipGas,
                    errorInfo,
                    onFreeClick = {
                        CrossWalletFeeFreeBottomSheetDialogFragment
                            .newInstance()
                            .show(parentFragmentManager, CrossWalletFeeFreeBottomSheetDialogFragment.TAG)
                    },
                    onPreviewMessage = { TextPreviewActivity.show(requireContext(), it) },
                    onDismissRequest = { dismiss() },
                    showPin = { showPin() },
                )
            }
            RequestType.Pay -> {}
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val blockedMessage = initialBlockedMessage
        if (blockedMessage != null) {
            isSigningBlocked = true
            isEligibilityChecked = true
            processCompleted = true
            errorInfo = blockedMessage
            step = Step.Error
            return
        }
        step =
            when (requestType) {
                RequestType.Connect -> Step.Connecting
                RequestType.SessionProposal -> Step.Input
                RequestType.SessionRequest -> Step.Sign
                RequestType.Pay -> Step.Done
            }
        checkV2ChainAndParseSignData()
        parentFragmentManager.setFragmentResultListener(
            WalletConnectWalletSelectBottomSheetDialogFragment.REQUEST_KEY_WALLET_SELECT,
            viewLifecycleOwner,
        ) { _, bundle ->
            val walletId = bundle.getString(WalletConnectWalletSelectBottomSheetDialogFragment.RESULT_WALLET_ID)
            if (!walletId.isNullOrBlank()) {
                selectedWalletId = walletId
                lifecycleScope.launch {
                    val addresses = viewModel.getAddresses(walletId).toWalletConnectAddresses()
                    sessionProposal?.let { proposal ->
                        account = formatProposalAccountText(proposal.getProposalChainIds(), addresses)
                    }
                }
            }
        }
        RxBus.listen(WCSessionDeleteEvent::class.java)
            .observeOn(AndroidSchedulers.mainThread())
            .autoDispose(destroyScope)
            .subscribe { event ->
                if (version == WalletConnect.Version.V2 && requestType == RequestType.SessionRequest && event.topic == topic && step == Step.Sign) {
                    Timber.d("$TAG session deleted, dismiss topic=$topic")
                    (parentFragmentManager.findFragmentByTag(PinInputBottomSheetDialogFragment.TAG) as? PinInputBottomSheetDialogFragment)?.dismissAllowingStateLoss()
                    dismiss()
                }
            }
    }

    override fun getBottomSheetHeight(view: View): Int {
        if (requestType == RequestType.Connect) {
            return 200.dp
        }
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

    override fun onDismiss(dialog: DialogInterface) {
        stopEstimatedGasRefresh("dismiss")
        if (!processCompleted) {
            Timber.d("$TAG dismiss onReject")
            if (onRejectAction != null) {
                onRejectAction?.invoke()
            } else {
                reject()
            }
        }
        super.onDismiss(dialog)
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

    private fun checkV2ChainAndParseSignData() =
        lifecycleScope.launch {
            val topic = this@WalletConnectBottomSheetDialogFragment.topic

            if (requestType == RequestType.Connect || requestType == RequestType.Pay) {
                return@launch
            }

            if (requestType == RequestType.SessionRequest && version == WalletConnect.Version.V2) {
                switchToSessionWalletIfNeeded(topic)
            }

            val wallet = viewModel.findWalletById(Web3Signer.currentWalletId)
            val precheck = WalletConnect.evaluateSigningWallet(wallet, Web3Signer.currentWalletConnectAddresses())

            when (requestType) {
                RequestType.SessionProposal -> {
                    initialWalletId = wallet?.id.orEmpty()
                    if (precheck is SigningWalletPrecheck.Blocked) {
                        if (version == WalletConnect.Version.V2 && topic.isNotBlank()) {
                            WalletConnectV2.rejectSession(topic)
                        }
                        processCompleted = true
                        isSigningBlocked = true
                        isEligibilityChecked = true
                        errorInfo = precheck.localizedMessage(requireContext())
                        step = Step.Error
                        return@launch
                    }
                    val eligible = precheck as SigningWalletPrecheck.Eligible
                    selectedWalletId = eligible.walletId
                    if (version == WalletConnect.Version.V2) {
                        if (!WalletConnectV2.isProposalBoundToWallet(topic, eligible.walletId)) {
                            if (topic.isNotBlank()) {
                                WalletConnectV2.rejectSession(topic)
                            }
                            processCompleted = true
                            isSigningBlocked = true
                            isEligibilityChecked = true
                            errorInfo = getString(R.string.connect_wallet_failed)
                            step = Step.Error
                            return@launch
                        }
                        sessionProposal =
                            viewModel.getV2SessionProposal(topic)?.apply {
                                this.getNamespaceProposal()?.chains?.firstOrNull { c ->
                                    c.getChain() != null
                                }?.getChain()?.let { chain = it }
                            }
                    }
                    isEligibilityChecked = true
                }
                RequestType.SessionRequest -> {
                    if (version == WalletConnect.Version.TIP) {
                        if (precheck !is SigningWalletPrecheck.Eligible ||
                            (WalletConnectTIP.walletId != null && WalletConnectTIP.walletId != precheck.walletId)
                        ) {
                            processCompleted = true
                            onRejectAction?.invoke()
                            val msg = if (precheck is SigningWalletPrecheck.Blocked) {
                                precheck.localizedMessage(requireContext())
                            } else {
                                getString(R.string.connect_wallet_failed)
                            }
                            toast(msg)
                            dismiss()
                            return@launch
                        }
                        initialWalletId = precheck.walletId
                    } else {
                        val req = viewModel.getV2SessionRequest(topic)
                        if (req == null) {
                            processCompleted = true
                            dismiss()
                            return@launch
                        }
                        val guardResult = WalletConnectV2.validateSessionRequestForCurrentWallet(req, wallet)
                        if (guardResult is SessionRequestGuardResult.Rejected) {
                            WalletConnectV2.rejectRequest(guardResult.message, req, WalletConnect.CODE_SIGNING_BLOCKED)
                            processCompleted = true
                            val msg = if (precheck is SigningWalletPrecheck.Blocked) {
                                precheck.localizedMessage(requireContext())
                            } else {
                                guardResult.message
                            }
                            toast(msg)
                            dismiss()
                            return@launch
                        }
                        val allowed = guardResult as SessionRequestGuardResult.Allowed
                        initialWalletId = allowed.walletId
                        sessionRequest =
                            req.apply {
                                getChainByChainId(chainId)?.let { chain = it }
                            }
                        account = allowed.address
                    }
                    isEligibilityChecked = true
                }
                else -> {}
            }

            if (requestType == RequestType.SessionProposal || account.isBlank()) {
                account =
                    if (requestType == RequestType.SessionProposal) {
                        sessionProposal?.let { proposalAccountText(it) } ?: accountFor(chain)
                    } else {
                        accountFor(chain)
                    }
            }

            if (requestType != RequestType.SessionRequest) return@launch
            val sessionRequest = this@WalletConnectBottomSheetDialogFragment.sessionRequest ?: return@launch

            var signData = this@WalletConnectBottomSheetDialogFragment.signData
            if (signData == null) {
                signData =
                    try {
                        viewModel.parseV2SignData(account, sessionRequest)
                    } catch (e: Exception) {
                        toast(e.message ?: "Unknown error")
                        null
                    }
            }

            // not supported sessionRequest, like eth_call
            if (signData == null) {
                dismiss()
                return@launch
            }

            this@WalletConnectBottomSheetDialogFragment.signData = signData

            val m = signData.signMessage
            // Typed data is signed for its domain's chain, not the request's: show that one.
            if (m is WCEthereumSignMessage && m.type == WCEthereumSignMessage.WCSignType.TYPED_MESSAGE) {
                runCatching { eip712SigningChain(m.data, null, "") }.getOrNull()?.let { chain = it }
            }
            if (m is WCEthereumTransaction) {
                refreshEstimatedGasAndAsset(chain)
            } else if (m is VersionedTransactionCompat) {
                asset = viewModel.refreshAsset(Chain.Solana.assetId)
                try {
                    m.throwIfAnyMaliciousInstruction()
                } catch (e: Exception) {
                    handleException(e)
                }
            }
        }

    // Each dApp session keeps its own wallet, so signing switches to the wallet bound to the session.
    private suspend fun switchToSessionWalletIfNeeded(topic: String) {
        val sessionWalletId = WalletConnectV2.getSessionWalletId(topic)
        if (sessionWalletId.isNullOrBlank() || sessionWalletId == Web3Signer.currentWalletId) return
        val switched =
            withContext(Dispatchers.IO) {
                val sessionWallet = viewModel.findWalletById(sessionWalletId) ?: return@withContext false
                val rawAddresses = viewModel.getAddresses(sessionWalletId)
                val precheck = WalletConnect.evaluateSigningWallet(sessionWallet, rawAddresses.toWalletConnectAddresses())
                if (precheck !is SigningWalletPrecheck.Eligible) return@withContext false
                Web3Signer.setWallet(
                    sessionWallet.id,
                    sessionWallet.category,
                    sessionWallet.hasLocalPrivateKey,
                ) { queryWalletId ->
                    if (queryWalletId == sessionWallet.id) rawAddresses else emptyList()
                }
                defaultSharedPreferences.putString(
                    Constants.Account.PREF_USED_WALLET,
                    walletDestinationToJson(walletDestinationForWallet(sessionWallet.id, sessionWallet.category)),
                )
                true
            }
        if (switched) {
            reloadWebViewInClips()
        }
    }

    private fun stopEstimatedGasRefresh(reason: String) {
        estimateGasJob?.let {
            Timber.d("$TAG estimateGas stop topic=$topic requestId=${sessionRequest?.request?.id} step=$step reason=$reason")
            it.cancel()
            estimateGasJob = null
        }
    }

    private fun refreshEstimatedGasAndAsset(chain: Chain) {
        val signData = this.signData ?: return

        val tx = signData.signMessage
        if (tx !is WCEthereumTransaction) return
        val assetId = chain.getWeb3ChainId()

        stopEstimatedGasRefresh("restart")
        Timber.d("$TAG estimateGas start topic=$topic requestId=${sessionRequest?.request?.id} step=$step chain=${chain.chainId} assetId=$assetId from=${tx.from} to=${tx.to} value=${tx.value} dataLength=${tx.data?.length ?: 0}")
        estimateGasJob = tickerFlow(15.seconds)
            .onEach {
                if (processCompleted || step == Step.Done || step == Step.Sending) {
                    stopEstimatedGasRefresh("step_$step")
                    return@onEach
                }
                Timber.d("$TAG estimateGas tick topic=$topic requestId=${sessionRequest?.request?.id} step=$step chain=${chain.chainId}")
                asset = viewModel.refreshAsset(assetId)
                if (version == WalletConnect.Version.V2) {
                    try {
                        val r =
                            viewModel.estimateFee(
                                EstimateFeeRequest(
                                    assetId,
                                    null,
                                    tx.data,
                                    tx.from,
                                    tx.to,
                                    tx.value,
                                )
                            )
                        if (r.isSuccess.not()){
                            Timber.d("$TAG estimateGas result topic=$topic requestId=${sessionRequest?.request?.id} step=$step success=false errorCode=${r.errorCode} errorDescription=${r.errorDescription}")
                            step = Step.Error
                            ErrorHandler.handleMixinError(r.errorCode, r.errorDescription)
                            tipGas = null
                        } else {
                            tipGas = buildTipGas(chain.chainId, r.data!!)
                            Timber.d("$TAG estimateGas result topic=$topic requestId=${sessionRequest?.request?.id} step=$step success=true gasLimit=${tipGas?.gasLimit} maxFeePerGas=${tipGas?.maxFeePerGas} maxPriorityFeePerGas=${tipGas?.maxPriorityFeePerGas}")
                        }
                        if (tipGas != null) {
                            signData.tipGas = tipGas
                        }
                    } catch (e: Exception) {
                        Timber.e(e, "$TAG estimateGas exception topic=$topic requestId=${sessionRequest?.request?.id} step=$step")
                        Timber.e(e)
                    }
                }
            }
            .launchIn(lifecycleScope)
    }

    private fun doAfterPinComplete(pin: String) =
        lifecycleScope.launch {
            stopEstimatedGasRefresh("confirm")
            step = Step.Loading
            try {
                val error =
                    withContext(Dispatchers.IO) {
                        val wallet = viewModel.findWalletById(Web3Signer.currentWalletId)
                        val precheck = WalletConnect.evaluateSigningWallet(wallet, Web3Signer.currentWalletConnectAddresses())
                        if (precheck !is SigningWalletPrecheck.Eligible || (initialWalletId.isNotBlank() && precheck.walletId != initialWalletId)) {
                            if (version == WalletConnect.Version.V2) {
                                when (requestType) {
                                    RequestType.SessionProposal -> if (topic.isNotBlank()) WalletConnectV2.rejectSession(topic)
                                    RequestType.SessionRequest -> {
                                        val req = sessionRequest ?: viewModel.getV2SessionRequest(topic)
                                        if (req != null) {
                                            WalletConnectV2.rejectRequest("Unauthorized wallet", req, WalletConnect.CODE_SIGNING_BLOCKED)
                                        }
                                    }
                                    else -> {}
                                }
                            } else if (version == WalletConnect.Version.TIP) {
                                withContext(Dispatchers.Main) {
                                    onRejectAction?.invoke()
                                }
                            }
                            processCompleted = true
                            return@withContext if (precheck is SigningWalletPrecheck.Blocked) {
                                precheck.localizedMessage(requireContext())
                            } else {
                                getString(R.string.connect_wallet_failed)
                            }
                        }
                        if (version == WalletConnect.Version.V2 && requestType == RequestType.SessionRequest) {
                            val req = sessionRequest ?: viewModel.getV2SessionRequest(topic)
                            val guardResult = if (req == null) null else WalletConnectV2.validateSessionRequestForCurrentWallet(req, wallet)
                            if (guardResult !is SessionRequestGuardResult.Allowed) {
                                val msg = (guardResult as? SessionRequestGuardResult.Rejected)?.message ?: "Unauthorized session"
                                if (req != null) {
                                    WalletConnectV2.rejectRequest(msg, req, WalletConnect.CODE_SIGNING_BLOCKED)
                                }
                                processCompleted = true
                                return@withContext msg
                            }
                        }
                        if (onPinCompleteAction != null) {
                            onPinCompleteAction?.invoke(pin)
                        } else {
                            if (version == WalletConnect.Version.V2 && requestType == RequestType.SessionProposal) {
                                viewModel.verifyPin(requireContext(), pin)
                                val targetWalletId = selectedWalletId.ifBlank { Web3Signer.currentWalletId }
                                var switchedWallet = false
                                if (targetWalletId.isNotBlank() && targetWalletId != Web3Signer.currentWalletId) {
                                    val targetWallet = viewModel.findWalletById(targetWalletId)
                                    val targetRawAddresses = viewModel.getAddresses(targetWalletId)
                                    val targetPrecheck =
                                        WalletConnect.evaluateSigningWallet(
                                            targetWallet,
                                            targetRawAddresses.toWalletConnectAddresses(),
                                        )
                                    if (targetWallet == null || targetPrecheck !is SigningWalletPrecheck.Eligible) {
                                        if (topic.isNotBlank()) WalletConnectV2.rejectSession(topic)
                                        processCompleted = true
                                        return@withContext if (targetPrecheck is SigningWalletPrecheck.Blocked) {
                                            targetPrecheck.localizedMessage(requireContext())
                                        } else {
                                            getString(R.string.connect_wallet_failed)
                                        }
                                    }
                                    Web3Signer.setWallet(
                                        targetWallet.id,
                                        targetWallet.category,
                                        targetWallet.hasLocalPrivateKey,
                                    ) { queryWalletId ->
                                        if (queryWalletId == targetWallet.id) targetRawAddresses else emptyList()
                                    }
                                    defaultSharedPreferences.putString(
                                        Constants.Account.PREF_USED_WALLET,
                                        walletDestinationToJson(walletDestinationForWallet(targetWallet.id, targetWallet.category)),
                                    )
                                    WalletConnectV2.rebindProposal(topic, targetWallet.id)
                                    initialWalletId = targetWallet.id
                                    switchedWallet = true
                                }
                                val approveResult = approveWithPriv(ByteArray(0))
                                if (switchedWallet) {
                                    withContext(Dispatchers.Main) {
                                        reloadWebViewInClips()
                                    }
                                }
                                approveResult
                            } else {
                                val privateKey = viewModel.getWeb3Priv(requireContext(), pin, chain.assetId)
                                approveWithPriv(privateKey)
                            }
                        }
                    }
                if (error == null) {
                    step =
                        if (isSignEvmTransaction() || isSignSolanaTransaction() || isSendBitcoinTransfer()) {
                            try {
                                step = Step.Sending
                                val sendError =
                                    withContext(Dispatchers.IO) {
                                        val sessionRequest = this@WalletConnectBottomSheetDialogFragment.sessionRequest ?: return@withContext "sessionRequest is null"
                                        val signedTransactionData = this@WalletConnectBottomSheetDialogFragment.signedTransactionData ?: return@withContext "signedTransactionData is null"
                                        Timber.d("$TAG sendTransaction start topic=$topic requestId=${sessionRequest.request.id} step=${Step.Sending} chain=${chain.chainId}")
                                        viewModel.sendTransaction(signedTransactionData, chain, sessionRequest, account, null)
                                    }
                                if (sendError == null) {
                                    Timber.d("$TAG sendTransaction success topic=$topic requestId=${sessionRequest?.request?.id} step=$step chain=${chain.chainId}")
                                    processCompleted = true
                                    RxBus.publish(WCChangeEvent())
                                    Step.Done
                                } else {
                                    Timber.d("$TAG sendTransaction error topic=$topic requestId=${sessionRequest?.request?.id} step=$step chain=${chain.chainId} error=$sendError")
                                    errorInfo = sendError
                                    Step.Error
                                }
                            } catch (e: Exception) {
                                handleException(e)
                                Step.Error
                            }
                        } else {
                            processCompleted = true
                            RxBus.publish(WCChangeEvent())
                            defaultSharedPreferences.putLong(
                                Constants.BIOMETRIC_PIN_CHECK,
                                System.currentTimeMillis(),
                            )
                            Step.Done
                        }
                } else {
                    errorInfo = error
                    step = Step.Error
                }
            } catch (e: Exception) {
                handleException(e)
            }
        }

    private suspend fun approveWithPriv(priv: ByteArray): String? {
        when (version) {
            WalletConnect.Version.V2 -> {
                when (requestType) {
                    RequestType.Connect -> {}
                    RequestType.SessionProposal -> {
                        WalletConnectV2.approveSession(topic)
                    }
                    RequestType.SessionRequest -> {
                        val signData = this.signData ?: return "SignData is null"
                        signedTransactionData =
                            WalletConnectV2.approveRequest(
                                priv,
                                chain,
                                topic,
                                signData,
                                {
                                    val latestBlockhash = rpc.getLatestBlockhash() ?: throw IllegalArgumentException("failed to get blockhash")
                                    return@approveRequest latestBlockhash
                                },
                                { address ->
                                    val nonce = rpc.nonceAt(chain.assetId, address) ?: throw IllegalArgumentException("failed to get nonce")
                                    return@approveRequest nonce
                                },
                                { address ->
                                    viewModel.outputsByAddress(address, Chain.Bitcoin.assetId)
                                },
                                { rawTx ->
                                    viewModel.estimateBitcoinFee(rawTx)
                                },
                            )
                    }
                    RequestType.Pay -> {}
                }
            }
            WalletConnect.Version.TIP -> {
                Timber.e("$TAG wcActionWithPriv")
            }
        }
        return null
    }

    private fun reject() {
        when (version) {
            WalletConnect.Version.V2 -> {
                when (requestType) {
                    RequestType.Connect -> {}
                    RequestType.SessionProposal -> {
                        WalletConnectV2.rejectSession(topic)
                    }
                    RequestType.SessionRequest -> {
                        WalletConnectV2.rejectRequest(topic = topic)
                    }
                    RequestType.Pay -> {}
                }
            }
            WalletConnect.Version.TIP -> {
                Timber.e("$TAG wcActionWithPriv")
            }
        }
    }

    private fun handleException(e: Exception) {
        errorInfo =
            when (e) {
                is TipNetworkException -> {
                    "code: ${e.error.code}, message: ${e.error.description}"
                }
                is WalletConnectException -> {
                    "code: ${e.code}, message: ${e.message}"
                }
                is RpcException -> {
                    solanaErrorHandler.reset()
                        .addHandler(JupiterErrorHandler(e.rawResponse))
                        .addHandler(RaydiumErrorHandler(e.rawResponse))
                        .addHandler(ProgramErrorHandler(e.rawResponse))
                        .start(requireContext())
                }
                else -> {
                    ErrorHandler.getErrorMessage(e)
                }
            }
        reportException("$TAG handleException", e)
        Timber.e(e)
        step = Step.Error
    }

    private fun handleException(e: Throwable) {
        errorInfo = ErrorHandler.getErrorMessage(e)
        reportException("$TAG handleException", e)
        step = Step.Error
    }

    private fun accountFor(chain: Chain): String =
        when (chain) {
            Chain.Solana -> Web3Signer.solanaAddress
            Chain.Bitcoin -> Web3Signer.btcAddress
            else -> Web3Signer.evmAddress
        }

    private fun proposalAccountText(sessionProposal: Wallet.Model.SessionProposal): String {
        return formatProposalAccountText(
            sessionProposal.getProposalChainIds(),
            WalletConnectAddresses(
                evm = Web3Signer.evmAddress,
                solana = Web3Signer.solanaAddress,
                bitcoin = Web3Signer.btcAddress,
            ),
        )
    }

    private fun isSignEvmTransaction() = signData != null && signData?.signMessage is WCEthereumTransaction

    private fun isSignSolanaTransaction() = signData != null && signData?.signMessage is VersionedTransactionCompat

    private fun isSendBitcoinTransfer() = signData != null && signData?.signMessage is WcBitcoinSendTransfer

    private val bottomSheetBehaviorCallback =
        object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(
                bottomSheet: View,
                newState: Int,
            ) {
                when (newState) {
                    BottomSheetBehavior.STATE_HIDDEN -> dismiss()
                    else -> {}
                }
            }

            override fun onSlide(
                bottomSheet: View,
                slideOffset: Float,
            ) {
            }
        }

    fun setOnPinComplete(callback: suspend (String) -> String?): WalletConnectBottomSheetDialogFragment {
        onPinCompleteAction = callback
        return this
    }

    fun setOnReject(callback: () -> Unit): WalletConnectBottomSheetDialogFragment {
        onRejectAction = callback
        return this
    }

    private var onPinCompleteAction: (suspend (String) -> String?)? = null
    private var onRejectAction: (() -> Unit)? = null

    fun getBiometricInfo() =
        BiometricInfo(
            getString(R.string.Verify_by_Biometric),
            "",
            "",
        )

    private fun openWalletSelector() {
        if (step != Step.Input || version != WalletConnect.Version.V2 || isSigningBlocked) return
        if (parentFragmentManager.findFragmentByTag(WalletConnectWalletSelectBottomSheetDialogFragment.TAG) != null) return
        WalletConnectWalletSelectBottomSheetDialogFragment
            .newInstance(
                topic = topic,
                selectedWalletId = selectedWalletId.ifBlank { Web3Signer.currentWalletId },
            )
            .show(parentFragmentManager, WalletConnectWalletSelectBottomSheetDialogFragment.TAG)
    }

    private fun switchWallet() {
        if (version == WalletConnect.Version.V2 && topic.isNotBlank() && !processCompleted) {
            WalletConnectV2.rejectSession(topic)
        }
        processCompleted = true
        MainActivity.showWallet(requireContext(), openWalletSelector = true)
        dismiss()
    }

    private fun showPin() {
        lifecycleScope.launch {
            val wallet = viewModel.findWalletById(Web3Signer.currentWalletId)
            val precheck = WalletConnect.evaluateSigningWallet(wallet, Web3Signer.currentWalletConnectAddresses())
            val walletChanged = initialWalletId.isNotBlank() && wallet?.id != initialWalletId
            if (requestType == RequestType.SessionProposal) {
                val proposalMismatch =
                    version == WalletConnect.Version.V2 &&
                        precheck is SigningWalletPrecheck.Eligible &&
                        !WalletConnectV2.isProposalBoundToWallet(topic, precheck.walletId)
                val targetWalletId = selectedWalletId.ifBlank { initialWalletId }
                val targetPrecheck =
                    if (version == WalletConnect.Version.V2 && targetWalletId.isNotBlank() && targetWalletId != wallet?.id) {
                        val targetWallet = viewModel.findWalletById(targetWalletId)
                        val targetAddresses = viewModel.getAddresses(targetWalletId).toWalletConnectAddresses()
                        WalletConnect.evaluateSigningWallet(targetWallet, targetAddresses)
                    } else {
                        precheck
                    }
                if (precheck !is SigningWalletPrecheck.Eligible ||
                    targetPrecheck !is SigningWalletPrecheck.Eligible ||
                    walletChanged ||
                    proposalMismatch
                ) {
                    if (version == WalletConnect.Version.V2 && topic.isNotBlank()) {
                        WalletConnectV2.rejectSession(topic)
                    } else if (version == WalletConnect.Version.TIP) {
                        onRejectAction?.invoke()
                    }
                    processCompleted = true
                    isSigningBlocked = true
                    errorInfo =
                        if (targetPrecheck is SigningWalletPrecheck.Blocked) {
                            targetPrecheck.localizedMessage(requireContext())
                        } else if (precheck is SigningWalletPrecheck.Blocked) {
                            precheck.localizedMessage(requireContext())
                        } else {
                            getString(R.string.connect_wallet_failed)
                        }
                    step = Step.Error
                    return@launch
                }
            } else if (requestType == RequestType.SessionRequest) {
                if (version == WalletConnect.Version.V2) {
                    val req = sessionRequest ?: viewModel.getV2SessionRequest(topic)
                    val guardResult = if (req == null) null else WalletConnectV2.validateSessionRequestForCurrentWallet(req, wallet)
                    if (walletChanged || guardResult !is SessionRequestGuardResult.Allowed) {
                        val msg =
                            if (precheck is SigningWalletPrecheck.Blocked) {
                                precheck.localizedMessage(requireContext())
                            } else {
                                (guardResult as? SessionRequestGuardResult.Rejected)?.message ?: getString(R.string.Data_error)
                            }
                        if (req != null) {
                            WalletConnectV2.rejectRequest(msg, req, WalletConnect.CODE_SIGNING_BLOCKED)
                        }
                        processCompleted = true
                        toast(msg)
                        dismiss()
                        return@launch
                    }
                } else if (version == WalletConnect.Version.TIP) {
                    if (precheck !is SigningWalletPrecheck.Eligible ||
                        walletChanged ||
                        (WalletConnectTIP.walletId != null && WalletConnectTIP.walletId != precheck.walletId)
                    ) {
                        val msg =
                            if (precheck is SigningWalletPrecheck.Blocked) {
                                precheck.localizedMessage(requireContext())
                            } else {
                                getString(R.string.Data_error)
                            }
                        processCompleted = true
                        onRejectAction?.invoke()
                        toast(msg)
                        dismiss()
                        return@launch
                    }
                }
            }

            PinInputBottomSheetDialogFragment.newInstance(biometricInfo = getBiometricInfo(), from = 1).setOnPinComplete { pin ->
                lifecycleScope.launch(
                    CoroutineExceptionHandler { _, error ->
                        handleException(error)
                    },
                ) {
                    doAfterPinComplete(pin)
                }
            }.showNow(parentFragmentManager, PinInputBottomSheetDialogFragment.TAG)
        }
    }
}

fun showWalletConnectBottomSheetDialogFragment(
    tip: Tip,
    fragmentActivity: FragmentActivity,
    requestType: RequestType,
    version: WalletConnect.Version,
    topic: String?,
    onReject: (() -> Unit)? = null,
    callback: (suspend (ByteArray) -> Unit)? = null,
) {
    val wcBottomSheet = WalletConnectBottomSheetDialogFragment.newInstance(requestType, version, topic)
    callback?.let {
        wcBottomSheet.setOnPinComplete { pin ->
            val result = tip.getOrRecoverTipPriv(fragmentActivity, pin)
            if (result.isSuccess) {
                val spendKey = tip.getSpendPrivFromEncryptedSalt(
                    tip.getMnemonicFromEncryptedPreferences(fragmentActivity),
                    tip.getEncryptedSalt(fragmentActivity),
                    pin,
                    result.getOrThrow(),
                )
                callback.invoke(spendKey)
                return@setOnPinComplete null
            } else {
                val e = result.exceptionOrNull()
                val errorInfo = e?.stackTraceToString()
                Timber.d(
                    "${
                        when (version) {
                            WalletConnect.Version.V2 -> WalletConnectV2.TAG
                            else -> WalletConnectTIP.TAG
                        }
                    } $errorInfo",
                )
                return@setOnPinComplete if (e is TipNetworkException) {
                    "code: ${e.error.code}, message: ${e.error.description}"
                } else {
                    e?.let { ErrorHandler.getErrorMessage(it) }
                }
            }
        }
    }
    onReject?.let {
        wcBottomSheet.setOnReject(it)
    }
    wcBottomSheet.showNow(
        fragmentActivity.supportFragmentManager,
        WalletConnectBottomSheetDialogFragment.TAG,
    )
}
