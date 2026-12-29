package one.mixin.android.widget

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Rect
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.camera.core.AspectRatio
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.window.embedding.EmbeddingBackend
import androidx.window.embedding.EmbeddingBackendDecorator
import androidx.window.layout.WindowMetrics
import androidx.window.layout.WindowMetricsCalculator
import androidx.window.layout.WindowMetricsCalculatorDecorator
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.ui.common.BaseActivity
import one.mixin.android.util.mlkit.scan.camera.config.resolveCameraAspectRatio
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [35], qualifiers = "sw600dp-w900dp-h800dp-mdpi")
@SuppressLint("RestrictedApi")
class BottomSheetFoldableCenteringTest {
    @Test
    fun centeredSheetBoundsAvoidsStatusBarCutoutAndTaskbarWithoutDoubleTopOffset() {
        // Edge-to-edge unfolded Galaxy Z Fold style: decor is 900x800, status bar/cutout top=40, taskbar bottom=72.
        // container already applied topMargin=40, so coordinator is at y=40 with height=760.
        val frame = computeCenteredSheetBounds(
            parentWidth = 900,
            parentHeight = 760,
            parentLocationOnScreenX = 0,
            parentLocationOnScreenY = 40,
            visibleDisplayFrame = Rect(0, 0, 900, 800),
            decorLocationOnScreenX = 0,
            decorLocationOnScreenY = 0,
            decorWidth = 900,
            decorHeight = 800,
            safeInsets = Insets.of(0, 40, 0, 72),
            margin = 24,
            maxWidth = 560,
            cardHeight = 700,
        )

        // Safe area inside coordinator is y in [0, 688] -> availableHeight = 688 - 48 = 640.
        assertEquals(560, frame.width)
        assertEquals(170, frame.left)
        assertEquals(640, frame.maxHeight)
        assertEquals(24, frame.top)
        assertEquals(664, frame.top + frame.maxHeight)
    }

    @Test
    fun centeredSheetBoundsHandlesEmptyVisibleFrameAndVerticalHingePane() {
        val frame = computeCenteredSheetBounds(
            parentWidth = 500,
            parentHeight = 760,
            parentLocationOnScreenX = 400,
            parentLocationOnScreenY = 40,
            visibleDisplayFrame = Rect(),
            decorLocationOnScreenX = 0,
            decorLocationOnScreenY = 0,
            decorWidth = 900,
            decorHeight = 800,
            safeInsets = Insets.of(0, 40, 20, 60),
            margin = 24,
            maxWidth = 560,
            cardHeight = 300,
        )

        // Safe right in parent coordinates is min(500, 900 - 20 - 400) = 480; left = 0.
        assertEquals(432, frame.width)
        assertEquals(24, frame.left)
        assertEquals(652, frame.maxHeight)
        // Vertically centered inside [0, 700] with cardHeight=300 -> (700 - 300) / 2 = 200.
        assertEquals(200, frame.top)
    }

