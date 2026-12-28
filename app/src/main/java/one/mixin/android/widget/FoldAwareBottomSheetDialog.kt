package one.mixin.android.widget

import android.content.Context
import android.view.Gravity
import android.view.View
import androidx.coordinatorlayout.widget.CoordinatorLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Job
import one.mixin.android.R
import one.mixin.android.extension.findFragmentActivityOrNull
import one.mixin.android.util.avoidBottomSheetFolds

class FoldAwareBottomSheetDialog(
    context: Context,
    theme: Int,
) : BottomSheetDialog(context, theme) {
    private var foldJob: Job? = null
    private var containerView: View? = null
    private val layoutListener =
        View.OnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                updateAdaptiveLayout()
            }
        }

    private fun updateAdaptiveLayout() {
        findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
            val params = sheet.layoutParams as? CoordinatorLayout.LayoutParams
            if (params != null && (params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) != Gravity.CENTER_HORIZONTAL) {
                params.gravity = (params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK.inv()) or Gravity.CENTER_HORIZONTAL
                sheet.layoutParams = params
            }
            if (context.isExpandedSheetScreen()) {
                val maxWidth = context.resources.getDimensionPixelSize(R.dimen.adaptive_sheet_max_width)
                if (behavior.maxWidth != maxWidth) {
                    behavior.maxWidth = maxWidth
                    sheet.requestLayout()
                }
            }
        }
        if (context.isExpandedSheetScreen()) {
            if (foldJob == null) {
                val activity = context.findFragmentActivityOrNull() ?: return
                val container = containerView ?: return
                foldJob = activity.avoidBottomSheetFolds(activity, container)
            }
        } else if (foldJob != null) {
            foldJob?.cancel()
            foldJob = null
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyBottomSheetContainerInsets()
        containerView = findViewById<View>(com.google.android.material.R.id.container)?.also { container ->
            container.removeOnLayoutChangeListener(layoutListener)
            container.addOnLayoutChangeListener(layoutListener)
        }
        updateAdaptiveLayout()
    }

    override fun onDetachedFromWindow() {
        containerView?.removeOnLayoutChangeListener(layoutListener)
        containerView = null
        foldJob?.cancel()
        foldJob = null
        super.onDetachedFromWindow()
    }
}
