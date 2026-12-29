@file:Suppress("DEPRECATION")

package one.mixin.android.widget

import one.mixin.android.extension.isCompactWindow
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Point
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.View.INVISIBLE
import android.view.View.MeasureSpec.AT_MOST
import android.view.View.VISIBLE
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentDialog
import androidx.appcompat.widget.LinearLayoutCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type.systemBars
import androidx.core.view.doOnPreDraw
import androidx.core.view.updateLayoutParams
import androidx.core.view.updateMargins
import com.google.android.material.internal.ViewUtils.doOnApplyWindowInsets
import one.mixin.android.R
import one.mixin.android.extension.colorFromAttribute
import one.mixin.android.extension.displayMetrics
import one.mixin.android.extension.enableWideColorGamutIfSupported
import one.mixin.android.extension.dp
import one.mixin.android.extension.dpToPx
import one.mixin.android.extension.getSystemWindowBottom
import one.mixin.android.extension.isActivityEmbedded
import one.mixin.android.extension.isNightMode
import one.mixin.android.extension.isNotchScreen
import one.mixin.android.extension.isPhoneLandscape
import one.mixin.android.extension.appCompatActionBarHeight
import one.mixin.android.extension.isTablet
import one.mixin.android.extension.notNullWithElse
import one.mixin.android.extension.windowHeight
import one.mixin.android.extension.windowWidth
import one.mixin.android.extension.statusBarHeight
import one.mixin.android.util.SystemUIManager
import one.mixin.android.util.avoidBottomSheetFolds
import one.mixin.android.extension.findFragmentActivityOrNull
import kotlinx.coroutines.Job
import one.mixin.android.widget.AndroidUtilities.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class BottomSheet(
    context: Context,
    private val focusable: Boolean,
    private val softInputResize: Boolean,
    private val centerOnExpandedScreen: Boolean = false,
) : ComponentDialog(context, R.style.TransparentDialog) {
    private var foldJob: Job? = null
    val isCentered: Boolean
        get() = centerOnExpandedScreen && context.isExpandedSheetScreen()

    private var cancelable = true
    private var wasHeightConstrained = false
    private var originalCutoutMode: Int? = null
    private var landscapeWindow = false
    private var hasUsedLandscapeWindow = false
    private var placeholder: View? = null
    private var placeholderBackground: Drawable? = null

    private fun updateLandscapeWindow() {
        val landscape = context.isPhoneLandscape()
        if (landscape == landscapeWindow) return
        landscapeWindow = landscape
        if (landscape) {
            hasUsedLandscapeWindow = true
        }
        window?.let { window ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val params = window.attributes
                if (originalCutoutMode == null) originalCutoutMode = params.layoutInDisplayCutoutMode
                params.layoutInDisplayCutoutMode = if (landscape) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                } else originalCutoutMode!!
                window.attributes = params
            }
        }
        placeholder?.background = if (landscape) null else placeholderBackground
    }

    internal fun landscapeCustomViewHeight(): Int {
        val height = container.height.takeIf { it > 0 } ?: context.windowHeight()
        val insets = landscapeInsets(height)
        return (height - insets.bottom - if (placeholder == null) insets.top else 0).coerceAtLeast(0)
    }

    private fun landscapeInsets(height: Int): Insets {
        val insets = lastInsets?.let {
            WindowInsetsCompat.toWindowInsetsCompat(it, container).getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
            )
        } ?: Insets.NONE
        // adjustResize may already have removed the keyboard from the dialog's measured height.
        val resizedHeight = (context.windowHeight() - height).coerceAtLeast(0)
        return Insets.of(insets.left, insets.top, insets.right, (insets.bottom - resizedHeight).coerceAtLeast(0))
    }

    override fun setCancelable(flag: Boolean) {
        cancelable = flag
        super.setCancelable(flag)
    }

    override fun cancel() {
        if ((isCentered || context.isPhoneLandscape()) && (!cancelable || !dismissClickOutside || bottomSheetListener?.canDismiss() == false)) return
        super.cancel()
    }

    internal fun availableCustomViewHeight(): Int =
        (container.height - centeredInsets().top - centeredInsets().bottom -
            2 * context.resources.getDimensionPixelSize(R.dimen.centered_sheet_margin)).coerceAtLeast(0)

    private fun centeredInsets(): Insets {
        val insets = lastInsets?.let {
            WindowInsetsCompat.toWindowInsetsCompat(it, container).getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
            )
        } ?: Insets.NONE
        return Insets.of(
            max(container.paddingLeft, insets.left),
            max(container.paddingTop, insets.top),
            max(container.paddingRight, insets.right),
            max(container.paddingBottom, insets.bottom),
        )
    }

    private var startAnimationRunnable: Runnable? = null
    private var curSheetAnimation: AnimatorSet? = null
    private var isDismissed = false
    private var isShown = false
    var lastInsets: WindowInsets? = null

    private val container: ContainerView by lazy { ContainerView(context) }
    private val sheetContainer: SheetContainerView by lazy { SheetContainerView(context) }
    private var customView: View? = null
    private var customViewHeight: Int = 0

    private val speed = 0.5f.dp

    private val backDrawable = ColorDrawable(-0x1000000)

    private var bottomSheetListener: BottomSheetListener? = null

    var dismissClickOutside = true
        set(value) {
            field = value
            if (value) {
                setOnKeyListener(null)
            } else {
                setOnKeyListener { _, keyCode, event ->
                    if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                        return@setOnKeyListener true
                    }
                    return@setOnKeyListener false
                }
            }
        }

    private fun updateFoldObserver() {
        if (context.isExpandedSheetScreen()) {
            if (foldJob == null) {
                context.findFragmentActivityOrNull()?.let { activity ->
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
        updateFoldObserver()

        findViewById<View>(com.google.android.material.R.id.container)?.apply {
            fitsSystemWindows = false
            doOnApplyWindowInsets(this) { insetView, windowInsets, initialMargins ->
                insetView.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    updateMargins(top = initialMargins.top + windowInsets.getInsets(systemBars()).top)
                }
                windowInsets
            }
        }

        findViewById<View>(com.google.android.material.R.id.coordinator)?.fitsSystemWindows = false
    }

    override fun onDetachedFromWindow() {
        foldJob?.cancel()
        foldJob = null
        super.onDetachedFromWindow()
    }

    private inner class SheetContainerView(context: Context) : FrameLayout(context) {
        private var bottomBarFillHeight: Int = 0
        private val bottomBarPaint by lazy {
            Paint().apply {
                val attrColor = context.colorFromAttribute(R.attr.bg_white)
                color =
                    if (attrColor != 0) {
                        attrColor
                    } else {
                        ContextCompat.getColor(
                            context,
                            if (context.isNightMode()) R.color.bgWhiteNight else R.color.bgWhite,
                        )
                    }
            }
        }

        fun setBottomBarFill(inset: Int) {
            val target = inset.coerceAtLeast(0)
            if (bottomBarFillHeight != target || paddingBottom != target) {
                bottomBarFillHeight = target
                setPadding(paddingLeft, paddingTop, paddingRight, target)
            }
        }

        override fun dispatchDraw(canvas: Canvas) {
            if (bottomBarFillHeight > 0) {
                canvas.drawRect(
                    0f,
                    (height - bottomBarFillHeight).toFloat(),
                    width.toFloat(),
                    height.toFloat(),
                    bottomBarPaint,
                )
            }
            super.dispatchDraw(canvas)
        }
    }

    private inner class ContainerView(context: Context) : FrameLayout(context) {
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent?): Boolean {
            if (ev != null && (ev.action == MotionEvent.ACTION_DOWN || ev.action == MotionEvent.ACTION_MOVE)) {
                val startX = ev.x.toInt()
                val startY = ev.y.toInt()
                val safeBounds = isCentered || landscapeWindow
                if (startY < sheetContainer.top || startX < sheetContainer.left || startX > sheetContainer.right || (safeBounds && startY > sheetContainer.bottom)) {
                    if (dismissClickOutside && (!safeBounds || (cancelable && bottomSheetListener?.canDismiss() != false))) {
                        dismiss()
                    }
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            var height = MeasureSpec.getSize(heightMeasureSpec)
            updateLandscapeWindow()
            updateFoldObserver()
            if (hasUsedLandscapeWindow) {
                placeholder?.let { view ->
                    val insets = lastInsets?.let {
                        WindowInsetsCompat.toWindowInsetsCompat(it, container).getInsets(systemBars() or WindowInsetsCompat.Type.displayCutout())
                    } ?: Insets.NONE
                    val placeholderHeight = insets.top + context.appCompatActionBarHeight()
                    if (view.layoutParams.height != placeholderHeight) view.updateLayoutParams { this.height = placeholderHeight }
                }
            }
            val centered = isCentered
            sheetContainer.clipToOutline = centered
            val constrainHeight = centered || landscapeWindow
            if (wasHeightConstrained && !constrainHeight) {
                customView?.layoutParams?.height = if (customViewHeight > 0) customViewHeight else WRAP_CONTENT
            }
            wasHeightConstrained = constrainHeight
            if (landscapeWindow) {
                sheetContainer.setBottomBarFill(0)
                setMeasuredDimension(width, height)
                val insets = landscapeInsets(height)
                val availableWidth = (width - insets.left - insets.right).coerceAtLeast(0)
                val sheetWidth = max((availableWidth * 0.6f).toInt(), min(dp(480f), availableWidth))
                val availableHeight = (height - insets.bottom - if (placeholder == null) insets.top else 0).coerceAtLeast(0)
                customView?.layoutParams?.let { params ->
                    params.height = if (customViewHeight > 0) min(customViewHeight, availableHeight) else WRAP_CONTENT
                }
                sheetContainer.measure(MeasureSpec.makeMeasureSpec(sheetWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(availableHeight, AT_MOST))
                return
            }
            if (centered) {
                sheetContainer.setBottomBarFill(0)
                setMeasuredDimension(width, height)
                val insets = centeredInsets()
                val margin = resources.getDimensionPixelSize(R.dimen.centered_sheet_margin)
                val cardWidth = min(resources.getDimensionPixelSize(R.dimen.centered_sheet_max_width),
                    (width - insets.left - insets.right - 2 * margin).coerceAtLeast(0))
                val cardHeight = (height - insets.top - insets.bottom - 2 * margin).coerceAtLeast(0)
                customView?.layoutParams?.let { params ->
                    params.height = if (customViewHeight > 0) min(customViewHeight, cardHeight) else WRAP_CONTENT
                }
                sheetContainer.measure(MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(cardHeight, AT_MOST))
                return
            }
            val lastInsets = this@BottomSheet.lastInsets
            val bottomNavInset =
                if (lastInsets != null) {
                    val compatInsets = WindowInsetsCompat.toWindowInsetsCompat(lastInsets, container)
                    val navBottom = compatInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                    val imeBottom = compatInsets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                    val sysWindowBottom = lastInsets.getSystemWindowBottom()
                    val keyboardOrLegacyBottom = max(imeBottom, sysWindowBottom)
                    if (keyboardOrLegacyBottom > navBottom) {
                        val resizedHeight = (context.windowHeight() - height).coerceAtLeast(0)
                        height -= (keyboardOrLegacyBottom - resizedHeight).coerceAtLeast(0)
                        0
                    } else {
                        val foldPaddingBottom = if (context.isExpandedSheetScreen()) paddingBottom else 0
                        (navBottom - foldPaddingBottom).coerceAtLeast(0)
                    }
                } else {
                    0
                }
            sheetContainer.setBottomBarFill(bottomNavInset)
            setMeasuredDimension(width, height)
            val horizontalInsets = lastInsets?.let {
                WindowInsetsCompat.toWindowInsetsCompat(it, container).getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
            } ?: Insets.NONE
            val expanded = context.isExpandedSheetScreen()
            val leftBound = if (expanded) max(paddingLeft, horizontalInsets.left) else horizontalInsets.left
            val rightBound = if (expanded) max(paddingRight, horizontalInsets.right) else horizontalInsets.right
            val availableWidth = (width - leftBound - rightBound).coerceAtLeast(0)
            if (expanded) {
                val widthSpec = MeasureSpec.makeMeasureSpec(
                    min(availableWidth, context.resources.getDimensionPixelSize(R.dimen.adaptive_sheet_max_width)),
                    MeasureSpec.EXACTLY,
                )
                sheetContainer.measure(widthSpec, MeasureSpec.makeMeasureSpec((height - paddingTop - paddingBottom).coerceAtLeast(0), AT_MOST))
            } else {
                val isPortrait = availableWidth < height
                val widthSpec =
                    when {
                        context.isActivityEmbedded() -> {
                            MeasureSpec.makeMeasureSpec(availableWidth, MeasureSpec.EXACTLY)
                        }
                        context.isTablet() -> {
                            MeasureSpec.makeMeasureSpec(
                                min(
                                    (minOf(context.displayMetrics.widthPixels, context.displayMetrics.heightPixels) * 0.8f).toInt(),
                                    availableWidth,
                                ),
                                MeasureSpec.EXACTLY,
                            )
                        }
                        else -> {
                            MeasureSpec.makeMeasureSpec(
                                if (isPortrait) availableWidth else max((availableWidth * 0.6f).toInt(), min(dp(480f), availableWidth)),
                                MeasureSpec.EXACTLY,
                            )
                        }
                    }
                sheetContainer.measure(widthSpec, MeasureSpec.makeMeasureSpec(height, AT_MOST))
            }
        }

        override fun onLayout(
            changed: Boolean,
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
        ) {
            if (landscapeWindow) {
                val insets = landscapeInsets(bottom - top)
                val l = insets.left + (right - left - insets.left - insets.right - sheetContainer.measuredWidth) / 2
                val t = bottom - top - insets.bottom - sheetContainer.measuredHeight
                sheetContainer.layout(l, t, l + sheetContainer.measuredWidth, t + sheetContainer.measuredHeight)
                return
            }
            if (isCentered) {
                val insets = centeredInsets()
                val l = insets.left + (right - left - insets.left - insets.right - sheetContainer.measuredWidth) / 2
                val t = insets.top + (bottom - top - insets.top - insets.bottom - sheetContainer.measuredHeight) / 2
                sheetContainer.layout(l, t, l + sheetContainer.measuredWidth, t + sheetContainer.measuredHeight)
                return
            }
            val expanded = context.isExpandedSheetScreen()
            val horizontalInsets = lastInsets?.let {
                WindowInsetsCompat.toWindowInsetsCompat(it, container).getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
            } ?: Insets.NONE
            val leftBound = if (expanded) max(paddingLeft, horizontalInsets.left) else horizontalInsets.left
            val rightBound = if (expanded) max(paddingRight, horizontalInsets.right) else horizontalInsets.right
            val t = (bottom - top) - (if (expanded) paddingBottom else 0) - sheetContainer.measuredHeight
            val l = leftBound + (right - left - leftBound - rightBound - sheetContainer.measuredWidth) / 2
            sheetContainer.layout(l, t, l + sheetContainer.measuredWidth, t + sheetContainer.measuredHeight)
        }
    }

    interface BottomSheetListener {
        fun onOpenAnimationStart()

        fun onOpenAnimationEnd()

        fun canDismiss(): Boolean
    }

    @Suppress("unused")
    open class BottomSheetListenerAdapter : BottomSheetListener {
        override fun onOpenAnimationStart() {
        }

        override fun onOpenAnimationEnd() {
        }

        override fun canDismiss() = false
    }

    init {
        window?.let { window ->
            window.addFlags(
                WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR
                    or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    or WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS,
            )
            WindowCompat.setDecorFitsSystemWindows(window, false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }
        }
        container.background = backDrawable
        container.setOnApplyWindowInsetsListener { v, insets ->
            lastInsets = insets
            v.requestLayout()
            insets.consumeSystemWindowInsets()
        }
        container.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        backDrawable.alpha = 0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.setWindowAnimations(R.style.DialogNoAnimation)
        setContentView(container, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        sheetContainer.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, context.resources.getDimension(R.dimen.centered_sheet_corner_radius))
            }
        }
        sheetContainer.visibility = INVISIBLE
        container.addView(sheetContainer, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        window?.let { window ->
            container.doOnPreDraw {
                SystemUIManager.lightUI(window, !context.isNightMode())
            }
        }
        if (customView != null) {
            if (customView!!.parent != null) {
                (customView!!.parent as ViewGroup).removeView(customView)
            }
            sheetContainer.addView(
                customView,
                FrameLayout.LayoutParams(
                    MATCH_PARENT,
                    if (customViewHeight > 0) customViewHeight else WRAP_CONTENT,
                    Gravity.BOTTOM,
                ),
            )
        }

        window?.let { window ->
            window.enableWideColorGamutIfSupported()
            val params = window.attributes
            params.width = MATCH_PARENT
            params.height = MATCH_PARENT
            params.gravity = Gravity.START or Gravity.TOP
            params.dimAmount = 0f
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
            if (!focusable) {
                params.flags = params.flags or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            }
            window.attributes = params
        }
    }

    private fun initialSheetWidth(): Int {
        val width = context.windowWidth().takeIf { it > 0 } ?: context.displayMetrics.widthPixels
        val height = context.windowHeight().takeIf { it > 0 } ?: context.displayMetrics.heightPixels
        return when {
            context.isPhoneLandscape() ->
                max((width * 0.6f).toInt(), min(dp(480f), width))
            context.isExpandedSheetScreen() ->
                min(width, context.resources.getDimensionPixelSize(R.dimen.adaptive_sheet_max_width))
            context.isTablet() ->
                (minOf(context.displayMetrics.widthPixels, context.displayMetrics.heightPixels) * 0.8f).toInt()
            width < height -> width
            else -> max((width * 0.6f).toInt(), min(dp(480f), width))
        }
    }

    override fun show() {
        try {
            super.show()
        } catch (ignored: Exception) {
        }
        if (softInputResize) {
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        isDismissed = false
        if (isShown) return
        cancelSheetAnimation()
        if (!isCentered && sheetContainer.measuredHeight == 0) {
            val height = context.windowHeight().takeIf { it > 0 } ?: context.displayMetrics.heightPixels
            sheetContainer.measure(
                View.MeasureSpec.makeMeasureSpec(initialSheetWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, AT_MOST),
            )
        }
        backDrawable.alpha = 0
        sheetContainer.translationY = if (isCentered) 0f else sheetContainer.measuredHeight.toFloat()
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
        sheetContainer.visibility = VISIBLE
        if (isCentered) bottomSheetListener?.onOpenAnimationStart()
        sheetContainer.alpha = 1f
        sheetContainer.scaleX = 1f
        sheetContainer.scaleY = 1f
        container.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        sheetContainer.translationY = if (isCentered) 0f else sheetContainer.measuredHeight.toFloat()
        val animatorSet = AnimatorSet()
        if (isCentered) {
            animatorSet.playTogether(
                ObjectAnimator.ofFloat(sheetContainer, "alpha", 0f, 1f),
                ObjectAnimator.ofFloat(sheetContainer, "scaleX", 0.92f, 1f),
                ObjectAnimator.ofFloat(sheetContainer, "scaleY", 0.92f, 1f),
                ObjectAnimator.ofInt(backDrawable, "alpha", 153),
            )
        } else animatorSet.playTogether(
            ObjectAnimator.ofFloat(sheetContainer, "translationY", 0f),
            ObjectAnimator.ofInt(backDrawable, "alpha", 153),
        )
        animatorSet.duration = 200
        animatorSet.startDelay = 20
        animatorSet.interpolator = DecelerateInterpolator()
        animatorSet.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (curSheetAnimation != null && curSheetAnimation == animation) {
                        curSheetAnimation = null
                        bottomSheetListener?.onOpenAnimationEnd()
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
        fakeDismiss(false)
    }

    fun fakeDismiss(
        fake: Boolean = true,
        doOnEnd: (() -> Unit)? = null,
    ) {
        cancelSheetAnimation()
        val animatorSet = AnimatorSet()
        if (isCentered) {
            animatorSet.playTogether(
                ObjectAnimator.ofFloat(sheetContainer, "alpha", 0f),
                ObjectAnimator.ofFloat(sheetContainer, "scaleX", 0.92f),
                ObjectAnimator.ofFloat(sheetContainer, "scaleY", 0.92f),
                ObjectAnimator.ofInt(backDrawable, "alpha", 0),
            )
        } else animatorSet.playTogether(
            ObjectAnimator.ofFloat(sheetContainer, "translationY", sheetContainer.measuredHeight.toFloat()),
            ObjectAnimator.ofInt(backDrawable, "alpha", 0),
        )
        animatorSet.duration = if (isCentered) 150 else 180
        animatorSet.interpolator = AccelerateInterpolator()
        animatorSet.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (curSheetAnimation != null && curSheetAnimation == animation) {
                        curSheetAnimation = null
                        sheetContainer.post {
                            if (!fake) {
                                try {
                                    dismissInternal()
                                } catch (ignore: Exception) {
                                }
                            }
                            doOnEnd?.invoke()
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
        animatorSet.start()
        curSheetAnimation = animatorSet
    }

    fun setListener(listener: BottomSheetListener) {
        bottomSheetListener = listener
    }

    fun setCustomView(view: View) {
        placeholder?.background = placeholderBackground
        customView = view
        placeholder = view.findViewWithTag("landscape_sheet_placeholder")
        placeholderBackground = placeholder?.background
        placeholder?.background = if (context.isPhoneLandscape()) null else placeholderBackground
    }

    fun getCustomView() = customView

    fun setCustomViewHeight(
        height: Int,
        endAction: (() -> Unit)? = null,
    ) {
        if (isCentered) {
            setCustomViewHeightSync(height)
            endAction?.invoke()
            return
        }
        customViewHeight = height
        val params = customView?.layoutParams
        val duration =
            customView?.layoutParams.notNullWithElse(
                {
                    try {
                        min(abs(height - it.height) / speed, 200)
                    } catch (e: ArithmeticException) {
                        200
                    }
                },
                200,
            ).toLong()

        if (duration == 0L) {
            return
        }
        if (params != null) {
            val anim = ValueAnimator.ofInt(customView!!.height, height)
            anim.interpolator = LinearInterpolator()
            anim.addUpdateListener { valueAnimator ->
                val value = valueAnimator.animatedValue as Int
                params.height = value
                customView?.layoutParams = params
                if (value == height) {
                    endAction?.let { it() }
                }
            }
            anim.duration = duration
            anim.start()
        }
    }

    fun setCustomViewHeightSync(height: Int) {
        customViewHeight = height
        customView?.layoutParams?.let { params ->
            params.height = height
            customView?.layoutParams = params
        }
    }

    fun getCustomViewHeight() = customViewHeight

    private fun cancelSheetAnimation() {
        curSheetAnimation?.cancel()
        curSheetAnimation = null
    }

    private fun dismissInternal() {
        try {
            super.dismiss()
        } catch (ignore: Exception) {
        }
    }

    class Builder {
        private var bottomSheet: BottomSheet

        constructor(context: Context) {
            bottomSheet = BottomSheet(context, focusable = false, softInputResize = true)
        }

        constructor(context: Context, needFocus: Boolean, softInputResize: Boolean, centerOnExpandedScreen: Boolean = false) {
            bottomSheet = BottomSheet(context, needFocus, softInputResize, centerOnExpandedScreen)
        }

        fun setCustomView(view: View): Builder {
            bottomSheet.setCustomView(view)
            return this
        }

        fun setListener(bottomSheetListener: BottomSheetListener): Builder {
            bottomSheet.bottomSheetListener = bottomSheetListener
            return this
        }

        fun create(): BottomSheet = bottomSheet

        fun show(): BottomSheet {
            bottomSheet.show()
            return bottomSheet
        }
    }
}

fun BottomSheet.getMaxCustomViewHeight(): Int {
    if (context.isPhoneLandscape()) return landscapeCustomViewHeight()
    if (isCentered && availableCustomViewHeight() > 0) return availableCustomViewHeight()
    val isNotchScreen = this.window?.isNotchScreen() ?: false
    val totalHeight =
        if (isNotchScreen) {
            val bottom = this.lastInsets?.getSystemWindowBottom() ?: 0
            context.windowHeight() - bottom
        } else {
            val size = Point()
            val manager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            manager.defaultDisplay.getSize(size)
            size.y
        }
    return totalHeight - context.statusBarHeight()
}

fun buildBottomSheetView(
    context: Context,
    items: List<BottomSheetItem>,
): View {
    val linearLayout =
        LinearLayoutCompat(context).apply {
            orientation = LinearLayoutCompat.VERTICAL
        }
    val outValue = TypedValue()
    context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
    val itemHeight = context.dpToPx(56f)
    val padding = context.dpToPx(16f)
    items.forEachIndexed { index, bottomSheetItem ->
        val textView = TextView(context)
        if (index == 0) {
            textView.setBackgroundResource(R.drawable.bg_upper_round)
        } else {
            textView.setBackgroundColor(context.colorFromAttribute(R.attr.bg_white))
        }
        textView.foreground = ContextCompat.getDrawable(context, outValue.resourceId)
        bottomSheetItem.icon?.let {
            textView.setCompoundDrawables(it, null, null, null)
            textView.compoundDrawablePadding = padding
        }
        textView.text = bottomSheetItem.text
        textView.setTextColor(context.colorFromAttribute(R.attr.text_default))
        textView.setPadding(padding, 0, padding, 0)
        textView.gravity = Gravity.CENTER_VERTICAL
        textView.setOnClickListener {
            bottomSheetItem.clickAction.invoke()
        }
        linearLayout.addView(textView, ViewGroup.LayoutParams(MATCH_PARENT, itemHeight))
    }
    return linearLayout
}

data class BottomSheetItem(
    val text: String,
    val clickAction: () -> Unit,
    val icon: Drawable? = null,
)

internal fun Context.isExpandedSheetScreen(): Boolean {
    val activity = findFragmentActivityOrNull() ?: return false
    return !activity.isCompactWindow()
}

internal fun Context.bottomSheetHeight(): Int = windowHeight()
