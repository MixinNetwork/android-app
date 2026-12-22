package one.mixin.android.tip.wc.internal

import com.google.gson.Gson
import one.mixin.android.Constants
import one.mixin.android.api.request.web3.EstimateFeeResponse
import one.mixin.android.crypto.TronKeyGenerator
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.math.BigInteger

class TronFeeEstimateTest {
    private val gson = Gson()
    private val tronChainId = Constants.ChainId.TRON_CHAIN_ID
    private val from = "TWd4WrZ9wn84f5x1hZhL4DHvk738ns5jwb"
    private val usdtContract = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
    private val recipient = "TPY6vUAMVTBGbaDChy4NWEgLfapU1pKh9d"

    @Test
    fun buildsTrxAndTrc20EstimateFeeRequestsMatchingContract() {
        val trxJson = JSONObject(gson.toJson(buildTronEstimateFeeRequest(from, recipient)))
        assertEquals(tronChainId, trxJson.getString("chain_id"))
        assertEquals(from, trxJson.getString("from"))
        assertEquals(recipient, trxJson.getString("to"))
        assertFalse(trxJson.has("data"))

        val amount = BigInteger.valueOf(1_500_000L)
        val trc20Json = JSONObject(gson.toJson(buildTronEstimateFeeRequest(from, recipient, usdtContract, amount)))
        assertEquals(tronChainId, trc20Json.getString("chain_id"))
        assertEquals(from, trc20Json.getString("from"))
        assertEquals(usdtContract, trc20Json.getString("to"))
        val data = trc20Json.getString("data")
        assertTrue(data.startsWith("0xa9059cbb"))
        assertEquals(138, data.length)

        val reviewTx = JSONObject().put(
            "raw_data",
            JSONObject().put(
                "contract",
                JSONArray().put(
                    JSONObject()
                        .put("type", "TriggerSmartContract")
                        .put(
                            "parameter",
                            JSONObject().put(
                                "value",
                                JSONObject()
                                    .put("owner_address", from)
                                    .put("contract_address", usdtContract)
                                    .put("data", data),
                            ),
                        ),
                ),
            ),
        ).toString()
        val review = TronKeyGenerator.parseTransactionReview(reviewTx)!!
        assertTrue(review.isTrc20Transfer)
        assertEquals(recipient, review.toAddress)
        assertEquals(amount, review.amount)
    }

    @Test
    fun parsesTrc20AndUnactivatedTrxEstimateFeeResponses() {
        val trc20Response = gson.fromJson(
            """
            {
              "chain_id": "$tronChainId",
              "fee_limit": "10401730",
              "energy_used": "72321",
              "energy_fee": "100",
              "bandwidth_used": "345",
              "bandwidth_fee": "1000",
              "estimated_fee": "7230200"
            }
            """.trimIndent(),
            EstimateFeeResponse::class.java,
        )
        val trc20Fee = buildTronFeeEstimate(trc20Response)!!
        assertEquals(BigInteger.valueOf(10_401_730L), trc20Fee.feeLimitSun)
        assertEquals(BigInteger.valueOf(72_321L), trc20Fee.energyUsed)
        assertEquals(BigInteger.valueOf(100L), trc20Fee.energyFeeSun)
        assertEquals(BigInteger.valueOf(345L), trc20Fee.bandwidthUsed)
        assertEquals(BigInteger.valueOf(1_000L), trc20Fee.bandwidthFeeSun)
        assertEquals(0, trc20Fee.estimatedFeeTrx.compareTo(BigDecimal("7.2302")))
        assertFalse(trc20Fee.isActivationRequired)

        val trxResponse = gson.fromJson(
            """
            {
              "chain_id": "$tronChainId",
              "energy_fee": "100",
              "bandwidth_used": "268",
              "bandwidth_fee": "1000",
              "activation_fee": "1000000",
              "estimated_fee": "1100000"
            }
            """.trimIndent(),
            EstimateFeeResponse::class.java,
        )
        val trxFee = buildTronFeeEstimate(trxResponse)!!
        assertEquals(BigInteger.valueOf(1_000_000L), trxFee.activationFeeSun)
        assertEquals(0, trxFee.activationFeeTrx!!.compareTo(BigDecimal.ONE))
        assertEquals(0, trxFee.estimatedFeeTrx.compareTo(BigDecimal("1.1")))
        assertTrue(trxFee.isActivationRequired)

        assertNull(buildTronFeeEstimate(trxResponse.copy(estimatedFee = null)))
        assertNull(buildTronFeeEstimate(trxResponse.copy(estimatedFee = "not-a-number")))
    }

    @Test
    fun rejectsInvalidTrc20TransferEncodingInputs() {
        assertThrows(IllegalArgumentException::class.java) {
            TronKeyGenerator.encodeTrc20TransferData("invalid", BigInteger.ONE)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TronKeyGenerator.encodeTrc20TransferData(recipient, BigInteger.valueOf(-1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TronKeyGenerator.encodeTrc20TransferData(recipient, BigInteger.ONE.shiftLeft(256))
        }
    }
}
