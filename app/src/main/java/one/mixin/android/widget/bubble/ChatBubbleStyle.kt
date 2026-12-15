package one.mixin.android.widget.bubble

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.view.View.MeasureSpec
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.TextViewCompat
import one.mixin.android.Constants.Colors.LINK_COLOR
import one.mixin.android.Constants.Colors.SELECT_COLOR
import one.mixin.android.R
import one.mixin.android.extension.booleanFromAttribute
import one.mixin.android.extension.colorFromAttribute
import one.mixin.android.extension.maxItemWidth
import one.mixin.android.widget.CircleProgress
import one.mixin.android.widget.WaveformView
import one.mixin.android.widget.linktext.AutoLinkTextView

object ChatBubbleStyle {
    fun isBrandBubble(
        context: Context,
        isMe: Boolean,
        allowDarkMode: Boolean = false,
    ): Boolean = isMe && (allowDarkMode || !context.booleanFromAttribute(R.attr.flag_night))

    fun applyBubbleColor(
        view: View,
        isMe: Boolean,
        allowDarkMode: Boolean = false,
    ) {
        view.backgroundTintList = if (isBrandBubble(view.context, isMe, allowDarkMode)) {
            ColorStateList.valueOf(view.context.getColor(R.color.chat_bubble_me_brand))
        } else {
            null
        }
    }

    fun alignSenderName(name: View, bubble: View) {
        if (name.visibility != View.VISIBLE) {
            bubble.minimumWidth = 0
            return
        }
        name.setPaddingRelative(bubble.paddingStart, 0, bubble.paddingEnd, 0)
        // A long sender name used to determine the width of a short message.
        name.measure(
            MeasureSpec.makeMeasureSpec(bubble.context.maxItemWidth(), MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        bubble.minimumWidth = name.measuredWidth
    }

    fun applyPrimaryTextColor(
        textView: TextView,
        onBrand: Boolean,
        allowDarkMode: Boolean = false,
    ) {
        val useBrand = isBrandBubble(textView.context, onBrand, allowDarkMode)
        textView.setTextColor(
            if (useBrand) {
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
        allowDarkMode: Boolean = false,
    ) {
        val useBrand = isBrandBubble(textView.context, onBrand, allowDarkMode)
        textView.setTextColor(
            if (useBrand) {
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
        allowDarkMode: Boolean = false,
    ) {
        val useBrand = isBrandBubble(textView.context, onBrand, allowDarkMode)
        applyPrimaryTextColor(textView, useBrand, allowDarkMode = allowDarkMode)
        val linkColor = if (useBrand) {
            ContextCompat.getColor(textView.context, R.color.chat_bubble_on_brand_primary)
        } else {
            LINK_COLOR
        }
        textView.setUrlModeColor(linkColor)
        textView.setMentionModeColor(linkColor)
        textView.setBotModeColor(linkColor)
        textView.setEmailModeColor(linkColor)
        textView.setPhoneModeColor(linkColor)
        textView.setUnderLineEnabled(useBrand)
        textView.setKeywordForegroundColor(if (useBrand) Color.BLACK else null)
        textView.setSelectedStateColor(
            if (useBrand) {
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
        if (isBrandBubble(context, onBrand)) {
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
        if (isBrandBubble(context, onBrand)) {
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
            if (isBrandBubble(imageView.context, onBrand)) ColorStateList.valueOf(Color.WHITE) else null,
        )
    }

    fun applyCompoundDrawableTint(
        textView: TextView,
        onBrand: Boolean,
    ) {
        TextViewCompat.setCompoundDrawableTintList(
            textView,
            if (isBrandBubble(textView.context, onBrand)) ColorStateList.valueOf(Color.WHITE) else null,
        )
    }

    fun applySeekBarStyle(
        seekBar: SeekBar,
        onBrand: Boolean,
    ) {
        if (isBrandBubble(seekBar.context, onBrand)) {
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
