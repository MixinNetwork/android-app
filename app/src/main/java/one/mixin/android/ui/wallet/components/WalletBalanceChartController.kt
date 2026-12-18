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
import one.mixin.android.repository.BalanceHistoryPoint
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
    val selectedRange: BalanceHistoryRange = BalanceHistoryRange.W1,
    val chartMode: BalanceChartMode = BalanceChartMode.VALUE,
    val isChartLoading: Boolean = false,
    val errorMessage: String? = null,
    val data: WalletBalanceDetailData? = null,
) {
    val hasRenderableChart: Boolean
        get() = data?.hasRenderableChart(chartMode) == true
}

internal fun WalletBalanceDetailData.hasRenderableChart(mode: BalanceChartMode): Boolean {
    val hasPositiveValue = valuePoints.size >= 2 && valuePoints.any { it.valueUsd.signum() > 0 }
    return when (mode) {
        BalanceChartMode.VALUE -> hasPositiveValue
        BalanceChartMode.PNL -> pnlPoints.size >= 2 && (hasPositiveValue || pnlPoints.any { it.valueUsd.signum() != 0 })
    }
}

private fun List<BalanceHistoryPoint>.toSparkline(): List<Float> =
    map { it.valueUsd.toFloat() }
        .takeIf { it.size >= 2 && it.any { value -> value > 0f } }
        .orEmpty()

/**
 * Privacy-wallet balance chart state for the Privacy Wallet card.
 * Cached UTXO hourly deltas and prices render first while missing prices or UTXO history sync in background.
 */
