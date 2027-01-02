package one.mixin.android.ui.wallet.fiatmoney

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import one.mixin.android.api.ClientErrorException
import one.mixin.android.api.DataErrorException
import one.mixin.android.api.MixinResponseException
import one.mixin.android.api.ServerErrorException
import one.mixin.android.api.response.RouteTickerResponse
import one.mixin.android.repository.TokenRepository
import one.mixin.android.repository.UserRepository
import one.mixin.android.ui.setting.Currency
import one.mixin.android.util.ErrorHandler
import one.mixin.android.vo.safe.TokenItem
import org.junit.Test
import org.mockito.Mockito.mock
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BuyTickerTest {
    @Test
    fun onlyTransientErrorsAreRetried() {
        listOf(IOException(), ServerErrorException(502), MixinResponseException(429, ""), MixinResponseException(500, ""), MixinResponseException(599, ""))
            .forEach { assertTrue(isTransientRouteError(it), it.toString()) }
        listOf(MixinResponseException(401, ""), MixinResponseException(10614, ""), ClientErrorException(ErrorHandler.OLD_VERSION), DataErrorException(), IllegalStateException())
            .forEach { assertFalse(isTransientRouteError(it), it.toString()) }
    }

    @Test
    fun retriesWhenVisibleAndNotifiesOnce() = runBlocking<Unit> {
        val events = mutableListOf<String>()
        var requests = 0

        val result = retryTransientRouteError(
            intervalMillis = 1,
            awaitVisible = { events += "visible" },
            onFirstFailure = { events += "message" },
        ) {
            events += "request"
            if (++requests < 3) throw IOException() else "ok"
        }

        assertEquals("ok", result)
        assertEquals(listOf("request", "message", "visible", "request", "visible", "request"), events)
    }

    @Test
    fun stopsOnPermanentErrorAndCancellation() = runBlocking<Unit> {
        for (error in listOf(MixinResponseException(10614, ""), CancellationException())) {
            var requests = 0
            assertFailsWith(error::class) {
                retryTransientRouteError(intervalMillis = 1, awaitVisible = {}, onFirstFailure = { error("Unexpected message") }) {
                    requests++
                    throw error
                }
            }
            assertEquals(1, requests)
        }
    }

    @Test
    fun lateTickerDoesNotOverwriteNewerSelection() {
        val viewModel = FiatMoneyViewModel(mock(UserRepository::class.java), mock(TokenRepository::class.java))
        viewModel.currency = Currency("USD", "$", 0)
        viewModel.asset = token("new")

        assertFalse(viewModel.applyTicker("USD", "old", ticker("10")))
        assertFalse(viewModel.applyTicker("EUR", "new", ticker("10")))
        assertNull(viewModel.calculateState)

        assertTrue(viewModel.applyTicker("USD", "new", ticker("20")))
        assertEquals(20, viewModel.calculateState?.minimum)
    }

    private fun ticker(minimum: String) = RouteTickerResponse("USD", "", "", "", "", "2", "", "0.1", minimum, "")

    private fun token(id: String) =
        TokenItem(id, id, id, "", "0", "0", "1", id, "0", "0", false, 1, null, null, null, null, null, null, null, null, 8)
}
