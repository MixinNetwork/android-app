package one.mixin.android.widget.bubble

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [29])
class BubbleDrawableTest {
    @Test
    fun paddingReservesTailWidthAndMirrorsInRtl() {
        val density = 2f
        val rect = Rect()

        val outgoing = BubbleDrawable(
            density = density,
            isMe = true,
            hasTail = true,
            fillColor = 0xFF3D75E3.toInt(),
            paddingStyle = BubblePadding.TEXT,
            reserveTailSpace = true,
        )
        outgoing.layoutDirection = View.LAYOUT_DIRECTION_LTR
        assertTrue(outgoing.getPadding(rect))
        assertEquals(24, rect.left)
        assertEquals(16, rect.top)
        assertEquals(40, rect.right) // 12dp + 8dp tail
        assertEquals(12, rect.bottom)

        outgoing.layoutDirection = View.LAYOUT_DIRECTION_RTL
        assertTrue(outgoing.getPadding(rect))
        assertEquals(40, rect.left) // mirrored tail gutter on left
        assertEquals(16, rect.top)
        assertEquals(24, rect.right)
        assertEquals(12, rect.bottom)

        val incoming = BubbleDrawable(
            density = density,
            isMe = false,
            hasTail = false,
            fillColor = Color.WHITE,
            paddingStyle = BubblePadding.CARD,
            reserveTailSpace = true,
        )
        incoming.layoutDirection = View.LAYOUT_DIRECTION_LTR
        assertTrue(incoming.getPadding(rect))
        assertEquals(32, rect.left) // 8dp + 8dp reserved tail gutter
        assertEquals(12, rect.top)
        assertEquals(16, rect.right)
        assertEquals(12, rect.bottom)

        incoming.layoutDirection = View.LAYOUT_DIRECTION_RTL
        assertTrue(incoming.getPadding(rect))
        assertEquals(16, rect.left)
        assertEquals(32, rect.right)

        val noneNoTail = BubbleDrawable(
            density = density,
            isMe = true,
            hasTail = false,
            fillColor = Color.WHITE,
            paddingStyle = BubblePadding.NONE,
            reserveTailSpace = false,
        )
        assertFalse(noneNoTail.getPadding(rect))
        assertEquals(Rect(0, 0, 0, 0), rect)
    }

    @Test
    fun pathIsCachedAcrossRepeatedDrawsAndRebuiltOnGeometryOrDirectionChange() {
        val drawable = BubbleDrawable(
            density = 2f,
            isMe = true,
            hasTail = true,
            fillColor = 0xFF3D75E3.toInt(),
        )
        drawable.layoutDirection = View.LAYOUT_DIRECTION_LTR
        drawable.setBounds(0, 0, 240, 96)

        val bitmap = Bitmap.createBitmap(240, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        drawable.draw(canvas)
        assertEquals(1, drawable.pathBuildCount)

        // Repeated draws with identical bounds and config must reuse cached Path.
        drawable.draw(canvas)
        drawable.draw(canvas)
        assertEquals(1, drawable.pathBuildCount)

        // Color-only updates must not rebuild Path.
        assertFalse(drawable.update(fillColor = Color.WHITE))
        drawable.draw(canvas)
        assertEquals(1, drawable.pathBuildCount)

        // Tail change rebuilds Path once.
        drawable.update(hasTail = false)
        drawable.draw(canvas)
        assertEquals(2, drawable.pathBuildCount)

        // Direction change rebuilds Path once.
        drawable.layoutDirection = View.LAYOUT_DIRECTION_RTL
        drawable.draw(canvas)
        assertEquals(3, drawable.pathBuildCount)

        // Bounds change rebuilds Path once.
        drawable.setBounds(0, 0, 300, 120)
        drawable.draw(canvas)
        assertEquals(4, drawable.pathBuildCount)
    }

    @Test
    fun tailProtrudesToCorrectSideAndMirrorsInRtl() {
        val density = 2f // 8dp tail = 16px
        val bounds = Rect(0, 0, 200, 100)
        val pathBounds = RectF()

        val outgoingTail = BubbleDrawable(
            density = density,
            isMe = true,
            hasTail = true,
            fillColor = 0xFF3D75E3.toInt(),
            reserveTailSpace = true,
        )
        outgoingTail.layoutDirection = View.LAYOUT_DIRECTION_LTR
        outgoingTail.ensurePath(bounds).computeBounds(pathBounds, true)
        assertEquals(0f, pathBounds.left, 0.5f)
        assertEquals(200f, pathBounds.right, 0.5f)

        // Without tail (but reserving tail space), body stops 16px short of right edge.
        outgoingTail.update(hasTail = false)
        outgoingTail.ensurePath(bounds).computeBounds(pathBounds, true)
        assertEquals(0f, pathBounds.left, 0.5f)
        assertEquals(184f, pathBounds.right, 0.5f)

        // In RTL, outgoing tail mirrors to left edge.
        outgoingTail.update(hasTail = true)
        outgoingTail.layoutDirection = View.LAYOUT_DIRECTION_RTL
        outgoingTail.ensurePath(bounds).computeBounds(pathBounds, true)
        assertEquals(0f, pathBounds.left, 0.5f)
        assertEquals(200f, pathBounds.right, 0.5f)

        outgoingTail.update(hasTail = false)
        outgoingTail.ensurePath(bounds).computeBounds(pathBounds, true)
        assertEquals(16f, pathBounds.left, 0.5f)
        assertEquals(200f, pathBounds.right, 0.5f)
    }

    @Test
    fun topOnlySuppressesTailAndBottomOnlyDrawsTail() {
        val density = 2f
        val bounds = Rect(0, 0, 200, 100)
        val pathBounds = RectF()

        val drawable = BubbleDrawable(
            density = density,
            isMe = true,
            hasTail = true,
            fillColor = 0xFF3D75E3.toInt(),
            corners = BubbleCorners.TOP_ONLY,
            reserveTailSpace = true,
        )
        drawable.layoutDirection = View.LAYOUT_DIRECTION_LTR
        drawable.ensurePath(bounds).computeBounds(pathBounds, true)
        assertEquals(184f, pathBounds.right, 0.5f)

        drawable.update(corners = BubbleCorners.BOTTOM_ONLY)
        drawable.ensurePath(bounds).computeBounds(pathBounds, true)
        assertEquals(200f, pathBounds.right, 0.5f)
    }
}
