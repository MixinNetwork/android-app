package one.mixin.android.widget

import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup
import one.mixin.android.extension.dpToPx
import one.mixin.android.extension.messageAreaWidth

class QuoteLayout : ViewGroup {
    constructor(context: Context) : this(context, null)

    constructor(context: Context, attrs: AttributeSet?) : this(context, attrs, 0)

    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(
        context,
        attrs,
        defStyleAttr,
    )

    private val minWidth: Int by lazy { (context.messageAreaWidth() * 0.5).toInt() }
    private val defaultOuterPadding by lazy { context.dpToPx(1.5f) }
    private val quoteBottomGap by lazy { context.dpToPx(1.5f) }

    private val effectivePaddingLeft: Int
        get() = if (paddingLeft > 0) paddingLeft else defaultOuterPadding
    private val effectivePaddingTop: Int
        get() = if (paddingTop > 0) paddingTop else defaultOuterPadding
    private val effectivePaddingRight: Int
        get() = if (paddingRight > 0) paddingRight else defaultOuterPadding
    private val effectivePaddingBottom: Int
        get() = if (paddingBottom > 0) paddingBottom else defaultOuterPadding

    private var ratio = 0f

    fun setRatio(ratio: Float) {
        if (this.ratio != ratio) {
            this.ratio = ratio
            requestLayout()
        }
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val childCount = childCount
        if (childCount < 2) {
            throw RuntimeException("QuoteLayout child count must >=2")
        }
        val firstView = getChildAt(0)
        val secondView = getChildAt(1)
        val padLeft = effectivePaddingLeft
        val padTop = effectivePaddingTop
        val padRight = effectivePaddingRight
        val padBottom = effectivePaddingBottom
        val horizPad = padLeft + padRight

        if (ratio != 0f) {
            measureChild(
                secondView,
                MeasureSpec.makeMeasureSpec(minWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((minWidth / ratio).toInt(), MeasureSpec.EXACTLY),
            )
        } else {
            val secondWidthSpec = getChildMeasureSpec(widthMeasureSpec, horizPad, secondView.layoutParams.width)
            val secondHeightSpec = getChildMeasureSpec(heightMeasureSpec, padTop + padBottom, secondView.layoutParams.height)
            secondView.measure(secondWidthSpec, secondHeightSpec)
        }
        measureChild(
            firstView,
            MeasureSpec.makeMeasureSpec(
                secondView.measuredWidth,
                MeasureSpec.EXACTLY,
            ),
            heightMeasureSpec,
        )
        if (childCount >= 3) {
            val thirdView = getChildAt(2)

            measureChild(
                thirdView,
                MeasureSpec.makeMeasureSpec(maxOf(minWidth, secondView.measuredWidth), MeasureSpec.AT_MOST),
                heightMeasureSpec,
            )
        }

        setMeasuredDimension(
            secondView.measuredWidth + horizPad,
            padTop + firstView.measuredHeight + quoteBottomGap + secondView.measuredHeight + padBottom,
        )
    }

    override fun onLayout(
        changed: Boolean,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
    ) {
        val firstView = getChildAt(0)
        val secondView = getChildAt(1)
        val padLeft = effectivePaddingLeft
        val padTop = effectivePaddingTop
        val padRight = effectivePaddingRight
        val padBottom = effectivePaddingBottom

        firstView.layout(padLeft, padTop, width - padRight, padTop + firstView.measuredHeight)
        val secondTop = padTop + firstView.measuredHeight + quoteBottomGap
        secondView.layout(
            padLeft,
            secondTop,
            width - padRight,
            height - padBottom,
        )
        if (childCount >= 3) {
            val thirdView = getChildAt(2)
            val lp = thirdView.layoutParams as MarginLayoutParams
            val thirdTop = height - padBottom - thirdView.measuredHeight - lp.bottomMargin
            val thirdBottom = height - padBottom - lp.bottomMargin
            if (layoutDirection == LAYOUT_DIRECTION_RTL) {
                val thirdLeft = padLeft + lp.marginEnd
                thirdView.layout(
                    thirdLeft,
                    thirdTop,
                    thirdLeft + thirdView.measuredWidth,
                    thirdBottom,
                )
            } else {
                val thirdRight = width - padRight - lp.marginEnd
                thirdView.layout(
                    thirdRight - thirdView.measuredWidth,
                    thirdTop,
                    thirdRight,
                    thirdBottom,
                )
            }
        }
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
