package one.mixin.android.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import one.mixin.android.R
import one.mixin.android.extension.dp
import kotlin.math.ceil
import kotlin.math.max

open class MessageLayout : ViewGroup {
    private val offset: Int = 8.dp
    private val timeVerticalGap: Int = 2.dp
    private var lastLineWidth: Float = 0f
    private var isRtl: Boolean = false
    private var maxWidth: Int = 0
    private var contentPadding: Int = 0

    constructor(context: Context) : this(context, null)

    constructor(context: Context, attrs: AttributeSet?) : this(context, attrs, 0)

    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(
        context,
        attrs,
        defStyleAttr,
    ) {
        val ta = context.obtainStyledAttributes(attrs, R.styleable.MessageLayout, defStyleAttr, 0)
        maxWidth = ta.getDimensionPixelSize(R.styleable.MessageLayout_max_width, 300.dp)
        contentPadding = ta.getDimensionPixelSize(R.styleable.MessageLayout_content_padding, 0)
        ta.recycle()
    }

    fun setMaxWidth(maxWidth: Int) {
        if (this.maxWidth != maxWidth) {
            this.maxWidth = maxWidth
            requestLayout()
        }
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val childCount = childCount
        if (childCount < 2) {
            throw RuntimeException("CustomLayout child count must >= 2")
        }
        if (getChildAt(0) !is TextView) {
            throw RuntimeException("CustomLayout first child view not a TextView")
        }
        val paddingWidth = paddingLeft + paddingRight
        val paddingHeight = paddingTop + paddingBottom
        val isExactWidth = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY
        val parentMaxWidth = if (isExactWidth) MeasureSpec.getSize(widthMeasureSpec) else maxWidth
        val maxContentWidth = (parentMaxWidth - paddingWidth - contentPadding * 2).coerceAtLeast(0)
        val maxInnerWidth = (parentMaxWidth - paddingWidth).coerceAtLeast(0)

        val firstView = getChildAt(0) as TextView
        val secondView = getChildAt(1)
        val third = getThird()

        val firstWidthSpec = getChildMeasureSpec(
            MeasureSpec.makeMeasureSpec(maxContentWidth, if (isExactWidth) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST),
            0,
            firstView.layoutParams.width,
        )
        val childHeightSpec = getChildMeasureSpec(
            heightMeasureSpec,
            paddingHeight,
            LayoutParams.WRAP_CONTENT,
        )
        val firstGone = firstView.visibility == View.GONE
        if (!firstGone) {
            firstView.measure(firstWidthSpec, childHeightSpec)
        }
        secondView.measure(
            MeasureSpec.makeMeasureSpec(maxContentWidth, MeasureSpec.AT_MOST),
            childHeightSpec,
        )
        if (third != null) {
            val thirdLp = third.layoutParams as MarginLayoutParams
            val thirdWidthSpec = getChildMeasureSpec(
                MeasureSpec.makeMeasureSpec(maxInnerWidth, MeasureSpec.AT_MOST),
                0,
                thirdLp.width,
            )
            third.measure(thirdWidthSpec, childHeightSpec)
        }

        val layoutHeight: Int
        val layoutWidth: Int
        if (firstGone) {
            layoutWidth = secondView.measuredWidth + contentPadding * 2
            layoutHeight = secondView.measuredHeight + contentPadding * 2
        } else {
            initTextParams(firstView)
            val inlineWidthNeeded = lastLineWidth + offset + secondView.measuredWidth
            val singleLineText = firstView.lineCount <= 1
            if (isRtl) {
                layoutWidth = max(firstView.measuredWidth, secondView.measuredWidth) + contentPadding * 2
                layoutHeight = firstView.measuredHeight + timeVerticalGap + secondView.measuredHeight + contentPadding * 2
            } else if (inlineWidthNeeded <= firstView.measuredWidth || (isExactWidth && inlineWidthNeeded <= maxContentWidth)) {
                layoutWidth = firstView.measuredWidth + contentPadding * 2
                layoutHeight = max(firstView.measuredHeight, secondView.measuredHeight) + contentPadding * 2
            } else if (singleLineText && inlineWidthNeeded <= maxContentWidth) {
                layoutWidth = max(ceil(inlineWidthNeeded).toInt(), secondView.measuredWidth) + contentPadding * 2
                layoutHeight = max(firstView.measuredHeight, secondView.measuredHeight) + contentPadding * 2
            } else if (third != null && inlineWidthNeeded <= (third.measuredWidth - contentPadding * 2)) {
                layoutWidth = max(firstView.measuredWidth + contentPadding * 2, third.measuredWidth)
                layoutHeight = max(firstView.measuredHeight, secondView.measuredHeight) + contentPadding * 2
            } else {
                layoutWidth = max(firstView.measuredWidth, secondView.measuredWidth) + contentPadding * 2
                layoutHeight = firstView.measuredHeight + timeVerticalGap + secondView.measuredHeight + contentPadding * 2
            }
        }

        if (third != null) {
            val lp = third.layoutParams as MarginLayoutParams
            val measuredW = if (isExactWidth) {
                MeasureSpec.getSize(widthMeasureSpec)
            } else {
                max(layoutWidth, third.measuredWidth) + paddingWidth
            }
            val measuredH = layoutHeight + third.measuredHeight + paddingHeight + lp.topMargin + lp.bottomMargin
            setMeasuredDimension(measuredW, measuredH)
            val targetThirdWidth = (measuredW - paddingWidth).coerceAtLeast(0)
            if (third is ViewGroup && third.measuredWidth < targetThirdWidth) {
                third.measure(
                    MeasureSpec.makeMeasureSpec(targetThirdWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(third.measuredHeight, MeasureSpec.EXACTLY),
                )
            }
        } else {
            val measuredW = if (isExactWidth) {
                MeasureSpec.getSize(widthMeasureSpec)
            } else {
                layoutWidth + paddingWidth
            }
            setMeasuredDimension(measuredW, layoutHeight + paddingHeight)
        }
    }

    private fun getThird(): View? {
        return if (childCount > 2) {
            val view = getChildAt(2)
            if (view.visibility == View.VISIBLE) {
                view
            } else {
                null
            }
        } else {
            null
        }
    }

    override fun onLayout(
        changed: Boolean,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
    ) {
        val firstView = getChildAt(0) as TextView
        val secondView = getChildAt(1)
        val thirdView = getThird()
        val isLayoutRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val firstLeft = if (isLayoutRtl) {
            measuredWidth - paddingRight - contentPadding - firstView.measuredWidth
        } else {
            paddingLeft + contentPadding
        }
        if (firstView.visibility != View.GONE) {
            if (thirdView == null) {
                val firstTop = paddingTop + contentPadding
                firstView.layout(
                    firstLeft,
                    firstTop,
                    firstLeft + firstView.measuredWidth,
                    firstTop + firstView.measuredHeight,
                )
            } else {
                val lp = thirdView.layoutParams as MarginLayoutParams
                val thirdTop = paddingTop + lp.topMargin
                val thirdLeft = if (isLayoutRtl) {
                    measuredWidth - paddingRight - thirdView.measuredWidth
                } else {
                    paddingLeft
                }
                thirdView.layout(
                    thirdLeft,
                    thirdTop,
                    thirdLeft + thirdView.measuredWidth,
                    thirdTop + thirdView.measuredHeight,
                )
                val firstTop = thirdTop + thirdView.measuredHeight + lp.bottomMargin + contentPadding
                firstView.layout(
                    firstLeft,
                    firstTop,
                    firstLeft + firstView.measuredWidth,
                    firstTop + firstView.measuredHeight,
                )
            }
        } else if (thirdView != null) {
            val lp = thirdView.layoutParams as MarginLayoutParams
            val thirdTop = paddingTop + lp.topMargin
            val thirdLeft = if (isLayoutRtl) {
                measuredWidth - paddingRight - thirdView.measuredWidth
            } else {
                paddingLeft
            }
            thirdView.layout(
                thirdLeft,
                thirdTop,
                thirdLeft + thirdView.measuredWidth,
                thirdTop + thirdView.measuredHeight,
            )
        }
        val secondTop = measuredHeight - paddingBottom - secondView.measuredHeight - contentPadding
        val secondLeft = if (isLayoutRtl) {
            paddingLeft + contentPadding
        } else {
            measuredWidth - paddingRight - secondView.measuredWidth - contentPadding
        }
        secondView.layout(
            secondLeft,
            secondTop,
            secondLeft + secondView.measuredWidth,
            secondTop + secondView.measuredHeight,
        )
    }

    private fun initTextParams(textView: TextView) {
        val layout = textView.layout
        val lineCount = textView.lineCount
        if (layout == null || lineCount <= 0) {
            lastLineWidth = 0f
            isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
            return
        }
        val lastLineIndex = lineCount - 1
        val lastLineRight = layout.getLineRight(lastLineIndex)
        val lastLineLeft = layout.getLineLeft(lastLineIndex)
        lastLineWidth = (lastLineRight - lastLineLeft).coerceAtLeast(0f)
        isRtl = lastLineLeft > offset || layoutDirection == LAYOUT_DIRECTION_RTL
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
