package one.mixin.android.ui.conversation.chathistory.holder

import android.view.View
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatContactCardBinding
import one.mixin.android.extension.dp
import one.mixin.android.session.Session
import one.mixin.android.ui.conversation.chathistory.ChatHistoryAdapter
import one.mixin.android.vo.ChatHistoryMessageItem
import one.mixin.android.vo.MessageStatus
import one.mixin.android.widget.bubble.BubblePadding
import one.mixin.android.widget.bubble.ChatBubbleStyle
import one.mixin.android.widget.bubble.TimeStyle

class ContactCardHolder(val binding: ItemChatContactCardBinding) : BaseViewHolder(binding.root) {
    fun bind(
        messageItem: ChatHistoryMessageItem,
        isLast: Boolean,
        isFirst: Boolean = false,
        onItemListener: ChatHistoryAdapter.OnItemListener,
    ) {
        super.bind(messageItem)
        binding.avatarIv.setInfo(
            messageItem.sharedUserFullName,
            messageItem.sharedUserAvatarUrl,
            messageItem.sharedUserId ?: "0",
        )
        val isMe = messageItem.userId == Session.getAccountId()
        binding.nameTv.setOnBrandBadge(isMe)
        binding.nameTv.setName(messageItem)
        binding.idTv.text = messageItem.sharedUserIdentityNumber
        ChatBubbleStyle.applyPrimaryTextColor(binding.nameTv.textView, onBrand = isMe)
        ChatBubbleStyle.applySecondaryTextColor(
            binding.idTv,
            onBrand = isMe,
            defaultColorRes = R.color.gray_50,
        )

        if (isFirst && !isMe) {
            binding.chatName.visibility = View.VISIBLE
            binding.chatName.setMessageName(messageItem)
            binding.chatName.setTextColor(getColorById(messageItem.userId))
            binding.chatName.setOnClickListener { onItemListener.onUserClick(messageItem.userId) }
        } else {
            binding.chatName.visibility = View.GONE
        }

        binding.chatTime.load(
            isMe,
            messageItem.createdAt,
            MessageStatus.DELIVERED.name,
            false,
            isRepresentative = false,
            isSecret = false,
            style = if (isMe) TimeStyle.ON_BRAND else TimeStyle.DEFAULT,
        )

        chatLayout(isMe, isLast)
        binding.chatContentLayout.setOnClickListener {
            onItemListener.onContactCardClick(messageItem.sharedUserId!!)
        }
        if (messageItem.transcriptId == null) {
            binding.root.setOnLongClickListener {
                onItemListener.onMenu(binding.chatJump, messageItem)
                true
            }
            binding.chatContentLayout.setOnLongClickListener {
                onItemListener.onMenu(binding.chatJump, messageItem)
                true
            }
            chatJumpLayout(binding.chatJump, isMe, messageItem.messageId, R.id.chat_layout, onItemListener)
        }
    }

    override fun chatLayout(
        isMe: Boolean,
        isLast: Boolean,
        isBlink: Boolean,
    ) {
        super.chatLayout(isMe, isLast, isBlink)
        (binding.chatLayout.layoutParams as ConstraintLayout.LayoutParams).horizontalBias =
            if (isMe) 1f else 0f
        setBubbleBackground(
            view = binding.chatContentLayout,
            isMe = isMe,
            isLast = isLast,
            padding = BubblePadding.CARD,
            useBrandFill = isMe,
        )
    }
}
