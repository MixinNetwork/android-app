package one.mixin.android.ui.home.web3

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric
import java.math.BigInteger

class PerpsSigningTest {
    private val owner = "0x7e5f4552091a69125d5dfcb7b8c2659029395bdf"
    private val agent = "0x14791697260e4c9a71f18484c9f997b308e59325"
    private val now = 1687816341423L

    private fun typed(type: String, fields: String, message: String): String {
        val primary = "HyperliquidTransaction:$type"
        val schema = fields.split(" ").joinToString(",") {
            """{"name":"${it.substringBefore(':')}","type":"${it.substringAfter(':')}"}"""
        }
        return """
            {"domain":{"name":"HyperliquidSignTransaction","version":"1","chainId":421614,"verifyingContract":"$ZERO_ADDRESS"},
             "types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},
             {"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],
             "$primary":[{"name":"hyperliquidChain","type":"string"},$schema]},
             "primaryType":"$primary","message":{"hyperliquidChain":"Testnet","signatureChainId":"0x66eee",$message}}
        """.trimIndent()
    }

    private val approval = typed("ApproveAgent", "agentAddress:address agentName:string nonce:uint64",
        """"agentAddress":"$agent","agentName":"device","nonce":$now""")
    private val withdraw = typed("Withdraw", "destination:string amount:string time:uint64",
        """"destination":"$agent","amount":"1","time":$now""")

    @Test
    fun agentStateUsesRemoteExpiryAndAddress() {
        val json = """[{"name":"Mixin","address":"$agent","validUntil":$now}]"""
        assertEquals("active", agentState(agent.uppercase(), json, now - 1)["state"])
        assertEquals("expired", agentState(agent, json, now)["state"])
        assertEquals("replaced", agentState(owner, json, now)["state"])
        assertEquals("replaced", agentState(agent, "[]", now)["state"])
    }

    @Test
    fun sdkDigestsAndRecoveredSigner() {
        val fee = typed("ApproveBuilderFee", "maxFeeRate:string builder:address nonce:uint64",
            """"maxFeeRate":"0.01%","builder":"$agent","nonce":$now""")
        val transfer = typed("UsdClassTransfer", "amount:string toPerp:bool nonce:uint64",
            """"amount":"3","toPerp":true,"nonce":$now""")
        mapOf(
            approval to "3fafe76dd2d7b5b06d6bdfdc51a7e58021a24cd2da4e2b8bf74575d61b865314",
            withdraw to "077bbe73eb5cfc8d6cd96366fb3fa32890e33d8d42fd308ba44b093a2b0e2f9d",
            fee to "10530fe053ce780aa22643577b352f01a5bd3f323f2f600df3a2ef629980fc09",
            transfer to "2ccdf5bc792b2de321293fab21088d490965d2705495eacf2756c63e8daa08d6",
        ).forEach { (json, expected) ->
            assertEquals(expected, Numeric.toHexStringNoPrefix(PerpsSigning.validate(json, agent, now, agent, 10).digest))
        }
        assertThrows(IllegalArgumentException::class.java) { PerpsSigning.validate(fee, owner, now) }
        assertThrows(IllegalArgumentException::class.java) { PerpsSigning.validate(fee, owner, now, owner, 10) }
        assertThrows(IllegalArgumentException::class.java) { PerpsSigning.validate(fee, owner, now, agent, 1) }
        val action = PerpsSigning.validate(approval, owner, now)
        val key = Numeric.toBytesPadded(BigInteger.ONE, 32)
        val signature = action.sign(key)
        assertEquals(owner, "0x" + Keys.getAddress(Sign.signedMessageHashToKey(action.digest, signature)))
        assertThrows(IllegalArgumentException::class.java) { PerpsSigning.validate(approval, agent, now).sign(key) }
        assertTrue(PerpsSigning.validate(approval.replace(agent, ZERO_ADDRESS), owner, now).summary.contains("Revoke"))
    }

    @Test
    fun rejectsForeignWithdrawalAndUntrustedFields() {
        listOf(
            withdraw, withdraw.replace(agent, owner).replace("\"1\",\"time\"", "\"-1\",\"time\""),
            approval.replace("421614", "42161"), approval.replace("Testnet", "Mainnet"),
            approval.replace("ApproveAgent", "UsdSend"), approval.replace("uint64", "string"),
            approval.replace("device", "device\\nWithdraw"), approval.replace("$now", "0"),
            approval.replace("\"agentName\":", "\"extra\":true,\"agentName\":"),
        ).forEach { json ->
            assertThrows(RuntimeException::class.java) { PerpsSigning.validate(json, owner, now) }
        }
    }
}
