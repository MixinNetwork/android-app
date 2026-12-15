package one.mixin.android.ui.nsh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NshRequestTest {
    @Test
    fun bootstrapAcceptsEmptyArguments() {
        assertEquals(EmptyRequest, decodeRequest<EmptyRequest>(emptyMap<String, Any>()))
    }

    @Test
    fun onlyTheCurrentWalletCanReadRequestParams() {
        val args = mapOf("assetId" to "asset", "destination" to ZERO_ADDRESS, "amount" to "5")
        val request = decodeRequest<WalletRequest<TransferRequest>>(mapOf("walletRef" to "a", "params" to args))
        assertEquals("5", request.paramsFor("a").amount)
        val error = assertThrows(HostFailure::class.java) { request.paramsFor("b") }
        assertEquals("STALE_SESSION", error.code)
    }

    @Test
    fun walletCallsRequireAReferenceAndTypedParams() {
        val args = mapOf("assetId" to "asset", "destination" to ZERO_ADDRESS, "amount" to 5)
        assertThrows(IllegalArgumentException::class.java) {
            decodeRequest<WalletRequest<TransferRequest>>(mapOf("walletRef" to "a", "params" to args))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decodeRequest<WalletRequest<EmptyRequest>>(mapOf("params" to emptyMap<String, Any>()))
        }
    }

    @Test
    fun transferChecksDestinationAndTokenPrecision() {
        val destination = "0x" + "a".repeat(40)
        TransferRequest("asset", destination, "1.000001").validate(6)
        for (amount in listOf("0", "-1", "1e3", "0.0000001")) {
            assertThrows(IllegalArgumentException::class.java) {
                TransferRequest("asset", destination, amount).validate(6)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            TransferRequest("asset", ZERO_ADDRESS, "5").validate(6)
        }
    }
}
