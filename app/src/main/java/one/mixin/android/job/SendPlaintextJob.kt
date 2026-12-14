package one.mixin.android.job

import com.birbit.android.jobqueue.Params
import one.mixin.android.extension.base64RawURLEncode
import one.mixin.android.extension.decodeBase64
import one.mixin.android.websocket.BlazeMessage
import one.mixin.android.websocket.CREATE_MESSAGE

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
        jobSenderKey.deliverNoThrow(outgoingMessage())
    }

    internal fun outgoingMessage(): BlazeMessage {
        val params = blazeMessage.params
        if (blazeMessage.action != CREATE_MESSAGE || params?.data == null) return blazeMessage

        // Persisted device transfers already used unpadded Base64URL in data.
        val legacy = params.data
        val encoded =
            params.data_base64 ?: if (legacy.endsWith('=') || '+' in legacy || '/' in legacy) {
                legacy.decodeBase64().base64RawURLEncode()
            } else {
                legacy
            }
        return blazeMessage.copy(params = params.copy(data = null, data_base64 = encoded))
    }

    override fun cancel() {
    }
}
