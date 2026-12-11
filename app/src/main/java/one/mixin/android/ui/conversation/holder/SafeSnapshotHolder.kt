package one.mixin.android.ui.conversation.holder

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.RelativeLayout
import androidx.core.view.isVisible
import one.mixin.android.Constants.Colors.SELECT_COLOR
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatSafeSnapshotBinding
import one.mixin.android.extension.dp
import one.mixin.android.extension.loadImage
import one.mixin.android.extension.messageAreaWidth
import one.mixin.android.extension.numberFormat8
import one.mixin.android.ui.conversation.adapter.MessageAdapter
import one.mixin.android.ui.conversation.holder.base.BaseViewHolder
import one.mixin.android.vo.MessageItem
import one.mixin.android.vo.isSecret
import one.mixin.android.widget.CoilRoundedHexagonTransformation
import one.mixin.android.widget.bubble.BubblePadding
import one.mixin.android.widget.bubble.ChatBubbleStyle
import one.mixin.android.widget.bubble.TimeStyle

class SafeSnapshotHolder constructor(val binding: ItemChatSafeSnapshotBinding) : BaseViewHolder(binding.root) {
    init {
        binding.chatLayout.layoutParams.width =
            minOf(208.dp, (itemView.context.messageAreaWidth() * 0.6).toInt())
    }

    private var onItemListener: MessageAdapter.OnItemListener? = null

    fun bind(
        messageItem: MessageItem,
        isLast: Boolean,
        hasSelect: Boolean,
        isSelect: Boolean,
        onItemListener: MessageAdapter.OnItemListener,
        isFirst: Boolean = false,
        isRepresentative: Boolean = false,
    ) {
        super.bind(messageItem)
        this.onItemListener = onItemListener
        val isMe = meId == messageItem.userId
        chatLayout(isMe, isLast)
        if (isFirst && !isMe) {
            binding.chatName.visibility = View.VISIBLE
            binding.chatName.setMessageName(messageItem)
            binding.chatName.setTextColor(getColorById(messageItem.userId))
            binding.chatName.setOnClickListener { onItemListener.onUserClick(messageItem.userId) }
        } else {
            binding.chatName.visibility = View.GONE
        }
        ChatBubbleStyle.applyPrimaryTextColor(binding.billTv, onBrand = isMe)
        ChatBubbleStyle.applyPrimaryTextColor(binding.billSymbolTv, onBrand = isMe)
        ChatBubbleStyle.applySecondaryTextColor(
            binding.billMemo,
            onBrand = isMe,
            defaultColorRes = R.color.snapshot_memo,
        )
        binding.chatSnapshotBg.setImageResource(
            if (isMe) R.drawable.bg_snapshot_me else R.drawable.bg_snapshot,
        )
        val showCoinStroke = isMe && messageItem.assetCollectionHash.isNullOrEmpty()
        binding.billIv.borderColor = Color.WHITE
        binding.billIv.borderWidth = if (showCoinStroke) 1.dp else 0
        if (messageItem.assetCollectionHash.isNullOrEmpty()) {
            binding.billIv.loadImage(messageItem.assetIcon, R.drawable.ic_avatar_place_holder)
        } else {
            binding.billIv.loadImage(messageItem.assetIcon, R.drawable.ic_avatar_place_holder, transformation = CoilRoundedHexagonTransformation())
        }
        val amount = messageItem.snapshotAmount
        if (!amount.isNullOrBlank()) {
            binding.billTv.text =
                if (amount.startsWith('-')) {
                    "-${amount.substring(1).numberFormat8()}"
                } else {
                    amount.numberFormat8()
                }
        }
        binding.billSymbolTv.text = messageItem.assetSymbol
        itemView.setOnLongClickListener {
            if (!hasSelect) {
                onItemListener.onLongClick(messageItem, absoluteAdapterPosition)
            } else {
                onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                true
            }
        }

        val memo = messageItem.formatMemo?.utf
        val memoLp = binding.billMemoLayout.layoutParams as RelativeLayout.LayoutParams
        if (memo.isNullOrBlank()) {
            binding.billMemo.isVisible = false
            binding.billMemo.text = null
            memoLp.topMargin = 2.dp
        } else {
            binding.billMemo.isVisible = true
            binding.billMemo.text = memo
            memoLp.topMargin = 6.dp
        }
        binding.billMemoLayout.layoutParams = memoLp
        binding.chatTime.load(
            isMe,
            messageItem.createdAt,
            messageItem.status,
            messageItem.isPin ?: false,
            isRepresentative = isRepresentative,
            isSecret = messageItem.isSecret(),
            style = if (isMe) TimeStyle.ON_BRAND else TimeStyle.DEFAULT,
        )
        if (hasSelect && isSelect) {
            itemView.setBackgroundColor(SELECT_COLOR)
        } else {
            itemView.setBackgroundColor(Color.TRANSPARENT)
        }
        itemView.setOnClickListener {
            if (hasSelect) {
                onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
            }
        }
        binding.chatLayout.setOnClickListener {
            if (hasSelect) {
                onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
            } else {
                onItemListener.onBillClick(messageItem)
            }
        }
        binding.chatLayout.setOnLongClickListener {
            if (!hasSelect) {
                onItemListener.onLongClick(messageItem, absoluteAdapterPosition)
            } else {
                onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                true
            }
        }
    }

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
            padding = BubblePadding.CARD,
            useBrandFill = isMe,
        )
    }
}
