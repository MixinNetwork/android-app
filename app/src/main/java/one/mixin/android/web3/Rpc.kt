package one.mixin.android.web3

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import one.mixin.android.Constants.ChainId.SOLANA_CHAIN_ID
import one.mixin.android.api.handleMixinResponse
import one.mixin.android.api.request.web3.RpcRequest
import one.mixin.android.api.service.RouteService
import one.mixin.android.crypto.TronKeyGenerator
import one.mixin.android.db.web3.Web3RawTransactionDao
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.tip.wc.internal.Chain
import one.mixin.android.util.TronTokenType
import one.mixin.android.util.resolveTronTokenType
import one.mixin.android.web3.js.Web3Signer
import org.json.JSONObject
import org.sol4k.PublicKey
import org.sol4k.api.AccountInfo
import org.web3j.utils.Numeric
import timber.log.Timber
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Base64

class Rpc(
    val routeService: RouteService,
    val web3RawTransactionDao: Web3RawTransactionDao,
) {
    inner class SolRpcConfig (
        val encoding: String,
    )

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val tronHttpClient by lazy { OkHttpClient() }

    private suspend fun getNonce(chainId: String): BigInteger? = web3RawTransactionDao.getNonce(
        Web3Signer.currentWalletId, chainId)?.toBigIntegerOrNull()

    suspend fun nonceAt(chainId: String, address: String): BigInteger? {
        val remote = handleMixinResponse(
            invokeNetwork = { routeService.rpc(chainId, RpcRequest("eth_getTransactionCount", listOf(address, "latest"))) },
            successBlock = {  Numeric.decodeQuantity(it.data) }
        )

        val local = getNonce(chainId)?.add(BigInteger.ONE)
        
        val result = if (remote != null && local != null) {
            val remoteInt = remote
            val localInt = local
            if (remoteInt > localInt) remoteInt else localInt
        } else {
            remote ?: local
        }
        Timber.d("[Web3] Nonce calculation - chainId: $chainId, address: $address, remoteNonce: $remote, localNonce: $local, finalNonce: ${result}")
        return result
    }

    suspend fun getAccountInfo(accountAddress: PublicKey): AccountInfo? {
        return handleMixinResponse(
            invokeNetwork = {
                routeService.rpc(SOLANA_CHAIN_ID,
                    RpcRequest("getAccountInfo", listOf(
                        accountAddress.toBase58(),
                        SolRpcConfig("base64"),
                    )))
                },
            successBlock = {
                if (it.data == null || it.data == "null") {
                    return@handleMixinResponse null
                }
                val value = jsonParser.decodeFromString<org.sol4kt.rpc.GetAccountInfoValue>(it.data!!)
                val data = Base64.getDecoder().decode(value.data[0])
                AccountInfo(
                    data,
                    executable = value.executable,
                    lamports = value.lamports,
                    owner = PublicKey(value.owner),
                    rentEpoch = value.rentEpoch,
                    space = value.space ?: data.size,
                )
            }
        )
    }

    suspend fun getTokenSupply(tokenPubkey: String): TokenAmount? {
        return handleMixinResponse(
            invokeNetwork = {
                routeService.rpc(SOLANA_CHAIN_ID,
                    RpcRequest("getTokenSupply", listOf(tokenPubkey)))
            },
            successBlock = {
                if (it.data == null || it.data == "null") {
                    return@handleMixinResponse null
                }
                jsonParser.decodeFromString<TokenAmount>(it.data!!)
            }
        )
    }

    suspend fun getMinimumBalanceForRentExemption(space: Int): Long? {
        return handleMixinResponse(
            invokeNetwork = {
                routeService.rpc(SOLANA_CHAIN_ID,
                    RpcRequest("getMinimumBalanceForRentExemption", listOf(space)))
            },
            successBlock = {
                if (it.data == null || it.data == "null") {
                    return@handleMixinResponse null
                }
                it.data!!.toLong()
            }
        )
    }

    suspend fun getLatestBlockhash(): String? {
        return handleMixinResponse(
            invokeNetwork = {
                routeService.rpc(SOLANA_CHAIN_ID,
                    RpcRequest("getLatestBlockhash", listOf(mapOf("commitment" to "confirmed")))
                )
            },
            successBlock = {
                if (it.data == null || it.data == "null") {
                    return@handleMixinResponse null
                }
                val blockhashValue = jsonParser.decodeFromString<org.sol4kt.rpc.BlockhashValue>(it.data!!)
                blockhashValue.blockhash
            }
        )
    }

    suspend fun isBlockhashValid(blockhash: String): Boolean? {
        return handleMixinResponse(
            invokeNetwork = {
                routeService.rpc(SOLANA_CHAIN_ID,
                    RpcRequest("isBlockhashValid", listOf(blockhash)))
            },
            successBlock = {
                return@handleMixinResponse jsonParser.decodeFromString<Boolean>(it.data!!)
            }
        )
    }

    suspend fun createTronTransaction(
        token: Web3TokenItem,
        fromAddress: String,
        toAddress: String,
        amount: String,
        feeLimitSun: BigInteger? = null,
    ): String = withContext(Dispatchers.IO) {
        val rawAmount = BigDecimal(amount)
            .multiply(BigDecimal.TEN.pow(token.precision))
            .toBigIntegerExact()
        require(rawAmount > BigInteger.ZERO) { "Invalid Tron transfer amount" }
        val tokenType = resolveTronTokenType(token.assetId, token.chainId, token.assetKey)
        val baseUrl = Chain.Tron.rpcUrl.trimEnd('/')
        val (endpoint, payload, extractTransaction) = when (tokenType) {
            TronTokenType.NATIVE_TRX -> Triple(
                "$baseUrl/wallet/createtransaction",
                JSONObject()
                    .put("owner_address", fromAddress)
                    .put("to_address", toAddress)
                    .put("amount", rawAmount.longValueExact())
                    .put("visible", true),
                false,
            )
            TronTokenType.TRC10 -> throw Web3Exception(
                Web3Exception.ErrorCode.InvalidWeb3Token,
                "TRC-10 transfer is not supported",
            )
            null -> throw Web3Exception(
                Web3Exception.ErrorCode.InvalidWeb3Token,
                "Unsupported Tron token ${token.assetKey}",
            )
            TronTokenType.TRC20 -> {
                val encoded = TronKeyGenerator.encodeTrc20TransferData(toAddress, rawAmount)
                val parameter = encoded.removePrefix("0xa9059cbb")
                val resolvedFeeLimit = (feeLimitSun ?: DEFAULT_TRC20_FEE_LIMIT_SUN).longValueExact()
                Triple(
                    "$baseUrl/wallet/triggersmartcontract",
                    JSONObject()
                        .put("owner_address", fromAddress)
                        .put("contract_address", token.assetKey)
                        .put("function_selector", "transfer(address,uint256)")
                        .put("parameter", parameter)
                        .put("fee_limit", resolvedFeeLimit)
                        .put("call_value", 0)
                        .put("visible", true),
                    true,
                )
            }
        }
        val request = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = tronHttpClient.newCall(request).execute().use { response ->
            val text = response.body.string()
            if (!response.isSuccessful) {
                throw IOException("Tron node HTTP ${response.code}: $text")
            }
            text
        }
        val json = JSONObject(body)
        if (json.has("Error")) {
            throw IllegalStateException("Tron node error: ${json.optString("Error")}")
        }
        val tx = if (extractTransaction) {
            val result = json.optJSONObject("result")
            if (result?.optBoolean("result", false) != true) {
                throw IllegalStateException("Tron contract build failed: ${result?.optString("message") ?: body}")
            }
            json.getJSONObject("transaction")
        } else {
            json
        }
        require(tx.has("txID") && tx.has("raw_data_hex") && tx.has("raw_data")) {
            "Incomplete Tron transaction: $body"
        }
        tx.toString()
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val DEFAULT_TRC20_FEE_LIMIT_SUN: BigInteger = BigInteger.valueOf(30_000_000L)
    }
}

// waiting for org.sol4k.rpc.TokenAmount fix type of amount
@Serializable
data class TokenAmount(
    val amount: String,
    val decimals: Int,
    val uiAmountString: String,
)