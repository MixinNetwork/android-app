package one.mixin.android.ui.nsh

import com.longbridge.nsh.NshView
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.plus
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.dnsoverhttps.DnsOverHttps
import one.mixin.android.net.CustomDns
import one.mixin.android.net.SequentialDns

@Serializable
private class PostRequest(val url: String, val body: String, val timeout: Long)

@Serializable
private class OpenSocket(val id: Long, val url: String)

@Serializable
private class SocketText(val id: Long, val text: String)

@Serializable
private class SocketId(val id: Long)

/**
 * Sends the module's Hyperliquid requests with the app's DNS servers. The runtime's own requests go through
 * HttpURLConnection and a Rust WebSocket, which only use the system's.
 */
internal class NetworkHost(
    page: NshView,
    scope: CoroutineScope,
) {
    private val sockets = HostSockets(client) { event -> page.send("mixin.socket", event) }

    init {
        // DNS over HTTPS reads OkHttp's public suffix list from its assets, which needs the context its startup
        // initializer would give it; the app removes androidx.startup's defaults.
        OkHttp.initialize(page.context.applicationContext)
        // Off the main thread: an answer can be hundreds of kilobytes of JSON.
        val background = scope + Dispatchers.Default
        page.handleRequest<PostRequest>("mixin.network.post", background) { request ->
            val url = hyperliquidUrl(request.url, "/info", "/exchange")
            client.postJson(url, request.body, request.timeout)
        }
        // Handled in place, not in a coroutine: a close must not overtake its open, nor one message another.
        page.handle("mixin.socket.open") { data, reply ->
            try {
                val request = decodeRequest<OpenSocket>(data)
                sockets.open(request.id, hyperliquidUrl(request.url, "/ws"))
                reply.resolve(null)
            } catch (_: IllegalArgumentException) {
                reply.reject("INVALID_REQUEST")
            }
        }
        page.handle("mixin.socket.send") { data, _ ->
            runCatching { decodeRequest<SocketText>(data) }.onSuccess { sockets.send(it.id, it.text) }
        }
        page.handle("mixin.socket.close") { data, _ ->
            runCatching { decodeRequest<SocketId>(data) }.onSuccess { sockets.close(it.id) }
        }
    }

    fun close() = sockets.closeAll()

    companion object {
        /**
         * DNS over HTTPS (Cloudflare, then Google), then plain DNS to the same servers, then the system's. Some
         * networks answer nothing for Hyperliquid's hosts and intercept plain DNS on port 53, the public servers'
         * included; a lookup over HTTPS gets past both. Others block those servers' HTTPS but not their port 53.
         */
        private val dns by lazy {
            // Its own client, with a short timeout: a blocked server must not use up a request's 15 seconds.
            val bootstrap = OkHttpClient.Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .callTimeout(3, TimeUnit.SECONDS)
                .build()
            SequentialDns(
                dnsOverHttps(bootstrap, "https://cloudflare-dns.com/dns-query", "1.1.1.1", "1.0.0.1"),
                dnsOverHttps(bootstrap, "https://dns.google/dns-query", "8.8.8.8", "8.8.4.4"),
                CustomDns("8.8.8.8", 2),
                CustomDns("1.1.1.1", 2),
                Dns.SYSTEM,
            )
        }

        /** [url]'s server, reached at [ips] so that finding it needs no lookup of its own. */
        private fun dnsOverHttps(client: OkHttpClient, url: String, vararg ips: String): Dns =
            DnsOverHttps.Builder()
                .client(client)
                .url(url.toHttpUrl())
                .bootstrapDnsHosts(ips.map { InetAddress.getByName(it) })
                .build()

        private val client by lazy {
            OkHttpClient.Builder()
                .dns(dns)
                .connectTimeout(10, TimeUnit.SECONDS)
                // An order whose connection broke may have been accepted: the module asks what became of it instead.
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                // The module loads every exchange's quotes at once.
                .dispatcher(Dispatcher().apply { maxRequestsPerHost = 32 })
                .build()
        }
    }
}

private val hyperliquidHosts = setOf("api.hyperliquid.xyz", "api.hyperliquid-testnet.xyz")

/** [url] when it is one of [paths] of Hyperliquid's API; fails for any other. */
internal fun hyperliquidUrl(url: String, vararg paths: String): HttpUrl {
    val parsed = Request.Builder().url(url).build().url
    require(
        parsed.isHttps && parsed.port == 443 && parsed.host in hyperliquidHosts && parsed.encodedPath in paths &&
            parsed.query == null && parsed.username.isEmpty() && parsed.password.isEmpty(),
    )
    return parsed
}

private val json = "application/json".toMediaType()

/** Answers with any status; fails with the exception's name, which the module logs, when there is no answer. */
internal suspend fun OkHttpClient.postJson(url: HttpUrl, body: String, timeoutMillis: Long): Map<String, Any> {
    require(timeoutMillis > 0)
    val call = newCall(Request.Builder().url(url).post(body.toByteArray().toRequestBody(json)).build())
    call.timeout().timeout(timeoutMillis, TimeUnit.MILLISECONDS)
    return try {
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                    override fun onResponse(call: Call, response: Response) {
                        // Whatever goes wrong here must reach the caller: OkHttp reports nothing after this callback.
                        continuation.resumeWith(
                            runCatching { response.use { mapOf("status" to it.code, "body" to it.body.string()) } },
                        )
                    }
                },
            )
        }
    } catch (e: IOException) {
        fail(e.javaClass.simpleName)
    }
}

/** The module's WebSockets by the ids it gives them. A socket it closed or replaced reports nothing more. */
internal class HostSockets(
    private val client: OkHttpClient,
    private val send: (Map<String, Any?>) -> Unit,
) {
    private val sockets = ConcurrentHashMap<Long, WebSocket>()

    @Volatile
    private var closed = false

    fun open(id: Long, url: HttpUrl) {
        // Events wait for the socket to be registered.
        val listener = Listener(id)
        synchronized(listener) {
            val socket = client.newWebSocket(Request.Builder().url(url).build(), listener)
            sockets.put(id, socket)?.cancel()
            if (closed) close(id)
        }
    }

    fun send(id: Long, text: String) {
        sockets[id]?.send(text)
    }

    fun close(id: Long) {
        val socket = sockets.remove(id) ?: return
        // Cancel a socket that is still connecting; close is ignored there.
        if (!socket.close(1000, null)) socket.cancel()
    }

    fun closeAll() {
        closed = true
        sockets.keys.forEach { id -> sockets.remove(id)?.cancel() }
    }

    private inner class Listener(private val id: Long) : WebSocketListener() {
        private fun report(socket: WebSocket, type: String, data: String? = null) = synchronized(this) {
            val current = if (type == "close") sockets.remove(id, socket) else sockets[id] === socket
            if (current) send(mapOf("id" to id, "type" to type, "data" to data))
        }

        override fun onOpen(webSocket: WebSocket, response: Response) = report(webSocket, "open")

        override fun onMessage(webSocket: WebSocket, text: String) = report(webSocket, "message", text)

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            report(webSocket, "close", "$code $reason".trim())
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            report(webSocket, "close", t.javaClass.simpleName)
    }
}
