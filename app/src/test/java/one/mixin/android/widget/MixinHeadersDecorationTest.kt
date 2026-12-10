package one.mixin.android.widget

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
class MixinHeadersDecorationTest {
    private val adapter = DateAdapter()
    private val decoration = MixinHeadersDecoration(adapter)
    private lateinit var activity: ActivityController<Activity>
    private lateinit var content: FrameLayout

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup()
        content = FrameLayout(activity.get())
        activity.get().setContentView(content)
    }

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
    }

    @Test
    fun naturalEdgeEqualToPinnedEdgeIsStillInline() {
        assertFalse(isOverlayHeader(hasNewHeader = true, naturalStart = 13, minStart = 12))
        assertFalse(isOverlayHeader(hasNewHeader = true, naturalStart = 12, minStart = 12))
        assertTrue(isOverlayHeader(hasNewHeader = true, naturalStart = 11, minStart = 12))
        assertTrue(isOverlayHeader(hasNewHeader = false, naturalStart = 13, minStart = 12))
    }

    @Test
    fun inlineDateStaysDrawnAndTouchableAfterIdle() {
        val list = listAt(0)
        assertEquals(1, drawDates(list).count { it == 0 })
        advance(3_500)
        assertEquals(1, drawDates(list).count { it == 0 })
        assertEquals(0, decoration.findHeaderPositionUnder(2, 2))
    }

    @Test
    fun firstMessageBecomesAnOverlayBeforeItsOwnTopReachesTheEdge() {
        val list = listAt(0)
        list.scrollBy(0, 8)
        val first = list.findViewHolderForAdapterPosition(0)!!.itemView
        assertTrue(first.top in 1 until HEADER_SIZE)
        assertTrue(0 in drawDates(list))
        advance(3_500)
        assertFalse(0 in drawDates(list))
        assertEquals(RecyclerView.NO_POSITION, decoration.findHeaderPositionUnder(2, 2))
        assertTrue(1 in drawDates(list))

        list.scrollBy(0, 1)
        advance(200)
        assertTrue(0 in drawDates(list))
    }

    @Test
    fun horizontalRtlUsesPhysicalMarginsAndHonorsClipToPadding() {
        adapter.count = 1
        val list = listAt(0, orientation = RecyclerView.HORIZONTAL) {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(12, 0, 0, 0)
        }
        shadowOf(Looper.getMainLooper()).idle()
        val row = list.findViewHolderForAdapterPosition(0)!!.itemView
        val margins = adapter.headers.getValue(0).layoutParams as ViewGroup.MarginLayoutParams
        assertEquals(7, margins.leftMargin)
        assertEquals(5, margins.rightMargin)
        val inlineLeft = list.paddingLeft + margins.leftMargin + 3 + HEADER_SIZE + margins.rightMargin
        row.offsetLeftAndRight(inlineLeft - row.left)
        drawDates(list)
        advance(3_500)
        assertEquals(listOf(0), drawDates(list))
        row.offsetLeftAndRight(-1)
        drawDates(list)
        advance(3_500)
        assertTrue(drawDates(list).isEmpty())
        list.clipToPadding = false
        assertEquals(listOf(0), drawDates(list))
    }

    @Test
    fun unreadMarkerIsStillDrawnWhenItsDateIsHidden() {
        adapter.unreadPosition = 2
        val list = listAt(2, -16)
        drawDates(list)
        advance(3_500)
        assertFalse(0 in drawDates(list))
        assertEquals(1, adapter.unreadDraws)
    }

    @Test
    fun initialStickyDateHidesAndBothDraggingAndSettlingRevealIt() {
        val list = listAt(2, -1)
        assertTrue(0 in drawDates(list))
        assertEquals(2, decoration.findHeaderPositionUnder(2, 2))
        for (state in listOf(RecyclerView.SCROLL_STATE_DRAGGING, RecyclerView.SCROLL_STATE_SETTLING)) {
            advance(3_500)
            assertFalse(0 in drawDates(list))
            assertEquals(RecyclerView.NO_POSITION, decoration.findHeaderPositionUnder(2, 2))
            scrollState(list, state)
            advance(200)
            assertEquals(1, drawDates(list).count { it == 0 })
            advance(3_500)
            assertTrue(0 in drawDates(list))
            scrollState(list, RecyclerView.SCROLL_STATE_IDLE)
        }
    }

    @Test
    fun resumingScrollRestartsTheFullIdleDelay() {
        val list = listAt(2, -1)
        drawDates(list)
        advance(2_000)
        scrollState(list, RecyclerView.SCROLL_STATE_DRAGGING)
        advance(1_400)
        assertTrue(0 in drawDates(list))
        scrollState(list, RecyclerView.SCROLL_STATE_IDLE)
        advance(2_000)
        ReflectionHelpers.callInstanceMethod<Void?>(list, "dispatchOnScrolled", intArgument(0), intArgument(0))
        advance(999)
        assertTrue(0 in drawDates(list))
        advance(350)
        assertFalse(0 in drawDates(list))
    }

    @Test
    fun idleDisplacementRestartsDelayButAnInPlaceRefreshDoesNotWakeTheDate() {
        val list = listAt(2, -1)
        drawDates(list)
        advance(3_500)
        assertFalse(0 in drawDates(list))
        adapter.notifyItemChanged(2)
        layout(list)
        ReflectionHelpers.callInstanceMethod<Void?>(list, "dispatchOnScrolled", intArgument(0), intArgument(0))
        advance(200)
        assertFalse(0 in drawDates(list))

        list.scrollBy(0, 2)
        assertEquals(RecyclerView.SCROLL_STATE_IDLE, list.scrollState)
        advance(2_000)
        assertTrue(0 in drawDates(list))
        list.scrollBy(0, 2)
        advance(1_400)
        assertTrue(0 in drawDates(list))
        advance(2_000)
        assertFalse(0 in drawDates(list))
    }

    @Test
    fun scrollToPositionWithOffsetRevealsTheNewDateButRebindingTheSameRowsDoesNot() {
        val list = listAt(2, -1)
        drawDates(list)
        advance(3_500)
        assertFalse(0 in drawDates(list))
        (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(10, -1)
        layout(list)
        drawDates(list)
        advance(200)
        assertTrue(2 in drawDates(list))
        assertEquals(10, decoration.findHeaderPositionUnder(2, 2))
        advance(3_300)
        assertFalse(2 in drawDates(list))
        adapter.notifyDataSetChanged()
        layout(list)
        advance(200)
        assertFalse(2 in drawDates(list))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun fadeCompositesTheOverlayOnceAndCanReverseMidFrame() {
        durationScale(1f)
        assertTrue(ValueAnimator.areAnimatorsEnabled())
        val list = listAt(2, -1)
        val bitmap = Bitmap.createBitmap(LIST_SIZE, LIST_SIZE, Bitmap.Config.ARGB_8888)
        fun alpha(): Int {
            bitmap.eraseColor(Color.TRANSPARENT)
            drawDates(list, Canvas(bitmap))
            return Color.alpha(bitmap.getPixel(2, 2))
        }
        assertEquals(255, alpha())
        ShadowChoreographer.setPaused(true)
        try {
            advance(3_000)
            repeat(7) { advance(16) }
            val partial = alpha()
            assertTrue(partial in 1..254, "Overlay pixel alpha was $partial")
            val nextRow = list.findViewHolderForAdapterPosition(4)!!.itemView
            assertEquals(255, Color.alpha(bitmap.getPixel(2, nextRow.top - HEADER_SIZE + 2)))
            assertEquals(1f, adapter.headers.getValue(0).alpha)
            scrollState(list, RecyclerView.SCROLL_STATE_DRAGGING)
            repeat(12) { advance(16) }
            assertEquals(255, alpha())
        } finally {
            ShadowChoreographer.setPaused(false)
        }
    }

    @Test
    fun disabledAnimationsStillHideAndShowAtTheDeadline() {
        durationScale(0f)
        try {
            val list = listAt(2, -1)
            drawDates(list)
            advance(2_999)
            assertTrue(0 in drawDates(list))
            advance(1)
            assertFalse(0 in drawDates(list))
            scrollState(list, RecyclerView.SCROLL_STATE_DRAGGING)
            assertTrue(0 in drawDates(list))
        } finally {
            durationScale(1f)
        }
    }

    @Test
    fun reattachingCancelsTheOldFadeAndRebindingCancelsTheOldTimerAndListeners() {
        val old = listAt(2, -1)
        drawDates(old)
        ShadowChoreographer.setPaused(true)
        try {
            advance(3_000)
            repeat(7) { advance(16) }
            content.removeView(old)
            assertEquals(RecyclerView.NO_POSITION, decoration.findHeaderPositionUnder(2, 2))
            content.addView(old)
            layout(old)
            assertTrue(0 in drawDates(old))
            repeat(12) { advance(16) }
        } finally {
            ShadowChoreographer.setPaused(false)
        }
        advance(2_000)
        assertTrue(0 in drawDates(old))

        val new = listAt(2, -1)
        assertEquals(0, old.itemDecorationCount)
        assertTrue(0 in drawDates(new))
        advance(1_400)
        assertTrue(0 in drawDates(new))
        advance(2_000)
        assertFalse(0 in drawDates(new))
        scrollState(old, RecyclerView.SCROLL_STATE_DRAGGING)
        content.removeView(old)
        advance(200)
        assertFalse(0 in drawDates(new))
    }

    private fun listAt(
        position: Int,
        offset: Int = 0,
        orientation: Int = RecyclerView.VERTICAL,
        configure: RecyclerView.() -> Unit = {},
    ): RecyclerView {
        val list = RecyclerView(content.context).apply(configure)
        val manager = LinearLayoutManager(content.context, orientation, false)
        list.layoutManager = manager
        list.adapter = adapter
        list.itemAnimator = null
        decoration.attachToRecyclerView(list)
        manager.scrollToPositionWithOffset(position, offset)
        content.addView(list, FrameLayout.LayoutParams(LIST_SIZE, LIST_SIZE))
        layout(list)
        return list
    }

    private fun layout(list: RecyclerView) {
        val spec = View.MeasureSpec.makeMeasureSpec(LIST_SIZE, View.MeasureSpec.EXACTLY)
        list.measure(spec, spec)
        list.layout(0, 0, LIST_SIZE, LIST_SIZE)
    }

    private fun drawDates(list: RecyclerView, canvas: Canvas = Canvas()): List<Int> {
        adapter.drawnDays.clear()
        adapter.unreadDraws = 0
        val state = RecyclerView.State()
        decoration.onDraw(canvas, list, state)
        assertTrue(adapter.drawnDays.isEmpty(), "The underlay drew a date")
        decoration.onDrawOver(canvas, list, state)
        return adapter.drawnDays.toList()
    }

    private fun advance(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    private fun scrollState(list: RecyclerView, state: Int) {
        ReflectionHelpers.callInstanceMethod<Void?>(list, "setScrollState", intArgument(state))
    }

    private fun intArgument(value: Int) = ClassParameter.from(Int::class.javaPrimitiveType!!, value)

    private fun durationScale(scale: Float) {
        ReflectionHelpers.callStaticMethod<Void?>(
            ValueAnimator::class.java, "setDurationScale", ClassParameter.from(Float::class.javaPrimitiveType!!, scale),
        )
    }

    private class Holder(view: View) : RecyclerView.ViewHolder(view)

    private class DateAdapter : RecyclerView.Adapter<Holder>(), MixinStickyRecyclerHeadersAdapter<Holder> {
        var count = 40
        val drawnDays = mutableListOf<Int>()
        val headers = mutableMapOf<Int, View>()
        var unreadPosition = RecyclerView.NO_POSITION
        var unreadDraws = 0
        private val paint = Paint().apply { color = Color.RED }

        override fun getItemCount() = count
        override fun getHeaderId(position: Int) = (position / 4).toLong()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val row = View(parent.context)
            row.layoutParams = if (isHorizontal(parent)) {
                RecyclerView.LayoutParams(48, LIST_SIZE).apply { leftMargin = 3 }
            } else {
                RecyclerView.LayoutParams(LIST_SIZE, 48)
            }
            return Holder(row)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) = Unit

        override fun onCreateHeaderViewHolder(parent: ViewGroup): Holder {
            val header = object : View(parent.context) {
                override fun onDraw(canvas: Canvas) {
                    drawnDays.add(tag as Int)
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
                }
            }
            header.layoutParams = if (isHorizontal(parent)) {
                ViewGroup.MarginLayoutParams(HEADER_SIZE, LIST_SIZE).apply {
                    marginStart = 5
                    marginEnd = 7
                }
            } else {
                ViewGroup.LayoutParams(LIST_SIZE, HEADER_SIZE)
            }
            return Holder(header)
        }

        override fun onBindHeaderViewHolder(holder: Holder, position: Int) {
            val day = getHeaderId(position).toInt()
            holder.itemView.tag = day
            headers[day] = holder.itemView
        }

        private fun isHorizontal(parent: ViewGroup) =
            ((parent as RecyclerView).layoutManager as LinearLayoutManager).orientation == RecyclerView.HORIZONTAL

        override fun hasAttachView(position: Int) = position == unreadPosition
        override fun onCreateAttach(parent: ViewGroup): View = object : View(parent.context) {
            init {
                layoutParams = ViewGroup.LayoutParams(LIST_SIZE, 12)
            }

            override fun onDraw(canvas: Canvas) {
                unreadDraws++
            }
        }
        override fun onBindAttachView(view: View) = Unit
        override fun isLast(position: Int) = false
        override fun isButtonGroup(position: Int) = false
        override fun isListLast(position: Int) = position == itemCount - 1
    }

    private companion object {
        const val LIST_SIZE = 320
        const val HEADER_SIZE = 24
    }
}
