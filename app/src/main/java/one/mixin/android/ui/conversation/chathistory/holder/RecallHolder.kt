package one.mixin.android.ui.conversation.chathistory.holder

import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatRecallBinding
import one.mixin.android.ui.conversation.chathistory.ChatHistoryAdapter
import one.mixin.android.vo.ChatHistoryMessageItem
import one.mixin.android.vo.recalledMessageText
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
        if (isMe) {
            lp.horizontalBias = 1f
            if (isLast) {
                setItemBackgroundResource(
                    binding.chatMsgLayout,
                    R.drawable.chat_bubble_me_last,
                    R.drawable.chat_bubble_me_last_night,
                )
            } else {
                setItemBackgroundResource(
                    binding.chatMsgLayout,
                    R.drawable.chat_bubble_me,
                    R.drawable.chat_bubble_me_night,
                )
            }
        } else {
            lp.horizontalBias = 0f
            if (isLast) {
                setItemBackgroundResource(
                    binding.chatMsgLayout,
                    R.drawable.chat_bubble_other_last,
                    R.drawable.chat_bubble_other_last_night,
                )
            } else {
                setItemBackgroundResource(
                    binding.chatMsgLayout,
                    R.drawable.chat_bubble_other,
                    R.drawable.chat_bubble_other_night,
                )
            }
        }
        ChatBubbleStyle.applyBubbleColor(binding.chatMsgLayout, isMe)
        ChatBubbleStyle.alignSenderName(binding.chatName, binding.chatMsgLayout)
    }
}
