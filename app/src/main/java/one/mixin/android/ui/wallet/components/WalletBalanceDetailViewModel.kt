package one.mixin.android.ui.wallet.components

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.db.web3.vo.isOwner
import one.mixin.android.repository.BalanceHistoryRange
import one.mixin.android.repository.WalletBalanceDetailData
import one.mixin.android.repository.WalletBalanceHistoryRepository
import one.mixin.android.repository.Web3Repository
import one.mixin.android.session.Session
import one.mixin.android.util.ErrorHandler
import one.mixin.android.vo.WalletCategory
import javax.inject.Inject

data class WalletBalanceDetailUiState(
    val selectedRange: BalanceHistoryRange = BalanceHistoryRange.D1,
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val data: WalletBalanceDetailData? = null,
)

@HiltViewModel
class WalletBalanceDetailViewModel @Inject constructor(
    private val web3Repository: Web3Repository,
    private val historyRepository: WalletBalanceHistoryRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(WalletBalanceDetailUiState())
    val state = mutableState.asStateFlow()
    private var category: String? = null
    private var loadJob: Job? = null

    fun initCategory(selectedCategory: String?) {
        if (category == selectedCategory && loadJob != null) return
        category = selectedCategory
        mutableState.value = WalletBalanceDetailUiState()
        load(BalanceHistoryRange.D1)
    }

    fun selectRange(range: BalanceHistoryRange) {
        if (state.value.selectedRange != range) load(range)
    }

    fun refresh() = load(state.value.selectedRange, refreshPrices = true)

    private fun load(range: BalanceHistoryRange, refreshPrices: Boolean = false) {
        loadJob?.cancel()
        val selectedCategory = category
        mutableState.update {
            it.copy(
                selectedRange = range,
                isLoading = true,
                errorMessage = null,
                data = it.data?.let { data -> WalletBalanceDetailData(data.currentTotalUsd, data.todayChange) },
            )
        }
        loadJob = viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    val (walletIds, privacyId) = resolveWalletIds(selectedCategory)
                    historyRepository.loadBalanceDetail(walletIds, privacyId, range, refreshPrices) { header ->
                        withContext(Dispatchers.Main.immediate) { mutableState.update { it.copy(data = header) } }
                    }
                }
                mutableState.update { it.copy(data = data, isLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(isLoading = false, errorMessage = ErrorHandler.getErrorMessage(e)) }
            }
        }
    }

    private suspend fun resolveWalletIds(selectedCategory: String?): Pair<List<String>, String?> {
        val wallets = web3Repository.getAllWallets()
        val selected = when (selectedCategory) {
            WalletCategory.MIXIN_SAFE.value -> wallets.filter { it.category == selectedCategory && it.isOwner() }
            WalletCategory.CLASSIC.value -> wallets.filter { it.category == selectedCategory }
            "import" -> wallets.filter {
                (it.category == WalletCategory.IMPORTED_PRIVATE_KEY.value || it.category == WalletCategory.IMPORTED_MNEMONIC.value) &&
                    it.hasLocalPrivateKey
            }
            "watch" -> return emptyList<String>() to null
            else -> {
                val privacyId = Session.getAccountId()
                val local = wallets.filter { it.hasLocalPrivateKey && it.category != WalletCategory.MIXIN_SAFE.value }
                return (local.map { it.id } + listOfNotNull(privacyId)) to privacyId
            }
        }
        return selected.map { it.id } to null
    }
}
