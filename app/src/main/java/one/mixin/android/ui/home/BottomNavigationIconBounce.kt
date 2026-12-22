package one.mixin.android.ui.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.isVisible
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.interpolator.view.animation.LinearOutSlowInInterpolator
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.util.Collections
import java.util.WeakHashMap
import com.google.android.material.R as MaterialR

internal object NavIconBounce {
    const val REST_SCALE = 1.0f
    const val PRESS_SCALE = 0.87f
    const val SQUASH_SCALE = 0.80f
    const val OVERSHOOT_SCALE = 1.035f
    const val PRESS_DURATION_MS = 100
    const val SQUASH_DURATION_MS = 25
    const val REBOUND_DURATION_MS = 130
    const val SETTLE_DURATION_MS = 105
    const val CANCEL_DURATION_MS = 120
}

internal class BottomNavigationIconBounce(private val bottomNav: BottomNavigationView) {
    private data class PressState(var canceled: Boolean = false)

    private val touchSlop = ViewConfiguration.get(bottomNav.context).scaledTouchSlop.toFloat()
    private val linearInterpolator = LinearInterpolator()
    private val linearOutSlowInInterpolator = LinearOutSlowInInterpolator()
    private val fastOutSlowInInterpolator = FastOutSlowInInterpolator()

    private val animators = mutableMapOf<Int, Animator>()
    private val pressStates = mutableMapOf<Int, PressState>()
    private val attachedViews = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private var attachListenerRegistered = false
    private var pendingNonTouchItemId: Int? = null

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit

        override fun onViewDetachedFromWindow(v: View) {
            cancelAll()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attach() {
        if (!attachListenerRegistered) {
            bottomNav.addOnAttachStateChangeListener(attachListener)
            attachListenerRegistered = true
        }
        val menuView = bottomNav.getChildAt(0) as? ViewGroup ?: return
        for (i in 0 until menuView.childCount) {
            val itemView = menuView.getChildAt(i)
            val itemId = itemView.id
            if (itemId == View.NO_ID || !attachedViews.add(itemView)) continue

            itemView.setOnTouchListener { v, event ->
                handleTouch(v, itemId, event)
                false
            }
            itemView.setOnKeyListener { v, keyCode, event ->
                if (event.action == KeyEvent.ACTION_UP && isConfirmKey(keyCode) && v.isEnabled) {
                    pendingNonTouchItemId = itemId
                    v.post {
                        if (pendingNonTouchItemId == itemId) pendingNonTouchItemId = null
                    }
                }
                false
            }
            // Only wrap when no delegate is already installed so Material/host behavior stays intact.
            if (ViewCompat.getAccessibilityDelegate(itemView) == null) {
                ViewCompat.setAccessibilityDelegate(
                    itemView,
                    object : AccessibilityDelegateCompat() {
                        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                            if (action == AccessibilityNodeInfoCompat.ACTION_CLICK && host.isEnabled) {
                                pendingNonTouchItemId = itemId
                                val handled = super.performAccessibilityAction(host, action, args)
                                if (pendingNonTouchItemId == itemId) pendingNonTouchItemId = null
                                return handled
                            }
                            return super.performAccessibilityAction(host, action, args)
                        }
                    },
                )
            }
        }
    }

    fun onItemSelectedOrReselected(itemId: Int) {
        if (pendingNonTouchItemId != itemId) return
        pendingNonTouchItemId = null
        if (!bottomNav.isVisible) return
        val icon = findIconView(itemId) ?: return
        animateBounce(itemId, icon)
    }

    fun release() {
        cancelAll()
        if (attachListenerRegistered) {
            bottomNav.removeOnAttachStateChangeListener(attachListener)
            attachListenerRegistered = false
        }
        attachedViews.clear()
    }

    private fun handleTouch(view: View, itemId: Int, event: MotionEvent) {
        if (!view.isEnabled || !view.isClickable || !bottomNav.isVisible) {
            pressStates.remove(itemId)
            return
        }
        val icon = view.findViewById<View>(MaterialR.id.navigation_bar_item_icon_view) ?: return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressStates[itemId] = PressState(canceled = false)
                animateTo(itemId, icon, NavIconBounce.PRESS_SCALE, NavIconBounce.PRESS_DURATION_MS.toLong(), linearOutSlowInInterpolator)
            }

