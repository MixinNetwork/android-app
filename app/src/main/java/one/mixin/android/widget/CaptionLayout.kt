package one.mixin.android.widget

import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup
import androidx.core.view.isVisible
import one.mixin.android.extension.dp
import one.mixin.android.extension.isCompactMessageWindow
import one.mixin.android.extension.messageAreaWidth
import timber.log.Timber

class CaptionLayout : ViewGroup {
    constructor(context: Context) : this(context, null)

    constructor(context: Context, attrs: AttributeSet?) : this(context, attrs, 0)

    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(
        context,
        attrs,
        defStyleAttr
    )

    private val minWidth: Int by lazy { (context.messageAreaWidth() * 0.5).toInt() }
    private val compactWindow by lazy { context.isCompactMessageWindow() }

    private val offset by lazy {
        4.dp
    }

    private var ratio = 0f

    fun setRatio(ratio: Float) {
        if (this.ratio != ratio) {
            this.ratio = ratio
            requestLayout()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val childCount = childCount
        if (childCount != 3) {
            throw RuntimeException("CaptionLayout child count must == 3")
        }
        val firstView = getChildAt(0)
        val secondView = getChildAt(1)
        val thirdView = getChildAt(2)

        val firstLp = firstView.layoutParams as MarginLayoutParams
        val quoteInsetStart = if (firstView.isVisible) firstLp.marginStart else 0
        val quoteInsetEnd = if (firstView.isVisible) firstLp.marginEnd else 0

        val minWidth = if (compactWindow) minWidth else minOf(minWidth, MeasureSpec.getSize(widthMeasureSpec))
        if (ratio != 0f) {
            measureChild(
                secondView,
                MeasureSpec.makeMeasureSpec(minWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((minWidth / ratio).toInt(), MeasureSpec.EXACTLY)
            )
        } else {
            val secondWidthSpec = getChildMeasureSpec(
                widthMeasureSpec,
                paddingStart + paddingEnd + quoteInsetStart + quoteInsetEnd,
                secondView.layoutParams.width
            )
            val secondHeightSpec = getChildMeasureSpec(
                heightMeasureSpec,
                paddingTop + paddingBottom,
                secondView.layoutParams.height
            )
            secondView.measure(secondWidthSpec, secondHeightSpec)
        }

        val totalWidth = secondView.measuredWidth + quoteInsetStart + quoteInsetEnd
        if (firstView.isVisible) {
            firstView.measure(
                MeasureSpec.makeMeasureSpec(
                    secondView.measuredWidth,
                    MeasureSpec.EXACTLY
                ),
                getChildMeasureSpec(heightMeasureSpec, paddingTop + paddingBottom, firstLp.height)
            )
        }

        measureChild(
            thirdView,
            MeasureSpec.makeMeasureSpec(
                (totalWidth - offset * 2).coerceAtLeast(0),
                MeasureSpec.EXACTLY
            ),
            heightMeasureSpec
        )

        if (firstView.isVisible) {
            setMeasuredDimension(
                totalWidth,
                firstView.measuredHeight + firstLp.topMargin + firstLp.bottomMargin + secondView.measuredHeight + thirdView.measuredHeight + offset * 2
            )
        } else {
            setMeasuredDimension(
                totalWidth,
                secondView.measuredHeight + thirdView.measuredHeight + offset * 2
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val firstView = getChildAt(0)
        val secondView = getChildAt(1)
        val thirdView = getChildAt(2)
        var top = 0
        var secondLeft = 0
        if (firstView.isVisible) {
            val firstLp = firstView.layoutParams as MarginLayoutParams
            val firstLeft = firstLp.marginStart
            val firstTop = top + firstLp.topMargin
            firstView.layout(firstLeft, firstTop, firstLeft + firstView.measuredWidth, firstTop + firstView.measuredHeight)
            top = firstTop + firstView.measuredHeight + firstLp.bottomMargin
            secondLeft = firstLeft
        }
        secondView.layout(
            secondLeft,
            top,
            secondLeft + secondView.measuredWidth,
            top + secondView.measuredHeight
        )
        top += secondView.measuredHeight + offset
        Timber.e(
            "$offset $top ${thirdView.measuredHeight} ${b + thirdView.measuredHeight}"
        )
        thirdView.layout(
            offset,
            top,
             offset + thirdView.measuredWidth,
            top + thirdView.measuredHeight
        )
    }

    override fun generateDefaultLayoutParams(): MarginLayoutParams {
        return MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
    }

    override fun generateLayoutParams(p: LayoutParams): MarginLayoutParams {
        return MarginLayoutParams(p)
    }

    override fun generateLayoutParams(attrs: AttributeSet): MarginLayoutParams {
        return MarginLayoutParams(context, attrs)
    }
}
