package one.mixin.android.ui.tip

import android.annotation.SuppressLint
import android.app.Dialog
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.Constants.ChainId.ETHEREUM_CHAIN_ID
import one.mixin.android.Constants.ChainId.PEARL_CHAIN_ID
import one.mixin.android.Constants.ChainId.SOLANA_CHAIN_ID
import one.mixin.android.Constants.ChainId.TRON_CHAIN_ID
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.handleMixinResponse
import one.mixin.android.api.request.RegisterRequest
import one.mixin.android.api.service.AccountService
import one.mixin.android.crypto.initFromSeedAndSign
import one.mixin.android.crypto.newKeyPairFromSeed
import one.mixin.android.databinding.FragmentCheckRegisterBottomSheetBinding
import one.mixin.android.event.TipEvent
import one.mixin.android.extension.hexString
import one.mixin.android.extension.toHex
import one.mixin.android.extension.toast
import one.mixin.android.job.TipCounterSyncedLiveData
import one.mixin.android.job.updateAccount
import one.mixin.android.session.Session
import one.mixin.android.tip.Tip
import one.mixin.android.tip.exception.TipException
import one.mixin.android.ui.common.biometric.BiometricBottomSheetDialogFragment
import one.mixin.android.ui.common.biometric.BiometricInfo
import one.mixin.android.ui.common.biometric.BiometricLayout
import one.mixin.android.ui.logs.LogViewerBottomSheet
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.getMixinErrorStringByCode
import one.mixin.android.util.reportException
import one.mixin.android.util.viewBinding
import one.mixin.android.vo.Account
import one.mixin.android.web3.js.Web3Signer
import one.mixin.android.widget.BottomSheet
import timber.log.Timber
import javax.inject.Inject

@AndroidEntryPoint
class CheckRegisterBottomSheetDialogFragment : BiometricBottomSheetDialogFragment() {
    companion object {
        const val TAG = "CheckRegisterBottomSheetDialogFragment"

        fun newInstance() = CheckRegisterBottomSheetDialogFragment()
    }

    private val binding by viewBinding(FragmentCheckRegisterBottomSheetBinding::inflate)

    @Inject
    lateinit var tip: Tip

    @Inject
    lateinit var accountService: AccountService

    @Inject
    lateinit var tipCounterSynced: TipCounterSyncedLiveData

    @Inject
    lateinit var tipFlowInteractor: TipFlowInteractor

    @SuppressLint("RestrictedApi")
    override fun setupDialog(
        dialog: Dialog,
        style: Int,
    ) {
        super.setupDialog(dialog, style)
        AnalyticsTracker.trackLoginPinVerify("pin_verify")
        Timber.e("$TAG setupDialog")
        contentView = binding.root
        (dialog as BottomSheet).apply {
            setCustomView(contentView)
            dismissClickOutside = false
        }
        setBiometricLayout()
        binding.titleView.setOnLongClickListener {
            LogViewerBottomSheet.newInstance().showNow(parentFragmentManager, LogViewerBottomSheet.TAG)
            true
        }
        binding.titleView.rightIv.isVisible = false
        binding.biometricLayout.measureAllChildren = false
        binding.biometricLayout.pin.isEnabled = false
        syncAccount()
    }

    private fun syncAccount() =
        lifecycleScope.launch {
            binding.biometricLayout.showPb()
            handleMixinResponse(
                invokeNetwork = { accountService.getMeSuspend() },
                successBlock = {
                    val account = it.data
                    if (account == null) {
                        binding.biometricLayout.showErrorInfo("account is null", true, errorAction = BiometricLayout.ErrorAction.Close)
                        return@handleMixinResponse
                    }
                    withContext(Dispatchers.IO) {
                        updateAccount(account)
                    }
                    if (account.hasSafe) {
                        AnalyticsTracker.trackLoginEnd()
                        dismiss()
                        return@handleMixinResponse
                    }
                    checkTipCounter(account)
                },
                exceptionBlock = { t ->
                    Timber.e("TIP $TAG sync account ${t.stackTraceToString()}")
                    showErrorWhenRefreshAccountFailed(t.message ?: "refresh account failed")
                    return@handleMixinResponse false
                },
                failureBlock = {
                    val error = requireNotNull(it.error)
                    val errorCode = error.code
                    val errorDescription = error.description
                    val errStr = requireContext().getMixinErrorStringByCode(errorCode, errorDescription)
                    Timber.e("TIP $TAG sync account errorString $errStr")
                    showErrorWhenRefreshAccountFailed(errStr)
                    return@handleMixinResponse true
                },
            )
        }

