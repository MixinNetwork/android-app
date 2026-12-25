package one.mixin.android.ui.common

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.View
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.Constants
import one.mixin.android.Constants.ChainId.BITCOIN_CHAIN_ID
import one.mixin.android.Constants.ChainId.PEARL_CHAIN_ID
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.request.web3.WalletRequest
import one.mixin.android.api.request.web3.Web3AddressRequest
import one.mixin.android.crypto.CryptoWalletHelper
import one.mixin.android.crypto.TronKeyGenerator
import one.mixin.android.databinding.FragmentLoginVerifyBottomSheetBinding
import one.mixin.android.databinding.ViewLoginVerifyMoreBottomBinding
import one.mixin.android.event.TipEvent
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.openUrl
import one.mixin.android.extension.putBoolean
import one.mixin.android.job.TipCounterSyncedLiveData
import one.mixin.android.repository.Web3Repository
import one.mixin.android.session.Session
import one.mixin.android.tip.Tip
import one.mixin.android.tip.bip44.Bip44Path
import one.mixin.android.ui.common.biometric.BiometricBottomSheetDialogFragment
import one.mixin.android.ui.common.biometric.BiometricInfo
import one.mixin.android.ui.common.biometric.BiometricLayout
import one.mixin.android.ui.logs.LogViewerBottomSheet
import one.mixin.android.ui.setting.SettingActivity
import one.mixin.android.ui.tip.TipFlowInteractor
import one.mixin.android.ui.wallet.signUtxoAddressMessage
import one.mixin.android.ui.wallet.validateWalletAddressUpdateResponse
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.reportException
import one.mixin.android.util.viewBinding
import one.mixin.android.vo.Account
import one.mixin.android.vo.WalletCategory
import one.mixin.android.web3.js.Web3Signer
import one.mixin.android.widget.BottomSheet
import org.web3j.utils.Numeric
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject

@AndroidEntryPoint
class LoginVerifyBottomSheetDialogFragment : BiometricBottomSheetDialogFragment() {
    companion object {
        const val TAG = "LoginVerifyBottomSheetDialogFragment"
        private const val ARGS_HIDE_MORE_MENU = "args_hide_more_menu"

        fun newInstance() = LoginVerifyBottomSheetDialogFragment()
    }

    private val binding by viewBinding(FragmentLoginVerifyBottomSheetBinding::inflate)

    @Inject
    lateinit var tip: Tip

    @Inject
    lateinit var tipCounterSynced: TipCounterSyncedLiveData

    @Inject
    lateinit var web3Repository: Web3Repository

    @Inject
    lateinit var tipFlowInteractor: TipFlowInteractor

    @SuppressLint("RestrictedApi")
    override fun setupDialog(
        dialog: Dialog,
        style: Int,
    ) {
        super.setupDialog(dialog, style)
        Timber.e("LoginVerifyBottomSheetDialogFragment setupDialog")
        contentView = binding.root
        (dialog as BottomSheet).apply {
            setCustomView(contentView)
            dismissClickOutside = false
        }
        setBiometricLayout()
        binding.biometricLayout.apply {
            pin.isEnabled = false
            measureAllChildren = false
        }
        binding.debug.setOnLongClickListener{
            LogViewerBottomSheet.newInstance().showNow(parentFragmentManager, LogViewerBottomSheet.TAG)
            true
        }
        binding.more.isVisible = arguments?.getBoolean(ARGS_HIDE_MORE_MENU) != true
        binding.more.setOnClickListener {
            showMoreMenu()
        }
        binding.support.setOnClickListener {
            context?.openUrl(
                Constants.HelpLink.CUSTOMER_SERVICE,
                source = AnalyticsTracker.CustomerServiceSource.LOGIN_PIN_VERIFY,
            )
        }
        lifecycleScope.launch {
            checkTipCounter(Session.getAccount()!!)
        }
    }

    fun hideMoreMenu() {
        val args = arguments ?: Bundle().also { arguments = it }
        args.putBoolean(ARGS_HIDE_MORE_MENU, true)
        if (dialog != null) {
            binding.more.isVisible = false
        }
    }

