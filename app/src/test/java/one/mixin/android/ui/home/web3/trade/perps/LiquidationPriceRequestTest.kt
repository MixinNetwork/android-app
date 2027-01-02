package one.mixin.android.ui.home.web3.trade.perps

import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import one.mixin.android.api.ClientErrorException
import one.mixin.android.api.DataErrorException
import one.mixin.android.api.NetworkException
import one.mixin.android.api.ServerErrorException
import one.mixin.android.api.service.RouteService
import one.mixin.android.util.ErrorHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException
import java.math.BigDecimal
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ExecutionException

class LiquidationPriceRequestTest {
    @Test
    fun maximumMarginReductionUsesServerLimitAndDistinguishesZeroBusinessAndNetworkErrors() = runBlocking {
        val margin = BigDecimal("19.44")
        suspend fun maximum(result: LiquidationPriceResult) =
            requestMaximumMarginReduction(margin, retryDelayMillis = 0L) { result }

        assertEquals(
            MaximumMarginReductionResult.Available(BigDecimal("0.13")),
            maximum(LiquidationPriceResult.MarginExceeded(BigDecimal("0.13"))),
        )
        assertEquals(
            MaximumMarginReductionResult.Available(BigDecimal("0.12999999")),
            maximum(LiquidationPriceResult.MarginExceeded(BigDecimal("0.129999999"))),
        )
        assertEquals(
            MaximumMarginReductionResult.Available(BigDecimal.ZERO),
            maximum(LiquidationPriceResult.MarginExceeded(BigDecimal.ZERO)),
        )
        assertEquals(
            MaximumMarginReductionResult.Available(BigDecimal.ZERO),
            maximum(LiquidationPriceResult.MarginExceeded(BigDecimal("0.000000001"))),
        )
        assertEquals(
            MaximumMarginReductionResult.Available(BigDecimal.ZERO),
            maximum(LiquidationPriceResult.MarginExceeded(BigDecimal("-1"))),
        )
        assertEquals(
            MaximumMarginReductionResult.Available(BigDecimal.ZERO),
            requestMaximumMarginReduction(BigDecimal.ZERO, retryDelayMillis = 0L) {
                error("should not request when position margin is zero")
            },
        )
        assertEquals(
            MaximumMarginReductionResult.Available(margin),
            maximum(LiquidationPriceResult.MarginExceeded(BigDecimal("20"))),
        )
        assertEquals(
            MaximumMarginReductionResult.Available(margin),
            maximum(LiquidationPriceResult.Success("100")),
        )
        assertEquals(
            MaximumMarginReductionResult.Failure("error 10653", retryable = false),
            maximum(LiquidationPriceResult.MarginExceeded(null, "error 10653")),
        )
        assertEquals(
            MaximumMarginReductionResult.Failure(null, retryable = false),
            maximum(LiquidationPriceResult.LimitExceeded(LiquidationPriceLimit("10", 5))),
        )
        assertEquals(
            MaximumMarginReductionResult.Failure("Position is closed", retryable = false),
            maximum(LiquidationPriceResult.Failure("Position is closed", retryable = false)),
        )
        assertEquals(
            MaximumMarginReductionResult.Failure("network error", retryable = true),
            maximum(LiquidationPriceResult.Failure("network error", retryable = true)),
        )

        var retryAttempts = 0
        assertEquals(
            MaximumMarginReductionResult.Failure(null, retryable = true),
            requestMaximumMarginReduction(margin, retryDelayMillis = 0L, maxRetryAttempts = 3) {
                retryAttempts += 1
                LiquidationPriceResult.Retry
            },
        )
        assertEquals(3, retryAttempts)
    }

