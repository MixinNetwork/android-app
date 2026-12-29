package one.mixin.android.job

import android.os.SystemClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class NotificationBurstCoalescer(
    private val windowMs: Long,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val lock = Any()
    private val pendingJobs = HashMap<String, Job>()
    private val pendingForceFlags = HashMap<String, Boolean>()
    private val pendingSilentFlags = HashMap<String, Boolean>()
    private val lastDispatchedElapsedMs = HashMap<String, Long>()

    fun submit(
        scope: CoroutineScope,
        conversationId: String,
        force: Boolean,
        isSilent: Boolean,
        dispatch: suspend (effectiveForce: Boolean, effectiveSilent: Boolean) -> Unit,
    ): Job {
        val now = clock()
        synchronized(lock) {
            val previousJob = pendingJobs.remove(conversationId)
            val previousForce = pendingForceFlags.remove(conversationId) ?: false
            val previousSilent = pendingSilentFlags.remove(conversationId)
            val effectiveForce = force || previousForce
            val effectiveSilent = if (previousSilent != null) isSilent && previousSilent else isSilent
            val lastSent = lastDispatchedElapsedMs[conversationId]
            val isBurst =
                (previousJob?.isActive == true) ||
                    (lastSent != null && now - lastSent in 0 until windowMs)

            if (isBurst) {
                previousJob?.cancel()
                pendingForceFlags[conversationId] = effectiveForce
                pendingSilentFlags[conversationId] = effectiveSilent
                lateinit var delayedJob: Job
                delayedJob =
                    scope.launch(dispatcher) {
                        delay(windowMs)
                        val state =
                            synchronized(lock) {
                                if (!coroutineContext.isActive || pendingJobs[conversationId] !== delayedJob) {
                                    return@synchronized null
                                }
                                pendingJobs.remove(conversationId)
                                val dispatchForce = pendingForceFlags.remove(conversationId) ?: effectiveForce
                                val dispatchSilent = pendingSilentFlags.remove(conversationId) ?: effectiveSilent
                                lastDispatchedElapsedMs[conversationId] = clock()
                                dispatchForce to dispatchSilent
                            } ?: return@launch
                        dispatch(state.first, state.second)
                    }
                pendingJobs[conversationId] = delayedJob
                return delayedJob
            }

            lastDispatchedElapsedMs[conversationId] = now
            return scope.launch(dispatcher) {
                dispatch(effectiveForce, effectiveSilent)
            }
        }
    }

    fun clear() {
        val jobsToCancel =
            synchronized(lock) {
                val copy = ArrayList(pendingJobs.values)
                pendingJobs.clear()
                pendingForceFlags.clear()
                pendingSilentFlags.clear()
                lastDispatchedElapsedMs.clear()
                copy
            }
        jobsToCancel.forEach { it.cancel() }
    }
}
