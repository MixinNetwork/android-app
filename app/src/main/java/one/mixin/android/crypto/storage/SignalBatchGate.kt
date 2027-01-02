package one.mixin.android.crypto.storage

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Coordinates exclusive batch write-back ownership vs concurrent non-batch Signal callers.
 *
 * Lock hierarchy (strictly enforced to prevent deadlock with libsignal internal locks):
 *   1. SignalBatchGate (outer)
 *   2. libsignal SessionCipher.SESSION_LOCK / GroupCipher.LOCK (middle)
 *   3. SignalDatabase SQLite transaction (inner)
 *
 * Guarantees:
 * - While a receive batch is active on [batchOwnerThread], non-batch threads block before entering
 *   libsignal or Signal stores, so they never observe uncommitted ratchet state before MixinDatabase commits.
 * - [beginBatch] waits until all active non-batch Signal operations finish, and [withBatchOwnerLock]
 *   serializes flush (snapshot + SignalDatabase tx + clear) atomically with respect to all other threads.
 */
class SignalBatchGate {
    private val lock = ReentrantLock()
    private val condition = lock.newCondition()

    private var batchOwnerThread: Thread? = null
    private var activeNonBatchOps: Int = 0

    fun beginBatch(onEnterLocked: () -> Unit = {}) {
        val current = Thread.currentThread()
        lock.withLock {
            if (batchOwnerThread === current) {
                onEnterLocked()
                return
            }
            while (batchOwnerThread != null || activeNonBatchOps > 0) {
                condition.awaitUninterruptibly()
            }
            batchOwnerThread = current
            onEnterLocked()
        }
    }

    fun endBatch(onExitLocked: () -> Unit = {}) {
        val current = Thread.currentThread()
        lock.withLock {
            if (batchOwnerThread !== current) {
                return
            }
            onExitLocked()
            batchOwnerThread = null
            condition.signalAll()
        }
    }

    fun resetBatchCaches(onResetLocked: () -> Unit) {
        lock.withLock {
            onResetLocked()
        }
    }

    fun <T> withBatchOwnerLock(block: () -> T): T =
        lock.withLock {
            block()
        }

    fun <T> withExclusiveAccess(block: () -> T): T {
        val current = Thread.currentThread()
        var enteredAsNonBatch = false
        lock.withLock {
            if (batchOwnerThread !== current) {
                while (batchOwnerThread != null) {
                    condition.awaitUninterruptibly()
                }
                activeNonBatchOps++
                enteredAsNonBatch = true
            }
        }
        return try {
            block()
        } finally {
            if (enteredAsNonBatch) {
                lock.withLock {
                    activeNonBatchOps--
                    if (activeNonBatchOps == 0) {
                        condition.signalAll()
                    }
                }
            }
        }
    }

    fun <T> withStoreAccess(block: (isBatchOwner: Boolean) -> T): T {
        val current = Thread.currentThread()
        return lock.withLock {
            if (batchOwnerThread === current) {
                block(true)
            } else {
                while (batchOwnerThread != null) {
                    condition.awaitUninterruptibly()
                }
                block(false)
            }
        }
    }
}
