package one.mixin.android.ui.nsh

import androidx.activity.viewModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import one.mixin.android.Constants
import one.mixin.android.ui.common.BottomSheetViewModel
import one.mixin.android.web3.hashEip712Message
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric

private const val SEND_ASSET = "HyperliquidTransaction:SendAsset"
private val signingJson = Json { prettyPrint = true }

@Serializable
internal class SignRequest(val typedData: TypedData)

@Serializable
internal class ApprovalRequest(val typedData: List<TypedData>) {
    /** What the PIN sheet says: a transfer's amount and receiver as signed, or the approving account. */
    fun title(address: String): String {
        val message = typedData.first().message
        if (typedData.first().primaryType != SEND_ASSET) return "Hyperliquid · ${address.shortened()}"
        fun field(name: String) = message.getValue(name).jsonPrimitive.content
        return "${field("amount")} ${field("token").substringBefore(':')} → ${field("destination").shortened()}"
    }

    private fun String.shortened() = "${take(6)}…${takeLast(4)}"

    fun prepare(address: String): List<WalletSignature> {
        require(typedData.size in 1..2 && typedData.distinctBy { it.primaryType }.size == typedData.size)
        val network = typedData.map { it.message["hyperliquidChain"]?.jsonPrimitive?.content }.distinct().singleOrNull()
        require(network == "Mainnet" || network == "Testnet")
        return typedData.map {
            require(it.domain["name"]?.jsonPrimitive?.content == "HyperliquidSignTransaction")
            require(it.domain["chainId"]?.jsonPrimitive?.content == "421614")
            require(
                it.primaryType == "HyperliquidTransaction:ApproveAgent" || it.primaryType == "HyperliquidTransaction:ApproveBuilderFee" ||
                    it.primaryType == SEND_ASSET && typedData.size == 1,
            )
            it.prepare(address)
        }
    }
}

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
    suspend fun sign(session: WalletHost.WalletSession, actions: List<WalletSignature>, pin: String): List<Map<String, Any>> {
        session.checkSelected()
        val secret = model.getWeb3Priv(activity, pin, Constants.ChainId.ETHEREUM_CHAIN_ID)
        try {
            session.checkSelected()
            return withContext(Dispatchers.Default) {
                actions.map { action ->
                    val sig = action.sign(secret)
                    mapOf("r" to Numeric.toHexString(sig.r), "s" to Numeric.toHexString(sig.s), "v" to sig.v.single().toInt())
                }
            }
        } finally {
            secret.fill(0)
        }
    }

    handle<SignRequest>("wallet.signTypedData") { request, session ->
        val action = withContext(Dispatchers.Default) { request.typedData.prepare(session.owner.address) }
        session.checkSelected()
        activity.confirm(action.summary)
        sign(session, listOf(action), activity.requestPin(action.summary)).single()
    }
    handle<ApprovalRequest>("wallet.signTypedDataBatch") { request, session ->
        val address = session.owner.address
        val actions = withContext(Dispatchers.Default) { request.prepare(address) }
        session.checkSelected()
        sign(session, actions, activity.requestPin(address, request.title(address)))
    }
}