    @Test
    fun retryableErrorClassificationAllowsOnlyTransientNetworkAndServerErrors() {
        assertTrue(isRetryableLiquidationError(IOException("reset")))
        assertTrue(isRetryableLiquidationError(UnknownHostException("offline")))
        assertTrue(isRetryableLiquidationError(SocketTimeoutException("timeout")))
        assertTrue(isRetryableLiquidationError(NetworkException()))
        assertTrue(isRetryableLiquidationError(ServerErrorException(503)))
        assertTrue(isRetryableLiquidationError(ExecutionException(IOException("cronet"))))
        assertTrue(
            isRetryableLiquidationError(
                HttpException(retrofit2.Response.error<Unit>(502, "bad gateway".toResponseBody())),
            ),
        )

        assertFalse(isRetryableLiquidationError(ClientErrorException(400)))
        assertFalse(isRetryableLiquidationError(DataErrorException()))
        assertFalse(isRetryableLiquidationError(IllegalStateException("unexpected")))
        assertFalse(isRetryableLiquidationError(ExecutionException(DataErrorException())))
        assertFalse(
            isRetryableLiquidationError(
                HttpException(retrofit2.Response.error<Unit>(400, "bad request".toResponseBody())),
            ),
        )
    }

    @Test
    fun refreshShowsLoadingOnlyUntilItHasAPrice() = runBlocking {
        val state = LiquidationPriceState()
        val initialPrice = CompletableDeferred<String?>()
        val initialRequest = launch(start = CoroutineStart.UNDISPATCHED) {
            state.refresh { initialPrice.await() }
        }
        assertTrue(state.isLoading)
        assertNull(state.price)
        initialPrice.complete("123.45")
        initialRequest.join()
        assertFalse(state.isLoading)
        assertEquals("123.45", state.price)

        val updatedPrice = CompletableDeferred<String?>()
        val refresh = launch(start = CoroutineStart.UNDISPATCHED) {
            state.refresh { updatedPrice.await() }
        }
        assertFalse(state.isLoading)
        assertEquals("123.45", state.price)
        updatedPrice.complete("124.56")
        refresh.join()
        assertFalse(state.isLoading)
        assertEquals("124.56", state.price)

        state.refresh { null }
        assertNull(state.price)
        val retry = launch(start = CoroutineStart.UNDISPATCHED) {
            state.refresh { CompletableDeferred<String?>().await() }
        }
        assertTrue(state.isLoading)
        retry.cancelAndJoin()
        assertFalse(state.isLoading)
    }

    @Test
    fun marginLimitReportsTheServerErrorWithoutAReductionHandler() = runBlocking {
        var errorMessage: String? = null
        val price = requestLiquidationPrice(onFailure = { errorMessage = it }) {
            liquidationPriceResult(
                price = null,
                errorCode = 10653,
                availableMargin = BigDecimal("50"),
                errorMessage = "Margin exceeds the limit",
            )
        }

        assertNull(price)
        assertEquals("Margin exceeds the limit", errorMessage)
    }

