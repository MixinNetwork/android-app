package one.mixin.android.widget.bubble

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.TextViewCompat
import one.mixin.android.Constants.Colors.LINK_COLOR
import kotlin.math.roundToInt
import one.mixin.android.Constants.Colors.SELECT_COLOR
import one.mixin.android.R
import one.mixin.android.extension.colorFromAttribute
import one.mixin.android.widget.CircleProgress
import one.mixin.android.widget.WaveformView
import one.mixin.android.widget.linktext.AutoLinkTextView

object ChatBubbleStyle {
    private const val NINE_PATCH_NON_TAIL_DP = 1.25f
    private const val NINE_PATCH_TAIL_DP = 7.5f
    private const val NINE_PATCH_BOTTOM_SHADOW_DP = 2f

    @ColorInt
    fun resolveFillColor(
        context: Context,
        isNightMode: Boolean,
        useBrandFill: Boolean,
    ): Int {
        val colorRes = when {
            useBrandFill -> R.color.chat_bubble_me_brand
            isNightMode -> R.color.chat_bubble_other_night
            else -> R.color.chat_bubble_other_day
        }
        return ContextCompat.getColor(context, colorRes)
    }

    @DrawableRes
    fun resolveBubbleDrawableRes(
        isMe: Boolean,
        isLast: Boolean,
        isNightMode: Boolean,
        padding: BubblePadding = BubblePadding.TEXT,
        useBrandFill: Boolean = isMe,
    ): Int {
        val useReplyPatch = padding == BubblePadding.COMPACT || padding == BubblePadding.NONE
        return when {
            isMe && useBrandFill && useReplyPatch -> when {
                isLast && isNightMode -> R.drawable.chat_bubble_reply_me_last_night
                isLast -> R.drawable.chat_bubble_reply_me_last
                isNightMode -> R.drawable.chat_bubble_reply_me_night
                else -> R.drawable.chat_bubble_reply_me
            }
            isMe && !useBrandFill && useReplyPatch -> when {
                isLast && isNightMode -> R.drawable.chat_bubble_reply_me_white_last_night
                isLast -> R.drawable.chat_bubble_reply_me_white_last
                isNightMode -> R.drawable.chat_bubble_reply_me_white_night
                else -> R.drawable.chat_bubble_reply_me_white
            }
            !isMe && useReplyPatch -> when {
                isLast && isNightMode -> R.drawable.chat_bubble_reply_other_last_night
                isLast -> R.drawable.chat_bubble_reply_other_last
                isNightMode -> R.drawable.chat_bubble_reply_other_night
                else -> R.drawable.chat_bubble_reply_other
            }
            isMe && useBrandFill -> when {
                isLast && isNightMode -> R.drawable.chat_bubble_me_last_night
                isLast -> R.drawable.chat_bubble_me_last
                isNightMode -> R.drawable.chat_bubble_me_night
                else -> R.drawable.chat_bubble_me
            }
            isMe -> when {
                isLast && isNightMode -> R.drawable.bill_bubble_me_last_night
                isLast -> R.drawable.bill_bubble_me_last
                isNightMode -> R.drawable.bill_bubble_me_night
                else -> R.drawable.bill_bubble_me
            }
            else -> when {
                isLast && isNightMode -> R.drawable.chat_bubble_other_last_night
                isLast -> R.drawable.chat_bubble_other_last
                isNightMode -> R.drawable.chat_bubble_other_night
                else -> R.drawable.chat_bubble_other
            }
        }
    }

    fun applyBubbleBackground(
        view: View,
        isMe: Boolean,
        isLast: Boolean,
        isNightMode: Boolean,
        padding: BubblePadding = BubblePadding.TEXT,
        corners: BubbleCorners = BubbleCorners.ALL,
        useBrandFill: Boolean = isMe,
        reserveTailSpace: Boolean = true,
    ) {
        val resId = resolveBubbleDrawableRes(
            isMe = isMe,
            isLast = isLast,
            isNightMode = isNightMode,
            padding = padding,
            useBrandFill = useBrandFill,
        )
        val drawable = AppCompatResources.getDrawable(view.context, resId)?.mutate()?.apply {
            isAutoMirrored = true
        }
        view.background = drawable
        if (padding == BubblePadding.NONE) {
            view.setPadding(0, 0, 0, 0)
            return
        }
        val density = view.context.resources.displayMetrics.density
        val nonTail = (NINE_PATCH_NON_TAIL_DP * density).roundToInt()
        val tail = if (reserveTailSpace) (NINE_PATCH_TAIL_DP * density).roundToInt() else nonTail
        val horiz = (padding.contentHorizontalDp * density).roundToInt()
        val top = (padding.contentTopDp * density).roundToInt()
        val bottom = ((NINE_PATCH_BOTTOM_SHADOW_DP + padding.contentBottomDp) * density).roundToInt()
        val isRtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val tailOnRight = if (isRtl) !isMe else isMe
        if (tailOnRight) {
            view.setPadding(nonTail + horiz, top, tail + horiz, bottom)
        } else {
            view.setPadding(tail + horiz, top, nonTail + horiz, bottom)
        }
    }

