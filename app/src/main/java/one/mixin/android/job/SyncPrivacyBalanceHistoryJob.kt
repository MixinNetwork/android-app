package one.mixin.android.job

import com.birbit.android.jobqueue.Params
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import one.mixin.android.RxBus
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.ServerErrorException
import one.mixin.android.db.web3.vo.OutputAmount
import one.mixin.android.db.web3.vo.PrivacyBalanceHourlyDelta
import one.mixin.android.db.web3.vo.PrivacyBalanceSyncState
import one.mixin.android.event.WalletOperationType
import one.mixin.android.event.WalletRefreshedEvent
import one.mixin.android.repository.BalanceHistoryRange
import one.mixin.android.repository.WalletBalanceHistoryRepository
import one.mixin.android.session.Session
import one.mixin.android.session.buildHashMembers
import one.mixin.android.vo.safe.Output
import one.mixin.android.vo.safe.OutputState
import android.os.SystemClock
import one.mixin.android.vo.safe.Token
import retrofit2.HttpException
import timber.log.Timber
import java.math.BigDecimal
import java.time.Instant

class SyncPrivacyBalanceHistoryJob : BaseJob(
    Params(PRIORITY_BACKGROUND)
        .addTags(TAG)
        .groupBy(GROUP_ID)
        .singleInstanceBy(SINGLE_ID)
        .requireNetwork()
        .persist(),
) {
    companion object {
        private const val serialVersionUID = 1L
        const val TAG = "SyncPrivacyBalanceHistoryJob"
        private const val GROUP_ID = "SyncPrivacyBalanceHistoryJob"
        private const val SINGLE_ID = "SyncPrivacyBalanceHistoryJob"

        const val HOUR_MILLIS = 60 * 60 * 1000L
        const val DAY_MILLIS = 24 * HOUR_MILLIS

        private const val PAGE_LIMIT = 500
        private const val MAX_RATE_LIMIT_RETRIES = 5
        private const val RATE_LIMIT_BASE_DELAY_MS = 1_000L
        private const val TOKEN_FETCH_CHUNK_SIZE = 100
        private const val SQLITE_BIND_CHUNK_SIZE = 500

        internal fun floorToHour(timeMillis: Long): Long =
            Math.floorDiv(timeMillis, HOUR_MILLIS) * HOUR_MILLIS

        internal fun bucketForTime(timeMillis: Long): Long = floorToHour(timeMillis)

        internal fun parseValidTimestamp(raw: String?): Long? {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val millis = runCatching { Instant.parse(trimmed).toEpochMilli() }.getOrNull() ?: return null
            return millis.takeIf { it > 0L }
        }

        internal fun accumulateOutputDeltas(
            outputs: List<Output>,
            lastSequence: Long,
        ): Pair<Map<Pair<String, Long>, BigDecimal>, Set<String>> {
            val deltas = linkedMapOf<Pair<String, Long>, BigDecimal>()
            val touchedKernelAssets = linkedSetOf<String>()

            for (output in outputs) {
                if (output.sequence <= lastSequence) continue
                if (!output.inscriptionHash.isNullOrBlank()) continue
                val amount = output.amount.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: continue
                val createdMs = parseValidTimestamp(output.createdAt) ?: continue
                val createdBucket = bucketForTime(createdMs)

                val spentMs = parseValidTimestamp(output.spentAt)
                val signedMs = parseValidTimestamp(output.signedAt)
                val isSpent = output.state.equals("spent", ignoreCase = true) ||
                    output.state.equals(OutputState.signed.name, ignoreCase = true) ||
                    spentMs != null

                if (isSpent) {
                    val effectiveSpentMs = spentMs
                        ?: signedMs
                        ?: parseValidTimestamp(output.updatedAt)
                        ?: createdMs
                    val spentBucket = bucketForTime(effectiveSpentMs)
                    // Outputs created and spent within the same UTC hour net to zero.
                    if (createdBucket == spentBucket) continue
                    addDelta(deltas, output.asset, createdBucket, amount)
                    addDelta(deltas, output.asset, spentBucket, amount.negate())
                    touchedKernelAssets.add(output.asset)
                } else {
                    addDelta(deltas, output.asset, createdBucket, amount)
                    touchedKernelAssets.add(output.asset)
                }
            }

            deltas.entries.removeAll { it.value.signum() == 0 }
            return deltas to touchedKernelAssets
        }

        internal fun sumOutputAmountsByKernel(outputs: List<OutputAmount>): Map<String, BigDecimal> {
            val totals = linkedMapOf<String, BigDecimal>()
            for (output in outputs) {
                if (output.isCollectible) continue
                val amount = output.amount.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: continue
                totals[output.asset] = (totals[output.asset] ?: BigDecimal.ZERO) + amount
            }
            return totals
        }

        internal fun computeReconcileDiffs(
            allDeltas: List<PrivacyBalanceHourlyDelta>,
            liveBalancesByKernel: Map<String, BigDecimal>,
        ): Map<String, BigDecimal> {
            val recordedSums = linkedMapOf<String, BigDecimal>()
            for (delta in allDeltas) {
                val amount = delta.deltaAmount.toBigDecimalOrNull() ?: continue
                recordedSums[delta.kernelAssetId] = (recordedSums[delta.kernelAssetId] ?: BigDecimal.ZERO) + amount
            }
            val diffs = linkedMapOf<String, BigDecimal>()
            val allAssets = linkedSetOf<String>()
            allAssets.addAll(recordedSums.keys)
            allAssets.addAll(liveBalancesByKernel.keys)
            for (kernelAssetId in allAssets) {
                val liveBalance = liveBalancesByKernel[kernelAssetId] ?: BigDecimal.ZERO
                val recorded = recordedSums[kernelAssetId] ?: BigDecimal.ZERO
                val diff = liveBalance - recorded
                if (diff.signum() != 0) {
                    diffs[kernelAssetId] = diff
                }
            }
            return diffs
        }

        private fun addDelta(
            deltas: MutableMap<Pair<String, Long>, BigDecimal>,
            kernelAssetId: String,
            bucketHour: Long,
            amount: BigDecimal,
        ) {
            val key = kernelAssetId to bucketHour
            deltas[key] = (deltas[key] ?: BigDecimal.ZERO) + amount
        }
    }

    override fun onRun() = runBlocking {
        val userId = Session.getAccountId()?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val startElapsedMs = SystemClock.elapsedRealtime()
        val now = System.currentTimeMillis()
        val currentHour = floorToHour(now)
        var existing = privacyBalanceHistoryDao.getSyncState(userId)
        // Reset earlier 1-year windowed dev state so full UTXO history is backfilled.
        if (existing != null && existing.anchorHour > 0L) {
            privacyBalanceHistoryDao.clearAll()
            existing = null
        }
        val wasAlreadyCompleted = existing?.completed == true
        var state = existing ?: PrivacyBalanceSyncState(
            userId = userId,
            lastSequence = -1L,
            anchorHour = 0L,
            syncedToHour = 0L,
            lastPrunedAt = 0L,
            completed = false,
        )
        val mode = if (wasAlreadyCompleted) "incremental" else "init"
        Timber.i("$TAG start mode=$mode startSequence=${state.lastSequence}")

        val members = buildHashMembers(listOf(userId))
        val touchedKernelAssets = linkedSetOf<String>()
        var changed = false
        var pages = 0
        var totalRawOutputs = 0
        var totalInscriptionOutputs = 0
        var totalPageDeltas = 0

        while (true) {
            val offset = if (state.lastSequence < 0L) 0L else state.lastSequence
            val rawOutputs = fetchOutputsPage(members, offset)
            pages++
            totalRawOutputs += rawOutputs.size
            totalInscriptionOutputs += rawOutputs.count { it.sequence > state.lastSequence && !it.inscriptionHash.isNullOrBlank() }
            if (rawOutputs.isEmpty()) {
                if (!state.completed || state.syncedToHour < currentHour) {
                    state = state.copy(syncedToHour = currentHour, completed = true)
                    privacyBalanceHistoryDao.upsertSyncState(state)
                    if (!wasAlreadyCompleted) {
                        changed = true
                    }
                }
                break
            }

            val pageMaxSequence = rawOutputs.maxOf { it.sequence }
            val (pageDeltas, pageAssets) = accumulateOutputDeltas(
                outputs = rawOutputs,
                lastSequence = state.lastSequence,
            )
            touchedKernelAssets.addAll(pageAssets)
            totalPageDeltas += pageDeltas.size

            val reachedEnd = rawOutputs.size < PAGE_LIMIT || pageMaxSequence <= state.lastSequence
            val nextLastSequence = maxOf(state.lastSequence, pageMaxSequence)
            state = state.copy(
                lastSequence = nextLastSequence,
                syncedToHour = if (reachedEnd) currentHour else state.syncedToHour,
                completed = state.completed || reachedEnd,
            )
            privacyBalanceHistoryDao.applyPageDeltas(pageDeltas, state)
            if (pageDeltas.isNotEmpty() || (!wasAlreadyCompleted && state.completed)) {
                changed = true
            }
            if (pages % 10 == 0) {
                Timber.i(
                    "$TAG progress mode=$mode pages=$pages outputs=$totalRawOutputs lastSequence=${state.lastSequence} elapsedMs=${SystemClock.elapsedRealtime() - startElapsedMs}",
                )
            }
            if (reachedEnd) break
        }
        val pagingElapsedMs = SystemClock.elapsedRealtime() - startElapsedMs

        val allDeltas = if (state.completed) privacyBalanceHistoryDao.allDeltas() else emptyList()
        if (state.completed) {
            for (delta in allDeltas) {
                touchedKernelAssets.add(delta.kernelAssetId)
            }
        }
        val resolvedTokens = if (touchedKernelAssets.isNotEmpty()) {
            resolveMissingTokens(touchedKernelAssets)
        } else {
            0
        }

        // Subsequent runs reconcile spends of previously synced fungible UTXOs against local unspent outputs.
        var reconcileDiffCount = 0
        val localLatestSequence = outputDao.findLatestOutputSequence()
        if (wasAlreadyCompleted && localLatestSequence != null && localLatestSequence >= state.lastSequence) {
            val liveBalances = sumOutputAmountsByKernel(outputDao.findUnspentOutputAmounts())
            val diffs = computeReconcileDiffs(allDeltas, liveBalances)
            reconcileDiffCount = diffs.size
            privacyBalanceHistoryDao.applyReconcileDeltas(diffs, currentHour, userId)
            if (diffs.isNotEmpty()) {
                changed = true
            }
            state = state.copy(syncedToHour = currentHour)
        }

        if (state.completed) {
            val repository = walletBalanceHistoryRepositoryProvider.get()
            for (range in WalletBalanceHistoryRepository.PRE_SYNC_RANGES) {
                val pricesUpdated = try {
                    repository.syncMissingPrivacyPricesIfNeeded(userId, range, forceRefresh = false)
                } catch (e: Exception) {
                    Timber.w(e, "$TAG failed to pre-sync ${range.label} privacy balance prices")
                    false
                }
                if (pricesUpdated) {
                    changed = true
                    if (range == BalanceHistoryRange.W1 || range == BalanceHistoryRange.D1) {
                        RxBus.publish(WalletRefreshedEvent("", WalletOperationType.OTHER))
                    }
                }
            }
        }
        val totalElapsedMs = SystemClock.elapsedRealtime() - startElapsedMs
        Timber.i(
            "$TAG done mode=$mode pages=$pages outputs=$totalRawOutputs inscriptions=$totalInscriptionOutputs pageDeltas=$totalPageDeltas storedDeltas=${allDeltas.size} assets=${touchedKernelAssets.size} resolvedTokens=$resolvedTokens reconcileDiffs=$reconcileDiffCount lastSequence=${state.lastSequence} pagingMs=$pagingElapsedMs totalMs=$totalElapsedMs",
        )
        if (changed) {
            RxBus.publish(WalletRefreshedEvent("", WalletOperationType.OTHER))
        }
    }

    private suspend fun fetchOutputsPage(members: String, offset: Long): List<Output> {
        var attempt = 0
        while (true) {
            try {
                val resp: MixinResponse<List<Output>> =
                    utxoService.getOutputs(members, 1, offset, PAGE_LIMIT, state = null)
                if (resp.isSuccess) {
                    return resp.data.orEmpty()
                }
                if (resp.errorCode == 429 && attempt < MAX_RATE_LIMIT_RETRIES) {
                    delay(RATE_LIMIT_BASE_DELAY_MS shl attempt)
                    attempt++
                    continue
                }
                Timber.w("$TAG getOutputs failed: code=${resp.errorCode} desc=${resp.errorDescription}")
                throw ServerErrorException(resp.errorCode)
            } catch (e: HttpException) {
                if (e.code() == 429 && attempt < MAX_RATE_LIMIT_RETRIES) {
                    delay(RATE_LIMIT_BASE_DELAY_MS shl attempt)
                    attempt++
                    continue
                }
                throw ServerErrorException(e.code())
            }
        }
    }

    private suspend fun resolveMissingTokens(kernelAssetIds: Set<String>): Int {
        val existing = mutableSetOf<String>()
        for (chunk in kernelAssetIds.chunked(SQLITE_BIND_CHUNK_SIZE)) {
            existing.addAll(tokenDao.findExistByKernelAssetId(chunk))
        }
        val missing = kernelAssetIds.filter { it !in existing }
        if (missing.isEmpty()) return 0

        val fetched = mutableListOf<Token>()
        for (chunk in missing.chunked(TOKEN_FETCH_CHUNK_SIZE)) {
            try {
                val resp = tokenService.fetchTokenSuspend(chunk)
                if (resp.isSuccess) {
                    resp.data?.let(fetched::addAll)
                }
            } catch (e: Exception) {
                Timber.w(e, "$TAG failed to resolve tokens for ${chunk.size} kernelAssetIds")
            }
        }
        if (fetched.isNotEmpty()) {
            tokenDao.insertIgnoreList(fetched)
        }
        return fetched.size
    }
}
