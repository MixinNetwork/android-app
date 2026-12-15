package one.mixin.android.websocket

import com.birbit.android.jobqueue.JobHolder
import com.birbit.android.jobqueue.network.NetworkUtil
import com.birbit.android.jobqueue.persistentQueue.sqlite.SqliteJobQueue
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ObjectStreamClass
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import one.mixin.android.crypto.SignalProtocol
import one.mixin.android.extension.base64RawURLEncode
import one.mixin.android.job.SendPlaintextJob
import one.mixin.android.job.createPlainBlazeMessage
import one.mixin.android.vo.MessageBuilder
import one.mixin.android.vo.MessageCategory
import org.whispersystems.libsignal.protocol.CiphertextMessage

class BlazeMessageParamTest {
    private val messageKeys = setOf("conversation_id", "message_id", "category")

    private fun message(category: MessageCategory, content: String?) =
        MessageBuilder("message", "conversation", "sender", category.name, "SENDING", "2026-01-01T00:00:00Z")
            .setContent(content)
            .build()

    private fun wireParams(blazeMessage: BlazeMessage, action: String): JsonObject {
        val request = JsonParser.parseString(Gson().toJson(blazeMessage)).asJsonObject
        assertEquals(setOf("id", "action", "params"), request.keySet())
        assertEquals(blazeMessage.id, request["id"].asString)
        assertEquals(action, request["action"].asString)
        return request.getAsJsonObject("params")
    }

    @Test
    fun plainTextAndOtherRawContentUseUtf8() {
        val categories =
            listOf(
                MessageCategory.PLAIN_TEXT,
                MessageCategory.PLAIN_POST,
                MessageCategory.PLAIN_TRANSCRIPT,
                MessageCategory.PLAIN_LIVE,
                MessageCategory.PLAIN_LOCATION,
                MessageCategory.APP_CARD,
            )
        for (category in categories) {
            val source = message(category, "💿")
            val params = wireParams(createPlainBlazeMessage(source), CREATE_MESSAGE)
            assertEquals(messageKeys + "data_base64", params.keySet())
            assertEquals(category.name, params["category"].asString)
            assertEquals("8J-Svw", params["data_base64"].asString)
            assertEquals("💿", source.content)
        }
    }

    @Test
    fun preEncodedContentPreservesOriginalBytesAndStoredContent() {
        val categories =
            listOf(
                MessageCategory.PLAIN_IMAGE,
                MessageCategory.PLAIN_VIDEO,
                MessageCategory.PLAIN_DATA,
                MessageCategory.PLAIN_AUDIO,
                MessageCategory.PLAIN_STICKER,
                MessageCategory.PLAIN_CONTACT,
                MessageCategory.MESSAGE_RECALL,
                MessageCategory.MESSAGE_PIN,
            )
        for (category in categories) {
            val source = message(category, "+/8=")
            val params = wireParams(createPlainBlazeMessage(source), CREATE_MESSAGE)
            assertEquals(messageKeys + "data_base64", params.keySet())
            assertEquals(category.name, params["category"].asString)
            val encoded = params["data_base64"].asString
            assertEquals("-_8", encoded)
            assertContentEquals(byteArrayOf(-5, -1), Base64.getUrlDecoder().decode(encoded))
            assertEquals("+/8=", source.content)
        }
    }

    @Test
    fun emptyContentAndMissingContentStayDistinct() {
        for (category in listOf(MessageCategory.PLAIN_TEXT, MessageCategory.PLAIN_IMAGE)) {
            val empty = wireParams(createPlainBlazeMessage(message(category, "")), CREATE_MESSAGE)
            assertEquals(messageKeys + "data_base64", empty.keySet())
            assertEquals("", empty["data_base64"].asString)
            val missing = wireParams(createPlainBlazeMessage(message(category, null)), CREATE_MESSAGE)
            assertEquals(messageKeys, missing.keySet())
        }
    }

