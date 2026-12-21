package one.mixin.android.repository

import android.content.Context
import androidx.lifecycle.liveData
import androidx.lifecycle.switchMap
import androidx.paging.PagingSource
import androidx.room3.RoomRawQuery
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import one.mixin.android.Constants
import one.mixin.android.MixinApplication
import one.mixin.android.api.request.AddressSearchRequest
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.request.web3.EstimateFeeRequest
import one.mixin.android.api.request.web3.GaslessFeeRequest
import one.mixin.android.api.request.web3.GaslessTxRequest
import one.mixin.android.api.request.web3.SubmitGaslessTxRequest
import one.mixin.android.api.request.web3.WalletRequest
import one.mixin.android.api.response.perps.PerpsMarket
import one.mixin.android.api.response.perps.withDefaults
import one.mixin.android.api.response.web3.GaslessSponsorTransactionResponse
import one.mixin.android.api.response.web3.SubmitGaslessTxResponse
import one.mixin.android.api.service.RouteService
import one.mixin.android.crypto.CryptoWalletHelper
import one.mixin.android.crypto.UtxoKeyGenerator
import one.mixin.android.db.property.Web3PropertyHelper
import one.mixin.android.db.OrderDao
import one.mixin.android.db.WalletDatabase
import one.mixin.android.db.perps.PerpsMarketDao
import one.mixin.android.db.web3.Web3AddressDao
import one.mixin.android.db.web3.Web3ChainDao
import one.mixin.android.db.web3.Web3TokenDao
import one.mixin.android.db.web3.Web3TokensExtraDao
import one.mixin.android.db.web3.Web3TransactionDao
import one.mixin.android.db.web3.Web3WalletDao
import one.mixin.android.db.web3.WalletOutputDao
import one.mixin.android.api.response.web3.WalletOutput
import one.mixin.android.db.web3.updateWithLocalKeyInfo
import one.mixin.android.db.web3.vo.Web3Address
import one.mixin.android.db.web3.vo.Web3Chain
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.db.web3.vo.Web3TokensExtra
import one.mixin.android.db.web3.vo.Web3TransactionItem
import one.mixin.android.db.web3.vo.Web3Wallet
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.isWatch
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.hexStringToByteArray
import one.mixin.android.extension.nowInUtc
import one.mixin.android.extension.putBoolean
import one.mixin.android.tip.wc.SigningWalletPrecheck
import one.mixin.android.tip.wc.WalletConnect
import one.mixin.android.tip.wc.internal.evmChainList
import one.mixin.android.tip.wc.internal.getChainByChainId
import one.mixin.android.tip.wc.internal.toWalletConnectAddresses
import one.mixin.android.ui.wallet.Web3FilterParams
import one.mixin.android.ui.wallet.fiatmoney.requestRouteAPI
import one.mixin.android.vo.Address as WalletAddress
import one.mixin.android.vo.WalletCategory
import one.mixin.android.vo.route.Order
import one.mixin.android.vo.safe.toWeb3TokenItem
import one.mixin.android.web3.js.Web3Signer
import org.bitcoinj.base.Address
import timber.log.Timber
import org.bitcoinj.core.Transaction
import org.bitcoinj.script.Script
import org.bitcoinj.script.ScriptBuilder
import org.bitcoinj.params.MainNetParams
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.util.UUID
import javax.inject.Inject