    private fun showMoreMenu() {
        if (!isAdded || arguments?.getBoolean(ARGS_HIDE_MORE_MENU) == true) return
        val builder = BottomSheet.Builder(requireActivity())
        val view: View =
            View.inflate(
                ContextThemeWrapper(requireActivity(), R.style.Custom),
                R.layout.view_login_verify_more_bottom,
                null,
            )
        val menuBinding = ViewLoginVerifyMoreBottomBinding.bind(view)
        builder.setCustomView(menuBinding.root)
        val bottomSheet = builder.create()
        menuBinding.closeIv.setOnClickListener { bottomSheet.dismiss() }
        menuBinding.forgetPinTv.setOnClickListener {
            context?.openUrl(getString(R.string.forget_pin_help_url))
            bottomSheet.dismiss()
        }
        menuBinding.switchAccountTv.setOnClickListener {
            bottomSheet.dismiss()
            dismissAllowingStateLoss()
            MixinApplication.get().closeAndClear(force = true)
        }
        menuBinding.logsTv.setOnClickListener {
            bottomSheet.dismiss()
            context?.let(SettingActivity::showPinLogs)
        }
        bottomSheet.show()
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

    override suspend fun invokeNetwork(pin: String): MixinResponse<*> {
        val r = bottomViewModel.verifyPin(pin)
        if (r.isSuccess) {
            if (tipFlowInteractor.ensureClassicWallet(requireContext(), pin) == null) {
                return MixinResponse<Any>(IllegalStateException(getString(R.string.Save_failure)))
            }
            MixinApplication.appContext.defaultSharedPreferences.putBoolean(Constants.Account.PREF_WEB3_ADDRESSES_SYNCED, true)
            addUtxoAddressesIfNeeded(pin)?.let { return it }
            synchronizeSelectedWalletSigner()
            AnalyticsTracker.trackLoginEnd()
        }
        return r
    }

    private suspend fun synchronizeSelectedWalletSigner() {
        val expectedWalletId = Web3Signer.currentWalletIdSnapshot()
        val selectedWallet = expectedWalletId
            .takeIf(String::isNotBlank)
            ?.let { walletId -> web3Repository.findWalletById(walletId) }
        val wallet = selectedWallet ?: web3Repository.getClassicWalletId()
            ?.let { walletId -> web3Repository.findWalletById(walletId) }
            ?: return
        val addresses = web3Repository.getAddresses(wallet.id)
        Web3Signer.setWalletIfCurrent(expectedWalletId, wallet.id, wallet.category) { queryWalletId ->
            if (queryWalletId == wallet.id) addresses else emptyList()
        }
    }

    private suspend fun addUtxoAddressesIfNeeded(pin: String): MixinResponse<*>? {
        if (!defaultSharedPreferences.getBoolean(Constants.Account.PREF_WEB3_ADDRESSES_SYNCED, false)) return null
        val wallets = web3Repository.getAllWallets().filter { walletItem ->
            walletItem.category == WalletCategory.CLASSIC.value ||
                (walletItem.category == WalletCategory.IMPORTED_MNEMONIC.value && walletItem.hasLocalPrivateKey)
        }
        if (wallets.isEmpty()) {
            return null
        }
        val hasAnyMissingUtxoAddress: Boolean = wallets.any { walletItem ->
            val addresses = web3Repository.getAddresses(walletItem.id)
            CryptoWalletHelper.hasMissingUtxoAddress(
                chainIds = addresses.map { it.chainId },
            )
        }
        if (!hasAnyMissingUtxoAddress) {
            return null
        }
        val spendKey: ByteArray = bottomViewModel.getSpendKey(requireContext(), pin)
        for (walletItem in wallets) {
            val localAddresses = web3Repository.getAddresses(walletItem.id)
            val derivationIndex = CryptoWalletHelper.extractIndexFromPaths(localAddresses.map { it.path }) ?: 0
            val hasBtcAddress: Boolean = localAddresses.any { it.chainId == BITCOIN_CHAIN_ID }
            val hasPearlAddress: Boolean = localAddresses.any { it.chainId == PEARL_CHAIN_ID }
            val hasLitecoinAddress: Boolean = localAddresses.any { it.chainId == Constants.ChainId.Litecoin }
            val hasTronAddress: Boolean = localAddresses.any { it.chainId == Constants.ChainId.TRON_CHAIN_ID }
            if (hasBtcAddress && hasPearlAddress && hasLitecoinAddress && hasTronAddress) {
                continue
            }
            val now: Instant = Instant.now()
            val userId: String = requireNotNull(Session.getAccountId())
            val mnemonic: String? = if (walletItem.category == WalletCategory.CLASSIC.value) {
                null
            } else {
                val decryptedMnemonic = CryptoWalletHelper.getWeb3Mnemonic(requireContext(), spendKey, walletItem.id)
                when (importedMnemonicBackfillAction(walletItem.category, decryptedMnemonic)) {
                    ImportedMnemonicBackfillAction.PROCESS -> requireNotNull(decryptedMnemonic)
                    ImportedMnemonicBackfillAction.SKIP -> continue
                }
            }
            val addressRequests = mutableListOf<Web3AddressRequest>()
            if (!hasBtcAddress) {
                val btcWallet: Pair<String, ByteArray> = if (walletItem.category == WalletCategory.CLASSIC.value) {
                    val btcAddress: String = bottomViewModel.getTipAddress(
                        requireContext(),
                        pin,
                        BITCOIN_CHAIN_ID,
                        derivationIndex,
                    )
                    val btcPrivateKey: ByteArray = bottomViewModel.getTipPrivateKey(
                        requireContext(),
                        pin,
                        BITCOIN_CHAIN_ID,
                        derivationIndex,
                    )
                    Pair(btcAddress, btcPrivateKey)
                } else {
                    val importedMnemonic = requireNotNull(mnemonic)
                    val derivedWallet = CryptoWalletHelper.mnemonicToBitcoinSegwitWallet(importedMnemonic, index = derivationIndex)
                    Pair(derivedWallet.address, Numeric.hexStringToByteArray(derivedWallet.privateKey))
                }
                val message = "${btcWallet.first}\n$userId\n${now.epochSecond}"
                val signature = try {
                    signUtxoAddressMessage(btcWallet.second, message, BITCOIN_CHAIN_ID)
                } finally {
                    btcWallet.second.fill(0)
                }
                addressRequests += Web3AddressRequest(
                    destination = btcWallet.first,
                    chainId = BITCOIN_CHAIN_ID,
                    path = Bip44Path.bitcoinSegwitPathString(derivationIndex),
                    signature = signature,
                    timestamp = now.toString(),
                )
            }
            if (!hasPearlAddress) {
                val pearlWallet: Pair<String, ByteArray> = if (walletItem.category == WalletCategory.CLASSIC.value) {
                    val pearlAddress: String = bottomViewModel.getTipAddress(
                        requireContext(),
                        pin,
                        PEARL_CHAIN_ID,
                        derivationIndex,
                    )
                    val pearlPrivateKey: ByteArray = bottomViewModel.getTipPrivateKey(
                        requireContext(),
                        pin,
                        PEARL_CHAIN_ID,
                        derivationIndex,
                    )
                    Pair(pearlAddress, pearlPrivateKey)
                } else {
                    val importedMnemonic = requireNotNull(mnemonic)
                    val derivedWallet = CryptoWalletHelper.mnemonicToPearlWallet(importedMnemonic, index = derivationIndex)
                    Pair(derivedWallet.address, Numeric.hexStringToByteArray(derivedWallet.privateKey))
                }
                val message = "${pearlWallet.first}\n$userId\n${now.epochSecond}"
                val signature = try {
                    signUtxoAddressMessage(pearlWallet.second, message, PEARL_CHAIN_ID)
                } finally {
                    pearlWallet.second.fill(0)
                }
                addressRequests += Web3AddressRequest(
                    destination = pearlWallet.first,
                    chainId = PEARL_CHAIN_ID,
                    path = Bip44Path.pearlPathString(derivationIndex),
                    signature = signature,
                    timestamp = now.toString(),
                )
            }
            if (!hasLitecoinAddress) {
                val litecoinWallet: Pair<String, ByteArray> = if (walletItem.category == WalletCategory.CLASSIC.value) {
                    val litecoinAddress: String = bottomViewModel.getTipAddress(
                        requireContext(),
                        pin,
                        Constants.ChainId.Litecoin,
                        derivationIndex,
                    )
                    val litecoinPrivateKey: ByteArray = bottomViewModel.getTipPrivateKey(
                        requireContext(),
                        pin,
                        Constants.ChainId.Litecoin,
                        derivationIndex,
                    )
                    Pair(litecoinAddress, litecoinPrivateKey)
                } else {
                    val importedMnemonic = requireNotNull(mnemonic)
                    val derivedWallet = CryptoWalletHelper.mnemonicToLitecoinWallet(importedMnemonic, index = derivationIndex)
                    Pair(derivedWallet.address, Numeric.hexStringToByteArray(derivedWallet.privateKey))
                }
                val message = "${litecoinWallet.first}\n$userId\n${now.epochSecond}"
                val signature = try {
                    signUtxoAddressMessage(litecoinWallet.second, message, Constants.ChainId.Litecoin)
                } finally {
                    litecoinWallet.second.fill(0)
                }
                addressRequests += Web3AddressRequest(
                    destination = litecoinWallet.first,
                    chainId = Constants.ChainId.Litecoin,
                    path = Bip44Path.litecoinSegwitPathString(derivationIndex),
                    signature = signature,
                    timestamp = now.toString(),
                )
            }
            if (!hasTronAddress) {
                val tronWallet: Pair<String, ByteArray> = if (walletItem.category == WalletCategory.CLASSIC.value) {
                    val tronAddress: String = bottomViewModel.getTipAddress(
                        requireContext(),
                        pin,
                        Constants.ChainId.TRON_CHAIN_ID,
                        derivationIndex,
                    )
                    val tronPrivateKey: ByteArray = bottomViewModel.getTipPrivateKey(
                        requireContext(),
                        pin,
                        Constants.ChainId.TRON_CHAIN_ID,
                        derivationIndex,
                    )
                    Pair(tronAddress, tronPrivateKey)
                } else {
                    val importedMnemonic = requireNotNull(mnemonic)
                    val derivedWallet = CryptoWalletHelper.mnemonicToTronWallet(importedMnemonic, index = derivationIndex)
                    Pair(derivedWallet.address, Numeric.hexStringToByteArray(derivedWallet.privateKey))
                }
                val message = "${tronWallet.first}\n$userId\n${now.epochSecond}"
                val signature = try {
                    TronKeyGenerator.signMessageV2(tronWallet.second, message)
                } finally {
                    tronWallet.second.fill(0)
                }
                addressRequests += Web3AddressRequest(
                    destination = tronWallet.first,
                    chainId = Constants.ChainId.TRON_CHAIN_ID,
                    path = Bip44Path.tronPathString(derivationIndex),
                    signature = signature,
                    timestamp = now.toString(),
                )
            }
            val updateRequest = WalletRequest(
                name = null,
                category = null,
                addresses = addressRequests,
            )
            val updateResponse = web3Repository.updateWallet(walletItem.id, updateRequest)
            if (updateResponse.isSuccess.not()) {
                if (removeMissingWalletForLogin(updateResponse.errorCode) { web3Repository.deleteWallet(walletItem.id) }) {
                    continue
                }
                return updateResponse
            } else {
                val validatedAddresses =
                    updateResponse.data?.let { wallet ->
                        validateWalletAddressUpdateResponse(walletItem.id, addressRequests, wallet)
                    } ?: run {
                        Timber.e(
                            "Rejected mismatched UTXO address update response " +
                                "walletId=${walletItem.id} chains=${addressRequests.map { it.chainId }}",
                        )
                        return MixinResponse<Any>(IllegalStateException(getString(R.string.Save_failure)))
                    }
                web3Repository.insertAddressList(validatedAddresses)
            }
        }
        return null
    }

    private var pinSuccess = false
    private var verifiedPin: String? = null
    var onDismissCallback: ((Boolean, String?) -> Unit)? = null

    override fun doWhenInvokeNetworkSuccess(
        response: MixinResponse<*>,
        pin: String,
    ): Boolean {
        pinSuccess = true
        verifiedPin = pin
        return true
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        onDismissCallback?.invoke(pinSuccess, verifiedPin)
    }

    override fun getBiometricInfo() =
        BiometricInfo(
            getString(R.string.Verify_by_Biometric),
            "",
            "",
        )
}
