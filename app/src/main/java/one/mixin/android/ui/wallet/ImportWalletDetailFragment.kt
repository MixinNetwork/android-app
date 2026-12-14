package one.mixin.android.ui.wallet

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.fragment.app.activityViewModels
import dagger.hilt.android.AndroidEntryPoint
import one.mixin.android.R
import one.mixin.android.session.Session
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.ui.landing.LandingActivity
import one.mixin.android.ui.qr.CaptureActivity
import one.mixin.android.ui.wallet.components.ImportWalletDetailPage
import one.mixin.android.ui.wallet.viewmodel.FetchWalletViewModel

@AndroidEntryPoint
class ImportWalletDetailFragment : BaseFragment(R.layout.fragment_compose) {

    private val viewModel by activityViewModels<FetchWalletViewModel>()
    private var mode: WalletSecurityActivity.Mode = WalletSecurityActivity.Mode.IMPORT_PRIVATE_KEY
    private var scannedText by mutableStateOf("")

    private val scanLauncher =
        registerForActivityResult(CaptureActivity.CaptureContract()) { intent ->
            intent?.getStringExtra(CaptureActivity.ARGS_FOR_SCAN_RESULT)?.let {
                scannedText = it
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let {
            val modeOrdinal =
                it.getInt(ARG_MODE, WalletSecurityActivity.Mode.IMPORT_PRIVATE_KEY.ordinal)
            mode = WalletSecurityActivity.Mode.values()[modeOrdinal]
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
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
                val defaultWalletName by produceState(initialValue = "") {
                    value = viewModel.getDefaultImportWalletName(mode)
                }
                ImportWalletDetailPage(
                    mode = mode,
                    pop = {
                        activity?.finish()
                    },
                    onConfirmClick = { chainId, key, walletName ->
                        parentFragmentManager.beginTransaction()
                            .replace(
                                R.id.container,
                                ImportingWalletFragment.newInstance(key, chainId, mode, walletName),
                                ImportingWalletFragment.TAG
                            )
                            .commit()
                    },
                    onScan = {
                        scanLauncher.launch(
                            Pair(
                                CaptureActivity.ARGS_FOR_SCAN_RESULT,
                                true
                            )
                        )
                    },
                    contentText = scannedText,
                    defaultWalletName = defaultWalletName
                )
            }
        }
    }

    companion object {
        const val TAG = "ImportWalletDetailFragment"
        private const val ARG_MODE = "arg_mode"

        fun newInstance(mode: WalletSecurityActivity.Mode): ImportWalletDetailFragment {
            val fragment = ImportWalletDetailFragment()
            val args = Bundle()
            args.putInt(ARG_MODE, mode.ordinal)
            fragment.arguments = args
            return fragment
        }
    }
}
