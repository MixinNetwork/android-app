package one.mixin.android.widget

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updateMargins
import androidx.core.view.updatePadding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.internal.ViewUtils.doOnApplyWindowInsets
import one.mixin.android.extension.isActivityEmbedded

internal fun resolveBottomSheetBottomInset(
    context: Context,
    windowInsets: WindowInsetsCompat,
): Int {
    val tappableBottom = windowInsets.getInsets(WindowInsetsCompat.Type.tappableElement()).bottom
    val navBottom = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
    return if (tappableBottom > 0 || context.isExpandedSheetScreen() || context.isActivityEmbedded()) {
        maxOf(tappableBottom, navBottom)
    } else {
        tappableBottom
    }
}

internal fun BottomSheetDialog.applyBottomSheetContainerInsets(
    transparentStatusBar: Boolean = false,
    applyBottomInsetToSheet: Boolean = true,
) {
    findViewById<View>(com.google.android.material.R.id.container)?.apply {
        fitsSystemWindows = false
        doOnApplyWindowInsets(this) { insetView, windowInsets, initialMargins ->
            val topInset = if (transparentStatusBar) {
                0
            } else {
                val systemBars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
                val displayCutout = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout())
                maxOf(systemBars.top, displayCutout.top)
            }
            insetView.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                updateMargins(top = initialMargins.top + topInset)
            }
            windowInsets
        }
    }

    findViewById<View>(com.google.android.material.R.id.coordinator)?.fitsSystemWindows = false
    findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.apply {
        fitsSystemWindows = false
        doOnApplyWindowInsets(this) { insetView, windowInsets, initialPadding ->
            val bottomInset = resolveBottomSheetBottomInset(context, windowInsets)
            insetView.updatePadding(
                bottom = if (applyBottomInsetToSheet) initialPadding.bottom + bottomInset else initialPadding.bottom,
            )
            windowInsets
        }
    }
}