    @Test
    fun bottomSheetBottomInsetClearsTaskbarOnExpandedAndEmbeddedWindows() {
        var bounds = Rect(0, 0, 400, 800)
        var embedded = false
        EmbeddingBackend.overrideDecorator(object : EmbeddingBackendDecorator {
            override fun decorate(embeddingBackend: EmbeddingBackend): EmbeddingBackend =
                object : EmbeddingBackend by embeddingBackend {
                    override fun isActivityEmbedded(activity: Activity) = embedded
                }
        })
        WindowMetricsCalculator.overrideDecorator(object : WindowMetricsCalculatorDecorator {
            override fun decorate(calculator: WindowMetricsCalculator): WindowMetricsCalculator =
                object : WindowMetricsCalculator by calculator {
                    override fun computeCurrentWindowMetrics(context: Context) = WindowMetrics(bounds, 1f)
                    override fun computeCurrentWindowMetrics(activity: Activity) = WindowMetrics(bounds, 1f)
                }
        })
        val controller = Robolectric.buildActivity(BaseActivity::class.java).setup()
        try {
            val activity = controller.get()
            val gestureInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 24))
                .setInsets(WindowInsetsCompat.Type.tappableElement(), Insets.NONE)
                .build()
            val taskbarInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 64))
                .setInsets(WindowInsetsCompat.Type.tappableElement(), Insets.of(0, 0, 0, 48))
                .build()

            // Compact phone with gesture nav keeps 0 bottom inset.
            assertEquals(0, resolveBottomSheetBottomInset(activity, gestureInsets))
            // Compact phone with 3-button nav clears the full navigation bar.
            assertEquals(64, resolveBottomSheetBottomInset(activity, taskbarInsets))

            // Embedded foldable split pane clears taskbar even when tappableElement is 0.
            embedded = true
            assertEquals(24, resolveBottomSheetBottomInset(activity, gestureInsets))
            assertEquals(64, resolveBottomSheetBottomInset(activity, taskbarInsets))

            // Expanded unfolded screen also clears taskbar.
            embedded = false
            bounds = Rect(0, 0, 900, 800)
            assertEquals(24, resolveBottomSheetBottomInset(activity, gestureInsets))
        } finally {
            controller.pause().stop().destroy()
            EmbeddingBackend.reset()
            WindowMetricsCalculator.reset()
        }
    }

    @Test
    fun classicBottomSheetKeepsFullScrimAndCentersWithinHorizontalInsets() {
        var bounds = Rect(0, 0, 900, 800)
        WindowMetricsCalculator.overrideDecorator(object : WindowMetricsCalculatorDecorator {
            override fun decorate(calculator: WindowMetricsCalculator): WindowMetricsCalculator =
                object : WindowMetricsCalculator by calculator {
                    override fun computeCurrentWindowMetrics(context: Context) = WindowMetrics(bounds, 1f)
                    override fun computeCurrentWindowMetrics(activity: Activity) = WindowMetrics(bounds, 1f)
                }
        })
        val controller = Robolectric.buildActivity(BaseActivity::class.java).setup()
        val activity = controller.get()
        MixinApplication.appContext = activity.applicationContext
        val content = FrameLayout(activity).apply { minimumHeight = 300 }
        val dialog = BottomSheet.Builder(activity, needFocus = true, softInputResize = true, centerOnExpandedScreen = false)
            .setCustomView(content)
            .create()
        try {
            dialog.show()
            val sheet = content.parent as View
            val scrim = sheet.parent as View
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(100, 40, 20, 48))
                .build()
            scrim.dispatchApplyWindowInsets(insets.toWindowInsets()!!)
            scrim.measure(
                View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            )
            scrim.layout(0, 0, scrim.measuredWidth, scrim.measuredHeight)

            // Scrim must cover the entire window width; sheet is capped at 640dp and centered inside [100, 880].
            assertEquals(900, scrim.measuredWidth)
            assertEquals(640, sheet.measuredWidth)
            assertEquals(100 + (780 - 640) / 2, sheet.left)
            assertEquals(sheet.left + 640, sheet.right)
            assertTrue(sheet.right <= 880)
        } finally {
            dialog.dismiss()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            controller.pause().stop().destroy()
            WindowMetricsCalculator.reset()
        }
    }

    @Test
    fun mixinBottomSheetDialogDoesNotShrinkEmbeddedPaneAndUpdatesOnUnfold() {
        var bounds = Rect(0, 0, 480, 800)
        var embedded = true
        EmbeddingBackend.overrideDecorator(object : EmbeddingBackendDecorator {
            override fun decorate(embeddingBackend: EmbeddingBackend): EmbeddingBackend =
                object : EmbeddingBackend by embeddingBackend {
                    override fun isActivityEmbedded(activity: Activity) = embedded
                }
        })
        WindowMetricsCalculator.overrideDecorator(object : WindowMetricsCalculatorDecorator {
            override fun decorate(calculator: WindowMetricsCalculator): WindowMetricsCalculator =
                object : WindowMetricsCalculator by calculator {
                    override fun computeCurrentWindowMetrics(context: Context) = WindowMetrics(bounds, 1f)
                    override fun computeCurrentWindowMetrics(activity: Activity) = WindowMetrics(bounds, 1f)
                }
        })
        val controller = Robolectric.buildActivity(BaseActivity::class.java).setup()
        val activity = controller.get()
        MixinApplication.appContext = activity.applicationContext
        val dialog = MixinBottomSheetDialog(activity, R.style.MixinBottomSheet)
        try {
            dialog.setContentView(FrameLayout(activity).apply { minimumHeight = 300 })
            dialog.show()
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)!!
            val container = dialog.findViewById<View>(com.google.android.material.R.id.container)!!
            assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, sheet.layoutParams.width)
            val lp = sheet.layoutParams as CoordinatorLayout.LayoutParams
            assertEquals(Gravity.CENTER_HORIZONTAL, lp.gravity and Gravity.HORIZONTAL_GRAVITY_MASK)

            // Transition to full unfolded window -> container width changes, sheet stays centered and capped to 640dp.
            embedded = false
            bounds = Rect(0, 0, 900, 800)
            container.measure(
                View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            )
            container.layout(0, 0, 900, 800)
            assertEquals(640, sheet.measuredWidth)
            assertEquals((900 - 640) / 2, sheet.left)
        } finally {
            dialog.dismiss()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            controller.pause().stop().destroy()
            EmbeddingBackend.reset()
            WindowMetricsCalculator.reset()
        }
    }

    @Test
    fun adaptiveBottomSheetDialogTransitionsBetweenFoldedAndUnfolded() {
        var bounds = Rect(0, 0, 400, 800)
        WindowMetricsCalculator.overrideDecorator(object : WindowMetricsCalculatorDecorator {
            override fun decorate(calculator: WindowMetricsCalculator): WindowMetricsCalculator =
                object : WindowMetricsCalculator by calculator {
                    override fun computeCurrentWindowMetrics(context: Context) = WindowMetrics(bounds, 1f)
                    override fun computeCurrentWindowMetrics(activity: Activity) = WindowMetrics(bounds, 1f)
                }
        })
        val controller = Robolectric.buildActivity(BaseActivity::class.java).setup()
        val activity = controller.get()
        MixinApplication.appContext = activity.applicationContext
        val dialog = AdaptiveBottomSheetDialog(activity, R.style.AppTheme_Dialog, centerOnExpandedScreen = true)
        try {
            dialog.setContentView(FrameLayout(activity).apply { minimumHeight = 300 })
            dialog.show()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(dialog.isCentered)

            // Unfold while dialog is open -> enters centered card mode.
            bounds = Rect(0, 0, 900, 800)
            val container = dialog.findViewById<View>(com.google.android.material.R.id.container)!!
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)!!
            container.measure(
                View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            )
            container.layout(0, 0, 900, 800)
            dialog.updatePosition()
            assertTrue(dialog.isCentered)
            assertEquals(560, sheet.layoutParams.width)

            // Fold back -> exits centered mode and restores MATCH_PARENT width.
            bounds = Rect(0, 0, 400, 800)
            dialog.updatePosition()
            assertFalse(dialog.isCentered)
            assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, sheet.layoutParams.width)
        } finally {
            dialog.dismiss()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            controller.pause().stop().destroy()
            WindowMetricsCalculator.reset()
        }
    }

    @Test
    fun cameraAspectRatioSelects4By3ForSquareFoldableAnd16By9ForTallPhone() {
        assertEquals(AspectRatio.RATIO_4_3, resolveCameraAspectRatio(2208, 1840))
        assertEquals(AspectRatio.RATIO_4_3, resolveCameraAspectRatio(1800, 1600))
        assertEquals(AspectRatio.RATIO_16_9, resolveCameraAspectRatio(1080, 2400))
        assertEquals(AspectRatio.RATIO_16_9, resolveCameraAspectRatio(540, 1200))
    }
}
