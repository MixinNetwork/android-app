@file:Suppress("DEPRECATION")

package one.mixin.android.repository

import android.os.CancellationSignal
import androidx.lifecycle.LiveData
import androidx.lifecycle.asLiveData
import androidx.paging.ExperimentalPagingApi
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.liveData
import androidx.room3.RoomRawQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import one.mixin.android.BuildConfig.VERSION_NAME
import one.mixin.android.Constants
import one.mixin.android.Constants.SAFE_PUBLIC_KEY
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.handleMixinResponse
import one.mixin.android.api.request.AddressRequest
import one.mixin.android.api.request.DepositEntryRequest
import one.mixin.android.api.request.GhostKeyRequest
import one.mixin.android.api.request.Pin
import one.mixin.android.api.request.RampWebUrlRequest
import one.mixin.android.api.request.RouteTickerRequest
import one.mixin.android.api.request.TransactionRequest
import one.mixin.android.api.request.TransferRequest
import one.mixin.android.api.request.web3.Web3RawTransactionRequest
import one.mixin.android.api.response.RampWebUrlResponse
import one.mixin.android.api.response.RouteTickerResponse
import one.mixin.android.api.response.TransactionResponse
import one.mixin.android.api.response.WithdrawalResponse
import one.mixin.android.api.response.web3.ParsedTx
import one.mixin.android.api.response.web3.QuoteResult
import one.mixin.android.api.response.web3.WalletOutput
import one.mixin.android.api.service.AddressService
import one.mixin.android.api.service.AssetService
import one.mixin.android.api.service.RouteService
import one.mixin.android.api.service.TokenService
import one.mixin.android.api.service.UserService
import one.mixin.android.api.service.UtxoService
import one.mixin.android.crypto.sha3Sum256
import one.mixin.android.crypto.verifyCurve25519Signature
import one.mixin.android.db.AddressDao
import one.mixin.android.db.AlertDao
import one.mixin.android.db.ChainDao
import one.mixin.android.db.DepositDao
import one.mixin.android.db.HistoryPriceDao
import one.mixin.android.db.InscriptionCollectionDao
import one.mixin.android.db.InscriptionDao
import one.mixin.android.db.MarketCapRankDao
import one.mixin.android.db.MarketCategoryDao
import one.mixin.android.db.MarketCoinDao
import one.mixin.android.db.MarketDao
import one.mixin.android.db.MarketFavoredDao
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.OrderDao
import one.mixin.android.db.OutputDao
import one.mixin.android.extension.escapeSql
import one.mixin.android.db.RawTransactionDao
import one.mixin.android.db.SafeSnapshotDao
import one.mixin.android.db.TokenDao
import one.mixin.android.db.TokenDao.Companion.POSTFIX_ASSET_ITEM_NOT_HIDDEN
import one.mixin.android.db.TokenDao.Companion.PREFIX_ASSET_ITEM
import one.mixin.android.db.TokensExtraDao
import one.mixin.android.db.TopAssetDao
import one.mixin.android.db.TraceDao
import one.mixin.android.db.UserDao
import one.mixin.android.db.flow.MessageFlow
import one.mixin.android.db.insertMessage
import one.mixin.android.db.WalletDatabase
import one.mixin.android.db.withRoomTransaction
import one.mixin.android.db.property.Web3PropertyHelper
import one.mixin.android.db.provider.DataProvider
import one.mixin.android.db.web3.WalletOutputDao
import one.mixin.android.db.web3.Web3AddressDao
import one.mixin.android.db.web3.Web3RawTransactionDao
import one.mixin.android.db.web3.Web3TokenDao
import one.mixin.android.db.web3.Web3TransactionDao
import one.mixin.android.db.web3.Web3WalletDao
import one.mixin.android.db.web3.vo.AssetChange
import one.mixin.android.db.web3.vo.TransactionStatus
import one.mixin.android.db.web3.vo.TransactionType
import one.mixin.android.db.web3.vo.Web3RawTransaction
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.db.web3.vo.Web3Transaction
import one.mixin.android.db.web3.vo.buildGaslessBroadcastPendingRawMarker
import one.mixin.android.db.web3.vo.buildGaslessSponsorPendingRawMarker
import one.mixin.android.extension.hexString
import one.mixin.android.extension.hexStringToByteArray
import one.mixin.android.extension.isUUID
import one.mixin.android.extension.nowInUtc
import one.mixin.android.extension.toast
import one.mixin.android.extension.within6Hours
import one.mixin.android.job.MixinJobManager
import one.mixin.android.job.SyncInscriptionMessageJob
import one.mixin.android.tip.wc.SortOrder
import one.mixin.android.ui.home.web3.widget.MarketSort
import one.mixin.android.ui.home.web3.widget.MarketWatchlistAppWidgetProvider
import one.mixin.android.ui.wallet.FilterParams
import one.mixin.android.ui.wallet.adapter.SnapshotsMediator
import one.mixin.android.ui.wallet.alert.vo.Alert
import one.mixin.android.ui.wallet.alert.vo.AlertRequest
import one.mixin.android.ui.wallet.alert.vo.AlertUpdateRequest
import one.mixin.android.ui.wallet.fiatmoney.requestRouteAPI
import one.mixin.android.util.ErrorHandler
import one.mixin.android.util.ErrorHandler.Companion.FORBIDDEN
import one.mixin.android.util.ErrorHandler.Companion.NOT_FOUND
import one.mixin.android.vo.Address
import one.mixin.android.vo.AddressItem
import one.mixin.android.vo.Chain
import one.mixin.android.vo.InscriptionCollection
import one.mixin.android.vo.InscriptionItem
import one.mixin.android.vo.MessageCategory
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.PriceAndChange
import one.mixin.android.vo.SnapshotItem
import one.mixin.android.vo.Trace
import one.mixin.android.vo.UtxoItem
import one.mixin.android.vo.assetIdToAsset
import one.mixin.android.vo.createMessage
import one.mixin.android.vo.market.Market
import one.mixin.android.vo.market.MarketCapRank
import one.mixin.android.vo.market.MarketCategory
import one.mixin.android.vo.market.MarketCoin
import one.mixin.android.vo.market.MarketFavored
import one.mixin.android.vo.market.MarketItem
import one.mixin.android.vo.market.MarketRefreshResult
import one.mixin.android.vo.route.OrderItem
import one.mixin.android.vo.safe.DepositEntry
import one.mixin.android.vo.safe.Output
import one.mixin.android.vo.safe.RawTransaction
import one.mixin.android.vo.safe.RawTransactionType
import one.mixin.android.vo.safe.SafeCollectible
import one.mixin.android.vo.safe.SafeCollection
import one.mixin.android.vo.safe.SafeSnapshot
import one.mixin.android.vo.safe.SafeSnapshotType
import one.mixin.android.vo.safe.SafeWithdrawal
import one.mixin.android.vo.safe.Token
import one.mixin.android.vo.safe.TokenSearchUpdate
import one.mixin.android.vo.safe.resolvedTokenLevel
import one.mixin.android.vo.safe.toSearchUpdate
import one.mixin.android.vo.safe.TokenItem
import one.mixin.android.vo.safe.TokensExtra
import one.mixin.android.vo.safe.UnifiedAssetItem
import one.mixin.android.vo.safe.toAssetItem
import one.mixin.android.vo.safe.toPriceAndChange
import one.mixin.android.vo.sumsub.ProfileResponse
import one.mixin.android.web3.js.Web3Signer
import org.threeten.bp.Instant
import retrofit2.Response
import timber.log.Timber
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.util.UUID
import javax.inject.Inject
import kotlin.String
import org.bitcoinj.core.Transaction
import org.sol4kt.VersionedTransactionCompat

private const val CATEGORY_ALL = "all"
private const val CATEGORY_FAVORITE = "favorite"
private const val MARKET_COINS_DELETE_BATCH_SIZE = 500

