package one.mixin.android.ui.nsh

import com.longbridge.nsh.NshView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.json.JSONObject
import timber.log.Timber

internal class HostFailure(val code: String) : Exception(code)
internal fun fail(code: String): Nothing = throw HostFailure(code)

internal inline fun <reified T> decodeRequest(data: Any?): T {
    require(data is Map<*, *>)
    return Json.decodeFromString<T>(JSONObject(data).toString())
}

internal inline fun <reified T> NshView.handleRequest(
    name: String,
    scope: CoroutineScope,
    crossinline action: suspend (T) -> Any?,
) {
    handle(name) { data, reply ->
        scope.launch {
            try {
                reply.resolve(action(decodeRequest<T>(data)))
            } catch (e: CancellationException) {
                reply.reject("CANCELLED")
                throw e
            } catch (e: HostFailure) {
                reply.reject(e.code)
            } catch (e: Exception) {
                Timber.w("NSH %s failed (%s)", name, e.javaClass.simpleName)
                reply.reject(if (e is IllegalArgumentException) "INVALID_REQUEST" else "HOST_ERROR")
            }
        }
    }
}
