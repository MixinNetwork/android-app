package one.mixin.android.ui.nsh

import android.app.Application
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Firebase Performance instruments the app's OkHttp calls, and needs Android's classes.
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
class NetworkHostTest {
    private val server = MockWebServer()
    private val client = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
    private val events = LinkedBlockingQueue<Map<String, Any?>>()
    private val sockets = HostSockets(client) { events.put(it) }

    @get:Rule
    val timeout: Timeout = Timeout.seconds(20)

    @Before
    fun start() = server.start()

    @After
    fun stop() {
        sockets.closeAll()
        server.close()
    }

    private fun nextEvent() = events.poll(5, TimeUnit.SECONDS)

    /** A server that greets, echoes and closes when told to. */
    private fun enqueueSocket() =
        server.enqueue(
            MockResponse.Builder().webSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send("hello")
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text == "bye") webSocket.close(1001, "leaving") else webSocket.send("echo $text")
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(code, null)
                    }
                },
            ).build(),
        )

    @Test
    fun onlyHyperliquidsOwnEndpointsAreReached() {
        assertEquals("/info", hyperliquidUrl("https://api.hyperliquid.xyz/info", "/info", "/exchange").encodedPath)
        assertEquals("/ws", hyperliquidUrl("wss://api.hyperliquid-testnet.xyz/ws", "/ws").encodedPath)
        for (url in listOf(
            "http://api.hyperliquid.xyz/info",
            "https://api.hyperliquid.xyz:8443/info",
            "https://api.hyperliquid.xyz.example.com/info",
            "https://api.hyperliquid.xyz@example.com/info",
            "https://user@api.hyperliquid.xyz/info",
            "https://api.hyperliquid.xyz/info?a=1",
            "https://api.hyperliquid.xyz/ws",
            "https://api.hyperliquid.xyz/info/../other",
            "info",
        )) {
            assertThrows(url, IllegalArgumentException::class.java) { hyperliquidUrl(url, "/info", "/exchange") }
        }
    }

    @Test
    fun postsJsonAndAnswersWithAnyStatus() = runBlocking {
        server.enqueue(MockResponse(code = 429, body = "slow down"))
        val answer = client.postJson(server.url("/info"), """{"type":"meta"}""", 5000)
        assertEquals(mapOf("status" to 429, "body" to "slow down"), answer)
        val request = server.takeRequest()
        assertEquals("application/json", request.headers["Content-Type"])
        assertEquals("""{"type":"meta"}""", request.body?.utf8())
    }

    @Test
    fun aRequestWhoseConnectionBreaksFailsWithoutASecondTry() {
        server.enqueue(MockResponse(body = "{}"))
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.ShutdownConnection).build())
        server.enqueue(MockResponse(body = "{}"))
        runBlocking { client.postJson(server.url("/exchange"), "{}", 5000) }
        assertThrows(HostFailure::class.java) {
            runBlocking { client.postJson(server.url("/exchange"), "{}", 5000) }
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun aSlowAnswerTimesOut() {
        server.enqueue(MockResponse.Builder().headersDelay(5, TimeUnit.SECONDS).build())
        val error = assertThrows(HostFailure::class.java) {
            runBlocking { client.postJson(server.url("/info"), "{}", 200) }
        }
        assertEquals("InterruptedIOException", error.code)
    }

    @Test
    fun aSocketReportsItsLifeInOrder() {
        enqueueSocket()
        sockets.open(1, server.url("/ws"))
        assertEquals(mapOf("id" to 1L, "type" to "open", "data" to null), nextEvent())
        assertEquals(mapOf("id" to 1L, "type" to "message", "data" to "hello"), nextEvent())
        sockets.send(1, "a")
        assertEquals("echo a", nextEvent()?.get("data"))
        sockets.send(1, "bye")
        assertEquals(mapOf("id" to 1L, "type" to "close", "data" to "1001 leaving"), nextEvent())
        assertNull(events.poll(200, TimeUnit.MILLISECONDS))
    }

    @Test
    fun aClosedSocketReportsNothing() {
        enqueueSocket()
        sockets.open(1, server.url("/ws"))
        sockets.close(1)
        assertNull(events.poll(500, TimeUnit.MILLISECONDS)?.takeIf { it["type"] == "close" })
        sockets.send(1, "a")
        assertNull(events.poll(200, TimeUnit.MILLISECONDS)?.takeIf { it["data"] == "echo a" })
    }

    @Test
    fun aReusedIdOnlyReportsTheNewSocket() {
        enqueueSocket()
        enqueueSocket()
        sockets.open(1, server.url("/ws"))
        repeat(2) { nextEvent() }
        sockets.open(1, server.url("/ws"))
        assertEquals("open", nextEvent()?.get("type"))
        assertEquals("hello", nextEvent()?.get("data"))
        assertNull(events.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun aFailedConnectionCloses() {
        server.enqueue(MockResponse(code = 503))
        sockets.open(7, server.url("/ws"))
        assertEquals(mapOf("id" to 7L, "type" to "close", "data" to "ProtocolException"), nextEvent())
    }
}
