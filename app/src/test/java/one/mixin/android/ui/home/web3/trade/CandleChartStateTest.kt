package one.mixin.android.ui.home.web3.trade

import androidx.compose.animation.core.exponentialDecay
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.createCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

class CandleChartStateTest {
    @Test
    fun selectionTracksFingerHeightAndOnlyReportsCandleChanges() {
        val state = CandleChartState()
        state.updateCandles(candles(0..29))

        assertTrue(state.select(state.xOf(15.2f), 40f))
        assertFalse(state.select(state.xOf(15.8f), 85f))
        assertEquals(15, state.selectedIndex)
        assertEquals(85f, state.selectedY)
        assertTrue(state.select(state.xOf(16.5f)))
        assertEquals(16, state.selectedIndex)
        assertEquals(85f, state.selectedY)

        state.clearSelection()
        assertNull(state.selectedIndex)
        assertNull(state.selectedY)
    }

    @Test
    fun missingOrNonFiniteHeightKeepsTheCandleAndClearsTheHeight() {
        val state = CandleChartState()
        state.updateCandles(candles(0..29))
        val x = state.xOf(15.5f)

        for (invalidY in listOf(null, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            state.select(x, 40f)
            assertFalse(state.select(x, invalidY))
            assertEquals(15, state.selectedIndex)
            assertNull(state.selectedY)
        }
    }

    @Test
    fun selectionFollowsTimestampWhenWindowSlides() {
        val state = CandleChartState()
        state.updateCandles(candles(0..99))
        state.scrollByPx(1f)
        state.select(state.xOf(50.5f), 68f)

        state.updateCandles(candles(1..100))

        assertEquals(49, state.selectedIndex)
        assertEquals(50L, state.candles[state.selectedIndex!!].timestamp)
        assertEquals(68f, state.selectedY)
    }

    @Test
    fun selectionClearsWhenSelectedCandleDisappears() {
        val state = CandleChartState()
        state.updateCandles(candles(0..29))
        state.select(state.xOf(0.5f), 80f)

        state.updateCandles(candles(1..30))

        assertNull(state.selectedIndex)
        assertNull(state.selectedY)
    }

    @Test
    fun selectionSurvivesPriceRefresh() {
        val state = CandleChartState()
        state.updateCandles(candles(0..29), "1h")
        state.select(state.xOf(29.5f), 55f)
        val updated = state.candles.dropLast(1) + state.candles.last().copy(close = 2.0)

        state.updateCandles(updated, "1h")

        assertEquals(29, state.selectedIndex)
        assertEquals(2.0, state.candles[state.selectedIndex!!].close, 0.0)
        assertEquals(55f, state.selectedY)
    }

    @Test
    fun timeFrameChangeClearsSelectionEvenWhenTimestampSurvives() {
        val state = CandleChartState()
        val candles = candles(0..29)
        state.updateCandles(candles, "1h")
        state.select(state.xOf(15.5f), 45f)

        state.updateCandles(candles, "4h")

        assertNull(state.selectedIndex)
        assertNull(state.selectedY)
    }

    @Test
    fun emptyCandlesClearSelectionAndCannotBeSelected() {
        val state = CandleChartState()
        state.updateCandles(candles(0..29))
        state.select(state.xOf(15.5f), 70f)

        state.updateCandles(emptyList())

        assertNull(state.selectedIndex)
        assertNull(state.selectedY)
        assertFalse(state.select(10f, 55f))
        assertNull(state.selectedY)
    }

    @Test
    fun zoomInCrossesThresholdAndMapsVisibleCountToFinerTimeFrame() {
        val state = CandleChartState().apply {
            plotWidthPx = 300f
            updateCandles(timedCandles(count = 120, stepSeconds = 4 * 3600L), "4h")
        }
        var requestedDelta = 0
        val switched = state.zoomWithTimeFrame(
            factor = 2.5f,
            anchorX = 150f,
            uptimeMillis = 1000L,
            onTimeFrameStep = { delta ->
                requestedDelta = delta
                true
            },
        )

        assertEquals(-1, switched)
        assertEquals(-1, requestedDelta)

        // Switch to 1h candles: visible duration (~12 * 4h = 48h) maps to ~48 1h candles.
        state.updateCandles(timedCandles(count = 200, stepSeconds = 3600L), "1h")
        assertEquals("1h", state.timeFrame)
        assertTrue(state.visibleCount >= ZOOM_IN_SWITCH_THRESHOLD + 4f)
        assertEquals(48f, state.visibleCount, 1f)
    }

    @Test
    fun zoomOutCrossesThresholdAndRespectsCooldown() {
        val state = CandleChartState().apply {
            plotWidthPx = 300f
            updateCandles(timedCandles(count = 150, stepSeconds = 3600L), "1h")
        }
        val firstSwitch = state.zoomWithTimeFrame(
            factor = 0.25f,
            anchorX = 150f,
            uptimeMillis = 1000L,
            onTimeFrameStep = { delta -> delta == 1 },
        )
        assertEquals(1, firstSwitch)

        // Within cooldown, another zoom past threshold must not trigger a second switch.
        state.updateCandles(timedCandles(count = 150, stepSeconds = 4 * 3600L), "4h")
        val secondSwitch = state.zoomWithTimeFrame(
            factor = 0.2f,
            anchorX = 150f,
            uptimeMillis = 1000L + TIMEFRAME_SWITCH_COOLDOWN_MS - 10L,
            onTimeFrameStep = { true },
        )
        assertEquals(0, secondSwitch)
    }

    @Test
    fun timeFrameSwitchPreservesAnchorTimestampWhenNotFollowingLatest() {
        val baseSeconds = 1_700_000_000L
        val state = CandleChartState().apply {
            plotWidthPx = 300f
            updateCandles(timedCandles(count = 100, stepSeconds = 4 * 3600L, startSeconds = baseSeconds), "4h")
        }
        // Scroll away from latest so followLatest becomes false.
        state.scrollByPx(200f)
        val anchorX = 150f
        val anchorIdxBefore = state.indexAt(anchorX)!!
        val anchorTsBefore = state.candles[anchorIdxBefore].timestamp

        val switched = state.zoomWithTimeFrame(
            factor = 2.5f,
            anchorX = anchorX,
            uptimeMillis = 1000L,
            onTimeFrameStep = { true },
        )
        assertEquals(-1, switched)

        state.updateCandles(timedCandles(count = 400, stepSeconds = 3600L, startSeconds = baseSeconds), "1h")
        val anchorIdxAfter = state.indexAt(anchorX)!!
        val anchorTsAfter = state.candles[anchorIdxAfter].timestamp
        assertTrue(abs(anchorTsAfter - anchorTsBefore) <= 4 * 3600L)
    }

    @Test
    fun rollingNumberHelpersParseAndLocateChangedSuffix() {
        assertEquals(BigDecimal("3481.60"), parseRollingNumber("$3,481.60"))
        assertEquals(BigDecimal("-1.77"), parseRollingNumber("-1.77%"))
        assertNull(parseRollingNumber("--"))
        assertEquals(8, findChangedSuffixStart("$3,481.60", "$3,481.68"))
        assertEquals(7, findChangedSuffixStart("$3,481.60", "$3,481.48"))
        assertEquals(9, findChangedSuffixStart("$3,481.60", "$3,481.60"))
    }

    @Test
    fun nicePriceStepAndTicksProduceCleanAxisIntervals() {
        assertEquals(100.0, nicePriceStep(350.0, 4), 1e-6)
        assertEquals(20.0, nicePriceStep(90.0, 4), 1e-6)
        assertEquals(listOf(3400.0, 3420.0, 3440.0, 3460.0, 3480.0), nicePriceTicks(3395.0, 3490.0, 20.0))
    }

    @Test
    fun priceAtYMapsPlotHeightToPriceAndClampsAtBothEdges() {
        fun price(y: Float) = priceAtY(y, 20f, 110f, 2.5, 11.5)

        assertEquals(11.5, price(20f), 0.0)
        assertEquals(2.5, price(110f), 0.0)
        assertEquals(7.0, price(65f), 0.0)
        assertEquals(8.5, price(50f), 1e-12)
        assertEquals(11.5, price(-10f), 0.0)
        assertEquals(2.5, price(200f), 0.0)
    }

    @Test
    fun priceAtYReturnsMinPriceForDegenerateRanges() {
        assertEquals(2.5, priceAtY(30f, 40f, 40f, 2.5, 11.5), 0.0)
        assertEquals(2.5, priceAtY(30f, 40f, 20f, 2.5, 11.5), 0.0)
        assertEquals(2.5, priceAtY(30f, 20f, 40f, 2.5, 2.5), 0.0)
        assertEquals(2.5, priceAtY(30f, 20f, 40f, 2.5, 1.5), 0.0)
    }

    private fun timedCandles(
        count: Int,
        stepSeconds: Long,
        startSeconds: Long = 1_700_000_000L,
    ): List<ChartCandle> = List(count) { i ->
        ChartCandle(
            timestamp = startSeconds + i * stepSeconds,
            open = 100.0,
            high = 105.0,
            low = 95.0,
            close = 102.0,
        )
    }

    @Test
    fun longPressTriggersAfterScrollEvenWithHighFrequencyMicroMoves() = runBlocking(BroadcastFrameClock()) {
        val state = CandleChartState().apply {
            plotWidthPx = 300f
            updateCandles(candles(0..99))
        }
        val pointerScope = FakePointerInputScope()
        var longPressCount = 0
        var selectionMoveCount = 0
        val gestureJob = launch(start = CoroutineStart.UNDISPATCHED) {
            pointerScope.detectChartGestures(
                state = state,
                scope = this,
                decay = exponentialDecay(),
                onLongPress = { longPressCount++ },
                onSelectionMove = { selectionMoveCount++ },
            )
        }

        // Scroll the chart horizontally first and start a fling.
        pointerScope.send(down(id = 1L, uptimeMillis = 0L, x = 150f))
        pointerScope.advanceTimeBy(16L)
        pointerScope.send(move(id = 1L, uptimeMillis = 16L, previousX = 150f, x = 190f))
        pointerScope.advanceTimeBy(16L)
        pointerScope.send(move(id = 1L, uptimeMillis = 32L, previousX = 190f, x = 230f))
        pointerScope.advanceTimeBy(16L)
        pointerScope.send(up(id = 1L, uptimeMillis = 48L, previousX = 230f, x = 230f))
        assertTrue(state.isScrolling)

        // Press down to stop the fling and emit 4ms sub-slop micro-moves
        // (faster than Compose's 8ms timeout micro-delay floor).
        pointerScope.advanceTimeBy(52L)
        var now = 100L
        var x = 150f
        pointerScope.send(down(id = 2L, uptimeMillis = now, x = x))
        assertFalse(state.isScrolling)
        repeat(80) { step ->
            pointerScope.advanceTimeBy(4L)
            now += 4L
            val nextX = if (step % 2 == 0) 150.5f else 150f
            pointerScope.send(move(id = 2L, uptimeMillis = now, previousX = x, x = nextX))
            x = nextX
        }

        assertEquals(1, longPressCount)
        assertNotNull(state.selectedIndex)

        // Scrub to another candle and release.
        pointerScope.advanceTimeBy(16L)
        now += 16L
        pointerScope.send(move(id = 2L, uptimeMillis = now, previousX = x, x = 90f))
        assertEquals(1, selectionMoveCount)

        pointerScope.advanceTimeBy(16L)
        now += 16L
        pointerScope.send(up(id = 2L, uptimeMillis = now, previousX = 90f, x = 90f))
        assertNull(state.selectedIndex)
        assertNull(state.selectedY)

        gestureJob.cancelAndJoin()
    }

    @Test
    fun longPressTracksVerticalDragsWithoutMoveHapticsUntilCancel() = runBlocking(BroadcastFrameClock()) {
        val state = CandleChartState().apply {
            plotWidthPx = 300f
            updateCandles(candles(0..99))
        }
        val pointerScope = FakePointerInputScope()
        var longPressCount = 0
        var selectionMoveCount = 0
        val gestureJob = launch(start = CoroutineStart.UNDISPATCHED) {
            pointerScope.detectChartGestures(
                state = state,
                scope = this,
                decay = exponentialDecay(),
                onLongPress = { longPressCount++ },
                onSelectionMove = { selectionMoveCount++ },
            )
        }

        pointerScope.send(down(id = 1L, uptimeMillis = 0L, x = 150f, y = 35f))
        pointerScope.advanceTimeBy(310L)

        assertEquals(1, longPressCount)
        val selectedIndex = state.selectedIndex
        assertNotNull(selectedIndex)
        assertEquals(35f, state.selectedY)

        pointerScope.advanceTimeBy(100L)
        pointerScope.send(move(id = 1L, uptimeMillis = 410L, previousX = 150f, x = 150f, y = 95f, previousY = 35f))
        assertEquals(selectedIndex, state.selectedIndex)
        assertEquals(95f, state.selectedY)
        pointerScope.advanceTimeBy(60L)
        pointerScope.send(move(id = 1L, uptimeMillis = 470L, previousX = 150f, x = 150f, y = 25f, previousY = 95f))
        assertEquals(selectedIndex, state.selectedIndex)
        assertEquals(25f, state.selectedY)
        assertEquals(0, selectionMoveCount)

        gestureJob.cancelAndJoin()
        assertNull(state.selectedIndex)
        assertNull(state.selectedY)
        assertFalse(state.isScrolling)
    }

    @Test
    fun edgeScrollSelectsOlderCandlesAtTheLastFingerHeight() = runBlocking {
        val state = CandleChartState().apply {
            plotWidthPx = 300f
            updateCandles(candles(0..99))
        }
        val frames = BroadcastFrameClock()
        val pointerScope = FakePointerInputScope()
        var selectionMoves = 0
        val gestureJob = launch(frames, start = CoroutineStart.UNDISPATCHED) {
            pointerScope.detectChartGestures(
                state = state,
                scope = this,
                decay = exponentialDecay(),
                onLongPress = {},
                onSelectionMove = { selectionMoves++ },
            )
        }

        val x = 5f
        pointerScope.send(down(id = 1L, uptimeMillis = 0L, x = x, y = 35f))
        pointerScope.advanceTimeBy(100L)
        pointerScope.send(move(id = 1L, uptimeMillis = 100L, previousX = x, x = x, previousY = 35f, y = 43f))
        pointerScope.advanceTimeBy(100L)
        val firstIndex = requireNotNull(state.selectedIndex)
        assertEquals(43f, state.selectedY)
        pointerScope.advanceTimeBy(100L)
        pointerScope.send(move(id = 1L, uptimeMillis = 300L, previousX = x, x = x, previousY = 43f, y = 95f))
        assertEquals(0, selectionMoves)

        frames.sendFrame(300_000_000L)
        yield()
        frames.sendFrame(400_000_000L)
        yield()
        assertTrue(requireNotNull(state.selectedIndex) < firstIndex)
        assertEquals(95f, state.selectedY)
        assertEquals(1, selectionMoves)

        // A refresh removes the selected candle while the finger stays at the edge.
        state.updateCandles(candles(100..199))
        assertNull(state.selectedY)
        frames.sendFrame(500_000_000L)
        yield()
        assertEquals(state.indexAt(x), state.selectedIndex)
        assertEquals(95f, state.selectedY)

        gestureJob.cancelAndJoin()
    }

    private fun candles(indices: IntRange) = indices.map {
        ChartCandle(it.toLong(), 1.0, 2.0, 0.5, 1.0)
    }

    private fun down(id: Long, uptimeMillis: Long, x: Float, y: Float = 50f): PointerEvent =
        PointerEvent(
            listOf(
                PointerInputChange(
                    id = PointerId(id),
                    uptimeMillis = uptimeMillis,
                    position = Offset(x, y),
                    pressed = true,
                    pressure = 1f,
                    previousUptimeMillis = uptimeMillis,
                    previousPosition = Offset(x, y),
                    previousPressed = false,
                    isInitiallyConsumed = false,
                    type = PointerType.Touch,
                ),
            ),
        )

    private fun move(
        id: Long,
        uptimeMillis: Long,
        previousX: Float,
        x: Float,
        y: Float = 50f,
        previousY: Float = y,
    ): PointerEvent =
        PointerEvent(
            listOf(
                PointerInputChange(
                    id = PointerId(id),
                    uptimeMillis = uptimeMillis,
                    position = Offset(x, y),
                    pressed = true,
                    pressure = 1f,
                    previousUptimeMillis = uptimeMillis - 4L,
                    previousPosition = Offset(previousX, previousY),
                    previousPressed = true,
                    isInitiallyConsumed = false,
                    type = PointerType.Touch,
                ),
            ),
        )

    private fun up(id: Long, uptimeMillis: Long, previousX: Float, x: Float, y: Float = 50f): PointerEvent =
        PointerEvent(
            listOf(
                PointerInputChange(
                    id = PointerId(id),
                    uptimeMillis = uptimeMillis,
                    position = Offset(x, y),
                    pressed = false,
                    pressure = 0f,
                    previousUptimeMillis = uptimeMillis - 4L,
                    previousPosition = Offset(previousX, y),
                    previousPressed = true,
                    isInitiallyConsumed = false,
                    type = PointerType.Touch,
                ),
            ),
        )

    private class FakePointerInputScope : PointerInputScope {
        override val density: Float = 1f
        override val fontScale: Float = 1f
        override val size: IntSize = IntSize(360, 180)
        override val viewConfiguration: ViewConfiguration = object : ViewConfiguration {
            override val longPressTimeoutMillis: Long = 400L
            override val doubleTapTimeoutMillis: Long = 300L
            override val doubleTapMinTimeMillis: Long = 40L
            override val touchSlop: Float = 24f
        }

        private class ScheduledTimeout(val fireAtMillis: Long, val onFire: () -> Unit)
        private class FakeTimeoutException : CancellationException("PointerEventTimeout")

        private var currentTimeMillis: Long = 0L
        private var latestEvent: PointerEvent = PointerEvent(emptyList())
        private var awaiter: CancellableContinuation<PointerEvent>? = null
        private val timeouts = mutableListOf<ScheduledTimeout>()

        suspend fun send(event: PointerEvent) {
            latestEvent = event
            awaiter?.let { continuation ->
                awaiter = null
                continuation.resume(event)
            }
            yield()
        }

        suspend fun advanceTimeBy(deltaMillis: Long) {
            currentTimeMillis += deltaMillis
            val due = timeouts.filter { it.fireAtMillis <= currentTimeMillis }
            timeouts.removeAll(due)
            due.forEach { it.onFire() }
            yield()
        }

        override suspend fun <R> awaitPointerEventScope(block: suspend AwaitPointerEventScope.() -> R): R =
            suspendCancellableCoroutine { completion ->
                val scope = object : AwaitPointerEventScope, Continuation<R> {
                    override val context: CoroutineContext = EmptyCoroutineContext
                    override val density: Float = this@FakePointerInputScope.density
                    override val fontScale: Float = this@FakePointerInputScope.fontScale
                    override val size: IntSize = this@FakePointerInputScope.size
                    override val currentEvent: PointerEvent get() = latestEvent
                    override val viewConfiguration: ViewConfiguration = this@FakePointerInputScope.viewConfiguration

                    override fun resumeWith(result: Result<R>) {
                        completion.resumeWith(result)
                    }

                    override suspend fun awaitPointerEvent(pass: PointerEventPass): PointerEvent =
                        suspendCancellableCoroutine { continuation ->
                            awaiter = continuation
                            continuation.invokeOnCancellation {
                                if (awaiter === continuation) awaiter = null
                            }
                        }

                    // Mirrors Compose's SuspendingPointerInputFilter.withTimeout 8ms micro-delay floor.
                    override suspend fun <T> withTimeoutOrNull(
                        timeMillis: Long,
                        block: suspend AwaitPointerEventScope.() -> T,
                    ): T? {
                        val effectiveDelay = (timeMillis - 8L).coerceAtLeast(0L) + 8L
                        val timeout = ScheduledTimeout(currentTimeMillis + effectiveDelay) {
                            awaiter?.let { continuation ->
                                awaiter = null
                                continuation.resumeWithException(FakeTimeoutException())
                            }
                        }
                        timeouts.add(timeout)
                        return try {
                            block()
                        } catch (_: FakeTimeoutException) {
                            null
                        } finally {
                            timeouts.remove(timeout)
                        }
                    }
                }
                completion.invokeOnCancellation { cause ->
                    awaiter?.cancel(cause)
                    awaiter = null
                }
                block.createCoroutine(scope, scope).resume(Unit)
            }
    }
}
