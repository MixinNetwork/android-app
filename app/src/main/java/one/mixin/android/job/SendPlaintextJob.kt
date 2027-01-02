package one.mixin.android.job

import com.birbit.android.jobqueue.Params
import one.mixin.android.extension.base64RawURLEncode
import one.mixin.android.extension.decodeBase64UrlOrStd
import one.mixin.android.extension.getDeviceId
import one.mixin.android.util.reportException
import one.mixin.android.websocket.BlazeMessage
import one.mixin.android.websocket.CREATE_MESSAGE
import org.whispersystems.libsignal.SignalProtocolAddress
import timber.log.Timber

class SendPlaintextJob(
    private val blazeMessage: BlazeMessage,
    priority: Int = PRIORITY_SEND_MESSAGE,
) : MixinJob(
        Params(priority).groupBy("send_message_group")
            .requireWebSocketConnected().persist(),
        blazeMessage.id,
    ) {
    companion object {
        private const val serialVersionUID = 1L
    }

    override fun onRun() {
        val resolved = resolvePlaintextBlazeMessage(blazeMessage)
        if (resolved == null) {
            val params = blazeMessage.params
            val message = "Drop invalid plaintext job: id=${blazeMessage.id}, messageId=${params?.message_id}, category=${params?.category}"
            Timber.w(message)
            reportException(IllegalArgumentException(message))
            val conversationId = params?.conversation_id
            val recipientId = params?.recipient_id
            val messageId = params?.message_id
            if (conversationId != null && recipientId != null && messageId != null) {
                val senderId = SignalProtocolAddress(recipientId, params.session_id.getDeviceId()).toString()
                val ratchet = ratchetSenderKeyDao.getRatchetSenderKey(conversationId, senderId)
                if (ratchet?.messageId == messageId) {
                    ratchetSenderKeyDao.delete(conversationId, senderId)
                    evictRatchetSenderKeyCache(conversationId, senderId)
                }
            }
            return
        }
        jobSenderKey.deliverNoThrow(resolved)
    }

    override fun cancel() {
    }
}

internal fun resolvePlaintextBlazeMessage(blazeMessage: BlazeMessage): BlazeMessage? {
    if (blazeMessage.action != CREATE_MESSAGE) return blazeMessage
    val params = blazeMessage.params ?: return blazeMessage
    if (!params.data_base64.isNullOrBlank()) {
        return if (params.data != null) {
            blazeMessage.copy(params = params.copy())
        } else {
            blazeMessage
        }
    }
    val legacyData = params.data
    if (params.data_base64 == null && !legacyData.isNullOrBlank()) {
        val reencoded =
            try {
                legacyData.decodeBase64UrlOrStd().base64RawURLEncode()
            } catch (e: Exception) {
                return null
            }
        return blazeMessage.copy(params = params.copy(data_base64 = reencoded))
    }
    return null
}
