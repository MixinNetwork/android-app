package one.mixin.android.widget

import one.mixin.android.extension.isWideScreen
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Outline
import android.graphics.Rect
import android.os.Bundle
import android.view.Gravity
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Job
import one.mixin.android.R
import one.mixin.android.extension.backgroundDrawable
import one.mixin.android.extension.displayMetrics
import one.mixin.android.extension.enableWideColorGamutIfSupported
import one.mixin.android.extension.findFragmentActivityOrNull
import one.mixin.android.extension.isActivityEmbedded
import one.mixin.android.extension.isTablet
import one.mixin.android.extension.windowHeight
import one.mixin.android.extension.windowWidth
import one.mixin.android.util.avoidBottomSheetFolds
import kotlin.math.abs

class MixinBottomSheetDialog(
    context: Context,
    theme: Int,
    val transparentStatusBar: Boolean = false,
    private val applyBottomInsetToSheet: Boolean = true,
    private val allowTabletop: Boolean = false,
) : BottomSheetDialog(context, theme) {
    companion object {
        const val BACK_DRAWABLE_ALPHA = 51
    }

    private var foldJob: Job? = null

    private var startAnimationRunnable: Runnable? = null
    private var curSheetAnimation: AnimatorSet? = null
    private val backDrawable = ColorDrawable(-0x1000000)
    private var isDismissed = false
    private var isShown = false

    private lateinit var container: View
    private lateinit var sheetContainer: View
    private val containerLayoutListener =
        View.OnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                updateSheetWidth()
                updateFoldObserver()
            }
        }

    private fun updateSheetWidth() {
        if (!::sheetContainer.isInitialized) return
        val adaptiveMaxWidth = context.resources.getDimensionPixelSize(R.dimen.adaptive_sheet_max_width)
        val targetWidth =
            when {
                context.isExpandedSheetScreen() || context.isActivityEmbedded() -> {
                    if (behavior.maxWidth != adaptiveMaxWidth) {
                        behavior.maxWidth = adaptiveMaxWidth
                    }
                    ViewGroup.LayoutParams.MATCH_PARENT
                }
                context.isWideScreen() -> {
                    val widthPx = context.windowWidth().takeIf { it > 0 } ?: context.displayMetrics.widthPixels
                    (widthPx * 0.5).toInt()
                }
                context.isTablet() -> {
                    val widthPx = context.windowWidth().takeIf { it > 0 } ?: context.displayMetrics.widthPixels
                    (widthPx * 0.8).toInt()
                }
                else -> ViewGroup.LayoutParams.MATCH_PARENT
            }
        var changed = false
        val params = sheetContainer.layoutParams
        if (params.width != targetWidth) {
            params.width = targetWidth
            changed = true
        }
        if (params is CoordinatorLayout.LayoutParams &&
            (params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) != Gravity.CENTER_HORIZONTAL
        ) {
            params.gravity = (params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK.inv()) or Gravity.CENTER_HORIZONTAL
            changed = true
        }
        if (changed) {
            sheetContainer.layoutParams = params
            sheetContainer.requestLayout()
        }
    }

    private fun updateFoldObserver() {
        if (context.isExpandedSheetScreen()) {
            if (foldJob == null) {
                context.findFragmentActivityOrNull()?.let { activity ->
                    findViewById<View>(com.google.android.material.R.id.container)?.let { containerView ->
                        foldJob = activity.avoidBottomSheetFolds(activity, containerView, allowTabletop)
                    }
                }
            }
        } else if (foldJob != null) {
            foldJob?.cancel()
            foldJob = null
        }
    }

    override fun setContentView(view: View) {
        super.setContentView(view)
        window?.enableWideColorGamutIfSupported()
        container = window!!.findViewById(com.google.android.material.R.id.container)
        container.backgroundDrawable = backDrawable
        backDrawable.alpha = 0
        sheetContainer = window!!.findViewById(com.google.android.material.R.id.design_bottom_sheet)
        updateSheetWidth()
        behavior.isGestureInsetBottomIgnored = true
        behavior.addBottomSheetCallback(bottomSheetBehaviorCallback)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (::container.isInitialized) {
            container.removeOnLayoutChangeListener(containerLayoutListener)
            container.addOnLayoutChangeListener(containerLayoutListener)
        }
        updateSheetWidth()
        updateFoldObserver()
        applyBottomSheetContainerInsets(
            transparentStatusBar = transparentStatusBar,
            applyBottomInsetToSheet = applyBottomInsetToSheet,
        )
    }

    override fun onDetachedFromWindow() {
        if (::container.isInitialized) {
            container.removeOnLayoutChangeListener(containerLayoutListener)
        }
        foldJob?.cancel()
        foldJob = null
        super.onDetachedFromWindow()
    }

    override fun show() {
        try {
            super.show()
        } catch (ignored: Exception) {
        }
        if (!::sheetContainer.isInitialized) return
        // A lifecycle show after hide must not cancel the pending dismissal.
        if (isDismissed && curSheetAnimation != null) return
        isDismissed = false
        if (isShown) return
        cancelSheetAnimation()
        if (sheetContainer.measuredHeight == 0) {
            val windowWidth = context.windowWidth().takeIf { it > 0 } ?: context.displayMetrics.widthPixels
            val windowHeight = context.windowHeight().takeIf { it > 0 } ?: context.displayMetrics.heightPixels
            val sheetWidth =
                sheetContainer.layoutParams?.width?.takeIf { it > 0 }
                    ?: if (context.isExpandedSheetScreen()) {
                        minOf(
                            windowWidth,
                            context.resources.getDimensionPixelSize(R.dimen.adaptive_sheet_max_width),
                        )
                    } else {
                        windowWidth
                    }
            sheetContainer.measure(
                View.MeasureSpec.makeMeasureSpec(sheetWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(windowHeight, View.MeasureSpec.AT_MOST),
            )
        }
        backDrawable.alpha = 0
        sheetContainer.translationY = sheetContainer.measuredHeight.toFloat()
        startAnimationRunnable =
            object : Runnable {
                override fun run() {
                    if (startAnimationRunnable != this || isDismissed) {
                        return
                    }
                    startAnimationRunnable = null
                    startOpenAnimation()
                }
            }
        sheetContainer.post(startAnimationRunnable)
    }

    private fun startOpenAnimation() {
        if (isDismissed) {
            return
        }
        sheetContainer.visibility = View.VISIBLE
        container.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        sheetContainer.translationY = sheetContainer.measuredHeight.toFloat()
        val animatorSet = AnimatorSet()
        animatorSet.playTogether(
            ObjectAnimator.ofFloat(sheetContainer, "translationY", 0f),
            ObjectAnimator.ofInt(backDrawable, "alpha", BACK_DRAWABLE_ALPHA),
        )
        animatorSet.duration = 200
        animatorSet.startDelay = 20
        animatorSet.interpolator = DecelerateInterpolator()
        animatorSet.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (curSheetAnimation != null && curSheetAnimation == animation) {
                        curSheetAnimation = null
                        container.setLayerType(View.LAYER_TYPE_NONE, null)
                        isShown = true
                    }
                }

                override fun onAnimationCancel(animation: Animator) {
                    if (curSheetAnimation != null && curSheetAnimation == animation) {
                        curSheetAnimation = null
                    }
                }
            },
        )
        animatorSet.start()
        curSheetAnimation = animatorSet
    }

    override fun dismiss() {
        if (isDismissed) {
            return
        }
        isDismissed = true
        isShown = false
        dismissInternal()
    }

    private fun dismissInternal() {
        if (!::sheetContainer.isInitialized) return

        cancelSheetAnimation()
        val animatorSet = AnimatorSet()
        animatorSet.playTogether(
            ObjectAnimator.ofFloat(sheetContainer, "translationY", sheetContainer.measuredHeight.toFloat()),
            ObjectAnimator.ofInt(backDrawable, "alpha", 0),
        )
        animatorSet.duration = 180
        animatorSet.interpolator = AccelerateInterpolator()
        animatorSet.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (curSheetAnimation != null && curSheetAnimation == animation) {
                        sheetContainer.post {
                            curSheetAnimation = null
                            superDismiss()
                        }
                    }
                }

                override fun onAnimationCancel(animation: Animator) {
                    if (curSheetAnimation != null && curSheetAnimation == animation) {
                        curSheetAnimation = null
                    }
                }
            },
        )
        curSheetAnimation = animatorSet
        animatorSet.start()
    }

    private fun superDismiss() {
        try {
            super.dismiss()
        } catch (e: Exception) {
        }
    }

    private fun cancelSheetAnimation() {
        curSheetAnimation?.cancel()
        curSheetAnimation = null
    }

    private val bottomSheetBehaviorCallback =
        object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(
                bottomSheet: View,
                newState: Int,
            ) {
            }

            override fun onSlide(
                bottomSheet: View,
                slideOffset: Float,
            ) {
                val alpha =
                    if (slideOffset in 0.0..1.0) {
                        BACK_DRAWABLE_ALPHA
                    } else {
                        (BACK_DRAWABLE_ALPHA - abs(slideOffset) * BACK_DRAWABLE_ALPHA).toInt()
                    }
                backDrawable.alpha = alpha
            }
        }
}

