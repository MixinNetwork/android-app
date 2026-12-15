package one.mixin.android.widget.bubble

import android.content.Context
import android.graphics.drawable.Animatable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.annotation.DrawableRes
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import one.mixin.android.R
import one.mixin.android.databinding.BubbleTimeBinding
import one.mixin.android.extension.dp
import one.mixin.android.extension.timeAgoClock
import one.mixin.android.vo.MessageStatus

enum class TimeStyle {
    DEFAULT,
    ON_MEDIA,
    ON_BRAND,
}

class TimeBubble(context: Context, attributeSet: AttributeSet?) :
    LinearLayout(context, attributeSet) {
    private val binding = BubbleTimeBinding.inflate(LayoutInflater.from(context), this)
    val chatStatus = binding.chatStatus
    val chatTime = binding.chatTime
    val chatPin = binding.chatPin
    val chatSecret = binding.chatSecret
    val chatRepresentative = binding.chatRepresentative

    init {
        gravity = Gravity.CENTER
    }

    fun load(
        createdAt: String,
        isWhite: Boolean = false,
    ) {
        load(
            isMe = false,
            createdAt = createdAt,
            status = null,
            isPin = false,
            isRepresentative = false,
            isSecret = false,
            style = if (isWhite) TimeStyle.ON_MEDIA else TimeStyle.DEFAULT,
        )
    }

    private fun changeSize(
        view: View,
        size: Float,
    ) {
        view.layoutParams.apply {
            this.width = size.dp
            this.height = size.dp
        }
    }

    fun changeSize(textSize: Float) {
        binding.chatTime.setTextSize(TypedValue.COMPLEX_UNIT_DIP, textSize)
        changeSize(binding.chatPin, textSize)
        changeSize(binding.chatSecret, textSize)
        changeSize(binding.chatRepresentative, textSize)
        changeSize(binding.chatStatus, textSize)
    }

    fun load(
        isMe: Boolean,
        createdAt: String,
        status: String?,
        isPin: Boolean,
        isRepresentative: Boolean,
        isSecret: Boolean,
        isWhite: Boolean = false,
    ) {
        load(
            isMe = isMe,
            createdAt = createdAt,
            status = status,
            isPin = isPin,
            isRepresentative = isRepresentative,
            isSecret = isSecret,
            style = if (isWhite) TimeStyle.ON_MEDIA else TimeStyle.DEFAULT,
        )
    }

    fun load(
        isMe: Boolean,
        createdAt: String,
        status: String?,
        isPin: Boolean,
        isRepresentative: Boolean,
        isSecret: Boolean,
        style: TimeStyle,
        allowDarkBrand: Boolean = false,
    ) {
        val effectiveStyle = if (
            style == TimeStyle.ON_BRAND &&
            !ChatBubbleStyle.isBrandBubble(context, true, allowDarkMode = allowDarkBrand)
        ) {
            TimeStyle.DEFAULT
        } else {
            style
        }
        binding.chatTime.timeAgoClock(createdAt)
        binding.chatTime.alpha = 1f
        binding.chatTime.setTextColor(
            context.getColor(
                when (effectiveStyle) {
                    TimeStyle.DEFAULT -> R.color.color_chat_date
                    TimeStyle.ON_MEDIA -> R.color.white
                    TimeStyle.ON_BRAND -> R.color.chat_bubble_on_brand_secondary
                },
            ),
        )

        val useWhiteIcons = effectiveStyle == TimeStyle.ON_MEDIA || effectiveStyle == TimeStyle.ON_BRAND
        val secondaryIconAlpha = if (effectiveStyle == TimeStyle.ON_BRAND) ON_BRAND_SECONDARY_ALPHA else 1f

        binding.chatPin.isVisible = isPin
        applyIcon(
            binding.chatPin,
            if (useWhiteIcons) R.drawable.ic_chat_pin_white else R.drawable.ic_chat_pin,
            secondaryIconAlpha,
        )

        binding.chatSecret.isVisible = isSecret
        applyIcon(
            binding.chatSecret,
            if (useWhiteIcons) R.drawable.ic_chat_secret_white else R.drawable.ic_chat_secret,
            secondaryIconAlpha,
        )

        binding.chatRepresentative.isVisible = isRepresentative
        applyIcon(
            binding.chatRepresentative,
            if (useWhiteIcons) R.drawable.ic_chat_representative_white else R.drawable.ic_chat_representative,
            secondaryIconAlpha,
        )

        val showStatus = isMe && status != null
        binding.chatStatus.isVisible = showStatus
        if (showStatus) {
            val statusDrawableRes = when (status) {
                MessageStatus.SENDING.name ->
                    if (useWhiteIcons) R.drawable.ic_status_sending_white else R.drawable.ic_status_sending
                MessageStatus.SENT.name ->
                    if (useWhiteIcons) R.drawable.ic_status_sent_white else R.drawable.ic_status_sent
                MessageStatus.DELIVERED.name ->
                    if (useWhiteIcons) R.drawable.ic_status_delivered_white else R.drawable.ic_status_delivered
                MessageStatus.READ.name ->
                    if (effectiveStyle == TimeStyle.ON_BRAND) R.drawable.ic_status_read_white else R.drawable.ic_status_read
                else -> null
            }
            val statusAlpha = when {
                effectiveStyle != TimeStyle.ON_BRAND -> 1f
                status == MessageStatus.READ.name -> 1f
                else -> ON_BRAND_SECONDARY_ALPHA
            }
            applyIcon(binding.chatStatus, statusDrawableRes, statusAlpha)
            if (status == MessageStatus.SENDING.name) {
                (binding.chatStatus.drawable as? Animatable)?.start()
            }
        } else {
            applyIcon(binding.chatStatus, null, 1f)
        }
    }

    private fun applyIcon(
        view: ImageView,
        @DrawableRes resId: Int?,
        alpha: Float,
    ) {
        if (ImageViewCompat.getImageTintList(view) != null) {
            ImageViewCompat.setImageTintList(view, null)
        }
        view.clearColorFilter()
        view.alpha = alpha
        view.setImageDrawable(resId?.let { AppCompatResources.getDrawable(context, it)?.mutate() })
    }

    companion object {
        const val ON_BRAND_SECONDARY_ALPHA = 0.6f
    }
}
