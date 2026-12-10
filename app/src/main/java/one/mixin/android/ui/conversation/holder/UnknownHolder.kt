package one.mixin.android.ui.conversation.holder

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isVisible
import one.mixin.android.Constants.Colors.SELECT_COLOR
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatUnknownBinding
import one.mixin.android.extension.highlightStarTag
import one.mixin.android.ui.conversation.adapter.MessageAdapter
import one.mixin.android.ui.conversation.holder.base.BaseViewHolder
import one.mixin.android.vo.MessageItem
import one.mixin.android.widget.bubble.BubblePadding
import one.mixin.android.widget.bubble.ChatBubbleStyle

class UnknownHolder constructor(val binding: ItemChatUnknownBinding) : BaseViewHolder(binding.root) {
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
        hasSelect: Boolean,
        isSelect: Boolean,
        onItemListener: MessageAdapter.OnItemListener,
    ) {
        if (hasSelect && isSelect) {
            itemView.setBackgroundColor(SELECT_COLOR)
        } else {
            itemView.setBackgroundColor(Color.TRANSPARENT)
        }

        itemView.setOnLongClickListener {
            if (!hasSelect) {
                onItemListener.onLongClick(messageItem, absoluteAdapterPosition)
            } else {
                onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                true
            }
        }

        itemView.setOnClickListener {
            if (hasSelect) {
                onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
            }
        }

        val isMe = meId == messageItem.userId
        ChatBubbleStyle.applyPrimaryTextColor(binding.chatTv, onBrand = isMe)

        val learn: String = MixinApplication.get().getString(R.string.Learn_More)
        val info = MixinApplication.get().getString(R.string.chat_not_support, "**$learn**")
        val learnUrl = MixinApplication.get().getString(R.string.chat_not_support_url)
        binding.chatTv.highlightStarTag(
            info,
            arrayOf(learnUrl),
            color = if (isMe) Color.WHITE else itemView.context.getColor(R.color.colorBlue),
            onItemListener = onItemListener,
            underline = isMe,
        )

        if (isFirst && !isMe) {
            binding.chatName.visibility = View.VISIBLE
            binding.chatName.setMessageName(messageItem)
            binding.chatName.setOnClickListener { onItemListener.onUserClick(messageItem.userId) }
            binding.chatName.setTextColor(getColorById(messageItem.userId))
        } else {
            binding.chatName.visibility = View.GONE
        }
        chatLayout(isMe, isLast)
        binding.chatTime.chatStatus.isVisible = false
    }
}
