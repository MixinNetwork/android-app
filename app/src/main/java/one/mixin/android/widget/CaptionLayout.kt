package one.mixin.android.widget

import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup
import androidx.core.view.isVisible
import one.mixin.android.extension.dp
import one.mixin.android.extension.isCompactMessageWindow
import one.mixin.android.extension.messageAreaWidth

class CaptionLayout : ViewGroup {
    constructor(context: Context) : this(context, null)

    constructor(context: Context, attrs: AttributeSet?) : this(context, attrs, 0)

    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(
        context,
        attrs,
        defStyleAttr,
    )

    private val minWidth: Int by lazy { (context.messageAreaWidth() * 0.5).toInt() }
    private val compactWindow by lazy { context.isCompactMessageWindow() }
    private val quoteOffset: Int = 0
    private val quoteBottomGap: Int = 0

    private var ratio = 0f
    private var isMe = false

    fun setRatio(ratio: Float) {
        if (this.ratio != ratio) {
            this.ratio = ratio
            requestLayout()
        }
    }

    fun setIsMe(isMe: Boolean) {
        if (this.isMe != isMe) {
            this.isMe = isMe
            requestLayout()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val childCount = childCount
        if (childCount != 3) {
            throw RuntimeException("CaptionLayout child count must == 3")
        }
        val quoteView = getChildAt(0)
        val imageView = getChildAt(1)
        val messageView = getChildAt(2)

        val targetMinWidth = if (compactWindow) minWidth else minOf(minWidth, MeasureSpec.getSize(widthMeasureSpec))
        if (ratio != 0f) {
            measureChild(
                imageView,
                MeasureSpec.makeMeasureSpec(targetMinWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((targetMinWidth / ratio).toInt(), MeasureSpec.EXACTLY),
            )
        } else {
            measureChild(
                imageView,
                widthMeasureSpec,
                heightMeasureSpec,
            )
        }

        if (quoteView.isVisible) {
            measureChild(
                quoteView,
                MeasureSpec.makeMeasureSpec(
                    (imageView.measuredWidth - quoteOffset * 2).coerceAtLeast(0),
                    MeasureSpec.EXACTLY,
                ),
                heightMeasureSpec,
            )
            measureChild(
                messageView,
                MeasureSpec.makeMeasureSpec(
                    imageView.measuredWidth,
                    MeasureSpec.EXACTLY,
                ),
                heightMeasureSpec,
            )
            setMeasuredDimension(
                imageView.measuredWidth,
                quoteOffset + quoteView.measuredHeight + quoteBottomGap + imageView.measuredHeight + messageView.measuredHeight,
            )
        } else {
            measureChild(
                messageView,
                MeasureSpec.makeMeasureSpec(
                    imageView.measuredWidth,
                    MeasureSpec.EXACTLY,
                ),
                heightMeasureSpec,
            )
            setMeasuredDimension(
                imageView.measuredWidth,
                imageView.measuredHeight + messageView.measuredHeight,
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val quoteView = getChildAt(0)
        val imageView = getChildAt(1)
        val messageView = getChildAt(2)

        if (quoteView.isVisible) {
            var top = quoteOffset
            quoteView.layout(quoteOffset, top, quoteOffset + quoteView.measuredWidth, top + quoteView.measuredHeight)
            top += quoteView.measuredHeight + quoteBottomGap
            imageView.layout(0, top, imageView.measuredWidth, top + imageView.measuredHeight)
            top += imageView.measuredHeight
            messageView.layout(0, top, messageView.measuredWidth, top + messageView.measuredHeight)
        } else {
            imageView.layout(
                0,
                0,
                imageView.measuredWidth,
                imageView.measuredHeight,
            )
            val top = imageView.measuredHeight
            messageView.layout(
                0,
                top,
                messageView.measuredWidth,
                top + messageView.measuredHeight,
            )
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
