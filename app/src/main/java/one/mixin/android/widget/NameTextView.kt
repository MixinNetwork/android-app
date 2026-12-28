package one.mixin.android.widget

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build.VERSION
import android.os.Build.VERSION_CODES
import android.text.InputFilter
import android.text.SpannableString
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.LinearLayoutCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import one.mixin.android.R
import one.mixin.android.databinding.ViewNameTextBinding
import one.mixin.android.extension.dpToPx
import one.mixin.android.extension.equalsIgnoreCase
import one.mixin.android.extension.highLight
import one.mixin.android.extension.spToPx
import one.mixin.android.vo.Account
import one.mixin.android.vo.CallUser
import one.mixin.android.vo.ChatHistoryMessageItem
import one.mixin.android.vo.ChatMinimal
import one.mixin.android.vo.ConversationItem
import one.mixin.android.vo.ConversationMinimal
import one.mixin.android.vo.ExploreApp
import one.mixin.android.vo.MaoUser
import one.mixin.android.vo.MessageItem
import one.mixin.android.vo.ParticipantItem
import one.mixin.android.vo.QuoteMessageItem
import one.mixin.android.vo.SearchBot
import one.mixin.android.vo.SearchMessageDetailItem
import one.mixin.android.vo.SearchMessageItem
import one.mixin.android.vo.User
import one.mixin.android.vo.UserItem
import one.mixin.android.vo.isBotIdentityNumber
import one.mixin.android.vo.isGroupConversation
import one.mixin.android.vo.membershipIcon
import one.mixin.android.widget.lottie.RLottieDrawable

class NameTextView : LinearLayoutCompat {
    private val badgeSize: Int

    private val binding = ViewNameTextBinding.inflate(LayoutInflater.from(context), this)
    val textView get() = binding.nameText
    private val iconView get() = binding.nameIcon
    private val iconContainer get() = binding.iconContainer

    private var iconClickListener: OnClickListener? = null

    constructor(context: Context) : this(context, null)

    constructor(context: Context, attributeSet: AttributeSet?) : super(context, attributeSet) {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val a = context.obtainStyledAttributes(attributeSet, R.styleable.NameTextView)
        val badgePadding = a.getDimensionPixelSize(R.styleable.NameTextView_badgePadding, dp4)
        badgeSize = a.getDimensionPixelSize(R.styleable.NameTextView_badgeSize, dp16)

        textView.compoundDrawablePadding = badgePadding
        iconView.updateLayoutParams<MarginLayoutParams> {
            width = badgeSize
            height = badgeSize
        }
        iconContainer.updateLayoutParams<MarginLayoutParams> {
            marginStart = badgePadding
        }

        val textSize = a.getDimension(R.styleable.NameTextView_textSize, sp14)
        textView.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)

        val textColorAttr = a.getResourceId(R.styleable.NameTextView_textColor, R.attr.text_primary)
        val textColor = getColorFromAttr(context, textColorAttr)

        textView.setTextColor(textColor)

        val textFontWeight = a.getInt(R.styleable.NameTextView_textFontWeight, Typeface.NORMAL)
        if (VERSION.SDK_INT >= VERSION_CODES.P) {
            val typeface = Typeface.create(textView.typeface, textFontWeight)
            textView.typeface = typeface
        } else {
            if (textFontWeight >= 500) {
                textView.setTypeface(textView.typeface, Typeface.BOLD)
            } else {
                textView.setTypeface(textView.typeface, Typeface.NORMAL)
            }
        }

