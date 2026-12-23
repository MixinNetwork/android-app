package one.mixin.android.web3

import com.google.gson.JsonElement
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import one.mixin.android.Constants.ChainId.SOLANA_CHAIN_ID
import one.mixin.android.Constants.ChainId.TRON_CHAIN_ID
import one.mixin.android.api.handleMixinResponse
import one.mixin.android.api.request.web3.RpcRequest
import one.mixin.android.api.service.RouteService
import one.mixin.android.crypto.TronBlockReference
import one.mixin.android.crypto.TronKeyGenerator
import one.mixin.android.db.web3.Web3RawTransactionDao
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.util.TronTokenType
import one.mixin.android.util.resolveTronTokenType
import one.mixin.android.web3.js.Web3Signer
import org.json.JSONObject
import org.sol4k.PublicKey
import org.sol4k.api.AccountInfo
import org.web3j.utils.Numeric
import timber.log.Timber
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

    suspend fun getTronLatestBlockReference(): TronBlockReference? {
        return handleMixinResponse(
            invokeNetwork = {
                routeService.rpcJson(
                    TRON_CHAIN_ID,
                    RpcRequest("eth_getBlockByNumber", listOf("latest", false)),
                )
            },
            successBlock = {
                val raw = extractJsonObjectString(it.data) ?: return@handleMixinResponse null
                parseTronBlockReference(raw)
            },
        )
    }

    suspend fun createTronTransaction(
        token: Web3TokenItem,
        fromAddress: String,
        toAddress: String,
        amount: String,
        feeLimitSun: BigInteger? = null,
    ): String {
        val rawAmount = BigDecimal(amount)
            .multiply(BigDecimal.TEN.pow(token.precision))
            .toBigIntegerExact()
        require(rawAmount > BigInteger.ZERO) { "Invalid Tron transfer amount" }
        return when (resolveTronTokenType(token.assetId, token.chainId, token.assetKey)) {
            TronTokenType.NATIVE_TRX -> {
                val amountSun = rawAmount.longValueExact()
                val blockRef = requireLatestTronBlockReference()
                TronKeyGenerator.buildTransferTransaction(
                    fromAddress = fromAddress,
                    toAddress = toAddress,
                    amountSun = amountSun,
                    blockRef = blockRef,
                )
            }
            TronTokenType.TRC20 -> {
                val resolvedFeeLimit = (feeLimitSun ?: DEFAULT_TRC20_FEE_LIMIT_SUN).longValueExact()
                val blockRef = requireLatestTronBlockReference()
                TronKeyGenerator.buildTrc20TransferTransaction(
                    fromAddress = fromAddress,
                    contractAddress = token.assetKey,
                    toAddress = toAddress,
                    rawAmount = rawAmount,
                    feeLimitSun = resolvedFeeLimit,
                    blockRef = blockRef,
                )
            }
            TronTokenType.TRC10 -> throw Web3Exception(
                Web3Exception.ErrorCode.InvalidWeb3Token,
                "TRC-10 transfer is not supported",
            )
            null -> throw Web3Exception(
                Web3Exception.ErrorCode.InvalidWeb3Token,
                "Unsupported Tron token ${token.assetKey}",
            )
        }
    }

    private suspend fun requireLatestTronBlockReference(): TronBlockReference =
        getTronLatestBlockReference() ?: throw IllegalStateException("Failed to fetch latest Tron block")

    internal companion object {
        val DEFAULT_TRC20_FEE_LIMIT_SUN: BigInteger = BigInteger.valueOf(30_000_000L)

        internal fun extractJsonObjectString(element: JsonElement?): String? {
            if (element == null || element.isJsonNull) return null
            if (element.isJsonObject) return element.toString()
            if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                return element.asString.takeIf { it.isNotBlank() && it != "null" }
            }
            return null
        }

        internal fun parseTronBlockReference(rawJson: String): TronBlockReference {
            val block = JSONObject(rawJson)
            val blockNumber = Numeric.decodeQuantity(block.getString("number")).longValueExact()
            val hashHex = Numeric.cleanHexPrefix(block.getString("hash"))
            require(hashHex.length == 64 && hashHex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                "Invalid Tron block hash"
            }
            val blockHash = Numeric.hexStringToByteArray(hashHex)
            val rawTimestamp = Numeric.decodeQuantity(block.getString("timestamp")).longValueExact()
            require(rawTimestamp > 0L) { "Invalid Tron block timestamp" }
            val timestampMs = if (rawTimestamp < 1_000_000_000_000L) rawTimestamp * 1000L else rawTimestamp
            return TronBlockReference(
                blockNumber = blockNumber,
                blockHash = blockHash,
                timestampMs = timestampMs,
            )
        }
    }
}

// waiting for org.sol4k.rpc.TokenAmount fix type of amount
@Serializable
data class TokenAmount(
    val amount: String,
    val decimals: Int,
    val uiAmountString: String,
)