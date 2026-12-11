package one.mixin.android.widget

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Rect
import android.util.SparseArray
import android.util.SparseBooleanArray
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.timehop.stickyheadersrecyclerview.HeaderPositionCalculator
import com.timehop.stickyheadersrecyclerview.caching.HeaderProvider
import com.timehop.stickyheadersrecyclerview.caching.HeaderViewCache
import com.timehop.stickyheadersrecyclerview.calculation.DimensionCalculator
import com.timehop.stickyheadersrecyclerview.rendering.HeaderRenderer
import com.timehop.stickyheadersrecyclerview.util.LinearLayoutOrientationProvider
import com.timehop.stickyheadersrecyclerview.util.OrientationProvider
import kotlin.math.roundToInt
import one.mixin.android.extension.dpToPx

internal fun isOverlayHeader(hasNewHeader: Boolean, naturalStart: Int, minStart: Int): Boolean =
    !hasNewHeader || naturalStart < minStart

class MixinHeadersDecoration private constructor(
    private val mAdapter: MixinStickyRecyclerHeadersAdapter<*>,
    private val mRenderer: HeaderRenderer,
    private val mOrientationProvider: OrientationProvider,
    private val mDimensionCalculator: DimensionCalculator,
    private val mHeaderProvider: HeaderProvider,
    private val mHeaderPositionCalculator: HeaderPositionCalculator,
) : RecyclerView.ItemDecoration() {
    private val mHeaderRects = SparseArray<Rect>()
    private val mOverlayPositions = SparseBooleanArray()
    private val headerBoundsPool = mutableListOf<Rect>()

    private val mTempRect = Rect()

    private var attachedRecyclerView: RecyclerView? = null
    private var observedAdapter: RecyclerView.Adapter<*>? = null
    private var firstVisiblePosition = RecyclerView.NO_POSITION
    private var firstVisibleOffset = 0
    private val dataObserver = object : RecyclerView.AdapterDataObserver() {
        override fun onChanged() {
            firstVisiblePosition = RecyclerView.NO_POSITION
        }

        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = onChanged()
        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = onChanged()
        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = onChanged()
        override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) = onChanged()
    }

    private var overlayAlpha = 1f
    private var targetAlpha = 1f
    private val overlayAnimator = ValueAnimator().apply {
        addUpdateListener {
            overlayAlpha = it.animatedValue as Float
            attachedRecyclerView?.postInvalidateOnAnimation()
        }
    }
    private var hideScheduled = false
    private val hideOverlay = Runnable {
        hideScheduled = false
        val parent = attachedRecyclerView ?: return@Runnable
        if (parent.isAttachedToWindow && parent.scrollState == RecyclerView.SCROLL_STATE_IDLE && mOverlayPositions.size() > 0) {
            animateOverlayTo(0f)
        }
    }
    private val listener = object : RecyclerView.OnScrollListener(), View.OnAttachStateChangeListener {
        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
            if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                scheduleHideIfIdle(recyclerView)
            } else {
                showOverlay(recyclerView)
            }
        }

        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            if (dx != 0 || dy != 0) {
                firstVisiblePosition = RecyclerView.NO_POSITION
                showOverlay(recyclerView)
            }
            scheduleHideIfIdle(recyclerView)
        }

        override fun onViewAttachedToWindow(view: View) {
            view.postInvalidateOnAnimation()
        }

        override fun onViewDetachedFromWindow(view: View) {
            resetOverlay(view)
        }
    }

    constructor(adapter: MixinStickyRecyclerHeadersAdapter<*>) : this(
        adapter,
        LinearLayoutOrientationProvider(),
        DimensionCalculator(),
    )

    private constructor(
        adapter: MixinStickyRecyclerHeadersAdapter<*>,
        orientationProvider: OrientationProvider,
        dimensionCalculator: DimensionCalculator,
    ) : this(
        adapter,
        orientationProvider,
        dimensionCalculator,
        HeaderRenderer(orientationProvider),
        HeaderViewCache(adapter, orientationProvider),
    )

    private constructor(
        adapter: MixinStickyRecyclerHeadersAdapter<*>,
        orientationProvider: OrientationProvider,
        dimensionCalculator: DimensionCalculator,
        headerRenderer: HeaderRenderer,
        headerProvider: HeaderProvider,
    ) : this(
        adapter,
        headerRenderer,
        orientationProvider,
        dimensionCalculator,
        headerProvider,
        HeaderPositionCalculator(
            adapter,
            headerProvider,
            orientationProvider,
            dimensionCalculator,
        ),
    )

    fun attachToRecyclerView(recyclerView: RecyclerView) {
        if (recyclerView === attachedRecyclerView) return
        attachedRecyclerView?.let { previous ->
            previous.removeOnScrollListener(listener)
            previous.removeOnAttachStateChangeListener(listener)
            previous.removeItemDecoration(this)
            resetOverlay(previous)
            mHeaderProvider.invalidate()
            attachView = null
        }
        attachedRecyclerView = recyclerView
        recyclerView.addOnScrollListener(listener)
        recyclerView.addOnAttachStateChangeListener(listener)
        recyclerView.addItemDecoration(this)
    }

    private fun showOverlay(parent: RecyclerView) {
        cancelHide(parent)
        animateOverlayTo(1f)
    }

    private fun scheduleHideIfIdle(parent: RecyclerView) {
        if (!hideScheduled && targetAlpha == 1f && mOverlayPositions.size() > 0 &&
            parent.isAttachedToWindow && parent.scrollState == RecyclerView.SCROLL_STATE_IDLE
        ) {
            hideScheduled = parent.postDelayed(hideOverlay, HIDE_DELAY_MS)
        }
    }

    private fun cancelHide(view: View) {
        if (hideScheduled) {
            view.removeCallbacks(hideOverlay)
            hideScheduled = false
        }
    }

    private fun resetOverlay(view: View) {
        cancelHide(view)
        overlayAnimator.cancel()
        observedAdapter?.unregisterAdapterDataObserver(dataObserver)
        observedAdapter = null
        firstVisiblePosition = RecyclerView.NO_POSITION
        targetAlpha = 1f
        overlayAlpha = 1f
        mHeaderRects.clear()
        mOverlayPositions.clear()
    }

    private fun detectLayoutScroll(parent: RecyclerView) {
        if (!parent.isAttachedToWindow) return
        if (parent.adapter !== observedAdapter) {
            observedAdapter?.unregisterAdapterDataObserver(dataObserver)
            observedAdapter = parent.adapter
            observedAdapter?.registerAdapterDataObserver(dataObserver)
            firstVisiblePosition = RecyclerView.NO_POSITION
        }
        // A position jump can lay out a different viewport with only an onScrolled(0, 0) callback.
        val manager = parent.layoutManager as LinearLayoutManager
        val position = manager.findFirstVisibleItemPosition()
        val first = manager.findViewByPosition(position) ?: return
        val offset = if (manager.orientation == RecyclerView.VERTICAL) manager.getDecoratedTop(first) else manager.getDecoratedLeft(first)
        if (firstVisiblePosition != RecyclerView.NO_POSITION && parent.scrollState == RecyclerView.SCROLL_STATE_IDLE &&
            (position != firstVisiblePosition || offset != firstVisibleOffset)
        ) {
            showOverlay(parent)
        }
        firstVisiblePosition = position
        firstVisibleOffset = offset
    }

    private fun animateOverlayTo(alpha: Float) {
        if (targetAlpha == alpha) return
        overlayAnimator.cancel()
        targetAlpha = alpha
        if (overlayAlpha != alpha && ValueAnimator.areAnimatorsEnabled()) {
            overlayAnimator.setFloatValues(overlayAlpha, alpha)
            overlayAnimator.duration = if (alpha == 0f) FADE_OUT_MS else FADE_IN_MS
            overlayAnimator.start()
            if (overlayAnimator.isStarted) return
        }
        overlayAlpha = alpha
        attachedRecyclerView?.postInvalidateOnAnimation()
    }

    override fun getItemOffsets(
        outRect: Rect,
        view: View,
        parent: RecyclerView,
        state: RecyclerView.State,
    ) {
        super.getItemOffsets(outRect, view, parent, state)
        val itemPosition = parent.getChildAdapterPosition(view)
        if (itemPosition == RecyclerView.NO_POSITION) {
            return
        }
        if (mHeaderPositionCalculator.hasNewHeader(itemPosition, mOrientationProvider.isReverseLayout(parent))) {
            val header = getHeaderView(parent, itemPosition)
            setItemOffsetsForHeader(outRect, header, mOrientationProvider.getOrientation(parent))
        }
        if (mAdapter.hasAttachView(itemPosition)) {
            getAttachView(parent).let {
                outRect.top += it.measuredHeight
                mAdapter.onBindAttachView(it)
            }
        }
        if (!mAdapter.isListLast(itemPosition)) {
            if (mAdapter.isLast(itemPosition) || mAdapter.isButtonGroup(itemPosition)) {
                outRect.bottom = view.context.dpToPx(12f)
            } else {
                outRect.bottom = view.context.dpToPx(5f)
            }
        }
        // Item views carry this inset as bottom padding (see applySelectionInset), so the gap stays the same.
        outRect.bottom -= view.context.dpToPx(SELECTION_INSET_DP)
    }

    private fun setItemOffsetsForHeader(
        itemOffsets: Rect,
        header: View,
        orientation: Int,
    ) {
        mDimensionCalculator.initMargins(mTempRect, header)
        if (orientation == LinearLayoutManager.VERTICAL) {
            itemOffsets.top = header.height + mTempRect.top + mTempRect.bottom
        } else {
            itemOffsets.left = header.width + mTempRect.left + mTempRect.right
        }
    }

    override fun onDrawOver(
        canvas: Canvas,
        parent: RecyclerView,
        state: RecyclerView.State,
    ) {
        super.onDrawOver(canvas, parent, state)

        val childCount = parent.childCount
        if (childCount <= 0 || mAdapter.itemCount <= 0) {
            return
        }

        for (i in 0 until childCount) {
            val itemView = parent.getChildAt(i)
            val position = parent.getChildAdapterPosition(itemView)
            if (position == RecyclerView.NO_POSITION) {
                continue
            }
            val headerOffset = mHeaderRects[position] ?: continue
            val alpha = if (mOverlayPositions[position]) overlayAlpha else 1f
            if (alpha <= 0f) continue
            val header = getHeaderView(parent, position)
            if (alpha >= 1f) {
                mRenderer.drawHeader(parent, canvas, header, headerOffset)
            } else {
                val saveCount = canvas.saveLayerAlpha(
                    headerOffset.left.toFloat(),
                    headerOffset.top.toFloat(),
                    headerOffset.right.toFloat(),
                    headerOffset.bottom.toFloat(),
                    (alpha * 255).roundToInt(),
                )
                try {
                    mRenderer.drawHeader(parent, canvas, header, headerOffset)
                } finally {
                    canvas.restoreToCount(saveCount)
                }
            }
        }
    }

    override fun onDraw(
        canvas: Canvas,
        parent: RecyclerView,
        state: RecyclerView.State,
    ) {
        mHeaderRects.clear()
        mOverlayPositions.clear()
        val childCount = parent.childCount
        if (childCount <= 0 || mAdapter.itemCount <= 0) {
            cancelHide(parent)
            firstVisiblePosition = RecyclerView.NO_POSITION
            return
        }

        detectLayoutScroll(parent)
        val orientation = mOrientationProvider.getOrientation(parent)
        val vertical = orientation == LinearLayoutManager.VERTICAL
        val reverseLayout = mOrientationProvider.isReverseLayout(parent)
        val listStart = when {
            parent.layoutManager?.clipToPadding != true -> 0
            vertical -> parent.paddingTop
            else -> parent.paddingLeft
        }
        for (i in 0 until childCount) {
            val itemView = parent.getChildAt(i)
            val position = parent.getChildAdapterPosition(itemView)
            if (position == RecyclerView.NO_POSITION) {
                continue
            }
            val hasStickyHeader = mHeaderPositionCalculator.hasStickyHeader(itemView, orientation, position)
            val hasNewHeader = mHeaderPositionCalculator.hasNewHeader(position, reverseLayout)
            var attachBottom = itemView.y
            if (hasStickyHeader || hasNewHeader) {
                val header = getHeaderView(parent, position)
                val headerOffset = headerBoundsPool.getOrNull(mHeaderRects.size()) ?: Rect().also(headerBoundsPool::add)
                mHeaderPositionCalculator.initHeaderBounds(headerOffset, parent, header, itemView, hasStickyHeader)
                mHeaderRects.put(position, headerOffset)
                attachBottom = headerOffset.top.toFloat()

                mDimensionCalculator.initMargins(mTempRect, header)
                val itemMargins = itemView.layoutParams as? ViewGroup.MarginLayoutParams
                val naturalStart = if (vertical) {
                    itemView.top - (itemMargins?.topMargin ?: 0) - header.height - mTempRect.bottom
                } else {
                    itemView.left - (itemMargins?.leftMargin ?: 0) - header.width - mTempRect.right
                }
                val minStart = listStart + if (vertical) mTempRect.top else mTempRect.left
                if (isOverlayHeader(hasNewHeader, naturalStart, minStart)) {
                    mOverlayPositions.put(position, true)
                }
            }
            if (mAdapter.hasAttachView(position)) {
                val view = getAttachView(parent)
                canvas.save()
                canvas.translate(0f, (attachBottom - view.measuredHeight).toInt().toFloat())
                view.draw(canvas)
                canvas.restore()
            }
        }
        if (mOverlayPositions.size() == 0) {
            cancelHide(parent)
        } else {
            // Initial layout can dispatch onScrolled(0, 0) before the first header bounds exist.
            scheduleHideIfIdle(parent)
        }
    }

    private var attachView: View? = null

    private fun getAttachView(parent: ViewGroup): View {
        return if (this.attachView == null) {
            val attachView = mAdapter.onCreateAttach(parent)
            if (attachView.layoutParams == null) {
                attachView.layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
            }
            val widthSpec = View.MeasureSpec.makeMeasureSpec(parent.width, View.MeasureSpec.EXACTLY)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(parent.height, View.MeasureSpec.UNSPECIFIED)
            val childWidth =
                ViewGroup.getChildMeasureSpec(
                    widthSpec,
                    parent.paddingLeft + parent.paddingRight,
                    attachView.layoutParams.width,
                )
            val childHeight =
                ViewGroup.getChildMeasureSpec(
                    heightSpec,
                    parent.paddingTop + parent.paddingBottom,
                    attachView.layoutParams.height,
                )
            attachView.measure(childWidth, childHeight)
            attachView.layout(0, 0, attachView.measuredWidth, attachView.measuredHeight)
            this.attachView = attachView
            attachView
        } else {
            this.attachView!!
        }
    }

    @Suppress("unused")
    fun findHeaderPositionUnder(
        x: Int,
        y: Int,
    ): Int {
        for (i in 0 until mHeaderRects.size()) {
            val position = mHeaderRects.keyAt(i)
            if (mHeaderRects.valueAt(i).contains(x, y) && (!mOverlayPositions[position] || overlayAlpha > 0f)) {
                return position
            }
        }
        return -1
    }

    private fun getHeaderView(
        parent: RecyclerView,
        position: Int,
    ): View = mHeaderProvider.getHeader(parent, position).also { header ->
        (header.layoutParams as? ViewGroup.MarginLayoutParams)?.resolveLayoutDirection(parent.layoutDirection)
    }

    @Suppress("unused")
    fun invalidateHeaders() {
        mHeaderProvider.invalidate()
    }

    companion object {
        private const val HIDE_DELAY_MS = 3_000L
        private const val FADE_OUT_MS = 250L
        private const val FADE_IN_MS = 150L
        private const val SELECTION_INSET_DP = 2f

        // Moves part of the item gap inside the item so the selection background extends below the bubble.
        fun applySelectionInset(itemView: View) {
            itemView.setPadding(
                itemView.paddingLeft,
                itemView.paddingTop,
                itemView.paddingRight,
                itemView.paddingBottom + itemView.context.dpToPx(SELECTION_INSET_DP),
            )
        }
    }
}
