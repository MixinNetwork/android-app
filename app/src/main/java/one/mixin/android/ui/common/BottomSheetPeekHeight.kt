package one.mixin.android.ui.common

import android.content.Context
import android.view.View
import androidx.core.view.ViewCompat
import one.mixin.android.extension.getSafeAreaInsetsTop
import one.mixin.android.extension.isActivityEmbedded
import one.mixin.android.widget.bottomSheetHeight
import one.mixin.android.widget.isExpandedSheetScreen
import one.mixin.android.widget.resolveBottomSheetBottomInset

internal fun Context.resolveBottomSheetPeekHeight(
    view: View,
    contentHeight: Int,
    includeBottomInset: Boolean = true,
): Int {
    if (contentHeight <= 0) return 0
    val expanded = isExpandedSheetScreen()
    val constrainedHeight = expanded || isActivityEmbedded()
    if (!includeBottomInset) return if (constrainedHeight) contentHeight.coerceAtMost(bottomSheetHeight()) else contentHeight

    val screenHeight = bottomSheetHeight()
    val topInset = view.getSafeAreaInsetsTop()
    val fullHeight = screenHeight - topInset
    val sheetView = view.parent as? View
    val appliedBottomInset = sheetView?.paddingBottom ?: 0
    val availableHeight = (sheetView?.parent as? View)?.height ?: fullHeight
    val consumedBottomInset = (fullHeight - availableHeight).coerceAtLeast(0)
    val windowBottomInset =
        ViewCompat.getRootWindowInsets(view)
            ?.let { resolveBottomSheetBottomInset(this, it) }
            ?: 0
    val remainingBottomInset = (windowBottomInset - consumedBottomInset).coerceAtLeast(0)
    val bottomInset =
        if (contentHeight < fullHeight) {
            maxOf(appliedBottomInset, remainingBottomInset)
        } else {
            0
        }

    return (contentHeight + bottomInset).coerceAtMost(if (constrainedHeight) availableHeight.coerceAtLeast(0) else screenHeight)
}
