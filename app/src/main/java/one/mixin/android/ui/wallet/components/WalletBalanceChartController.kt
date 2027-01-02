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
        BalanceChartMode.PNL -> pnlPoints.isNotEmpty() &&
            (hasPositiveValue || pnlPoints.any { it.intervalPnlUsd.signum() != 0 || it.cumulativePnlUsd.signum() != 0 })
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
    private val initialRange: () -> BalanceHistoryRange = { BalanceHistoryRange.W1 },
    private val onRangeChanged: (BalanceHistoryRange) -> Unit = {},
    private val initialChartMode: () -> BalanceChartMode = { BalanceChartMode.VALUE },
    private val onChartModeChanged: (BalanceChartMode) -> Unit = {},
    private val initialExpanded: (() -> Boolean)? = null,
    private val onExpandedChanged: (Boolean) -> Unit = {},
) {
    private val mutableState = MutableStateFlow(
        WalletBalanceChartState(
            expanded = initialExpanded?.invoke() ?: false,
            selectedRange = initialRange(),
            chartMode = initialChartMode(),
        ),
    )
    val state: StateFlow<WalletBalanceChartState> = mutableState.asStateFlow()

    private var boundUserId: String? = null
    private var summaryJob: Job? = null
    private var detailJob: Job? = null
    private var sparklineJob: Job? = null
    private var sparklineRange: BalanceHistoryRange? = null
    private var isScrubbing: Boolean = false
    private var pendingRefreshAfterScrub: Boolean = false
    private var pendingDetailRangeAfterScrub: BalanceHistoryRange? = null

    fun bindPrivacy(userId: String?) {
        if (boundUserId == userId) {
            if (userId.isNullOrBlank()) {
                if (state.value.expandable) {
                    mutableState.update { it.copy(expandable = false, expanded = false, isChartLoading = false, data = null) }
                }
                return
            }
            val targetRange = initialRange()
            val targetMode = initialChartMode()
            val current = state.value
            val targetExpanded = initialExpanded?.invoke() ?: current.expanded
            val rangeChanged = current.selectedRange != targetRange
            val expandedChanged = current.expanded != targetExpanded
            if (rangeChanged || current.chartMode != targetMode || expandedChanged) {
                isScrubbing = false
                pendingRefreshAfterScrub = false
                pendingDetailRangeAfterScrub = null
                if (rangeChanged || !targetExpanded) {
                    detailJob?.cancel()
                    detailJob = null
                }
                if (rangeChanged) {
                    sparklineJob?.cancel()
                    sparklineJob = null
                    sparklineRange = null
                }
                mutableState.update {
                    it.copy(
                        expanded = targetExpanded,
                        selectedRange = targetRange,
                        chartMode = targetMode,
                        isChartLoading = if (rangeChanged || !targetExpanded) false else it.isChartLoading,
                        data = if (rangeChanged) null else it.data,
                    )
                }
                if (targetExpanded && current.expandable && (rangeChanged || current.data == null)) {
                    loadDetail(targetRange)
                } else if (!targetExpanded && sparklineRange != targetRange) {
                    refreshSparklineForSelectedRange(targetRange)
                }
            }
            return
        }
        boundUserId = userId
        summaryJob?.cancel()
        detailJob?.cancel()
        sparklineJob?.cancel()
        summaryJob = null
        detailJob = null
        sparklineJob = null
        sparklineRange = null
        isScrubbing = false
        pendingRefreshAfterScrub = false
        pendingDetailRangeAfterScrub = null
        mutableState.value = WalletBalanceChartState(
            expanded = initialExpanded?.invoke() ?: false,
            selectedRange = initialRange(),
            chartMode = initialChartMode(),
        )
    }

    fun setScrubbing(scrubbing: Boolean) {
        if (isScrubbing == scrubbing) return
        isScrubbing = scrubbing
        if (!scrubbing) {
            if (pendingRefreshAfterScrub) {
                pendingRefreshAfterScrub = false
                pendingDetailRangeAfterScrub = null
                scope.launch { refreshSummary() }
            } else {
                val pendingRange = pendingDetailRangeAfterScrub
                pendingDetailRangeAfterScrub = null
                if (pendingRange != null && state.value.expanded && state.value.selectedRange == pendingRange) {
                    loadDetail(pendingRange)
                }
            }
        }
    }

    fun toggleExpanded() {
        isScrubbing = false
        pendingRefreshAfterScrub = false
        pendingDetailRangeAfterScrub = null
        val current = state.value
        if (current.expanded) {
            val hadPendingDetail = detailJob?.isActive == true
            detailJob?.cancel()
            detailJob = null
            onExpandedChanged(false)
            mutableState.update { it.copy(expanded = false, isChartLoading = false) }
            if (hadPendingDetail || sparklineRange != current.selectedRange) {
                refreshSparklineForSelectedRange(current.selectedRange)
            }
            return
        }
        if (!current.expandable) return
        onExpandedChanged(true)
        mutableState.update { it.copy(expanded = true) }
        loadDetail(current.selectedRange)
    }

    fun selectRange(range: BalanceHistoryRange) {
        isScrubbing = false
        pendingDetailRangeAfterScrub = null
        val changed = state.value.selectedRange != range
        if (changed) {
            onRangeChanged(range)
        }
        if (changed || state.value.data == null) loadDetail(range)
    }

    fun selectChartMode(mode: BalanceChartMode) {
        isScrubbing = false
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
        if (isScrubbing) {
            pendingRefreshAfterScrub = true
            return state.value.sparkline
        }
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
        val cacheVersionBefore = historyRepository.currentPriceCacheVersion()
        val (summaryPair, sparkline, needsHistorySync, hasAnyHistory) = withContext(Dispatchers.IO) {
            val todaySummary = historyRepository.privacyTodaySummary(privacyUserId)
            val total = todaySummary.second
            val rangeSparkline = historyRepository.privacySparkline(privacyUserId, initialRange)
            val otherRangeHistory = if (total.signum() > 0 || rangeSparkline.isNotEmpty()) {
                true
            } else {
                historyRepository.hasAnyPrivacyBalanceHistory(privacyUserId, excludeRange = initialRange)
            }
            SummarySnapshot(
                todayChange = todaySummary,
                sparkline = rangeSparkline,
                needsHistorySync = historyRepository.shouldScheduleHistorySync(privacyUserId),
                hasAnyHistory = otherRangeHistory,
            )
        }
        val (todayChange, totalUsd) = summaryPair
        if (boundUserId != privacyUserId) return sparkline
        if (isScrubbing) {
            pendingRefreshAfterScrub = true
            return state.value.sparkline
        }
        val canExpand = totalUsd.signum() > 0 || sparkline.isNotEmpty() || hasAnyHistory
        val persistedExpanded = initialExpanded?.invoke() ?: false
        mutableState.update {
            if (canExpand) {
                if (it.selectedRange == initialRange) {
                    sparklineRange = initialRange
                }
                it.copy(
                    expandable = true,
                    expanded = it.expanded || persistedExpanded,
                    todayChange = todayChange,
                    sparkline = if (it.selectedRange == initialRange) sparkline else it.sparkline,
                )
            } else {
                sparklineRange = initialRange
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
                if (boundUserId != privacyUserId) return@launch
                val cacheUpdated = updated || historyRepository.currentPriceCacheVersion() != cacheVersionBefore
                val shouldRefreshSparkline = range == state.value.selectedRange && (cacheUpdated || state.value.sparkline.isEmpty())
                val shouldRefreshTodayChange = range == BalanceHistoryRange.D1 && (cacheUpdated || state.value.todayChange == null)
                if (shouldRefreshSparkline || shouldRefreshTodayChange) {
                    if (isScrubbing) {
                        pendingRefreshAfterScrub = true
                        continue
                    }
                    val freshSparkline = if (shouldRefreshSparkline) {
                        withContext(Dispatchers.IO) { historyRepository.privacySparkline(privacyUserId, range) }
                    } else {
                        null
                    }
                    val freshTodayChange = if (shouldRefreshTodayChange) {
                        withContext(Dispatchers.IO) { historyRepository.privacyTodaySummary(privacyUserId).first }
                    } else {
                        null
                    }
                    if (boundUserId == privacyUserId) {
                        if (isScrubbing) {
                            pendingRefreshAfterScrub = true
                            continue
                        }
                        mutableState.update { current ->
                            val updateSparkline = freshSparkline != null && current.selectedRange == range
                            if (updateSparkline) {
                                sparklineRange = range
                            }
                            current.copy(
                                expandable = current.expandable || (freshSparkline?.isNotEmpty() == true),
                                todayChange = if (shouldRefreshTodayChange) freshTodayChange else current.todayChange,
                                sparkline = if (updateSparkline) freshSparkline else current.sparkline,
                                data = if (shouldRefreshTodayChange) {
                                    current.data?.copy(todayChange = freshTodayChange)
                                } else {
                                    current.data
                                },
                            )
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
        sparklineJob?.cancel()
        sparklineJob = null
        mutableState.update {
            it.copy(
                selectedRange = range,
                errorMessage = null,
            )
        }
        detailJob = scope.launch {
            try {
                val cacheVersionBefore = historyRepository.currentPriceCacheVersion()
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
                val canExpand = local.currentTotalUsd.signum() > 0 ||
                    localSparkline.isNotEmpty() ||
                    hasCurve ||
                    withContext(Dispatchers.IO) {
                        historyRepository.hasAnyPrivacyBalanceHistory(privacyUserId, excludeRange = range)
                    }
                if (boundUserId != privacyUserId || state.value.selectedRange != range) return@launch
                if (isScrubbing) {
                    pendingDetailRangeAfterScrub = range
                    return@launch
                }
                if (!canExpand) {
                    sparklineRange = range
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
                sparklineRange = range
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
                val cacheUpdated = updated || historyRepository.currentPriceCacheVersion() != cacheVersionBefore
                if (cacheUpdated || (!hasCurve && local.currentTotalUsd.signum() > 0)) {
                    val fresh = withContext(Dispatchers.IO) {
                        historyRepository.loadLocalPrivacyBalanceDetail(privacyUserId, range)
                    }
                    if (boundUserId != privacyUserId || state.value.selectedRange != range) return@launch
                    if (isScrubbing) {
                        pendingDetailRangeAfterScrub = range
                        return@launch
                    }
                    val freshSparkline = fresh.valuePoints.toSparkline()
                    sparklineRange = range
                    mutableState.update {
                        it.copy(
                            expandable = it.expandable || fresh.currentTotalUsd.signum() > 0 || freshSparkline.isNotEmpty() || fresh.hasRenderableChart(it.chartMode),
                            data = fresh,
                            todayChange = fresh.todayChange,
                            sparkline = freshSparkline,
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

    private fun refreshSparklineForSelectedRange(range: BalanceHistoryRange) {
        val privacyUserId = boundUserId?.takeIf { it.isNotBlank() } ?: return
        sparklineJob?.cancel()
        sparklineJob = scope.launch {
            val fresh = try {
                withContext(Dispatchers.IO) {
                    historyRepository.privacySparkline(privacyUserId, range)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e)
                return@launch
            }
            if (boundUserId != privacyUserId) return@launch
            mutableState.update { current ->
                if (current.selectedRange != range) {
                    current
                } else {
                    sparklineRange = range
                    current.copy(
                        expandable = current.expandable || fresh.isNotEmpty(),
                        sparkline = fresh,
                    )
                }
            }
        }
    }

    private data class SummarySnapshot(
        val todayChange: Pair<Pair<BigDecimal, BigDecimal>?, BigDecimal>,
        val sparkline: List<Float>,
        val needsHistorySync: Boolean,
        val hasAnyHistory: Boolean,
    )
}
