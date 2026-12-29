package one.mixin.android.ui.wallet

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.os.bundleOf
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavOptions
import androidx.navigation.fragment.findNavController
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import one.mixin.android.Constants
import one.mixin.android.Constants.Account.PREF_WEB3_WALLET_RECENT
import one.mixin.android.R
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.extension.addToList
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.escapeSql
import one.mixin.android.extension.getStringList
import one.mixin.android.extension.hideKeyboard
import one.mixin.android.extension.isNightMode
import one.mixin.android.extension.remove
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.ui.home.web3.Web3ViewModel
import one.mixin.android.ui.home.web3.market.MarketSearchFragment
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.vo.safe.TokenItem
import one.mixin.android.vo.safe.toWeb3PreviewToken
import one.mixin.android.vo.safe.web3PreviewLevel
import one.mixin.android.web3.receive.shouldIncludeRemoteWeb3Token
import timber.log.Timber

@AndroidEntryPoint
class WalletSearchWeb3Fragment : BaseFragment() {
    companion object {
        const val ARGS_WALLET_ID = "args_wallet_id"
    }

    private val viewModel by viewModels<Web3ViewModel>()
    private val walletViewModel by viewModels<WalletViewModel>()
    private val walletId by lazy { requireNotNull(requireArguments().getString(ARGS_WALLET_ID)) }
    private var state by mutableStateOf(WalletSearchUiState())
    private var recentSearches by mutableStateOf<List<WalletSearchResult>>(emptyList())
    private var recentTokens: List<Web3TokenItem> = emptyList()
    private var resultTokens: List<Web3TokenItem> = emptyList()
    private var searchJob: Job? = null
    private var recentJob: Job? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        ComposeView(inflater.context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MixinAppTheme(darkTheme = context.isNightMode()) {
                    WalletSearchPage(
                        state = state,
                        recentSearches = recentSearches,
                        onQueryChanged = ::search,
                        onCancel = {
                            view?.hideKeyboard()
                            requireActivity().onBackPressedDispatcher.onBackPressed()
                        },
                        onSelectTab = { state = state.copy(selectedTab = it) },
                        onClearRecent = {
                            recentJob?.cancel()
                            defaultSharedPreferences.remove("$PREF_WEB3_WALLET_RECENT:$walletId:search")
                            recentSearches = emptyList()
                        },
                        onResultClick = ::openResult,
                        onSearchMarkets = {
                            view?.hideKeyboard()
                            findNavController().navigate(
                                R.id.market_search_fragment,
                                bundleOf(
                                    MarketSearchFragment.ARGS_QUERY to state.query.trim(),
                                    MarketSearchFragment.ARGS_MARKET_SOURCE to AnalyticsTracker.MarketSource.WALLET_SEARCH,
                                    MarketSearchFragment.ARGS_PERPS_SOURCE to AnalyticsTracker.PerpsSource.WALLET_SEARCH,
                                ),
                                NavOptions.Builder().setPopUpTo(R.id.wallet_search_web3_fragment, true).build(),
                            )
                        },
                    )
                }
            }
        }

    override fun onResume() {
        super.onResume()
        loadRecentSearches()
    }

    private fun loadRecentSearches() {
        recentJob?.cancel()
        recentJob = viewLifecycleOwner.lifecycleScope.launch {
            val preferences = defaultSharedPreferences
            val stored = preferences.getStringList("$PREF_WEB3_WALLET_RECENT:$walletId:search")
            val tokens = viewModel.web3TokensExcludeHiddenRaw(walletId).associateBy { it.assetId }.toMutableMap()
            val missingIds = stored.orEmpty().distinct().filter { it !in tokens }
            val assets = withContext(Dispatchers.IO) { walletViewModel.findAssetsByIds(missingIds) }
            assets.forEach { asset ->
                val walletToken = viewModel.web3TokenItemById(walletId, asset.assetId)
                tokens[asset.assetId] = asset.toWeb3PreviewToken(walletId, viewModel::findTokenLevel, walletToken)
            }
            val ids = web3WalletSearchRecentIds(stored, tokens.keys)
            recentTokens = ids.mapNotNull { tokens[it] }
            recentSearches = recentTokens.map { WalletSearchResult.Asset(it.toTokenItem()) }
        }
    }

    private fun search(query: String) {
        searchJob?.cancel()
        state = state.copy(
            query = query,
            selectedTab = walletSearchTabForQuery(state.query, query, state.selectedTab),
            results = if (query.isBlank()) emptyList() else state.results,
            isSearching = query.isNotBlank(),
        )
        if (query.isBlank()) return
        searchJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(200)
            try {
                val text = query.trim()
                val fuzzyLocalTokens = viewModel.fuzzySearchAsset(walletId, text.escapeSql())
                val exactTronTokens = viewModel.web3TokensExcludeHiddenRaw(walletId).filter { token ->
                    token.chainId == Constants.ChainId.TRON_CHAIN_ID && token.assetKey == text
                }
                val localTokens = fuzzyLocalTokens + exactTronTokens.filter { tron ->
                    fuzzyLocalTokens.none { it.assetId == tron.assetId }
                }
                resultTokens = if (text.length < 2) {
                    localTokens
                } else {
                    val remoteTokens = withContext(Dispatchers.IO) {
                        walletViewModel.queryAsset(walletId, text, true)
                    }
                    val hasLitecoinAddress = viewModel.getAddressesByChainId(walletId, Constants.ChainId.Litecoin) != null
                    val hasTronAddress = viewModel.getAddressesByChainId(walletId, Constants.ChainId.TRON_CHAIN_ID) != null
                    val filteredTokens = remoteTokens.filter {
                        shouldIncludeRemoteWeb3Token(it.chainId, it.assetId, it.assetKey, hasLitecoinAddress, hasTronAddress)
                    }
                    val remoteWeb3Tokens = filteredTokens.mapNotNull { tokenItem ->
                        val token = tokenItem.toWeb3SearchToken(walletId, viewModel::web3TokenItemById, viewModel::findTokenLevel)
                        if (token.hidden == true && token.level < Constants.AssetLevel.UNKNOWN) return@mapNotNull null
                        token
                    }
                    remoteWeb3Tokens + localTokens.filter { local ->
                        remoteWeb3Tokens.none { it.assetId == local.assetId }
                    }
                }
                val results = resultTokens.map { WalletSearchResult.Asset(it.toTokenItem()) }
                state = state.copy(
                    results = results,
                    selectedTab = selectedWalletSearchTab(state.selectedTab, walletSearchTabs(results.map { it.tab })),
                    isSearching = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Web3 wallet search failed")
                resultTokens = emptyList()
                state = state.copy(results = emptyList(), isSearching = false)
            }
        }
    }

    private fun openResult(result: WalletSearchResult) {
        val assetId = (result as WalletSearchResult.Asset).token.assetId
        val token = (if (state.query.isBlank()) recentTokens else resultTokens).first { it.assetId == assetId }
        defaultSharedPreferences.addToList("$PREF_WEB3_WALLET_RECENT:$walletId:search", token.assetId)
        view?.hideKeyboard()
        viewLifecycleOwner.lifecycleScope.launch {
            val address = viewModel.getAddressesByChainId(walletId, token.chainId) ?: return@launch
            findNavController().navigate(
                R.id.action_wallet_search_web3_to_web3_transactions,
                bundleOf("args_token" to token, "args_address" to address.destination),
            )
        }
    }
}

internal suspend fun TokenItem.toWeb3SearchToken(
    walletId: String,
    findWalletToken: suspend (String, String) -> Web3TokenItem?,
    findTokenLevel: suspend (String, String) -> Int?,
): Web3TokenItem {
    val walletToken = findWalletToken(walletId, assetId)
    val chain = findWalletToken(walletId, chainId)
    return Web3TokenItem(
        walletId = walletId,
        assetId = assetId,
        chainId = chainId,
        name = name,
        assetKey = assetKey ?: walletToken?.assetKey ?: "",
        symbol = symbol,
        iconUrl = iconUrl,
        precision = walletToken?.precision ?: precision,
        kernelAssetId = "",
        balance = walletToken?.balance ?: "0",
        priceUsd = priceUsd,
        changeUsd = changeUsd,
        chainIcon = chainIconUrl ?: walletToken?.chainIcon ?: chain?.iconUrl,
        chainName = chainName ?: chain?.name,
        chainSymbol = chainSymbol ?: chain?.chainSymbol,
        hidden = walletToken?.hidden ?: false,
        level = web3PreviewLevel(walletId, walletToken, findTokenLevel),
    )
}
