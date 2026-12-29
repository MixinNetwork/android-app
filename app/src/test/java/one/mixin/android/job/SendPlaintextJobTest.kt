package one.mixin.android.job

import com.birbit.android.jobqueue.JobHolder
import com.birbit.android.jobqueue.network.NetworkUtil
import com.birbit.android.jobqueue.persistentQueue.sqlite.SqliteJobQueue
import com.google.gson.Gson
import com.google.gson.JsonParser
import one.mixin.android.api.ResponseError
import one.mixin.android.api.request.SignalKeyRequest
import one.mixin.android.api.service.ConversationService
import one.mixin.android.crypto.JobSenderKey
import one.mixin.android.crypto.SenderKey
import one.mixin.android.crypto.SignalProtocol
import one.mixin.android.crypto.db.RatchetSenderKeyDao
import one.mixin.android.crypto.vo.RatchetSenderKey
import one.mixin.android.crypto.vo.RatchetStatus
import one.mixin.android.db.ParticipantDao
import one.mixin.android.db.ParticipantSessionDao
import one.mixin.android.extension.base64RawURLEncode
import one.mixin.android.extension.getDeviceId
import one.mixin.android.util.ErrorHandler
import one.mixin.android.vo.MessageCategory
import one.mixin.android.vo.MessageStatus
import one.mixin.android.websocket.ACKNOWLEDGE_MESSAGE_RECEIPT
import one.mixin.android.websocket.BlazeMessage
import one.mixin.android.websocket.BlazeMessageParam
import one.mixin.android.websocket.BlazeMessageParamSession
import one.mixin.android.websocket.CREATE_MESSAGE
import one.mixin.android.websocket.ChatWebSocket
import one.mixin.android.websocket.createAckParam
import one.mixin.android.websocket.createPlainJsonParam
import org.mockito.Mockito.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.whispersystems.libsignal.SignalProtocolAddress
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.ObjectOutputStream
import java.io.ObjectStreamClass
import java.io.Serializable
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SendPlaintextJobTest {
    private class LegacyBlazeMessageParam(
        val conversation_id: String? = null,
        val recipient_id: String? = null,
        val message_id: String? = null,
        val category: String? = null,
        val data: String? = null,
        val status: String? = null,
        val recipients: ArrayList<BlazeMessageParamSession>? = null,
        val keys: SignalKeyRequest? = null,
        val messages: List<Any>? = null,
        val quote_message_id: String? = null,
        val session_id: String? = null,
        var representative_id: String? = null,
        var conversation_checksum: String? = null,
        var mentions: List<String>? = null,
        var jsep: String? = null,
        var candidate: String? = null,
        var track_id: String? = null,
        var recipient_ids: List<String>? = null,
        val offset: String? = null,
        val silent: Boolean? = null,
        val expire_in: Long? = null,
    ) : Serializable {
        companion object {
            private const val serialVersionUID: Long = 6L
        }
    }

    private fun serializeLegacySendPlaintextJob(
        requestId: String,
        conversationId: String?,
        recipientId: String?,
        messageId: String?,
        sessionId: String?,
        legacyData: String?,
        action: String = CREATE_MESSAGE,
    ): ByteArray {
        val placeholderParam =
            BlazeMessageParam(
                conversation_id = conversationId,
                recipient_id = recipientId,
                message_id = messageId,
                category = MessageCategory.PLAIN_JSON.name,
                data_base64 = null,
                status = MessageStatus.SENDING.name,
                session_id = sessionId,
            )
        val legacyParam =
            LegacyBlazeMessageParam(
                conversation_id = conversationId,
                recipient_id = recipientId,
                message_id = messageId,
                category = MessageCategory.PLAIN_JSON.name,
                data = legacyData,
                status = MessageStatus.SENDING.name,
                session_id = sessionId,
            )
        val job = sealJob(SendPlaintextJob(BlazeMessage(requestId, action, placeholderParam)))
        val baos = ByteArrayOutputStream()
        val oos =
            object : ObjectOutputStream(baos) {
                init {
                    enableReplaceObject(true)
                }

                override fun replaceObject(obj: Any?): Any? {
                    return if (obj === placeholderParam) legacyParam else obj
                }
            }
        oos.writeObject(job)
        oos.flush()
        oos.close()
        val raw = baos.toByteArray()
        val legacyClassName = encodeModifiedUtf8(LegacyBlazeMessageParam::class.java.name)
        val realClassName = encodeModifiedUtf8(BlazeMessageParam::class.java.name)
        val patched = replaceSingleOccurrence(raw, legacyClassName, realClassName)
        assertFalse(
            patched.toString(Charsets.ISO_8859_1).contains("data_base64"),
            "Legacy serialized bytes must not contain data_base64 field",
        )
        return patched
    }

    private fun encodeModifiedUtf8(value: String): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { it.writeUTF(value) }
        return baos.toByteArray()
    }

    private fun replaceSingleOccurrence(
        source: ByteArray,
        target: ByteArray,
        replacement: ByteArray,
    ): ByteArray {
        val indices = mutableListOf<Int>()
        for (i in 0..(source.size - target.size)) {
            var matched = true
            for (j in target.indices) {
                if (source[i + j] != target[j]) {
                    matched = false
                    break
                }
            }
            if (matched) indices.add(i)
        }
        assertEquals(1, indices.size, "Expected exactly one class descriptor occurrence")
        val index = indices.single()
        val out = ByteArrayOutputStream(source.size - target.size + replacement.size)
        out.write(source, 0, index)
        out.write(replacement)
        out.write(source, index + target.size, source.size - index - target.size)
        return out.toByteArray()
    }

    private fun sealJob(job: SendPlaintextJob): SendPlaintextJob {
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
        return holder.job as SendPlaintextJob
    }

    private fun extractBlazeMessage(job: SendPlaintextJob): BlazeMessage {
        val field = SendPlaintextJob::class.java.getDeclaredField("blazeMessage")
        field.isAccessible = true
        return field.get(job) as BlazeMessage
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> anyNonNull(type: Class<T>): T {
        any(type)
        return null as T
    }

    @Test
    fun legacyStandardBase64JobConvertsToRawUrlDataBase64WithoutLegacyKey() {
        assertEquals(6L, ObjectStreamClass.lookup(BlazeMessageParam::class.java).serialVersionUID)
        val payloadJson = """{"action":"RESEND_KEY","note":"ab???💿a"}"""
        val stdBase64 = Base64.getEncoder().encodeToString(payloadJson.toByteArray(Charsets.UTF_8))
        assertTrue('+' in stdBase64 && '/' in stdBase64 && stdBase64.endsWith('='))

        val legacyBytes =
            serializeLegacySendPlaintextJob(
                requestId = "req-std",
                conversationId = "conv-1",
                recipientId = "user-1",
                messageId = "msg-1",
                sessionId = "00000000-0000-0000-0000-000000000001",
                legacyData = stdBase64,
            )

        val restored = SqliteJobQueue.JavaSerializer().deserialize<SendPlaintextJob>(legacyBytes)
        val deserializedMessage = extractBlazeMessage(restored)
        val deserializedParams = assertNotNull(deserializedMessage.params)
        assertNull(deserializedParams.data_base64)
        assertEquals(stdBase64, deserializedParams.data)

        val resolved = assertNotNull(resolvePlaintextBlazeMessage(deserializedMessage))
        assertNull(resolved.params?.data)
        val wireParams = JsonParser.parseString(Gson().toJson(resolved)).asJsonObject.getAsJsonObject("params")
        assertTrue(wireParams.has("data_base64"))
        assertFalse(wireParams.has("data"))
        val wireDataBase64 = wireParams["data_base64"].asString
        assertFalse('+' in wireDataBase64 || '/' in wireDataBase64 || '=' in wireDataBase64)
        assertContentEquals(payloadJson.toByteArray(Charsets.UTF_8), Base64.getUrlDecoder().decode(wireDataBase64))

        val deliveredMessages = mutableListOf<BlazeMessage>()
        val senderKey = mock(JobSenderKey::class.java)
        `when`(senderKey.deliverNoThrow(anyNonNull(BlazeMessage::class.java))).thenAnswer { invocation ->
            deliveredMessages.add(invocation.getArgument(0))
            MessageResult(true, retry = false)
        }
        restored.jobSenderKey = senderKey
        restored.ratchetSenderKeyDao = mock(RatchetSenderKeyDao::class.java)

        restored.onRun()

        assertEquals(1, deliveredMessages.size)
        val deliveredJson = JsonParser.parseString(Gson().toJson(deliveredMessages.single())).asJsonObject.getAsJsonObject("params")
        assertTrue(deliveredJson.has("data_base64"))
        assertFalse(deliveredJson.has("data"))
        assertEquals(wireDataBase64, deliveredJson["data_base64"].asString)
    }

    @Test
    fun legacyRawUrlBase64JobConvertsToDataBase64WithoutLegacyKey() {
        val payloadJson = """{"action":"RESEND_KEY","note":"ab???💿a"}"""
        val rawUrlBase64 = payloadJson.base64RawURLEncode()
        assertTrue('-' in rawUrlBase64 && '_' in rawUrlBase64 && '=' !in rawUrlBase64)

        val legacyBytes =
            serializeLegacySendPlaintextJob(
                requestId = "req-raw",
                conversationId = "conv-2",
                recipientId = "user-2",
                messageId = "msg-raw",
                sessionId = "00000000-0000-0000-0000-000000000002",
                legacyData = rawUrlBase64,
            )

        val restored = SqliteJobQueue.JavaSerializer().deserialize<SendPlaintextJob>(legacyBytes)
        val deserializedMessage = extractBlazeMessage(restored)
        assertNull(deserializedMessage.params?.data_base64)
        assertEquals(rawUrlBase64, deserializedMessage.params?.data)

        val resolved = assertNotNull(resolvePlaintextBlazeMessage(deserializedMessage))
        val wireParams = JsonParser.parseString(Gson().toJson(resolved)).asJsonObject.getAsJsonObject("params")
        assertTrue(wireParams.has("data_base64"))
        assertFalse(wireParams.has("data"))
        assertEquals(rawUrlBase64, wireParams["data_base64"].asString)
        assertContentEquals(payloadJson.toByteArray(Charsets.UTF_8), Base64.getUrlDecoder().decode(wireParams["data_base64"].asString))
    }

    @Test
    fun newVersionSendPlaintextJobRoundTripsWithOnlyDataBase64() {
        val payloadJson = """{"action":"RESEND_KEY","message_id":"msg-new"}"""
        val encoded = payloadJson.base64RawURLEncode()
        val original =
            sealJob(
                SendPlaintextJob(
                    BlazeMessage(
                        "req-new",
                        CREATE_MESSAGE,
                        createPlainJsonParam("conv-3", "user-3", encoded, "00000000-0000-0000-0000-000000000003"),
                    ),
                ),
            )
        val serializer = SqliteJobQueue.JavaSerializer()
        val restored = serializer.deserialize<SendPlaintextJob>(serializer.serialize(original))
        val deserializedMessage = extractBlazeMessage(restored)
        assertEquals(encoded, deserializedMessage.params?.data_base64)
        assertNull(deserializedMessage.params?.data)

        val resolved = assertNotNull(resolvePlaintextBlazeMessage(deserializedMessage))
        val wireParams = JsonParser.parseString(Gson().toJson(resolved)).asJsonObject.getAsJsonObject("params")
        assertTrue(wireParams.has("data_base64"))
        assertFalse(wireParams.has("data"))
        assertEquals(encoded, wireParams["data_base64"].asString)

        val nonCreateMessage = BlazeMessage("req-ack", ACKNOWLEDGE_MESSAGE_RECEIPT, createAckParam("msg-ack", "READ"))
        assertEquals(nonCreateMessage, resolvePlaintextBlazeMessage(nonCreateMessage))
    }

    @Test
    fun emptyLegacyPayloadDropsJobAndDeletesMatchingRatchetSenderKey() {
        val conversationId = "conv-empty"
        val recipientId = "user-empty"
        val messageId = "msg-empty"
        val sessionId = "00000000-0000-0000-0000-000000000004"
        val senderId = SignalProtocolAddress(recipientId, sessionId.getDeviceId()).toString()

        val legacyBytes =
            serializeLegacySendPlaintextJob(
                requestId = "req-empty",
                conversationId = conversationId,
                recipientId = recipientId,
                messageId = messageId,
                sessionId = sessionId,
                legacyData = null,
            )

        val restored = SqliteJobQueue.JavaSerializer().deserialize<SendPlaintextJob>(legacyBytes)
        assertNull(resolvePlaintextBlazeMessage(extractBlazeMessage(restored)))

        val senderKey = mock(JobSenderKey::class.java)
        val ratchetDao = mock(RatchetSenderKeyDao::class.java)
        `when`(ratchetDao.getRatchetSenderKey(conversationId, senderId)).thenReturn(
            RatchetSenderKey(conversationId, senderId, RatchetStatus.REQUESTING.name, messageId, "2026-01-01T00:00:00Z"),
        )
        restored.jobSenderKey = senderKey
        restored.ratchetSenderKeyDao = ratchetDao

        restored.onRun()

        verify(senderKey, never()).deliverNoThrow(anyNonNull(BlazeMessage::class.java))
        verify(ratchetDao, times(1)).delete(conversationId, senderId)
    }

    @Test
    fun corruptedLegacyBase64DropsJobAndPreservesMismatchedRatchetSenderKey() {
        val conversationId = "conv-bad"
        val recipientId = "user-bad"
        val messageId = "msg-bad"
        val sessionId = "00000000-0000-0000-0000-000000000005"
        val senderId = SignalProtocolAddress(recipientId, sessionId.getDeviceId()).toString()

        val legacyBytes =
            serializeLegacySendPlaintextJob(
                requestId = "req-bad",
                conversationId = conversationId,
                recipientId = recipientId,
                messageId = messageId,
                sessionId = sessionId,
                legacyData = "!!!not-valid-base64!!!",
            )

        val restored = SqliteJobQueue.JavaSerializer().deserialize<SendPlaintextJob>(legacyBytes)
        assertNull(resolvePlaintextBlazeMessage(extractBlazeMessage(restored)))

        val senderKey = mock(JobSenderKey::class.java)
        val ratchetDao = mock(RatchetSenderKeyDao::class.java)
        `when`(ratchetDao.getRatchetSenderKey(conversationId, senderId)).thenReturn(
            RatchetSenderKey(conversationId, senderId, RatchetStatus.REQUESTING.name, "different-msg-id", "2026-01-01T00:00:00Z"),
        )
        restored.jobSenderKey = senderKey
        restored.ratchetSenderKeyDao = ratchetDao

        restored.onRun()

        verify(senderKey, never()).deliverNoThrow(anyNonNull(BlazeMessage::class.java))
        verify(ratchetDao, never()).delete(anyNonNull(String::class.java), anyNonNull(String::class.java))
    }

    @Test
    fun senderKeyDeliverNoThrowReturnsTerminalSuccessOnBadDataWithoutRetry() {
        val chatWebSocket = mock(ChatWebSocket::class.java)
        val senderKey =
            SenderKey(
                participantSessionDao = mock(ParticipantSessionDao::class.java),
                signalProtocol = mock(SignalProtocol::class.java),
                conversationApi = mock(ConversationService::class.java),
                participantDao = mock(ParticipantDao::class.java),
                chatWebSocket = chatWebSocket,
            )
        val request = BlazeMessage("req-bad-data", CREATE_MESSAGE, createPlainJsonParam("conv-4", "user-4", "e30"))
        val badDataResponse =
            BlazeMessage(
                id = "req-bad-data",
                action = CREATE_MESSAGE,
                params = null,
                error = ResponseError(400, ErrorHandler.BAD_DATA, "Bad data"),
            )
        `when`(chatWebSocket.sendMessage(request)).thenReturn(badDataResponse)

        val result = senderKey.deliverNoThrow(request)

        assertEquals(MessageResult(true, retry = false), result)
        verify(chatWebSocket, times(1)).sendMessage(request)
    }
}