            MotionEvent.ACTION_MOVE -> {
                val state = pressStates[itemId] ?: return
                if (!state.canceled && !isInsideTouchBounds(view, event.x, event.y)) {
                    state.canceled = true
                    animateTo(itemId, icon, NavIconBounce.REST_SCALE, NavIconBounce.CANCEL_DURATION_MS.toLong(), linearOutSlowInInterpolator)
                }
            }

            MotionEvent.ACTION_UP -> {
                val state = pressStates.remove(itemId) ?: return
                if (!state.canceled && isInsideTouchBounds(view, event.x, event.y)) {
                    animateBounce(itemId, icon)
                } else if (!state.canceled) {
                    animateTo(itemId, icon, NavIconBounce.REST_SCALE, NavIconBounce.CANCEL_DURATION_MS.toLong(), linearOutSlowInInterpolator)
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                val state = pressStates.remove(itemId) ?: return
                if (!state.canceled) {
                    animateTo(itemId, icon, NavIconBounce.REST_SCALE, NavIconBounce.CANCEL_DURATION_MS.toLong(), linearOutSlowInInterpolator)
                }
            }
        }
    }

    // Match Android View.pointInView slop so bounce and cancel track whether BottomNavigationView fires click.
    private fun isInsideTouchBounds(view: View, x: Float, y: Float): Boolean =
        x >= -touchSlop && y >= -touchSlop && x < view.width + touchSlop && y < view.height + touchSlop

    private fun isConfirmKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER ||
            keyCode == KeyEvent.KEYCODE_SPACE ||
            keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun animateTo(
        itemId: Int,
        icon: View,
        targetScale: Float,
        durationMs: Long,
        interpolator: TimeInterpolator,
    ) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            cancelItem(itemId, icon)
            return
        }
        startAnimator(itemId, scaleAnimator(icon, icon.scaleX, targetScale, durationMs, interpolator))
    }

    private fun animateBounce(itemId: Int, icon: View) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            cancelItem(itemId, icon)
            return
        }
        val squash = scaleAnimator(icon, icon.scaleX, NavIconBounce.SQUASH_SCALE, NavIconBounce.SQUASH_DURATION_MS.toLong(), linearInterpolator)
        val rebound = scaleAnimator(icon, NavIconBounce.SQUASH_SCALE, NavIconBounce.OVERSHOOT_SCALE, NavIconBounce.REBOUND_DURATION_MS.toLong(), fastOutSlowInInterpolator)
        val settle = scaleAnimator(icon, NavIconBounce.OVERSHOOT_SCALE, NavIconBounce.REST_SCALE, NavIconBounce.SETTLE_DURATION_MS.toLong(), fastOutSlowInInterpolator)
        val set = AnimatorSet().apply {
            playSequentially(squash, rebound, settle)
        }
        startAnimator(itemId, set)
    }

    private fun scaleAnimator(
        icon: View,
        from: Float,
        to: Float,
        durationMs: Long,
        interpolator: TimeInterpolator,
    ): ValueAnimator =
        ValueAnimator.ofFloat(from, to).apply {
            duration = durationMs
            this.interpolator = interpolator
            addUpdateListener { animator ->
                val value = animator.animatedValue as Float
                icon.scaleX = value
                icon.scaleY = value
            }
        }

    private fun startAnimator(itemId: Int, animator: Animator) {
        animators.remove(itemId)?.cancel()
        animators[itemId] = animator
        animator.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animators[itemId] === animation) {
                        animators.remove(itemId)
                    }
                }
            },
        )
        animator.start()
    }

    private fun cancelItem(itemId: Int, icon: View) {
        animators.remove(itemId)?.cancel()
        resetScale(icon)
    }

    private fun cancelAll() {
        val active = animators.entries.toList()
        val itemIdsToReset = HashSet<Int>(active.size + pressStates.size)
        animators.clear()
        itemIdsToReset.addAll(pressStates.keys)
        pressStates.clear()
        active.forEach { (itemId, animator) ->
            itemIdsToReset.add(itemId)
            animator.cancel()
        }
        itemIdsToReset.forEach { itemId ->
            findIconView(itemId)?.let(::resetScale)
        }
        pendingNonTouchItemId = null
    }

    private fun findIconView(itemId: Int): View? =
        bottomNav.findViewById<View>(itemId)?.findViewById(MaterialR.id.navigation_bar_item_icon_view)

    private fun resetScale(icon: View) {
        icon.scaleX = NavIconBounce.REST_SCALE
        icon.scaleY = NavIconBounce.REST_SCALE
    }
}
