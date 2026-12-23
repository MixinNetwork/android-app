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
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.mockito.Mockito
import java.math.BigInteger

class RpcTronTransactionTest {
    private val owner = "TUJ2YbSDGtCqzRz7quPQidRCMC98jDAPXc"
    private val recipient = "TPY6vUAMVTBGbaDChy4NWEgLfapU1pKh9d"
    private val usdtContract = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
    private val sampleBlockJson =
        """{"number":"0x54fc7c6","hash":"0x00000000054fc7c657f9fad9ef9f023e5d9be74ba955f295b38a23797aec9bc2","timestamp":"0x6b2b9669"}"""

    @Test
    fun parsesTronBlockReferenceFromJsonRpcBlock() {
        val ref = Rpc.parseTronBlockReference(sampleBlockJson)
        assertEquals(89_114_566L, ref.blockNumber)
        assertEquals(1_798_018_665_000L, ref.timestampMs)
        assertEquals(32, ref.blockHash.size)

        val msTimestamp = 1_798_018_665_123L
        val msBlockJson =
            """{"number":"0x54fc7c6","hash":"0x00000000054fc7c657f9fad9ef9f023e5d9be74ba955f295b38a23797aec9bc2","timestamp":"0x${msTimestamp.toString(16)}"}"""
        assertEquals(msTimestamp, Rpc.parseTronBlockReference(msBlockJson).timestampMs)

        assertThrows(IllegalArgumentException::class.java) {
            Rpc.parseTronBlockReference("""{"number":"0x1","hash":"0x1234","timestamp":"0x1"}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            Rpc.parseTronBlockReference("""{"number":"0x1","hash":"0x${"00".repeat(32)}","timestamp":"0x0"}""")
        }
    }

    @Test
    fun createsNativeTrxAndTrc20TransactionsLocallyUsingRouteRpcBlock() = runBlocking<Unit> {
        val routeService = Mockito.mock(RouteService::class.java)
        val dao = Mockito.mock(Web3RawTransactionDao::class.java)
        val expectedRequest = RpcRequest("eth_getBlockByNumber", listOf("latest", false))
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
        assertEquals("c7c6", trxRaw.getString("ref_block_bytes"))
        assertEquals("57f9fad9ef9f023e", trxRaw.getString("ref_block_hash"))
        assertEquals(1_798_022_265_000L, trxRaw.getLong("expiration"))

        val trc20Tx = rpc.createTronTransaction(
            token = tronToken(assetId = "usdt-asset-id", assetKey = usdtContract),
            fromAddress = owner,
            toAddress = recipient,
            amount = "2.25",
            feeLimitSun = BigInteger.valueOf(45_000_000L),
        )
        TronKeyGenerator.requireMatchingTransfer(trc20Tx, recipient, BigInteger.valueOf(2_250_000L), usdtContract)
        val trc20Raw = JSONObject(trc20Tx).getJSONObject("raw_data")
        assertEquals("c7c6", trc20Raw.getString("ref_block_bytes"))
        assertEquals("57f9fad9ef9f023e", trc20Raw.getString("ref_block_hash"))
        assertEquals(45_000_000L, trc20Raw.getLong("fee_limit"))

        Mockito.verify(routeService, Mockito.times(2))
            .rpcJson(Constants.ChainId.TRON_CHAIN_ID, expectedRequest)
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
