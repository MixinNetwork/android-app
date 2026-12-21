package one.mixin.android.tip.wc

import com.reown.android.internal.common.exception.GenericException
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WalletConnectV2InitTest {
    @Test
    fun coreSyncInitErrorReportsExceptionAndSkipsWalletKitAndDelegates() {
        val initFailure = IllegalArgumentException("Receive method must return ParameterizedType")
        val reported = mutableListOf<Pair<String, Throwable>>()
        var walletKitCalled = false
        var delegatesCalled = false
        var walletKitErrorCalled = false

        val result =
            initializeWalletConnectSdk(
                initCore = { onError -> onError(initFailure) },
                initWalletKit = { _, _ -> walletKitCalled = true },
                setDelegates = { delegatesCalled = true },
                onErrorReport = { msg, err -> reported += msg to err },
                onWalletKitError = { walletKitErrorCalled = true },
            )

        assertFalse(result.isInitialized)
        assertSame(initFailure, result.error)
        assertFalse(walletKitCalled)
        assertFalse(delegatesCalled)
        assertFalse(walletKitErrorCalled)
        assertEquals(1, reported.size)
        assertSame(initFailure, reported.single().second)
    }

    @Test
    fun coreThrownExceptionReportsAndSkipsWalletKit() {
        val thrown = IllegalStateException("KeyStore failure")
        val reported = mutableListOf<Throwable>()
        var walletKitCalled = false

        val result =
            initializeWalletConnectSdk(
                initCore = { throw thrown },
                initWalletKit = { _, _ -> walletKitCalled = true },
                setDelegates = { error("should not be called") },
                onErrorReport = { _, err -> reported += err },
                onWalletKitError = { error("should not be called") },
            )

        assertFalse(result.isInitialized)
        assertSame(thrown, result.error)
        assertFalse(walletKitCalled)
        assertEquals(listOf<Throwable>(thrown), reported)
    }

    @Test
    fun coreAsyncGenericNetworkErrorDoesNotPoisonSuccessfulInitialization() {
        val reported = mutableListOf<Throwable>()
        lateinit var capturedOnError: (Throwable) -> Unit
        var walletKitCalled = false
        var delegatesCalled = false

        val result =
            initializeWalletConnectSdk(
                initCore = { onError -> capturedOnError = onError },
                initWalletKit = { onSuccess, _ ->
                    walletKitCalled = true
                    onSuccess()
                },
                setDelegates = { delegatesCalled = true },
                onErrorReport = { _, err -> reported += err },
                onWalletKitError = { error("should not be called") },
            )

        capturedOnError(GenericException("Offline"))

        assertTrue(result.isInitialized)
        assertNull(result.error)
        assertTrue(walletKitCalled)
        assertTrue(delegatesCalled)
        assertTrue(reported.isEmpty())
    }

    @Test
    fun coreBackgroundThreadGenericErrorDuringSyncInitDoesNotAbortInit() {
        val reported = mutableListOf<Throwable>()
        var walletKitCalled = false
        var delegatesCalled = false

        val result =
            initializeWalletConnectSdk(
                initCore = { onError ->
                    val latch = CountDownLatch(1)
                    Thread {
                        onError(GenericException("Relay offline"))
                        latch.countDown()
                    }.start()
                    assertTrue(latch.await(5, TimeUnit.SECONDS))
                },
                initWalletKit = { onSuccess, _ ->
                    walletKitCalled = true
                    onSuccess()
                },
                setDelegates = { delegatesCalled = true },
                onErrorReport = { _, err -> reported += err },
                onWalletKitError = { error("should not be called") },
            )

        assertTrue(result.isInitialized)
        assertNull(result.error)
        assertTrue(walletKitCalled)
        assertTrue(delegatesCalled)
        assertTrue(reported.isEmpty())
    }

    @Test
    fun walletKitInitErrorSkipsDelegatesAndMarksUninitialized() {
        val walletFailure = IllegalStateException("No definition found for DatabaseConfig")
        val reported = mutableListOf<Throwable>()
        val published = mutableListOf<Throwable>()
        var delegatesCalled = false

        val result =
            initializeWalletConnectSdk(
                initCore = {},
                initWalletKit = { _, onError -> onError(walletFailure) },
                setDelegates = { delegatesCalled = true },
                onErrorReport = { _, err -> reported += err },
                onWalletKitError = { err -> published += err },
            )

        assertFalse(result.isInitialized)
        assertSame(walletFailure, result.error)
        assertFalse(delegatesCalled)
        assertEquals(listOf<Throwable>(walletFailure), reported)
        assertEquals(listOf<Throwable>(walletFailure), published)
    }

    @Test
    fun walletKitSucceedsAfterNonFatalPayErrorStillInitializesSignDelegates() {
        val payFailure = RuntimeException("Pay SDK failed")
        val reported = mutableListOf<Throwable>()
        var delegatesCalled = false

        val result =
            initializeWalletConnectSdk(
                initCore = {},
                initWalletKit = { onSuccess, onError ->
                    onError(payFailure)
                    onSuccess()
                },
                setDelegates = { delegatesCalled = true },
                onErrorReport = { _, err -> reported += err },
                onWalletKitError = {},
            )

        assertTrue(result.isInitialized)
        assertNull(result.error)
        assertTrue(delegatesCalled)
        assertEquals(listOf<Throwable>(payFailure), reported)
    }

    @Test
    fun setDelegatesFailureMarksUninitializedAndReports() {
        val delegateFailure = IllegalStateException("delegate error")
        val reported = mutableListOf<Throwable>()

        val result =
            initializeWalletConnectSdk(
                initCore = {},
                initWalletKit = { onSuccess, _ -> onSuccess() },
                setDelegates = { throw delegateFailure },
                onErrorReport = { _, err -> reported += err },
                onWalletKitError = {},
            )

        assertFalse(result.isInitialized)
        assertNotNull(result.error)
        assertSame(delegateFailure, result.error)
        assertEquals(listOf<Throwable>(delegateFailure), reported)
    }
}
