package one.mixin.android.util

import one.mixin.android.extension.numberFormat
import one.mixin.android.ui.wallet.fiatmoney.AmountUtil
import org.junit.Test
import kotlin.test.assertEquals

class AmountTest {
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
}
