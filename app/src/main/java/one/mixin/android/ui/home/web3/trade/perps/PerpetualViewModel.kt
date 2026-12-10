package one.mixin.android.ui.home.web3.trade.perps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.Constants
import one.mixin.android.RxBus
import one.mixin.android.event.PerpsTradeCompletedEvent
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.api.DataErrorException
import one.mixin.android.api.MixinResponseException
import one.mixin.android.api.request.perps.CloseOrderRequest
import one.mixin.android.api.request.perps.IncreaseOrderRequest
import one.mixin.android.api.request.perps.OpenOrderRequest
import one.mixin.android.api.request.perps.OpenOrderResponse
import one.mixin.android.api.request.perps.PositionTpSlRequest
import one.mixin.android.api.response.perps.CandleView
import one.mixin.android.api.response.perps.PerpsMarket
import one.mixin.android.api.response.perps.PerpsOrder
import one.mixin.android.api.response.perps.PerpsOrderItem
import one.mixin.android.api.response.perps.PerpsPosition
import one.mixin.android.api.response.perps.PerpsPositionItem
import one.mixin.android.api.response.perps.toPosition
import one.mixin.android.api.service.RouteService
import one.mixin.android.db.PerpsDatabase
import one.mixin.android.db.TokenDao
import one.mixin.android.db.perps.PerpsOrderDao
import one.mixin.android.db.perps.PerpsPositionDao
import one.mixin.android.db.withRoomTransaction
import one.mixin.android.extension.PerpsOpenPositionAction
import one.mixin.android.job.MixinJobManager
import one.mixin.android.job.RefreshPerpsPositionsJob
import one.mixin.android.job.RefreshTokensJob
import one.mixin.android.repository.PerpsMarketRepository
import one.mixin.android.repository.TokenRepository
import one.mixin.android.session.Session
import one.mixin.android.util.ErrorHandler
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.getMixinErrorStringByCode
import one.mixin.android.vo.market.MarketCategory
import one.mixin.android.vo.safe.TokenItem
import retrofit2.HttpException
import timber.log.Timber
import java.math.BigDecimal
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@HiltViewModel
class PerpetualViewModel @Inject constructor(
    private val routeService: RouteService,
    private val tokenDao: TokenDao,
    private val tokenRepository: TokenRepository,
    private val perpsDatabase: PerpsDatabase,
    private val perpsPositionDao: PerpsPositionDao,
    private val perpsOrderDao: PerpsOrderDao,
    private val perpsMarketRepository: PerpsMarketRepository,
    private val jobManager: MixinJobManager
) : ViewModel() {
    private companion object {
        // shortcut: retry IDs survive screens but not process death; persist them when restart recovery is required.
        val pendingOpenOrderIds = ConcurrentHashMap<OpenOrderRequest, String>()
    }

    private val _favoriteMarketIds = MutableStateFlow<List<String>>(emptyList())
    val favoriteMarketIds: StateFlow<List<String>> = _favoriteMarketIds.asStateFlow()

    private val candleCache = ConcurrentHashMap<Pair<String, String>, List<CandleView>>()
    private val candlePrefetchJobs = ConcurrentHashMap<Pair<String, String>, Job>()

    init {
        viewModelScope.launch {
            perpsMarketRepository.observeFavoriteMarketIds().collect { marketIds ->
                _favoriteMarketIds.value = marketIds
            }
        }
    }

    data class BatchCloseResult(
        val failedPositions: List<PerpsPositionItem>,
        val errors: List<String>,
    )

    suspend fun refreshFavoriteMarkets() {
        if (perpsMarketRepository.syncFavoriteMarkets() == null) {
            Timber.e("Failed to refresh perpetual market favorites")
        }
    }

    fun updateMarketFavorite(
        marketId: String,
        isFavored: Boolean,
        onComplete: (Boolean) -> Unit = {},
    ) {
        viewModelScope.launch {
            val success =
                try {
                    perpsMarketRepository.updateFavorite(marketId, isFavored)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            onComplete(success)
        }
    }

    fun addFavoriteMarkets(
        marketIds: Set<String>,
        onComplete: (Set<String>) -> Unit = {},
    ) {
        if (marketIds.isEmpty()) {
            onComplete(emptySet())
            return
        }
        viewModelScope.launch {
            val addedIds = perpsMarketRepository.addFavoriteMarkets(marketIds)
            onComplete(addedIds)
        }
    }

    fun refreshPositions(walletId: String) {
        jobManager.addJobInBackground(RefreshPerpsPositionsJob(walletId))
    }

    suspend fun refreshPositionsForBatchClose(walletId: String): Result<List<PerpsPositionItem>> {
        return runCatching {
            val response = withContext(Dispatchers.IO) {
                routeService.getPerpsPositions(walletId = walletId)
            }
            val positions = response.data?.map { it.copy(walletId = walletId) }
            if (!response.isSuccess || positions == null) {
                error("Failed to refresh perps positions: ${response.errorDescription}")
            }

            withContext(Dispatchers.IO) {
                perpsDatabase.withRoomTransaction {
                    if (positions.isEmpty()) {
                        perpsPositionDao.deleteOpenByWallet(walletId)
                    } else {
                        perpsPositionDao.deleteOpenByWalletAndNotIn(
                            walletId,
                            positions.map { it.positionId },
                        )
                        perpsPositionDao.insertAll(positions)
                    }
                }
                perpsPositionDao.getOpenPositions(walletId).filter { it.state == PerpsPosition.STATE_OPEN }
            }
        }.onFailure { error ->
            Timber.e(error, "Failed to refresh positions before batch close")
        }
    }

    private var refreshOrdersJob: kotlinx.coroutines.Job? = null

    fun startRefreshOrders(walletId: String, intervalMs: Long = 10_000L) {
        if (refreshOrdersJob?.isActive == true) return
        refreshOrdersJob = viewModelScope.launch {
            while (isActive) {
                refreshOrders(walletId)
                delay(intervalMs)
            }
        }
    }

    fun stopRefreshOrders() {
        refreshOrdersJob?.cancel()
    }

    fun refreshOrders(walletId: String, limit: Int = 100) {
        viewModelScope.launch {
            try {
                val latestUpdatedAt = withContext(Dispatchers.IO) {
                    perpsOrderDao.getLatestUpdatedAt()
                }
                withContext(Dispatchers.IO) {
                    syncPerpsOrderPages(
                        initialOffset = latestUpdatedAt,
                        limit = limit,
                        fetch = { offset ->
                            val response = routeService.getPerpsOrders(walletId = walletId, limit = limit, offset = offset)
                            if (!response.isSuccess) throw MixinResponseException(response.errorCode, response.errorDescription)
                            response.data ?: throw DataErrorException()
                        },
                        save = { upsertSyncedOrders(it) },
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Error refreshing orders")
            }
        }
    }

    fun loadMarkets(
        onSuccess: (List<PerpsMarket>) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val cachedMarkets = withContext(Dispatchers.IO) {
                    perpsMarketRepository.getAllMarkets()
                }
                
                if (cachedMarkets.isNotEmpty()) {
                    onSuccess(cachedMarkets)
                }
                
                val syncedMarkets = perpsMarketRepository.syncAllMarkets()
                if (syncedMarkets != null) {
                    Timber.d("Perps markets loaded: ${syncedMarkets.size} markets")
                    val orderedMarkets = withContext(Dispatchers.IO) {
                        perpsMarketRepository.getAllMarkets()
                    }

                    onSuccess(orderedMarkets)
                } else {
                    val error = "Failed to load markets"
                    Timber.e(error)
                    if (cachedMarkets.isEmpty()) {
                        onError(error)
                    }
                }
            } catch (e: Exception) {
                val error = "Error loading markets: ${e.message}"
                Timber.e(e, error)
                
                val cachedMarkets = withContext(Dispatchers.IO) {
                    perpsMarketRepository.getAllMarkets()
                }
                if (cachedMarkets.isEmpty()) {
                    onError(ErrorHandler.getErrorMessage(e))
                }
            }
        }
    }

    suspend fun getMarketById(marketId: String, refresh: Boolean = false): PerpsMarket? {
        return if (refresh) perpsMarketRepository.refreshMarket(marketId) else perpsMarketRepository.getOrRefreshMarket(marketId)
    }

    fun observeMarkets(): Flow<List<PerpsMarket>> {
        return perpsMarketRepository.observeAllMarkets()
    }

    fun observeFeaturedMarkets(): Flow<List<PerpsMarket>> {
        return perpsMarketRepository.observeMarketsByCategory(MarketCategory.FEATURED)
    }

    suspend fun refreshMarkets(
        onError: ((String) -> Unit)? = null,
    ) {
        try {
            val markets = perpsMarketRepository.syncAllMarkets()
            if (markets != null) {
                Timber.d("Perps markets refreshed: ${markets.size} markets")
            } else {
                val error = "Failed to refresh markets"
                Timber.e(error)
                onError?.invoke(error)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = "Error refreshing markets: ${e.message}"
            Timber.e(e, error)
            onError?.invoke(ErrorHandler.getErrorMessage(e))
        }
    }

    suspend fun refreshFeaturedMarkets() {
        if (perpsMarketRepository.syncCategory(MarketCategory.FEATURED) == null) {
            Timber.e("Failed to refresh featured perpetual markets")
        }
    }

    fun loadMarketDetail(
        marketId: String,
        onSuccess: (PerpsMarket) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val market = perpsMarketRepository.refreshMarket(marketId)
                if (market != null) {
                    Timber.d("Market detail loaded: ${market.displaySymbol}")
                    onSuccess(market)
                } else {
                    val error = "Failed to load market detail"
                    Timber.e(error)
                    onError(error)
                }
            } catch (e: Exception) {
                val error = "Error loading market detail: ${e.message}"
                Timber.e(e, error)
                onError(ErrorHandler.getErrorMessage(e))
            }
        }
    }

    fun getCachedCandles(marketId: String, timeFrame: String): List<CandleView>? =
        candleCache[marketId to timeFrame]?.takeIf { it.firstOrNull()?.items?.isNotEmpty() == true }

    fun hasCachedCandles(marketId: String, timeFrame: String): Boolean =
        getCachedCandles(marketId, timeFrame) != null

    fun prefetchAdjacentCandles(
        marketId: String,
        timeFrames: List<String>,
        currentTimeFrame: String,
    ) {
        val currentIndex = timeFrames.indexOf(currentTimeFrame)
        if (currentIndex < 0) return
        listOfNotNull(
            timeFrames.getOrNull(currentIndex - 1),
            timeFrames.getOrNull(currentIndex + 1),
        ).forEach { target ->
            val key = marketId to target
            if (hasCachedCandles(marketId, target) || candlePrefetchJobs[key]?.isActive == true) return@forEach
            candlePrefetchJobs[key] = viewModelScope.launch {
                try {
                    val response = withContext(Dispatchers.IO) {
                        routeService.getPerpsCandles(marketId, target)
                    }
                    val data = response.data
                    if (response.isSuccess && data != null && data.items.isNotEmpty()) {
                        candleCache[key] = listOf(data)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.d(e, "Prefetch candles failed for %s %s", marketId, target)
                } finally {
                    candlePrefetchJobs.remove(key)
                }
            }
        }
    }

    fun loadCandles(
        marketId: String,
        timeFrame: String,
        onSuccess: (List<CandleView>) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val response = withContext(Dispatchers.IO) {
                    routeService.getPerpsCandles(marketId, timeFrame)
                }
                
                val data = response.data
                if (response.isSuccess && data != null) {
                    Timber.d("Candles loaded: ${data.items.size} items")
                    val list = listOf(data)
                    if (data.items.isNotEmpty()) {
                        candleCache[marketId to timeFrame] = list
                    }
                    onSuccess(list)
                } else {
                    val error = "Failed to load candles: ${response.errorDescription}"
                    Timber.e(error)
                    onError(
                        MixinApplication.appContext.getMixinErrorStringByCode(
                            response.errorCode,
                            response.errorDescription
                        )
                    )
                }
            } catch (e: Exception) {
                val error = "Error loading candles: ${e.message}"
                Timber.e(e, error)
                onError(ErrorHandler.getErrorMessage(e))
            }
        }
    }

    fun loadAcceptedAssets(
        onSuccess: (List<String>) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            try {
                val response = withContext(Dispatchers.IO) {
                    routeService.getAcceptedAssets()
                }

                val data = response.data
                if (response.isSuccess && data != null) {
                    val acceptedAssetIds = data
                        .filter { it.isNotBlank() }
                        .distinct()

                    val missingAssetIds = withContext(Dispatchers.IO) {
                        val localIds = tokenDao.findTokenItems(acceptedAssetIds).map { it.assetId }.toSet()
                        acceptedAssetIds.filter { it !in localIds }
                    }

                    missingAssetIds.forEach { assetId ->
                        jobManager.addJobInBackground(RefreshTokensJob(assetId))
                    }

                    onSuccess(acceptedAssetIds)
                } else {
                    val error = "Failed to load accepted assets: ${response.errorDescription}"
                    Timber.e(error)
                    onError(error)
                }
            } catch (e: Exception) {
                val error = "Error loading accepted assets: ${e.message}"
                Timber.e(e, error)
                onError(ErrorHandler.getErrorMessage(e))
            }
        }
    }

    internal suspend fun estimateLiquidationPrice(
        amount: String,
        marketId: String? = null,
        side: String? = null,
        leverage: Int? = null,
        positionId: String? = null,
        action: String = if (positionId == null) "open" else "increase_position",
    ): LiquidationPriceResult {
        return try {
            val response = withContext(Dispatchers.IO) {
                routeService.getPerpsLiquidationPrice(
                    marketId = marketId,
                    amount = amount,
                    side = side,
                    leverage = leverage,
                    positionId = positionId,
                    action = action,
                )
            }
            if (response.isSuccess) {
                liquidationPriceResult(
                    price = response.data?.liquidationPrice,
                    errorCode = null,
                )
            } else {
                Timber.e("Failed to estimate liquidation price: ${response.errorDescription}")
                liquidationPriceResult(
                    price = null,
                    errorCode = response.errorCode,
                    limit = parseLiquidationPriceLimit(response.error?.extra),
                    availableMargin = availableMarginFromError(response.error?.extra),
                    errorMessage = MixinApplication.appContext.getMixinErrorStringByCode(response.errorCode, response.errorDescription),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            Timber.e(e, "HTTP error estimating liquidation price")
            liquidationPriceResult(price = null, errorCode = e.code(), errorMessage = ErrorHandler.getErrorMessage(e))
        } catch (e: Exception) {
            Timber.e(e, "Error estimating liquidation price")
            LiquidationPriceResult.Failure(ErrorHandler.getErrorMessage(e))
        }
    }

    fun loadUsdTokens(onSuccess: (List<TokenItem>) -> Unit) {
        viewModelScope.launch {
            try {
                val usdTokens = withContext(Dispatchers.IO) {
                    val usdIds = Constants.usdIds
                    tokenDao.findTokenItems(usdIds)
                        .sortedByDescending { 
                            it.balance.toBigDecimalOrNull() ?: BigDecimal.ZERO
                        }
                }
                onSuccess(usdTokens)
            } catch (e: Exception) {
                Timber.e(e, "Error loading USD tokens")
                onSuccess(emptyList())
            }
        }
    }

    fun loadPerpsTokens(
        onSuccess: (List<TokenItem>) -> Unit,
        onError: (String) -> Unit = {},
    ) {
        viewModelScope.launch {
            try {
                val tokens = withContext(Dispatchers.IO) {
                    val response = routeService.getAcceptedAssets()
                    if (!response.isSuccess) throw MixinResponseException(response.errorCode, response.errorDescription)
                    val assetIds = response.data?.filter { it.isNotBlank() }?.distinct() ?: throw DataErrorException()
                    tokenRepository.checkAndSyncTokens(assetIds)
                    sortPerpsMarginTokens(tokenDao.findTokenItems(assetIds), assetIds)
                }
                onSuccess(tokens)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Error loading perps tokens")
                onError(ErrorHandler.getErrorMessage(e))
            }
        }
    }

    fun openPerpsOrder(
        assetId: String,
        marketId: String,
        side: String,
        amount: String,
        leverage: Int,
        walletId: String,
        takeProfitPrice: String? = null,
        stopLossPrice: String? = null,
        destination: String? = null,
        leaderPositionId: String? = null,
        onSuccess: (OpenOrderResponse) -> Unit,
        onError: (Int, String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val request = OpenOrderRequest(
                    assetId = assetId,
                    marketId = marketId,
                    side = side,
                    amount = amount,
                    leverage = leverage,
                    walletId = walletId,
                    takeProfitPrice = takeProfitPrice,
                    stopLossPrice = stopLossPrice,
                    destination = destination,
                    leaderPositionId = leaderPositionId,
                )
                
                onSuccess(openPerpsOrder(request))
            } catch (e: CancellationException) {
                throw e
            } catch (e: MixinResponseException) {
                onError(e.errorCode, e.errorDescription)
            } catch (e: Exception) {
                val error = "Error opening perps order: ${e.message}"
                Timber.e(e, error)
                onError(-1, ErrorHandler.getErrorMessage(e))
            }
        }
    }

    suspend fun adjustPerpsMargin(
        positionId: String,
        request: one.mixin.android.api.request.perps.AdjustMarginRequest,
    ) = withContext(Dispatchers.IO) {
        routeService.adjustPerpsMargin(positionId, request)
    }

    private var linkPreview: Deferred<Pair<PerpsMarket, PerpsLinkPreview>>? = null

    internal suspend fun prepareLinkPreview(
        market: PerpsMarket,
        action: PerpsOpenPositionAction,
        leaderPositionId: String?,
        source: String,
    ): Pair<PerpsMarket, PerpsLinkPreview> {
        val preview = linkPreview ?: viewModelScope.async {
            market to loadLinkPreview(market, action, leaderPositionId, source)
        }.also { linkPreview = it }
        return preview.await()
    }

    private suspend fun loadLinkPreview(
        market: PerpsMarket,
        action: PerpsOpenPositionAction,
        leaderPositionId: String?,
        source: String,
    ): PerpsLinkPreview {
        val context = MixinApplication.appContext
        var liquidationPrice: String? = null
        try {
            val accountId = Session.getAccountId() ?: throw DataErrorException()
            val isLong = action.isLong
            val leverage = action.leverage
            val margin = action.margin
            val position = getOpenPerpsPosition(accountId, market.marketId)
            if (!canPreviewPerpsLinkOrder(isLong, leverage, margin)) {
                return if (position != null && isLong != null) {
                    PerpsLinkPreview.ExistingPosition(position, null)
                } else {
                    PerpsLinkPreview.Input
                }
            }
            requireNotNull(isLong)
            requireNotNull(leverage)
            requireNotNull(margin)
            val amount = margin.toBigDecimal()
            if (position != null) {
                liquidationPrice = (estimateLiquidationPrice(margin, market.marketId, if (isLong) "long" else "short", leverage) as? LiquidationPriceResult.Success)?.price
                return PerpsLinkPreview.ExistingPosition(position, liquidationPrice)
            }
            val minimum = market.minAmount.toBigDecimalOrNull() ?: BigDecimal.ZERO
            val maximum = market.maxAmount.toBigDecimalOrNull() ?: BigDecimal.ZERO
            if (leverage > market.leverage) {
                return PerpsLinkPreview.Failure(context.getString(R.string.error_perps_position_size_exceeds_leverage_limit))
            }
            if (minimum > BigDecimal.ZERO && amount < minimum) {
                return PerpsLinkPreview.Failure(context.getString(R.string.perps_minimum_margin, market.minAmount, market.quoteSymbol))
            }
            if (maximum > BigDecimal.ZERO && amount > maximum) {
                return PerpsLinkPreview.Failure(context.getString(R.string.single_transaction_should_be_less_than, market.maxAmount, market.quoteSymbol))
            }
            if ((market.last.toBigDecimalOrNull() ?: BigDecimal.ZERO) <= BigDecimal.ZERO) throw DataErrorException()
            val token = loadPerpsMarginToken()
            if ((token.balance.toBigDecimalOrNull() ?: BigDecimal.ZERO) < amount) {
                return PerpsLinkPreview.InsufficientBalance(token, margin)
            }
            val side = if (isLong) "long" else "short"
            liquidationPrice = when (val result = estimateLiquidationPrice(margin, market.marketId, side, leverage)) {
                is LiquidationPriceResult.Success -> result.price
                is LiquidationPriceResult.LimitExceeded -> return PerpsLinkPreview.Failure(context.getString(R.string.error_perps_position_size_exceeds_leverage_limit))
                else -> throw DataErrorException()
            }
            getOpenPerpsPosition(accountId, market.marketId)?.let {
                return PerpsLinkPreview.ExistingPosition(it, liquidationPrice)
            }
            AnalyticsTracker.trackPerpsOpenStart(
                direction = if (isLong) AnalyticsTracker.PerpsDirection.LONG else AnalyticsTracker.PerpsDirection.SHORT,
                source = source,
            )
            AnalyticsTracker.trackPerpsOpenPreview()
            val response = openPerpsOrder(
                OpenOrderRequest(
                    assetId = token.assetId,
                    marketId = market.marketId,
                    side = side,
                    amount = amount.stripTrailingZeros().toPlainString(),
                    leverage = leverage,
                    walletId = accountId,
                    leaderPositionId = leaderPositionId,
                    orderId = action.orderId,
                ),
            )
            if (response.paymentUrl.isNullOrBlank()) throw DataErrorException()
            val payAmount = response.payAmount.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: throw DataErrorException()
            if ((token.balance.toBigDecimalOrNull() ?: BigDecimal.ZERO) < payAmount) {
                return PerpsLinkPreview.InsufficientBalance(token, response.payAmount)
            }
            return PerpsLinkPreview.Ready(token, response, liquidationPrice)
        } catch (e: CancellationException) {
            throw e
        } catch (e: MixinResponseException) {
            return PerpsLinkPreview.Failure(context.getMixinErrorStringByCode(e.errorCode, e.errorDescription), liquidationPrice)
        } catch (e: Exception) {
            return PerpsLinkPreview.Failure(ErrorHandler.getErrorMessage(e), liquidationPrice)
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    internal suspend fun openPerpsOrder(request: OpenOrderRequest): OpenOrderResponse {
        val key = request.copy(orderId = null)
        val orderId = request.orderId ?: pendingOpenOrderIds.getOrPut(key) { Uuid.generateV7().toString() }
        val response = withContext(Dispatchers.IO) {
            routeService.openPerpsOrder(request.copy(orderId = orderId))
        }
        if (!response.isSuccess) {
            when (response.errorCode) {
                ErrorHandler.BAD_DATA,
                ErrorHandler.PERPS_MARGIN_TOO_SMALL,
                ErrorHandler.PERPS_MARKET_ALREADY_HAS_ACTIVE_POSITION,
                ErrorHandler.PERPS_POSITION_SIZE_TOO_SMALL,
                ErrorHandler.PERPS_POSITION_SIZE_EXCEEDS_LEVERAGE_LIMIT,
                ErrorHandler.PERPS_INVALID_LEADER_POSITION,
                ErrorHandler.PERPS_ORDER_CONFLICT -> pendingOpenOrderIds.remove(key, orderId)
            }
            throw MixinResponseException(response.errorCode, response.errorDescription)
        }
        val data = response.data ?: throw DataErrorException()
        pendingOpenOrderIds.remove(key, orderId)
        return data
    }

    internal suspend fun getOpenPerpsPosition(walletId: String, marketId: String): PerpsPositionItem? = withContext(Dispatchers.IO) {
        perpsPositionDao.getOpenPositions(walletId).firstOrNull { it.marketId == marketId }
    }

    internal suspend fun loadPerpsMarginToken(): TokenItem = withContext(Dispatchers.IO) {
        val response = routeService.getAcceptedAssets()
        if (!response.isSuccess) throw MixinResponseException(response.errorCode, response.errorDescription)
        val assetIds = response.data?.filter { it.isNotBlank() }?.distinct().orEmpty()
        if (assetIds.isEmpty()) throw DataErrorException()
        selectPerpsMarginToken(tokenDao.findTokenItems(assetIds))
            ?: tokenRepository.findOrSyncAsset(assetIds.first())
            ?: throw DataErrorException()
    }

    fun increasePerpsPosition(
        positionId: String,
        assetId: String,
        amount: String,
        destination: String? = null,
        price: String? = null,
        takeProfitPrice: String? = null,
        stopLossPrice: String? = null,
        leaderPositionId: String? = null,
        onSuccess: (OpenOrderResponse) -> Unit,
        onError: (Int, String) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                val request = IncreaseOrderRequest(
                    assetId = assetId,
                    amount = amount,
                    destination = destination,
                    price = price,
                    takeProfitPrice = takeProfitPrice,
                    stopLossPrice = stopLossPrice,
                    leaderPositionId = leaderPositionId,
                )

                val response = withContext(Dispatchers.IO) {
                    routeService.increasePerpsPosition(positionId, request)
                }

                val data = response.data
                if (response.isSuccess && data != null) {
                    onSuccess(data)
                } else {
                    onError(response.errorCode, response.errorDescription)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val error = "Error increasing perps position: ${e.message}"
                Timber.e(e, error)
                onError(-1, ErrorHandler.getErrorMessage(e))
            }
        }
    }

    fun setPositionTpSl(
        positionId: String,
        takeProfitPrice: String? = null,
        stopLossPrice: String? = null,
        onSuccess: (PerpsPosition) -> Unit,
        onError: (Int, String) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                val response = withContext(Dispatchers.IO) {
                    routeService.setPerpsPositionTpSl(
                        PositionTpSlRequest(
                            positionId = positionId,
                            takeProfitPrice = takeProfitPrice,
                            stopLossPrice = stopLossPrice,
                        )
                    )
                }

                val data = response.data
                if (response.isSuccess && data != null) {
                    withContext(Dispatchers.IO) {
                        perpsPositionDao.upsertSuspend(data)
                    }
                    RxBus.publish(PerpsTradeCompletedEvent)
                    onSuccess(data)
                } else {
                    onError(response.errorCode, response.errorDescription)
                }
            } catch (e: Exception) {
                val error = "Error setting position TP/SL: ${e.message}"
                Timber.e(e, error)
                onError(-1, ErrorHandler.getErrorMessage(e))
            }
        }
    }

    fun getOpenPositions(walletId: String, onSuccess: (List<PerpsPositionItem>) -> Unit) {
        viewModelScope.launch {
            try {
                val positions = withContext(Dispatchers.IO) {
                    perpsPositionDao.getOpenPositions(walletId)
                }
                onSuccess(positions)
            } catch (e: Exception) {
                Timber.e(e, "Error loading open positions")
                onSuccess(emptyList())
            }
        }
    }

    fun observeOpenPositions(walletId: String): Flow<List<PerpsPositionItem>> {
        return perpsPositionDao.observeOpenPositions(walletId)
    }

    fun observePosition(positionId: String): Flow<PerpsPositionItem?> {
        return perpsPositionDao.observePosition(positionId)
    }

    fun observeTokenByChainAndSymbol(chainId: String, symbol: String): Flow<TokenItem?> {
        return tokenDao.assetItemFlowByChainAndSymbol(chainId, symbol)
    }

    fun observeTokenByAssetId(assetId: String): Flow<TokenItem?> {
        return tokenDao.assetItemFlow(assetId)
    }

    fun refreshSinglePosition(positionId: String, walletId: String? = null) {
        viewModelScope.launch {
            try {
                val knownWalletId = withContext(Dispatchers.IO) {
                    walletId?.takeIf { it.isNotBlank() } ?: perpsPositionDao.getPosition(positionId)?.walletId?.takeIf { it.isNotBlank() }
                }
                val response = withContext(Dispatchers.IO) {
                    routeService.getPerpsPosition(positionId)
                }

                if (response.isSuccess) {
                    val remotePosition = response.data
                    withContext(Dispatchers.IO) {
                        if (remotePosition != null) {
                            perpsPositionDao.upsertSuspend(
                                remotePosition.copy(
                                    walletId = knownWalletId ?: remotePosition.walletId
                                )
                            )
                        } else {
                            knownWalletId?.takeIf { it.isNotBlank() }?.let(::refreshPositions)
                        }
                    }
                } else if (response.errorCode == ErrorHandler.NOT_FOUND) {
                    knownWalletId?.takeIf { it.isNotBlank() }?.let(::refreshPositions)
                } else {
                    Timber.e("Failed to refresh position detail: ${response.errorDescription}")
                }
            } catch (e: Exception) {
                Timber.e(e, "Error refreshing position detail: ${e.message}")
            }
        }
    }

    fun observeOrders(walletId: String, limit: Int): Flow<List<PerpsOrderItem>> {
        return perpsOrderDao.observeOrders(limit)
    }

    suspend fun getOpenPositionsFromDb(walletId: String): List<PerpsPositionItem> {
        return withContext(Dispatchers.IO) {
            try {
                perpsPositionDao.getOpenPositions(walletId)
            } catch (e: Exception) {
                Timber.e(e, "Error loading open positions from db")
                emptyList()
            }
        }
    }

    suspend fun getOrdersFromDb(walletId: String, limit: Int): List<PerpsOrderItem> {
        return withContext(Dispatchers.IO) {
            try {
                perpsOrderDao.getOrders(limit)
            } catch (e: Exception) {
                Timber.e(e, "Error loading orders from db")
                emptyList()
            }
        }
    }

    fun getTotalUnrealizedPnl(walletId: String, onSuccess: (Double) -> Unit) {
        viewModelScope.launch {
            try {
                val pnl = withContext(Dispatchers.IO) {
                    perpsPositionDao.getTotalUnrealizedPnl(walletId) ?: 0.0
                }
                onSuccess(pnl)
            } catch (e: Exception) {
                Timber.e(e, "Error loading total PnL")
                onSuccess(0.0)
            }
        }
    }

    fun observeTotalUnrealizedPnl(walletId: String): Flow<Double> {
        return perpsPositionDao.observeTotalUnrealizedPnl(walletId)
    }

    fun observeTotalOpenPositionValue(walletId: String): Flow<Double> {
        return perpsPositionDao.observeTotalOpenPositionValue(walletId)
    }

    suspend fun getTotalUnrealizedPnlFromDb(walletId: String): Double {
        return withContext(Dispatchers.IO) {
            try {
                perpsPositionDao.getTotalUnrealizedPnl(walletId) ?: 0.0
            } catch (e: Exception) {
                Timber.e(e, "Error loading total unrealized PnL from db")
                0.0
            }
        }
    }

    suspend fun getTotalOpenPositionValueFromDb(walletId: String): Double {
        return withContext(Dispatchers.IO) {
            try {
                perpsPositionDao.getTotalOpenPositionValue(walletId) ?: 0.0
            } catch (e: Exception) {
                Timber.e(e, "Error loading total open position value from db")
                0.0
            }
        }
    }

    suspend fun getTotalRealizedPnlFromDb(walletId: String): Double {
        return withContext(Dispatchers.IO) {
            try {
                perpsOrderDao.getTotalRealizedPnl() ?: 0.0
            } catch (e: Exception) {
                Timber.e(e, "Error loading total realized PnL from db")
                0.0
            }
        }
    }

    fun observeTotalRealizedPnl(walletId: String): Flow<Double> {
        return perpsOrderDao.observeTotalRealizedPnl()
    }

    suspend fun getTotalClosedEntryValueFromDb(walletId: String): Double {
        return withContext(Dispatchers.IO) {
            try {
                perpsOrderDao.getTotalClosedEntryValue() ?: 0.0
            } catch (e: Exception) {
                Timber.e(e, "Error loading total closed entry value from db")
                0.0
            }
        }
    }

    fun observeTotalClosedEntryValue(walletId: String): Flow<Double> {
        return perpsOrderDao.observeTotalClosedEntryValue()
    }

    fun getOpenPositionsPaged(walletId: String): Flow<PagingData<PerpsPositionItem>> {
        return Pager(
            config = PagingConfig(
                pageSize = Constants.PAGE_SIZE,
                prefetchDistance = Constants.PAGE_SIZE * 2,
                enablePlaceholders = false,
            ),
        ) {
            perpsPositionDao.getOpenPositionsPaged(walletId)
        }.flow.cachedIn(viewModelScope)
    }

    fun getOrdersPaged(walletId: String): Flow<PagingData<PerpsOrderItem>> {
        return Pager(
            config = PagingConfig(
                pageSize = Constants.PAGE_SIZE,
                prefetchDistance = Constants.PAGE_SIZE * 2,
                enablePlaceholders = false,
            ),
        ) {
            perpsOrderDao.getOrdersPaged()
        }.flow.cachedIn(viewModelScope)
    }

    fun loadOpenPositions(walletId: String, onSuccess: (List<PerpsPositionItem>) -> Unit) {
        viewModelScope.launch {
            try {
                val positions = withContext(Dispatchers.IO) {
                    perpsPositionDao.getOpenPositions(walletId)
                }
                onSuccess(positions)
            } catch (e: Exception) {
                Timber.e(e, "Error loading open positions")
                onSuccess(emptyList())
            }
        }
    }

    fun getPositionByMarket(walletId: String, marketId: String, onSuccess: (PerpsPositionItem?) -> Unit) {
        viewModelScope.launch {
            try {
                val positions = withContext(Dispatchers.IO) {
                    perpsPositionDao.getOpenPositions(walletId)
                }
                val position = positions.firstOrNull { it.marketId == marketId }
                onSuccess(position)
            } catch (e: Exception) {
                Timber.e(e, "Error loading position by market")
                onSuccess(null)
            }
        }
    }

    fun getOrdersByMarket(walletId: String, marketId: String, onSuccess: (List<PerpsOrderItem>) -> Unit) {
        viewModelScope.launch {
            try {
                val orders = withContext(Dispatchers.IO) {
                    perpsOrderDao.getOrdersByMarket(marketId)
                }
                onSuccess(orders)
            } catch (e: Exception) {
                Timber.e(e, "Error loading orders by market")
                onSuccess(emptyList())
            }
        }
    }

    fun closePerpsOrder(
        positionId: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
        quantity: String,
    ) {
        viewModelScope.launch {
            closePerpsOrder(positionId, quantity)
                .onSuccess { onSuccess() }
                .onFailure { onError(closeOrderErrorMessage(it)) }
        }
    }

    fun closePerpsOrders(
        positions: List<PerpsPositionItem>,
        onComplete: (BatchCloseResult) -> Unit,
    ) {
        viewModelScope.launch {
            val failures = positions
                .map { position ->
                    async {
                        position to closePerpsOrder(position.positionId)
                    }
                }
                .awaitAll()
                .filter { (_, result) -> result.isFailure }

            onComplete(
                BatchCloseResult(
                    failedPositions = failures.map { (position, _) -> position },
                    errors = failures.map { (_, result) -> closeOrderErrorMessage(requireNotNull(result.exceptionOrNull())) },
                ),
            )
        }
    }

    private fun closeOrderErrorMessage(error: Throwable): String = when (error) {
        is MixinResponseException -> MixinApplication.appContext.getMixinErrorStringByCode(error.errorCode, error.errorDescription)
        is IllegalArgumentException -> error.message ?: MixinApplication.appContext.getString(R.string.Data_error)
        else -> ErrorHandler.getErrorMessage(error)
    }

    private suspend fun closePerpsOrder(
        positionId: String,
        quantity: String? = null,
    ): Result<Unit> {
        return runCatching {
            val response = withContext(Dispatchers.IO) {
                val positionResponse = routeService.getPerpsPosition(positionId)
                if (!positionResponse.isSuccess) throw MixinResponseException(positionResponse.errorCode, positionResponse.errorDescription)
                val position = positionResponse.data
                val closeQuantity = position?.let { perpsReduceQuantity(quantity, it.quantity) }
                require(position?.state == PerpsPosition.STATE_OPEN && closeQuantity != null) {
                    MixinApplication.appContext.getString(R.string.perps_reduce_quantity_changed)
                }
                routeService.closePerpsOrder(CloseOrderRequest(positionId = positionId, quantity = closeQuantity.toPlainString()))
            }

            if (!response.isSuccess) {
                throw MixinResponseException(response.errorCode, response.errorDescription)
            }

            refreshSinglePosition(positionId)
            Timber.d("Perps close order submitted: $positionId")
        }.onFailure { error ->
            if (error is CancellationException) throw error
            Timber.e(error, "Error closing perps order: $positionId")
        }
    }

    fun deletePosition(positionId: String) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    perpsPositionDao.deleteById(
                        positionId
                    )
                }
                Timber.d("Position deleted: $positionId")
            } catch (e: Exception) {
                Timber.e(e, "Error deleting position: ${e.message}")
            }
        }
    }

    suspend fun getPositionFromDb(positionId: String): PerpsPositionItem? {
        return withContext(Dispatchers.IO) {
            perpsPositionDao.getPosition(positionId)
        }
    }

    suspend fun getMarketFromDb(marketId: String): PerpsMarket? {
        return withContext(Dispatchers.IO) {
            perpsMarketRepository.getMarket(marketId)
        }
    }

    fun loadPositionDetail(
        positionId: String,
        onSuccess: (PerpsPosition) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val localBefore = withContext(Dispatchers.IO) {
                    perpsPositionDao.getPosition(positionId)
                }

                val response = withContext(Dispatchers.IO) {
                    routeService.getPerpsPosition(positionId)
                }
                
                val data = response.data
                if (response.isSuccess && data != null) {
                    val resolvedWalletId = data.walletId.ifBlank { localBefore?.walletId ?: "" }
                    val positionForDb = data.copy(walletId = resolvedWalletId)
                    
                    val currentPosition = withContext(Dispatchers.IO) {
                        perpsPositionDao.upsertSuspend(positionForDb)
                        perpsPositionDao.getPosition(positionId)?.toPosition() ?: positionForDb
                    }
                    
                    onSuccess(currentPosition)
                } else {
                    val error = "Failed to load position detail: ${response.errorDescription}"
                    Timber.e(error)
                    onError(error)
                }
            } catch (e: Exception) {
                val error = "Error loading position detail: ${e.message}"
                Timber.e(e, error)
                onError(ErrorHandler.getErrorMessage(e))
            }
        }
    }

    fun loadOrders(
        walletId: String,
        limit: Int = 10,
        offset: String? = null,
        onSuccess: (List<PerpsOrderItem>) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                val cached = withContext(Dispatchers.IO) {
                    perpsOrderDao.getOrders(limit, offset)
                }

                if (cached.isNotEmpty()) {
                    onSuccess(cached)
                }

                val response = withContext(Dispatchers.IO) {
                    routeService.getPerpsOrders(
                        walletId = walletId,
                        limit = limit,
                        offset = offset,
                    )
                }

                val data = response.data
                if (response.isSuccess && data != null) {
                    Timber.d("Perps orders loaded: ${data.size} items")
                    withContext(Dispatchers.IO) {
                        upsertSyncedOrders(data)
                    }

                    val updated = withContext(Dispatchers.IO) {
                        perpsOrderDao.getOrders(limit, offset)
                    }
                    onSuccess(updated)
                } else {
                    val error = "Failed to load orders: ${response.errorDescription}"
                    Timber.e(error)
                    if (cached.isEmpty()) {
                        onError(error)
                    }
                }
            } catch (e: Exception) {
                val error = "Error loading orders: ${e.message}"
                Timber.e(e, error)

                val cached = withContext(Dispatchers.IO) {
                    perpsOrderDao.getOrders(limit, offset)
                }
                if (cached.isEmpty()) {
                    onError(ErrorHandler.getErrorMessage(e))
                }
            }
        }
    }

    suspend fun getOrderFromDb(orderId: String): PerpsOrderItem? {
        return withContext(Dispatchers.IO) {
            perpsOrderDao.getOrder(orderId)
        }
    }

    suspend fun getCloseOrderFromDb(positionId: String): PerpsOrderItem? {
        return withContext(Dispatchers.IO) {
            perpsOrderDao.getCloseOrderByPositionId(positionId)
        }
    }

    private suspend fun upsertSyncedOrders(orders: List<PerpsOrder>) {
        if (orders.isEmpty()) return

        perpsOrderDao.insertAll(orders)

        orders.filter { it.orderType == PerpsOrder.TYPE_CLOSE }
            .distinctBy { it.positionId }
            .forEach { order ->
                if (perpsPositionDao.getPosition(order.positionId)?.state in listOf(PerpsPosition.STATE_OPEN, PerpsPosition.STATE_OPENING, PerpsPosition.STATE_ADDING)) {
                    refreshSinglePosition(order.positionId)
                }
            }
    }
}

internal fun selectPerpsMarginToken(tokens: List<TokenItem>): TokenItem? =
    tokens.maxByOrNull { it.balance.toBigDecimalOrNull() ?: BigDecimal.ZERO }

internal fun sortPerpsMarginTokens(tokens: List<TokenItem>, assetIds: List<String>): List<TokenItem> {
    val tokensById = tokens.associateBy { it.assetId }
    return assetIds.mapNotNull { tokensById[it] }
        .sortedByDescending { it.balance.toBigDecimalOrNull() ?: BigDecimal.ZERO }
}

internal sealed interface PerpsLinkPreview {
    data object Input : PerpsLinkPreview
    data class ExistingPosition(val position: PerpsPositionItem, val liquidationPrice: String?) : PerpsLinkPreview
    data class InsufficientBalance(val token: TokenItem, val amount: String) : PerpsLinkPreview
    data class Ready(val token: TokenItem, val order: OpenOrderResponse, val liquidationPrice: String) : PerpsLinkPreview
    data class Failure(val message: String, val liquidationPrice: String? = null) : PerpsLinkPreview
}
