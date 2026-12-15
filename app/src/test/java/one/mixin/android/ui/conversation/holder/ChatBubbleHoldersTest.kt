package one.mixin.android.ui.conversation.holder

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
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
import one.mixin.android.databinding.ItemChatContactCardBinding
import one.mixin.android.databinding.ItemChatFileBinding
import one.mixin.android.databinding.ItemChatHyperlinkBinding
import one.mixin.android.databinding.ItemChatPostBinding
import one.mixin.android.databinding.ItemChatSafeInscriptionBinding
import one.mixin.android.databinding.ItemChatSafeSnapshotBinding
import one.mixin.android.databinding.ItemChatTextBinding
import one.mixin.android.databinding.ItemChatTextQuoteBinding
import one.mixin.android.databinding.ItemChatTranscriptBinding
import one.mixin.android.extension.dp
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

        // 1. Outgoing text bubble in dark mode: brand blue #3D75E3 and on-brand text/time.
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

        // 2. Outgoing hyperlink text bubble in dark mode: brand blue #3D75E3 and white preview texts.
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
        assertEquals(white, linkBinding.chatNameTv.currentTextColor)
        assertEquals(white60, linkBinding.chatDescriptionTv.currentTextColor)
        assertEquals(R.drawable.ic_status_read_white, shadowOf(linkBinding.chatTime.chatStatus.drawable).createdFromResId)

        // 3. Outgoing text quote bubble in dark mode: brand blue #3D75E3 and on-brand quote/time.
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

        // 4. Outgoing snapshot bubble in dark mode: brand blue #3D75E3 and on-brand colors.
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

        // 5. Outgoing transcript bubble in dark mode: brand blue #3D75E3 and on-brand inner box.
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

        // 6. Outgoing audio bubble in dark mode: brand blue #3D75E3 and white/white-60% foregrounds.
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

        // 7. Outgoing NFT/Inscription bubble in dark mode: brand blue #3D75E3, flush image, time inside.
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

    private fun baseMessage(type: String, userId: String): MessageItem =
        create(type, "2026-01-01T12:00:00Z").copy(
            messageId = "msg-$userId-$type",
            userId = userId,
            userFullName = if (userId == "me") "Me" else "Alice",
        )
}