    @Test
    fun sendsActionAndOnlyTheParametersForEachScenario() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("""{"data":{"liquidation_price":"123.45"}}""".toResponseBody())
                .build()
        }.build()
        val service = Retrofit.Builder()
            .baseUrl("https://example.com/")
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(RouteService::class.java)

        listOf(
            "open" to false,
            "increase_position" to true,
            "increase_margin" to true,
            "decrease_margin" to true,
            null to false,
            null to true,
        ).forEach { (action, hasPosition) ->
            val response = service.getPerpsLiquidationPrice(
                marketId = "market".takeUnless { hasPosition },
                amount = "10.25",
                side = "long".takeUnless { hasPosition },
                leverage = 10.takeUnless { hasPosition },
                positionId = "position".takeIf { hasPosition },
                action = action,
            )
            val url = requests.last().url
            val expected = mutableMapOf("amount" to "10.25")
            action?.let { expected["action"] = it }
            if (hasPosition) {
                expected["position_id"] = "position"
            } else {
                expected.putAll(mapOf("market_id" to "market", "side" to "long", "leverage" to "10"))
            }
            assertEquals("GET", requests.last().method)
            assertEquals("/perps/markets/liquidation-price", url.encodedPath)
            assertEquals(expected, url.queryParameterNames.associateWith { url.queryParameter(it) })
            assertEquals("123.45", response.data?.liquidationPrice)
        }
    }

    @Test
    fun marginLimitStopsAndReturnsAvailableMarginIncludingZeroOrMissing() = runBlocking {
        listOf(BigDecimal("2.50"), BigDecimal.ZERO, null).forEach { available ->
            var requestCount = 0
            var callbackCount = 0
            val result = liquidationPriceResult(
                price = null,
                errorCode = 10653,
                availableMargin = available,
                errorMessage = "margin exceeded",
            )
            assertEquals(LiquidationPriceResult.MarginExceeded(available, "margin exceeded"), result)

            val price = requestLiquidationPrice(
                retryDelayMillis = 0L,
                onMarginExceeded = { value, message ->
                    callbackCount += 1
                    assertEquals(available, value)
                    assertEquals("margin exceeded", message)
                },
            ) {
                requestCount += 1
                result
            }

            assertNull(price)
            assertEquals(1, requestCount)
            assertEquals(1, callbackCount)
        }
    }

    @Test
    fun nonServerErrorStopsAfterOneRequestAndReportsTheReason() = runBlocking {
        var requestCount = 0
        var errorMessage: String? = null

        val price = requestLiquidationPrice(retryDelayMillis = 0L, onFailure = { errorMessage = it }) {
            requestCount += 1
            liquidationPriceResult(price = null, errorCode = 400, errorMessage = "Position is closed")
        }

        assertNull(price)
        assertEquals(1, requestCount)
        assertEquals("Position is closed", errorMessage)
    }

    @Test
    fun serverErrorRetriesUntilSuccess() = runBlocking {
        var requestCount = 0

        val price = requestLiquidationPrice(retryDelayMillis = 0L) {
            requestCount += 1
            if (requestCount == 1) {
                LiquidationPriceResult.Retry
            } else {
                LiquidationPriceResult.Success("123.45")
            }
        }

        assertEquals("123.45", price)
        assertEquals(2, requestCount)
    }

    @Test
    fun responseCodeControlsRetry() {
        assertSame(
            LiquidationPriceResult.Retry,
            liquidationPriceResult(price = null, errorCode = 500),
        )
        assertEquals(
            LiquidationPriceResult.Failure("503", retryable = true),
            liquidationPriceResult(price = null, errorCode = 503, errorMessage = "503"),
        )
        assertEquals(
            LiquidationPriceResult.Failure(null, retryable = false),
            liquidationPriceResult(price = null, errorCode = 400),
        )
        assertEquals(
            LiquidationPriceResult.Failure(null, retryable = false),
            liquidationPriceResult(price = null, errorCode = null),
        )
        assertEquals(
            LiquidationPriceResult.LimitExceeded(
                LiquidationPriceLimit(maxAmount = "100", maxLeverage = 5),
            ),
            liquidationPriceResult(
                price = null,
                errorCode = ErrorHandler.PERPS_POSITION_SIZE_EXCEEDS_LEVERAGE_LIMIT,
                limit = LiquidationPriceLimit(maxAmount = "100", maxLeverage = 5),
            ),
        )
    }

    @Test
    fun leverageLimitStopsAndReturnsRetryValues() = runBlocking {
        var requestCount = 0
        var limit: LiquidationPriceLimit? = null

        val price = requestLiquidationPrice(
            retryDelayMillis = 0L,
            onLimitExceeded = { limit = it },
        ) {
            requestCount += 1
            LiquidationPriceResult.LimitExceeded(
                LiquidationPriceLimit(maxAmount = "25.5", maxLeverage = 3),
            )
        }

        assertNull(price)
        assertEquals(1, requestCount)
        assertEquals(LiquidationPriceLimit(maxAmount = "25.5", maxLeverage = 3), limit)
    }

    @Test
    fun parsesLeverageLimitExtra() {
        val extra = JsonParser.parseString(
            """{"max_amount":"42.50","max_leverage":7}""",
        )

        assertEquals(
            LiquidationPriceLimit(maxAmount = "42.50", maxLeverage = 7),
            parseLiquidationPriceLimit(extra),
        )
    }

    @Test
    fun amountBelowMinimumSkipsRequest() {
        assertEquals(
            false,
            shouldRequestLiquidationPrice(
                amount = BigDecimal("9.99"),
                minimumAmount = BigDecimal.TEN,
            ),
        )
        assertEquals(
            true,
            shouldRequestLiquidationPrice(
                amount = BigDecimal.TEN,
                minimumAmount = BigDecimal.TEN,
            ),
        )
    }
}
