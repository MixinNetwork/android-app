package one.mixin.android.ui.wallet

import android.os.Bundle
import android.view.View
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import one.mixin.android.R
import one.mixin.android.databinding.FragmentComposeBinding
import one.mixin.android.extension.openCustomerService
import one.mixin.android.session.Session
import one.mixin.android.tip.Tip
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.ui.landing.LandingActivity
import one.mixin.android.ui.wallet.components.FetchErrorContent
import one.mixin.android.ui.wallet.components.FetchWalletState
import one.mixin.android.ui.wallet.components.FetchingContent
import one.mixin.android.ui.wallet.viewmodel.FetchWalletViewModel
import one.mixin.android.util.ErrorHandler
import one.mixin.android.util.viewBinding
import timber.log.Timber
import javax.inject.Inject

@AndroidEntryPoint
class FetchingWalletFragment : BaseFragment(R.layout.fragment_compose) {
    companion object {
        const val TAG = "fetching"
        private const val ARGS_MNEMONIC = "args_mnemonic"
        private const val ARGS_PIN = "args_pin"
        private const val ARGS_IMPORT_CATEGORY = "args_import_category"
        private const val ARGS_FETCH_CUSTOMER_SERVICE_SOURCE = "args_fetch_customer_service_source"
        private const val ARGS_IMPORT_CUSTOMER_SERVICE_SOURCE = "args_import_customer_service_source"
        private const val ARGS_HIDE_CLOSE_BUTTON = "args_hide_close_button"
        fun newInstance(
            mnemonic: String?,
            pin: String? = null,
            importCategory: String? = null,
            fetchCustomerServiceSource: String? = null,
            importCustomerServiceSource: String? = null,
            hideCloseButton: Boolean = false,
        ) = FetchingWalletFragment().apply {
            arguments = Bundle().apply {
                putString(ARGS_MNEMONIC, mnemonic)
                pin?.let { putString(ARGS_PIN, it) }
                importCategory?.let { putString(ARGS_IMPORT_CATEGORY, it) }
                fetchCustomerServiceSource?.let { putString(ARGS_FETCH_CUSTOMER_SERVICE_SOURCE, it) }
                importCustomerServiceSource?.let { putString(ARGS_IMPORT_CUSTOMER_SERVICE_SOURCE, it) }
                putBoolean(ARGS_HIDE_CLOSE_BUTTON, hideCloseButton)
            }
        }
    }

    @Inject
    lateinit var tip: Tip

    private val binding by viewBinding(FragmentComposeBinding::bind)
    private val viewModel by activityViewModels<FetchWalletViewModel>()
    private val mnemonic: String? by lazy { arguments?.getString(ARGS_MNEMONIC) }
    private val pin: String? by lazy { arguments?.getString(ARGS_PIN) }
    private val importCategory: String? by lazy { arguments?.getString(ARGS_IMPORT_CATEGORY) }
    private val fetchCustomerServiceSource: String? by lazy { arguments?.getString(ARGS_FETCH_CUSTOMER_SERVICE_SOURCE) }
    private val importCustomerServiceSource: String? by lazy { arguments?.getString(ARGS_IMPORT_CUSTOMER_SERVICE_SOURCE) }
    private val hideCloseButton: Boolean by lazy { arguments?.getBoolean(ARGS_HIDE_CLOSE_BUTTON, false) ?: false }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (Session.getAccount() == null) {
            activity?.let {
                LandingActivity.show(it)
                it.finish()
            }
            return
        }
        if (hideCloseButton) {
            binding.titleView.leftIb.visibility = View.GONE
        } else {
            binding.titleView.leftIb.setOnClickListener { requireActivity().finish() }
        }
        binding.titleView.rightIb.setImageResource(R.drawable.ic_support)
        binding.titleView.rightAnimator.visibility = View.VISIBLE
        binding.titleView.rightAnimator.displayedChild = 0
        binding.titleView.rightAnimator.setOnClickListener { openCustomerService(source = fetchCustomerServiceSource) }
        binding.compose.setContent {
            val state by viewModel.state.collectAsState()
            val errorMessage by viewModel.errorMessage.collectAsState()
            when (state) {
                FetchWalletState.FETCH_ERROR -> {
                    FetchErrorContent(
                        errorMessage = errorMessage,
                        onRetry = ::prepareAndFetch,
                    )
                }
                else -> {
                    FetchingContent()
                }
            }
        }
        prepareAndFetch()
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.state.collect { state ->
                when (state) {
                    FetchWalletState.SELECT -> {
                        parentFragmentManager.beginTransaction()
                            .replace(
                                R.id.container,
                                SelectWalletFragment.newInstance(importCustomerServiceSource, hideCloseButton),
                                SelectWalletFragment.TAG
                            )
                            .commit()
                    }
                    FetchWalletState.IMPORT_SUCCESS,
                    FetchWalletState.IMPORT_ERROR
                    -> {
                        parentFragmentManager.beginTransaction()
                            .replace(
                                R.id.container,
                                ImportingWalletFragment.newInstance(
                                    customerServiceSource = importCustomerServiceSource,
                                    hideCloseButton = hideCloseButton,
                                    reuseExistingMnemonic = true,
                                ),
                                ImportingWalletFragment.TAG
                            )
                            .commit()
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun prepareAndFetch() {
        viewLifecycleOwner.lifecycleScope.launch {
            importCategory?.let { viewModel.setImportCategory(it) }
            val pin = pin
            if (pin != null) {
                val spendKey = try {
                    val tipPriv = tip.getOrRecoverTipPriv(requireContext(), pin).getOrThrow()
                    tip.getSpendPrivFromEncryptedSalt(
                        tip.getMnemonicFromEncryptedPreferences(requireContext()),
                        tip.getEncryptedSalt(requireContext()),
                        pin,
                        tipPriv,
                    )
                } catch (e: Exception) {
                    Timber.i("LoginFlow wallet_fetch_prepare_failed")
                    Timber.e(e, "Failed to prepare wallet fetch")
                    viewModel.failFetching(ErrorHandler.getErrorMessage(e))
                    return@launch
                }
                viewModel.setSpendKey(spendKey)
            }
            val resolvedMnemonic = if (mnemonic.isNullOrBlank() && pin != null) {
                try {
                    tip.getPendingImportMnemonic(requireContext(), pin)?.joinToString(" ")
                } catch (e: Exception) {
                    Timber.i("LoginFlow wallet_fetch_mnemonic_restore_failed")
                    Timber.e(e, "Failed to restore pending mnemonic from Safe")
                    viewModel.failFetching(ErrorHandler.getErrorMessage(e))
                    return@launch
                }
            } else {
                mnemonic
            }
            if (resolvedMnemonic.isNullOrBlank()) {
                viewModel.failFetching(getString(R.string.Save_failure))
                return@launch
            }
            viewModel.setMnemonic(resolvedMnemonic)
        }
    }
}
