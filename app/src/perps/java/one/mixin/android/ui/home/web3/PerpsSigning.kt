package one.mixin.android.ui.home.web3

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import one.mixin.android.web3.hashEip712Message
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign

internal const val ZERO_ADDRESS = "0x0000000000000000000000000000000000000000"
internal val evmAddress = Regex("0x[0-9a-fA-F]{40}")

internal fun String.usdc(): String {
    require(matches(Regex("(0|[1-9][0-9]{0,11})(\\.[0-9]{1,6})?")) && toBigDecimal().signum() > 0)
    return this
}

private fun JsonObject.text(key: String): String {
    val value = getAsJsonPrimitive(key)
    require(value.isString)
    return value.asString
}

private fun JsonObject.schema(key: String, fields: List<String>) {
    val actual = getAsJsonArray(key).map {
        val field = it.asJsonObject
        require(field.size() == 2)
        field.text("name") + ":" + field.text("type")
    }
    require(actual == fields)
}

internal class PerpsSigning private constructor(val summary: String, val digest: ByteArray, private val owner: String) {
    fun sign(secret: ByteArray): Sign.SignatureData {
        val pair = ECKeyPair.create(secret)
        require(("0x" + Keys.getAddress(pair)).equals(owner, true))
        return Sign.signMessage(digest, pair, false)
    }

    companion object {
        fun validate(
            json: String,
            owner: String,
            now: Long = System.currentTimeMillis(),
            builder: String = "",
            fee: Int = 0,
        ): PerpsSigning {
            require(json.length <= 8192 && owner.matches(evmAddress))
            val root = JsonParser.parseString(json).asJsonObject
            require(root.keySet() == setOf("primaryType", "domain", "types", "message"))
            val domain = root.getAsJsonObject("domain")
            require(domain.size() == 4 && domain.text("name") == "HyperliquidSignTransaction")
            require(domain.text("version") == "1" && domain.text("verifyingContract") == ZERO_ADDRESS)
            require(domain.getAsJsonPrimitive("chainId").isNumber && domain["chainId"].asBigDecimal.longValueExact() == 421614L)
            domain.addProperty("chainId", 421614)
            val primary = root.text("primaryType")
            val types = root.getAsJsonObject("types")
            require(types.keySet() == setOf("EIP712Domain", primary))
            types.schema("EIP712Domain", listOf("name:string", "version:string", "chainId:uint256", "verifyingContract:address"))
            val m = root.getAsJsonObject("message")
            require(m.text("hyperliquidChain") == "Testnet")
            val (kind, fields) = when (primary) {
                "HyperliquidTransaction:ApproveAgent" -> "approveAgent" to listOf("agentAddress:address", "agentName:string", "nonce:uint64")
                "HyperliquidTransaction:ApproveBuilderFee" -> "approveBuilderFee" to listOf("maxFeeRate:string", "builder:address", "nonce:uint64")
                "HyperliquidTransaction:Withdraw" -> "withdraw3" to listOf("destination:string", "amount:string", "time:uint64")
                "HyperliquidTransaction:UsdClassTransfer" -> "usdClassTransfer" to listOf("amount:string", "toPerp:bool", "nonce:uint64")
                else -> error("Unsupported action")
            }
            val schema = listOf("hyperliquidChain:string") + fields
            types.schema(primary, schema)
            require(m.keySet().all { key -> key in schema.map { it.substringBefore(':') } || key in setOf("type", "signatureChainId") })
            if (m.has("type")) require(m.text("type") == kind)
            if (m.has("signatureChainId")) require(m.text("signatureChainId") == "0x66eee")
            val timeKey = if (kind == "withdraw3") "time" else "nonce"
            val timestamp = m.getAsJsonPrimitive(timeKey)
            require(timestamp.isNumber)
            val nonce = timestamp.asBigDecimal.longValueExact()
            require(nonce in now - 120_000..now + 30_000)
            m.addProperty(timeKey, nonce)
            val details = when (kind) {
                "approveAgent" -> {
                    val address = m.text("agentAddress")
                    val name = m.text("agentName")
                    require(address.matches(evmAddress) && name.matches(Regex("[A-Za-z0-9 _.:@-]{0,64}")))
                    val action = if (address == ZERO_ADDRESS) "Revoke trading agent" else "Authorize trading agent"
                    "$action\nName: ${name.ifBlank { "(unnamed)" }}\nAgent: $address"
                }
                "approveBuilderFee" -> {
                    val address = m.text("builder")
                    val rate = m.text("maxFeeRate")
                    require(address.matches(evmAddress) && rate.matches(Regex("0(\\.[0-9]{1,3})?%")))
                    require(address.equals(builder, true) && fee in 1..100)
                    require(rate.dropLast(1).toBigDecimal().movePointRight(3).intValueExact() == fee)
                    "Approve builder fee\nMaximum rate: $rate\nBuilder: $address"
                }
                "withdraw3" -> {
                    val destination = m.text("destination")
                    require(destination.equals(owner, true))
                    "Withdraw ${m.text("amount").usdc()} USDC\nDestination: $destination"
                }
                else -> {
                    require(m.getAsJsonPrimitive("toPerp").isBoolean)
                    val direction = if (m["toPerp"].asBoolean) "Spot → Perps" else "Perps → Spot"
                    "Transfer ${m.text("amount").usdc()} USDC\n$direction"
                }
            }
            return PerpsSigning("$details\n\nWallet: $owner", hashEip712Message(root.toString()), owner)
        }
    }
}
