package one.mixin.android.ui.conversation.chathistory.holder

import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatRecallBinding
import one.mixin.android.ui.conversation.chathistory.ChatHistoryAdapter
import one.mixin.android.vo.ChatHistoryMessageItem
import one.mixin.android.vo.recalledMessageText
import one.mixin.android.widget.bubble.BubblePadding
import one.mixin.android.widget.bubble.ChatBubbleStyle
import one.mixin.android.widget.bubble.TimeStyle

class RecallHolder constructor(val binding: ItemChatRecallBinding) : BaseViewHolder(binding.root) {
    fun bind(
        messageItem: ChatHistoryMessageItem,
        isFirst: Boolean,
        isLast: Boolean,
        onItemListener: ChatHistoryAdapter.OnItemListener,
    ) {
        val ctx = itemView.context
        val isMe = meId == messageItem.userId
        if (isFirst && !isMe) {
            binding.chatName.visibility = View.VISIBLE
            binding.chatName.setMessageName(messageItem)
            binding.chatName.setTextColor(getColorById(messageItem.userId))
            binding.chatName.setOnClickListener {
                messageItem.userId?.let { userId ->
                    onItemListener.onUserClick(userId)
                }
            }
        } else {
            binding.chatName.visibility = View.GONE
        }

        chatLayout(isMe, isLast)
        ChatBubbleStyle.applyPrimaryTextColor(binding.recallTv, onBrand = isMe)
        ChatBubbleStyle.applyCompoundDrawableTint(binding.recallTv, onBrand = isMe)
        binding.chatTime.load(
            isMe = false,
            createdAt = messageItem.createdAt,
            status = null,
            isPin = false,
            isRepresentative = false,
            isSecret = false,
            style = if (isMe) TimeStyle.ON_BRAND else TimeStyle.DEFAULT,
        )
        binding.recallTv.text = recalledMessageText(
            ctx,
            meId,
            messageItem.userId,
            messageItem.participantUserId,
            messageItem.participantFullName,
        ) + " "
    }

    override fun chatLayout(
        isMe: Boolean,
        isLast: Boolean,
        isBlink: Boolean,
    ) {
        super.chatLayout(isMe, isLast, isBlink)
        val lp = (binding.chatMsgLayout.layoutParams as ConstraintLayout.LayoutParams)
        lp.horizontalBias = if (isMe) 1f else 0f
        setBubbleBackground(
            view = binding.chatMsgLayout,
            isMe = isMe,
            isLast = isLast,
            padding = BubblePadding.TEXT,
            useBrandFill = isMe,
        )
    }
}
