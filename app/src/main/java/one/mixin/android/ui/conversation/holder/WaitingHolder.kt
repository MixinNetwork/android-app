package one.mixin.android.ui.conversation.holder

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout
import androidx.core.view.isVisible
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatWaitingBinding
import one.mixin.android.extension.highlightStarTag
import one.mixin.android.ui.conversation.adapter.MessageAdapter
import one.mixin.android.ui.conversation.holder.base.BaseViewHolder
import one.mixin.android.vo.MessageItem
import one.mixin.android.vo.isSignal
import one.mixin.android.widget.bubble.BubblePadding
import one.mixin.android.widget.bubble.ChatBubbleStyle

class WaitingHolder constructor(
    val binding: ItemChatWaitingBinding,
    private val onItemListener: MessageAdapter.OnItemListener,
) : BaseViewHolder(binding.root) {
    override fun chatLayout(
        isMe: Boolean,
        isLast: Boolean,
        isBlink: Boolean,
    ) {
        super.chatLayout(isMe, isLast, isBlink)
        (binding.chatLayout.layoutParams as LinearLayout.LayoutParams).gravity =
            if (isMe) Gravity.END else Gravity.START
        setBubbleBackground(
            view = binding.chatLayout,
            isMe = isMe,
            isLast = isLast,
            padding = BubblePadding.TEXT,
            useBrandFill = isMe,
        )
    }

    fun bind(
        messageItem: MessageItem,
        isLast: Boolean,
        isFirst: Boolean,
        onItemListener: MessageAdapter.OnItemListener,
    ) {
        val isMe = meId == messageItem.userId
        ChatBubbleStyle.applyPrimaryTextColor(binding.chatTv, onBrand = isMe)
        if (messageItem.isSignal()) {
            val learn: String = MixinApplication.get().getString(R.string.Learn_More)
            val info =
                MixinApplication.get().getString(
                    R.string.chat_waiting,
                    if (isMe) {
                        MixinApplication.get().getString(R.string.desktop)
                    } else {
                        messageItem.userFullName
                    },
                    "**$learn**",
                )
            val learnUrl = MixinApplication.get().getString(R.string.secret_url)
            binding.chatTv.highlightStarTag(
                info,
                arrayOf(learnUrl),
                color = if (isMe) Color.WHITE else itemView.context.getColor(R.color.colorBlue),
                onItemListener = onItemListener,
                underline = isMe,
            )
        } else {
            binding.chatTv.setText(R.string.chat_decryption_failed)
        }
        if (isFirst && !isMe) {
            binding.chatName.isVisible = true
            binding.chatName.setMessageName(messageItem)
            binding.chatName.setOnClickListener { onItemListener.onUserClick(messageItem.userId) }
            binding.chatName.setTextColor(getColorById(messageItem.userId))
        } else {
            binding.chatName.isVisible = false
        }
        chatLayout(isMe, isLast)
        binding.chatTime.chatStatus.isVisible = false
    }
}
