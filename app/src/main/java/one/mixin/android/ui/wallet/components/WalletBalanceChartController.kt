package one.mixin.android.ui.wallet.components

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.repository.BalanceChartMode
import one.mixin.android.repository.BalanceHistoryRange
import one.mixin.android.repository.WalletBalanceCalculator
import one.mixin.android.repository.WalletBalanceDetailData
import one.mixin.android.repository.WalletBalanceHistoryRepository
import one.mixin.android.session.Session
import timber.log.Timber
import java.io.IOException
import java.math.BigDecimal

data class WalletBalanceChartState(
    val expandable: Boolean = false,
    val expanded: Boolean = false,
    val todayChange: Pair<BigDecimal, BigDecimal>? = null,
    val sparkline: List<Float> = emptyList(),
    val selectedRange: BalanceHistoryRange = BalanceHistoryRange.D1,
    val chartMode: BalanceChartMode = BalanceChartMode.VALUE,
    val isChartLoading: Boolean = false,
    val errorMessage: String? = null,
    val data: WalletBalanceDetailData? = null,
)

/**
 * Privacy-wallet balance chart state for the Privacy Wallet card.
 * Cached UTXO hourly deltas and prices render first while missing prices or UTXO history sync in background.
 */
class WalletBalanceChartController(
    private val scope: CoroutineScope,
    private val historyRepository: WalletBalanceHistoryRepository,
    private val onScheduleHistorySync: () -> Unit = {},
) {
    private val mutableState = MutableStateFlow(WalletBalanceChartState())
    val state: StateFlow<WalletBalanceChartState> = mutableState.asStateFlow()

    private var boundUserId: String? = null
    private var summaryJob: Job? = null
    private var detailJob: Job? = null

    fun bindPrivacy(userId: String?) {
        val expandable = !userId.isNullOrBlank()
        if (boundUserId == userId) {
            if (state.value.expandable != expandable) {
                mutableState.update { it.copy(expandable = expandable, expanded = it.expanded && expandable) }
            }
            return
        }
        boundUserId = userId
        summaryJob?.cancel()
        detailJob?.cancel()
        summaryJob = null
        detailJob = null
        mutableState.value = WalletBalanceChartState(expandable = expandable)
    }
    fun toggleExpanded() {
        val current = state.value
        if (!current.expandable) return
        val expanded = !current.expanded
        mutableState.update { it.copy(expanded = expanded) }
        if (expanded) loadDetail(current.selectedRange)
    }

    fun selectRange(range: BalanceHistoryRange) {
        if (state.value.selectedRange != range || state.value.data == null) loadDetail(range)
    }

    fun selectChartMode(mode: BalanceChartMode) {
        mutableState.update { it.copy(chartMode = mode) }
    }

    fun retry() = loadDetail(state.value.selectedRange, forceRefresh = true)

    /**
     * Reads privacy wallet today change and 1D sparkline locally, schedules SyncPrivacyBalanceHistoryJob
     * if initialization or hourly/balance updates are needed, and syncs missing 1D prices in background.
     */
    suspend fun refreshSummary(): List<Float> {
        val privacyUserId = boundUserId?.takeIf { it.isNotBlank() }
        if (privacyUserId == null) {
            mutableState.update { it.copy(todayChange = null, sparkline = emptyList()) }
            return emptyList()
        }
        val (todayChange, sparkline, needsHistorySync) = withContext(Dispatchers.IO) {
            val (change, total) = historyRepository.privacyTodayChange()
            Triple(
                WalletBalanceCalculator.todayChangeWithPercentage(change, total),
                historyRepository.privacySparkline(privacyUserId),
                historyRepository.shouldScheduleHistorySync(privacyUserId),
            )
        }
        if (boundUserId != privacyUserId) return sparkline
        mutableState.update { it.copy(todayChange = todayChange, sparkline = sparkline) }
        if (needsHistorySync) {
            onScheduleHistorySync()
        }
        summaryJob?.cancel()
        summaryJob = scope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    historyRepository.syncMissingPrivacyPricesIfNeeded(privacyUserId, BalanceHistoryRange.D1)
                }
                if (!updated || boundUserId != privacyUserId) return@launch
                val fresh = withContext(Dispatchers.IO) { historyRepository.privacySparkline(privacyUserId) }
                if (boundUserId == privacyUserId) mutableState.update { it.copy(sparkline = fresh) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e)
            }
        }
        if (state.value.expanded) loadDetail(state.value.selectedRange)
        return sparkline
    }

    fun loadDetail(range: BalanceHistoryRange, forceRefresh: Boolean = false) {
        val privacyUserId = boundUserId?.takeIf { it.isNotBlank() } ?: return
        detailJob?.cancel()
        mutableState.update {
            it.copy(
                selectedRange = range,
                data = if (it.selectedRange == range) {
                    it.data
                } else {
                    it.data?.copy(valuePoints = emptyList(), pnlPoints = emptyList())
                },
                isChartLoading = true,
                errorMessage = null,
            )
        }
        detailJob = scope.launch {
            try {
                val (local, needsHistorySync) = withContext(Dispatchers.IO) {
                    historyRepository.loadLocalPrivacyBalanceDetail(privacyUserId, range) to
                        historyRepository.shouldScheduleHistorySync(privacyUserId)
                }
                if (needsHistorySync) {
                    onScheduleHistorySync()
                }
                val hasCurve = local.valuePoints.size >= 2
                mutableState.update {
                    it.copy(
                        data = local,
                        todayChange = local.todayChange ?: it.todayChange,
                        errorMessage = null,
                        isChartLoading = !hasCurve,
                    )
                }
                val updated = try {
                    withContext(Dispatchers.IO) {
                        historyRepository.syncMissingPrivacyPricesIfNeeded(privacyUserId, range, forceRefresh)
                    }
                } catch (e: IOException) {
                    Timber.e(e)
                    false
                }
                if (updated || (!hasCurve && local.currentTotalUsd.signum() > 0)) {
                    val fresh = withContext(Dispatchers.IO) {
                        historyRepository.loadLocalPrivacyBalanceDetail(privacyUserId, range)
                    }
                    mutableState.update {
                        it.copy(
                            data = fresh,
                            todayChange = fresh.todayChange ?: it.todayChange,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e)
            }
            mutableState.update { it.copy(isChartLoading = false) }
        }
    }
}
