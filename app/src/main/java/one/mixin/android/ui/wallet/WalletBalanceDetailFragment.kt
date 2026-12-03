package one.mixin.android.ui.wallet

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.ui.wallet.components.WalletBalanceDetailScreen
import one.mixin.android.ui.wallet.components.WalletBalanceDetailViewModel

@AndroidEntryPoint
class WalletBalanceDetailFragment : BaseFragment() {
    companion object {
        const val ARGS_SELECTED_CATEGORY = "args_selected_category"
    }

    private val viewModel by viewModels<WalletBalanceDetailViewModel>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            val category = arguments?.getString(ARGS_SELECTED_CATEGORY)
            setContent {
                MixinAppTheme {
                    WalletBalanceDetailScreen(category, viewModel) { requireActivity().onBackPressedDispatcher.onBackPressed() }
                }
            }
        }
}
