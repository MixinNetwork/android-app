package one.mixin.android.ui.common.share.renderer

import android.content.Context
import android.view.LayoutInflater
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatContactCardBinding
import one.mixin.android.extension.nowInUtc
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.User
import one.mixin.android.widget.bubble.BubblePadding
import one.mixin.android.widget.bubble.ChatBubbleStyle
import one.mixin.android.widget.bubble.TimeStyle

open class ShareContactRenderer(val context: Context) {
    private val binding = ItemChatContactCardBinding.inflate(LayoutInflater.from(context), null, false)
    val contentView get() = binding.root

    init {
        (binding.chatLayout.layoutParams as ConstraintLayout.LayoutParams).horizontalBias = 0.5f
        binding.chatName.isVisible = false
    }

    fun render(
        user: User,
        isNightMode: Boolean,
    ) {
        binding.avatarIv.setInfo(
            user.fullName,
            user.avatarUrl,
            user.userId,
        )
        binding.nameTv.setName(user)
        binding.nameTv.setTextColor(ContextCompat.getColor(context, R.color.chat_bubble_on_brand_primary))
        binding.idTv.text = user.identityNumber
        ChatBubbleStyle.applySecondaryTextColor(
            binding.idTv,
            onBrand = true,
            defaultColorRes = R.color.gray_50,
        )

        binding.chatTime.load(
            true,
            nowInUtc(),
            MessageStatus.DELIVERED.name,
            isPin = false,
            isRepresentative = false,
            isSecret = true,
            style = TimeStyle.ON_BRAND,
        )

        ChatBubbleStyle.applyBubbleBackground(
            view = binding.chatContentLayout,
            isMe = true,
            isLast = true,
            isNightMode = isNightMode,
            padding = BubblePadding.CARD,
            useBrandFill = true,
        )
    }
}
