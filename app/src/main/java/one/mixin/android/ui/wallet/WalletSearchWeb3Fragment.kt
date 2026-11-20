package one.mixin.android.ui.wallet

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.jakewharton.rxbinding3.widget.textChanges
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import io.reactivex.android.schedulers.AndroidSchedulers
import io.reactivex.disposables.Disposable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.databinding.FragmentWalletSearchBinding
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.extension.hideKeyboard
import one.mixin.android.extension.navigate
import one.mixin.android.extension.viewDestroyed
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.ui.home.web3.Web3ViewModel
import one.mixin.android.ui.home.web3.adapter.SearchWeb3Adapter
import one.mixin.android.ui.home.web3.adapter.Web3SearchCallback
import one.mixin.android.util.assetListComparator
import one.mixin.android.util.sortAssetSearchResults
import java.math.BigDecimal
import java.util.concurrent.TimeUnit

@AndroidEntryPoint
class WalletSearchWeb3Fragment : BaseFragment() {
    companion object {
        const val POS_DEFAULT = 0
        const val POS_SEARCH = 1
        const val POS_EMPTY = 2
        const val ARGS_WALLET_ID = "args_wallet_id"
        private const val TAG = "WalletSearchWeb3"
    }

    private var _binding: FragmentWalletSearchBinding? = null
    private val binding get() = requireNotNull(_binding)

    private val viewModel by viewModels<Web3ViewModel>()
    private val walletViewModel by viewModels<WalletViewModel>()

    private val walletId by lazy { requireArguments().getString(ARGS_WALLET_ID) }

    private val searchAdapter by lazy {
        SearchWeb3Adapter()
    }

    private var disposable: Disposable? = null
    private var currentSearch: Job? = null

    private var currentQuery: String = ""
    private var isSearchingRemote = false

