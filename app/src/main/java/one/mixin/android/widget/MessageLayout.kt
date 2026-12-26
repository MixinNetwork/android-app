package one.mixin.android.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import one.mixin.android.R
import one.mixin.android.extension.dp
import kotlin.math.max
import kotlin.math.min

open class MessageLayout : ViewGroup {
    private val offset: Int = 8.dp
    private var lastLineWidth: Float = 0.toFloat()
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
        val paddingWidth = paddingStart + paddingEnd
        val paddingHeight = paddingTop + paddingBottom
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val availableWidth =
            when (widthMode) {
                MeasureSpec.EXACTLY -> widthSize
                MeasureSpec.AT_MOST -> min(maxWidth, widthSize)
                else -> maxWidth
            }

        val childWidthSpec =
            if (widthMode == MeasureSpec.EXACTLY) {
                widthMeasureSpec
            } else {
                MeasureSpec.makeMeasureSpec(availableWidth, MeasureSpec.AT_MOST)
            }
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            when (i) {
                0 -> {
                    val firstWidthSpec =
                        getChildMeasureSpec(
                            childWidthSpec,
                            paddingWidth + contentPadding * 2,
                            child.layoutParams.width,
                        )
                    val firstHeightSpec =
                        getChildMeasureSpec(
                            heightMeasureSpec,
                            paddingHeight + contentPadding * 2,
                            child.layoutParams.height,
                        )
                    child.measure(firstWidthSpec, firstHeightSpec)
                }
                1 -> measureChild(child, childWidthSpec, heightMeasureSpec)
                else -> {
                    val lp = child.layoutParams as MarginLayoutParams
                    val maxThirdWidth =
                        (availableWidth - paddingWidth - lp.marginStart - lp.marginEnd).coerceAtLeast(0)
                    val thirdHeightSpec =
                        getChildMeasureSpec(
                            heightMeasureSpec,
                            paddingHeight + lp.topMargin + lp.bottomMargin,
                            lp.height,
                        )
                    child.measure(
                        MeasureSpec.makeMeasureSpec(maxThirdWidth, MeasureSpec.AT_MOST),
                        thirdHeightSpec,
                    )
                }
            }
        }

        val firstView = getChildAt(0) as TextView
        val secondView = getChildAt(1)
        val third = getThird()
        val thirdLp = third?.layoutParams as? MarginLayoutParams
        val thirdHorizontalMargins = thirdLp?.let { it.marginStart + it.marginEnd } ?: 0
        val thirdTotalWidth = third?.let { it.measuredWidth + thirdHorizontalMargins }
        val exactHeaderWidth = if (widthMode == MeasureSpec.EXACTLY) (widthSize - paddingWidth).coerceAtLeast(0) else 0
        val headerWidth = max(
            thirdTotalWidth ?: (minimumWidth - paddingWidth).coerceAtLeast(0),
            exactHeaderWidth,
        )
        val maxContentWidth = (availableWidth - paddingWidth - contentPadding * 2).coerceAtLeast(0)
        val headerInnerWidth = (headerWidth - contentPadding * 2).coerceAtLeast(0)

        val layoutHeight: Int
        val layoutWidth: Int

        if (firstView.visibility == View.GONE || firstView.layout == null || firstView.lineCount == 0) {
            layoutWidth = secondView.measuredWidth + contentPadding * 2
            layoutHeight = secondView.measuredHeight + contentPadding * 2
        } else {
            initTextParams(firstView)
            val inlineHeight = max(firstView.measuredHeight, secondView.measuredHeight) + contentPadding * 2

            if (isRtl) {
                layoutWidth = firstView.measuredWidth + contentPadding * 2
                layoutHeight = firstView.measuredHeight + secondView.measuredHeight + contentPadding * 2
            } else if (lastLineWidth + offset + secondView.measuredWidth <= firstView.measuredWidth) {
                layoutWidth = firstView.measuredWidth + contentPadding * 2
                layoutHeight = inlineHeight
            } else if (secondView.measuredWidth > firstView.measuredWidth + contentPadding * 2) {
                if (secondView.measuredWidth + offset + firstView.measuredWidth <= maxContentWidth) {
                    layoutWidth =
                        firstView.measuredWidth + offset + secondView.measuredWidth + contentPadding * 2
                    layoutHeight = inlineHeight
                } else {
                    layoutWidth = secondView.measuredWidth + contentPadding * 2
                    layoutHeight =
                        firstView.measuredHeight + secondView.measuredHeight + contentPadding * 2
                }
            } else if ((firstView.lineCount == 1 || lastLineWidth == firstView.measuredWidth.toFloat()) && firstView.measuredWidth + offset + secondView.measuredWidth <= maxContentWidth) {
                layoutWidth =
                    firstView.measuredWidth + offset + secondView.measuredWidth + contentPadding * 2
                layoutHeight = inlineHeight
            } else if (lastLineWidth + offset + secondView.measuredWidth <= headerInnerWidth) {
                layoutWidth = max(firstView.measuredWidth + contentPadding * 2, headerWidth)
                layoutHeight = inlineHeight
            } else {
                layoutWidth = firstView.measuredWidth + contentPadding * 2
                layoutHeight = firstView.measuredHeight + secondView.measuredHeight + contentPadding * 2
            }
        }
        if (third != null) {
            val lp = thirdLp!!
            val measuredW =
                if (widthMode == MeasureSpec.EXACTLY) {
                    widthSize
                } else {
                    max(layoutWidth, thirdTotalWidth!!) + paddingWidth
                }
            setMeasuredDimension(
                measuredW,
                layoutHeight + third.measuredHeight + paddingHeight + lp.topMargin + lp.bottomMargin,
            )
            val targetThirdWidth = (measuredWidth - paddingWidth - thirdHorizontalMargins).coerceAtLeast(0)
            if (third is ViewGroup && third.measuredWidth < targetThirdWidth) {
                third.measure(
                    MeasureSpec.makeMeasureSpec(targetThirdWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(third.measuredHeight, MeasureSpec.EXACTLY),
                )
            }
        } else {
            val measuredW =
                if (widthMode == MeasureSpec.EXACTLY) {
                    widthSize
                } else {
                    max(layoutWidth, headerWidth) + paddingWidth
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
        if (thirdView == null) {
            if (firstView.visibility != View.GONE) {
                firstView.layout(
                    paddingStart,
                    paddingTop,
                    firstView.measuredWidth + paddingStart,
                    firstView.measuredHeight + paddingTop,
                )
            }
        } else {
            val lp = thirdView.layoutParams as MarginLayoutParams
            val thirdLeft = paddingStart + lp.marginStart
            val thirdTop = paddingTop + lp.topMargin
            thirdView.layout(
                thirdLeft,
                thirdTop,
                thirdLeft + thirdView.measuredWidth,
                thirdTop + thirdView.measuredHeight,
            )
            if (firstView.visibility != View.GONE) {
                val firstTop = thirdTop + thirdView.measuredHeight + lp.bottomMargin + contentPadding
                firstView.layout(
                    paddingStart + contentPadding,
                    firstTop,
                    firstView.measuredWidth + paddingStart + contentPadding,
                    firstTop + firstView.measuredHeight,
                )
            }
        }
        val top = measuredHeight - paddingBottom - secondView.measuredHeight - contentPadding
        val left = measuredWidth - paddingEnd - secondView.measuredWidth - contentPadding
        secondView.layout(
            left,
            top,
            left + secondView.measuredWidth,
            top + secondView.measuredHeight,
        )
    }

    private fun initTextParams(textView: TextView) {
        val layout = textView.layout
        val lastLineIndex = textView.lineCount - 1
        val lastLineRight = layout.getLineRight(lastLineIndex)
        val lastLineLeft = layout.getLineLeft(lastLineIndex)
        lastLineWidth = lastLineRight - lastLineLeft
        isRtl = lastLineLeft > offset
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
