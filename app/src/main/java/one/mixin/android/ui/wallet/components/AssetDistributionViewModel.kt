package one.mixin.android.ui.wallet.components

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.isOwner
import one.mixin.android.repository.TokenRepository
import one.mixin.android.repository.WalletBalanceCalculator
import one.mixin.android.repository.WalletBalanceHistoryRepository
import one.mixin.android.repository.Web3Repository
import one.mixin.android.session.Session
import one.mixin.android.vo.WalletCategory
import one.mixin.android.vo.safe.UnifiedAssetItem
import timber.log.Timber
import java.math.BigDecimal
import java.math.RoundingMode
import javax.inject.Inject


@HiltViewModel
class AssetDistributionViewModel @Inject constructor(
    private val tokenRepository: TokenRepository,
    private val web3Repository: Web3Repository,
    private val walletBalanceHistoryRepository: WalletBalanceHistoryRepository,
) : ViewModel() {

    private val _wallets = MutableStateFlow<List<WalletItem>>(emptyList())
    val wallets: StateFlow<List<WalletItem>> = _wallets

    fun loadWallets() {
        viewModelScope.launch(Dispatchers.IO) {
            val wallets = web3Repository.getAllWallets().map {
                it.value = getWeb3TokenTotalBalance(it.id)
                it
            }
            _wallets.value = wallets.sortedByDescending { it.value }
        }
    }

    suspend fun getTokenDistribution(excludeWeb3: Boolean = false, selectedCategory: String? = null): List<AssetDistribution> = withContext(Dispatchers.IO) {
        val walletIds = walletIds(selectedCategory)
        val web3Tokens = if (excludeWeb3) emptyList() else web3Repository.allWeb3Tokens(walletIds)
        val tokens = if (selectedCategory == null) tokenRepository.findUnifiedAssetItem() else emptyList()

        val unifiedAssets = mutableListOf<UnifiedAssetItem>()
        unifiedAssets.addAll(tokens)
        unifiedAssets.addAll(web3Tokens)

        val tokensWithValue = unifiedAssets
            .filter { calculateValue(it) > BigDecimal.ZERO }
            .sortedByDescending { calculateValue(it) }

        val totalTokenValue = tokensWithValue.sumOf { calculateValue(it) }

        if (totalTokenValue == BigDecimal.ZERO || tokensWithValue.isEmpty()) {
            return@withContext emptyList()
        }

        when (tokensWithValue.size) {
            1 -> {
                tokensWithValue.map { token ->
                    AssetDistribution(
                        symbol = token.symbol,
                        percentage = 1f,
                        icons = listOfNotNull(token.iconUrl),
                        count = 1
                    )
                }
            }
            2 -> {
                val token1 = tokensWithValue[0]
                val token2 = tokensWithValue[1]
                val value1 = calculateValue(token1)

                val p1 = value1.divide(totalTokenValue, 2, RoundingMode.DOWN).toFloat()
                val p2 = (1f - p1).coerceIn(0f, 1f)

                listOf(
                    AssetDistribution(
                        symbol = token1.symbol,
                        percentage = p1,
                        icons = listOfNotNull(token1.iconUrl),
                        count = 1
                    ),
                    AssetDistribution(
                        symbol = token2.symbol,
                        percentage = p2,
                        icons = listOfNotNull(token2.iconUrl),
                        count = 1
                    )
                )
            }
            else -> {
                val top2 = tokensWithValue.take(2)
                val others = tokensWithValue.drop(2)

                val top2Distributions = top2.map { token ->
                    val value = calculateValue(token)
                    val percentage = value.divide(totalTokenValue, 2, RoundingMode.DOWN).toFloat()
                    AssetDistribution(
                        symbol = token.symbol,
                        percentage = percentage,
                        icons = listOfNotNull(token.iconUrl),
                        count = 1
                    )
                }

                val othersPercentage = 1f - top2Distributions.sumOf { it.percentage.toDouble() }.toFloat()
                val othersIcons = others.take(3).mapNotNull { it.iconUrl }

                top2Distributions + AssetDistribution(
                    symbol = MixinApplication.appContext.getString(R.string.Other),
                    percentage = othersPercentage,
                    icons = othersIcons,
                    count = others.size,
                    isOthers = true
                )
            }
        }
    }

    suspend fun getTokenTotalBalance(excludeWeb3: Boolean = false, selectedCategory: String? = null): BigDecimal = withContext(Dispatchers.IO) {
        val walletIds = walletIds(selectedCategory)
        val web3Tokens = if (excludeWeb3) emptyList() else web3Repository.allWeb3Tokens(walletIds)
        val tokens = if (selectedCategory == null) tokenRepository.findUnifiedAssetItem() else emptyList()

        val unifiedAssets = mutableListOf<UnifiedAssetItem>()
        unifiedAssets.addAll(tokens)
        unifiedAssets.addAll(web3Tokens)

        val privacyWalletId = Session.getAccountId()
        val positionWalletIds = (if (excludeWeb3) emptyList() else walletIds) + listOfNotNull(privacyWalletId.takeIf { selectedCategory == null })
        val positionUsd = walletBalanceHistoryRepository.openPositionValueUsd(positionWalletIds, privacyWalletId)
        val privacyEarnAndCashUsd = if (selectedCategory == null && privacyWalletId != null) {
            walletBalanceHistoryRepository.privacyEarnAndCashValueUsd(privacyWalletId)
        } else {
            BigDecimal.ZERO
        }

        unifiedAssets.sumOf { calculateValue(it) } + positionUsd + privacyEarnAndCashUsd
    }

    suspend fun getBalanceHistory(selectedCategory: String? = null): List<Float> = withContext(Dispatchers.IO) {
        val privacyWalletId = Session.getAccountId()
        val walletIds = trackedWalletIds(selectedCategory, privacyWalletId)
        if (walletIds.isEmpty()) return@withContext emptyList()
        try {
            walletBalanceHistoryRepository.syncHistories(walletIds, privacyWalletId)
        } catch (e: Exception) {
            Timber.e(e)
        }
        val histories = walletBalanceHistoryRepository.histories(walletIds)
        val values = WalletBalanceCalculator.aggregateHistories(histories).map { it.valueUsd.toFloat() }
        if (values.any { it > 0f }) values else emptyList()
    }

    /**
     * Returns today's value change in USD and its percentage, or null when there is no balance.
     */
    suspend fun getTodayChange(selectedCategory: String? = null): Pair<BigDecimal, BigDecimal>? = withContext(Dispatchers.IO) {
        val privacyWalletId = Session.getAccountId()
        val walletIds = trackedWalletIds(selectedCategory, privacyWalletId)
        if (walletIds.isEmpty()) return@withContext null
        val (change, total) = walletBalanceHistoryRepository.todayChange(walletIds, privacyWalletId)
        WalletBalanceCalculator.todayChangeWithPercentage(change, total)
    }

    /**
     * Today's change of a single wallet; a null walletId means the privacy wallet.
     */
    suspend fun getWalletTodayChange(walletId: String?): Pair<BigDecimal, BigDecimal>? = withContext(Dispatchers.IO) {
        val privacyWalletId = Session.getAccountId()
        val id = walletId ?: privacyWalletId ?: return@withContext null
        val (change, total) = walletBalanceHistoryRepository.todayChange(listOf(id), privacyWalletId)
        WalletBalanceCalculator.todayChangeWithPercentage(change, total)
    }

    private fun trackedWalletIds(selectedCategory: String?, privacyWalletId: String?): List<String> = when (selectedCategory) {
        null -> _wallets.value.filter { it.hasLocalPrivateKey && it.category != WalletCategory.MIXIN_SAFE.value }.map { it.id } + listOfNotNull(privacyWalletId)
        WalletCategory.MIXIN_SAFE.value -> _wallets.value.filter { it.category == WalletCategory.MIXIN_SAFE.value && it.isOwner() }.map { it.id }
        WalletCategory.CLASSIC.value -> _wallets.value.filter { it.category == WalletCategory.CLASSIC.value }.map { it.id }
        "import" -> _wallets.value.filter { (it.category == WalletCategory.IMPORTED_PRIVATE_KEY.value || it.category == WalletCategory.IMPORTED_MNEMONIC.value) && it.hasLocalPrivateKey }.map { it.id }
        "watch" -> emptyList()
        else -> _wallets.value.filter { it.hasLocalPrivateKey && it.category != WalletCategory.MIXIN_SAFE.value }.map { it.id } + listOfNotNull(privacyWalletId)
    }

    private fun walletIds(selectedCategory: String?): List<String> = when (selectedCategory) {
        null -> _wallets.value.filter { it.hasLocalPrivateKey && it.category != WalletCategory.MIXIN_SAFE.value }.map { it.id }
        WalletCategory.MIXIN_SAFE.value -> _wallets.value.filter { it.category == WalletCategory.MIXIN_SAFE.value && it.isOwner()}.map { it.id }
        WalletCategory.CLASSIC.value -> _wallets.value.filter { it.category == WalletCategory.CLASSIC.value }.map { it.id }
        "import" -> _wallets.value.filter { it.category == WalletCategory.IMPORTED_PRIVATE_KEY.value || it.category == WalletCategory.IMPORTED_MNEMONIC.value }.map { it.id }
        "watch" -> _wallets.value.filter { it.category == WalletCategory.WATCH_ADDRESS.value }.map { it.id }
        else -> wallets.value.filter { it.hasLocalPrivateKey && it.category != WalletCategory.MIXIN_SAFE.value }.map { it.id }
    }

    private fun calculateValue(item: UnifiedAssetItem): BigDecimal {
        return try {
            BigDecimal(item.balance).multiply(BigDecimal(item.priceUsd))
        } catch (e: Exception) {
            BigDecimal.ZERO
        }
    }

    suspend fun getWeb3TokenTotalBalance(walletId: String): BigDecimal = withContext(Dispatchers.IO) {
        val tokens = web3Repository.findUnifiedAssetItem(walletId)
        val positionUsd = walletBalanceHistoryRepository.openPositionValueUsd(listOf(walletId), Session.getAccountId())
        tokens.sumOf { calculateValue(it) } + positionUsd
    }

    suspend fun getWeb3TokenDistribution(walletId: String): List<AssetDistribution> = withContext(Dispatchers.IO) {
        val tokens = web3Repository.findUnifiedAssetItem(walletId)
        val tokensWithValue = tokens
            .filter { calculateValue(it) > BigDecimal.ZERO }
            .sortedByDescending { calculateValue(it) }
        val totalWeb3Value = tokensWithValue.sumOf { calculateValue(it) }
        if (totalWeb3Value == BigDecimal.ZERO || tokensWithValue.isEmpty()) return@withContext emptyList()
        when (tokensWithValue.size) {
            1 -> tokensWithValue.map { token ->
                AssetDistribution(token.symbol, 1f, listOfNotNull(token.iconUrl), count = 1)
            }
            2 -> {
                val (t1, t2) = tokensWithValue
                val p1 = calculateValue(t1).divide(totalWeb3Value, 2, RoundingMode.DOWN).toFloat()
                val p2 = (1f - p1).coerceIn(0f, 1f)
                listOf(
                    AssetDistribution(t1.symbol, p1, listOfNotNull(t1.iconUrl), count = 1),
                    AssetDistribution(t2.symbol, p2, listOfNotNull(t2.iconUrl), count = 1)
                )
            }
            else -> {
                val top2 = tokensWithValue.take(2)
                val others = tokensWithValue.drop(2)
                val top2Dist = top2.map { token ->
                    val percentage = calculateValue(token).divide(totalWeb3Value, 2, RoundingMode.DOWN).toFloat()
                    AssetDistribution(token.symbol, percentage, listOfNotNull(token.iconUrl), count = 1)
                }
                val othersPercentage = 1f - top2Dist.sumOf { it.percentage.toDouble() }.toFloat()
                val othersIcons = others.take(3).mapNotNull { it.iconUrl }
                top2Dist + AssetDistribution(
                    symbol = MixinApplication.appContext.getString(R.string.Other),
                    percentage = othersPercentage,
                    icons = othersIcons,
                    count = others.size,
                    isOthers = true
                )
            }
        }
    }

    suspend fun getAddresses(walletId:String) = web3Repository.getAddresses(walletId)
}