    private var hasInitializedRootView = false
    private var rootView: View? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View =
        getPersistentView(inflater, container, R.layout.fragment_wallet_search)

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        if (!hasInitializedRootView) {
            hasInitializedRootView = true
            initViews()
        }
    }

    private fun initViews() {
        binding.apply {
            backIb.setOnClickListener {
                searchEt.hideKeyboard()
                activity?.onBackPressedDispatcher?.onBackPressed()
            }
            searchEt.setHint(getString(R.string.search_placeholder_asset))
            lifecycleScope.launch {
                delay(200)
                if (isAdded) {
                    searchEt.showKeyboard()
                }
            }
            @SuppressLint("AutoDispose")
            disposable =
                searchEt.et.textChanges().debounce(500L, TimeUnit.MILLISECONDS)
                    .observeOn(AndroidSchedulers.mainThread())
                    .autoDispose(destroyScope)
                    .subscribe(
                        {
                            if (it.isNullOrBlank()) {
                                currentQuery = ""
                                loadAllTokens()
                            } else {
                                if (it.toString() != currentQuery) {
                                    currentQuery = it.toString()
                                    search(it.toString())
                                }
                            }
                        },
                        {},
                    )

            searchRv.layoutManager = LinearLayoutManager(context, RecyclerView.VERTICAL, false)
            searchRv.adapter = searchAdapter
            
            rvVa.displayedChild = POS_DEFAULT
        }

        searchAdapter.callback = callback
        
        loadAllTokens()
    }

    private fun loadAllTokens() {
        lifecycleScope.launch {
            if (viewDestroyed()) return@launch
            
            binding.pb.isVisible = true
            if (walletId.isNullOrEmpty()) {
                binding.rvVa.displayedChild = POS_EMPTY
                binding.pb.isVisible = false
                return@launch
            }
            val tokens = withContext(Dispatchers.IO) {
                val allTokens = viewModel.web3TokensExcludeHidden(walletId!!).value ?: emptyList()
                allTokens.sortByDefaultOrder()
            }
            

            if (tokens.isEmpty()) {
                binding.rvVa.displayedChild = POS_EMPTY
            } else {
                binding.rvVa.displayedChild = POS_SEARCH
            }
            
            searchAdapter.submitList(tokens)
            binding.pb.isVisible = false
        }
    }

    override fun onStop() {
        super.onStop()
        currentSearch?.cancel()
        binding.pb.isVisible = false
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    override fun onDestroy() {
        super.onDestroy()
        disposable?.dispose()
    }

    private fun search(query: String) {
        currentSearch?.cancel()
        currentSearch = lifecycleScope.launch {
            if (viewDestroyed()) return@launch

            binding.pb.isVisible = true
            isSearchingRemote = false

            if (walletId.isNullOrEmpty()) {
                binding.rvVa.displayedChild = POS_EMPTY
                binding.pb.isVisible = false
                return@launch
            }

            val localTokens = withContext(Dispatchers.IO) {
                viewModel.web3TokensExcludeHidden(walletId!!).value?.filter { token ->
                    token.name.contains(query, ignoreCase = true) ||
                        token.symbol.contains(query, ignoreCase = true)
                }?.sortByDefaultOrder() ?: emptyList()
            }

            searchAdapter.submitList(localTokens)
            if (localTokens.isNotEmpty()) {
                binding.rvVa.displayedChild = POS_SEARCH
            }
            isSearchingRemote = true
            searchRemote(query, localTokens)
        }
    }
    
    private suspend fun searchRemote(query: String, localTokens: List<Web3TokenItem>) {
        if (query.length < 2) {
            binding.pb.isVisible = false
            if (localTokens.isEmpty()) binding.rvVa.displayedChild = POS_EMPTY
            return
        }
        
        try {
            val remoteTokens = withContext(Dispatchers.IO) {
                walletViewModel.queryAsset(walletId, query, true)
            }

            if (remoteTokens.isNotEmpty() && isSearchingRemote) {
                val hasLitecoinAddress = walletId?.let {
                    viewModel.getAddressesByChainId(it, Constants.ChainId.Litecoin)
                } != null
                val filteredTokens = remoteTokens.filter {
                    (it.chainId in Constants.Web3EvmChainIds || it.chainId == Constants.ChainId.SOLANA_CHAIN_ID || it.chainId in Constants.Web3UtxoChainIds) &&
                        (it.chainId != Constants.ChainId.Litecoin || hasLitecoinAddress)
                }
                val remoteWeb3Tokens = filteredTokens.mapNotNull { tokenItem ->
                    val t = viewModel.web3TokenItemById(walletId!!, tokenItem.assetId)
                    if (t != null && t.hidden == true && t.level < Constants.AssetLevel.UNKNOWN) return@mapNotNull null
                    val c = viewModel.web3TokenItemById(walletId!!, tokenItem.chainId)
                    Web3TokenItem(
                        walletId = walletId!!,
                        assetId = tokenItem.assetId,
                        chainId = tokenItem.chainId,
                        name = tokenItem.name,
                        assetKey = tokenItem.assetKey ?: t?.assetKey ?: "",
                        symbol = tokenItem.symbol,
                        iconUrl = tokenItem.iconUrl,
                        precision = t?.precision ?: tokenItem.precision,
                        kernelAssetId = "",
                        balance = t?.balance ?: "0",
                        priceUsd = tokenItem.priceUsd,
                        changeUsd = tokenItem.changeUsd,
                        chainIcon = tokenItem.chainIconUrl ?: t?.chainIcon ?: c?.iconUrl,
                        chainName = tokenItem.chainName ?: c?.name,
                        chainSymbol = tokenItem.chainSymbol ?: c?.chainSymbol,
                        hidden = t?.hidden ?: false,
                        level = tokenItem.level ?: t?.level ?: Constants.AssetLevel.UNKNOWN
                    )
                }
                val combinedList = (remoteWeb3Tokens + localTokens.filter { local ->
                    remoteWeb3Tokens.none { it.assetId == local.assetId }
                }).sortSearchResults()

                searchAdapter.submitList(combinedList)
                binding.rvVa.displayedChild = POS_SEARCH
            } else if (isSearchingRemote && localTokens.isEmpty()) {
                binding.rvVa.displayedChild = POS_EMPTY
            }
        } catch (e: Exception) {
            if (isSearchingRemote && localTokens.isEmpty()) {
                if (isAdded) {
                    binding.rvVa.displayedChild = POS_EMPTY
                }
            }
        } finally {
            if (isAdded) {
                binding.pb.isVisible = false
            }
        }
    }

    private fun List<Web3TokenItem>.sortByDefaultOrder() =
        sortedWith(
            assetListComparator(
                balance = { it.balance.toBigDecimalOrNull() ?: BigDecimal.ZERO },
                price = { it.priceUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO },
                level = { it.level },
                name = { it.name },
                chainName = { it.chainName.orEmpty() },
            ),
        )

    private fun List<Web3TokenItem>.sortSearchResults() =
        sortAssetSearchResults(
            balance = { it.balance.toBigDecimalOrNull() ?: BigDecimal.ZERO },
            price = { it.priceUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO },
            level = { it.level },
            name = { it.name },
            chainName = { it.chainName.orEmpty() },
        )

    private val callback =
        object : Web3SearchCallback {
            override fun onTokenClick(token: Web3TokenItem) {
                binding.searchEt.hideKeyboard()
                lifecycleScope.launch {
                    val address = walletId?.let {
                        viewModel.getAddressesByChainId(it, token.chainId)
                    } ?: return@launch
                    view?.navigate(
                        R.id.action_wallet_search_web3_to_web3_transactions,
                        Bundle().apply {
                            putParcelable("args_token", token)
                            putString("args_address", address.destination)
                        }
                    )
                }
            }
        }

    private fun getPersistentView(
        inflater: LayoutInflater?,
        container: ViewGroup?,
        @Suppress("SameParameterValue") layout: Int,
    ): View {
        if (rootView == null) {
            rootView = inflater?.inflate(layout, container, false)
        } else {
            (rootView?.parent as? ViewGroup)?.removeView(rootView)
        }
        rootView?.let { _binding = FragmentWalletSearchBinding.bind(it) }
        return binding.root
    }
}