class Web3Repository
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    val routeService: RouteService,
    val web3TokenDao: Web3TokenDao,
    val web3TransactionDao: Web3TransactionDao,
    val web3TokensExtraDao: Web3TokensExtraDao,
    val web3AddressDao: Web3AddressDao,
    val web3WalletDao: Web3WalletDao,
    val tokenRepository: TokenRepository,
    val userRepository: UserRepository,
    val web3ChainDao: Web3ChainDao,
    val orderDao: OrderDao,
    val perpsMarketDao: PerpsMarketDao,
    val walletOutputDao: WalletOutputDao,
    private val walletDatabase: WalletDatabase,
) {
    suspend fun estimateFee(request: EstimateFeeRequest) = routeService.estimateFee(request)

    suspend fun gaslessFee(request: GaslessFeeRequest) = routeService.gaslessFee(request)

    suspend fun gaslessTx(request: GaslessTxRequest) = routeService.gaslessTx(request)

    suspend fun submitGaslessTx(request: SubmitGaslessTxRequest): MixinResponse<SubmitGaslessTxResponse> =
        routeService.submitGaslessTx(request)

    suspend fun gaslessTransaction(id: String): MixinResponse<GaslessSponsorTransactionResponse> =
        routeService.gaslessTransaction(id)

    suspend fun getPerpsMarket(marketId: String): PerpsMarket? {
        val response = routeService.getPerpsMarket(marketId)
        return response.data?.withDefaults()?.also { market ->
            perpsMarketDao.upsertSuspend(market)
        }
    }

    suspend fun refreshUtxoTokenAmount(walletId: String, address: String, assetId: String) {
        if (walletId.isBlank() || address.isBlank() || assetId !in Constants.Web3UtxoChainIds) return
        val wallet = web3WalletDao.getWalletById(walletId) ?:return
        if (wallet.isWatch()) return
        val totalAmount: BigDecimal = walletOutputDao.sumPendingAndUnspentAmount(address, assetId)
        val amount: String = totalAmount.stripTrailingZeros().toPlainString()
        web3TokenDao.updateTokenAmount(walletId, assetId, amount)
    }

    suspend fun refreshBitcoinTokenAmount(walletId: String, address: String) {
        refreshUtxoTokenAmount(walletId, address, Constants.ChainId.BITCOIN_CHAIN_ID)
    }

    suspend fun insertUtxoChangeOutputs(fromAddress: String, signedHex: String, assetId: String): Int {
        if (assetId !in Constants.Web3UtxoChainIds) return 0
        val cleanedHex: String = signedHex.removePrefix("0x").trim()
        if (fromAddress.isBlank() || cleanedHex.isBlank()) return 0
        val tx: Transaction = runCatching {
            Transaction.read(ByteBuffer.wrap(cleanedHex.hexStringToByteArray()))
        }.getOrNull() ?: return 0
        val txHash: String = tx.txId.toString()
        val inputAddresses: Set<String> = tx.inputs.mapNotNull { input ->
            val outPoint = input.outpoint ?: return@mapNotNull null
            val previousHash: String = outPoint.hash().toString()
            val outputIndex: Long = outPoint.index()
            walletOutputDao.outputByOutpoint(previousHash, outputIndex, assetId)?.address
        }.toSet()
        if (inputAddresses.isEmpty()) return 0
        val inputScriptBytesByAddress: Map<String, ByteArray> = inputAddresses.mapNotNull { address ->
            val parsedAddress: Address = runCatching { parseUtxoAddress(assetId, address) }.getOrNull() ?: return@mapNotNull null
            val script: Script = runCatching { ScriptBuilder.createOutputScript(parsedAddress) }.getOrNull() ?: return@mapNotNull null
            address to script.program()
        }.toMap()
        if (inputScriptBytesByAddress.isEmpty()) return 0
        val now: String = nowInUtc()
        val changeOutputs: List<WalletOutput> = tx.outputs.mapIndexedNotNull { index, output ->
            val matchedAddress: String = inputScriptBytesByAddress.entries.firstOrNull { (_, scriptBytes) ->
                output.scriptBytes.contentEquals(scriptBytes)
            }?.key ?: return@mapIndexedNotNull null
            val amount: String = output.value.toPlainString()
            val outputId: String = UUID.nameUUIDFromBytes("$txHash:$index".toByteArray()).toString()
            WalletOutput(
                outputId = outputId,
                assetId = assetId,
                transactionHash = txHash,
                outputIndex = index.toLong(),
                amount = amount,
                address = matchedAddress,
                pubkeyHex = "",
                pubkeyType = "",
                status = "pending",
                createdAt = now,
                updatedAt = now,
            )
        }
        if (changeOutputs.isEmpty()) return 0
        walletOutputDao.insertListSuspend(changeOutputs)
        return changeOutputs.size
    }

    suspend fun insertBitcoinChangeOutputs(fromAddress: String, signedHex: String): Int {
        return insertUtxoChangeOutputs(fromAddress, signedHex, Constants.ChainId.BITCOIN_CHAIN_ID)
    }

    private fun parseUtxoAddress(assetId: String, address: String): Address =
        UtxoKeyGenerator.parseAddress(address, assetId)

    suspend fun deleteUtxoUnspentChangeOutputs(fromAddress: String, rawTransactionHex: String, assetId: String): Int {
        if (assetId !in Constants.Web3UtxoChainIds) return 0
        val cleanedHex: String = rawTransactionHex.removePrefix("0x").trim()
        if (fromAddress.isBlank() || cleanedHex.isBlank()) return 0
        val tx: Transaction = runCatching {
            Transaction.read(ByteBuffer.wrap(cleanedHex.hexStringToByteArray()))
        }.getOrNull() ?: return 0
        val txHash: String = tx.txId.toString()
        val deletedOutputsCount: Int = walletOutputDao.deleteByTransactionHash(txHash, assetId)
        return deletedOutputsCount
    }

    suspend fun hasUtxoSignedOutputsByTransactionHash(transactionHash: String, assetId: String): Boolean {
        if (assetId !in Constants.Web3UtxoChainIds) return false
        val signedCount: Int = walletOutputDao.countSignedByTransactionHash(transactionHash, assetId)
        return signedCount > 0
    }

    suspend fun web3TokenItemByAddress(address: String) = web3TokenDao.web3TokenItemByAddress(address)

    fun web3TokenItemById(walletId: String, assetId: String) = web3TokenDao.web3TokenItemById(walletId, assetId)

    suspend fun findTokenLevel(walletId: String, assetId: String) = web3TokenDao.findTokenLevel(walletId, assetId)

    fun observeWeb3TokenItemById(walletId: String, assetId: String) = web3TokenDao.observeWeb3TokenItemById(walletId, assetId)
    
    fun web3TokensExcludeHidden(walletId: String) = web3TokenDao.web3TokenItemsExcludeHidden(walletId)

    fun walletHomeWeb3TokenPreview(
        walletId: String,
        limit: Int,
    ) = web3TokenDao.walletHomeWeb3TokenPreview(walletId, limit)

    fun walletHomeWeb3TokenSummary(walletId: String) = web3TokenDao.walletHomeWeb3TokenSummary(walletId)

    fun topWeb3TokenItems(walletId: String) = web3TokenDao.topWeb3TokenItems(walletId)

    fun web3TokensExcludeHiddenRaw(walletId: String, defaultIconUrl: String = Constants.DEFAULT_ICON_URL) = web3TokenDao.web3TokenItemsExcludeHiddenRaw(
        RoomRawQuery(
            """SELECT t.*, c.icon_url as chain_icon_url, c.name as chain_name, c.symbol as chain_symbol, te.hidden FROM tokens t
        LEFT JOIN chains c ON c.chain_id = t.chain_id 
        LEFT JOIN tokens_extra te ON te.wallet_id = t.wallet_id AND te.asset_id = t.asset_id
        WHERE t.wallet_id = :walletId AND (te.hidden != 1 OR te.hidden IS NULL) 
        ORDER BY (CASE WHEN t.icon_url = :defaultIconUrl THEN 1 ELSE 0 END) ASC, t.amount * t.price_usd DESC, cast(t.amount AS REAL) DESC, cast(t.price_usd AS REAL) DESC, t.name ASC, c.name ASC, t.rowid ASC
        """, onBindStatement = {
                it.bindText(1, walletId)
                it.bindText(2, defaultIconUrl)
            })
    )

    fun hiddenAssetItems(walletId: String) = web3TokenDao.hiddenAssetItems(walletId)
    
    suspend fun updateTokenHidden(tokenId: String, walletId: String, hidden: Boolean) {
        val tokensExtra = web3TokensExtraDao.findByAssetId(tokenId,  walletId)
        if (tokensExtra != null) {
            web3TokensExtraDao.updateHidden(tokenId, walletId, hidden)
        } else {
            web3TokensExtraDao.insertSuspend(Web3TokensExtra(walletId, tokenId, hidden))
        }
    }

    fun web3Transactions(walletId: String, assetId: String, fallbackLevel: Int = Constants.AssetLevel.UNKNOWN) =
        web3TransactionDao.web3Transactions(walletId, assetId, fallbackLevel).switchMap { list ->
            liveData {
                val assetIds = list.flatMap { it.senders.map { it.assetId } + it.receivers.map { it.assetId } + (it.approvals?.map { it.assetId } ?: emptyList()) }.distinct()
                val tokens = web3TokenDao.findWeb3TokenItemsByIds(walletId, assetIds).associateBy { it.assetId }
                val result = list.map { transaction ->
                    transaction.copy(
                        senders = transaction.senders.map {
                            it.copy(symbol = tokens[it.assetId]?.symbol)
                        },
                        receivers = transaction.receivers.map {
                            it.copy(symbol = tokens[it.assetId]?.symbol)
                        },
                        approvals = transaction.approvals?.map {
                            it.copy(symbol = tokens[it.assetId]?.symbol)
                        }
                    )
                }
                emit(result)
            }
        }

    fun recentWeb3Transactions(walletId: String) =
        web3TransactionDao.recentWeb3Transactions(walletId).switchMap { list ->
            liveData {
                val assetIds = list.flatMap { transaction ->
                    transaction.senders.map { it.assetId } +
                        transaction.receivers.map { it.assetId } +
                        (transaction.approvals?.map { it.assetId } ?: emptyList())
                }.distinct()
                val tokens = web3TokenDao.findWeb3TokenItemsByIds(walletId, assetIds).associateBy { it.assetId }
                val result = list.map { transaction ->
                    transaction.copy(
                        senders = transaction.senders.map {
                            it.copy(symbol = tokens[it.assetId]?.symbol)
                        },
                        receivers = transaction.receivers.map {
                            it.copy(symbol = tokens[it.assetId]?.symbol)
                        },
                        approvals = transaction.approvals?.map {
                            it.copy(symbol = tokens[it.assetId]?.symbol)
                        }
                    )
                }
                emit(result)
            }
        }

    fun web3TransactionPagingSource(filterParams: Web3FilterParams): PagingSource<Int, Web3TransactionItem> {
        return web3TransactionDao.allTransactions(filterParams.buildQuery())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun recentAddressTransactions(address: WalletAddress, walletId: String): Flow<List<Web3TransactionItem>> =
        walletDatabase.invalidationTracker.createFlow(
            "transactions", "tokens", "chains", "addresses",
        ).mapLatest {
            web3TransactionDao.transactionItems(Web3FilterParams(walletId = walletId, address = address).buildQuery(limit = 11))
                .map { mapWeb3Transaction(it, walletId) }
        }.flowOn(Dispatchers.IO)

    suspend fun getPendingTransactionItems(walletId: String): List<Web3TransactionItem> =
        web3TransactionDao.getPendingTransactionItems(walletId).map { mapWeb3Transaction(it, walletId) }

    suspend fun mapWeb3Transaction(transaction: Web3TransactionItem, walletId: String): Web3TransactionItem = withContext(Dispatchers.IO) {
        val assetIds = transaction.senders.map { it.assetId } + transaction.receivers.map { it.assetId } + (transaction.approvals?.map { it.assetId } ?: emptyList()) + transaction.sponsorFeeAssetId.orEmpty()
        val tokens = web3TokenDao.findWeb3TokenItemsByIdsSync(walletId, assetIds.filter(String::isNotBlank).distinct()).associateBy { it.assetId }
        transaction.copy(
            senders = transaction.senders.map {
                it.copy(symbol = tokens[it.assetId]?.symbol)
            },
            receivers = transaction.receivers.map {
                it.copy(symbol = tokens[it.assetId]?.symbol)
            },
            approvals = transaction.approvals?.map {
                it.copy(symbol = tokens[it.assetId]?.symbol)
            },
            sponsorFeeAssetSymbol = tokens[transaction.sponsorFeeAssetId]?.symbol ?: transaction.sponsorFeeAssetSymbol,
        )
    }

    fun observeOutputsByAddress(address: String, assetId: String): Flow<List<WalletOutput>> {
        return walletOutputDao.observeOutputsByAddress(address, assetId)
    }

    suspend fun deleteOutputsByAddress(address: String, assetId: String): Unit {
        walletOutputDao.deleteByAddress(address, assetId)
    }

    suspend fun getClassicWalletId(): String? = web3WalletDao.getClassicWalletId()
    suspend fun hasClassicWallet() = web3WalletDao.anyClassicWallet() != null

    suspend fun searchAssetsByAddresses(addresses: List<String>) = routeService.searchAssetsByAddresses(
        AddressSearchRequest(addresses)
    )

    suspend fun createWallet(request: WalletRequest) = routeService.createWallet(request)

    suspend fun updateWallet(walletId: String, request: WalletRequest) = routeService.updateWallet(walletId, request)

    suspend fun syncWalletsFromRoute(): List<Web3Wallet>? {
        return requestRouteAPI(
            invokeNetwork = { routeService.getWallets() },
            successBlock = { response ->
                val wallets = response.data ?: emptyList()
                if (wallets.isEmpty()) {
                    return@requestRouteAPI wallets
                }
                web3WalletDao.insertListSuspend(wallets)
                wallets.forEach { wallet ->
                    val embeddedAddresses = wallet.addresses
                    if (embeddedAddresses.isNullOrEmpty()) {
                        syncWalletAddressesFromRoute(wallet.id)
                    } else {
                        web3AddressDao.insertListSuspend(embeddedAddresses)
                        context.defaultSharedPreferences.putBoolean(Constants.Account.PREF_WEB3_ADDRESSES_SYNCED, true)
                    }
                }
                wallets
            },
            failureBlock = { response ->
                Timber.e("Failed to sync wallets from route ${response.errorCode} - ${response.errorDescription}")
                false
            },
            requestSession = { ids ->
                userRepository.fetchSessionsSuspend(ids)
            },
            defaultErrorHandle = {},
        )
    }

    private suspend fun syncWalletAddressesFromRoute(walletId: String) {
        requestRouteAPI(
            invokeNetwork = { routeService.getWalletAddresses(walletId) },
            successBlock = { response ->
                val addresses = response.data ?: emptyList()
                if (addresses.isNotEmpty()) {
                    web3AddressDao.insertListSuspend(addresses)
                    context.defaultSharedPreferences.putBoolean(Constants.Account.PREF_WEB3_ADDRESSES_SYNCED, true)
                }
            },
            failureBlock = { response ->
                Timber.e("Failed to sync wallet addresses from route ${response.errorCode} - ${response.errorDescription}")
                false
            },
            requestSession = { ids ->
                userRepository.fetchSessionsSuspend(ids)
            },
            defaultErrorHandle = {},
        )
    }

    suspend fun insertWallet(wallet: Web3Wallet) = web3WalletDao.insertSuspend(wallet)

    suspend fun updateWalletName(walletId: String, newName: String) = web3WalletDao.updateWalletName(walletId, newName)

    suspend fun insertAddress(address: Web3Address) = web3AddressDao.insertSuspend(address)

    suspend fun insertAddressList(addresses: List<Web3Address>) = web3AddressDao.insertListSuspend(addresses)

    suspend fun fetchSessionsSuspend(userIds: List<String>) = userRepository.fetchSessionsSuspend(userIds)

    suspend fun destroyWallet(walletId: String) = routeService.destroyWallet(walletId)

    suspend fun deleteWallet(walletId: String) = web3WalletDao.deleteWallet(walletId)

    suspend fun deleteOrders(walletId: String) = orderDao.deleteOrders(walletId)

    suspend fun deleteAddressesByWalletId(walletId: String) {
        web3AddressDao.getAddressesByWalletId(walletId).forEach { address ->
            Web3PropertyHelper.deleteKeyValue(address.destination)
        }
        web3AddressDao.deleteByWalletId(walletId)
    }

    suspend fun deleteAssetsByWalletId(walletId: String) = web3TokenDao.deleteByWalletId(walletId)

    suspend fun deleteHiddenTokens(walletId: String) = web3TokensExtraDao.deleteHiddenTokens(walletId)

    suspend fun deleteTransactionsByWalletId(walletId: String) = web3TransactionDao.deleteByWalletId(walletId)

    suspend fun getAddressesByChainId(walletId: String, chainId: String): Web3Address? {
        val address = web3AddressDao.getAddressesByChainId(walletId, chainId)
        if (address != null) return address
        // EVM chains share the same derived address; fall back to Ethereum entry for non-Ethereum EVM chains
        if (chainId != Constants.ChainId.ETHEREUM_CHAIN_ID && chainId in Constants.Web3EvmChainIds) {
            return web3AddressDao.getAddressesByChainId(walletId, Constants.ChainId.ETHEREUM_CHAIN_ID)
        }
        return null
    }

    suspend fun getAddresses(walletId: String) = web3AddressDao.getAddressesByWalletId(walletId)

    suspend fun walletIdsForDappAccount(account: String): Set<String> {
        val chain = getChainByChainId(account.substringBeforeLast(':', "")) ?: return emptySet()
        val address = account.substringAfterLast(':', "").takeIf { it.isNotBlank() } ?: return emptySet()
        val evm = chain in evmChainList
        val chainIds = if (evm) Constants.Web3EvmChainIds else listOf(chain.assetId)
        return web3AddressDao.walletIdsForDappAccount(address, chainIds, evm).toSet()
    }

    suspend fun getOrSyncAddresses(walletId: String): List<Web3Address> {
        val addresses = getAddresses(walletId)
        if (addresses.isNotEmpty()) return addresses
        syncWalletAddressesFromRoute(walletId)
        return getAddresses(walletId)
    }

    suspend fun getAddressesGroupedByDestination(walletId: String) = web3AddressDao.getAddressesGroupedByDestination(walletId)

    suspend fun findWalletById(walletId: String) =
        web3WalletDao.getWalletById(walletId)?.updateWithLocalKeyInfo(context)

    suspend fun selectDappWallet(walletId: String): SigningWalletPrecheck = withContext(Dispatchers.IO) {
        val wallet = findWalletById(walletId)
        val addresses = if (wallet == null) emptyList() else getAddresses(walletId)
        val precheck = WalletConnect.evaluateSigningWallet(wallet, addresses.toWalletConnectAddresses())
        if (wallet != null && precheck is SigningWalletPrecheck.Eligible) {
            Web3Signer.selectDappWallet(wallet, addresses, context.defaultSharedPreferences)
        }
        precheck
    }

    suspend fun getSafeWalletsByChainId(chainId: String) =
        web3WalletDao.getSafeWalletsByChainId(chainId).updateWithLocalKeyInfo(context)
    suspend fun getWalletsExcluding(excludeWalletId: String, chainId: String, query: String): List<WalletItem> {
        // EVM chains share the same derived address stored under ETHEREUM_CHAIN_ID
        val effectiveChainId = if (chainId != Constants.ChainId.ETHEREUM_CHAIN_ID && chainId in Constants.Web3EvmChainIds) {
            Constants.ChainId.ETHEREUM_CHAIN_ID
        } else {
            chainId
        }
        val wallets = if (effectiveChainId.isBlank()) {
            web3WalletDao.getWalletsExcludingByNameAllChains(excludeWalletId, query)
        } else {
            web3WalletDao.getWalletsExcludingByName(excludeWalletId, effectiveChainId, query)
        }
        return wallets.updateWithLocalKeyInfo(context)
    }

    suspend fun getAllWallets() = web3WalletDao.getAllWallets().map { it.updateWithLocalKeyInfo(context) }

    suspend fun getAllNoKeyWallets() = web3WalletDao.getAllWallets().map { it.updateWithLocalKeyInfo(context) }.filter {
        !it.hasLocalPrivateKey && (it.category == WalletCategory.IMPORTED_PRIVATE_KEY.value || it.category == WalletCategory.IMPORTED_MNEMONIC.value)
    }

    suspend fun anyAddressExists(destinations: List<String>) = web3AddressDao.anyAddressExists(destinations)

    suspend fun allWeb3Tokens(walletIds: List<String>) = web3TokenDao.allWeb3Tokens(walletIds)

    suspend fun findUnifiedAssetItem(walletId: String) = web3TokenDao.findUnifiedAssetItem(walletId)
    suspend fun isAddressMatch(walletId: String, address: String): Boolean {
        return web3AddressDao.isAddressMatch(walletId, address)
    }

    suspend fun getAllWalletNames(categories :List<String>) = web3WalletDao.getAllWalletNames(categories)

    suspend fun getClassicWalletMaxIndex(): Int {
        return try {
            val classicWallets = web3WalletDao.getAllClassicWallets()

            if (classicWallets.isEmpty()) {
                return 0
            }

            var maxIndex = 0
            for (wallet in classicWallets) {
                val addresses = web3AddressDao.getAddressesByWalletId(wallet.id)
                for (address in addresses) {
                    address.path?.let { path ->
                        val index = CryptoWalletHelper.extractIndexFromPath(path)
                        if (index != null && index > maxIndex) {
                            maxIndex = index
                        }
                    }
                }
            }
            maxIndex
        } catch (e: Exception) {
            Timber.e(e, "Failed to get classic wallet max index")
            0
        }
    }

    suspend fun getWalletByDestination(destination: String) = web3AddressDao.getWalletByDestination(destination)?.updateWithLocalKeyInfo(MixinApplication.appContext)

    suspend fun getWalletByAddress(destination: String, chainId: String) = web3AddressDao.getWalletByAddress(destination, chainId)?.updateWithLocalKeyInfo(MixinApplication.appContext)

    // Only deposit display
    suspend fun getTokenByWalletAndAssetId(walletId: String, assetId: String): Web3TokenItem? {
        val localToken = web3TokenDao.web3TokenItemById(walletId, assetId)
        if (localToken != null) {
            return localToken
        }

        return try {
            val token = tokenRepository.findOrSyncAsset(assetId)
            token?.toWeb3TokenItem(walletId)
        } catch (e: Exception) {
            Timber.e(e)
            null
        }
    }

    suspend fun findChainById(chainId: String): Web3Chain? {
        return web3ChainDao.findChainById(chainId)
    }

    // Orders
    suspend fun inserOrders(orders: List<Order>) {
        if (orders.isEmpty()) return
        orderDao.insertListSuspend(orders)
    }

    suspend fun getPendingOrdersByWallet(walletId: String): List<Order> {
        return orderDao.getPendingOrdersByWallet(walletId)
    }

    suspend fun outputsByAddress(address: String, assetId: String): List<WalletOutput> = walletOutputDao.outputsByAddress(address, assetId)

    suspend fun outputsByAddressForSigning(address: String, assetId: String): List<WalletOutput> =
        walletOutputDao.outputsByAddressForSigning(address, assetId)

}
