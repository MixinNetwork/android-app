package one.mixin.android.repository

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

class MarketFavoriteSyncGuard {
    private val mutex = Mutex()
    private val mutationGeneration = AtomicLong(0L)

    fun captureSnapshotToken(): Long = mutationGeneration.get()

    fun invalidate(): Long = mutationGeneration.incrementAndGet()

    suspend fun <T> commitLocalMutation(block: suspend () -> T): T =
        mutex.withLock {
            mutationGeneration.incrementAndGet()
            block()
        }

    suspend fun reconcileSnapshot(
        snapshotToken: Long,
        applySnapshot: suspend () -> Unit,
    ): Boolean =
        mutex.withLock {
            if (mutationGeneration.get() != snapshotToken) {
                return@withLock false
            }
            applySnapshot()
            true
        }

    companion object {
        private val defaultGuard = MarketFavoriteSyncGuard()

        fun captureSnapshotToken(): Long = defaultGuard.captureSnapshotToken()

        fun invalidate(): Long = defaultGuard.invalidate()

        suspend fun <T> commitLocalMutation(block: suspend () -> T): T = defaultGuard.commitLocalMutation(block)

        suspend fun reconcileSnapshot(
            snapshotToken: Long,
            applySnapshot: suspend () -> Unit,
        ): Boolean = defaultGuard.reconcileSnapshot(snapshotToken, applySnapshot)
    }
}
