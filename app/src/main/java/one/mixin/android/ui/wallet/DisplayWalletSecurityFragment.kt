package one.mixin.android.ui.wallet

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.fragment.app.activityViewModels
import one.mixin.android.R
import one.mixin.android.session.Session
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.ui.common.QrBottomSheetDialogFragment
import one.mixin.android.ui.landing.LandingActivity
import one.mixin.android.ui.wallet.components.DisplayWalletSecurityContent
import one.mixin.android.ui.wallet.viewmodel.FetchWalletViewModel
import timber.log.Timber

class DisplayWalletSecurityFragment : BaseFragment(R.layout.fragment_compose) {

    private val viewModel by activityViewModels<FetchWalletViewModel>()
    private var mode: WalletSecurityActivity.Mode = WalletSecurityActivity.Mode.VIEW_MNEMONIC
    private var chainId: String? = null
    private var walletId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let {
            val modeOrdinal = it.getInt(ARG_MODE)
            mode = WalletSecurityActivity.Mode.entries.toTypedArray()[modeOrdinal]
            chainId = it.getString(ARG_CHAIN_ID)
            walletId = it.getString(ARG_WALLET_ID)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        if (Session.getAccount() == null) {
            activity?.let {
                LandingActivity.show(it)
                it.finish()
            }
            return View(requireContext())
        }
        return ComposeView(requireContext()).apply {
            setContent {
                var securityContent by remember { mutableStateOf<String?>(null) }

                LaunchedEffect(mode, chainId) {
                    securityContent = when (mode) {
                        WalletSecurityActivity.Mode.VIEW_MNEMONIC -> {
                            viewModel.getWeb3Mnemonic(requireContext()) ?: throw IllegalArgumentException("Mnemonic not found")
                        }
                        WalletSecurityActivity.Mode.VIEW_PRIVATE_KEY -> {
                            Timber.e("chainId = $chainId, walletId = $walletId")
                            viewModel.getWeb3Priva(requireContext(), chainId, walletId) ?: throw IllegalArgumentException("Private key not found")
                        }
                        else -> throw IllegalArgumentException("Unsupported mode: $mode")
                    }
                }

                DisplayWalletSecurityContent(
                    mode = mode,
                    securityContent = securityContent,
                    pop = {
                        activity?.finish()
                    }, onQrCode = { mnemonic ->
                        QrBottomSheetDialogFragment.newInstance(
                            mnemonic.joinToString(" "),
                            QrBottomSheetDialogFragment.TYPE_MNEMONIC_QR,
                        ).show(childFragmentManager, QrBottomSheetDialogFragment.TAG)
                    }
                )
            }
        }
    }

    companion object {
        const val TAG = "DisplayWalletSecurityFragment"
        private const val ARG_MODE = "arg_mode"
        private const val ARG_CHAIN_ID = "arg_chain_id"
        private const val ARG_WALLET_ID = "arg_wallet_id"

        fun newInstance(mode: WalletSecurityActivity.Mode, chainId: String? = null, walletId: String? = null): DisplayWalletSecurityFragment {
            return DisplayWalletSecurityFragment().apply {
                arguments = Bundle().apply {
                    putInt(ARG_MODE, mode.ordinal)
                    chainId?.let { putString(ARG_CHAIN_ID, it) }
                    walletId?.let { putString(ARG_WALLET_ID, it) }
                }
            }
        }
    }
}
