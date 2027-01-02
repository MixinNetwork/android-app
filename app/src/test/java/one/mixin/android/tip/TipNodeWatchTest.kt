package one.mixin.android.tip

import com.lambdapioneer.argon2kt.Argon2Kt
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import one.mixin.android.api.response.TipSigner
import one.mixin.android.api.service.AccountService
import one.mixin.android.api.service.TipNodeService
import one.mixin.android.api.service.TipService
import one.mixin.android.job.TipCounterSyncedLiveData
import one.mixin.android.tip.exception.TipNotAllWatcherSuccessException
import one.mixin.android.util.GsonHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class TipNodeWatchTest {
    private val watcher = byteArrayOf(1, 2, 3, 4)

    private fun createTipNode(
        responseProvider: (node: String, attempt: Int) -> Pair<Int, String>,
    ): Pair<TipNode, ConcurrentHashMap<String, AtomicInteger>> {
        val attempts = ConcurrentHashMap<String, AtomicInteger>()
        val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    val node = request.url.pathSegments.last()
                    val attempt = attempts.computeIfAbsent(node) { AtomicInteger(0) }.incrementAndGet()
                    val (code, body) = responseProvider(node, attempt)
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message(if (code in 200..299) "OK" else "Error")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()

        val service =
            Retrofit.Builder()
                .baseUrl("https://api.mixin.one/")
                .addConverterFactory(GsonConverterFactory.create(GsonHelper.customGson))
                .client(client)
                .build()
                .create(TipNodeService::class.java)

        return TipNode(service, TipConstants.tipConfig, GsonHelper.customGson) to attempts
    }

    private fun createTip(tipNode: TipNode): Tip {
        val identity = Mockito.mock(Identity::class.java)
        runBlocking {
            Mockito.`when`(identity.getWatcher()).thenReturn(watcher)
        }
        return Tip(
            ephemeral = Mockito.mock(Ephemeral::class.java),
            identity = identity,
            argon2Kt = Mockito.mock(Argon2Kt::class.java),
            tipService = Mockito.mock(TipService::class.java),
            accountService = Mockito.mock(AccountService::class.java),
            tipNode = tipNode,
            tipCounterSynced = TipCounterSyncedLiveData(),
        )
    }

    @Test
    fun malformedOrErrorResponsesRetryAndNeverFakeZeroCounter() = runBlocking {
        val invalidPayloads =
            listOf(
                "{}",
                """{"counter":null}""",
                """{"genesis":"g"}""",
                """{"data":{"counter":60}}""",
                """{"error":{"status":202,"code":500,"description":"internal error"}}""",
                """{"counter":0,"error":{"status":202,"code":500,"description":"internal error"}}""",
                """{"counter":-1}""",
            )

        for (payload in invalidPayloads) {
            val (tipNode, attempts) =
                createTipNode { node, _ ->
                    if (node == "mars") {
                        200 to payload
                    } else {
                        200 to """{"counter":60,"genesis":"g"}"""
                    }
                }
            val tip = createTip(tipNode)

            var notEqualCalled = false
            var inconsistencyCalled = false
            val result =
                tip.checkCounter(
                    tipCounter = 60,
                    onNodeCounterNotEqualServer = { _, _ -> notEqualCalled = true },
                    onNodeCounterInconsistency = { _, _ -> inconsistencyCalled = true },
                )

            assertTrue("Expected failure for payload: $payload", result.isFailure)
            assertTrue(
                "Expected TipNotAllWatcherSuccessException for payload: $payload",
                result.exceptionOrNull() is TipNotAllWatcherSuccessException,
            )
            assertFalse("Must not trigger server mismatch for payload: $payload", notEqualCalled)
            assertFalse("Must not trigger inconsistency/change for payload: $payload", inconsistencyCalled)
            assertEquals("Expected 3 retries for mars on payload: $payload", 3, attempts["mars"]?.get())
        }
    }

    @Test
    fun error429InBodyStopsRetryingAndRecordsErrorInfo() = runBlocking {
        val (tipNode, attempts) =
            createTipNode { node, _ ->
                if (node == "mars") {
                    200 to """{"counter":0,"error":{"status":202,"code":429,"description":"too many requests"}}"""
                } else {
                    200 to """{"counter":60,"genesis":"g"}"""
                }
            }

        val (counters, failedInfo) = tipNode.watch(watcher)

        assertEquals(6, counters.size)
        assertTrue(counters.none { it.tipSigner.index == 3 })
        assertEquals(1, attempts["mars"]?.get())
        assertTrue(failedInfo.contains("[3, 429]"))
    }

    @Test
    fun transientMissingCounterRecoversOnRetry() = runBlocking {
        val (tipNode, attempts) =
            createTipNode { node, attempt ->
                if (node == "mars" && attempt < 3) {
                    200 to if (attempt == 1) "{}" else """{"counter":null}"""
                } else {
                    200 to """{"counter":60,"genesis":"g"}"""
                }
            }
        val tip = createTip(tipNode)

        var notEqualCalled = false
        var inconsistencyCalled = false
        val result =
            tip.checkCounter(
                tipCounter = 60,
                onNodeCounterNotEqualServer = { _, _ -> notEqualCalled = true },
                onNodeCounterInconsistency = { _, _ -> inconsistencyCalled = true },
            )

        assertTrue(result.isSuccess)
        assertFalse(notEqualCalled)
        assertFalse(inconsistencyCalled)
        assertEquals(3, attempts["mars"]?.get())
    }

    @Test
    fun explicitZeroAndNormalCountersArePreserved() = runBlocking {
        val (zeroTipNode, zeroAttempts) =
            createTipNode { _, _ -> 200 to """{"counter":0,"genesis":""}""" }
        val zeroTip = createTip(zeroTipNode)

        var zeroMismatch = false
        var zeroInconsistency = false
        val zeroResult =
            zeroTip.checkCounter(
                tipCounter = 0,
                onNodeCounterNotEqualServer = { _, _ -> zeroMismatch = true },
                onNodeCounterInconsistency = { _, _ -> zeroInconsistency = true },
            )

        assertTrue(zeroResult.isSuccess)
        assertFalse(zeroMismatch)
        assertFalse(zeroInconsistency)
        assertEquals(1, zeroAttempts["mars"]?.get())

        val (normalTipNode, normalAttempts) =
            createTipNode { _, _ -> 200 to """{"counter":60,"genesis":"g"}""" }
        val normalTip = createTip(normalTipNode)

        var normalMismatch = false
        var normalInconsistency = false
        val normalResult =
            normalTip.checkCounter(
                tipCounter = 60,
                onNodeCounterNotEqualServer = { _, _ -> normalMismatch = true },
                onNodeCounterInconsistency = { _, _ -> normalInconsistency = true },
            )

        assertTrue(normalResult.isSuccess)
        assertFalse(normalMismatch)
        assertFalse(normalInconsistency)
        assertEquals(1, normalAttempts["mars"]?.get())
    }

    @Test
    fun genuineCounterInconsistencyStillTriggersRecovery() = runBlocking {
        val (tipNode, attempts) =
            createTipNode { node, _ ->
                if (node == "mars") {
                    200 to """{"counter":0,"genesis":"g"}"""
                } else {
                    200 to """{"counter":60,"genesis":"g"}"""
                }
            }
        val tip = createTip(tipNode)

        var reportedMaxCounter = -1
        var reportedFailedSigners: List<TipSigner>? = null
        val result =
            tip.checkCounter(
                tipCounter = 60,
                onNodeCounterNotEqualServer = { _, _ -> },
                onNodeCounterInconsistency = { maxCounter, failedSigners ->
                    reportedMaxCounter = maxCounter
                    reportedFailedSigners = failedSigners
                },
            )

        assertTrue(result.isSuccess)
        assertEquals(60, reportedMaxCounter)
        assertEquals(listOf(3), reportedFailedSigners?.map { it.index })
        assertEquals(1, attempts["mars"]?.get())
    }

    @Test
    fun singleNode61AgainstSixNodes60SelectsSixLaggingNodesForRecovery() = runBlocking {
        val (tipNode, attempts) =
            createTipNode { node, _ ->
                if (node == "mars") {
                    200 to """{"counter":61,"genesis":"g"}"""
                } else {
                    200 to """{"counter":60,"genesis":"g"}"""
                }
            }
        val tip = createTip(tipNode)

        var notEqualCalled = false
        var reportedMaxCounter = -1
        var reportedFailedSigners: List<TipSigner>? = null
        val result =
            tip.checkCounter(
                tipCounter = 60,
                onNodeCounterNotEqualServer = { _, _ -> notEqualCalled = true },
                onNodeCounterInconsistency = { maxCounter, failedSigners ->
                    reportedMaxCounter = maxCounter
                    reportedFailedSigners = failedSigners
                },
            )

        assertTrue(result.isSuccess)
        assertFalse(notEqualCalled)
        assertEquals(61, reportedMaxCounter)
        assertEquals(listOf(0, 1, 2, 4, 5, 6), reportedFailedSigners?.map { it.index }?.sorted())
        assertEquals(1, attempts["mars"]?.get())
    }

    @Test
    fun allSevenNodesAndAccountAt61DoesNotTriggerRecovery() = runBlocking {
        val (tipNode, attempts) =
            createTipNode { _, _ -> 200 to """{"counter":61,"genesis":"g"}""" }
        val tip = createTip(tipNode)

        var notEqualCalled = false
        var inconsistencyCalled = false
        val result =
            tip.checkCounter(
                tipCounter = 61,
                onNodeCounterNotEqualServer = { _, _ -> notEqualCalled = true },
                onNodeCounterInconsistency = { _, _ -> inconsistencyCalled = true },
            )

        assertTrue(result.isSuccess)
        assertFalse(notEqualCalled)
        assertFalse(inconsistencyCalled)
        assertEquals(1, attempts["mars"]?.get())
    }
}
