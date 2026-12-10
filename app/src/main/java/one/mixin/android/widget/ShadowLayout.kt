package one.mixin.android.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

class ShadowLayout : ViewGroup {
    constructor(context: Context) : super(context)

    constructor(context: Context, attrs: AttributeSet) : super(context, attrs)

    constructor(context: Context, attrs: AttributeSet, defStyleAttr: Int) : super(
        context,
        attrs,
        defStyleAttr,
    )

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        measureChildren(widthMeasureSpec, heightMeasureSpec)
        val firstView = getChildAt(0)
        val firstLp = firstView.layoutParams as MarginLayoutParams
        setMeasuredDimension(
            firstView.measuredWidth + firstLp.marginStart + firstLp.marginEnd,
            firstView.measuredHeight + firstLp.topMargin + firstLp.bottomMargin,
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
        val firstLp = firstView.layoutParams as MarginLayoutParams
        val secondView = getChildAt(1)
        val secondLp = secondView.layoutParams as MarginLayoutParams
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val parentWidth = width
        // Lays out a child horizontally from its LTR left edge, mirroring it under RTL.
        fun View.layoutMirrored(
            ltrLeft: Int,
            top: Int,
            ltrRight: Int,
            bottom: Int,
        ) {
            if (isRtl) {
                layout(parentWidth - ltrRight, top, parentWidth - ltrLeft, bottom)
            } else {
                layout(ltrLeft, top, ltrRight, bottom)
            }
        }
        when {
            childCount == 3 -> {
                val thirdView = getChildAt(2)
                val thirdLp = thirdView.layoutParams as MarginLayoutParams
                firstView.layoutMirrored(
                    firstLp.marginStart,
                    firstLp.topMargin,
                    width - firstLp.marginEnd,
                    height - firstLp.bottomMargin,
                )
                secondView.layoutMirrored(
                    width - secondView.measuredWidth - secondLp.marginEnd,
                    height - secondView.measuredHeight - secondLp.bottomMargin,
                    width - secondLp.marginEnd,
                    height - secondLp.bottomMargin,
                )
                thirdView.layoutMirrored(
                    width - thirdView.measuredWidth - thirdLp.marginEnd,
                    thirdLp.topMargin,
                    width - thirdLp.marginEnd,
                    thirdLp.topMargin + thirdView.measuredHeight,
                )
            }
            firstLp.marginStart > 0 -> {
                firstView.layoutMirrored(
                    firstLp.marginStart,
                    0,
                    firstLp.marginStart + firstView.measuredWidth,
                    firstView.measuredHeight,
                )
                secondView.layoutMirrored(
                    width - secondView.measuredWidth - secondLp.marginEnd,
                    height - secondView.measuredHeight - secondLp.bottomMargin,
                    width - secondLp.marginEnd,
                    height - secondLp.bottomMargin,
                )
            }
            firstLp.marginEnd > 0 -> {
                firstView.layoutMirrored(
                    width - firstLp.marginEnd - firstView.measuredWidth,
                    0,
                    width - firstLp.marginEnd,
                    firstView.measuredHeight,
                )
                secondView.layoutMirrored(
                    width - secondView.measuredWidth - secondLp.marginEnd,
                    height - secondView.measuredHeight - secondLp.bottomMargin,
                    width - secondLp.marginEnd,
                    height - secondLp.bottomMargin,
                )
            }
            else -> {
                firstView.layout(0, 0, width, height)
                secondView.layoutMirrored(
                    width - secondView.measuredWidth - secondLp.marginEnd,
                    height - secondView.measuredHeight - secondLp.bottomMargin,
                    width - secondLp.marginEnd,
                    height - secondLp.bottomMargin,
                )
            }
        }
    }

    override fun generateLayoutParams(attrs: AttributeSet): LayoutParams {
        return MarginLayoutParams(context, attrs)
    }
}
