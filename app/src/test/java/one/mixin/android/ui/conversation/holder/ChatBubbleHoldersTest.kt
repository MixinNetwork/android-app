package one.mixin.android.ui.conversation.holder

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.emoji2.bundled.BundledEmojiCompatConfig
import androidx.emoji2.text.EmojiCompat
import androidx.test.core.app.ApplicationProvider
import com.google.gson.Gson
import com.jakewharton.threetenabp.AndroidThreeTen
import io.noties.markwon.Markwon
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatAudioBinding
import one.mixin.android.databinding.ItemChatAudioQuoteBinding
import one.mixin.android.databinding.ItemChatContactCardBinding
import one.mixin.android.databinding.ItemChatContactCardQuoteBinding
import one.mixin.android.databinding.ItemChatFileBinding
import one.mixin.android.databinding.ItemChatFileQuoteBinding
import one.mixin.android.databinding.ItemChatHyperlinkBinding
import one.mixin.android.databinding.ItemChatImageCaptionBinding
import one.mixin.android.databinding.ItemChatImageQuoteBinding
import one.mixin.android.databinding.ItemChatPostBinding
import one.mixin.android.databinding.ItemChatSafeInscriptionBinding
import one.mixin.android.databinding.ItemChatSafeSnapshotBinding
import one.mixin.android.databinding.ItemChatTextBinding
import one.mixin.android.databinding.ItemChatTextQuoteBinding
import one.mixin.android.databinding.ItemChatTranscriptBinding
import one.mixin.android.databinding.ItemChatVideoQuoteBinding
import one.mixin.android.extension.dp
import one.mixin.android.extension.dpToPx
import one.mixin.android.session.Session
import one.mixin.android.ui.conversation.adapter.MessageAdapter
import one.mixin.android.util.markdown.MarkwonUtil
import one.mixin.android.vo.Account
import one.mixin.android.vo.MediaStatus
import one.mixin.android.vo.MessageCategory
import one.mixin.android.vo.MessageItem
import one.mixin.android.vo.MessageStatus
import one.mixin.android.vo.create
import one.mixin.android.widget.bubble.TimeBubble
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = SystemHolderTest.TestApplication::class, manifest = Config.NONE, sdk = [29])
class ChatBubbleHoldersTest {
    private lateinit var themedContext: Context
    private lateinit var inflater: LayoutInflater
    private var previousAccount: Account? = null
    private val listener = object : MessageAdapter.OnItemListener() {}

