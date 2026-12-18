package one.mixin.android.job

import com.birbit.android.jobqueue.Params
import com.google.gson.Gson
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import one.mixin.android.api.ChecksumException
import one.mixin.android.api.ResponseError
import one.mixin.android.crypto.JobSenderKey
import one.mixin.android.crypto.SenderKey
import one.mixin.android.extension.base64Encode
import one.mixin.android.extension.base64RawURLEncode
import one.mixin.android.extension.decodeBase64
import one.mixin.android.extension.decodeBase64UrlOrStd
import one.mixin.android.util.ErrorHandler.Companion.CONVERSATION_CHECKSUM_INVALID_ERROR
import one.mixin.android.util.GsonHelper
import one.mixin.android.vo.AttachmentExtra
import one.mixin.android.vo.ICategory
import one.mixin.android.vo.MessageBuilder
import one.mixin.android.vo.MessageCategory
import one.mixin.android.websocket.AttachmentMessagePayload
import one.mixin.android.websocket.BlazeMessage
import one.mixin.android.websocket.BlazeMessageData
import one.mixin.android.websocket.BlazeMessageParam
import one.mixin.android.websocket.CREATE_MESSAGE
import one.mixin.android.websocket.ChatWebSocket
import one.mixin.android.websocket.createBlazeSignalKeyMessage
import one.mixin.android.websocket.createParamBlazeMessage
import one.mixin.android.websocket.createSignalKeyMessage
import one.mixin.android.websocket.createSignalKeyMessageParam
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class SendMessageJobTest {
    @Test
    fun appCardDescriptionIsUsedForOutgoingMentions() {
        val category =
            object : ICategory {
                override val type = MessageCategory.APP_CARD.name
            }

        assertEquals(
            "➡️ @7000105334 ⬅️",
            outgoingMentionContent(
                category,
                """{"description":"➡️ @7000105334 ⬅️"}""",
            ),
        )
    }

    @Test
    fun invalidAppCardHasNoOutgoingMentionContent() {
        val category =
            object : ICategory {
                override val type = MessageCategory.APP_CARD.name
            }

        assertNull(outgoingMentionContent(category, "invalid"))
    }

    @Test
    fun resentAttachmentContentCanBeDecodedByTheReceiver() {
        val extra =
            GsonHelper.customGson.toJson(
                AttachmentExtra(attachmentId = "attachment", messageId = "message", createdAt = "2026-10-31T12:00:00Z", shareable = false),
            )
        val message =
            MessageBuilder("message", "conversation", "sender", MessageCategory.SIGNAL_IMAGE.name, "read", "2026-10-31T12:00:00Z")
                .setContent(extra)
                .setMediaMimeType("image/png")
                .setMediaSize(1024)
                .setMediaWidth(20)
                .setMediaHeight(10)
                .setMediaKey(byteArrayOf(1, 2))
                .setMediaDigest(byteArrayOf(3, 4))
                .setThumbImage("thumb")
                .setCaption("caption")
                .setMediaDuration("null")
                .build()

        // The stored content is not a payload: the receiver cannot read it.
        assertFailsWith<Exception> { String(extra.decodeBase64()) }

        val payload =
            GsonHelper.customGson.fromJson(
                String(resendAttachmentContent(message).decodeBase64()),
                AttachmentMessagePayload::class.java,
            )
        assertEquals("attachment", payload.attachmentId)
        assertContentEquals(byteArrayOf(1, 2), payload.key)
        assertContentEquals(byteArrayOf(3, 4), payload.digest)
        assertEquals("image/png", payload.mimeType)
        assertEquals(1024L, payload.size)
        assertEquals(20, payload.width)
        assertEquals(10, payload.height)
        assertEquals("thumb", payload.thumbnail)
        assertEquals("caption", payload.caption)
        assertEquals("2026-10-31T12:00:00Z", payload.createdAt)
        assertNull(payload.duration)
        assertEquals(false, payload.shareable)
    }

    @Test
    fun resentAttachmentKeepsContentThatIsAlreadyAPayload() {
        val payload = """{"attachment_id":"attachment"}""".base64Encode()
        val message =
            MessageBuilder("message", "conversation", "sender", MessageCategory.SIGNAL_IMAGE.name, "read", "2026-10-31T12:00:00Z")
                .setContent(payload)
                .build()

        assertEquals(payload, resendAttachmentContent(message))
    }

    @Test
    fun deliverAppCardAndEncryptedSyncAndRetryOn20140() {
        val conversationId = "conversation-1"
        val appCardMessage =
            createPlainBlazeMessage(
                MessageBuilder("msg-app-card", conversationId, "sender", MessageCategory.APP_CARD.name, "SENDING", "2026-12-15T00:00:00Z")
                    .setContent("""{"app_id":"app","title":"💿"}""")
                    .build(),
            )
        val encryptedMessage =
            createParamBlazeMessage(
                BlazeMessageParam(
                    conversation_id = conversationId,
                    message_id = "msg-encrypted",
                    category = MessageCategory.ENCRYPTED_TEXT.name,
                    data_base64 = byteArrayOf(0, -5, -1).base64RawURLEncode(),
                ),
            )

        for (bm in listOf(appCardMessage, encryptedMessage)) {
            val ws = mock(ChatWebSocket::class.java)
            val senderKey = mock(JobSenderKey::class.java)
            var synced = false
            `when`(senderKey.getCheckSum(conversationId)).thenAnswer { if (synced) "valid-checksum" else "" }
            `when`(senderKey.syncConversation(conversationId)).thenAnswer { synced = true }
            `when`(ws.sendMessage(bm)).thenAnswer {
                if (bm.params?.conversation_checksum.isNullOrEmpty()) {
                    BlazeMessage(bm.id, bm.action, null, error = ResponseError(202, CONVERSATION_CHECKSUM_INVALID_ERROR, "Invalid checksum"))
                } else {
                    BlazeMessage(bm.id, bm.action, null)
                }
            }

            val job =
                object : MixinJob(Params(PRIORITY_SEND_MESSAGE), bm.id) {
                    override fun onRun() {}
                    override fun cancel() {}
                    fun deliverForTest(message: BlazeMessage) = deliver(message)
                }.apply {
                    chatWebSocket = ws
                    jobSenderKey = senderKey
                }

            val err = assertFailsWith<ChecksumException> { job.deliverForTest(bm) }
            assertTrue(job.shouldRetry(err))
            verify(senderKey).syncConversation(conversationId)

            assertTrue(job.deliverForTest(bm))
            assertEquals("valid-checksum", bm.params?.conversation_checksum)
        }
    }

    @Test
    fun deliverNoThrowReturnsRetryAfterSyncOn20140() {
        val conversationId = "conversation-signal-key"
        val ws = mock(ChatWebSocket::class.java)
        val syncedIds = mutableListOf<String>()
        val senderKey =
            object : SenderKey(mock(), mock(), mock(), mock(), ws) {
                override fun syncConversation(conversationId: String) {
                    syncedIds.add(conversationId)
                }
            }
        val keyMsg = createBlazeSignalKeyMessage("recipient", "AA-_8", "session")
        val bm = createSignalKeyMessage(createSignalKeyMessageParam(conversationId, arrayListOf(keyMsg), ""))
        `when`(ws.sendMessage(bm)).thenReturn(
            BlazeMessage(bm.id, bm.action, null, error = ResponseError(202, CONVERSATION_CHECKSUM_INVALID_ERROR, "Invalid checksum")),
        )

        val result = senderKey.deliverNoThrow(bm)
        assertFalse(result.success)
        assertTrue(result.retry)
        assertEquals(listOf(conversationId), syncedIds)
    }

    @Test
    fun appCardAndEncryptedDataBase64RoundTrip() {
        val appCardJson = """{"app_id":"app","title":"💿"}"""
        val appCardWire = createPlainBlazeMessage(
            MessageBuilder("m1", "c1", "u1", MessageCategory.APP_CARD.name, "SENDING", "2026-12-15T00:00:00Z")
                .setContent(appCardJson)
                .build(),
        )
        val appCardDataBase64 = appCardWire.params!!.data_base64!!
        val incomingAppCard =
            Gson().fromJson(
                """{"conversation_id":"c1","user_id":"u1","message_id":"m1","category":"APP_CARD","data_base64":"$appCardDataBase64","status":"SENT","created_at":"t","updated_at":"t","source":"$CREATE_MESSAGE","session_id":"s1"}""",
                BlazeMessageData::class.java,
            )
        assertEquals(appCardJson, String(incomingAppCard.data.decodeBase64UrlOrStd()))

        val cipherBytes = byteArrayOf(0, -5, -1, 42)
        val encryptedDataBase64 = cipherBytes.base64RawURLEncode()
        val incomingEncrypted =
            Gson().fromJson(
                """{"conversation_id":"c1","user_id":"u1","message_id":"m2","category":"ENCRYPTED_TEXT","data_base64":"$encryptedDataBase64","status":"SENT","created_at":"t","updated_at":"t","source":"$CREATE_MESSAGE","session_id":"s1"}""",
                BlazeMessageData::class.java,
            )
        assertContentEquals(cipherBytes, incomingEncrypted.data.decodeBase64UrlOrStd())
    }
}
