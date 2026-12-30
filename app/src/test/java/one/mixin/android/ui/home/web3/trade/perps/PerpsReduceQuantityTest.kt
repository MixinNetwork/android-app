package one.mixin.android.ui.home.web3.trade.perps

import com.google.gson.Gson
import one.mixin.android.api.request.perps.CloseOrderRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class PerpsReduceQuantityTest {
    @Test
    fun percentageReducesQuantityWithoutUsingMarginOrLeverage() {
        assertDecimal("0.25", perpsReductionQuantity("1", "88.23", "25", true, 8))
        assertDecimal("0.25", perpsReductionQuantity("-1", "88.23", "25", true, 8))
        assertDecimal("0.2", perpsReductionQuantity("0.8", "88.23", "25", true, 8))
        assertDecimal("0", perpsReductionQuantity("0.00000001", "1", "25", true, 8))
        assertDecimal("1.00000001", perpsReductionQuantity("1.00000001", "88.23", "100", true, 8))
        assertNull(perpsReductionQuantity("1", "88.23", "101", true, 8))
        assertNull(perpsReductionQuantity("1", "88.23", "25.5", true, 8))
    }

    @Test
    fun dollarInputUsesPositionValueAndNeverRoundsAboveTheBudget() {
        assertDecimal("0.2", perpsReductionQuantity("1", "100", "20", false, 8))
        assertDecimal("0.2", perpsReductionQuantity("-1", "100", "20", false, 8))
        val quantity = requireNotNull(perpsReductionQuantity("10", "3", "1", false, 8))
        assertDecimal("0.33333333", quantity)
        assertTrue(quantity.multiply(BigDecimal("3")) <= BigDecimal.ONE)
        assertNull(perpsReductionQuantity("1", "100", "100.01", false, 8))
        assertNull(perpsReductionQuantity("1", "0", "1", false, 8))
        assertNull(perpsReductionQuantity("1", null, "1", false, 8))
    }

    @Test
    fun fullReductionMatchesPositionForBothInputModes() {
        for (current in listOf("1.25", "-1.25")) {
            assertDecimal("1.25", perpsReductionQuantity(current, "80", "100", true, 3))
            assertDecimal("1.25", perpsReductionQuantity(current, "80", "100", false, 3))
            assertDecimal("1.249", perpsReductionQuantity(current, "80", "99.99", false, 3))
        }
    }

    @Test
    fun reductionsRoundDownToMarketQuantityScale() {
        assertDecimal("0.002", perpsReductionQuantity("0.011", "100", "25", true, 3))
        assertDecimal("0.003", perpsReductionQuantity("1", "300", "1", false, 3))
        assertDecimal("0.011", perpsReductionQuantity("0.011", "100", "100", true, 3))
        assertDecimal("2", perpsReductionQuantity("11", "100", "25", true, 0))
        assertDecimal("0", perpsReductionQuantity("0.001", "100", "25", true, 3))
        assertDecimal("0", perpsReductionQuantity("1", "300", "0.1", false, 3))
        assertNull(perpsReductionQuantity("1", "100", "25", true, -1))
    }

    @Test
    fun onlyTheWholePositionCountsAsAFullClose() {
        for (current in listOf("1.25", "-1.25")) {
            for ((input, isPercentage, expected) in listOf(
                Triple("100", true, true),
                Triple("100", false, true),
                Triple("99", true, false),
                Triple("99.99", false, false),
            )) {
                val quantity = requireNotNull(perpsReductionQuantity(current, "80", input, isPercentage, 3))
                assertEquals(expected, isFullPerpsClose(quantity.stripTrailingZeros().toPlainString(), current))
            }
            assertTrue(isFullPerpsClose(null, current))
            assertTrue(isFullPerpsClose("1.2500", current))
            assertTrue(isFullPerpsClose("1.26", current))
        }
    }

    @Test
    fun quantityIsRevalidatedAgainstChangedPosition() {
        assertDecimal("0.5", perpsReduceQuantity("0.5", "1"))
        assertNull(perpsReduceQuantity("0.5", "0.4"))
        assertNull(perpsReduceQuantity("0.5", "0"))
        assertDecimal("0.5", perpsReduceQuantity("0.5", "-0.5"))
        assertNull(perpsReduceQuantity("0.5", "-0.4"))
        for (input in listOf("", ".", "-1", "+1", "0", "1e2", "NaN", "1.2.3", "9".repeat(41))) {
            assertNull(perpsReduceQuantity(input, "100"))
            assertNull(perpsReductionQuantity("100", "1", input, true, 8))
            assertNull(perpsReductionQuantity("100", "1", input, false, 8))
        }
    }

    @Test
    fun batchCloseUsesFreshQuantityWhilePartialCloseKeepsRequestedQuantity() {
        for (current in listOf("2", "-2", "0.5", "-0.5")) {
            assertDecimal(BigDecimal(current).abs().toPlainString(), perpsReduceQuantity(null, current))
        }
        assertDecimal("0.5", perpsReduceQuantity("0.5", "2"))
        assertNull(perpsReduceQuantity("0.5", "0.25"))
        for (current in listOf("0", "", "bad")) {
            assertNull(perpsReduceQuantity(null, current))
        }
    }

    @Test
    fun explicitQuantityAllowsFullCloseButCannotExceedPosition() {
        assertDecimal("0.5", perpsReduceQuantity("0.5", "1"))
        assertDecimal("0.5", perpsReduceQuantity("0.5", "0.5"))
        assertDecimal("0.5", perpsReduceQuantity("0.5", "-0.5"))
        assertDecimal("0.5", perpsReduceQuantity("0.50", "-0.5"))
    }

    @Test
    fun fractionalInputsPreserveDollarAndSmallPositionAmounts() {
        assertDecimal("1.999", perpsReductionQuantity("2", "100", "199.90", false, 3))
        assertNull(perpsReductionQuantity("2", "100", "99.95", true, 3))
        assertDecimal("0.005", perpsReductionQuantity("0.01", "1", "50", true, 3))
        assertNull(perpsReductionQuantity("0.01", "1", "0.005", false, 3))
        assertDecimal("0.01", perpsReductionQuantity("0.01", "1", "0.01", false, 3))
        assertNull(perpsReductionQuantity("10.5", "1", "50", true, -1))
        assertDecimal("5.25", perpsReductionQuantity("10.5", "1", "50", true, 2))
    }

    @Test
    fun estimatesOnlyTheReducedShareAndPreservesPnlSign() {
        assertDecimal("5", perpsReductionValue("20", "0.25", "1"))
        assertDecimal("-5", perpsReductionValue("-20", "0.25", "1"))
        assertDecimal("-5", perpsReductionValue("-20", "0.25", "-1"))
        assertDecimal("30", perpsReductionValue("120", "0.25", "1"))
        assertDecimal("120", perpsReductionValue("120", "1", "1"))
        assertNull(perpsReductionValue("120", "1", "0.5"))
        assertNull(perpsReductionValue("120", "1", "0"))
        assertNull(perpsReductionValue(null, "1", "1"))
    }

    @Test
    fun requestSerializesQuantityForPartialAndFullClose() {
        val gson = Gson()
        val partial = gson.toJsonTree(CloseOrderRequest(positionId = "position", quantity = "0.00000001")).asJsonObject
        assertEquals("position", partial["position_id"].asString)
        assertEquals("0.00000001", partial["quantity"].asString)
        assertFalse(partial.has("price"))
        assertEquals(2, partial.size())
        val full = gson.toJsonTree(CloseOrderRequest("position", quantity = "1")).asJsonObject
        assertEquals("1", full["quantity"].asString)
        assertEquals(2, full.size())
    }

    @Test
    fun minimumAppliesToReductionValueAndIgnoresRemainder() {
        val current = BigDecimal("1")
        val price = BigDecimal("100")
        val minimum = BigDecimal("10")
        for (input in listOf("2", "9.99")) {
            val quantity = requireNotNull(perpsReductionQuantity("1", "100", input, false, 4))
            assertFalse(perpsReductionMeetsMinimum(quantity, current, price, minimum))
        }
        for (input in listOf("10", "90", "90.01", "99.99")) {
            val quantity = requireNotNull(perpsReductionQuantity("1", "100", input, false, 4))
            assertTrue(perpsReductionMeetsMinimum(quantity, current, price, minimum))
        }
        for (input in listOf("2", "9")) {
            val quantity = requireNotNull(perpsReductionQuantity("1", "100", input, true, 4))
            assertFalse(perpsReductionMeetsMinimum(quantity, current, price, minimum))
        }
        for (input in listOf("10", "90", "99", "100")) {
            val quantity = requireNotNull(perpsReductionQuantity("1", "100", input, true, 4))
            assertTrue(perpsReductionMeetsMinimum(quantity, current, price, minimum))
        }
        assertNull(perpsReductionQuantity("1", "100", "90.01", true, 4))
        assertFalse(perpsReductionMeetsMinimum(BigDecimal("0.02"), current, price, BigDecimal("5")))
        assertTrue(perpsReductionMeetsMinimum(BigDecimal("0.96"), current, price, BigDecimal("5")))
        assertTrue(perpsReductionMeetsMinimum(BigDecimal("0.01"), BigDecimal("0.01"), price, minimum))
        assertTrue(perpsReductionMeetsMinimum(BigDecimal("0.01"), BigDecimal("-0.01"), price, minimum))
        assertFalse(perpsReductionMeetsMinimum(BigDecimal("0.02"), BigDecimal("-1"), price, BigDecimal("5")))
        assertFalse(perpsReductionMeetsMinimum(BigDecimal("0.5"), current, null, minimum))
        assertTrue(perpsReductionMeetsMinimum(BigDecimal("0.01"), current, price, BigDecimal.ZERO))
        val rounded = requireNotNull(perpsReductionQuantity("1", "3", "1", false, 2))
        assertFalse(perpsReductionMeetsMinimum(rounded, current, BigDecimal("3"), BigDecimal.ONE))
    }

    @Test
    fun fullPercentageKeepsTheEntirePositionEvenBeyondMarketScale() {
        for (current in listOf("1.23456789", "-1.23456789")) {
            val quantity = perpsReductionQuantity(current, "7.13", "100", true, 4)
            assertDecimal("1.23456789", quantity)
            assertEquals("1.23456789 SOL → 0 SOL ($0)", formatPerpsReductionSize(BigDecimal(current), quantity, BigDecimal("7.13"), "SOL"))
        }
    }

    @Test
    fun dollarBudgetBelowFullValueDoesNotDisplayFullPercentage() {
        val current = BigDecimal("1.23456789")
        val price = BigDecimal("7.13")
        val size = current.multiply(price)
        val displayedAmount = size.setScale(2, java.math.RoundingMode.DOWN)
        val partial = requireNotNull(perpsReductionQuantity(current.toPlainString(), price.toPlainString(), displayedAmount.toPlainString(), false, 8))
        assertTrue(partial < current)
        assertTrue(partial.multiply(price) <= displayedAmount)
        assertDecimal("99", perpsReductionInputPercentage(displayedAmount, size))
        assertDecimal("100", perpsReductionInputPercentage(size, size))
        assertNull(perpsReductionInputPercentage(BigDecimal.ONE, null))
        assertNull(perpsReductionInputPercentage(BigDecimal.ONE, BigDecimal.ZERO))
    }

    @Test
    fun minimumAmountAccountsForQuantityStepsAndRoundsUpToCents() {
        val price = BigDecimal("82036")
        val minimum = BigDecimal.TEN
        val amount = requireNotNull(perpsReductionMinimumAmount(price, minimum, 5))
        assertDecimal("10.67", amount)
        for ((input, valid) in listOf("10" to false, "10.66" to false, "10.67" to true)) {
            val quantity = requireNotNull(perpsReductionQuantity("1", "82036", input, false, 5))
            assertEquals(valid, perpsReductionMeetsMinimum(quantity, BigDecimal.ONE, price, minimum))
        }
        assertDecimal("10", perpsReductionMinimumAmount(BigDecimal("100"), minimum, 4))
        assertDecimal("3", perpsReductionMinimumAmount(BigDecimal("3"), BigDecimal.ONE, 0))
        assertNull(perpsReductionMinimumAmount(null, minimum, 5))
        assertNull(perpsReductionMinimumAmount(BigDecimal.ZERO, minimum, 5))
        assertNull(perpsReductionMinimumAmount(price, minimum, -1))
    }

    @Test
    fun roundedZeroUsesMinimumStepEvenWithoutServerMinimum() {
        val price = BigDecimal("82036")
        for (minimum in listOf(BigDecimal.ZERO, BigDecimal("0.01"))) {
            assertDecimal("0.09", perpsReductionMinimumAmount(price, minimum, 6))
            for ((input, percentage) in listOf("0.01" to false, "1" to true)) {
                val quantity = requireNotNull(perpsReductionQuantity("0.00001", "82036", input, percentage, 6))
                assertDecimal("0", quantity)
                assertFalse(perpsReductionMeetsMinimum(quantity, BigDecimal("0.00001"), price, minimum))
            }
            val quantity = requireNotNull(perpsReductionQuantity("0.00001", "82036", "0.09", false, 6))
            assertTrue(perpsReductionMeetsMinimum(quantity, BigDecimal("0.00001"), price, minimum))
        }
        val full = requireNotNull(perpsReductionQuantity("0.00000001", "82036", "100", true, 6))
        assertDecimal("0.00000001", full)
        assertTrue(perpsReductionMeetsMinimum(full, full, price, BigDecimal.TEN))
    }

    private fun assertDecimal(expected: String, actual: BigDecimal?) {
        assertEquals(expected, actual?.stripTrailingZeros()?.toPlainString())
    }
}