internal class AdaptiveBottomSheetDialog(
    context: Context,
    theme: Int,
    private val centerOnExpandedScreen: Boolean = false,
) : BottomSheetDialog(context, theme) {
    private var foldJob: Job? = null
    var isCentered = false
        private set
    private var closing = false
    private var originalWindowAnimations = 0
    private var originalPeekHeight = 0
    private var originalFitToContents = true
    private var originalDraggable = true
    private var originalPaddingBottom = 0
    private var originalWindowHeight = ViewGroup.LayoutParams.MATCH_PARENT
    private var originalWindowGravity = Gravity.BOTTOM
    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        updatePosition()
        true
    }
    private var sheet: View? = null
    private var coordinator: View? = null
    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updatePosition() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.enableWideColorGamutIfSupported()
        originalWindowAnimations = window?.attributes?.windowAnimations ?: 0
        if (centerOnExpandedScreen && context.isExpandedSheetScreen()) {
            window?.setWindowAnimations(R.style.DialogNoAnimation)
        }
    }

    private fun updateFoldObserver() {
        if (context.isExpandedSheetScreen()) {
            if (foldJob == null) {
                val activity = context.findFragmentActivityOrNull() ?: return
                findViewById<View>(com.google.android.material.R.id.container)?.let { container ->
                    foldJob = activity.avoidBottomSheetFolds(activity, container)
                }
            }
        } else if (foldJob != null) {
            foldJob?.cancel()
            foldJob = null
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyBottomSheetContainerInsets()
        updateFoldObserver()
        sheet = findViewById(com.google.android.material.R.id.design_bottom_sheet)
        coordinator = findViewById(com.google.android.material.R.id.coordinator)
        originalPeekHeight = behavior.peekHeight
        originalFitToContents = behavior.isFitToContents
        originalDraggable = behavior.isDraggable
        originalPaddingBottom = sheet?.paddingBottom ?: 0
        sheet?.removeOnLayoutChangeListener(layoutListener)
        sheet?.addOnLayoutChangeListener(layoutListener)
        coordinator?.removeOnLayoutChangeListener(layoutListener)
        coordinator?.addOnLayoutChangeListener(layoutListener)
        if (centerOnExpandedScreen) {
            coordinator?.viewTreeObserver?.removeOnPreDrawListener(preDrawListener)
            coordinator?.viewTreeObserver?.addOnPreDrawListener(preDrawListener)
            sheet?.let { card ->
                ViewCompat.setOnApplyWindowInsetsListener(card) { view, insets ->
                    val bottom = if (context.isExpandedSheetScreen()) {
                        0
                    } else {
                        originalPaddingBottom + resolveBottomSheetBottomInset(context, insets)
                    }
                    view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, bottom)
                    view.post { updatePosition() }
                    insets
                }
            }
        }
        updatePosition()
        if (isCentered) {
            sheet?.apply {
                alpha = 0f
                scaleX = 0.92f
                scaleY = 0.92f
                animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200).start()
            }
        }
    }

    fun updatePosition() {
        updateFoldObserver()
        val card = sheet ?: return
        val parent = coordinator ?: return
        ensureHorizontalCenterGravity(card)
        val expanded = context.isExpandedSheetScreen()
        val adaptiveMaxWidth = context.resources.getDimensionPixelSize(R.dimen.adaptive_sheet_max_width)
        if (!centerOnExpandedScreen) {
            if (expanded && behavior.maxWidth != adaptiveMaxWidth) {
                behavior.maxWidth = adaptiveMaxWidth
                card.requestLayout()
            }
            return
        }
        if (!expanded) {
            if (isCentered) {
                isCentered = false
                window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, originalWindowHeight)
                window?.setGravity(originalWindowGravity)
                window?.setWindowAnimations(originalWindowAnimations)
                card.clipToOutline = false
                behavior.isFitToContents = originalFitToContents
                behavior.isDraggable = originalDraggable
                behavior.maxWidth = adaptiveMaxWidth
                behavior.maxHeight = -1
                behavior.peekHeight = originalPeekHeight
                card.layoutParams = card.layoutParams.apply { width = ViewGroup.LayoutParams.MATCH_PARENT }
                ViewCompat.requestApplyInsets(card)
                behavior.state = BottomSheetBehavior.STATE_COLLAPSED
                card.requestLayout()
            }
            return
        }
        if (!isCentered) {
            isCentered = true
            originalWindowHeight = window?.attributes?.height ?: ViewGroup.LayoutParams.MATCH_PARENT
            originalWindowGravity = window?.attributes?.gravity ?: Gravity.BOTTOM
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window?.setWindowAnimations(R.style.DialogNoAnimation)
            originalPeekHeight = behavior.peekHeight
            originalFitToContents = behavior.isFitToContents
            originalDraggable = behavior.isDraggable
            card.setPadding(card.paddingLeft, card.paddingTop, card.paddingRight, 0)
            card.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, context.resources.getDimension(R.dimen.centered_sheet_corner_radius))
                }
            }
            card.clipToOutline = true
            behavior.isFitToContents = false
            behavior.isDraggable = false
        }
        if (parent.width == 0 || parent.height == 0) return
        // The coordinator already occupies the pane selected by avoidBottomSheetFolds.
        val visible = Rect()
        parent.getWindowVisibleDisplayFrame(visible)
        val location = IntArray(2)
        parent.getLocationOnScreen(location)
        val decorView = window?.decorView
        val decorLocation = IntArray(2)
        decorView?.getLocationOnScreen(decorLocation)
        val safeInsets =
            ViewCompat.getRootWindowInsets(parent)
                ?.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime(),
                )
                ?: Insets.NONE
        val frame = computeCenteredSheetBounds(
            parentWidth = parent.width,
            parentHeight = parent.height,
            parentLocationOnScreenX = location[0],
            parentLocationOnScreenY = location[1],
            visibleDisplayFrame = visible,
            decorLocationOnScreenX = decorLocation[0],
            decorLocationOnScreenY = decorLocation[1],
            decorWidth = decorView?.width ?: 0,
            decorHeight = decorView?.height ?: 0,
            safeInsets = safeInsets,
            margin = context.resources.getDimensionPixelSize(R.dimen.centered_sheet_margin),
            maxWidth = context.resources.getDimensionPixelSize(R.dimen.centered_sheet_max_width),
            cardHeight = card.height,
        )
        var layoutChanged = false
        if (behavior.maxWidth != frame.width) {
            behavior.maxWidth = frame.width
            layoutChanged = true
        }
        if (behavior.maxHeight != frame.maxHeight) {
            behavior.maxHeight = frame.maxHeight
            layoutChanged = true
        }
        if (card.layoutParams.width != frame.width) {
            card.layoutParams = card.layoutParams.apply { this.width = frame.width }
            layoutChanged = true
        }
        if (layoutChanged) {
            card.requestLayout()
        }
        if (behavior.expandedOffset != frame.top) behavior.expandedOffset = frame.top
        if (behavior.state != BottomSheetBehavior.STATE_HIDDEN) {
            if (behavior.state != BottomSheetBehavior.STATE_EXPANDED && behavior.state != BottomSheetBehavior.STATE_SETTLING) {
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
            }
            card.offsetTopAndBottom(frame.top - card.top)
            val cardWidth = card.width.takeIf { it > 0 } ?: frame.width
            val targetLeft = frame.left + (frame.width - cardWidth) / 2
            card.offsetLeftAndRight(targetLeft - card.left)
        }
    }

    private fun ensureHorizontalCenterGravity(card: View) {
        val params = card.layoutParams as? CoordinatorLayout.LayoutParams ?: return
        if ((params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) != Gravity.CENTER_HORIZONTAL) {
            params.gravity = (params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK.inv()) or Gravity.CENTER_HORIZONTAL
            card.layoutParams = params
        }
    }

    override fun dismiss() {
        if (!isCentered || sheet == null) {
            super.dismiss()
            return
        }
        if (closing) return
        closing = true
        sheet?.animate()?.cancel()
        sheet?.animate()?.alpha(0f)?.scaleX(0.92f)?.scaleY(0.92f)?.setDuration(150)?.withEndAction {
            super.dismiss()
        }?.start()
    }

    override fun onDetachedFromWindow() {
        sheet?.removeOnLayoutChangeListener(layoutListener)
        coordinator?.removeOnLayoutChangeListener(layoutListener)
        coordinator?.viewTreeObserver?.removeOnPreDrawListener(preDrawListener)
        sheet?.animate()?.cancel()
        foldJob?.cancel()
        foldJob = null
        super.onDetachedFromWindow()
    }
}