class TokenRepository
    @Inject
    constructor(
        private val appDatabase: MixinDatabase,
        private val walletDatabase: WalletDatabase,
        private val tokenService: TokenService,
        private val assetService: AssetService,
        private val utxoService: UtxoService,
        private val userService: UserService,
        private val routeService: RouteService,
        private val tokenDao: TokenDao,
        private val tokensExtraDao: TokensExtraDao,
        private val safeSnapshotDao: SafeSnapshotDao,
        private val addressDao: AddressDao,
        private val addressService: AddressService,
        private val hotAssetDao: TopAssetDao,
        private val traceDao: TraceDao,
        private val chainDao: ChainDao,
        private val depositDao: DepositDao,
        private val rawTransactionDao: RawTransactionDao,
        private val outputDao: OutputDao,
        private val userDao: UserDao,
        private val inscriptionDao: InscriptionDao,
        private val inscriptionCollectionDao: InscriptionCollectionDao,
        private val historyPriceDao: HistoryPriceDao,
        private val marketDao: MarketDao,
        private val marketCoinDao: MarketCoinDao,
        private val marketFavoredDao: MarketFavoredDao,
        private val marketCapRankDao: MarketCapRankDao,
        private val marketCategoryDao: MarketCategoryDao,
        private val alertDao: AlertDao,
        private val orderDao: OrderDao,
        private val web3TokenDao: Web3TokenDao,
        private val web3TransactionDao: Web3TransactionDao,
        private val web3RawTransactionDao: Web3RawTransactionDao,
        private val walletOutputDao: WalletOutputDao,
        private val web3WalletDao: Web3WalletDao,
        private val jobManager: MixinJobManager,
        private val web3AddressDao: Web3AddressDao,
    ) {
        fun assets() = tokenService.assets()

        suspend fun simpleAssetsWithBalance() = tokenDao.simpleAssetsWithBalance()

        suspend fun tokenEntry(ids: Array<String>) = tokenDao.tokenEntry(ids)

        suspend fun tokenEntry() = tokenDao.tokenEntry()

        fun insert(asset: Token) {
            tokenDao.insert(asset)
        }

        fun insertList(asset: List<Token>) {
            tokenDao.insertList(asset)
        }

        suspend fun asset(id: String) = tokenService.getAssetByIdSuspend(id)

        suspend fun getAssetPrecisionById(id: String) = tokenService.getAssetPrecisionById(id)

        suspend fun findOrSyncAsset(
            assetId: String,
        ): TokenItem? {
            var assetItem = tokenDao.findAssetItemById(assetId)
            if (assetItem == null) {
                assetItem = syncAsset(assetId)
            }
            if (assetItem != null && assetItem.chainId != assetItem.assetId && simpleAsset(assetItem.chainId) == null) {
                val chain = syncAsset(assetItem.chainId)
                assetItem.chainIconUrl = chain?.chainIconUrl
                assetItem.chainSymbol = chain?.chainSymbol
                assetItem.chainName = chain?.chainName
            }
            return assetItem
        }

        suspend fun findOrSyncAssetByInscription(
            collectionHash: String, instantiationHash: String
        ): TokenItem? {
            var assetItem = tokenDao.findAssetItemByCollectionHash(collectionHash)
            val output = outputDao.findOutputByHash(instantiationHash) ?: return null
            if (assetItem == null) {
                assetItem = syncAssetByKernel(output.asset)

            }
            if (assetItem != null && assetItem.chainId != assetItem.assetId && simpleAsset(assetItem.chainId) == null) {
                val chain = syncAsset(assetItem.chainId)
                assetItem.chainIconUrl = chain?.chainIconUrl
                assetItem.chainSymbol = chain?.chainSymbol
                assetItem.chainName = chain?.chainName
            }
            return assetItem
        }

        suspend fun syncDepositEntry(chainId: String, assetId: String): Pair<DepositEntry?, Int> {
            var code = 200
            val depositEntry =
                handleMixinResponse(
                    invokeNetwork = {
                        utxoService.createDeposit(
                            DepositEntryRequest(chainId, assetId, null),
                        )
                    },
                    failureBlock = {
                        code = it.errorCode
                        code == ErrorHandler.ADDRESS_GENERATING
                    },
                    successBlock = { resp ->
                        val pubs = SAFE_PUBLIC_KEY.map { it.hexStringToByteArray() }
                        resp.data?.filter {
                            val message =
                                if (it.tag.isNullOrBlank()) {
                                    it.destination
                                } else {
                                    "${it.destination}:${it.tag}"
                                }.toByteArray().sha3Sum256()
                            val signature = it.signature.hexStringToByteArray()
                            pubs.any { pub -> verifyCurve25519Signature(message, signature, pub) }
                        }?.let { list ->
                            depositDao.insertAll(chainId, list)
                            list.find { it.isPrimary }
                        }
                    },
                )
            return Pair(depositEntry, code)
        }

        suspend fun createDepositWithAmount(chainId: String, assetId: String, amount: String): DepositEntry? {
            val resp = utxoService.createDeposit(DepositEntryRequest(chainId, assetId, amount))
            val pubs = SAFE_PUBLIC_KEY.map { it.hexStringToByteArray() }
            val list = resp.data?.filter {
                val message =
                    if (it.tag.isNullOrBlank()) {
                        it.destination
                    } else {
                        "${it.destination}:${it.tag}"
                    }.toByteArray().sha3Sum256()
                val signature = it.signature.hexStringToByteArray()
                pubs.any { pub -> verifyCurve25519Signature(message, signature, pub) }
            }
            return list?.find { it.isPrimary }
        }

        suspend fun findDepositEntry(chainId: String) = depositDao.findDepositEntry(chainId)

        suspend fun findAndSyncDepositEntry(chainId: String, assetId: String): DepositEntry? {
            return depositDao.findDepositEntry(chainId) ?: syncDepositEntry(chainId, assetId).first
        }

        suspend fun findDepositEntryDestinations() = depositDao.findDepositEntryDestinations()

        suspend fun findAndCheckDepositEntry(chainId: String, assetId: String): Triple<DepositEntry?, Boolean, Int> {
            val oldDeposit = depositDao.findDepositEntry(chainId)
            val (newDeposit, code) = syncDepositEntry(chainId, assetId)
            val result =
                if (code != 200) {
                    null // response error
                } else {
                    newDeposit ?: oldDeposit
                }
            return Triple(result, newDeposit != null && oldDeposit != null && (oldDeposit.destination != newDeposit.destination || oldDeposit.tag != newDeposit.tag), code)
        }

        suspend fun syncAsset(assetId: String): TokenItem? {
            val asset: Token =
                handleMixinResponse(
                    invokeNetwork = {
                        tokenService.getAssetByIdSuspend(assetId)
                    },
                    successBlock = { resp ->
                        resp.data?.let { a ->
                            insert(a)
                            a
                        }
                    },
                    defaultErrorHandle = {
                        Timber.e("Failed to sync asset $assetId: ${it.errorDescription}")
                    }
                ) ?: return null

            val exists = chainDao.checkExistsById(asset.chainId)
            if (exists == null) {
                handleMixinResponse(
                    invokeNetwork = {
                        tokenService.getChainById(asset.chainId)
                    },
                    successBlock = { resp ->
                        resp.data?.let { c ->
                            chainDao.upsertSuspend(c)
                        }
                    },
                    defaultErrorHandle = {
                        Timber.e("Failed to sync chain for asset $assetId: ${it.errorDescription}")
                    }
                )
            }

            return tokenDao.findAssetItemById(assetId)
        }

        suspend fun syncAndFindTokens(assetIds: List<String>): List<TokenItem> {
            handleMixinResponse(
                invokeNetwork = { tokenService.fetchTokenSuspend(assetIds) },
                successBlock = { resp ->
                   resp.data?.let { list ->
                       tokenDao.insertListSuspend(list)
                       list
                   }
                }
            ) ?: return emptyList()
            return tokenDao.findTokenItems(assetIds)
        }

        suspend fun checkAndSyncTokens(assetIds: List<String>) {
            val list = tokenDao.findTokenItems(assetIds)
            if (list.size == assetIds.size) return
            handleMixinResponse(
                invokeNetwork = { tokenService.fetchTokenSuspend(assetIds) },
                successBlock = { resp ->
                    resp.data?.let { list ->
                        tokenDao.insertListSuspend(list)
                        list
                    }
                }
            )
        }

        suspend fun syncAssetByKernel(kernelAssetId: String): TokenItem? {
            val asset: Token =
                handleMixinResponse(
                    invokeNetwork = {
                        tokenService.getAssetByIdSuspend(kernelAssetId)
                    },
                    successBlock = { resp ->
                        resp.data?.let { a ->
                            insert(a)
                            a
                        }
                    },
                ) ?: return null

            val exists = chainDao.checkExistsById(asset.chainId)
            if (exists == null) {
                handleMixinResponse(
                    invokeNetwork = {
                        tokenService.getChainById(asset.chainId)
                    },
                    successBlock = { resp ->
                        resp.data?.let { c ->
                            chainDao.upsertSuspend(c)
                        }
                    },
                )
            }

            return tokenDao.findTokenItemByAsset(kernelAssetId)
        }

        private suspend fun simpleAsset(id: String) = tokenDao.simpleAsset(id)

        suspend fun insertPendingDeposit(snapshot: List<SafeSnapshot>) = safeSnapshotDao.insertPendingDeposit(snapshot)

        @ExperimentalPagingApi
        fun snapshots(
            assetId: String,
            type: String? = null,
            otherType: String? = null,
            orderByAmount: Boolean = false,
        ): LiveData<PagingData<SnapshotItem>> =
            Pager(
                config =
                    PagingConfig(
                        pageSize = Constants.PAGE_SIZE,
                        enablePlaceholders = true,
                    ),
                pagingSourceFactory = {
                    if (type == null) {
                        if (orderByAmount) {
                            safeSnapshotDao.snapshotsOrderByAmountPaging(assetId)
                        } else {
                            safeSnapshotDao.snapshotsPaging(assetId)
                        }
                    } else {
                        if (orderByAmount) {
                            safeSnapshotDao.snapshotsByTypeOrderByAmountPaging(assetId, type, otherType)
                        } else {
                            safeSnapshotDao.snapshotsByTypePaging(assetId, type, otherType)
                        }
                    }
                },
                remoteMediator =
                    SnapshotsMediator(
                        tokenService,
                        safeSnapshotDao,
                        tokenDao,
                        jobManager,
                        assetId,
                    ),
            ).liveData

        fun snapshotsLimit(id: String) = safeSnapshotDao.snapshotsLimit(id)

        @OptIn(ExperimentalCoroutinesApi::class)
        fun recentSnapshotsLimit(): LiveData<List<SnapshotItem>> =
            appDatabase.invalidationTracker.createFlow(
                "safe_snapshots", "tokens", "users", "inscription_items", "inscription_collections", "addresses", "raw_transactions",
            ).mapLatest {
                safeSnapshotDao.recentSnapshotsLimit().map { mapSnapshotItem(it) }
            }.flowOn(Dispatchers.IO).asLiveData()

        suspend fun snapshotLocal(
            assetId: String,
            snapshotId: String,
        ) =
            safeSnapshotDao.snapshotLocal(assetId, snapshotId)?.let { mapSnapshotItem(it) }

        suspend fun findAddressByDestination(receiver: String, tag: String, chainId: String?): String? {
            return if (chainId == null) {
                addressDao.findAddressByDestination(receiver, tag, Constants.Web3EvmChainIds)
            } else {
                addressDao.findAddressByDestination(receiver, tag, chainId, chainId in Constants.Web3EvmChainIds)
            }
        }

        fun insertSnapshot(snapshot: SafeSnapshot) = safeSnapshotDao.insert(snapshot)

        fun getXIN() = tokenDao.getXIN()

        suspend fun paySuspend(request: TransferRequest) = tokenService.paySuspend(request)

        suspend fun updateHidden(
            id: String,
            hidden: Boolean,
        ) {
            appDatabase.withRoomTransaction {
                val tokensExtra = tokensExtraDao.findByAssetId(id)
                if (tokensExtra != null) {
                    tokensExtraDao.updateHiddenByAssetId(id, hidden)
                } else {
                    tokensExtraDao.insertSuspend(TokensExtra(id, assetIdToAsset(id), hidden, "0", nowInUtc()))
                }
            }
        }

        fun hiddenAssetItems() = tokenDao.hiddenAssetItems()

        fun addresses(id: String) = addressDao.addresses(id)

        fun addressesFlow(id: String) = addressDao.addressesFlow(id)

        fun allAddressesFlow() = addressDao.allAddressesFlow()

        suspend fun getChains() = chainDao.getChains()

        // The chains table is only fully populated by RefreshTokensJob, fetch all chains here for the address book
        suspend fun refreshChains() {
            val response = tokenService.getChains()
            val chains = response.data
            if (response.isSuccess && !chains.isNullOrEmpty()) {
                chainDao.insertListSuspend(chains)
            }
        }

        fun observeAddress(addressId: String) = addressDao.observeById(addressId)

        suspend fun saveAddr(addr: Address) = addressDao.insertKeepingLastUsed(listOf(addr))

        suspend fun saveAddresses(addresses: List<Address>) = addressDao.insertKeepingLastUsed(addresses)

        suspend fun markAddressUsed(
            chainId: String,
            destination: String,
            tag: String?,
        ) = addressDao.markUsed(chainId, destination, tag.orEmpty(), chainId in Constants.Web3EvmChainIds, formatAddressLastUsedAt(Instant.now()))

        suspend fun syncAddr(addressRequest: AddressRequest) = addressService.addresses(addressRequest)

        suspend fun deleteAddr(
            id: String,
            pin: String,
        ) = addressService.delete(id, Pin(pin))

        suspend fun deleteLocalAddr(id: String) = addressDao.deleteById(id)

        fun assetItemsNotHidden() = tokenDao.assetItemsNotHidden()

        fun walletHomeAssetItemsNotHiddenLimit(limit: Int) =
            tokenDao.walletHomeAssetItemsNotHiddenLimit(limit)

        fun walletHomeTokenSummary() = tokenDao.walletHomeTokenSummary()

        fun assetItemsNotHiddenRaw() = tokenDao.assetItemsNotHiddenRaw(
            RoomRawQuery("$PREFIX_ASSET_ITEM $POSTFIX_ASSET_ITEM_NOT_HIDDEN"))

        fun assetItems() = tokenDao.assetItems()

        fun coinItems() = marketDao.coinItems()

        suspend fun allAssetItems() = tokenDao.allAssetItems()

        fun assetItems(assetIds: List<String>) = tokenDao.assetItems(assetIds)

        suspend fun findTokenItems(ids: List<String>): List<TokenItem> = tokenDao.findTokenItems(ids)

        suspend fun findAssetItemsWithBalance(): List<TokenItem> = tokenDao.findAssetItemsWithBalance()

        suspend fun findUnifiedAssetItem(): List<UnifiedAssetItem> = tokenDao.findUnifiedAssetItem()

        suspend fun findWeb3AssetItemsWithBalance(walletId: String): List<Web3TokenItem> = web3TokenDao.findAssetItemsWithBalance(walletId)

        fun web3TokenItems(walletId: String): LiveData<List<Web3TokenItem>> = web3TokenDao.web3TokenItems(walletId)

        fun web3TokenItemsExcludeHidden(walletId: String): LiveData<List<Web3TokenItem>> = web3TokenDao.web3TokenItemsExcludeHidden(walletId)

        fun web3TokenItemsExcludeHiddenWithBalance(walletId: String): LiveData<List<Web3TokenItem>> = web3TokenDao.web3TokenItemsExcludeHiddenWithBalance(walletId)

        fun web3TokenItemsAll(): LiveData<List<Web3TokenItem>> = web3TokenDao.web3TokenItemsAll()

        fun web3TokenItemsFromAllOrders(): LiveData<List<Web3TokenItem>> = web3TokenDao.web3TokenItemsFromAllOrders()

        fun web3TokenItemsFromOrdersByWalletIds(walletIds: List<String>): LiveData<List<Web3TokenItem>> = web3TokenDao.web3TokenItemsFromOrdersByWalletIds(walletIds)

        suspend fun fuzzySearchToken(
            query: String,
            cancellationSignal: CancellationSignal,
        ) =
            DataProvider.fuzzySearchToken(query, query, appDatabase, cancellationSignal)

        suspend fun fuzzySearchAssetIgnoreAmount(query: String) =
            tokenDao.fuzzySearchAssetIgnoreAmount(query, query)

        fun assetItem(id: String): LiveData<TokenItem?> = tokenDao.assetItem(id)

        fun assetItemFlow(id: String): Flow<TokenItem?> = tokenDao.assetItemFlow(id)

        suspend fun simpleAssetItem(id: String) = tokenDao.simpleAssetItem(id)

        fun assetItemsWithBalance() = tokenDao.assetItemsWithBalance()

        fun usdAssetItemsWithBalance() = tokenDao.usdAssetItemsWithBalance(Constants.usdIds)

        fun snapshotsPagingSource(filterParams: FilterParams): PagingSource<Int, SnapshotItem> {
            return safeSnapshotDao.getSnapshots(filterParams.buildQuery())
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        fun recentAddressTransactions(address: Address): Flow<List<SnapshotItem>> =
            appDatabase.invalidationTracker.createFlow(
                "safe_snapshots", "tokens", "users", "inscription_items", "inscription_collections", "addresses", "raw_transactions",
            ).mapLatest {
                safeSnapshotDao.snapshotItems(FilterParams(address = address).buildQuery(limit = 11))
                    .map { mapSnapshotItem(it, address.chainId) }
            }.flowOn(Dispatchers.IO)

        suspend fun mapSnapshotItem(
            item: SnapshotItem,
            chainId: String? = null,
        ): SnapshotItem = withContext(Dispatchers.IO) {
            val receiver = resolveWithdrawalReceiver(item)
            if (receiver.isNullOrBlank()) {
                return@withContext if (item.label == null) item else item.copy(label = null)
            }
            val resolvedChainId = chainId ?: tokenDao.findChainIdByAssetId(item.assetId)
            val label =
                if (resolvedChainId.isNullOrBlank()) {
                    null
                } else {
                    findAddressLabelByReceiver(receiver, resolvedChainId)
                }
            if (label == item.label) item else item.copy(label = label)
        }

        private fun resolveWithdrawalReceiver(item: SnapshotItem): String? {
            val withdrawal = item.withdrawal ?: return null
            if (item.type == SafeSnapshotType.withdrawal.name) {
                val traceId = item.traceId
                if (!traceId.isNullOrBlank()) {
                    val rawReceiver = rawTransactionDao.findRawTransaction(traceId, RawTransactionType.WITHDRAWAL.value)?.receiverId
                    if (!rawReceiver.isNullOrBlank()) {
                        return rawReceiver
                    }
                }
            }
            return withdrawal.receiver.takeIf { it.isNotBlank() }
        }

        private suspend fun findAddressLabelByReceiver(
            receiver: String,
            chainId: String,
        ): String? {
            findAddressByDestination(receiver, "", chainId)?.let { return it }
            var separator = receiver.indexOf(':')
            while (separator >= 0) {
                val tag = receiver.substring(separator + 1)
                if (tag.isNotEmpty()) {
                    findAddressByDestination(receiver.substring(0, separator), tag, chainId)?.let { return it }
                }
                separator = receiver.indexOf(':', separator + 1)
            }
            return null
        }

        suspend fun deleteAllWeb3Transactions() {
            val addresses = web3AddressDao.getAddress()
            web3TransactionDao.deleteAllTransactions()
            addresses.forEach { address ->
                Web3PropertyHelper.deleteKeyValue(address.destination)
            }
        }

        suspend fun deleteWallets() {
            web3WalletDao.deleteAllWallets()
        }

        suspend fun deleteAllOrders() {
            orderDao.deleteAllOrders()
        }

        suspend fun getRawTransactionByHashAndChain(walletId: String, hash: String, chainId: String) = web3RawTransactionDao.getRawTransactionByHashAndChain(walletId, hash, chainId)

        fun observeOrder(orderId: String) = orderDao.observeOrder(orderId)

        suspend fun allPendingDeposit() = tokenService.allPendingDeposits()

        fun getPendingDisplays() = safeSnapshotDao.getPendingDisplays()

        suspend fun getPendingSnapshot(assetId: String) = safeSnapshotDao.getPendingSnapshot(assetId)

        suspend fun pendingDeposits(
            asset: String,
        ) = tokenService.pendingDeposits(asset)

        suspend fun clearAllPendingDeposits() = safeSnapshotDao.clearAllPendingDeposits()

        suspend fun clearPendingDepositsByAssetId(assetId: String) =
            safeSnapshotDao.clearPendingDepositsByAssetId(assetId)

        suspend fun queryAsset(walletId: String?, query: String, web3: Boolean = false): List<TokenItem> {
            val localLike = if (web3) {
                web3TokenDao.fuzzySearchAsset(walletId ?: "", query.escapeSql()).map { t -> t.toTokenItem() }
            } else emptyList()

            val response =
                try {
                    queryAssets(query)
                } catch (t: Throwable) {
                    ErrorHandler.handleError(t)
                    return  localLike
                }
            if (response.isSuccess) {
                val assetList = response.data as List<Token>
                if (assetList.isEmpty()) {
                    return  localLike
                }
                val tokenItemList = arrayListOf<TokenItem>()
                assetList.mapTo(tokenItemList) { asset ->
                    var chainIconUrl = getIconUrl(asset.chainId)
                    if (chainIconUrl == null) {
                        chainIconUrl = fetchAsset(asset.chainId)
                    }
                    asset.toAssetItem(chainIconUrl)
                }
                val localTokens = if (web3) emptyMap() else tokenDao.suspendFindAssetsByIds(assetList.map { it.assetId }).associateBy { it.assetId }
                val updates = arrayListOf<TokenSearchUpdate>()
                tokenItemList.forEach {
                    val exists = localTokens[it.assetId]
                    if (exists != null) {
                        updates.add(it.toSearchUpdate(exists.primitiveAssetId, exists.level))
                    }
                }

                if (updates.isNotEmpty()) {
                    tokenDao.updateSearchResults(updates)
                }
                val result = tokenItemList.map { remote ->
                    localTokens[remote.assetId]?.let { local ->
                        remote.copy(
                            balance = local.balance,
                            hidden = local.hidden,
                            chainIconUrl = remote.chainIconUrl ?: local.chainIconUrl,
                            chainSymbol = local.chainSymbol,
                            chainName = local.chainName,
                            withdrawalMemoPossibility = local.withdrawalMemoPossibility,
                            primitiveAssetId = remote.primitiveAssetId ?: local.primitiveAssetId,
                            level = resolvedTokenLevel(remote.level, local.level),
                        )
                    } ?: remote
                }
                return if (web3) {
                    (result + localLike
                        .filter { t -> result.any { r -> r.assetId == t.assetId }.not() })
                } else {
                    result
                }
            }
            return localLike
        }

        private suspend fun fetchAsset(assetId: String) =
            withContext(Dispatchers.IO) {
                val r =
                    try {
                        asset(assetId)
                    } catch (t: Throwable) {
                        ErrorHandler.handleError(t)
                        return@withContext null
                    }
                if (r.isSuccess) {
                    r.data?.let {
                        insert(it)
                        return@withContext it.iconUrl
                    }
                } else {
                    ErrorHandler.handleMixinError(r.errorCode, r.errorDescription)
                }
                return@withContext null
            }

        private suspend fun queryAssets(query: String) = tokenService.queryAssets(query)

        private suspend fun getIconUrl(id: String) = chainDao.getIconUrl(id)

        fun observeTopAssets() = hotAssetDao.topAssets()

        fun topAssetItemsNotHiddenLimit() = tokenDao.topAssetItemsNotHiddenLimit()

        suspend fun findAssetItemById(assetId: String) = tokenDao.findAssetItemById(assetId)

        suspend fun findAssetItemByCollectionHash(collectionHash: String) = tokenDao.findAssetItemByCollectionHash(collectionHash)

        suspend fun findAssetsByIds(assetIds: List<String>) = tokenDao.suspendFindAssetsByIds(assetIds).filter { it.primitiveAssetId.isNullOrEmpty() }

        suspend fun findSnapshotById(snapshotId: String) = safeSnapshotDao.findSnapshotById(snapshotId)
        suspend fun refreshAndGetSnapshot(snapshotId: String): SnapshotItem? {
            var result: SnapshotItem? = null
            handleMixinResponse(
                invokeNetwork = {
                    tokenService.getSnapshotById(snapshotId)
                },
                successBlock = { response ->
                    response.data?.let {
                        safeSnapshotDao.insert(it)
                        result = safeSnapshotDao.findSnapshotById(snapshotId)
                    }
                },
                defaultErrorHandle = {}
            )
            return result
        }

        suspend fun insertTrace(trace: Trace) = traceDao.insertSuspend(trace)

        suspend fun suspendFindTraceById(traceId: String): Trace? =
            traceDao.suspendFindTraceById(traceId)

        suspend fun getTransactionsById(traceId: String) = utxoService.getTransactionsById(traceId)

        suspend fun getListTransactionsById(traceId: String): MixinResponse<List<TransactionResponse>> {
            val response = utxoService.getTransactionsById(traceId)
            return if (response.isSuccess) {
                MixinResponse(Response.success(listOf(response.data!!)))
            } else {
                MixinResponse(response.error!!)
            }
        }

        suspend fun findLatestTrace(
            opponentId: String?,
            destination: String?,
            tag: String?,
            amount: String,
            assetId: String,
        ): Pair<Trace?, Boolean> {
            val trace = traceDao.suspendFindTrace(opponentId, destination, tag, amount, assetId) ?: return Pair(null, false)

            val with6hours = trace.createdAt.within6Hours()
            if (!with6hours) {
                return Pair(null, false)
            }

            if (trace.snapshotId.isNullOrBlank()) {
                val response =
                    try {
                        withContext(Dispatchers.IO) {
                            utxoService.getTransactionsById(trace.traceId)
                        }
                    } catch (t: Throwable) {
                        ErrorHandler.handleError(t)
                        return Pair(null, true)
                    }
                return if (response.isSuccess) {
                    val data = response.data!!
                    trace.snapshotId = data.getSnapshotId
                    traceDao.insertSuspend(trace)
                    Pair(trace, false)
                } else {
                    if (response.errorCode == NOT_FOUND) {
                        Pair(null, false)
                    } else {
                        if (response.errorCode == FORBIDDEN) {
                            traceDao.suspendDeleteById(trace.traceId)
                        }
                        ErrorHandler.handleMixinError(response.errorCode, response.errorDescription)
                        Pair(null, true)
                    }
                }
            } else {
                return Pair(trace, false)
            }
        }

        suspend fun transactionsFetch(traceIds: List<String>) = utxoService.transactionsFetch(traceIds)

        suspend fun deletePreviousTraces() = traceDao.deletePreviousTraces()

        suspend fun suspendDeleteTraceById(traceId: String) = traceDao.suspendDeleteById(traceId)

        suspend fun ticker(
            assetId: String,
            offset: String?,
        ) = tokenService.ticker(assetId, offset)

        suspend fun ticker(tickerRequest: RouteTickerRequest): MixinResponse<RouteTickerResponse> =
            routeService.ticker(tickerRequest)

        suspend fun suspendUpdatePrices(priceAndChange: List<PriceAndChange>) =
            tokenDao.suspendUpdatePrices(priceAndChange)

        suspend fun findTotalUSDBalance(): Int = tokenDao.findTotalUSDBalance() ?: 0

        suspend fun findAllAssetIdSuspend() = tokenDao.findAllAssetIdSuspend()

        suspend fun findAssetIdByAssetKey(
            chainId: String,
            assetKey: String,
        ): String? = tokenDao.findAssetIdByAssetKey(chainId, assetKey)

        suspend fun refreshAsset(assetId: String): Token? =
            handleMixinResponse(
                invokeNetwork = { tokenService.getAssetByIdSuspend(assetId) },
                switchContext = Dispatchers.IO,
                successBlock = {
                    it.data?.let { a ->
                        tokenDao.upsertSuspend(a)
                        return@handleMixinResponse a
                    }
                },
            )

        suspend fun profile(): MixinResponse<ProfileResponse> = routeService.profile(VERSION_NAME)

        fun walletOrders(): Flow<List<OrderItem>> = orderDao.orders()

        suspend fun transactionRequest(transactionRequests: List<TransactionRequest>) = utxoService.transactionRequest(transactionRequests)

        suspend fun transactions(transactionRequests: List<TransactionRequest>) = utxoService.transactions(transactionRequests)

        suspend fun ghostKey(ghostKeyRequest: List<GhostKeyRequest>) = utxoService.ghostKey(ghostKeyRequest)

        suspend fun findOutputs(
            limit: Int,
            asset: String,
            inscriptionHash: String? = null,
        ) = if (inscriptionHash != null) {
            outputDao.findUnspentInscriptionByAssetHash(limit, asset, inscriptionHash)
        } else {
            outputDao.findUnspentOutputsByAsset(limit, asset)
        }

        suspend fun findUnspentOutputByHash(inscriptionHash: String) = outputDao.findUnspentOutputByHash(inscriptionHash)

        fun findInscriptionByHash(inscriptionHash: String) = inscriptionDao.findInscriptionByHash(inscriptionHash)

        fun findInscriptionCollectionByHash(inscriptionHash: String) = inscriptionDao.findInscriptionCollectionByHash(inscriptionHash)

        suspend fun findTokenItemByAsset(kernelAssetId: String) = tokenDao.findTokenItemByAsset(kernelAssetId)

        fun insertOutput(output: Output) = outputDao.insert(output)

        fun insertDeposit(data: List<DepositEntry>) {
            depositDao.insertList(data)
        }

        fun insetRawTransaction(rawTransaction: RawTransaction) {
            rawTransactionDao.insert(rawTransaction)
        }

        fun updateRawTransaction(
            requestId: String,
            state: String,
        ) {
            rawTransactionDao.updateRawTransaction(requestId, state)
        }

        fun updateUtxoToSigned(ids: List<String>) {
            val changed = outputDao.updateUtxoToSigned(ids)
            if (changed != ids.size) {
                Timber.e("Update failed, ${ids.joinToString(", ")}")
                throw RuntimeException("Update failed, please try again")
            }
            val unSignedOutputs = outputDao.getUnsignedOutputs(ids)
            if (unSignedOutputs.isNotEmpty()) {
                Timber.e("Update failed, ${unSignedOutputs.joinToString(", ")}")
                throw RuntimeException("Update failed, please try again")
            }
        }

        fun insertSnapshotMessage(
            data: TransactionResponse,
            conversationId: String,
            inscriptionHash: String?,
        ) {
            val snapshotId = data.getSnapshotId
            if (conversationId != "" && data.userId.isUUID()) {
                val category =
                    if (inscriptionHash != null) {
                        MessageCategory.SYSTEM_SAFE_INSCRIPTION.name
                    } else {
                        MessageCategory.SYSTEM_SAFE_SNAPSHOT.name
                    }
                val message = createMessage(UUID.randomUUID().toString(), conversationId, data.userId, category, inscriptionHash ?: "", data.createdAt, MessageStatus.DELIVERED.name, SafeSnapshotType.snapshot.name, null, snapshotId)
                appDatabase.insertMessage(message)
                if (inscriptionHash != null) {
                    jobManager.addJobInBackground(SyncInscriptionMessageJob(conversationId, message.messageId, inscriptionHash, snapshotId))
                }
                MessageFlow.insert(message.conversationId, message.messageId)
            }
        }

        fun insertSafeSnapshot(
            snapshotId: String,
            userId: String,
            opponentId: String,
            transactionHash: String,
            requestId: String,
            assetId: String,
            amount: String,
            memo: String?,
            type: SafeSnapshotType,
            withdrawal: SafeWithdrawal? = null,
            reference: String? = null,
        ) {
            val snapshot = SafeSnapshot(snapshotId, type.name, assetId, "-$amount", userId, opponentId, memo?.toByteArray()?.hexString() ?: "", transactionHash, nowInUtc(), requestId, null, null, null, null, withdrawal, reference)
            safeSnapshotDao.insert(snapshot)
        }

        fun findUser(userId: String) = userDao.findUser(userId)

        fun findRawTransaction(traceId: String) = rawTransactionDao.findRawTransaction(traceId)

        suspend fun getFees(
            id: String,
            destination: String,
        ): MixinResponse<List<WithdrawalResponse>> {
            val r = tokenService.getFees(id, destination)
            if (r.isSuccess) {
                r.data?.forEach { fee ->
                    val assetId = fee.assetId
                    if (assetId.isNullOrEmpty().not()) {
                        withContext(Dispatchers.IO) {
                            findOrSyncAsset(assetId)
                        }
                    }
                    // do nothing
                }
            }
            return r
        }

        suspend fun getMultisigs(requestId: String) = utxoService.getMultisigs(requestId)

        suspend fun signTransactionMultisigs(
            requestId: String,
            transactionRequest: TransactionRequest,
        ) = utxoService.signTransactionMultisigs(requestId, transactionRequest)

        suspend fun unlockTransactionMultisigs(requestId: String) = utxoService.unlockTransactionMultisigs(requestId)

        fun utxoItem(asset: String): LiveData<PagingData<UtxoItem>> {
            return Pager(
                config =
                    PagingConfig(
                        pageSize = Constants.PAGE_SIZE,
                        enablePlaceholders = true,
                    ),
                pagingSourceFactory = {
                    outputDao.utxoItem(asset)
                },
            ).liveData
        }

        suspend fun removeUtxo(outputId: String) = outputDao.removeUtxo(outputId)

        fun firstUnspentTransaction() = rawTransactionDao.findUnspentTransaction()

        suspend fun findLastWithdrawalSnapshotByReceiver(formatDestination: String) = safeSnapshotDao.findLastWithdrawalSnapshotByReceiver(formatDestination)

        suspend fun findLatestOutputSequenceByAsset(asset: String) = outputDao.findLatestOutputSequenceByAsset(asset)

        fun insertOutputs(outputs: List<Output>) = outputDao.insertList(outputs)

        suspend fun deleteByKernelAssetIdAndOffset(
            asset: String,
            offset: Long,
        ) = outputDao.deleteByKernelAssetIdAndOffset(asset, offset)

        suspend fun getOutputs(
            members: String,
            threshold: Int,
            offset: Long? = null,
            limit: Int = 500,
            state: String? = null,
            asset: String? = null,
        ) = utxoService.getOutputs(
            members,
            threshold,
            offset,
            limit,
            state,
            asset,
        )

        suspend fun findTokensExtra(asset: String) = tokensExtraDao.findByAssetId(asset)

        fun collectibles(sortOrder: SortOrder): LiveData<List<SafeCollectible>> = outputDao.collectibles(sortOrder.name)

        fun inscriptionItemsFlowByCollectionHash(collectionHash: String): Flow<List<InscriptionItem>> = inscriptionCollectionDao.inscriptionItemsFlowByCollectionHash(collectionHash)

        fun collectiblesByHash(collectionHash: String): LiveData<List<SafeCollectible>> = outputDao.collectiblesByHash(collectionHash)

        suspend fun findCollectiblesByHashes(hashes: List<String>): List<SafeCollectible> = outputDao.findCollectiblesByHashes(hashes)

        fun collections(sortOrder: SortOrder): LiveData<List<SafeCollection>> = outputDao.collections(sortOrder.name)

        fun collectionByHash(hash: String): LiveData<SafeCollection?> = outputDao.collectionByHash(hash)

        fun collectionFlowByHash(hash: String): Flow<InscriptionCollection?> = inscriptionCollectionDao.collectionFlowByHash(hash)

        fun inscriptionByHash(hash: String) = inscriptionDao.inscriptionByHash(hash)

        suspend fun fuzzyInscription(
            escapedQuery: String,
            cancellationSignal: CancellationSignal,
        ): List<SafeCollectible> {
            return DataProvider.fuzzyInscription(escapedQuery, appDatabase, cancellationSignal)
        }

        fun inscriptionStateByHash(hash: String) = outputDao.inscriptionStateByHash(hash)

        suspend fun getInscriptionItem(hash: String): InscriptionItem? {
            val response = tokenService.getInscriptionItem(hash)
            if (response.isSuccess) {
                inscriptionDao.insert(response.data!!)
                return response.data!!
            } else {
                return null
            }
        }

        suspend fun getInscriptionCollection(hash: String): InscriptionCollection? {
            val response = tokenService.getInscriptionCollection(hash)
            if (response.isSuccess) {
                inscriptionCollectionDao.insert(response.data!!)
                return response.data!!
            } else {
                return null
            }
        }

        suspend fun simulateWeb3Tx(parseTxRequest: Web3RawTransactionRequest): MixinResponse<ParsedTx> = routeService.simulateWeb3Tx(parseTxRequest)

        suspend fun postRawTx(rawTxRequest: Web3RawTransactionRequest, assetId: String? = null, rate: BigDecimal? = null): MixinResponse<Web3RawTransaction> {
            val r = routeService.postWeb3Tx(rawTxRequest)
            if (r.isSuccess) {
                val raw = r.data!!
                val existingPendingTransaction = web3TransactionDao.getLatestTransaction(raw.hash, raw.chainId)
                val gaslessPendingTransaction = existingPendingTransaction?.takeIf { it.getSponsorFee() != null }
                web3RawTransactionDao.insertSuspend(
                    buildRawTransactionForInsert(raw, gaslessPendingTransaction, rate)
                )
                web3TransactionDao.deletePending(raw.hash, raw.chainId)
                web3TransactionDao.insert(
                    buildPendingTransactionForInsert(raw, assetId, existingPendingTransaction, gaslessPendingTransaction, rate)
                )
            }
            return r
        }

        private fun buildRawTransactionForInsert(
            raw: Web3RawTransaction,
            gaslessPendingTransaction: Web3Transaction?,
            rate: BigDecimal?,
        ): Web3RawTransaction {
            val resolvedAddress = gaslessPendingTransaction?.address ?: raw.account
            return when {
                rate != null -> raw.copy(
                    account = resolvedAddress,
                    nonce = rate.toPlainString(),
                )
                resolvedAddress != raw.account -> raw.copy(account = resolvedAddress)
                else -> raw
            }
        }

        private fun buildPendingTransactionForInsert(
            raw: Web3RawTransaction,
            assetId: String?,
            existingPendingTransaction: Web3Transaction?,
            gaslessPendingTransaction: Web3Transaction?,
            rate: BigDecimal?,
        ): Web3Transaction {
            val resolvedAddress = gaslessPendingTransaction?.address ?: raw.account
            val pendingChanges = pendingAssetChanges(raw.simulateTx?.balanceChanges)
            val senders = pendingChanges.senders
            val receivers = pendingChanges.receivers
            val approvals = mutableListOf<AssetChange>()

            raw.simulateTx?.approves?.forEach { approve ->
                approvals.add(
                    AssetChange(
                        assetId = assetId ?: "",
                        amount = approve.amount,
                        from = resolvedAddress,
                        to = approve.spender
                    )
                )
            }

            var sendAssetId: String? = null
            var receiveAssetId: String? = null

            val txType = when {
                assetId in Constants.Web3UtxoChainIds -> TransactionType.TRANSFER_OUT.value
                raw.simulateTx?.approves?.isNotEmpty() == true -> TransactionType.APPROVAL.value
                senders.isNotEmpty() && receivers.isNotEmpty() -> TransactionType.SWAP.value
                senders.isNotEmpty() -> TransactionType.TRANSFER_OUT.value
                receivers.isNotEmpty() -> TransactionType.TRANSFER_IN.value
                else -> TransactionType.UNKNOWN.value
            }

            when (txType) {
                TransactionType.SWAP.value -> {
                    sendAssetId = senders.firstOrNull()?.assetId
                    receiveAssetId = receivers.firstOrNull()?.assetId
                }
                TransactionType.TRANSFER_OUT.value -> {
                    senders.firstOrNull()?.let {
                        sendAssetId = it.assetId
                        receiveAssetId = it.assetId
                    }
                }
                TransactionType.TRANSFER_IN.value -> {
                    receiveAssetId = receivers.firstOrNull()?.assetId
                }
                else -> {
                    sendAssetId = assetId
                    receiveAssetId = assetId
                }
            }

            if (assetId in Constants.Web3UtxoChainIds) {
                sendAssetId = assetId
                receiveAssetId = assetId
            }
            if (raw.chainId in Constants.Web3UtxoChainIds) {
                Timber.e("utxo tx,hash=%s, rate=%s", raw.hash, rate ?: "null")
            }

            val shouldFallbackToGaslessPending = sendAssetId == null && receiveAssetId == null && gaslessPendingTransaction != null

            val pendingTransaction = Web3Transaction(
                transactionHash = raw.hash,
                chainId = raw.chainId,
                address = resolvedAddress,
                transactionType = if (shouldFallbackToGaslessPending) {
                    gaslessPendingTransaction.transactionType
                } else {
                    txType
                },
                status = TransactionStatus.PENDING.value,
                blockNumber = 0,
                fee = existingPendingTransaction?.fee.orEmpty(),
                senders = if (shouldFallbackToGaslessPending && gaslessPendingTransaction.senders != null) {
                    gaslessPendingTransaction.senders
                } else {
                    senders
                },
                receivers = if (shouldFallbackToGaslessPending && gaslessPendingTransaction.receivers != null) {
                    gaslessPendingTransaction.receivers
                } else {
                    receivers
                },
                approvals = if (approvals.isEmpty() && gaslessPendingTransaction?.approvals != null) {
                    gaslessPendingTransaction.approvals
                } else {
                    approvals.ifEmpty { null }
                },
                sendAssetId = sendAssetId ?: gaslessPendingTransaction?.sendAssetId,
                receiveAssetId = receiveAssetId ?: gaslessPendingTransaction?.receiveAssetId,
                transactionAt = raw.updatedAt,
                createdAt = raw.createdAt,
                updatedAt = raw.updatedAt,
                level = Constants.AssetLevel.GOOD,
            )
            return gaslessPendingTransaction?.getSponsorFee()?.let { (assetId, amount) ->
                pendingTransaction.copy(
                    sponsorFeeAssetId = assetId,
                    sponsorFeeAmount = amount,
                )
            } ?: pendingTransaction
        }


        suspend fun refreshInscription(inscriptionHash: String): String? {
            val inscriptionItem = syncInscription(inscriptionHash) ?: return null
            val inscriptionCollection = syncInscriptionCollection(inscriptionItem.collectionHash) ?: return null
            val assetId = inscriptionCollection.kernelAssetId ?: return null
            syncAsset(assetId)
            return inscriptionItem.inscriptionHash
        }

        private suspend fun syncInscriptionCollection(collectionHash: String): InscriptionCollection? {
            val inscriptionCollection = inscriptionCollectionDao.findInscriptionCollectionByHash(collectionHash)
            if (inscriptionCollection == null) {
                val collectionResponse = tokenService.getInscriptionCollection(collectionHash)
                if (collectionResponse.isSuccess) {
                    val data = collectionResponse.data ?: return null
                    inscriptionCollectionDao.insert(data)
                    return data
                } else {
                    Timber.e(collectionResponse.errorDescription)
                    return null
                }
            } else {
                return inscriptionCollection
            }
        }

        private suspend fun syncInscription(inscriptionHash: String): InscriptionItem? {
            val inscriptionItem = inscriptionDao.findInscriptionByHash(inscriptionHash)
            if (inscriptionItem == null) {
                val inscriptionResponse = tokenService.getInscriptionItem(inscriptionHash)
                if (inscriptionResponse.isSuccess) {
                    val data = inscriptionResponse.data ?: return null
                    inscriptionDao.insert(data)
                    return data
                } else {
                    Timber.e(inscriptionResponse.errorDescription)
                    return null
                }
            } else {
                return inscriptionItem
            }
        }

    fun allAddresses(): LiveData<List<AddressItem>> = addressDao.allAddresses()

    suspend fun priceHistory(
        assetId: String,
        type: String,
    ) = routeService.priceHistory(assetId, type)

    fun marketById(
        assetId: String,
    ) = marketDao.marketById(assetId)

    fun marketByCoinId(
        coinId: String,
    ) = marketDao.marketByCoinId(coinId)

    fun historyPriceById(assetId: String) = historyPriceDao.historyPriceById(assetId)

    fun getWeb3Markets(limit: Int, sort: MarketSort): PagingSource<Int, MarketItem> = marketDao.getWeb3Markets(limit, sort.value)

    fun getFavoredWeb3Markets(sort: MarketSort): PagingSource<Int, MarketItem> = marketDao.getFavoredWeb3Markets(sort.value)

    suspend fun getFavoredWeb3MarketsList(limit: Int, sort: MarketSort): List<MarketItem> = marketDao.getFavoredWeb3MarketsList(limit, sort.value)

    fun observeFavoredMarkets(): Flow<List<MarketItem>> = marketDao.observeFavoredMarkets()

    fun observeAllMarkets(): Flow<List<MarketItem>> = marketDao.observeAllMarkets()

    fun observeMarketsByCategory(category: MarketCategory): Flow<List<MarketItem>> =
        marketCategoryDao.observeMarketsByCategory(category.value)

    suspend fun markets(
        category: String? = null,
        limit: Int? = null,
        sort: String? = null,
        duration: String? = null,
    ) = routeService.markets(
        category = category,
        limit = limit,
        sort = sort,
        duration = duration,
    )

    suspend fun fetchMarkets(
        category: String,
        duration: String? = null,
        limit: Int? = null,
    ): List<MarketItem>? =
        when (val result = fetchMarketsResult(category, duration, limit)) {
            is MarketRefreshResult.Success -> result.markets
            is MarketRefreshResult.Failure -> null
        }

    internal suspend fun fetchMarketsResult(
        category: String,
        duration: String? = null,
        limit: Int? = null,
        persist: Boolean = true,
    ): MarketRefreshResult {
        var failure = MarketRefreshResult.Failure()
        val favoriteSnapshotToken =
            if (persist && category == CATEGORY_FAVORITE) {
                MarketFavoriteSyncGuard.captureSnapshotToken()
            } else {
                null
            }
        val result: MarketRefreshResult? =
            requestRouteAPI(
                invokeNetwork = {
                    markets(
                        category = category,
                        duration = duration,
                        limit = limit,
                    )
                },
                successBlock = { response ->
                    val markets = response.data.orEmpty()
                    if (persist) {
                        val now = nowInUtc()
                        if (favoriteSnapshotToken != null) {
                            val reconciled =
                                MarketFavoriteSyncGuard.reconcileSnapshot(favoriteSnapshotToken) {
                                    appDatabase.withRoomTransaction {
                                        marketDao.upsertList(markets)
                                        marketFavoredDao.replaceAll(
                                            markets.map { market ->
                                                MarketFavored(
                                                    coinId = market.coinId,
                                                    isFavored = true,
                                                    createdAt = now,
                                                )
                                            },
                                        )
                                    }
                                }
                            if (!reconciled) {
                                marketDao.upsertList(markets)
                            }
                        } else {
                            appDatabase.withRoomTransaction {
                                marketDao.upsertList(markets)
                                when (category) {
                                    CATEGORY_ALL ->
                                        marketCapRankDao.replaceAll(
                                            markets.map { market ->
                                                MarketCapRank(
                                                    coinId = market.coinId,
                                                    marketCapRank = market.marketCapRank,
                                                    updatedAt = market.updatedAt,
                                                )
                                            },
                                        )

                                    else ->
                                        MarketCategory.fromApiValue(category)?.let { marketCategory ->
                                            marketCategoryDao.replaceCategory(
                                                category = marketCategory.value,
                                                coinIds = markets.map(Market::coinId),
                                            )
                                        }
                                }
                                if (category == CATEGORY_ALL) {
                                    syncMarketCoins(markets, now)
                                }
                            }
                        }
                    }
                    MarketRefreshResult.Success(markets.map(MarketItem::fromMarket))
                },
                failureBlock = { response ->
                    failure =
                        MarketRefreshResult.Failure(
                            errorCode = response.errorCode,
                            errorDescription = response.errorDescription,
                        )
                    true
                },
                exceptionBlock = {
                    failure = MarketRefreshResult.Failure()
                    true
                },
                defaultErrorHandle = {},
                defaultExceptionHandle = {},
                requestSession = {
                    userService.fetchSessionsSuspend(listOf(Constants.RouteConfig.ROUTE_BOT_USER_ID))
                },
            )
        return result ?: failure
    }

    private suspend fun syncMarketCoins(
        markets: List<Market>,
        createdAt: String,
    ) {
        val marketCoins =
            markets.flatMap { market ->
                market.assetIds.orEmpty().map { assetId ->
                    MarketCoin(
                        coinId = market.coinId,
                        assetId = assetId,
                        createdAt = createdAt,
                    )
                }
            }
        markets
            .map(Market::coinId)
            .chunked(MARKET_COINS_DELETE_BATCH_SIZE)
            .forEach { coinIds ->
                marketCoinDao.deleteByCoinIds(coinIds)
            }
        if (marketCoins.isNotEmpty()) {
            marketCoinDao.insertIgnoreList(marketCoins)
        }
    }

    suspend fun findTokensByCoinId(coinId: String) = marketCoinDao.findTokensByCoinId(coinId)

    suspend fun findTokenIdsByCoinId(coinId: String) = marketCoinDao.findTokenIdsByCoinId(coinId)

    suspend fun findMarketItemByAssetId(assetId: String) = marketDao.findMarketItemByAssetId(assetId)

    suspend fun findMarketItemByCoinId(coinId: String) = marketDao.findMarketItemByCoinId(coinId)

    suspend fun checkMarketById(id: String, force: Boolean = false): MarketItem? {
        val marketItem = if (force) {
            null
        } else if (id.isUUID()) {
            findMarketItemByAssetId(id)
        } else {
            findMarketItemByCoinId(id)
        }
        if (marketItem != null) return marketItem
        val response = routeService.market(id)
        if (response.isSuccess && response.data != null) {
            val data = response.data ?: return null
            val local = marketDao.findMarketById(data.coinId)
            val market = if (local != null) {
                data.copy(marketCapRank = local.marketCapRank)
            } else {
                data
            }
            marketDao.insert(market)
            marketCoinDao.insertIgnoreList(market.assetIds?.map { assetId ->
                MarketCoin(
                    coinId = market.coinId,
                    assetId = assetId,
                    createdAt = nowInUtc()
                )
            } ?: emptyList())
            return MarketItem.fromMarket(market)
        } else {
            return null
        }
    }

    suspend fun updateMarketFavored(symbol: String, coinId: String, isFavored: Boolean?): Boolean {
        val now = nowInUtc()
        return if (isFavored == true) {
            requestRouteAPI(
                invokeNetwork = { routeService.unfavorite(coinId) },
                successBlock = { _ ->
                    MarketFavoriteSyncGuard.commitLocalMutation {
                        marketFavoredDao.insert(
                            MarketFavored(
                                coinId = coinId,
                                isFavored = false,
                                now
                            )
                        )
                    }
                    MarketWatchlistAppWidgetProvider.refreshBoundWidgets(MixinApplication.appContext)
                    withContext(Dispatchers.Main) {
                        toast(MixinApplication.appContext.getString(R.string.watchlist_remove_desc, symbol))
                    }
                    true
                },
                requestSession = {
                    userService.fetchSessionsSuspend(listOf(Constants.RouteConfig.ROUTE_BOT_USER_ID))
                }
            ) ?: false
        } else {
            requestRouteAPI(
                invokeNetwork = { routeService.favorite(coinId) },
                successBlock = { _ ->
                    MarketFavoriteSyncGuard.commitLocalMutation {
                        marketFavoredDao.insert(
                            MarketFavored(
                                coinId = coinId,
                                isFavored = true,
                                now
                            )
                        )
                    }
                    MarketWatchlistAppWidgetProvider.refreshBoundWidgets(MixinApplication.appContext)
                    withContext(Dispatchers.Main) {
                        toast(MixinApplication.appContext.getString(R.string.watchlist_add_desc, symbol))
                    }
                    true
                },
                requestSession = {
                    userService.fetchSessionsSuspend(listOf(Constants.RouteConfig.ROUTE_BOT_USER_ID))
                }
            ) ?: false
        }
    }

    suspend fun addFavoriteMarkets(marketIds: Set<String>): Set<String> {
        val favoriteMarketIds = marketFavoredDao.favoriteMarketIds().toSet()
        val addedMarketIds = marketIds - favoriteMarketIds
        if (addedMarketIds.isEmpty()) return emptySet()
        return requestRouteAPI(
            invokeNetwork = {
                routeService.updateMarketFavorites(addedMarketIds.toList())
            },
            successBlock = {
                val createdAt = nowInUtc()
                MarketFavoriteSyncGuard.commitLocalMutation {
                    marketFavoredDao.insertListSuspend(
                        addedMarketIds.map { coinId ->
                            MarketFavored(
                                coinId = coinId,
                                isFavored = true,
                                createdAt = createdAt,
                            )
                        },
                    )
                }
                MarketWatchlistAppWidgetProvider.refreshBoundWidgets(MixinApplication.appContext)
                addedMarketIds
            },
            failureBlock = { true },
            exceptionBlock = { true },
            defaultErrorHandle = {},
            defaultExceptionHandle = {},
            requestSession = {
                userService.fetchSessionsSuspend(listOf(Constants.RouteConfig.ROUTE_BOT_USER_ID))
            },
        ) ?: emptySet()
    }

    suspend fun addAlert(alert: AlertRequest): MixinResponse<Alert>? {
        return requestRouteAPI(
            invokeNetwork = { routeService.addAlert(alert) },
            successBlock = { response ->
                if (response.isSuccess) {
                    withContext(Dispatchers.IO) {
                        alertDao.insert(response.data!!)
                    }
                }
                response
            },
            requestSession = {
                userService.fetchSessionsSuspend(listOf(Constants.RouteConfig.ROUTE_BOT_USER_ID))
            }
        )
    }

    fun alertGroups() = alertDao.alertGroups()

    fun alertGroups(coinIds: List<String>) = alertDao.alertGroups(coinIds)

    fun alertGroup(coinId: String) = alertDao.alertGroup(coinId)

    fun alertsByCoinId(coinId:String) = alertDao.alertsByCoinId(coinId)

    fun insertAlert(alert: Alert) = alertDao.insert(alert)

    suspend fun simpleCoinItem(coinId:String) = marketDao.simpleCoinItem(coinId)

    suspend fun simpleCoinItemByAssetId(assetId:String) = marketDao.simpleCoinItemByAssetId(assetId)

    fun anyAlertByCoinId(coinId: String) = alertDao.anyAlertByCoinId(coinId)

    fun anyAlertByAssetId(coinId: String) = alertDao.anyAlertByAssetId(coinId)

    suspend fun refreshMarket(
        coinId: String, endBlock: () -> Unit, failureBlock: (suspend (MixinResponse<Market>) -> Boolean),
        exceptionBlock: (suspend (t: Throwable) -> Boolean)
    ): MixinResponse<Market>? {
        return requestRouteAPI(
            invokeNetwork = { routeService.market(coinId) },
            exceptionBlock = exceptionBlock,
            failureBlock = failureBlock,
            endBlock = endBlock,
            successBlock = { response ->
                withContext(Dispatchers.IO){
                    val market = response.data!!
                    marketDao.insert(market)
                    marketCoinDao.insertList(market.assetIds?.map { assetId ->
                        MarketCoin(
                            coinId = market.coinId,
                            assetId = assetId,
                            createdAt = nowInUtc()
                        )
                    } ?: emptyList())
                }
                response
            },
            requestSession = {
                userService.fetchSessionsSuspend(listOf(Constants.RouteConfig.ROUTE_BOT_USER_ID))
            }
        )
    }

    suspend fun updateAlert(alertId: String, request: AlertUpdateRequest): MixinResponse<Alert>? {
        return requestRouteAPI(
            invokeNetwork = { routeService.updateAlert(alertId, request) },
            successBlock = { response ->
                response
            },
            requestSession = {
                userService.fetchSessionsSuspend(listOf(Constants.RouteConfig.ROUTE_BOT_USER_ID))
            }
        )
    }

    fun deleteAlertById(alertId: String) = alertDao.deleteAlertById(alertId)

    fun getTotalAlertCount(): Int {
        return alertDao.getTotalAlertCount()
    }

    fun getAlertCountByCoinId(coinId: String): Int {
        return alertDao.getAlertCountByCoinId(coinId)
    }

    suspend fun fuzzyMarkets(
        query: String,
        cancellationSignal: CancellationSignal,
    ): List<Market> =
        DataProvider.fuzzyMarkets(query, appDatabase, cancellationSignal)

    suspend fun searchMarket(query: String) = withContext(Dispatchers.IO){
        val response = routeService.searchMarket(query)
        response.data?.let { list->
            marketDao.upsertList(list)
            val now = nowInUtc()
            val ids = list.flatMap { market ->
                market.assetIds?.map { assetId ->
                    MarketCoin(
                        coinId = market.coinId,
                        assetId = assetId,
                        createdAt = now
                    )
                } ?: emptyList()
            }
            marketCoinDao.insertIgnoreList(ids)
        }
    }

    suspend fun findChangeUsdByAssetId(assetId: String) = tokenDao.findChangeUsdByAssetId(assetId)

    fun getOrderById(orderId: String): Flow<OrderItem?> = orderDao.getOrderById(orderId)

    fun tokenExtraFlow(asseId: String) = tokensExtraDao.tokenExtraFlow(asseId)

    fun web3TokenExtraFlow(walletId: String, asseId: String) = web3TokenDao.tokenExtraFlow(walletId, asseId)

    fun web3TokensFlow(walletId: String) = web3TokenDao.web3TokensFlow(walletId)

    suspend fun findWeb3TokenItems(walletId: String): List<Web3TokenItem> = web3TokenDao.findWeb3TokenItems(walletId)

    fun assetFlow() = tokenDao.assetFlow()

    suspend fun getSwapToken(address: String) = routeService.getSwapToken(address)

    suspend fun web3Quote(
        inputMint: String,
        outputMint: String,
        amount: String,
        source: String = "web3",
    ): MixinResponse<QuoteResult> = routeService.web3Quote(inputMint, outputMint, amount, source)

    suspend fun transaction(hash: String, chainId: String) = routeService.transaction(hash,chainId)

    suspend fun refreshWeb3Transaction(address: String, hash: String, chainId: String): Web3Transaction? {
        val response = routeService.getWeb3Transaction(hash, address, chainId)
        // Keep the local record when the server has no such transaction (404) or the request fails
        val remote = response.data?.takeIf { response.isSuccess } ?: return null
        web3TransactionDao.insertSuspend(remote)
        return remote
    }

    suspend fun getPendingRawTransactions(walletId: String) = web3RawTransactionDao.getPendingRawTransactions(
        walletId)

    suspend fun getPendingTransactions(walletId: String) = web3TransactionDao.getPendingTransactions(walletId)

    suspend fun insertGaslessPendingTransaction(
        sponsorTxId: String,
        chainId: String,
        account: String,
        assetId: String,
        amount: String,
        feeAssetId: String,
        feeAmount: String,
        to: String,
        nonce: String,
        createdAt: String,
        updatedAt: String,
    ) {
        insertPendingTransaction(
            hash = sponsorTxId,
            chainId = chainId,
            account = account,
            assetId = assetId,
            amount = amount,
            fee = "",
            to = to,
            raw = buildGaslessSponsorPendingRawMarker(sponsorTxId),
            nonce = nonce,
            createdAt = createdAt,
            updatedAt = updatedAt,
            sponsorFeeAssetId = feeAssetId,
            sponsorFeeAmount = feeAmount,
        )
    }

    suspend fun insertGaslessSignedPendingTransaction(
        hash: String,
        chainId: String,
        account: String,
        assetId: String,
        amount: String,
        feeAssetId: String,
        feeAmount: String,
        to: String,
        raw: String,
        createdAt: String,
        updatedAt: String,
    ) {
        insertPendingTransaction(
            hash = hash,
            chainId = chainId,
            account = account,
            assetId = assetId,
            amount = amount,
            fee = "",
            to = to,
            raw = raw,
            nonce = "",
            createdAt = createdAt,
            updatedAt = updatedAt,
            sponsorFeeAssetId = feeAssetId,
            sponsorFeeAmount = feeAmount,
        )
    }

    private suspend fun insertPendingTransaction(
        hash: String,
        chainId: String,
        account: String,
        assetId: String,
        amount: String,
        fee: String,
        to: String,
        raw: String,
        nonce: String,
        createdAt: String,
        updatedAt: String,
        sponsorFeeAssetId: String? = null,
        sponsorFeeAmount: String? = null,
    ) {
        val normalizedAmount = amount.removePrefix("-")
        val normalizedFee = fee.toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString() ?: fee
        val normalizedSponsorFeeAmount = sponsorFeeAmount?.toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString() ?: sponsorFeeAmount
        walletDatabase.withRoomTransaction {
            web3RawTransactionDao.insertSuspend(
                Web3RawTransaction(
                    hash = hash,
                    chainId = chainId,
                    account = account,
                    nonce = nonce,
                    raw = raw,
                    state = TransactionStatus.PENDING.value,
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                ),
            )
            web3TransactionDao.deletePending(hash, chainId)
            web3TransactionDao.insert(
                Web3Transaction(
                    transactionHash = hash,
                    chainId = chainId,
                    address = account,
                    transactionType = TransactionType.TRANSFER_OUT.value,
                    status = TransactionStatus.PENDING.value,
                    blockNumber = 0,
                    fee = normalizedFee,
                    sponsorFeeAssetId = sponsorFeeAssetId,
                    sponsorFeeAmount = normalizedSponsorFeeAmount,
                    senders = listOf(
                        AssetChange(
                            assetId = assetId,
                            amount = "-$normalizedAmount",
                            from = account,
                            to = to,
                        ),
                    ),
                    receivers = listOf(
                        AssetChange(
                            assetId = assetId,
                            amount = normalizedAmount,
                            from = account,
                            to = to,
                        ),
                    ),
                    approvals = null,
                    sendAssetId = assetId,
                    receiveAssetId = assetId,
                    transactionAt = updatedAt,
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                    level = Constants.AssetLevel.GOOD,
                ),
            )
        }
    }

    suspend fun replaceGaslessPendingTransactionHash(
        walletId: String,
        sponsorTxId: String,
        broadcastTxHash: String,
        chainId: String,
        updatedAt: String,
    ) {
        walletDatabase.withRoomTransaction {
            val pendingRaw = web3RawTransactionDao.getRawTransactionByHashAndChain(walletId, sponsorTxId, chainId)
                ?: return@withRoomTransaction
            val pendingTransaction = web3TransactionDao.getLatestTransaction(sponsorTxId, chainId)

            web3RawTransactionDao.insertSuspend(
                pendingRaw.copy(
                    hash = broadcastTxHash,
                    raw = buildGaslessBroadcastPendingRawMarker(broadcastTxHash),
                    updatedAt = updatedAt,
                ),
            )
            if (pendingTransaction != null) {
                web3TransactionDao.insertIgnore(
                    pendingTransaction.copy(
                        transactionHash = broadcastTxHash,
                        transactionAt = updatedAt,
                        updatedAt = updatedAt,
                    ),
                )
            }
            web3RawTransactionDao.deleteByHashAndChain(sponsorTxId, chainId)
            web3TransactionDao.deletePending(sponsorTxId, chainId)
        }
    }

    suspend fun updateGaslessPendingTransactionStatus(
        walletId: String,
        hash: String,
        chainId: String,
        status: String,
        updatedAt: String,
    ) {
        walletDatabase.withRoomTransaction {
            val pendingRaw = web3RawTransactionDao.getRawTransactionByHashAndChain(walletId, hash, chainId)
                ?: return@withRoomTransaction
            web3RawTransactionDao.insertSuspend(
                pendingRaw.copy(
                    state = status,
                    updatedAt = updatedAt,
                ),
            )
            web3TransactionDao.updateTransaction(hash, status, chainId, pendingRaw.account)
        }
    }

    suspend fun insertRawTransactionAndUpdateTransactionStatus(
        raw: Web3RawTransaction,
        hash: String,
        status: String,
        chainId: String,
        utxoRawTransactionHexToDeleteOutputs: String?,
    ) {
        walletDatabase.withRoomTransaction {
            web3RawTransactionDao.insertSuspend(raw)
            web3TransactionDao.updateTransaction(hash, status, chainId, raw.account)
            if (chainId !in Constants.Web3UtxoChainIds || utxoRawTransactionHexToDeleteOutputs.isNullOrBlank()) return@withRoomTransaction
            val cleanedHex: String = utxoRawTransactionHexToDeleteOutputs.removePrefix("0x").trim()
            if (cleanedHex.isBlank()) return@withRoomTransaction
            val tx: Transaction = runCatching {
                Transaction.read(ByteBuffer.wrap(cleanedHex.hexStringToByteArray()))
            }.getOrNull() ?: return@withRoomTransaction
            val txHash: String = tx.txId.toString()
            walletOutputDao.deleteByTransactionHash(txHash, chainId)

            val pendingOutpoints: Set<String> = web3RawTransactionDao.getPendingRawTransactionsByAccount(raw.account, chainId)
                .asSequence()
                .mapNotNull { pendingRaw: Web3RawTransaction ->
                    val pendingHex: String = pendingRaw.raw.removePrefix("0x").trim()
                    if (pendingHex.isBlank()) return@mapNotNull null
                    runCatching {
                        Transaction.read(ByteBuffer.wrap(pendingHex.hexStringToByteArray()))
                    }.getOrNull()
                }
                .flatMap { pendingTx: Transaction ->
                    pendingTx.inputs.asSequence().map { input -> "${input.outpoint.hash()}:${input.outpoint.index}" }
                }
                .toSet()

            for (input in tx.inputs) {
                val prevHash: String = input.outpoint.hash().toString()
                val prevIndex: Long = input.outpoint.index
                val outpointKey = "${input.outpoint.hash()}:${input.outpoint.index}"
                if (pendingOutpoints.contains(outpointKey)) {
                    continue
                }
                val localOutput: WalletOutput? = walletOutputDao.outputByOutpoint(prevHash, prevIndex, chainId)
                if (localOutput != null) {
                    walletOutputDao.deleteSignedByOutpoint(prevHash, prevIndex, localOutput.address, chainId)
                }
            }
        }
    }

    fun getPendingTransactionCount(walletId: String): LiveData<Int> = web3TransactionDao.getPendingTransactionCount(walletId)

    fun getPendingRawTransactionCount(walletId: String): LiveData<Int> = web3RawTransactionDao.getPendingRawTransactionCount(walletId)

    suspend fun rampWebUrl(request: RampWebUrlRequest): MixinResponse<RampWebUrlResponse> = routeService.rampWebUrl(request)

    suspend fun getAddressByChainId(chainId: String) = addressDao.getAddressByChainId(chainId)

    suspend fun findTopUsdBalanceAsset(excludeId: String) =
        tokenDao.findTopUsdBalanceAsset(Constants.usdIds, excludeId)

    suspend fun findTopWeb3UsdBalanceAsset(excludeId: String) =
        web3TokenDao.findTopUsdBalanceAsset(Constants.usdIds, excludeId)

    suspend fun getChainItemByWalletId(walletId: String) = web3AddressDao.getChainItemByWalletId(walletId)

    suspend fun matchAddress(destination: String, chainId: String): Address? = addressDao.matchAddress(destination, chainId)
    suspend fun fetchTokenSuspend(id: List<String>): MixinResponse<List<Token>> = tokenService.fetchTokenSuspend(id)

    suspend fun getChainById(id: String): MixinResponse<Chain> = tokenService.getChainById(id)
}
