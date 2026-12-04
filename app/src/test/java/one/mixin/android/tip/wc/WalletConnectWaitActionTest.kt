package one.mixin.android.tip.wc

import one.mixin.android.tip.wc.internal.WalletConnectException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.concurrent.thread

class WalletConnectWaitActionTest {
    @Test
    fun anAsyncSuccessCompletesWithoutError() {
        waitActionCheckError(timeoutSeconds = 5) { latch, _ ->
            thread { latch.countDown() }
        }
    }

    @Test
    fun anAsyncErrorIsThrownAfterTheCallbackFires() {
        val error = assertThrows(WalletConnectException::class.java) {
            waitActionCheckError(timeoutSeconds = 5) { _, fail ->
                thread {
                    Thread.sleep(50)
                    fail("approve failed")
                }
            }
        }
        assertEquals("approve failed", error.message)
    }

    @Test
    fun noCallbackBeforeTheTimeoutIsAnError() {
        val error = assertThrows(WalletConnectException::class.java) {
            waitActionCheckError(timeoutSeconds = 1) { _, _ -> }
        }
        assertEquals("WalletConnect request timed out", error.message)
    }
}
