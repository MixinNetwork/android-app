package one.mixin.android.ui.nsh

import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NshRequestTest {
    @Serializable
    private class KeyRequest(val key: String)

    @Test
    fun bootstrapAcceptsEmptyArguments() {
        assertEquals(EmptyRequest, decodeRequest<EmptyRequest>(emptyMap<String, Any>()))
    }

    @Test
    fun onlyTheCurrentWalletCanReadRequestParams() {
        val request = decodeRequest<WalletRequest<KeyRequest>>(mapOf("walletRef" to "a", "params" to mapOf("key" to "agent")))
        assertEquals("agent", request.paramsFor("a").key)
        val error = assertThrows(HostFailure::class.java) { request.paramsFor("b") }
        assertEquals("STALE_SESSION", error.code)
    }

    @Test
    fun walletCallsRequireAReferenceAndTypedParams() {
        assertThrows(IllegalArgumentException::class.java) {
            decodeRequest<WalletRequest<KeyRequest>>(mapOf("walletRef" to "a", "params" to mapOf("key" to 5)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decodeRequest<WalletRequest<EmptyRequest>>(mapOf("params" to emptyMap<String, Any>()))
        }
    }
}