        val ellipsize = a.getString(R.styleable.NameTextView_ellipsize)
        textView.ellipsize = when {
            ellipsize?.equalsIgnoreCase("end") == true -> TextUtils.TruncateAt.END
            ellipsize?.equalsIgnoreCase("start") == true -> TextUtils.TruncateAt.START
            ellipsize?.equalsIgnoreCase("middle") == true -> TextUtils.TruncateAt.MIDDLE
            else -> TextUtils.TruncateAt.END // default end
        }
        val maxWidth = a.getDimensionPixelSize(R.styleable.NameTextView_maxWidth, 0)
        if (maxWidth > 0) {
            textView.maxWidth = maxWidth
        }
        val minWidth = a.getDimensionPixelSize(R.styleable.NameTextView_minWidth, 0)
        if (maxWidth > 0) {
            textView.minWidth = minWidth
        }
        val maxLength = a.getInt(R.styleable.NameTextView_maxLength, 0)
        if (maxLength > 0) {
            textView.filters = arrayOf(InputFilter.LengthFilter(maxLength))
        }
        val lines = a.getInt(R.styleable.NameTextView_lines, 1)
        textView.maxLines = lines
        a.recycle()
        textView.includeFontPadding = false
    }

    private fun getColorFromAttr(context: Context, attr: Int): Int {
        val theme = context.theme
        val typedValue = TypedValue()
        theme.resolveAttribute(attr, typedValue, true)
        return if (typedValue.resourceId != 0) {
            resources.getColor(typedValue.resourceId, theme)
        } else {
            typedValue.data
        }
    }

    fun setTextColor(color: Int) {
        this.textView.setTextColor(color)
    }

    fun setTextOnly(text: String?) {
        this.textView.text = text
        iconView.isVisible = false
        iconView.stopAnimation()
        this.textView.setCompoundDrawables(null, null, null, null)
    }

    fun setTextOnly(text: SpannableString?) {
        this.textView.text = text
        iconView.isVisible = false
        iconView.stopAnimation()
        this.textView.setCompoundDrawables(null, null, null, null)
    }

    fun setTextOnly(@StringRes text: Int) {
        textView.setText(text)
        iconView.isVisible = false
        iconView.stopAnimation()
        this.textView.setCompoundDrawables(null, null, null, null)
    }

    fun setGroupName(text: String?) {
        setTextOnly(text)
        val icon = AppCompatResources.getDrawable(context, R.drawable.ic_group_badge)?.apply {
            setBounds(0, 0, badgeSize, badgeSize)
        }
        textView.setCompoundDrawablesRelative(null, null, icon, null)
    }

    fun setVerifiedName(text: String, isVerified: Boolean) {
        setTextOnly(text)
        if (!isVerified) return

        val icon = AppCompatResources.getDrawable(context, R.drawable.ic_user_verified)?.apply {
            setBounds(0, 0, badgeSize, badgeSize)
        }
        textView.setCompoundDrawables(null, null, icon, null)
    }

    fun setName(user: User) {
        this.textView.text = user.fullName
        if (user.isProsperity()) {
            iconView.isVisible = true
            val drawable = iconView.drawable as? RLottieDrawable ?: RLottieDrawable(
                R.raw.prosperity,
                "prosperity",
                badgeSize,
                badgeSize,
            ).apply {
                setAllowDecodeSingleFrame(true)
                setAutoRepeat(1)
                setAutoRepeatCount(Int.MAX_VALUE)
            }
            iconView.setImageDrawable(drawable)
            drawable.start()
        } else {
            val badge = getBadge(user)
            if (badge != null) {
                iconView.isVisible = true
                iconView.setImageDrawable(badge)
            } else {
                iconView.isVisible = false
            }
            iconView.stopAnimation()
        }
    }

    fun setName(user: MaoUser) {
        this.textView.text = user.fullName
        if (user.isProsperity()) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(user), null)
    }

    fun setName(user: SearchBot) {
        this.textView.text = user.fullName
        if (user.isProsperity()) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(user), null)
    }

    fun setName(user: User, text: String) {
        this.textView.text = text
        if (user.isProsperity()) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(user), null)
    }

    fun setName(user: UserItem) {
        this.textView.text = user.fullName
        if (user.isProsperity()) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(user), null)
    }

    fun setName(account: Account) {
        this.textView.text = account.fullName
        if (account.membership?.isProsperity() == true) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            val badge = getBadge(account)
            if (badge != null) {
                iconView.isVisible = true
                iconView.setImageDrawable(badge)
            } else {
                iconView.isVisible = false
            }
            iconView.stopAnimation()
        }
    }

    fun setName(user: ParticipantItem) {
        this.textView.text = user.fullName
        if (user.isProsperity()) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(user), null)
    }

    fun setName(user: CallUser) {
        this.textView.text = user.fullName
        if (user.membership?.isProsperity() == true) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(user), null)
    }

    fun setName(item: ChatMinimal) {
        this.textView.text = item.fullName
        if (item.isProsperity()) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(item), null)
    }

    fun setName(item: ConversationMinimal) {
        if (item.isGroupConversation()) {
            setGroupName(item.groupName)
        } else {
            this.textView.text = item.name
            if (item.isProsperity()) {
                iconView.isVisible = true
                iconView.setImageDrawable(
                    RLottieDrawable(
                        R.raw.prosperity,
                        "prosperity",
                        badgeSize,
                        badgeSize,
                    ).apply {
                        setAllowDecodeSingleFrame(true)
                        setAutoRepeat(1)
                        setAutoRepeatCount(Int.MAX_VALUE)
                        start()
                    },
                )
            } else {
                iconView.isVisible = false
                iconView.stopAnimation()
            }
            this.textView.setCompoundDrawables(null, null, getBadge(item), null)
        }
    }

    fun setMessageName(message: MessageItem) {
        this.textView.text = message.userFullName
        if (message.isProsperity()) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getMessageBadge(message), null)
    }

    fun setName(message: QuoteMessageItem) {
        this.textView.text = message.userFullName
        if (message.membership?.isProsperity() == true) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(message), null)
    }

    fun setName(message: MessageItem) {
        this.textView.text = message.sharedUserFullName
        if (message.sharedMembership?.isProsperity() == true) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(message), null)
    }

    fun setReplyName(message: MessageItem) {
        this.textView.text = message.userFullName
        if (message.membership?.isProsperity() == true) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getReplyBadge(message), null)
    }

    fun setName(message: SearchMessageDetailItem) {
        this.textView.text = message.userFullName
        if (message.isProsperity()) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(message), null)
    }

    fun setName(message: ChatHistoryMessageItem) {
        this.textView.text = message.sharedUserFullName
        if (message.isSharedProsperity()) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(message), null)
    }

    fun setMessageName(message: ChatHistoryMessageItem) {
        this.textView.text = message.userFullName
        if (message.membership?.isProsperity() == true) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getMessageBadge(message), null)
    }

    fun setName(conversationItem: ConversationItem) {
        this.textView.text = conversationItem.getConversationName()
        if (conversationItem.isProsperity()) {
            iconContainer.isVisible = true
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconContainer.isVisible = false
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawablesRelative(null, null, getBadge(conversationItem), null)
    }

    fun setName(message: SearchMessageItem) {
        this.textView.text = if (message.conversationName.isNullOrEmpty()) {
            message.userFullName
        } else {
            message.conversationName
        }
        if (message.isProsperity()) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(message), null)
    }

    fun setName(app: ExploreApp) {
        this.textView.text = app.name
        if (app.isProsperity()) {
            iconView.isVisible = true
            iconView.setImageDrawable(
                RLottieDrawable(
                    R.raw.prosperity,
                    "prosperity",
                    badgeSize,
                    badgeSize,
                ).apply {
                    setAllowDecodeSingleFrame(true)
                    setAutoRepeat(1)
                    setAutoRepeatCount(Int.MAX_VALUE)
                    start()
                },
            )
        } else {
            iconView.isVisible = false
            iconView.stopAnimation()
        }
        this.textView.setCompoundDrawables(null, null, getBadge(app), null)
    }

    private val dp14 by lazy {
        context.dpToPx(14f)
    }

    private val dp16 by lazy {
        context.dpToPx(16f)
    }

    private val dp4 by lazy {
        context.dpToPx(4f)
    }

    private val sp14 by lazy {
        context.spToPx(14f).toFloat()
    }

    private fun getBadge(user: User): Drawable? {
        val resources = if (user.isMembership()) {
            user.membership.membershipIcon()
        } else if (user.isVerified == true) {
            R.drawable.ic_user_verified
        } else if (user.isBot()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(user: MaoUser): Drawable? {
        val resources = if (user.isMembership()) {
            user.membership.membershipIcon()
        } else if (user.isVerified == true) {
            R.drawable.ic_user_verified
        } else if (user.isBot()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(user: SearchBot): Drawable? {
        val resources = if (user.isMembership()) {
            user.membership.membershipIcon()
        } else if (user.isVerified == true) {
            R.drawable.ic_user_verified
        } else if (user.isBot()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(user: UserItem): Drawable? {
        val resources = if (user.isMembership()) {
            user.membership.membershipIcon()
        } else if (user.isVerified == true) {
            R.drawable.ic_user_verified
        } else if (user.appId != null && user.identityNumber.isBotIdentityNumber()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(account: Account): Drawable? {
        val resources = if (account.membership?.isMembership() == true) {
            account.membership.membershipIcon()
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(user: ParticipantItem): Drawable? {
        val resources = if (user.isMembership()) {
            user.membership.membershipIcon()
        } else if (user.isVerified == true) {
            R.drawable.ic_user_verified
        } else if (!user.appId.isNullOrEmpty() && user.identityNumber.isBotIdentityNumber()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(item: ConversationMinimal): Drawable? {
        val resources = if (item.isMembership()) {
            item.membership.membershipIcon()
        } else if (item.isVerified()) {
            R.drawable.ic_user_verified
        } else if (item.isBot()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getReplyBadge(item: MessageItem): Drawable? {
        val resources = if (item.isMembership()) {
            item.membership.membershipIcon()
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(item: MessageItem): Drawable? {
        val resources = if (item.isSharedMembership()) {
            item.sharedMembership.membershipIcon()
        } else if (item.sharedUserIsVerified == true) {
            R.drawable.ic_user_verified
        } else if (item.sharedUserAppId != null && item.userIdentityNumber.isBotIdentityNumber()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(item: QuoteMessageItem): Drawable? {
        val resources = if (item.membership?.isMembership() == true) {
            item.membership.membershipIcon()
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getMessageBadge(item: MessageItem): Drawable? {
        val resources = if (item.isMembership()) {
            item.membership.membershipIcon()
        } else if (item.appId != null && item.userIdentityNumber.isBotIdentityNumber()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(user: CallUser): Drawable? {
        val resources = if (user.membership?.isMembership() == true) {
            user.membership.membershipIcon()
        } else if (user.isVerified == true) {
            R.drawable.ic_user_verified
        } else if (!user.appId.isNullOrEmpty() && user.identityNumber.isBotIdentityNumber()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(item: SearchMessageDetailItem): Drawable? {
        val resources = if (item.membership?.isMembership() == true) {
            item.membership.membershipIcon()
        } else if (item.isVerified) {
            R.drawable.ic_user_verified
        } else if (!item.appId.isNullOrEmpty() && item.userIdentityNumber.isBotIdentityNumber()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(item: ChatHistoryMessageItem): Drawable? {
        val resources = if (item.isSharedMembership()) {
            item.sharedMembership.membershipIcon()
        } else if (item.sharedUserIsVerified == true) {
            R.drawable.ic_user_verified
        } else if (item.sharedUserAppId != null && item.sharedUserIdentityNumber.isBotIdentityNumber()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getMessageBadge(item: ChatHistoryMessageItem): Drawable? {
        val resources = if (item.isMembership()) {
            item.membership.membershipIcon()
        } else if (item.appId != null && item.userIdentityNumber.isBotIdentityNumber()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(item: ChatMinimal): Drawable? {
        val resources = if (item.isMembership()) {
            item.membership.membershipIcon()
        } else if (item.checkIsVerified()) {
            R.drawable.ic_user_verified
        } else if (item.isBot()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(item: ConversationItem): Drawable? {
        val resources = if (item.isGroupConversation()) {
            R.drawable.ic_group_badge
        } else if (item.isMembership()) {
            item.membership.membershipIcon()
        } else if (item.isVerified()) {
            R.drawable.ic_user_verified
        } else if (item.isBot()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(message: SearchMessageItem): Drawable? {
        val resources = if (message.isMembership()) {
            message.membership.membershipIcon()
        } else if (message.isVerified()) {
            R.drawable.ic_user_verified
        } else if (message.isBot()) {
            R.drawable.ic_bot
        } else {
            null
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    private fun getBadge(app: ExploreApp): Drawable? {
        val resources = if (app.isMembership()) {
            app.membership.membershipIcon()
        } else if (app.isVerified == true) {
            R.drawable.ic_user_verified
        } else {
            R.drawable.ic_bot
        }
        return resources?.let { res ->
            AppCompatResources.getDrawable(context, res).also { icon ->
                icon?.setBounds(0, 0, badgeSize, badgeSize)
            }
        }
    }

    fun highLight(filter: String?) {
        this.textView.highLight(filter)
    }

    fun setTextSize(complexUnitDip: Int, textSize: Float) {
        this.textView.setTextSize(complexUnitDip, textSize)
    }

    fun setMaxWidth(maxWidth: Int) {
        this.textView.maxWidth = maxWidth
    }

    fun setOnIconClickListener(listener: OnClickListener) {
        this.iconContainer.apply {
            setOnClickListener(listener)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        if (widthMode == MeasureSpec.UNSPECIFIED) return
        val textLp = textView.layoutParams as? LayoutParams ?: return
        if (textLp.weight > 0f || textLp.width != ViewGroup.LayoutParams.WRAP_CONTENT) return

        val availableWidth = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        var trailingWidth = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child === textView || !child.isVisible) continue
            if (child === iconContainer && !iconView.isVisible) continue
            val lp = child.layoutParams as MarginLayoutParams
            val childWidth = if (child === iconContainer) child.measuredWidth.coerceAtLeast(badgeSize) else child.measuredWidth
            trailingWidth += childWidth + lp.marginStart + lp.marginEnd
        }
        val textMargins = textLp.marginStart + textLp.marginEnd
        if (trailingWidth == 0 || textView.measuredWidth + textMargins + trailingWidth <= availableWidth) {
            return
        }

        val maxTextWidth = (availableWidth - trailingWidth - textMargins).coerceAtLeast(0)
        val textHeightSpec = getChildMeasureSpec(
            heightMeasureSpec,
            paddingTop + paddingBottom + textLp.topMargin + textLp.bottomMargin,
            textLp.height,
        )
        textView.measure(
            MeasureSpec.makeMeasureSpec(maxTextWidth, MeasureSpec.AT_MOST),
            textHeightSpec,
        )
        val originalWidth = textLp.width
        textLp.width = textView.measuredWidth.coerceAtMost(maxTextWidth)
        try {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        } finally {
            textLp.width = originalWidth
        }
    }

    override fun setOnClickListener(l: OnClickListener?) {
        this.textView.setOnClickListener(l)
    }
}
