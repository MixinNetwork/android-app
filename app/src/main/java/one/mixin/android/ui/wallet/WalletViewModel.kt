package one.mixin.android.ui.wallet

import android.content.SharedPreferences
import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.ExperimentalPagingApi
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.map
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.Constants
import one.mixin.android.Constants.MIXIN_BOND_USER_ID
import one.mixin.android.Constants.PAGE_SIZE
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.request.RouteTickerRequest
import one.mixin.android.api.request.web3.WalletRequest
import one.mixin.android.api.response.CashAccount
import one.mixin.android.api.response.ExportRequest
import one.mixin.android.api.response.RouteTickerResponse
import one.mixin.android.api.response.EarnProduct
import one.mixin.android.crypto.CryptoWalletHelper
import one.mixin.android.crypto.PinCipher
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.Web3Chain
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.db.web3.vo.Web3TransactionItem
import one.mixin.android.event.WalletOperationType
import one.mixin.android.event.WalletRefreshedEvent
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.escapeSql
import one.mixin.android.extension.putBoolean
import one.mixin.android.extension.putString
import one.mixin.android.job.MixinJobManager
import one.mixin.android.job.RefreshTokensJob
import one.mixin.android.job.RefreshTopAssetsJob
import one.mixin.android.job.RefreshUserJob
import one.mixin.android.job.SyncPrivacyBalanceHistoryJob
import one.mixin.android.repository.AccountRepository
import one.mixin.android.repository.BalanceChartMode
import one.mixin.android.repository.BalanceHistoryRange
import one.mixin.android.repository.CashRepository
import one.mixin.android.repository.ReferralRepository
import one.mixin.android.repository.TokenRepository
import one.mixin.android.repository.UserRepository
import one.mixin.android.repository.WalletBalanceHistoryRepository
import one.mixin.android.repository.Web3Repository
import one.mixin.android.session.Session
import one.mixin.android.tip.TipBody
import one.mixin.android.tip.wc.SortOrder
import one.mixin.android.ui.home.web3.widget.MarketSort
import one.mixin.android.ui.oldwallet.AssetRepository
import one.mixin.android.ui.wallet.components.WalletBalanceChartController
import one.mixin.android.util.SINGLE_DB_THREAD
import one.mixin.android.vo.SnapshotItem
import one.mixin.android.vo.User
import one.mixin.android.vo.UtxoItem
import one.mixin.android.vo.market.Market
import one.mixin.android.vo.market.MarketItem
import one.mixin.android.vo.safe.Output
import one.mixin.android.vo.safe.SafeSnapshot
import one.mixin.android.vo.safe.TokenItem
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class WalletViewModel
@Inject
internal constructor(
    private val userRepository: UserRepository,
    private val accountRepository: AccountRepository,
    private val cashRepository: CashRepository,
    private val web3Repository: Web3Repository,
    private val tokenRepository: TokenRepository,
    private val referralRepository: ReferralRepository,
    private val assetRepository: AssetRepository,
    private val walletBalanceHistoryRepository: WalletBalanceHistoryRepository,
    private val jobManager: MixinJobManager,
    private val pinCipher: PinCipher,
) : ViewModel() {

    val balanceChart = WalletBalanceChartController(
        scope = viewModelScope,
        historyRepository = walletBalanceHistoryRepository,
        onScheduleHistorySync = { jobManager.addJobInBackground(SyncPrivacyBalanceHistoryJob()) },
        initialRange = {
            runCatching {
                MixinApplication.appContext.defaultSharedPreferences
                    .getString(Constants.Account.PREF_WALLET_BALANCE_CHART_RANGE, null)
                    ?.let(BalanceHistoryRange::valueOf)
            }.getOrNull() ?: BalanceHistoryRange.W1
        },
        onRangeChanged = { range ->
            MixinApplication.appContext.defaultSharedPreferences.putString(Constants.Account.PREF_WALLET_BALANCE_CHART_RANGE, range.name)
        },
        initialChartMode = {
            runCatching {
                MixinApplication.appContext.defaultSharedPreferences
                    .getString(Constants.Account.PREF_WALLET_BALANCE_CHART_MODE, null)
                    ?.let(BalanceChartMode::valueOf)
            }.getOrNull() ?: BalanceChartMode.VALUE
        },
        onChartModeChanged = { mode ->
            MixinApplication.appContext.defaultSharedPreferences.putString(Constants.Account.PREF_WALLET_BALANCE_CHART_MODE, mode.name)
        },
        initialExpanded = {
            MixinApplication.appContext.defaultSharedPreferences
                .getBoolean(Constants.Account.PREF_WALLET_BALANCE_CHART_EXPANDED, false)
        },
        onExpandedChanged = { expanded ->
            MixinApplication.appContext.defaultSharedPreferences
                .putBoolean(Constants.Account.PREF_WALLET_BALANCE_CHART_EXPANDED, expanded)
        },
    )

    suspend fun refreshPrivacyBalanceHistory(): List<Float> {
        balanceChart.bindPrivacy(Session.getAccountId())
        return balanceChart.refreshSummary()
    }

    private val _walletsFlow = MutableStateFlow<List<WalletItem>>(emptyList())
    val walletsFlow: StateFlow<List<WalletItem>> = _walletsFlow

    private val _allWalletsFlow = MutableStateFlow<List<WalletItem>>(emptyList())
    val allWalletsFlow: StateFlow<List<WalletItem>> = _allWalletsFlow

    private var loadAllWalletsJob: Job? = null
    private var searchWalletsJob: Job? = null

    fun loadAllWallets(excludeWalletId: String, chainId: String) {
        loadAllWalletsJob?.cancel()
        loadAllWalletsJob = viewModelScope.launch {
            _allWalletsFlow.value = getWalletsExcluding(excludeWalletId, chainId, "")
        }
    }

    fun searchWallets(excludeWalletId: String, chainId: String, query: String) {
        searchWalletsJob?.cancel()
        searchWalletsJob = viewModelScope.launch {
            val wallets = getWalletsExcluding(excludeWalletId, chainId, query)
            _walletsFlow.value = wallets
            // Update allWallets only when query is empty (no search)
            if (query.isEmpty()) {
                _allWalletsFlow.value = wallets
            }
        }
    }

    fun insertUser(user: User) =
        viewModelScope.launch(Dispatchers.IO) {
            userRepository.upsert(user)
        }
    suspend fun  web3TokenItemById(walletId: String, assetId: String) = web3Repository.web3TokenItemById(walletId, assetId)

    fun assetItemsNotHidden(): LiveData<List<TokenItem>> = tokenRepository.assetItemsNotHidden()

    fun walletHomeAssetItemsNotHiddenLimit(limit: Int): LiveData<List<TokenItem>> =
        tokenRepository.walletHomeAssetItemsNotHiddenLimit(limit)

    fun walletHomeTokenSummary() = tokenRepository.walletHomeTokenSummary()

    fun collectibles() = tokenRepository.collectibles(SortOrder.Recent)

    suspend fun cashAccount(): MixinResponse<CashAccount> =
        withContext(Dispatchers.IO) {
            cashRepository.account()
        }

    suspend fun cachedCashAccount(): CashAccount? =
        withContext(Dispatchers.IO) {
            cashRepository.cachedAccount()
        }

    suspend fun earnAccounts(): MixinResponse<List<EarnProduct>> =
        withContext(Dispatchers.IO) {
            cashRepository.earnAccounts()
        }

    suspend fun assetItemsNotHiddenRaw(): List<TokenItem> = withContext(Dispatchers.IO){
        return@withContext tokenRepository.assetItemsNotHiddenRaw()
    }

    fun hasAssetsWithValue() = assetRepository.hasAssetsWithValue()

    @ExperimentalPagingApi
    fun snapshots(
        assetId: String,
        type: String? = null,
        otherType: String? = null,
        @Suppress("UNUSED_PARAMETER") initialLoadKey: Int? = 0,
        orderByAmount: Boolean = false,
    ): LiveData<PagingData<SnapshotItem>> =
        tokenRepository.snapshots(assetId, type, otherType, orderByAmount)
            .cachedIn(viewModelScope)

    fun snapshotsLimit(id: String) = tokenRepository.snapshotsLimit(id)

    fun recentSnapshotsLimit() = tokenRepository.recentSnapshotsLimit()

    suspend fun mapSnapshotItem(item: SnapshotItem, chainId: String? = null) = tokenRepository.mapSnapshotItem(item, chainId)

    suspend fun findAddressByReceiver(receiver: String, tag: String, chainId: String?) = tokenRepository.findAddressByDestination(receiver, tag, chainId)

    suspend fun snapshotLocal(
        assetId: String,
        snapshotId: String,
    ) = tokenRepository.snapshotLocal(assetId, snapshotId)

    fun assetItem(id: String): LiveData<TokenItem?> = tokenRepository.assetItem(id)

    suspend fun simpleAssetItem(id: String) = tokenRepository.simpleAssetItem(id)

    suspend fun verifyPin(code: String) =
        withContext(Dispatchers.IO) {
            accountRepository.verifyPin(code)
        }

    fun checkAndRefreshUsers(userIds: List<String>) =
        viewModelScope.launch {
            val existUsers = userRepository.findUserExist(userIds)
            val queryUsers =
                userIds.filter {
                    !existUsers.contains(it)
                }
            if (queryUsers.isEmpty()) {
                return@launch
            }
            jobManager.addJobInBackground(RefreshUserJob(queryUsers))
        }

    suspend fun updateAssetHidden(
        id: String,
        hidden: Boolean,
    ) = tokenRepository.updateHidden(id, hidden)

    fun hiddenAssets(): LiveData<List<TokenItem>> = tokenRepository.hiddenAssetItems()

    fun addresses(id: String) = tokenRepository.addresses(id)

    fun allSnapshots(
        filterParams: FilterParams,
    ): Flow<PagingData<SnapshotItem>> =
        Pager(
            config = PagingConfig(
                pageSize = PAGE_SIZE,
                prefetchDistance = PAGE_SIZE * 2,
                enablePlaceholders = true,
            ),
            pagingSourceFactory = { tokenRepository.snapshotsPagingSource(filterParams) }
        ).flow.map { pagingData ->
            pagingData.map { tokenRepository.mapSnapshotItem(it) }
        }

    fun allWeb3Transaction(
        filterParams: Web3FilterParams,
    ): Flow<PagingData<Web3TransactionItem>> =
        Pager(
            config = PagingConfig(
                pageSize = PAGE_SIZE,
                prefetchDistance = PAGE_SIZE * 2,
                enablePlaceholders = false,
            ),
            pagingSourceFactory = { web3Repository.web3TransactionPagingSource(filterParams) }
        ).flow.map { pagingData ->
            pagingData.map { web3Repository.mapWeb3Transaction(it, filterParams.walletId) }
        }

    suspend fun allPendingDeposit() = tokenRepository.allPendingDeposit()

    suspend fun refreshPendingDeposits(
        assetId: String,
    ) = tokenRepository.pendingDeposits(assetId)

    fun getPendingDisplays() = tokenRepository.getPendingDisplays()

    suspend fun getPendingSnapshot(assetId: String) = tokenRepository.getPendingSnapshot(assetId)

    suspend fun clearAllPendingDeposits() = tokenRepository.clearAllPendingDeposits()

    suspend fun clearPendingDepositsByAssetId(assetId: String) = tokenRepository.clearPendingDepositsByAssetId(assetId)

    suspend fun insertPendingDeposit(snapshot: List<SafeSnapshot>) = tokenRepository.insertPendingDeposit(snapshot)

    suspend fun getAsset(assetId: String) =
        withContext(Dispatchers.IO) {
            tokenRepository.asset(assetId)
        }

    fun refreshHotAssets() {
        jobManager.addJobInBackground(RefreshTopAssetsJob())
    }

    fun refreshAsset(assetId: String? = null) {
        jobManager.addJobInBackground(RefreshTokensJob(assetId))
    }

    suspend fun queryAsset(walletId: String?, query: String, web3: Boolean = false): List<TokenItem> = tokenRepository.queryAsset(walletId, query, web3)

    suspend fun findAssetItemById(assetId: String) = tokenRepository.findAssetItemById(assetId)

    suspend fun findOrSyncAsset(
        assetId: String,
    ): TokenItem? {
        return withContext(Dispatchers.IO) {
            tokenRepository.findOrSyncAsset(assetId)
        }
    }

    suspend fun findDepositEntry(chainId: String) = tokenRepository.findDepositEntry(chainId)

    suspend fun findDepositEntryDestinations() = tokenRepository.findDepositEntryDestinations()

    suspend fun findAndCheckDepositEntry(chainId: String, assetId: String) =
        withContext(Dispatchers.IO) {
            tokenRepository.findAndCheckDepositEntry(chainId, assetId)
        }

    suspend fun findAndSyncDepositEntry(chainId: String, assetId: String) =
        withContext(Dispatchers.IO) {
            tokenRepository.findAndSyncDepositEntry(chainId, assetId)
        }

    suspend fun createDepositWithAmount(chainId: String, assetId: String, amount: String) =
        withContext(Dispatchers.IO) {
            tokenRepository.createDepositWithAmount(chainId, assetId, amount)
        }

    suspend fun syncNoExistAsset(assetIds: List<String>) =
        withContext(Dispatchers.IO) {
            assetIds.forEach { id ->
                if (tokenRepository.findAssetItemById(id) == null) {
                    tokenRepository.findOrSyncAsset(id)
                }
            }
        }

    fun observeTopAssets() = tokenRepository.observeTopAssets()

    fun topAssetItemsNotHiddenLimit() = tokenRepository.topAssetItemsNotHiddenLimit()

    fun getUser(userId: String) = userRepository.getUserById(userId)

    suspend fun errorCount() = accountRepository.errorCount()

    suspend fun findAssetsByIds(ids: List<String>) = tokenRepository.findAssetsByIds(ids)

    suspend fun allAssetItems() = tokenRepository.allAssetItems()

    suspend fun fuzzySearchAssets(query: String?): List<TokenItem>? =
        if (query.isNullOrBlank()) {
            null
        } else {
            val escapedQuery = query.trim().escapeSql()
            tokenRepository.fuzzySearchAssetIgnoreAmount(escapedQuery)
        }

    fun updateRecentSearchAssets(
        defaultSharedPreferences: SharedPreferences,
        assetId: String,
    ) = viewModelScope.launch(Dispatchers.IO) {
        val assetsString =
            defaultSharedPreferences.getString(Constants.Account.PREF_RECENT_SEARCH_ASSETS, null)
        if (assetsString != null) {
            val assetsList = assetsString.split("=")
            if (assetsList.isEmpty()) {
                defaultSharedPreferences.putString(Constants.Account.PREF_RECENT_SEARCH_ASSETS, assetId)
                return@launch
            }

            val arr =
                assetsList.filter { it != assetId }
                    .toMutableList()
                    .also {
                        if (it.size >= Constants.RECENT_SEARCH_ASSETS_MAX_COUNT) {
                            it.removeAt(it.lastIndex)
                        }
                        it.add(0, assetId)
                    }
            defaultSharedPreferences.putString(
                Constants.Account.PREF_RECENT_SEARCH_ASSETS,
                arr.joinToString("="),
            )
        } else {
            defaultSharedPreferences.putString(Constants.Account.PREF_RECENT_SEARCH_ASSETS, assetId)
        }
    }

    suspend fun ticker(
        assetId: String,
        offset: String?,
    ) = tokenRepository.ticker(assetId, offset)

    suspend fun ticker(tickerRequest: RouteTickerRequest): MixinResponse<RouteTickerResponse> =
        tokenRepository.ticker(tickerRequest)

    suspend fun refreshSnapshot(snapshotId: String): SnapshotItem? {
        return withContext(Dispatchers.IO) {
            tokenRepository.refreshAndGetSnapshot(snapshotId)
        }
    }

    suspend fun findSnapshot(snapshotId: String): SnapshotItem? =
        tokenRepository.findSnapshotById(snapshotId)

    suspend fun walletHomeBanners() = referralRepository.fetchWalletHomeBanners()

    suspend fun fetchSessionsSuspend(ids: List<String>) = userRepository.fetchSessionsSuspend(ids)

    suspend fun findBondBotUrl() = userRepository.findOrSyncApp(MIXIN_BOND_USER_ID)

    suspend fun findOrSyncApp(appId: String) = userRepository.findOrSyncApp(appId)

    fun utxoItem(asset: String): LiveData<PagingData<UtxoItem>> {
        return tokenRepository.utxoItem(asset)
    }

    suspend fun removeUtxo(outputId: String) = tokenRepository.removeUtxo(outputId)

    suspend fun refreshUser(
        userId: String,
        quiet: Boolean = false,
    ) = userRepository.refreshUser(userId, quiet)

    suspend fun findLatestOutputSequenceByAsset(asset: String) = tokenRepository.findLatestOutputSequenceByAsset(asset)

    suspend fun insertOutputs(outputs: List<Output>) = withContext(SINGLE_DB_THREAD) { tokenRepository.insertOutputs(outputs) }

    suspend fun deleteByKernelAssetIdAndOffset(
        kernelAssetId: String,
        offset: Long,
    ) = tokenRepository.deleteByKernelAssetIdAndOffset(kernelAssetId, offset)

    suspend fun getOutputs(
        members: String,
        threshold: Int,
        offset: Long? = null,
        limit: Int = 500,
        state: String? = null,
        asset: String? = null,
    ) = tokenRepository.getOutputs(
        members,
        threshold,
        offset,
        limit,
        state,
        asset,
    )

    suspend fun priceHistory(
        assetId: String,
        type: String,
    ) = tokenRepository.priceHistory(assetId, type)

    fun marketById(assetId: String) = tokenRepository.marketById(assetId)

    fun marketByCoinId(coinId: String) = tokenRepository.marketByCoinId(coinId)

    fun historyPriceById(assetId: String) = tokenRepository.historyPriceById(assetId)

    fun getWeb3Markets(limit: Int, sort: MarketSort):
        Flow<PagingData<MarketItem>> {
        return Pager(
            config = PagingConfig(
                pageSize = 20,
                prefetchDistance =10,
                enablePlaceholders = true
            ),
            pagingSourceFactory = { tokenRepository.getWeb3Markets(limit, sort) }
        ).flow.cachedIn(viewModelScope)
    }

    fun getFavoredWeb3Markets(sort: MarketSort): Flow<PagingData<MarketItem>> {
        return Pager(
            config = PagingConfig(
                pageSize = 20,
                prefetchDistance =10,
                enablePlaceholders = true
            ),
            pagingSourceFactory = { tokenRepository.getFavoredWeb3Markets(sort) }
        ).flow
    }

    suspend fun findTokensByCoinId(coinId: String): List<TokenItem> = tokenRepository.findTokensByCoinId(coinId)

    suspend fun findTokenIdsByCoinId(coinId: String) = tokenRepository.findTokenIdsByCoinId(coinId)

    suspend fun findMarketItemByAssetId(assetId: String) = tokenRepository.findMarketItemByAssetId(assetId)

    suspend fun updateMarketFavored(
        symbol: String,
        coinId: String,
        isFavored: Boolean?,
    ): Boolean =
        withContext(Dispatchers.IO) {
            tokenRepository.updateMarketFavored(symbol, coinId, isFavored)
        }

    suspend fun simpleCoinItem(coinId: String) = tokenRepository.simpleCoinItem(coinId)

    suspend fun simpleCoinItemByAssetId(assetId: String) = tokenRepository.simpleCoinItemByAssetId(assetId)

    fun anyAlertByCoinId(coinId: String) = tokenRepository.anyAlertByCoinId(coinId)

    fun anyAlertByAssetId(assetId: String) = tokenRepository.anyAlertByAssetId(assetId)

    suspend fun refreshMarket(
        coinId: String, endBlock: () -> Unit, failureBlock: (suspend (MixinResponse<Market>) -> Boolean),
        exceptionBlock: (suspend (t: Throwable) -> Boolean)
    ) = tokenRepository.refreshMarket(coinId, endBlock, failureBlock, exceptionBlock)

    suspend fun saltExport(exportRequest: ExportRequest) = accountRepository.saltExport(exportRequest)

    suspend fun getEncryptedTipBody(
        userId: String,
        pin: String,
    ): String = pinCipher.encryptPin(pin, TipBody.forExport(userId))

    suspend fun renameWallet(walletId: String, newName: String) {
        withContext(Dispatchers.IO) {
            try {
                val request = WalletRequest(name = newName.trim(), category = null, addresses = null)
                val response = web3Repository.updateWallet(walletId, request)
                if (response.isSuccess && response.data != null) {
                    // Update local database
                    web3Repository.updateWalletName(walletId, newName)
                    RxBus.publish(WalletRefreshedEvent(walletId, WalletOperationType.RENAME))
                    Timber.d("Successfully renamed wallet $walletId to $newName")
                } else {
                    Timber.e("Failed to rename wallet: ${response.errorCode} - ${response.errorDescription}")
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to rename wallet $walletId")
            }
        }
    }

    suspend fun deleteWallet(walletId: String) {
        try {
            val response = web3Repository.destroyWallet(walletId)
            if (response.isSuccess) {
                web3Repository.deleteTransactionsByWalletId(walletId)
                web3Repository.deleteOutputsByWalletId(walletId)
                web3Repository.deleteAddressesByWalletId(walletId)
                web3Repository.deleteAssetsByWalletId(walletId)
                web3Repository.deleteHiddenTokens(walletId)
                web3Repository.deleteWallet(walletId)
                web3Repository.deleteOrders(walletId)
                CryptoWalletHelper.removePrivate(MixinApplication.appContext, walletId)
                RxBus.publish(WalletRefreshedEvent(walletId, WalletOperationType.DELETE))
            }
        } catch (e: Exception) {
            Timber.e(e)
        }
    }

    suspend fun findWalletById(walletId: String) = web3Repository.findWalletById(walletId)

    suspend fun getClassicWalletId() = web3Repository.getClassicWalletId()

    suspend fun getWalletsExcluding(excludeWalletId: String, chainId: String, query: String) = web3Repository.getWalletsExcluding(excludeWalletId, chainId, query)

    suspend fun getAddresses(walletId: String) = web3Repository.getAddresses(walletId)

    suspend fun checkAddressAndGetDisplayName(destination: String, chainId: String?): Pair<String, Boolean>? {
        return withContext(Dispatchers.IO) {

            if (chainId != null) {
                val existsInAddresses = tokenRepository.findDepositEntry(chainId)?.destination == destination
                if (existsInAddresses) return@withContext Pair(MixinApplication.appContext.getString(R.string.Privacy_Wallet), false)
            }

            val wallet = web3Repository.getWalletByDestination(destination)
            if (wallet != null) {
                return@withContext Pair(wallet.name, true)
            }
            return@withContext null
        }
    }

    suspend fun getWalletByDestination(destination: String) = web3Repository.getWalletByDestination(destination)

    suspend fun getTokenByWalletAndAssetId(walletId: String, assetId: String): Web3TokenItem? = withContext(Dispatchers.IO) {
        web3Repository.getTokenByWalletAndAssetId(walletId, assetId)
    }

    suspend fun findChainById(chainId: String): Web3Chain? {
        return web3Repository.findChainById(chainId)
    }

}
