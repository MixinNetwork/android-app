package one.mixin.android.util

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.api.ResponseError
import one.mixin.android.tip.exception.PinIncorrectException
import one.mixin.android.tip.exception.TipNetworkException
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class ErrorHandlerTipErrorTest {
    private var previousAppContext: Context? = null

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        previousAppContext = runCatching { MixinApplication.appContext }.getOrNull()
        @Suppress("DEPRECATION")
        val resources = object : Resources(context.assets, context.resources.displayMetrics, context.resources.configuration) {
            override fun getString(id: Int): String = when (id) {
                R.string.error_pin_incorrect -> "错误 20119：PIN 不正确"
                R.string.error_too_many_request -> "错误 429：请求过于频繁"
                R.string.PIN_incorrect -> "PIN 错误"
                R.string.error_unknown_with_code -> "错误：%1\$d"
                R.string.error_unknown_with_message -> "错误：%1\$s"
                else -> context.resources.getString(id)
            }

            override fun getString(id: Int, vararg formatArgs: Any?): String = when (id) {
                R.string.error_unknown_with_code,
                R.string.error_unknown_with_message,
                -> getString(id).format(*formatArgs)
                else -> context.resources.getString(id, *formatArgs)
            }
        }
        MixinApplication.appContext = object : ContextWrapper(context) {
            override fun getResources(): Resources = resources
        }
    }

    @After
    fun tearDown() {
        MixinApplication.appContext = previousAppContext ?: ApplicationProvider.getApplicationContext()
    }

    @Test
    fun tipNetworkPinIncorrectUsesLocalizedMixinError() {
        val error = TipNetworkException(ResponseError(202, ErrorHandler.PIN_INCORRECT, "Pin incorrect"))
        assertEquals("错误 20119：PIN 不正确", ErrorHandler.getErrorMessage(error))
    }

    @Test
    fun tipNetworkTooManyRequestsUsesLocalizedMixinError() {
        val error = TipNetworkException(ResponseError(202, ErrorHandler.TOO_MANY_REQUEST, "Too many requests"))
        assertEquals("错误 429：请求过于频繁", ErrorHandler.getErrorMessage(error))
    }

    @Test
    fun tipNetworkUnknownCodeUsesCodeFormattedMixinError() {
        val error = TipNetworkException(ResponseError(202, 99999, "Custom failure"))
        assertEquals("错误：99999: Custom failure", ErrorHandler.getErrorMessage(error))
    }

    @Test
    fun pinIncorrectExceptionUsesLocalizedPinIncorrect() {
        assertEquals("PIN 错误", ErrorHandler.getErrorMessage(PinIncorrectException()))
    }
}
