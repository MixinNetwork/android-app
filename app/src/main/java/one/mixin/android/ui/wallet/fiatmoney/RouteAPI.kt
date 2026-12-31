package one.mixin.android.ui.wallet.fiatmoney

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import one.mixin.android.api.ClientErrorException
import one.mixin.android.api.DataErrorException
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.MixinResponseException
import one.mixin.android.api.ResponseError
import one.mixin.android.api.BotPublicKey
import one.mixin.android.api.response.UserSession
import one.mixin.android.util.ErrorHandler
import retrofit2.HttpException
import java.io.IOException

suspend fun <T, R> requestRouteAPI(
    invokeNetwork: suspend () -> MixinResponse<T>,
    successBlock: (suspend (MixinResponse<T>) -> R)? = null,
    failureBlock: (suspend (MixinResponse<T>) -> Boolean)? = null,
    exceptionBlock: (suspend (t: Throwable) -> Boolean)? = null,
    doAfterNetworkSuccess: (() -> Unit)? = null,
    defaultErrorHandle: (suspend (MixinResponse<T>) -> Unit) = {
        ErrorHandler.handleMixinError(it.errorCode, it.errorDescription)
    },
    defaultExceptionHandle: (suspend (t: Throwable) -> Unit) = {
        ErrorHandler.handleError(it)
    },
    endBlock: (() -> Unit)? = null,
    authErrorRetryCount: Int = 1,
    requestSession: suspend (List<String>) -> MixinResponse<List<UserSession>>,
    publicKey: BotPublicKey = BotPublicKey.route,
): R? {
    var failure: Throwable? = null
    try {
        var retries = authErrorRetryCount
        var force = false
        while (true) {
            var synchronized = false
            val response = try {
                publicKey.get(requestSession, force)
                synchronized = true
                invokeNetwork()
            } catch (t: CancellationException) {
                throw t
            } catch (t: MixinResponseException) {
                MixinResponse<T>(ResponseError(t.errorCode, t.errorCode, t.errorDescription))
            } catch (t: Throwable) {
                if (exceptionBlock?.invoke(t) != true) defaultExceptionHandle(t)
                return null
            }
            if (synchronized) doAfterNetworkSuccess?.invoke()
            if (response.isSuccess) return successBlock?.invoke(response)
            if (synchronized && response.errorCode == ErrorHandler.AUTHENTICATION && retries > 0) {
                retries--
                force = true
                continue
            }
            if (failureBlock?.invoke(response) != true) defaultErrorHandle(response)
            return null
        }
    } catch (t: Throwable) {
        failure = t
        throw t
    } finally {
        try {
            endBlock?.invoke()
        } catch (t: Throwable) {
            val original = failure
            if (original == null) throw t
            if (original !== t) original.addSuppressed(t)
        }
    }
}

private const val ROUTE_RETRY_INTERVAL_MS = 3_000L

internal suspend fun <T> retryTransientRouteError(
    intervalMillis: Long = ROUTE_RETRY_INTERVAL_MS,
    awaitVisible: suspend () -> Unit,
    onFirstFailure: (Throwable) -> Unit,
    request: suspend () -> T,
): T {
    var notified = false
    while (true) {
        try {
            return request()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientRouteError(e)) throw e
            currentCoroutineContext().ensureActive()
            if (!notified) {
                notified = true
                onFirstFailure(e)
            }
        }
        delay(intervalMillis)
        awaitVisible()
    }
}

internal fun isTransientRouteError(e: Throwable): Boolean =
    when (e) {
        is MixinResponseException -> isTransientRouteCode(e.errorCode)
        is HttpException -> isTransientRouteCode(e.code())
        is ClientErrorException -> isTransientRouteCode(e.code)
        is DataErrorException -> false
        else -> e is IOException
    }

private fun isTransientRouteCode(code: Int) = code == ErrorHandler.TOO_MANY_REQUEST || code in 500..599
