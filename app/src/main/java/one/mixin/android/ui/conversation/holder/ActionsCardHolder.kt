package one.mixin.android.ui.conversation.holder

import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import android.widget.ImageView
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.isVisible
import one.mixin.android.Constants.Colors.SELECT_COLOR
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatActionsCardBinding
import one.mixin.android.extension.dp
import one.mixin.android.extension.heavyClickVibrate
import one.mixin.android.extension.maxCardWidth
import one.mixin.android.ui.conversation.adapter.MessageAdapter
import one.mixin.android.ui.conversation.holder.base.BaseViewHolder
import one.mixin.android.ui.conversation.holder.base.Terminable
import one.mixin.android.ui.media.pager.overlay.MediaThumbLocation
import one.mixin.android.ui.media.pager.overlay.MediaThumbViewHolder
import one.mixin.android.util.ColorUtil
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.mention.MentionRenderCache
import one.mixin.android.vo.AppCardData
import one.mixin.android.vo.MessageItem
import one.mixin.android.vo.isSecret
import one.mixin.android.widget.ActionButton

class ActionsCardHolder(val binding: ItemChatActionsCardBinding) :
    BaseViewHolder(binding.root),
    Terminable,
    MediaThumbViewHolder {
    private val coverHiddenState = mutableStateOf(false)
    private var coverScreenRect: RectF? = null
    private var coverDrawable: Drawable? = null

    override val thumbMessageId: String? get() = currentMessageId

    override fun createThumbLocation(clipHost: View?): MediaThumbLocation? {
        val rect = coverScreenRect ?: return null
        val drawableCopy =
            coverDrawable?.let { d ->
                d.constantState?.newDrawable(itemView.resources)?.mutate() ?: d
            }
        return MediaThumbLocation.fromScreenBounds(
            screenRect = rect,
            clipHost = clipHost,
            cornerRadii = MediaThumbLocation.topRadii(6.dp.toFloat()),
            drawable = drawableCopy,
            scaleType = ImageView.ScaleType.CENTER_CROP,
            setSourceVisible = { visible ->
                coverHiddenState.value = !visible
                Snapshot.sendApplyNotifications()
                binding.chatContentLayout.invalidate()
                for (i in 0 until binding.chatContentLayout.childCount) {
                    binding.chatContentLayout.getChildAt(i).invalidate()
                }
            },
        )
    }
    init {
        binding.chatGroupLayout.layoutParams = binding.chatGroupLayout.layoutParams.apply {
            width = itemView.context.maxCardWidth() - 6.dp
        }
        binding.chatGroupLayout.setLineSpacing(6.dp)
    }

    private val radius by lazy {
        4.dp
    }

    fun bind(
        messageItem: MessageItem,
        isFirst: Boolean,
        isLast: Boolean,
        hasSelect: Boolean,
        isSelect: Boolean,
        isRepresentative: Boolean,
        onItemListener: MessageAdapter.OnItemListener,
    ) {
        super.bind(messageItem)
        coverHiddenState.value = false
        coverScreenRect = null
        coverDrawable = null
        val isMe = meId == messageItem.userId
        chatLayout(isMe, isLast)
        if (hasSelect && isSelect) {
            itemView.setBackgroundColor(SELECT_COLOR)
        } else {
            itemView.setBackgroundColor(Color.TRANSPARENT)
        }
        val longClickListener =
            View.OnLongClickListener {
                if (!hasSelect) {
                    onItemListener.onLongClick(messageItem, absoluteAdapterPosition)
                } else {
                    onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                    true
                }
            }
        itemView.setOnLongClickListener(longClickListener)
        binding.chatLayout.setOnLongClickListener(longClickListener)
        chatJumpLayout(binding.chatJump, isMe, messageItem.expireIn, messageItem.expireAt, R.id.chat_layout)

        if (isFirst && !isMe) {
            binding.chatName.visibility = View.VISIBLE
            binding.chatName.setMessageName(messageItem)
            binding.chatName.setTextColor(getColorById(messageItem.userId))
            binding.chatName.setOnClickListener { onItemListener.onUserClick(messageItem.userId) }
        } else {
            binding.chatName.visibility = View.GONE
        }
        val actionCard =
            GsonHelper.customGson.fromJson(messageItem.content, AppCardData::class.java)
        val mentionUserMap =
            messageItem.mentions
                ?.takeIf { it.isNotBlank() }
                ?.let { MentionRenderCache.singleton.getMentionRenderContext(it)?.userMap }
                .orEmpty()
        val contentClick = {
            if (hasSelect) {
                onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
            }
        }
        binding.chatContentLayout.setContent {
            AppCard(
                actionCard,
                contentClick = contentClick,
                contentLongClick = {
                    if (!hasSelect) {
                        itemView.context.heavyClickVibrate()
                        onItemListener.onLongClick(messageItem, absoluteAdapterPosition)
                    } else {
                        onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                    }
                },
                urlClick = { url ->
                    onItemListener.onUrlClick(url)
                },
                urlLongClick = { url ->
                    onItemListener.onUrlLongClick(url)
                },
                botClick = { str -> onItemListener.onMentionClick(str) },
                width = null, createdAt = messageItem.createdAt, isLast, isMe,
                messageItem.status,
                messageItem.isPin ?: false,
                isRepresentative = isRepresentative,
                isSecret = messageItem.isSecret(),
                coverClick = {
                    if (hasSelect) {
                        onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                    } else {
                        onItemListener.onImageClick(messageItem, binding.chatContentLayout)
                    }
                },
                mentionUserMap = mentionUserMap,
                coverAlpha = { if (coverHiddenState.value) 0f else 1f },
                onCoverPositioned = { rect -> coverScreenRect = rect },
                onCoverDrawableReady = { drawable -> coverDrawable = drawable },
            )
        }
        binding.chatGroupLayout.removeAllViews()
        if (!actionCard.actions.isNullOrEmpty()) {
            binding.chatGroupLayout.isVisible = true
            for (b in actionCard.actions) {
                val button = ActionButton(itemView.context, b.externalLink, b.sendLink)
                button.setTextColor(
                    try {
                        ColorUtil.parseColor(b.color.trim())
                    } catch (e: Throwable) {
                        Color.BLACK
                    },
                )
                button.setTypeface(null, Typeface.BOLD)
                button.setText(b.label)
                binding.chatGroupLayout.addView(button)
                button.setOnLongClickListener {
                    if (!hasSelect) {
                        onItemListener.onLongClick(messageItem, absoluteAdapterPosition)
                    } else {
                        true
                    }
                }
                button.setOnClickListener {
                    if (hasSelect) {
                        onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                    } else {
                        onItemListener.onActionClick(b.action, messageItem.userId, actionCard.appId)
                    }
                }
            }
            binding.chatLayout.setOnClickListener {
                if (hasSelect) {
                    onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                }
            }
        } else {
            binding.chatGroupLayout.isVisible = false
            binding.chatLayout.setOnClickListener {
                if (hasSelect) {
                    onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                }
            }
        }

        itemView.setOnClickListener {
            if (hasSelect) {
                onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
            }
        }
    }

    override fun chatLayout(
        isMe: Boolean,
        isLast: Boolean,
        isBlink: Boolean,
    ) {
        super.chatLayout(isMe, isLast, isBlink)
        if (isMe) {
            if (isLast) {
                setItemBackgroundResource(
                    binding.chatContentLayout,
                    R.drawable.chat_bubble_post_me_last,
                    R.drawable.chat_bubble_post_me_last_night,
                )
            } else {
                setItemBackgroundResource(
                    binding.chatContentLayout,
                    R.drawable.chat_bubble_post_me,
                    R.drawable.chat_bubble_post_me_night,
                )
            }
            (binding.chatLayout.layoutParams as ConstraintLayout.LayoutParams).horizontalBias = 1f
            (binding.chatGroupLayout.layoutParams as MarginLayoutParams).marginStart = 6.dp
            (binding.chatGroupLayout.layoutParams as MarginLayoutParams).marginEnd = 14.dp
        } else {
            (binding.chatLayout.layoutParams as ConstraintLayout.LayoutParams).horizontalBias = 0f
            (binding.chatGroupLayout.layoutParams as MarginLayoutParams).marginStart = 12.dp
            (binding.chatGroupLayout.layoutParams as MarginLayoutParams).marginEnd = 8.dp
            if (isLast) {
                setItemBackgroundResource(
                    binding.chatContentLayout,
                    R.drawable.chat_bubble_post_other_last,
                    R.drawable.chat_bubble_post_other_last_night,
                )
            } else {
                setItemBackgroundResource(
                    binding.chatContentLayout,
                    R.drawable.chat_bubble_post_other,
                    R.drawable.chat_bubble_post_other_night,
                )
            }
        }
    }
}
