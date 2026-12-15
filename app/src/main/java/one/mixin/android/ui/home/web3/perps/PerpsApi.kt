package one.mixin.android.ui.home.web3.perps

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal typealias Fields = Map<String, Any?>
internal class PerpsFailure(val code: String, message: String = code) : Exception(message)
internal fun fail(code: String, message: String = code): Nothing = throw PerpsFailure(code, message)
internal fun Map<*, *>.str(key: String) = (get(key) as? String)?.takeIf { it.length in 1..128 } ?: fail("INVALID_REQUEST")
internal fun Map<*, *>.int(key: String): Int {
    val n = get(key) as? Number ?: fail("INVALID_REQUEST")
    return n.toInt().also { require(it.toDouble() == n.toDouble()) }
}

internal class PerpsApi {
    private val client = OkHttpClient.Builder().retryOnConnectionFailure(false)
        .followRedirects(false).callTimeout(10, TimeUnit.SECONDS).build()

    private fun info(owner: Owner, type: String, builder: String? = null): String {
        val body = JsonObject().apply {
            addProperty("type", type)
            builder?.let { addProperty("builder", it) }
            addProperty("user", owner.address)
        }
        val request = Request.Builder().url("https://api.hyperliquid-testnet.xyz/info")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return client.newCall(request).execute().use { response ->
            check(response.isSuccessful)
            requireNotNull(response.body).string()
        }
    }

    fun maxFee(owner: Owner, builder: String) = JsonParser.parseString(info(owner, "maxBuilderFee", builder)).asInt

    fun agent(owner: Owner, address: String?): Fields {
        if (address == null) return mapOf("state" to "none")
        return agentState(address, info(owner, "extraAgents"), System.currentTimeMillis())
    }
}

internal fun agentState(address: String, json: String, now: Long): Fields {
    val agents = JsonParser.parseString(json).asJsonArray
    val match = agents.firstOrNull { it.asJsonObject["address"].asString.equals(address, true) }
        ?: return mapOf("state" to "replaced", "address" to address)
    val until = match.asJsonObject["validUntil"].asLong
    return mapOf("state" to if (until > now) "active" else "expired", "address" to address, "validUntil" to until)
}