    private suspend fun checkTipCounter(account: Account) {
        if (!isAdded || dialog == null) return
        binding.biometricLayout.showPb()
        try {
            var hasTipEvent = false
            withContext(Dispatchers.IO) {
                tip.checkCounter(
                    account.tipCounter,
                    onNodeCounterNotEqualServer = { nodeMaxCounter, failedSigners ->
                        hasTipEvent = true
                        RxBus.publish(TipEvent(nodeMaxCounter, failedSigners))
                        withContext(Dispatchers.Main) {
                            if (isAdded) dismiss()
                        }
                    },
                    onNodeCounterInconsistency = { nodeMaxCounter, failedSigners ->
                        hasTipEvent = true
                        RxBus.publish(TipEvent(nodeMaxCounter, failedSigners))
                        withContext(Dispatchers.Main) {
                            if (isAdded) dismiss()
                        }
                    },
                )
            }.getOrThrow()
            if (hasTipEvent) return

            tipCounterSynced.synced = true
            if (!isAdded || dialog == null) return
            binding.biometricLayout.pin.isEnabled = true
            binding.biometricLayout.showPin(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = "TIP $TAG checkCounter ${e.stackTraceToString()}"
            Timber.e(msg)
            reportException(msg, e)
            showErrorWhenCheckCounterFailed(e.message?.takeIf { it.isNotBlank() } ?: "checkCounter failed", account)
        }
    }

    private suspend fun registerPublicKey(pin: String) {
        try {
            val meResp = accountService.getMeSuspend()
            if (meResp.isSuccess) {
                val account = requireNotNull(meResp.data) { "required account can not be null" }
                Session.storeAccount(account)
                if (account.hasSafe) {
                    finishSafeRegistration(pin)
                    return
                }
            } else {
                val error = requireNotNull(meResp.error)
                val errorCode = error.code
                val errorDescription = error.description
                val errStr = requireContext().getMixinErrorStringByCode(errorCode, errorDescription)
                val msg = "TIP $TAG sync account before register public key errorString $errStr"
                Timber.e(msg)
                reportException(TipException(msg))
                showErrorWhenRegisterFailed(pin, errStr)
                return
            }

            val seed = tip.getOrRecoverTipPriv(requireContext(), pin).getOrThrow()
            val spendSeed = tip.getSpendPriv(requireContext(), seed)
            val saltBase64 = tip.getEncryptSalt(requireContext(), pin, seed, Session.isAnonymous())
            val spendKeyPair = newKeyPairFromSeed(spendSeed)
            val edKey = tip.getMnemonicEdKey(requireContext(), pin, seed)
            val selfId = requireNotNull(Session.getAccountId()) { "self userId can not be null at this step" }
            val resp =
                bottomViewModel.registerPublicKey(
                    registerRequest =
                        RegisterRequest(
                            publicKey = spendKeyPair.publicKey.toHex(),
                            signature = Session.getRegisterSignature(selfId, spendSeed),
                            pin = bottomViewModel.getEncryptedTipBody(selfId, spendKeyPair.publicKey.toHex(), pin),
                            salt = saltBase64,
                            masterPublicHex = edKey.publicKey.hexString(),
                            masterSignatureHex = initFromSeedAndSign(edKey.privateKey.toTypedArray().toByteArray(), selfId.toByteArray()).hexString()
                        ),
                )
            if (resp.isSuccess) {
                val account = requireNotNull(resp.data) { "required account can not be null" }
                Session.storeAccount(account)
                finishSafeRegistration(pin)
            } else {
                val error = requireNotNull(resp.error)
                val errorCode = error.code
                val errorDescription = error.description
                val errStr = requireContext().getMixinErrorStringByCode(errorCode, errorDescription)
                val msg = "TIP $TAG register public key errorString $errStr"
                Timber.e(msg)
                reportException(TipException(msg))
                showErrorWhenRegisterFailed(pin, errStr)
            }
        } catch (e: Exception) {
            val msg = "TIP $TAG register public key ${e.stackTraceToString()}"
            Timber.e(msg)
            reportException(msg, e)
            showErrorWhenRegisterFailed(pin, e.message ?: "register public key failed, please retry")
        }
    }

    private suspend fun finishSafeRegistration(pin: String) {
        if (tipFlowInteractor.ensureClassicWallet(requireContext(), pin) == null) {
            showErrorWhenRegisterFailed(pin, getString(R.string.Save_failure))
            return
        }
        val solAddress = bottomViewModel.getTipAddress(requireContext(), pin, SOLANA_CHAIN_ID)
        Web3Signer.updateAddress(Web3Signer.JsSignerNetwork.Solana.name, solAddress)
        val evmAddress = bottomViewModel.getTipAddress(requireContext(), pin, ETHEREUM_CHAIN_ID)
        Web3Signer.updateAddress(Web3Signer.JsSignerNetwork.Ethereum.name, evmAddress)
        val pearlAddress = bottomViewModel.getTipAddress(requireContext(), pin, PEARL_CHAIN_ID)
        Web3Signer.updateAddress(Web3Signer.JsSignerNetwork.Pearl.name, pearlAddress)
        val tronAddress = bottomViewModel.getTipAddress(requireContext(), pin, TRON_CHAIN_ID)
        Web3Signer.updateAddress(Web3Signer.JsSignerNetwork.Tron.name, tronAddress)
        dismiss()
        AnalyticsTracker.trackLoginEnd()
        toast(R.string.Successful)
    }

    private fun showErrorWhenRefreshAccountFailed(errorString: String) {
        if (!isAdded) return
        binding.biometricLayout.apply {
            showErrorInfo(errorString, true, errorAction = BiometricLayout.ErrorAction.RetryPin)
            errorBtn.setOnClickListener {
                showPin(true)
                syncAccount()
            }
        }
    }

    private fun showErrorWhenCheckCounterFailed(
        errorString: String,
        account: Account,
    ) {
        if (!isAdded || dialog == null) return
        binding.biometricLayout.apply {
            showErrorInfo(errorString, true, errorAction = BiometricLayout.ErrorAction.RetryPin)
            errorBtn.setOnClickListener {
                lifecycleScope.launch {
                    checkTipCounter(account)
                }
            }
        }
    }

    private fun showErrorWhenRegisterFailed(
        pin: String,
        errorString: String,
    ) {
        if (!isAdded) return
        binding.biometricLayout.apply {
            showErrorInfo(errorString, true, errorAction = BiometricLayout.ErrorAction.RetryPin)
            errorBtn.setOnClickListener {
                lifecycleScope.launch {
                    showPb()
                    registerPublicKey(pin)
                }
            }
        }
    }

    override suspend fun invokeNetwork(pin: String): MixinResponse<*> {
        return bottomViewModel.verifyPin(pin)
    }

    override fun doWhenInvokeNetworkSuccess(
        response: MixinResponse<*>,
        pin: String,
    ): Boolean {
        lifecycleScope.launch {
            registerPublicKey(pin)
        }
        return false
    }

    override fun getBiometricInfo() =
        BiometricInfo(
            getString(R.string.Verify_by_Biometric),
            "",
            "",
        )
}