    fun applyPrimaryTextColor(
        textView: TextView,
        onBrand: Boolean,
    ) {
        textView.setTextColor(
            if (onBrand) {
                ContextCompat.getColor(textView.context, R.color.chat_bubble_on_brand_primary)
            } else {
                textView.context.colorFromAttribute(R.attr.text_primary)
            },
        )
    }

    fun applySecondaryTextColor(
        textView: TextView,
        onBrand: Boolean,
        defaultColorRes: Int? = null,
    ) {
        textView.setTextColor(
            if (onBrand) {
                ContextCompat.getColor(textView.context, R.color.chat_bubble_on_brand_secondary)
            } else if (defaultColorRes != null) {
                ContextCompat.getColor(textView.context, defaultColorRes)
            } else {
                textView.context.colorFromAttribute(R.attr.text_assist)
            },
        )
    }

    fun applyAutoLinkStyle(
        textView: AutoLinkTextView,
        onBrand: Boolean,
    ) {
        applyPrimaryTextColor(textView, onBrand)
        val linkColor = if (onBrand) {
            ContextCompat.getColor(textView.context, R.color.chat_bubble_on_brand_primary)
        } else {
            LINK_COLOR
        }
        textView.setUrlModeColor(linkColor)
        textView.setMentionModeColor(linkColor)
        textView.setBotModeColor(linkColor)
        textView.setEmailModeColor(linkColor)
        textView.setPhoneModeColor(linkColor)
        textView.setUnderLineEnabled(onBrand)
        textView.setKeywordForegroundColor(if (onBrand) Color.BLACK else null)
        textView.setSelectedStateColor(
            if (onBrand) {
                ContextCompat.getColor(textView.context, R.color.chat_bubble_on_brand_selected)
            } else {
                SELECT_COLOR
            },
        )
    }

    fun applyCircleProgressStyle(
        progress: CircleProgress,
        onBrand: Boolean,
    ) {
        val context = progress.context
        if (onBrand) {
            val iconColor = ContextCompat.getColor(context, R.color.chat_bubble_on_brand_icon)
            progress.setColors(
                shadowColor = Color.WHITE,
                progressColor = iconColor,
                playColor = iconColor,
                textColor = iconColor,
            )
        } else {
            val defaultProgress = ContextCompat.getColor(context, R.color.colorDarkBlue)
            progress.setColors(
                shadowColor = ContextCompat.getColor(context, R.color.progress_gary),
                progressColor = defaultProgress,
                playColor = defaultProgress,
                textColor = 0xFFACACAC.toInt(),
            )
        }
    }

    fun applyWaveformStyle(
        waveformView: WaveformView,
        onBrand: Boolean,
    ) {
        val context = waveformView.context
        if (onBrand) {
            waveformView.setColors(
                innerColor = ContextCompat.getColor(context, R.color.chat_bubble_on_brand_secondary),
                outerColor = Color.WHITE,
                freshColor = Color.WHITE,
            )
        } else {
            waveformView.setColors(
                innerColor = WaveformView.DEFAULT_INNER_COLOR,
                outerColor = WaveformView.DEFAULT_OUTER_COLOR,
                freshColor = ContextCompat.getColor(context, R.color.colorBlue),
            )
        }
    }

    fun applyIconTint(
        imageView: ImageView,
        onBrand: Boolean,
    ) {
        ImageViewCompat.setImageTintList(
            imageView,
            if (onBrand) ColorStateList.valueOf(Color.WHITE) else null,
        )
    }

    fun applyCompoundDrawableTint(
        textView: TextView,
        onBrand: Boolean,
    ) {
        TextViewCompat.setCompoundDrawableTintList(
            textView,
            if (onBrand) ColorStateList.valueOf(Color.WHITE) else null,
        )
    }

    fun applySeekBarStyle(
        seekBar: SeekBar,
        onBrand: Boolean,
    ) {
        if (onBrand) {
            val white = ColorStateList.valueOf(Color.WHITE)
            val white60 = ColorStateList.valueOf(
                ContextCompat.getColor(seekBar.context, R.color.chat_bubble_on_brand_secondary),
            )
            seekBar.progressTintList = white
            seekBar.thumbTintList = white
            seekBar.progressBackgroundTintList = white60
        } else {
            seekBar.progressTintList = null
            seekBar.thumbTintList = null
            seekBar.progressBackgroundTintList = null
        }
    }
}
