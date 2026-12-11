package one.mixin.android.widget.bubble

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import androidx.annotation.ColorInt
import one.mixin.android.extension.dpToPx
import kotlin.math.min
import kotlin.math.roundToInt

enum class BubbleCorners {
    ALL,
    TOP_ONLY,
    BOTTOM_ONLY,
}

enum class BubblePadding(
    val contentHorizontalDp: Float,
    val contentTopDp: Float,
    val contentBottomDp: Float,
) {
    TEXT(12f, 8f, 6f),
    CARD(8f, 6f, 6f),
    QUOTE(6f, 6f, 6f),
    COMPACT(0f, 0f, 0f),
    BOTTOM_INFO(12f, 8f, 6f),
    NONE(0f, 0f, 0f),
}

class BubbleDrawable(
    private val density: Float,
    isMe: Boolean,
    hasTail: Boolean,
    @ColorInt fillColor: Int,
    cornerRadiusPx: Float = DEFAULT_CORNER_RADIUS_DP * density,
    tailWidthPx: Float = DEFAULT_TAIL_WIDTH_DP * density,
    tailHeightPx: Float = DEFAULT_TAIL_HEIGHT_DP * density,
    corners: BubbleCorners = BubbleCorners.ALL,
    paddingStyle: BubblePadding = BubblePadding.TEXT,
    reserveTailSpace: Boolean = true,
) : Drawable() {

    constructor(
        context: Context,
        isMe: Boolean,
        hasTail: Boolean,
        @ColorInt fillColor: Int,
        corners: BubbleCorners = BubbleCorners.ALL,
        paddingStyle: BubblePadding = BubblePadding.TEXT,
        reserveTailSpace: Boolean = true,
    ) : this(
        density = context.resources.displayMetrics.density,
        isMe = isMe,
        hasTail = hasTail,
        fillColor = fillColor,
        cornerRadiusPx = context.dpToPx(DEFAULT_CORNER_RADIUS_DP).toFloat(),
        tailWidthPx = context.dpToPx(DEFAULT_TAIL_WIDTH_DP).toFloat(),
        tailHeightPx = context.dpToPx(DEFAULT_TAIL_HEIGHT_DP).toFloat(),
        corners = corners,
        paddingStyle = paddingStyle,
        reserveTailSpace = reserveTailSpace,
    )

    var isMe: Boolean = isMe
        private set
    var hasTail: Boolean = hasTail
        private set
    @ColorInt
    var fillColor: Int = fillColor
        private set
    var cornerRadiusPx: Float = cornerRadiusPx
        private set
    var tailWidthPx: Float = tailWidthPx
        private set
    var tailHeightPx: Float = tailHeightPx
        private set
    var corners: BubbleCorners = corners
        private set
    var paddingStyle: BubblePadding = paddingStyle
        private set
    var reserveTailSpace: Boolean = reserveTailSpace
        private set

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val path = Path()
    private val bodyRect = RectF()
    private val radii = FloatArray(8)

    private var pathDirty = true
    private var cachedLeft = Int.MIN_VALUE
    private var cachedTop = Int.MIN_VALUE
    private var cachedRight = Int.MIN_VALUE
    private var cachedBottom = Int.MIN_VALUE
    private var cachedTailOnRight = false
    internal var pathBuildCount: Int = 0
        private set

    fun update(
        isMe: Boolean = this.isMe,
        hasTail: Boolean = this.hasTail,
        @ColorInt fillColor: Int = this.fillColor,
        corners: BubbleCorners = this.corners,
        paddingStyle: BubblePadding = this.paddingStyle,
        reserveTailSpace: Boolean = this.reserveTailSpace,
    ): Boolean {
        val geometryChanged =
            this.isMe != isMe ||
                this.hasTail != hasTail ||
                this.corners != corners ||
                this.reserveTailSpace != reserveTailSpace
        val paddingChanged =
            this.isMe != isMe ||
                this.paddingStyle != paddingStyle ||
                this.reserveTailSpace != reserveTailSpace
        val colorChanged = this.fillColor != fillColor

        if (!geometryChanged && !paddingChanged && !colorChanged) {
            return false
        }

        this.isMe = isMe
        this.hasTail = hasTail
        this.fillColor = fillColor
        this.corners = corners
        this.paddingStyle = paddingStyle
        this.reserveTailSpace = reserveTailSpace
        paint.color = fillColor

        if (geometryChanged) {
            pathDirty = true
        }
        invalidateSelf()
        return paddingChanged
    }

    fun isTailOnRight(): Boolean {
        val isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        return if (isRtl) !isMe else isMe
    }

    override fun isAutoMirrored(): Boolean = true

    override fun onLayoutDirectionChanged(layoutDirection: Int): Boolean {
        pathDirty = true
        invalidateSelf()
        return true
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        pathDirty = true
    }

    override fun getPadding(padding: Rect): Boolean {
        if (paddingStyle == BubblePadding.NONE && !reserveTailSpace) {
            padding.set(0, 0, 0, 0)
            return false
        }
        val horizontal = (paddingStyle.contentHorizontalDp * density).roundToInt()
        val top = (paddingStyle.contentTopDp * density).roundToInt()
        val bottom = (paddingStyle.contentBottomDp * density).roundToInt()
        val tailInset = if (reserveTailSpace && paddingStyle != BubblePadding.NONE) {
            tailWidthPx.roundToInt()
        } else {
            0
        }
        if (isTailOnRight()) {
            padding.set(horizontal, top, horizontal + tailInset, bottom)
        } else {
            padding.set(horizontal + tailInset, top, horizontal, bottom)
        }
        return padding.left != 0 || padding.top != 0 || padding.right != 0 || padding.bottom != 0
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        ensurePath(b)
        canvas.drawPath(path, paint)
    }

    internal fun ensurePath(b: Rect = bounds): Path {
        val tailOnRight = isTailOnRight()
        if (!pathDirty &&
            cachedLeft == b.left &&
            cachedTop == b.top &&
            cachedRight == b.right &&
            cachedBottom == b.bottom &&
            cachedTailOnRight == tailOnRight
        ) {
            return path
        }
        rebuildPath(b, tailOnRight)
        cachedLeft = b.left
        cachedTop = b.top
        cachedRight = b.right
        cachedBottom = b.bottom
        cachedTailOnRight = tailOnRight
        pathDirty = false
        pathBuildCount++
        return path
    }

    private fun rebuildPath(b: Rect, tailOnRight: Boolean) {
        path.reset()
        val left = b.left.toFloat()
        val top = b.top.toFloat()
        val right = b.right.toFloat()
        val bottom = b.bottom.toFloat()
        val width = right - left
        val height = bottom - top
        if (width <= 0f || height <= 0f) return

        val effectiveTailWidth = if (reserveTailSpace || hasTail) {
            tailWidthPx.coerceAtMost(width * 0.25f)
        } else {
            0f
        }
        val bodyLeft = if (tailOnRight) left else left + effectiveTailWidth
        val bodyRight = if (tailOnRight) right - effectiveTailWidth else right
        val bodyWidth = (bodyRight - bodyLeft).coerceAtLeast(0f)
        if (bodyWidth <= 0f) return

        val maxRadius = when (corners) {
            BubbleCorners.ALL -> min(bodyWidth, height) / 2f
            BubbleCorners.TOP_ONLY, BubbleCorners.BOTTOM_ONLY -> min(bodyWidth / 2f, height)
        }
        val r = cornerRadiusPx.coerceAtMost(maxRadius).coerceAtLeast(0f)
        val rTop = if (corners == BubbleCorners.ALL || corners == BubbleCorners.TOP_ONLY) r else 0f
        val rBottom = if (corners == BubbleCorners.ALL || corners == BubbleCorners.BOTTOM_ONLY) r else 0f

        val drawTail = hasTail && corners != BubbleCorners.TOP_ONLY && effectiveTailWidth > 0f
        bodyRect.set(bodyLeft, top, bodyRight, bottom)
        radii[0] = rTop
        radii[1] = rTop
        radii[2] = rTop
        radii[3] = rTop
        radii[4] = rBottom
        radii[5] = rBottom
        radii[6] = rBottom
        radii[7] = rBottom
        // Body and tail share one winding direction so the non-zero fill renders their union.
        val direction = if (tailOnRight) Path.Direction.CW else Path.Direction.CCW
        path.addRoundRect(bodyRect, radii, direction)
        if (!drawTail) return

        val unitY = (tailHeightPx / TAIL_SPEC_HEIGHT).coerceAtMost(height / TAIL_SPEC_TOP_OFFSET)
        val unitX = effectiveTailWidth / TAIL_SPEC_OUTSET
        if (tailOnRight) {
            addTail(bodyRight, bottom, unitX, unitY)
        } else {
            addTail(bodyLeft, bottom, -unitX, unitY)
        }
    }

    // Figma tail vector (27x12): x = 19 is the body edge, y = 0 sits 16 above the body bottom.
    private fun addTail(
        edgeX: Float,
        bottom: Float,
        unitX: Float,
        unitY: Float,
    ) {
        val originY = bottom - TAIL_SPEC_TOP_OFFSET * unitY
        fun x(v: Float) = edgeX + (v - TAIL_SPEC_EDGE) * unitX
        fun y(v: Float) = originY + v * unitY
        path.moveTo(x(19f), y(0f))
        path.cubicTo(x(20f), y(4f), x(22.2732f), y(6.4332f), x(26.2761f), y(7.98577f))
        path.cubicTo(x(27.0924f), y(8.30238f), x(27.2845f), y(9.43376f), x(26.5089f), y(9.8397f))
        path.cubicTo(x(23.9584f), y(11.1745f), x(21.0676f), y(11.9491f), x(18f), y(11.9976f))
        path.cubicTo(x(17.898f), y(11.9992f), x(17.7959f), y(12f), x(17.6935f), y(12f))
        path.cubicTo(x(9.66099f), y(12f), x(2.79106f), y(7.02918f), x(0f), y(0f))
        path.close()
    }

    override fun setAlpha(alpha: Int) {
        if (paint.alpha != alpha) {
            paint.alpha = alpha
            invalidateSelf()
        }
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        const val DEFAULT_CORNER_RADIUS_DP = 16f
        const val DEFAULT_TAIL_WIDTH_DP = 8f
        const val DEFAULT_TAIL_HEIGHT_DP = 12f
        private const val TAIL_SPEC_EDGE = 19f
        private const val TAIL_SPEC_OUTSET = 8.2845f
        private const val TAIL_SPEC_HEIGHT = 12f
        private const val TAIL_SPEC_TOP_OFFSET = 16f
    }
}