internal data class CenteredSheetFrame(
    val left: Int,
    val top: Int,
    val width: Int,
    val maxHeight: Int,
)

internal fun computeCenteredSheetBounds(
    parentWidth: Int,
    parentHeight: Int,
    parentLocationOnScreenX: Int,
    parentLocationOnScreenY: Int,
    visibleDisplayFrame: Rect?,
    decorLocationOnScreenX: Int,
    decorLocationOnScreenY: Int,
    decorWidth: Int,
    decorHeight: Int,
    safeInsets: Insets,
    margin: Int,
    maxWidth: Int,
    cardHeight: Int,
): CenteredSheetFrame {
    val hasVisibleFrame = visibleDisplayFrame != null && !visibleDisplayFrame.isEmpty
    val hasDecorBounds = decorWidth > 0 && decorHeight > 0
    val safeLeftScreen = if (hasDecorBounds) decorLocationOnScreenX + safeInsets.left else parentLocationOnScreenX + safeInsets.left
    val safeTopScreen = if (hasDecorBounds) decorLocationOnScreenY + safeInsets.top else parentLocationOnScreenY + safeInsets.top
    val safeRightScreen = if (hasDecorBounds) decorLocationOnScreenX + decorWidth - safeInsets.right else parentLocationOnScreenX + parentWidth - safeInsets.right
    val safeBottomScreen = if (hasDecorBounds) decorLocationOnScreenY + decorHeight - safeInsets.bottom else parentLocationOnScreenY + parentHeight - safeInsets.bottom

    val effectiveLeftScreen = if (hasVisibleFrame) maxOf(visibleDisplayFrame.left, safeLeftScreen) else safeLeftScreen
    val effectiveTopScreen = if (hasVisibleFrame) maxOf(visibleDisplayFrame.top, safeTopScreen) else safeTopScreen
    val effectiveRightScreen = if (hasVisibleFrame) minOf(visibleDisplayFrame.right, safeRightScreen) else safeRightScreen
    val effectiveBottomScreen = if (hasVisibleFrame) minOf(visibleDisplayFrame.bottom, safeBottomScreen) else safeBottomScreen

    val left = (effectiveLeftScreen - parentLocationOnScreenX).coerceIn(0, parentWidth)
    val right = (effectiveRightScreen - parentLocationOnScreenX).coerceIn(left, parentWidth)
    val top = (effectiveTopScreen - parentLocationOnScreenY).coerceIn(0, parentHeight)
    val bottom = (effectiveBottomScreen - parentLocationOnScreenY).coerceIn(top, parentHeight)

    val availableWidth = (right - left - 2 * margin).coerceAtLeast(0)
    val availableHeight = (bottom - top - 2 * margin).coerceAtLeast(0)
    val width = minOf(maxWidth, availableWidth)
    val clampedHeight = cardHeight.coerceAtMost(availableHeight)
    val centeredTop = top + margin + (availableHeight - clampedHeight) / 2
    val centeredLeft = left + (right - left - width) / 2
    return CenteredSheetFrame(
        left = centeredLeft,
        top = centeredTop,
        width = width,
        maxHeight = availableHeight,
    )
}
