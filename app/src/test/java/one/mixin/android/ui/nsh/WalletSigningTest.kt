package one.mixin.android.ui.nsh

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric
import java.math.BigInteger

class WalletSigningTest {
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
             "primaryType":"$primary","message":{"hyperliquidChain":"Testnet",$message}}
        """.trimIndent()
    }

    private val approval = typed("ApproveAgent", "agentAddress:address agentName:string nonce:uint64",
        """"agentAddress":"$agent","agentName":"device","nonce":$now""")
    private val withdraw = typed("Withdraw", "destination:string amount:string time:uint64",
        """"destination":"$agent","amount":"1","time":$now""")

    private fun prepare(json: String, address: String = owner) =
        Json.decodeFromString<TypedData>(json).prepare(address)

    @Test
    fun approvalsSignInOrderAndExcludeWithdrawals() {
        val fee = typed("ApproveBuilderFee", "maxFeeRate:string builder:address nonce:uint64",
            """"maxFeeRate":"0.1%","builder":"$agent","nonce":$now""")
        fun batch(vararg requests: String) = ApprovalRequest(requests.map { Json.decodeFromString<TypedData>(it) }).prepare(owner)
        val actions = batch(approval, fee)
        val key = Numeric.toBytesPadded(BigInteger.ONE, 32)
        listOf(approval, fee).forEachIndexed { index, json ->
            val signature = actions[index].sign(key)
            assertEquals(owner, "0x" + Keys.getAddress(Sign.signedMessageHashToKey(prepare(json).digest, signature)))
        }
        assertThrows(IllegalArgumentException::class.java) { batch(approval, withdraw) }
        assertThrows(IllegalArgumentException::class.java) { batch(approval, approval) }
        assertThrows(IllegalArgumentException::class.java) { batch(approval, fee.replace("Testnet", "Mainnet")) }
    }

    @Test
    fun aTransferSignsAloneAndTheSheetSaysItsAmountAndReceiver() {
        val send = typed("SendAsset", "destination:string sourceDex:string destinationDex:string token:string amount:string fromSubAccount:string nonce:uint64",
            """"destination":"$agent","sourceDex":"","destinationDex":"spot","token":"USDC:0xeb62","amount":"1.5","fromSubAccount":"","nonce":$now""")
        fun request(vararg json: String) = ApprovalRequest(json.map { Json.decodeFromString<TypedData>(it) })
        assertEquals(1, request(send).prepare(owner).size)
        assertEquals("1.5 USDC → 0x1479…9325", request(send).title(owner))
        assertEquals("Hyperliquid · 0x7e5f…5bdf", request(approval).title(owner))
        assertThrows(IllegalArgumentException::class.java) { request(send, approval).prepare(owner) }
    }

    @Test
    fun sdkDigestsAndRecoveredSigner() {
        val fee = typed("ApproveBuilderFee", "maxFeeRate:string builder:address nonce:uint64",
            """"maxFeeRate":"0.01%","builder":"$agent","nonce":$now""")
        mapOf(
            approval.replace("Testnet", "Mainnet") to "24fcaf723e61060ba7d5aef2a4eabce87d0485097702d06cc94d44cb0b50c5db",
            approval to "3fafe76dd2d7b5b06d6bdfdc51a7e58021a24cd2da4e2b8bf74575d61b865314",
            withdraw to "077bbe73eb5cfc8d6cd96366fb3fa32890e33d8d42fd308ba44b093a2b0e2f9d",
            fee to "10530fe053ce780aa22643577b352f01a5bd3f323f2f600df3a2ef629980fc09",
        ).forEach { (json, expected) ->
            assertEquals(expected, Numeric.toHexStringNoPrefix(prepare(json).digest))
        }
        val action = prepare(approval)
        val key = Numeric.toBytesPadded(BigInteger.ONE, 32)
        val signature = action.sign(key)
        assertEquals(owner, "0x" + Keys.getAddress(Sign.signedMessageHashToKey(action.digest, signature)))
        assertThrows(IllegalArgumentException::class.java) { prepare(approval, agent).sign(key) }
    }

    @Test
    fun signsOtherDomainsAndShowsTheActualPayload() {
        val json = approval.replace("HyperliquidSignTransaction", "Example")
            .replace("HyperliquidTransaction:ApproveAgent", "RegisterDevice")
            .replace("hyperliquidChain", "environment").replace("Testnet", "Production")
            .replace("421614", "1")
        val action = prepare(json)
        for (value in listOf(owner, agent, "Example", "Production", "RegisterDevice", now.toString())) {
            assertTrue(action.summary.contains(value))
        }
        assertThrows(IllegalArgumentException::class.java) {
            prepare(json.replace("\"agentName\":", "\"extra\":true,\"agentName\":"))
        }
    }
}