    @Before
    fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        AndroidThreeTen.init(base)
        themedContext = ContextThemeWrapper(base, R.style.AppTheme)
        inflater = LayoutInflater.from(themedContext)
        if (!EmojiCompat.isConfigured()) {
            EmojiCompat.init(BundledEmojiCompatConfig(base, Runnable::run))
        }
        previousAccount = ReflectionHelpers.getField(Session, "self")
        ReflectionHelpers.setField(Session, "self", Gson().fromJson("{\"user_id\":\"me\"}", Account::class.java))
    }

    @After
    fun tearDown() {
        ReflectionHelpers.setField(Session, "self", previousAccount)
    }

    @Test
    fun textHolderRecycleResetsBrandBubbleOuterNameLinksAndTimeStyle() {
        val binding = ItemChatTextBinding.inflate(inflater, null, false)
        val holder = TextHolder(binding)
        val white = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_primary)

        val outgoing = baseMessage(MessageCategory.SIGNAL_TEXT.name, userId = "me").copy(
            content = "Visit https://mixin.one",
            status = MessageStatus.READ.name,
        )
        holder.bind(outgoing, null, isLast = true, isFirst = true, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)

        assertEquals(View.GONE, binding.chatName.visibility)
        assertEquals(R.drawable.chat_bubble_me_last, shadowOf(binding.chatLayout.background).createdFromResId)
        assertEquals(themedContext.getColor(R.color.chat_bubble_me_brand), binding.chatLayout.backgroundTintList?.defaultColor)
        assertEquals(white, binding.chatTv.currentTextColor)
        assertEquals(R.drawable.ic_status_read_white, shadowOf(binding.chatTime.chatStatus.drawable).createdFromResId)
        assertEquals(1f, binding.chatTime.chatStatus.alpha)
        assertEquals(TimeBubble.ON_BRAND_SECONDARY_ALPHA, binding.chatTime.chatSecret.alpha)

        val incoming = baseMessage(MessageCategory.SIGNAL_TEXT.name, userId = "alice").copy(
            userFullName = "Alice",
            content = "Reply https://mixin.one",
            status = MessageStatus.READ.name,
        )
        holder.bind(incoming, null, isLast = false, isFirst = true, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)

        assertEquals(View.VISIBLE, binding.chatName.visibility)
        assertEquals(R.drawable.chat_bubble_other, shadowOf(binding.chatLayout.background).createdFromResId)
        assertNull(binding.chatLayout.backgroundTintList)
        assertNotEquals(white, binding.chatTv.currentTextColor)
        assertEquals(View.GONE, binding.chatTime.chatStatus.visibility)
        assertEquals(1f, binding.chatTime.chatSecret.alpha)
        assertEquals(R.drawable.ic_chat_secret, shadowOf(binding.chatTime.chatSecret.drawable).createdFromResId)
    }

    @Test
    fun movingSenderOutsidePreservesBubbleWidthAndTextAlignmentAcrossRecycling() {
        val binding = ItemChatTextBinding.inflate(inflater, null, false)
        val holder = TextHolder(binding)
        val message = baseMessage(MessageCategory.SIGNAL_TEXT.name, "alice").copy(
            userFullName = "Alice with a long display name",
            content = "Hi",
        )
        fun layout(first: Boolean, last: Boolean) {
            holder.bind(message, null, isLast = last, isFirst = first, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)
            binding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            binding.root.layout(0, 0, binding.root.measuredWidth, binding.root.measuredHeight)
        }

        for (last in listOf(false, true)) {
            layout(first = true, last = last)
            val bubble = binding.chatLayout
            val name = binding.chatName
            assertTrue(name.bottom <= bubble.top)
            assertEquals(bubble.left + binding.chatTv.left, name.left + name.textView.left)
            assertTrue(bubble.width >= name.textView.width + bubble.paddingLeft + bubble.paddingRight)
            val namedWidth = bubble.width
            layout(first = false, last = last)
            assertEquals(View.GONE, name.visibility)
            assertTrue(bubble.width < namedWidth)
        }
    }

    @Test
    fun safeSnapshotHolderKeepsTimeOnlyAndResetsBrandColors() {
        val binding = ItemChatSafeSnapshotBinding.inflate(inflater, null, false)
        val holder = SafeSnapshotHolder(binding)
        val white = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_primary)
        val white60 = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_secondary)

        val outgoing = baseMessage(MessageCategory.SYSTEM_SAFE_SNAPSHOT.name, userId = "me").copy(
            snapshotAmount = "-10",
            assetSymbol = "USDT",
            snapshotMemo = "Lunch",
            status = MessageStatus.READ.name,
        )
        holder.bind(outgoing, isLast = true, hasSelect = false, isSelect = false, onItemListener = listener)

        assertEquals(R.drawable.bill_bubble_me_last, shadowOf(binding.chatLayout.background).createdFromResId)
        assertEquals(View.VISIBLE, binding.billMemo.visibility)
        assertEquals(white, binding.billTv.currentTextColor)
        assertEquals(white, binding.billSymbolTv.currentTextColor)
        assertEquals(white60, binding.billMemo.currentTextColor)
        assertEquals(R.drawable.bg_snapshot_me, shadowOf(binding.chatSnapshotBg.drawable).createdFromResId)
        assertEquals(View.GONE, binding.chatTime.chatStatus.visibility)
        assertEquals(white60, binding.chatTime.chatTime.currentTextColor)

        val incoming = outgoing.copy(userId = "alice", userFullName = "Alice", snapshotAmount = "10")
        holder.bind(incoming, isLast = false, hasSelect = false, isSelect = false, onItemListener = listener)

        assertEquals(R.drawable.chat_bubble_other, shadowOf(binding.chatLayout.background).createdFromResId)
        assertNotEquals(white, binding.billTv.currentTextColor)
        assertEquals(ContextCompat.getColor(themedContext, R.color.snapshot_memo), binding.billMemo.currentTextColor)
        assertEquals(R.drawable.bg_snapshot, shadowOf(binding.chatSnapshotBg.drawable).createdFromResId)
        assertEquals(View.GONE, binding.chatTime.chatStatus.visibility)
        assertEquals(themedContext.getColor(R.color.color_chat_date), binding.chatTime.chatTime.currentTextColor)
    }

    @Test
    fun audioHolderRecycleResetsDurationAndIconTint() {
        val binding = ItemChatAudioBinding.inflate(inflater, null, false)
        val holder = AudioHolder(binding)
        val white60 = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_secondary)

        val outgoing = baseMessage(MessageCategory.SIGNAL_AUDIO.name, userId = "me").copy(
            mediaDuration = "5000",
            mediaStatus = MediaStatus.DONE.name,
            status = MessageStatus.DELIVERED.name,
        )
        holder.bind(outgoing, isFirst = true, isLast = true, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)

        assertEquals(R.drawable.bill_bubble_me_last, shadowOf(binding.chatLayout.background).createdFromResId)
        assertEquals(white60, binding.audioDuration.currentTextColor)
        assertEquals(Color.WHITE, ImageViewCompat.getImageTintList(binding.audioExpired)?.defaultColor)

        val incoming = outgoing.copy(userId = "alice", userFullName = "Alice")
        holder.bind(incoming, isFirst = true, isLast = false, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)

        assertEquals(R.drawable.chat_bubble_other, shadowOf(binding.chatLayout.background).createdFromResId)
        assertNotEquals(white60, binding.audioDuration.currentTextColor)
        assertNull(ImageViewCompat.getImageTintList(binding.audioExpired))
        assertEquals(View.VISIBLE, binding.chatName.visibility)
    }

    @Test
    fun fileHolderRecycleResetsColorsTintAndKeywordContrast() {
        val binding = ItemChatFileBinding.inflate(inflater, null, false)
        val holder = FileHolder(binding)
        val white = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_primary)

        val outgoing = baseMessage(MessageCategory.SIGNAL_DATA.name, userId = "me").copy(
            mediaName = "report.pdf",
            mediaSize = 2048L,
            mediaStatus = MediaStatus.DONE.name,
            status = MessageStatus.SENT.name,
        )
        holder.bind(outgoing, keyword = "report", isFirst = true, isLast = true, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)

        assertEquals(R.drawable.bill_bubble_me_last, shadowOf(binding.chatLayout.background).createdFromResId)
        assertEquals(white, binding.fileNameTv.currentTextColor)
        assertEquals(Color.WHITE, ImageViewCompat.getImageTintList(binding.fileExpired)?.defaultColor)
        val outSpanned = assertIs<Spanned>(binding.fileNameTv.text)
        assertTrue(outSpanned.getSpans(0, outSpanned.length, ForegroundColorSpan::class.java).any { it.foregroundColor == Color.BLACK })

        val incoming = outgoing.copy(userId = "alice", userFullName = "Alice")
        holder.bind(incoming, keyword = "report", isFirst = true, isLast = false, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)

        assertEquals(R.drawable.chat_bubble_other, shadowOf(binding.chatLayout.background).createdFromResId)
        assertNotEquals(white, binding.fileNameTv.currentTextColor)
        assertNull(ImageViewCompat.getImageTintList(binding.fileExpired))
        val inSpanned = assertIs<Spanned>(binding.fileNameTv.text)
        assertTrue(inSpanned.getSpans(0, inSpanned.length, ForegroundColorSpan::class.java).isEmpty())
    }

    @Test
    fun contactCardHolderPlacesTimeInsideAndResetsBrandColors() {
        val binding = ItemChatContactCardBinding.inflate(inflater, null, false)
        val holder = ContactCardHolder(binding)
        assertSame(binding.chatContentLayout, binding.chatTime.parent)

        val white60 = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_secondary)

        val outgoing = baseMessage(MessageCategory.SIGNAL_CONTACT.name, userId = "me").copy(
            sharedUserId = "u1",
            sharedUserFullName = "Bob",
            sharedUserIdentityNumber = "7000101",
            status = MessageStatus.READ.name,
        )
        holder.bind(outgoing, isFirst = true, isLast = true, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)

        assertEquals(R.drawable.bill_bubble_me_last, shadowOf(binding.chatContentLayout.background).createdFromResId)
        assertEquals(white60, binding.idTv.currentTextColor)
        assertEquals(R.drawable.ic_status_read_white, shadowOf(binding.chatTime.chatStatus.drawable).createdFromResId)

        val incoming = outgoing.copy(userId = "alice", userFullName = "Alice")
        holder.bind(incoming, isFirst = true, isLast = false, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)

        assertEquals(R.drawable.chat_bubble_other, shadowOf(binding.chatContentLayout.background).createdFromResId)
        assertEquals(ContextCompat.getColor(themedContext, R.color.gray_50), binding.idTv.currentTextColor)
        assertEquals(View.VISIBLE, binding.chatName.visibility)
    }

    @Test
    fun postHolderSwitchesCachedMarkwonInstancesAcrossRecycle() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        val activity = controller.get().apply { setTheme(R.style.AppTheme) }
        try {
            val binding = ItemChatPostBinding.inflate(LayoutInflater.from(activity), null, false)
            val holder = PostHolder(binding)
            val regularMarkwon: Markwon = MarkwonUtil.getMiniMarkwon(activity)
            val brandMarkwon: Markwon = MarkwonUtil.getMiniMarkwonOnBrand(activity)
            val white = ContextCompat.getColor(activity, R.color.chat_bubble_on_brand_primary)

            val content = "# Heading\n\nBody with `code` and [link](https://mixin.one)"
            val outgoing = baseMessage(MessageCategory.SIGNAL_POST.name, userId = "me").copy(
                content = content,
                status = MessageStatus.READ.name,
            )
            holder.bind(outgoing, isLast = true, isFirst = true, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener, miniMarkwon = regularMarkwon, miniMarkwonOnBrand = brandMarkwon)

            assertEquals(R.drawable.chat_bubble_post_me_last, shadowOf(binding.chatLayout.background).createdFromResId)
            assertEquals(white, binding.chatTv.currentTextColor)
            assertEquals(Pair(content.hashCode(), true), binding.chatTv.tag)
            assertNotNull(binding.chatTv.text)

            val incoming = outgoing.copy(userId = "alice", userFullName = "Alice")
            holder.bind(incoming, isLast = false, isFirst = true, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener, miniMarkwon = regularMarkwon, miniMarkwonOnBrand = brandMarkwon)

            assertEquals(R.drawable.chat_bubble_post_other, shadowOf(binding.chatLayout.background).createdFromResId)
            assertNotEquals(white, binding.chatTv.currentTextColor)
            assertEquals(Pair(content.hashCode(), false), binding.chatTv.tag)
            assertEquals(View.VISIBLE, binding.chatName.visibility)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun transcriptHolderAlignsInnerBoxMarginsColorsAndCornerIcon() {
        val binding = ItemChatTranscriptBinding.inflate(inflater, null, false)
        val holder = TranscriptHolder(binding)
        val outgoing = baseMessage(MessageCategory.SIGNAL_TRANSCRIPT.name, userId = "me").copy(
            content = "[]",
            status = MessageStatus.READ.name,
        )
        holder.bind(outgoing, isLast = true, isFirst = false, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)

        val tvLp = binding.chatTv.layoutParams as ViewGroup.MarginLayoutParams
        assertEquals(4.dp, tvLp.marginStart)
        assertEquals(10.dp, tvLp.marginEnd)
        assertEquals(2.dp, tvLp.bottomMargin)
        val postLp = binding.chatPost.layoutParams as ViewGroup.MarginLayoutParams
        assertEquals(2.dp, postLp.topMargin)
        assertEquals(10.dp, postLp.marginEnd)
        assertEquals(
            ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_transcript_text),
            binding.chatTv.currentTextColor,
        )
        assertEquals(R.drawable.bg_transcript_shadow_on_brand, shadowOf(binding.chatTv.background).createdFromResId)
    }

    @Test
    fun safeInscriptionHolderPlacesTimeInsideAndSwitchesBubbleOnRecycle() {
        val binding = ItemChatSafeInscriptionBinding.inflate(inflater, null, false)
        val holder = SafeInscriptionHolder(binding)
        assertSame(binding.chatContentLayout, binding.chatTime.parent)
        assertEquals(0.6f, binding.chatBarcode.alpha)
        val ivLp = binding.chatInscriptionIv.layoutParams as ViewGroup.MarginLayoutParams
        assertEquals(0, ivLp.marginStart)
        assertEquals(0, ivLp.topMargin)
        assertEquals(0, ivLp.bottomMargin)

        val white = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_primary)
        val white60 = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_secondary)
        val dateColor = ContextCompat.getColor(themedContext, R.color.color_chat_date)
        assertEquals(0xFFB3B3B3.toInt(), dateColor)

        val outgoing = baseMessage(MessageCategory.SYSTEM_SAFE_INSCRIPTION.name, userId = "me").copy(
            content = null,
            status = MessageStatus.READ.name,
        )
        holder.bind(outgoing, isFirst = true, isLast = true, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)

        assertEquals(R.drawable.chat_bubble_reply_me_last, shadowOf(binding.chatContentLayout.background).createdFromResId)
        assertEquals(themedContext.getColor(R.color.chat_bubble_me_brand), binding.chatContentLayout.backgroundTintList?.defaultColor)
        assertEquals(white, binding.chatTitleTv.currentTextColor)
        assertEquals(white60, binding.chatNumberTv.currentTextColor)
        assertEquals(white60, binding.chatTime.chatTime.currentTextColor)
        assertEquals(R.drawable.ic_status_read_white, shadowOf(binding.chatTime.chatStatus.drawable).createdFromResId)
        assertEquals(1f, binding.chatTime.chatStatus.alpha)

        val incoming = outgoing.copy(userId = "alice", userFullName = "Alice")
        holder.bind(incoming, isFirst = true, isLast = false, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)

        assertEquals(R.drawable.chat_bubble_reply_other, shadowOf(binding.chatContentLayout.background).createdFromResId)
        assertNull(binding.chatContentLayout.backgroundTintList)
        assertNotEquals(white, binding.chatTitleTv.currentTextColor)
        assertEquals(dateColor, binding.chatNumberTv.currentTextColor)
        assertEquals(dateColor, binding.chatTime.chatTime.currentTextColor)
        assertEquals(View.GONE, binding.chatTime.chatStatus.visibility)
        assertEquals(View.VISIBLE, binding.chatName.visibility)
    }

    @Test
    fun nightThemeUsesBrandBlueForAllOutgoingBubbles() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val nightContext = ContextThemeWrapper(base, R.style.AppTheme_Night)
        val nightInflater = LayoutInflater.from(nightContext)
        val brandBlue = ContextCompat.getColor(nightContext, R.color.chat_bubble_me_brand)
        val white = ContextCompat.getColor(nightContext, R.color.chat_bubble_on_brand_primary)
        val white60 = ContextCompat.getColor(nightContext, R.color.chat_bubble_on_brand_secondary)

        // 1. Outgoing text bubble in dark mode: brand blue #4B7CDD and on-brand text/time.
        val textBinding = ItemChatTextBinding.inflate(nightInflater, null, false)
        TextHolder(textBinding).bind(
            baseMessage(MessageCategory.SIGNAL_TEXT.name, userId = "me").copy(
                content = "Visit https://mixin.one",
                status = MessageStatus.READ.name,
            ),
            null,
            isLast = true,
            isFirst = true,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        assertEquals(R.drawable.chat_bubble_me_last_night, shadowOf(textBinding.chatLayout.background).createdFromResId)
        assertEquals(brandBlue, textBinding.chatLayout.backgroundTintList?.defaultColor)
        assertEquals(white, textBinding.chatTv.currentTextColor)
        assertEquals(white60, textBinding.chatTime.chatTime.currentTextColor)
        assertEquals(R.drawable.ic_status_read_white, shadowOf(textBinding.chatTime.chatStatus.drawable).createdFromResId)
        assertEquals(1f, textBinding.chatTime.chatStatus.alpha)
        assertEquals(R.drawable.ic_chat_secret_white, shadowOf(textBinding.chatTime.chatSecret.drawable).createdFromResId)
        assertEquals(TimeBubble.ON_BRAND_SECONDARY_ALPHA, textBinding.chatTime.chatSecret.alpha)

        // 2. Outgoing hyperlink text bubble in dark mode: brand blue #4B7CDD and white preview texts.
        val linkBinding = ItemChatHyperlinkBinding.inflate(nightInflater, null, false)
        HyperlinkHolder(linkBinding).bind(
            baseMessage(MessageCategory.SIGNAL_TEXT.name, userId = "me").copy(
                content = "https://mixin.one",
                siteName = "Mixin",
                siteDescription = "Open source messenger",
                status = MessageStatus.READ.name,
            ),
            null,
            isLast = true,
            isFirst = false,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        assertEquals(brandBlue, linkBinding.chatLayout.backgroundTintList?.defaultColor)
        assertEquals(white, linkBinding.chatTv.currentTextColor)
        assertEquals(R.drawable.bg_hyperlink_url_on_brand, shadowOf(linkBinding.chatTv.background).createdFromResId)
        assertEquals(R.drawable.bg_hyperlink_line_on_brand, shadowOf(linkBinding.line.background).createdFromResId)
        assertEquals(white, linkBinding.chatNameTv.currentTextColor)
        assertEquals(white60, linkBinding.chatDescriptionTv.currentTextColor)
        assertEquals(Typeface.NORMAL, linkBinding.chatDescriptionTv.typeface?.style ?: Typeface.NORMAL)
        assertEquals(R.drawable.ic_status_read_white, shadowOf(linkBinding.chatTime.chatStatus.drawable).createdFromResId)

        // 3. Outgoing text quote bubble in dark mode: brand blue #4B7CDD and on-brand quote/time.
        val quoteBinding = ItemChatTextQuoteBinding.inflate(nightInflater, null, false)
        TextQuoteHolder(quoteBinding).bind(
            baseMessage(MessageCategory.SIGNAL_TEXT.name, userId = "me").copy(
                content = "Replying in dark mode",
                quoteContent = """{"message_id":"q1","conversation_id":"c1","user_id":"alice","user_full_name":"Alice","user_identity_number":"1000","type":"SIGNAL_TEXT","content":"hi","created_at":"2026-01-01T12:00:00Z","status":"READ"}""",
                status = MessageStatus.READ.name,
            ),
            null,
            isLast = true,
            isFirst = false,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        assertEquals(R.drawable.chat_bubble_reply_me_last_night, shadowOf(quoteBinding.chatContentLayout.background).createdFromResId)
        assertEquals(brandBlue, quoteBinding.chatContentLayout.backgroundTintList?.defaultColor)
        assertEquals(white, quoteBinding.chatTv.currentTextColor)
        assertEquals(R.drawable.ic_status_read_white, shadowOf(quoteBinding.chatTime.chatStatus.drawable).createdFromResId)

        // 4. Outgoing snapshot bubble in dark mode: brand blue #4B7CDD and on-brand colors.
        val snapshotBinding = ItemChatSafeSnapshotBinding.inflate(nightInflater, null, false)
        SafeSnapshotHolder(snapshotBinding).bind(
            baseMessage(MessageCategory.SYSTEM_SAFE_SNAPSHOT.name, userId = "me").copy(
                snapshotAmount = "-10",
                assetSymbol = "USDT",
                snapshotMemo = "Lunch",
                status = MessageStatus.READ.name,
            ),
            isLast = true,
            hasSelect = false,
            isSelect = false,
            onItemListener = listener,
        )
        assertEquals(R.drawable.bill_bubble_me_last_night, shadowOf(snapshotBinding.chatLayout.background).createdFromResId)
        assertEquals(brandBlue, snapshotBinding.chatLayout.backgroundTintList?.defaultColor)
        assertEquals(R.drawable.bg_snapshot_me, shadowOf(snapshotBinding.chatSnapshotBg.drawable).createdFromResId)
        assertEquals(white, snapshotBinding.billTv.currentTextColor)
        assertEquals(white60, snapshotBinding.billMemo.currentTextColor)
        assertEquals(white60, snapshotBinding.chatTime.chatTime.currentTextColor)

        // 5. Outgoing transcript bubble in dark mode: brand blue #4B7CDD and on-brand inner box.
        val transcriptBinding = ItemChatTranscriptBinding.inflate(nightInflater, null, false)
        TranscriptHolder(transcriptBinding).bind(
            baseMessage(MessageCategory.SIGNAL_TRANSCRIPT.name, userId = "me").copy(
                content = "[]",
                status = MessageStatus.READ.name,
            ),
            isLast = true,
            isFirst = false,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        assertEquals(R.drawable.chat_bubble_transcript_me_last_night, shadowOf(transcriptBinding.chatLayout.background).createdFromResId)
        assertEquals(brandBlue, transcriptBinding.chatLayout.backgroundTintList?.defaultColor)
        assertEquals(R.drawable.bg_transcript_shadow_on_brand, shadowOf(transcriptBinding.chatTv.background).createdFromResId)
        assertEquals(ContextCompat.getColor(nightContext, R.color.chat_bubble_on_brand_transcript_text), transcriptBinding.chatTv.currentTextColor)
        val tvLp = transcriptBinding.chatTv.layoutParams as ViewGroup.MarginLayoutParams
        assertEquals(4.dp, tvLp.marginStart)
        assertEquals(10.dp, tvLp.marginEnd)
        assertEquals(2.dp, tvLp.bottomMargin)

        // 6. Outgoing audio bubble in dark mode: brand blue #4B7CDD and white/white-60% foregrounds.
        val audioBinding = ItemChatAudioBinding.inflate(nightInflater, null, false)
        AudioHolder(audioBinding).bind(
            baseMessage(MessageCategory.SIGNAL_AUDIO.name, userId = "me").copy(
                mediaDuration = "5000",
                mediaStatus = MediaStatus.DONE.name,
                status = MessageStatus.DELIVERED.name,
            ),
            isFirst = true,
            isLast = true,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        assertEquals(R.drawable.bill_bubble_me_last_night, shadowOf(audioBinding.chatLayout.background).createdFromResId)
        assertEquals(brandBlue, audioBinding.chatLayout.backgroundTintList?.defaultColor)
        assertEquals(white60, audioBinding.audioDuration.currentTextColor)
        assertEquals(Color.WHITE, ImageViewCompat.getImageTintList(audioBinding.audioExpired)?.defaultColor)

        // 7. Outgoing NFT/Inscription bubble in dark mode: brand blue #4B7CDD, flush image, time inside.
        val inscriptionBinding = ItemChatSafeInscriptionBinding.inflate(nightInflater, null, false)
        SafeInscriptionHolder(inscriptionBinding).bind(
            baseMessage(MessageCategory.SYSTEM_SAFE_INSCRIPTION.name, userId = "me").copy(
                content = null,
                status = MessageStatus.READ.name,
            ),
            isFirst = true,
            isLast = true,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        assertSame(inscriptionBinding.chatContentLayout, inscriptionBinding.chatTime.parent)
        assertEquals(R.drawable.chat_bubble_reply_me_last_night, shadowOf(inscriptionBinding.chatContentLayout.background).createdFromResId)
        assertEquals(brandBlue, inscriptionBinding.chatContentLayout.backgroundTintList?.defaultColor)
        assertEquals(white, inscriptionBinding.chatTitleTv.currentTextColor)
        assertEquals(white60, inscriptionBinding.chatNumberTv.currentTextColor)
        assertEquals(white60, inscriptionBinding.chatTime.chatTime.currentTextColor)
        assertEquals(R.drawable.ic_status_read_white, shadowOf(inscriptionBinding.chatTime.chatStatus.drawable).createdFromResId)
        val inscriptionIvLp = inscriptionBinding.chatInscriptionIv.layoutParams as ViewGroup.MarginLayoutParams
        assertEquals(0, inscriptionIvLp.marginStart)
        assertEquals(0, inscriptionIvLp.topMargin)
        assertEquals(0, inscriptionIvLp.bottomMargin)
    }

    @Test
    fun hyperlinkHolderAppliesOnBrandStyleLayoutAndResetsOnRecycle() {
        val white = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_primary)
        val white60 = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_secondary)
        val linkBg = ContextCompat.getColor(themedContext, R.color.chat_bubble_on_brand_link_bg)
        assertEquals(0x1FFFFFFF, linkBg)

        // Regular TextHolder on-brand keeps URL underline enabled.
        val textBinding = ItemChatTextBinding.inflate(inflater, null, false)
        TextHolder(textBinding).bind(
            baseMessage(MessageCategory.SIGNAL_TEXT.name, userId = "me").copy(
                content = "https://mixin.one",
                status = MessageStatus.READ.name,
            ),
            null,
            isLast = true,
            isFirst = false,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        val textSpanned = assertIs<Spanned>(textBinding.chatTv.text)
        val textSpan = textSpanned.getSpans(0, textSpanned.length, ClickableSpan::class.java).single()
        val textPaint = TextPaint()
        textSpan.updateDrawState(textPaint)
        assertTrue(textPaint.isUnderlineText)

        val binding = ItemChatHyperlinkBinding.inflate(inflater, null, false)
        val holder = HyperlinkHolder(binding)

        val outgoingShort = baseMessage(MessageCategory.SIGNAL_TEXT.name, userId = "me").copy(
            content = "https://mixin.one",
            siteName = "Mixin",
            siteDescription = "Open source",
            status = MessageStatus.READ.name,
        )
        holder.bind(outgoingShort, null, isLast = true, isFirst = false, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)

        assertEquals(white, binding.chatTv.currentTextColor)
        assertEquals(R.drawable.bg_hyperlink_url_on_brand, shadowOf(binding.chatTv.background).createdFromResId)
        assertEquals(4.dp, binding.chatTv.paddingLeft)
        assertEquals(2.dp, binding.chatTv.paddingTop)
        assertEquals(4.dp, binding.chatTv.paddingRight)
        assertEquals(2.dp, binding.chatTv.paddingBottom)
        val linkSpanned = assertIs<Spanned>(binding.chatTv.text)
        val linkSpan = linkSpanned.getSpans(0, linkSpanned.length, ClickableSpan::class.java).single()
        val linkPaint = TextPaint()
        linkSpan.updateDrawState(linkPaint)
        assertFalse(linkPaint.isUnderlineText)
        assertEquals(white, linkPaint.color)

        assertEquals(R.drawable.bg_hyperlink_line_on_brand, shadowOf(binding.line.background).createdFromResId)
        assertEquals(View.VISIBLE, binding.line.visibility)
        assertEquals(white, binding.chatNameTv.currentTextColor)
        assertEquals(Typeface.NORMAL, binding.chatNameTv.typeface?.style ?: Typeface.NORMAL)
        assertEquals(white60, binding.chatDescriptionTv.currentTextColor)
        assertEquals(Typeface.NORMAL, binding.chatDescriptionTv.typeface?.style ?: Typeface.NORMAL)
        assertEquals(0f, binding.chatDescriptionTv.paint.textSkewX)
        assertEquals(white60, binding.chatTime.chatTime.currentTextColor)

        // Short description shares last line with time without overlap.
        binding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        binding.root.layout(0, 0, binding.root.measuredWidth, binding.root.measuredHeight)
        assertTrue(binding.chatTime.left >= binding.chatDescriptionTv.right)
        assertTrue(binding.chatTime.top < binding.chatDescriptionTv.bottom)
        assertEquals(binding.chatDescriptionLayout.measuredWidth, binding.chatTime.right)

        // Wide URL with short description stretches description layout so time stays pinned to bubble right edge.
        holder.bind(
            outgoingShort.copy(
                content = "https://github.com/MixinNetwork/android-app/pull/6940/commits/3f9aa08c07",
                siteDescription = "Hi",
            ),
            null,
            isLast = true,
            isFirst = false,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        binding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        binding.root.layout(0, 0, binding.root.measuredWidth, binding.root.measuredHeight)
        assertTrue(binding.chatTime.left >= binding.chatDescriptionTv.right)
        assertTrue(binding.chatTime.top < binding.chatDescriptionTv.bottom)
        assertEquals(
            binding.chatLayout.measuredWidth - binding.chatLayout.paddingRight,
            binding.chatDescriptionLayout.right,
        )
        assertEquals(binding.chatDescriptionLayout.measuredWidth, binding.chatTime.right)

        // Long description whose last line fills the bubble pushes time below without overlap or right clipping.
        holder.bind(
            outgoingShort.copy(
                content = "[G03 网页预览 #1] 请看链接预览卡片：https://qa-mock-bubble.mixin.one/release-722",
                siteName = "Mixin Messenger",
                siteDescription = "全新的圆角与尾巴气泡样式、分组昵称与时间状态样式预览。",
            ),
            null,
            isLast = true,
            isFirst = false,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        binding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        binding.root.layout(0, 0, binding.root.measuredWidth, binding.root.measuredHeight)
        assertTrue(binding.chatDescriptionLayout.right <= binding.chatLayout.measuredWidth - binding.chatLayout.paddingRight)
        assertTrue(binding.chatDescriptionTv.right <= binding.chatDescriptionLayout.measuredWidth)
        assertTrue(binding.chatTime.right <= binding.chatDescriptionLayout.measuredWidth)
        assertTrue(binding.chatTime.top >= binding.chatDescriptionTv.bottom || binding.chatTime.left >= binding.chatDescriptionTv.layout.getLineRight(binding.chatDescriptionTv.lineCount - 1))

        // Long English description with short URL also fits strictly inside bubble padding.
        holder.bind(
            outgoingShort.copy(
                content = "https://a.co",
                siteName = "GitHub",
                siteDescription = "Mixin Messenger Android client open-source repository with Signal Protocol end-to-end encryption.",
            ),
            null,
            isLast = true,
            isFirst = false,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        binding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        binding.root.layout(0, 0, binding.root.measuredWidth, binding.root.measuredHeight)
        assertTrue(binding.chatDescriptionLayout.right <= binding.chatLayout.measuredWidth - binding.chatLayout.paddingRight)
        assertTrue(binding.chatDescriptionTv.right <= binding.chatDescriptionLayout.measuredWidth)
        assertTrue(binding.chatTime.right <= binding.chatDescriptionLayout.measuredWidth)
        assertTrue(binding.chatTime.top >= binding.chatDescriptionTv.bottom || binding.chatTime.left >= binding.chatDescriptionTv.layout.getLineRight(binding.chatDescriptionTv.lineCount - 1))

        // Missing description collapses cleanly without crashing and anchors line to title.
        holder.bind(
            outgoingShort.copy(siteDescription = null),
            null,
            isLast = true,
            isFirst = false,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        assertEquals(View.GONE, binding.chatDescriptionTv.visibility)
        assertEquals(R.id.chat_name_tv, (binding.line.layoutParams as ConstraintLayout.LayoutParams).bottomToBottom)
        binding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        binding.root.layout(0, 0, binding.root.measuredWidth, binding.root.measuredHeight)
        assertTrue(binding.chatTime.measuredHeight > 0)
        assertTrue(binding.chatDescriptionLayout.right <= binding.chatLayout.measuredWidth - binding.chatLayout.paddingRight)

        // Recycle to incoming white bubble: resets URL pill, padding, line color, italic description, and time style without clipping.
        val incoming = outgoingShort.copy(
            userId = "alice",
            userFullName = "Alice",
            siteDescription = "Mixin Messenger Android client open-source repository with Signal Protocol end-to-end encryption.",
        )
        holder.bind(incoming, null, isLast = false, isFirst = true, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)
        binding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        binding.root.layout(0, 0, binding.root.measuredWidth, binding.root.measuredHeight)
        assertTrue(binding.chatDescriptionLayout.right <= binding.chatLayout.measuredWidth - binding.chatLayout.paddingRight)
        assertTrue(binding.chatDescriptionTv.right <= binding.chatDescriptionLayout.measuredWidth)
        assertTrue(binding.chatTime.right <= binding.chatDescriptionLayout.measuredWidth)

        assertNull(binding.chatTv.background)
        assertEquals(0, binding.chatTv.paddingLeft)
        assertEquals(0, binding.chatTv.paddingTop)
        assertEquals(0, binding.chatTv.paddingRight)
        assertEquals(0, binding.chatTv.paddingBottom)
        assertNotEquals(white, binding.chatTv.currentTextColor)
        assertEquals(
            ContextCompat.getColor(themedContext, R.color.colorBlue),
            assertIs<ColorDrawable>(binding.line.background).color,
        )
        assertNotEquals(white, binding.chatNameTv.currentTextColor)
        assertNotEquals(white60, binding.chatDescriptionTv.currentTextColor)
        assertTrue((binding.chatDescriptionTv.typeface?.style ?: Typeface.NORMAL) and Typeface.ITALIC != 0)
        assertEquals(
            ContextCompat.getColor(themedContext, R.color.color_chat_date),
            binding.chatTime.chatTime.currentTextColor,
        )
    }

    @Test
    fun quoteHoldersInsetQuoteViewFromBubbleEdges() {
        val quoteJson =
            """{"message_id":"q1","conversation_id":"c1","user_id":"alice","user_full_name":"Alice","user_identity_number":"1000","type":"SIGNAL_TEXT","content":"quoted text","created_at":"2026-01-01T12:00:00Z","status":"READ"}"""

        // TextQuoteHolder: QuoteView is inset 2dp on left/top/right from the bubble edges.
        val textQuoteBinding = ItemChatTextQuoteBinding.inflate(inflater, null, false)
        val textQuoteHolder = TextQuoteHolder(textQuoteBinding)
        val outgoingTextQuote = baseMessage(MessageCategory.SIGNAL_TEXT.name, userId = "me").copy(
            content = "Reply body text long enough to stretch the quote card",
            quoteContent = quoteJson,
            status = MessageStatus.READ.name,
        )
        textQuoteHolder.bind(outgoingTextQuote, null, isLast = true, isFirst = false, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)
        textQuoteBinding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        textQuoteBinding.root.layout(0, 0, textQuoteBinding.root.measuredWidth, textQuoteBinding.root.measuredHeight)
        assertEquals(2.dp, textQuoteBinding.chatQuote.left)
        assertEquals(2.dp, textQuoteBinding.chatQuote.top)
        assertEquals(textQuoteBinding.chatMsgContent.measuredWidth - 2.dp, textQuoteBinding.chatQuote.right)
        assertEquals(4.dp, textQuoteBinding.chatTv.left)
        assertEquals(textQuoteBinding.chatMsgContent.measuredWidth - 4.dp, textQuoteBinding.chatTime.right)

        // VideoQuoteHolder: QuoteView and video align strictly on the same 2dp inset for outgoing & incoming.
        val expectedQuoteLayoutInset = themedContext.dpToPx(2f)
        val videoQuoteBinding = ItemChatVideoQuoteBinding.inflate(inflater, null, false)
        val videoQuoteHolder = VideoQuoteHolder(videoQuoteBinding)
        for (sender in listOf("me", "alice")) {
            val videoQuote = baseMessage(MessageCategory.SIGNAL_VIDEO.name, userId = sender).copy(
                mediaWidth = 400,
                mediaHeight = 300,
                mediaDuration = "2000",
                mediaStatus = MediaStatus.DONE.name,
                quoteContent = quoteJson,
                status = MessageStatus.READ.name,
            )
            videoQuoteHolder.bind(videoQuote, isLast = true, isFirst = false, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)
            videoQuoteBinding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            videoQuoteBinding.root.layout(0, 0, videoQuoteBinding.root.measuredWidth, videoQuoteBinding.root.measuredHeight)
            assertEquals(expectedQuoteLayoutInset, videoQuoteBinding.chatQuote.left)
            assertEquals(expectedQuoteLayoutInset, videoQuoteBinding.chatQuote.top)
            assertEquals(videoQuoteBinding.chatQuoteLayout.measuredWidth - expectedQuoteLayoutInset, videoQuoteBinding.chatQuote.right)
            assertEquals(videoQuoteBinding.chatQuote.left, videoQuoteBinding.chatImageLayout.left)
            assertEquals(videoQuoteBinding.chatQuote.right, videoQuoteBinding.chatImageLayout.right)
            assertEquals(expectedQuoteLayoutInset, videoQuoteBinding.chatImageLayout.top - videoQuoteBinding.chatQuote.bottom)
            assertEquals(expectedQuoteLayoutInset, videoQuoteBinding.chatQuoteLayout.measuredHeight - videoQuoteBinding.chatImageLayout.bottom)
            assertEquals(videoQuoteBinding.chatImageLayout.right, videoQuoteBinding.chatTime.right)
            assertEquals(videoQuoteBinding.chatImageLayout.bottom, videoQuoteBinding.chatTime.bottom)
        }

        // ImageQuoteHolder: QuoteView and image align strictly on the same 2dp inset for outgoing & incoming.
        val imageQuoteBinding = ItemChatImageQuoteBinding.inflate(inflater, null, false)
        val imageQuoteHolder = ImageQuoteHolder(imageQuoteBinding)
        for (sender in listOf("me", "alice")) {
            val imageQuote = baseMessage(MessageCategory.SIGNAL_IMAGE.name, userId = sender).copy(
                mediaWidth = 400,
                mediaHeight = 300,
                mediaStatus = MediaStatus.DONE.name,
                quoteContent = quoteJson,
                status = MessageStatus.READ.name,
            )
            imageQuoteHolder.bind(imageQuote, isLast = true, isFirst = false, hasSelect = false, isSelect = false, isRepresentative = false, onItemListener = listener)
            imageQuoteBinding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            imageQuoteBinding.root.layout(0, 0, imageQuoteBinding.root.measuredWidth, imageQuoteBinding.root.measuredHeight)
            assertEquals(expectedQuoteLayoutInset, imageQuoteBinding.chatQuote.left)
            assertEquals(expectedQuoteLayoutInset, imageQuoteBinding.chatQuote.top)
            assertEquals(imageQuoteBinding.chatQuoteLayout.measuredWidth - expectedQuoteLayoutInset, imageQuoteBinding.chatQuote.right)
            assertEquals(imageQuoteBinding.chatQuote.left, imageQuoteBinding.chatImageLayout.left)
            assertEquals(imageQuoteBinding.chatQuote.right, imageQuoteBinding.chatImageLayout.right)
            assertEquals(expectedQuoteLayoutInset, imageQuoteBinding.chatImageLayout.top - imageQuoteBinding.chatQuote.bottom)
            assertEquals(expectedQuoteLayoutInset, imageQuoteBinding.chatQuoteLayout.measuredHeight - imageQuoteBinding.chatImageLayout.bottom)
        }

        // Audio/File/ContactCard QuoteLayout XMLs have no redundant QuoteView margin and align with content at 2dp.
        val audioQuoteBinding = ItemChatAudioQuoteBinding.inflate(inflater, null, false)
        AudioQuoteHolder(audioQuoteBinding).bind(
            baseMessage(MessageCategory.SIGNAL_AUDIO.name, userId = "me").copy(
                mediaDuration = "5000",
                mediaStatus = MediaStatus.DONE.name,
                quoteContent = quoteJson,
                status = MessageStatus.READ.name,
            ),
            isFirst = false,
            isLast = true,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        audioQuoteBinding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        audioQuoteBinding.root.layout(0, 0, audioQuoteBinding.root.measuredWidth, audioQuoteBinding.root.measuredHeight)
        assertEquals(expectedQuoteLayoutInset, audioQuoteBinding.chatQuote.left)
        assertEquals(audioQuoteBinding.chatQuote.left, audioQuoteBinding.chatAudioLayout.left)
        assertEquals(audioQuoteBinding.chatQuote.right, audioQuoteBinding.chatAudioLayout.right)

        val fileQuoteBinding = ItemChatFileQuoteBinding.inflate(inflater, null, false)
        FileQuoteHolder(fileQuoteBinding).bind(
            baseMessage(MessageCategory.SIGNAL_DATA.name, userId = "me").copy(
                mediaName = "report.pdf",
                mediaSize = 2048L,
                mediaStatus = MediaStatus.DONE.name,
                quoteContent = quoteJson,
                status = MessageStatus.READ.name,
            ),
            keyword = null,
            isFirst = false,
            isLast = true,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        fileQuoteBinding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        fileQuoteBinding.root.layout(0, 0, fileQuoteBinding.root.measuredWidth, fileQuoteBinding.root.measuredHeight)
        val fileContent = fileQuoteBinding.chatQuoteLayout.getChildAt(1)
        assertEquals(expectedQuoteLayoutInset, fileQuoteBinding.chatQuote.left)
        assertEquals(fileQuoteBinding.chatQuote.left, fileContent.left)
        assertEquals(fileQuoteBinding.chatQuote.right, fileContent.right)

        val contactQuoteBinding = ItemChatContactCardQuoteBinding.inflate(inflater, null, false)
        ContactCardQuoteHolder(contactQuoteBinding).bind(
            baseMessage(MessageCategory.SIGNAL_CONTACT.name, userId = "me").copy(
                sharedUserId = "u1",
                sharedUserFullName = "Bob",
                sharedUserIdentityNumber = "7000101",
                quoteContent = quoteJson,
                status = MessageStatus.READ.name,
            ),
            isFirst = false,
            isLast = true,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        contactQuoteBinding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        contactQuoteBinding.root.layout(0, 0, contactQuoteBinding.root.measuredWidth, contactQuoteBinding.root.measuredHeight)
        val contactContent = contactQuoteBinding.chatQuoteLayout.getChildAt(1)
        assertEquals(expectedQuoteLayoutInset, contactQuoteBinding.chatQuote.left)
        assertEquals(contactQuoteBinding.chatQuote.left, contactContent.left)
        assertEquals(contactQuoteBinding.chatQuote.right, contactContent.right)

        // ImageCaptionHolder: when quoting, QuoteView and image below align strictly at 2dp; without quote, image stays flush.
        val imageCaptionBinding = ItemChatImageCaptionBinding.inflate(inflater, null, false)
        val imageCaptionHolder = ImageCaptionHolder(imageCaptionBinding)
        val captionLayout = imageCaptionBinding.chatQuote.parent as ViewGroup
        imageCaptionHolder.bind(
            baseMessage(MessageCategory.SIGNAL_IMAGE.name, userId = "me").copy(
                mediaWidth = 400,
                mediaHeight = 300,
                mediaStatus = MediaStatus.DONE.name,
                caption = "Caption text",
                quoteContent = quoteJson,
                status = MessageStatus.READ.name,
            ),
            isLast = true,
            isFirst = false,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        imageCaptionBinding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        imageCaptionBinding.root.layout(0, 0, imageCaptionBinding.root.measuredWidth, imageCaptionBinding.root.measuredHeight)
        assertEquals(2.dp, imageCaptionBinding.chatQuote.left)
        assertEquals(2.dp, imageCaptionBinding.chatQuote.top)
        assertEquals(captionLayout.measuredWidth - 2.dp, imageCaptionBinding.chatQuote.right)
        assertEquals(imageCaptionBinding.chatQuote.left, imageCaptionBinding.chatImageLayout.left)
        assertEquals(imageCaptionBinding.chatQuote.right, imageCaptionBinding.chatImageLayout.right)
        assertEquals(2.dp, imageCaptionBinding.chatImageLayout.top - imageCaptionBinding.chatQuote.bottom)

        imageCaptionHolder.bind(
            baseMessage(MessageCategory.SIGNAL_IMAGE.name, userId = "me").copy(
                mediaWidth = 400,
                mediaHeight = 300,
                mediaStatus = MediaStatus.DONE.name,
                caption = "Caption text",
                quoteContent = null,
                status = MessageStatus.READ.name,
            ),
            isLast = true,
            isFirst = false,
            hasSelect = false,
            isSelect = false,
            isRepresentative = false,
            onItemListener = listener,
        )
        imageCaptionBinding.root.measure(MeasureSpec.makeMeasureSpec(400.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        imageCaptionBinding.root.layout(0, 0, imageCaptionBinding.root.measuredWidth, imageCaptionBinding.root.measuredHeight)
        assertEquals(0, imageCaptionBinding.chatImageLayout.left)
        assertEquals(0, imageCaptionBinding.chatImageLayout.top)
        assertEquals(captionLayout.measuredWidth, imageCaptionBinding.chatImageLayout.right)
    }

    private fun baseMessage(type: String, userId: String): MessageItem =
        create(type, "2026-01-01T12:00:00Z").copy(
            messageId = "msg-$userId-$type",
            userId = userId,
            userFullName = if (userId == "me") "Me" else "Alice",
        )
}
