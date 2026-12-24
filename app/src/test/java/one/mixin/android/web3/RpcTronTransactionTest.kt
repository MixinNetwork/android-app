package one.mixin.android.web3

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.request.web3.RpcRequest
import one.mixin.android.api.service.RouteService
import one.mixin.android.crypto.TronKeyGenerator
import one.mixin.android.db.web3.Web3RawTransactionDao
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.db.web3.vo.buildTransaction
import one.mixin.android.web3.js.JsSignMessage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.math.BigDecimal
import java.math.BigInteger

class RpcTronTransactionTest {
    private val owner = "TUJ2YbSDGtCqzRz7quPQidRCMC98jDAPXc"
    private val recipient = "TPY6vUAMVTBGbaDChy4NWEgLfapU1pKh9d"
    private val usdtContract = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
    private val sampleBlockJson =
        """{"blockID":"00000000054fd5cda568cfe36336a8593cc9a401344312efb6527061a812edfa","block_header":{"raw_data":{"number":89118157,"timestamp":1798029447000}}}"""

    @Test
    fun parsesTronBlockReferenceFromWalletGetBlock() {
        val ref = Rpc.parseTronBlockReference(sampleBlockJson)
        assertEquals(89_118_157L, ref.blockNumber)
        assertEquals(1_798_029_447_000L, ref.timestampMs)
        assertEquals(32, ref.blockHash.size)

        assertThrows(IllegalArgumentException::class.java) {
            Rpc.parseTronBlockReference("""{"blockID":"1234","block_header":{"raw_data":{"number":1,"timestamp":1}}}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            Rpc.parseTronBlockReference("""{"blockID":"${"00".repeat(32)}","block_header":{"raw_data":{"number":1,"timestamp":0}}}""")
        }
    }

    @Test
    fun createsNativeTrxAndTrc20TransactionsLocallyUsingRouteRpcBlock() = runBlocking<Unit> {
        val routeService = Mockito.mock(RouteService::class.java)
        val dao = Mockito.mock(Web3RawTransactionDao::class.java)
        val expectedRequest = RpcRequest("wallet/getblock", listOf(mapOf("detail" to false)))
        Mockito.`when`(routeService.rpcJson(Constants.ChainId.TRON_CHAIN_ID, expectedRequest))
            .thenReturn(
                MixinResponse<JsonElement>().apply { data = JsonParser.parseString(sampleBlockJson) },
                MixinResponse<JsonElement>().apply { data = JsonPrimitive(sampleBlockJson) },
            )

        val rpc = Rpc(routeService, dao)

        val trxTx = rpc.createTronTransaction(
            token = tronToken(assetId = Constants.ChainId.TRON_CHAIN_ID, assetKey = "trx"),
            fromAddress = owner,
            toAddress = recipient,
            amount = "1.5",
        )
        TronKeyGenerator.requireMatchingTransfer(trxTx, recipient, BigInteger.valueOf(1_500_000L), null)
        val trxRaw = JSONObject(trxTx).getJSONObject("raw_data")
        assertEquals("d5cd", trxRaw.getString("ref_block_bytes"))
        assertEquals("a568cfe36336a859", trxRaw.getString("ref_block_hash"))
        assertEquals(1_798_033_047_000L, trxRaw.getLong("expiration"))

        val trc20Tx = rpc.createTronTransaction(
            token = tronToken(assetId = "usdt-asset-id", assetKey = usdtContract),
            fromAddress = owner,
            toAddress = recipient,
            amount = "2.25",
            feeLimitSun = BigInteger.valueOf(45_000_000L),
        )
        TronKeyGenerator.requireMatchingTransfer(trc20Tx, recipient, BigInteger.valueOf(2_250_000L), usdtContract)
        val trc20Raw = JSONObject(trc20Tx).getJSONObject("raw_data")
        assertEquals("d5cd", trc20Raw.getString("ref_block_bytes"))
        assertEquals("a568cfe36336a859", trc20Raw.getString("ref_block_hash"))
        assertEquals(45_000_000L, trc20Raw.getLong("fee_limit"))

        Mockito.verify(routeService, Mockito.times(2))
            .rpcJson(Constants.ChainId.TRON_CHAIN_ID, expectedRequest)
    }

    @Test
    fun buildTransactionForTronDoesNotMutateGlobalWeb3Signer() = runBlocking<Unit> {
        val routeService = Mockito.mock(RouteService::class.java)
        val dao = Mockito.mock(Web3RawTransactionDao::class.java)
        val expectedRequest = RpcRequest("wallet/getblock", listOf(mapOf("detail" to false)))
        Mockito.`when`(routeService.rpcJson(Constants.ChainId.TRON_CHAIN_ID, expectedRequest))
            .thenReturn(MixinResponse<JsonElement>().apply { data = JsonParser.parseString(sampleBlockJson) })

        val rpc = Rpc(routeService, dao)
        val token = tronToken(assetId = "usdt-asset-id", assetKey = usdtContract)
        val feeLimit = BigInteger.valueOf(45_000_000L)
        val fee = BigDecimal("13.5")
        val message = token.buildTransaction(
            rpc = rpc,
            fromAddress = owner,
            toAddress = recipient,
            v = "2.25",
            tronFeeLimit = feeLimit,
            tronFee = fee,
        )

        assertEquals(JsSignMessage.TYPE_TRON_TRANSACTION, message.type)
        assertTrue(message.broadcast)
        assertEquals(fee, message.fee)
        assertEquals(feeLimit.toString(), message.tronFeeLimit)
        TronKeyGenerator.requireMatchingTransfer(requireNotNull(message.data), recipient, BigInteger.valueOf(2_250_000L), usdtContract)
    }

    private fun tronToken(assetId: String, assetKey: String): Web3TokenItem =
        Web3TokenItem(
            walletId = "wallet-1",
            assetId = assetId,
            chainId = Constants.ChainId.TRON_CHAIN_ID,
            name = "Token",
            assetKey = assetKey,
            symbol = "TKN",
            iconUrl = "",
            precision = 6,
            kernelAssetId = "",
            balance = "100",
            priceUsd = "1",
            changeUsd = "0",
            chainIcon = null,
            chainName = "Tron",
            chainSymbol = "TRX",
            hidden = false,
            level = 0,
        )
}
