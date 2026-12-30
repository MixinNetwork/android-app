package one.mixin.android.util

import one.mixin.android.extension.numberFormat
import one.mixin.android.ui.wallet.fiatmoney.AmountUtil
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.Locale
import kotlin.test.assertEquals

class AmountTest {
    private val defaultLocale = Locale.getDefault()

    @Before
    fun setUp() = Locale.setDefault(Locale.US)

    @After
    fun tearDown() = Locale.setDefault(defaultLocale)

    @Test
    fun testAmount() {
        assertEquals(AmountUtil.illegal("1.23", "JPY"), true)
        assertEquals(AmountUtil.illegal("1.23", "KRW"), true)

        assertEquals(AmountUtil.illegal("1.23", "USD"), false)

        assertEquals(AmountUtil.illegal("123456789", "JPY"), false)

        assertEquals(AmountUtil.illegal("1234567890", "JPY"), true)

        assertEquals(AmountUtil.illegal("1234567890", "USD"), true)

        assertEquals(AmountUtil.illegal("1234567", "USD"), false)
        assertEquals(AmountUtil.illegal("1234567.23", "USD"), false)

        assertEquals(AmountUtil.illegal("1234567.234", "USD"), true)
        assertEquals(AmountUtil.illegal("12345678.234", "USD"), true)
        assertEquals(AmountUtil.illegal("123.234", "USD"), true)

        assertEquals(AmountUtil.illegal("123.24", "USD"), false)
        assertEquals(AmountUtil.illegal("123.4", "USD"), false)
        assertEquals(AmountUtil.illegal("123.", "USD"), false)
        assertEquals(AmountUtil.illegal("123", "USD"), false)
    }

    @Test
    fun testThreeDecimalCurrency() {
        listOf("BHD", "KWD").forEach { currency ->
            assertEquals(AmountUtil.decimalPlaces(currency), 3)
            assertEquals(AmountUtil.illegal("1.125", currency), false)
            assertEquals(AmountUtil.illegal("1.1255", currency), true)
        }
        assertEquals("1234.125".numberFormat(3), "1,234.125")
        assertEquals("1234.125".numberFormat(2), "1,234.12")
        assertEquals(AmountUtil.decimalPlaces("USD"), 2)
        assertEquals(AmountUtil.decimalPlaces("JPY"), 2)
    }

    @Test
    fun testFormatInputKeepsTypedDecimals() {
        mapOf(
            "0" to "0",
            "0." to "0.",
            "0.0" to "0.0",
            "0.05" to "0.05",
            "10." to "10.",
            "10.0" to "10.0",
            "10.00" to "10.00",
            "10.000" to "10.000",
            "10.10" to "10.10",
            "10.100" to "10.100",
            "10.125" to "10.125",
            "1234567.10" to "1,234,567.10",
        ).forEach { (value, expected) ->
            assertEquals(expected, AmountUtil.formatInput(value))
        }
        Locale.setDefault(Locale.GERMANY)
        assertEquals("1.234,10", AmountUtil.formatInput("1234.10"))
    }
}
