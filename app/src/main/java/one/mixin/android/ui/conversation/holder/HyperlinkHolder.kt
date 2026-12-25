package one.mixin.android.ui.conversation.holder

import android.graphics.Color
import android.graphics.Typeface
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import one.mixin.android.Constants.Colors.LINK_COLOR
import one.mixin.android.Constants.Colors.SELECT_COLOR
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatHyperlinkBinding
import one.mixin.android.extension.dp
import one.mixin.android.extension.initChatMode
import one.mixin.android.extension.maxItemWidth
import one.mixin.android.extension.renderMessage
import one.mixin.android.ui.conversation.adapter.MessageAdapter
import one.mixin.android.ui.conversation.holder.base.BaseViewHolder
import one.mixin.android.ui.conversation.holder.base.Terminable
import one.mixin.android.util.mention.MentionRenderCache
import one.mixin.android.vo.MessageItem
import one.mixin.android.vo.isSecret
import one.mixin.android.widget.bubble.ChatBubbleStyle
import one.mixin.android.widget.bubble.TimeStyle
import one.mixin.android.widget.linktext.AutoLinkMode

class HyperlinkHolder constructor(val binding: ItemChatHyperlinkBinding) : BaseViewHolder(binding.root), Terminable {
    private val maxWidth = itemView.context.maxItemWidth()

    init {
        binding.chatTv.initChatMode(LINK_COLOR)
        binding.chatTv.setSelectedStateColor(SELECT_COLOR)
        (binding.chatLayout.layoutParams as ConstraintLayout.LayoutParams).matchConstraintMaxWidth = maxWidth
        updateDescriptionMaxWidth()
    }

    private fun updateDescriptionMaxWidth() {
        val descLp = binding.chatDescriptionLayout.layoutParams as ConstraintLayout.LayoutParams
        val lineSpace =
            if (binding.line.visibility == View.VISIBLE) {
                binding.line.layoutParams.width.coerceAtLeast(0) + descLp.marginStart + descLp.marginEnd
            } else {
                descLp.marginEnd
            }
        val available =
            (maxWidth - binding.chatLayout.paddingLeft - binding.chatLayout.paddingRight - lineSpace)
                .coerceAtLeast(0)
        binding.chatDescriptionLayout.setMaxWidth(available)
    }

    override fun chatLayout(
        isMe: Boolean,
        isLast: Boolean,
        isBlink: Boolean,
    ) {
        super.chatLayout(isMe, isLast, isBlink)
        val lp = (binding.chatLayout.layoutParams as ConstraintLayout.LayoutParams)
        if (isMe) {
            lp.horizontalBias = 1f
            if (isLast) {
                setItemBackgroundResource(
                    binding.chatLayout,
                    R.drawable.chat_bubble_me_last,
                    R.drawable.chat_bubble_me_last_night,
                )
            } else {
                setItemBackgroundResource(
                    binding.chatLayout,
                    R.drawable.chat_bubble_me,
                    R.drawable.chat_bubble_me_night,
                )
            }
        } else {
            lp.horizontalBias = 0f
            if (isLast) {
                setItemBackgroundResource(
                    binding.chatLayout,
                    R.drawable.chat_bubble_other_last,
                    R.drawable.chat_bubble_other_last_night,
                )
            } else {
                setItemBackgroundResource(
                    binding.chatLayout,
                    R.drawable.chat_bubble_other,
                    R.drawable.chat_bubble_other_night,
                )
            }
        }
        ChatBubbleStyle.applyBubbleColor(binding.chatLayout, isMe)
        ChatBubbleStyle.alignSenderName(binding.chatName, binding.chatLayout)
        updateDescriptionMaxWidth()
    }

    private var onItemListener: MessageAdapter.OnItemListener? = null

