package one.mixin.android.ui.common.share.renderer

import android.content.Context
import android.view.LayoutInflater
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.isVisible
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatActionCardBinding
import one.mixin.android.extension.dp
import one.mixin.android.extension.loadRoundImage
import one.mixin.android.vo.AppCardData
import one.mixin.android.widget.bubble.BubblePadding
import one.mixin.android.widget.bubble.ChatBubbleStyle

open class ShareAppCardRenderer(context: Context) {
    private val binding = ItemChatActionCardBinding.inflate(LayoutInflater.from(context), null, false)
    val contentView get() = binding.root

    init {
        (binding.chatLayout.layoutParams as ConstraintLayout.LayoutParams).horizontalBias = 0.5f
        binding.chatName.isVisible = false
    }

    fun render(
        actionCard: AppCardData,
        isNightMode: Boolean,
    ) {
        binding.chatIcon.loadRoundImage(actionCard.iconUrl, 4.dp, R.drawable.holder_bot)
        binding.chatTitle.text = actionCard.title
        binding.chatDescription.text = actionCard.description
        binding.chatTime.isVisible = false
        ChatBubbleStyle.applyBubbleBackground(
            view = binding.chatContentLayout,
            isMe = false,
            isLast = false,
            isNightMode = isNightMode,
            padding = BubblePadding.CARD,
            useBrandFill = false,
        )
    }
}