class WalletBalanceChartController(
    private val scope: CoroutineScope,
    private val historyRepository: WalletBalanceHistoryRepository,
    private val onScheduleHistorySync: () -> Unit = {},
    private val initialChartMode: () -> BalanceChartMode = { BalanceChartMode.VALUE },
    private val onChartModeChanged: (BalanceChartMode) -> Unit = {},
) {
    private val mutableState = MutableStateFlow(WalletBalanceChartState(chartMode = initialChartMode()))
    val state: StateFlow<WalletBalanceChartState> = mutableState.asStateFlow()

    private var boundUserId: String? = null
    private var summaryJob: Job? = null
    private var detailJob: Job? = null

    fun bindPrivacy(userId: String?) {
        if (boundUserId == userId) {
            if (userId.isNullOrBlank() && state.value.expandable) {
                mutableState.update { it.copy(expandable = false, expanded = false, isChartLoading = false, data = null) }
            }
            return
        }
        boundUserId = userId
        summaryJob?.cancel()
        detailJob?.cancel()
        summaryJob = null
        detailJob = null
        mutableState.value = WalletBalanceChartState(chartMode = initialChartMode())
    }

    fun toggleExpanded() {
        val current = state.value
        if (current.expanded) {
            detailJob?.cancel()
            detailJob = null
            mutableState.update { it.copy(expanded = false, isChartLoading = false) }
            return
        }
        if (!current.expandable) return
        mutableState.update { it.copy(expanded = true) }
        loadDetail(current.selectedRange)
    }

    fun selectRange(range: BalanceHistoryRange) {
        if (state.value.selectedRange != range || state.value.data == null) loadDetail(range)
    }

    fun selectChartMode(mode: BalanceChartMode) {
        if (state.value.chartMode == mode) return
        mutableState.update { it.copy(chartMode = mode) }
        onChartModeChanged(mode)
    }

    fun retry() = loadDetail(state.value.selectedRange, forceRefresh = true)

    /**
     * Reads privacy wallet today change and selected-range sparkline locally, schedules SyncPrivacyBalanceHistoryJob
     * if initialization or hourly/balance updates are needed, and pre-syncs missing prices in background.
     */
    suspend fun refreshSummary(): List<Float> {
        val privacyUserId = boundUserId?.takeIf { it.isNotBlank() }
        if (privacyUserId == null) {
            mutableState.update {
                it.copy(
                    expandable = false,
                    expanded = false,
                    isChartLoading = false,
                    todayChange = null,
                    sparkline = emptyList(),
                    data = null,
                )
            }
            return emptyList()
        }
        val initialRange = state.value.selectedRange
        val (summaryPair, sparkline, needsHistorySync) = withContext(Dispatchers.IO) {
            val (change, total) = historyRepository.privacyTodayChange()
            Triple(
                WalletBalanceCalculator.todayChangeWithPercentage(change, total) to total,
                historyRepository.privacySparkline(privacyUserId, initialRange),
                historyRepository.shouldScheduleHistorySync(privacyUserId),
            )
        }
        val (todayChange, totalUsd) = summaryPair
        if (boundUserId != privacyUserId) return sparkline
        val canExpand = totalUsd.signum() > 0 || sparkline.isNotEmpty()
        mutableState.update {
            if (canExpand) {
                it.copy(
                    expandable = true,
                    todayChange = todayChange,
                    sparkline = if (it.selectedRange == initialRange) sparkline else it.sparkline,
                )
            } else {
                it.copy(
                    expandable = false,
                    expanded = false,
                    isChartLoading = false,
                    todayChange = todayChange,
                    sparkline = emptyList(),
                    data = null,
                )
            }
        }
        if (needsHistorySync) {
            onScheduleHistorySync()
        }
        summaryJob?.cancel()
        summaryJob = scope.launch {
            for (range in WalletBalanceHistoryRepository.PRE_SYNC_RANGES) {
                if (boundUserId != privacyUserId) return@launch
                val updated = try {
                    withContext(Dispatchers.IO) {
                        historyRepository.syncMissingPrivacyPricesIfNeeded(privacyUserId, range)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e)
                    false
                }
                if (!updated || boundUserId != privacyUserId) continue
                if (range == state.value.selectedRange) {
                    val fresh = withContext(Dispatchers.IO) { historyRepository.privacySparkline(privacyUserId, range) }
                    if (boundUserId == privacyUserId) {
                        mutableState.update { current ->
                            if (current.selectedRange != range) {
                                current
                            } else {
                                current.copy(
                                    expandable = current.expandable || fresh.isNotEmpty(),
                                    sparkline = fresh,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (canExpand && state.value.expanded) loadDetail(state.value.selectedRange)
        return sparkline
    }

    fun loadDetail(range: BalanceHistoryRange, forceRefresh: Boolean = false) {
        val privacyUserId = boundUserId?.takeIf { it.isNotBlank() } ?: return
        detailJob?.cancel()
        mutableState.update {
            it.copy(
                selectedRange = range,
                errorMessage = null,
            )
        }
        detailJob = scope.launch {
            try {
                val (local, needsHistorySync) = withContext(Dispatchers.IO) {
                    historyRepository.loadLocalPrivacyBalanceDetail(privacyUserId, range) to
                        historyRepository.shouldScheduleHistorySync(privacyUserId)
                }
                if (boundUserId != privacyUserId || state.value.selectedRange != range) return@launch
                if (needsHistorySync) {
                    onScheduleHistorySync()
                }
                val localSparkline = local.valuePoints.toSparkline()
                val hasCurve = local.hasRenderableChart(state.value.chartMode)
                val canExpand = local.currentTotalUsd.signum() > 0 || localSparkline.isNotEmpty() || hasCurve
                if (!canExpand) {
                    mutableState.update {
                        it.copy(
                            expandable = false,
                            expanded = false,
                            isChartLoading = false,
                            todayChange = local.todayChange,
                            sparkline = emptyList(),
                            data = null,
                        )
                    }
                    return@launch
                }
                mutableState.update {
                    it.copy(
                        expandable = true,
                        data = local,
                        todayChange = local.todayChange,
                        sparkline = localSparkline,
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
                if (boundUserId != privacyUserId || state.value.selectedRange != range) return@launch
                if (updated || (!hasCurve && local.currentTotalUsd.signum() > 0)) {
                    val fresh = withContext(Dispatchers.IO) {
                        historyRepository.loadLocalPrivacyBalanceDetail(privacyUserId, range)
                    }
                    if (boundUserId != privacyUserId || state.value.selectedRange != range) return@launch
                    mutableState.update {
                        it.copy(
                            data = fresh,
                            todayChange = fresh.todayChange,
                            sparkline = fresh.valuePoints.toSparkline(),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e)
            }
            if (boundUserId == privacyUserId && state.value.selectedRange == range) {
                mutableState.update { it.copy(isChartLoading = false) }
            }
        }
    }
}