    @Test
    fun plainJsonPreservesEncodedPayloadAndSession() {
        val json = """{"content":"💿"}"""
        val request = createParamBlazeMessage(createPlainJsonParam("conversation", "recipient", json.base64RawURLEncode(), "session"))
        val params = wireParams(request, CREATE_MESSAGE)
        assertEquals(messageKeys + setOf("recipient_id", "session_id", "status", "data_base64"), params.keySet())
        assertEquals("PLAIN_JSON", params["category"].asString)
        assertEquals("SENDING", params["status"].asString)
        assertEquals("session", params["session_id"].asString)
        assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray()), params["data_base64"].asString)
    }

    @Test
    fun persistedPlaintextJobsUpgradeLegacyDataOnceAndKeepRequestIds() {
        assertEquals(6L, ObjectStreamClass.lookup(BlazeMessageParam::class.java).serialVersionUID)
        val serializer = SqliteJobQueue.JavaSerializer()
        val original = createPlainJsonParam("conversation", "recipient", "-_8", "session")
        val queued =
            listOf(
                original.copy(data = "+/8=", data_base64 = null),
                original.copy(data = "-_8", data_base64 = null),
                original.copy(data = "AQI="),
                original,
            )
        for (params in queued) {
            val job = SendPlaintextJob(BlazeMessage("request", CREATE_MESSAGE, params))
            // The queue seals a job through its holder before persisting it.
            val holder =
                JobHolder.Builder()
                    .job(job)
                    .id(job.id)
                    .priority(job.priority)
                    .persistent(job.isPersistent)
                    .groupId("send_message_group")
                    .tags(job.tags)
                    .requiredNetworkType(NetworkUtil.WEB_SOCKET)
                    .createdNs(0)
                    .delayUntilNs(0)
                    .deadline(Long.MAX_VALUE, false)
                    .runningSessionId(0)
                    .build()
            val restored = serializer.deserialize<SendPlaintextJob>(serializer.serialize(holder.job))
            val outgoing = restored.outgoingMessage()
            assertEquals("request", outgoing.id)
            assertEquals(original, outgoing.params)
            assertEquals("-_8", wireParams(outgoing, CREATE_MESSAGE)["data_base64"].asString)
        }
    }

    @Test
    fun callsUseDataBase64AndKeepKrakenFields() {
        val call = createPlainBlazeMessage(message(MessageCategory.WEBRTC_AUDIO_OFFER, "💿"))
        val params = wireParams(call, CREATE_CALL)
        assertEquals(messageKeys + "data_base64", params.keySet())
        assertEquals("8J-Svw", params["data_base64"].asString)
        val kraken =
            createPlainBlazeMessage(
                message(MessageCategory.KRAKEN_TRICKLE, "💿"),
                krakenParam = KrakenParam("offer", "ice", "track"),
            )
        val fields = wireParams(kraken, CREATE_KRAKEN)
        assertEquals(messageKeys + setOf("data_base64", "jsep", "candidate", "track_id"), fields.keySet())
        assertEquals("8J-Svw", fields["data_base64"].asString)
        assertEquals("b2ZmZXI=", fields["jsep"].asString)
        assertEquals("aWNl", fields["candidate"].asString)
        assertEquals("track", fields["track_id"].asString)
    }

    @Test
    fun signalEncodersAndDecodersPreserveHeaderOptionalResendIdAndCipher() {
        val cipher = byteArrayOf(0, -5, -1)
        for (resendId in listOf(null, "00000000-0000-0000-0000-000000000001")) {
            val type = if (resendId == null) CiphertextMessage.SENDERKEY_TYPE else CiphertextMessage.WHISPER_TYPE
            val data = SignalProtocol.ComposeMessageData(type, cipher, resendId)
            val resendFlag: Byte = if (resendId == null) 0 else 1
            val header = byteArrayOf(CiphertextMessage.CURRENT_VERSION.toByte(), type.toByte(), resendFlag, 0, 0, 0, 0, 0)
            val expected = header + resendId.orEmpty().toByteArray() + cipher
            val standard = SignalProtocol.encodeMessageData(data)
            val url = SignalProtocol.encodeMessageDataBase64Url(data)
            assertEquals(Base64.getEncoder().encodeToString(expected), standard)
            assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(expected), url)
            assertContentEquals(expected, Base64.getDecoder().decode(standard))
            assertContentEquals(expected, Base64.getUrlDecoder().decode(url))

            val decodedUrl = SignalProtocol.decodeMessageData(url)
            assertEquals(type, decodedUrl.keyType)
            assertEquals(resendId, decodedUrl.resendMessageId)
            assertContentEquals(cipher, decodedUrl.cipher)

            val decodedStd = SignalProtocol.decodeMessageData(standard)
            assertEquals(type, decodedStd.keyType)
            assertEquals(resendId, decodedStd.resendMessageId)
            assertContentEquals(cipher, decodedStd.cipher)
        }
    }

    @Test
    fun signalKeyMessagesUseNestedDataBase64() {
        val data = SignalProtocol.ComposeMessageData(CiphertextMessage.PREKEY_TYPE, byteArrayOf(0, -5, -1))
        val key = createBlazeSignalKeyMessage("recipient", SignalProtocol.encodeMessageDataBase64Url(data), "session")
        val request = createSignalKeyMessage(createSignalKeyMessageParam("conversation", arrayListOf(key), "checksum"))
        val params = wireParams(request, CREATE_SIGNAL_KEY_MESSAGES)
        assertEquals(setOf("conversation_id", "messages", "conversation_checksum"), params.keySet())
        val nested = params["messages"].asJsonArray.single().asJsonObject
        assertEquals(setOf("recipient_id", "message_id", "session_id", "data_base64"), nested.keySet())
        assertEquals("-_8", nested["data_base64"].asString.takeLast(3))
    }

    @Test
    fun incomingBlazeMessageDataReadsDataBase64AndLegacyData() {
        val fromDataBase64 =
            Gson().fromJson(
                """{"conversation_id":"c","user_id":"u","message_id":"m","category":"PLAIN_TEXT","data_base64":"8J-Svw","status":"SENT","created_at":"t","updated_at":"t","source":"CREATE_MESSAGE","session_id":"s"}""",
                BlazeMessageData::class.java,
            )
        assertEquals("8J-Svw", fromDataBase64.data)

        val fromLegacyData =
            Gson().fromJson(
                """{"conversation_id":"c","user_id":"u","message_id":"m","category":"PLAIN_TEXT","data":"8J+Svw==","status":"SENT","created_at":"t","updated_at":"t","source":"CREATE_MESSAGE","session_id":"s"}""",
                BlazeMessageData::class.java,
            )
        assertEquals("8J+Svw==", fromLegacyData.data)
    }

    @Test
    fun receiptsAndPendingRequestsKeepTheirOriginalFields() {
        val receipt = BlazeMessage("request", ACKNOWLEDGE_MESSAGE_RECEIPT, createAckParam("message", "READ"))
        assertEquals(setOf("message_id", "status"), wireParams(receipt, ACKNOWLEDGE_MESSAGE_RECEIPT).keySet())
        val batch = listOf(BlazeAckMessage("message", "READ", 10L))
        val receipts = BlazeMessage("request", ACKNOWLEDGE_MESSAGE_RECEIPTS, BlazeMessageParam(messages = batch))
        val params = wireParams(receipts, ACKNOWLEDGE_MESSAGE_RECEIPTS)
        assertEquals(setOf("messages"), params.keySet())
        assertEquals(setOf("message_id", "status", "expire_at"), params["messages"].asJsonArray.single().asJsonObject.keySet())
        val pending = wireParams(createListPendingMessage("offset"), LIST_PENDING_MESSAGES)
        assertEquals(setOf("offset"), pending.keySet())
        assertEquals("offset", pending["offset"].asString)
        val first = JsonParser.parseString(Gson().toJson(createListPendingMessage(null))).asJsonObject
        assertEquals(setOf("id", "action"), first.keySet())
    }
}
