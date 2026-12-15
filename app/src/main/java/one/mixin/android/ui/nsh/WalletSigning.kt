package one.mixin.android.ui.nsh

import androidx.activity.viewModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import one.mixin.android.Constants
import one.mixin.android.ui.common.BottomSheetViewModel
import one.mixin.android.web3.hashEip712Message
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric

private val signingJson = Json { prettyPrint = true }

@Serializable
internal class SignRequest(val typedData: TypedData)

@Serializable
internal class TypedData(
    val primaryType: String,
    val domain: JsonObject,
    val message: JsonObject,
    val types: Map<String, List<Field>>,
) {
    @Serializable
    class Field(val name: String, val type: String)

    fun prepare(address: String): WalletSignature {
        fun checkFields(type: String, data: JsonObject) {
            val fields = types.getValue(type)
            require(fields.size == data.size && fields.map { it.name }.toSet() == data.keys)
        }
        checkFields("EIP712Domain", domain)
        checkFields(primaryType, message)
        return WalletSignature(address, signingJson.encodeToString(serializer(), this))
    }
}

internal class WalletSignature(private val address: String, json: String) {
    val summary = "$address\n\n$json"
    val digest = hashEip712Message(json)

    fun sign(secret: ByteArray): Sign.SignatureData {
        val pair = ECKeyPair.create(secret)
        require(("0x" + Keys.getAddress(pair)).equals(address, true))
        return Sign.signMessage(digest, pair, false)
    }
}

internal fun WalletHost.installSigning(activity: NshActivity) {
    val model by activity.viewModels<BottomSheetViewModel>()
    handle<SignRequest>("wallet.signTypedData") { request, session ->
        withTimeoutOrNull(85_000) {
            val owner = session.owner
            val action = withContext(Dispatchers.Default) { request.typedData.prepare(owner.address) }
            session.checkCurrent()
            val pin = activity.requestPin(action.summary)
            session.checkCurrent()
            val secret = model.getTipPrivateKey(activity, pin, Constants.ChainId.ETHEREUM_CHAIN_ID, owner.index)
            try {
                session.checkCurrent()
                val sig = withContext(Dispatchers.Default) { action.sign(secret) }
                mapOf(
                    "r" to Numeric.toHexString(sig.r), "s" to Numeric.toHexString(sig.s), "v" to sig.v.single().toInt(),
                )
            } finally {
                secret.fill(0)
            }
        } ?: fail("USER_REJECTED")
    }
}
