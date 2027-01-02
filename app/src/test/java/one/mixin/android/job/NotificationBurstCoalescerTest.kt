package one.mixin.android.job

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals

class NotificationBurstCoalescerTest {
    @Test
    fun idleDispatchesImmediatelyAndBurstCoalescesForceAndSilentFlags() = runBlocking {
        val fakeClock = AtomicLong(1000L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coalescer = NotificationBurstCoalescer(windowMs = 100L, dispatcher = Dispatchers.Default, clock = { fakeClock.get() })
        val dispatched = CopyOnWriteArrayList<Triple<String, Boolean, Boolean>>()

        try {
            // 1. Idle message dispatches immediately
            val first = coalescer.submit(scope, "conv-1", force = false, isSilent = false) { f, s ->
                dispatched.add(Triple("m1", f, s))
            }
            first.join()
            assertEquals(listOf(Triple("m1", false, false)), dispatched)

            // 2. Burst within 100ms: non-silent mention followed by silent normal message
            fakeClock.addAndGet(20L)
            coalescer.submit(scope, "conv-1", force = true, isSilent = false) { f, s ->
                dispatched.add(Triple("m2", f, s))
            }
            fakeClock.addAndGet(20L)
            val last = coalescer.submit(scope, "conv-1", force = false, isSilent = true) { f, s ->
                dispatched.add(Triple("m3", f, s))
            }
            last.join()

            assertEquals(2, dispatched.size)
            assertEquals(Triple("m3", true, false), dispatched[1], "Must preserve force=true (OR) and isSilent=false (AND)")
        } finally {
            coalescer.clear()
            scope.cancel()
        }
    }

    @Test
    fun clearCancelsPendingBurstAndResetsWindow() = runBlocking {
        val fakeClock = AtomicLong(1000L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coalescer = NotificationBurstCoalescer(windowMs = 500L, dispatcher = Dispatchers.Default, clock = { fakeClock.get() })
        val dispatched = CopyOnWriteArrayList<String>()

        try {
            val first = coalescer.submit(scope, "conv-1", force = false, isSilent = false) { _, _ ->
                dispatched.add("m1")
            }
            first.join()

            // Enqueue burst item (scheduled 500ms later), then clear (logout)
            fakeClock.addAndGet(10L)
            val pending = coalescer.submit(scope, "conv-1", force = false, isSilent = false) { _, _ ->
                dispatched.add("m2-stale")
            }
            coalescer.clear()
            pending.join()

            // After clear, a new notification dispatches immediately even with same clock
            val afterClear = coalescer.submit(scope, "conv-1", force = false, isSilent = false) { _, _ ->
                dispatched.add("m3-fresh")
            }
            afterClear.join()

            assertEquals(listOf("m1", "m3-fresh"), dispatched)
        } finally {
            coalescer.clear()
            scope.cancel()
        }
    }
}
