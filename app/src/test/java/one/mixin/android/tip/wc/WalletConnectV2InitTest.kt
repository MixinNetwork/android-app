package one.mixin.android.tip.wc

import com.reown.android.internal.common.exception.GenericException
import one.mixin.android.tip.wc.internal.WalletConnectException
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WalletConnectV2InitTest {
    @Test
    fun initSucceedsWhenCoreWalletKitAndDelegatesSucceed() {
        val reported = mutableListOf<Throwable>()
        var walletKitCalled = false
        var delegatesCalled = false

        val result =
            initWalletConnectSdk(
                initCore = {},
                initWalletKit = { onSuccess, _ ->
                    walletKitCalled = true
                    onSuccess()
                },
                setDelegates = { delegatesCalled = true },
                onReportError = { _, err -> reported += err },
                onWalletKitError = { error("should not be called") },
            )

        assertTrue(result.isInitialized)
        assertNull(result.error)
        assertTrue(walletKitCalled)
        assertTrue(delegatesCalled)
        assertTrue(reported.isEmpty())
    }

    @Test
    fun coreSyncThrowableDoesNotEscapeAndSkipsWalletKitAndDelegates() {
        val failure = NoClassDefFoundError("missing core class")
        val reported = mutableListOf<Throwable>()
        var walletKitCalled = false
        var delegatesCalled = false

        val result =
            initWalletConnectSdk(
                initCore = { throw failure },
                initWalletKit = { _, _ -> walletKitCalled = true },
                setDelegates = { delegatesCalled = true },
                onReportError = { _, err -> reported += err },
                onWalletKitError = { error("should not be called") },
            )

        assertFalse(result.isInitialized)
        assertSame(failure, result.error)
        assertFalse(walletKitCalled)
        assertFalse(delegatesCalled)
        assertEquals(listOf<Throwable>(failure), reported)
    }

    @Test
    fun coreSyncOnErrorMarksUninitializedAndSkipsWalletKitAndDelegates() {
        val failure = IllegalStateException("core db init failed")
        val reported = mutableListOf<Throwable>()
        var walletKitCalled = false
        var delegatesCalled = false

        val result =
            initWalletConnectSdk(
                initCore = { onError -> onError(failure) },
                initWalletKit = { _, _ -> walletKitCalled = true },
                setDelegates = { delegatesCalled = true },
                onReportError = { _, err -> reported += err },
                onWalletKitError = { error("should not be called") },
            )

        assertFalse(result.isInitialized)
        assertSame(failure, result.error)
        assertFalse(walletKitCalled)
        assertFalse(delegatesCalled)
        assertEquals(listOf<Throwable>(failure), reported)
    }

    @Test
    fun coreGenericExceptionIsIgnoredAndInitContinues() {
        val reported = mutableListOf<Throwable>()
        var walletKitCalled = false
        var delegatesCalled = false

        val result =
            initWalletConnectSdk(
                initCore = { onError -> onError(GenericException("Offline")) },
                initWalletKit = { onSuccess, _ ->
                    walletKitCalled = true
                    onSuccess()
                },
                setDelegates = { delegatesCalled = true },
                onReportError = { _, err -> reported += err },
                onWalletKitError = { error("should not be called") },
            )

        assertTrue(result.isInitialized)
        assertNull(result.error)
        assertTrue(walletKitCalled)
        assertTrue(delegatesCalled)
        assertTrue(reported.isEmpty())
    }

    @Test
    fun walletKitSyncThrowableDoesNotEscapeAndDisablesWalletConnect() {
        val failure = LinkageError("WalletKit reflection failure")
        val reported = mutableListOf<Throwable>()
        var delegatesCalled = false

        val result =
            initWalletConnectSdk(
                initCore = {},
                initWalletKit = { _, _ -> throw failure },
                setDelegates = { delegatesCalled = true },
                onReportError = { _, err -> reported += err },
                onWalletKitError = { error("should not be called") },
            )

        assertFalse(result.isInitialized)
        assertSame(failure, result.error)
        assertFalse(delegatesCalled)
        assertEquals(listOf<Throwable>(failure), reported)
    }

    @Test
    fun walletKitOnErrorCallbackMarksUninitializedAndSkipsDelegates() {
        val failure = IllegalStateException("SignClient DB failed")
        val reported = mutableListOf<Throwable>()
        val walletKitErrors = mutableListOf<Throwable>()
        var delegatesCalled = false

        val result =
            initWalletConnectSdk(
                initCore = {},
                initWalletKit = { _, onError -> onError(failure) },
                setDelegates = { delegatesCalled = true },
                onReportError = { _, err -> reported += err },
                onWalletKitError = { err -> walletKitErrors += err },
            )

        assertFalse(result.isInitialized)
        assertSame(failure, result.error)
        assertFalse(delegatesCalled)
        assertEquals(listOf<Throwable>(failure), reported)
        assertEquals(listOf<Throwable>(failure), walletKitErrors)
    }

    @Test
    fun walletKitAsyncOnErrorAfterInitNotifiesAsyncHandler() {
        val failure = IllegalStateException("delayed walletkit failure")
        val reported = mutableListOf<Throwable>()
        val walletKitErrors = mutableListOf<Throwable>()
        val asyncErrors = mutableListOf<Throwable>()
        lateinit var capturedOnError: (Throwable) -> Unit

        val result =
            initWalletConnectSdk(
                initCore = {},
                initWalletKit = { onSuccess, onError ->
                    capturedOnError = onError
                    onSuccess()
                },
                setDelegates = {},
                onReportError = { _, err -> reported += err },
                onWalletKitError = { err -> walletKitErrors += err },
                onAsyncWalletKitError = { err -> asyncErrors += err },
            )

        assertTrue(result.isInitialized)
        capturedOnError(failure)
        assertEquals(listOf<Throwable>(failure), reported)
        assertEquals(listOf<Throwable>(failure), walletKitErrors)
        assertEquals(listOf<Throwable>(failure), asyncErrors)
    }

    @Test
    fun setDelegatesThrowableDoesNotEscapeAndMarksUninitialized() {
        val failure = IllegalStateException("SignClient needs to be initialized first")
        val reported = mutableListOf<Throwable>()

        val result =
            initWalletConnectSdk(
                initCore = {},
                initWalletKit = { onSuccess, _ -> onSuccess() },
                setDelegates = { throw failure },
                onReportError = { _, err -> reported += err },
                onWalletKitError = { error("should not be called") },
            )

        assertFalse(result.isInitialized)
        assertSame(failure, result.error)
        assertEquals(listOf<Throwable>(failure), reported)
    }

    @Test
    fun pairWhenWalletKitInitFailedSkipsPairAndPublishesWcError() {
        val initFailure = IllegalStateException("WalletKit init failed")
        val initResult =
            initWalletConnectSdk(
                initCore = {},
                initWalletKit = { _, onError -> onError(initFailure) },
                setDelegates = {},
                onReportError = { _, _ -> },
                onWalletKitError = {},
            )

        var connectPublished = false
        var pairCalled = false
        val reported = mutableListOf<Throwable>()
        val publishedErrors = mutableListOf<WalletConnectException>()

        pairWithGuard(
            uri = "wc:test@2?relay-protocol=irn&symKey=abc",
            isInitialized = initResult.isInitialized,
            initError = initResult.error,
            onConnectEvent = { connectPublished = true },
            doPair = { _, _ -> pairCalled = true },
            onReportError = { _, err -> reported += err },
            onPairError = { err -> publishedErrors += err },
        )

        assertFalse(connectPublished)
        assertFalse(pairCalled)
        assertEquals(1, reported.size)
        assertEquals(1, publishedErrors.size)
        assertTrue(publishedErrors.single().message!!.contains("WalletKit init failed"))
    }

    @Test
    fun pairSyncIllegalStateExceptionConvertsToWcErrorWithoutThrowing() {
        val uri = "wc:test@2?relay-protocol=irn&symKey=abc"
        val pairFailure = IllegalStateException("SignClient not initialized")
        var connectPublished = false
        val reported = mutableListOf<Throwable>()
        val publishedErrors = mutableListOf<WalletConnectException>()

        pairWithGuard(
            uri = uri,
            isInitialized = true,
            initError = null,
            onConnectEvent = { connectPublished = true },
            doPair = { _, _ -> throw pairFailure },
            onReportError = { _, err -> reported += err },
            onPairError = { err -> publishedErrors += err },
        )

        assertTrue(connectPublished)
        assertEquals(listOf<Throwable>(pairFailure), reported)
        assertEquals(1, publishedErrors.size)
        val message = publishedErrors.single().message
        assertNotNull(message)
        assertTrue(message.contains("SignClient not initialized"))
        assertTrue(message.contains(uri))
    }

    @Test
    fun pairCallbackErrorPublishesWcError() {
        val uri = "wc:test@2?relay-protocol=irn&symKey=abc"
        val callbackError = RuntimeException("pairing expired")
        var connectPublished = false
        val publishedErrors = mutableListOf<WalletConnectException>()

        pairWithGuard(
            uri = uri,
            isInitialized = true,
            initError = null,
            onConnectEvent = { connectPublished = true },
            doPair = { _, onError -> onError(callbackError) },
            onReportError = { _, _ -> error("should not report callback error") },
            onPairError = { err -> publishedErrors += err },
        )

        assertTrue(connectPublished)
        assertEquals(1, publishedErrors.size)
        val message = publishedErrors.single().message
        assertNotNull(message)
        assertTrue(message.contains("pairing expired"))
        assertTrue(message.contains(uri))
    }

    @Test
    fun pairSuccessPublishesConnectEventAndNoErrors() {
        var connectPublished = false
        var pairSucceeded = false
        val publishedErrors = mutableListOf<WalletConnectException>()

        pairWithGuard(
            uri = "wc:test@2?relay-protocol=irn&symKey=abc",
            isInitialized = true,
            initError = null,
            onConnectEvent = { connectPublished = true },
            doPair = { onSuccess, _ ->
                onSuccess()
                pairSucceeded = true
            },
            onReportError = { _, _ -> error("should not report error") },
            onPairError = { err -> publishedErrors += err },
        )

        assertTrue(connectPublished)
        assertTrue(pairSucceeded)
        assertTrue(publishedErrors.isEmpty())
    }
}