    fun bind(
        messageItem: MessageItem,
        keyword: String?,
        isLast: Boolean,
        isFirst: Boolean = false,
        hasSelect: Boolean,
        isSelect: Boolean,
        isRepresentative: Boolean,
        onItemListener: MessageAdapter.OnItemListener,
    ) {
        super.bind(messageItem)
        this.onItemListener = onItemListener
        if (hasSelect && isSelect) {
            itemView.setBackgroundColor(SELECT_COLOR)
        } else {
            itemView.setBackgroundColor(Color.TRANSPARENT)
        }
        binding.chatTv.setOnLongClickListener {
            if (!hasSelect) {
                onItemListener.onLongClick(messageItem, absoluteAdapterPosition)
            } else {
                onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                true
            }
        }

        binding.chatTv.setAutoLinkOnLongClickListener { autoLinkMode, matchedText ->
            when (autoLinkMode) {
                AutoLinkMode.MODE_URL -> {
                    onItemListener.onUrlLongClick(matchedText)
                }
                else -> {
                }
            }
        }

        binding.chatTv.setAutoLinkOnClickListener { autoLinkMode, matchedText ->
            when (autoLinkMode) {
                AutoLinkMode.MODE_URL -> {
                    onItemListener.onUrlClick(matchedText)
                }
                AutoLinkMode.MODE_MENTION, AutoLinkMode.MODE_BOT -> {
                    onItemListener.onMentionClick(matchedText)
                }
                AutoLinkMode.MODE_PHONE -> {
                    onItemListener.onPhoneClick(matchedText)
                }
                AutoLinkMode.MODE_EMAIL -> {
                    onItemListener.onEmailClick(matchedText)
                }
                else -> {
                }
            }
        }

        binding.chatTv.setOnClickListener {
            if (hasSelect) {
                onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
            }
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
        ChatBubbleStyle.applyAutoLinkStyle(binding.chatTv, onBrand = isMe, underlineOnBrand = false)
        if (isMe) {
            binding.chatTv.setBackgroundResource(R.drawable.bg_hyperlink_url_on_brand)
            binding.chatTv.setPadding(4.dp, 2.dp, 4.dp, 2.dp)
        } else {
            binding.chatTv.background = null
            binding.chatTv.setPadding(0, 0, 0, 0)
        }
        ChatBubbleStyle.applyPrimaryTextColor(binding.chatNameTv, onBrand = isMe)
        ChatBubbleStyle.applySecondaryTextColor(binding.chatDescriptionTv, onBrand = isMe)
        binding.chatDescriptionTv.setTypeface(
            if (isMe) Typeface.DEFAULT else null,
            if (isMe) Typeface.NORMAL else Typeface.ITALIC,
        )
        if (isMe) {
            binding.line.setBackgroundResource(R.drawable.bg_hyperlink_line_on_brand)
        } else {
            binding.line.setBackgroundColor(itemView.context.getColor(R.color.colorBlue))
        }
        if (messageItem.mentions?.isNotBlank() == true) {
            val mentionRenderContext =
                MentionRenderCache.singleton.getMentionRenderContext(
                    messageItem.mentions,
                )
            binding.chatTv.renderMessage(messageItem.content, keyword, mentionRenderContext)
        } else {
            binding.chatTv.renderMessage(messageItem.content, keyword)
        }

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
            messageItem.status,
            messageItem.isPin ?: false,
            isRepresentative = isRepresentative,
            isSecret = messageItem.isSecret(),
            style = if (isMe) TimeStyle.ON_BRAND else TimeStyle.DEFAULT,
        )

        itemView.setOnClickListener {
            if (hasSelect) {
                onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
            }
        }

        val hasTitle = !messageItem.siteName.isNullOrBlank()
        val hasDescription = !messageItem.siteDescription.isNullOrBlank()
        binding.chatNameTv.visibility =
            if (hasTitle) {
                binding.chatNameTv.text = messageItem.siteName
                View.VISIBLE
            } else {
                View.GONE
            }

        binding.chatDescriptionTv.visibility =
            if (hasDescription) {
                binding.chatDescriptionTv.text = messageItem.siteDescription
                View.VISIBLE
            } else {
                View.GONE
            }

        binding.line.visibility = if (hasTitle || hasDescription) View.VISIBLE else View.GONE
        val lineLp = binding.line.layoutParams as ConstraintLayout.LayoutParams
        val targetTop = if (hasTitle) R.id.chat_name_tv else R.id.chat_description_layout
        val targetBottom = if (hasDescription) R.id.chat_description_layout else R.id.chat_name_tv
        if (lineLp.topToTop != targetTop || lineLp.bottomToBottom != targetBottom) {
            lineLp.topToTop = targetTop
            lineLp.bottomToBottom = targetBottom
            binding.line.layoutParams = lineLp
        }
        chatLayout(isMe, isLast)
    }
}
