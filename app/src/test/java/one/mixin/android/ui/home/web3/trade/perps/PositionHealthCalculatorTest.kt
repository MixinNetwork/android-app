package one.mixin.android.ui.home.web3.trade.perps

import one.mixin.android.api.response.perps.PerpsPositionItem
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PositionHealthCalculatorTest {

    @Test
    fun healthScoreMatchesFigmaExamplesAndBounds() {
        assertEquals(78, calculatePositionHealthScore(BigDecimal("0.0780")))
        assertEquals(34, calculatePositionHealthScore(BigDecimal("0.0340")))
        assertEquals(12, calculatePositionHealthScore(BigDecimal("0.0120")))
        assertEquals(100, calculatePositionHealthScore(BigDecimal("0.1000")))
        assertEquals(100, calculatePositionHealthScore(BigDecimal("0.1500")))
        assertEquals(100, calculatePositionHealthScore(BigDecimal("0.5715")))
        assertEquals(0, calculatePositionHealthScore(BigDecimal("0.0000")))
        assertEquals(0, calculatePositionHealthScore(BigDecimal("-0.0200")))
    }

    @Test
    fun healthScoreAndLevelBoundaries() {
        assertEquals(0, calculatePositionHealthScore(BigDecimal("0.0004")))
        assertEquals(1, calculatePositionHealthScore(BigDecimal("0.0005")))
        assertEquals(29, calculatePositionHealthScore(BigDecimal("0.0294")))
        assertEquals(30, calculatePositionHealthScore(BigDecimal("0.0295")))
        assertEquals(59, calculatePositionHealthScore(BigDecimal("0.0594")))
        assertEquals(60, calculatePositionHealthScore(BigDecimal("0.0595")))
        assertEquals(100, calculatePositionHealthScore(BigDecimal("0.0995")))

        assertEquals(PositionHealthLevel.CRITICAL, resolvePositionHealthLevel(0))
        assertEquals(PositionHealthLevel.CRITICAL, resolvePositionHealthLevel(29))
        assertEquals(PositionHealthLevel.MODERATE, resolvePositionHealthLevel(30))
        assertEquals(PositionHealthLevel.MODERATE, resolvePositionHealthLevel(59))
        assertEquals(PositionHealthLevel.HEALTHY, resolvePositionHealthLevel(60))
        assertEquals(PositionHealthLevel.HEALTHY, resolvePositionHealthLevel(100))
    }

    @Test
    fun liquidationDistanceHandlesLongShortAndPastLiquidation() {
        val longDistance = calculateLiquidationDistance(
            isLong = true,
            markPrice = BigDecimal("1000"),
            liquidationPrice = BigDecimal("922"),
        )
        assertEquals(0, BigDecimal("0.078").compareTo(longDistance))

        val shortDistance = calculateLiquidationDistance(
            isLong = false,
            markPrice = BigDecimal("1000"),
            liquidationPrice = BigDecimal("1034"),
        )
        assertEquals(0, BigDecimal("0.034").compareTo(shortDistance))

        val longPastLiq = calculateLiquidationDistance(
            isLong = true,
            markPrice = BigDecimal("1000"),
            liquidationPrice = BigDecimal("1020"),
        )
        assertEquals(0, BigDecimal("-0.02").compareTo(longPastLiq))
        assertEquals(0, calculatePositionHealthScore(longPastLiq!!))

        val shortPastLiq = calculateLiquidationDistance(
            isLong = false,
            markPrice = BigDecimal("1000"),
            liquidationPrice = BigDecimal("980"),
        )
        assertEquals(0, BigDecimal("-0.02").compareTo(shortPastLiq))
        assertEquals(0, calculatePositionHealthScore(shortPastLiq!!))

        val longZeroLiq = calculateLiquidationDistance(true, BigDecimal("100"), BigDecimal.ZERO)
        assertEquals(0, BigDecimal.ONE.compareTo(longZeroLiq))
        assertEquals(100, calculatePositionHealthScore(longZeroLiq!!))

        assertNull(calculateLiquidationDistance(true, BigDecimal.ZERO, BigDecimal("100")))
        assertNull(calculateLiquidationDistance(true, BigDecimal("100"), BigDecimal("-1")))
        assertNull(calculateLiquidationDistance(false, BigDecimal("100"), BigDecimal.ZERO))
        assertNull(calculateLiquidationDistance(false, BigDecimal("-10"), BigDecimal("100")))
        assertNull(calculateLiquidationDistance(false, BigDecimal("100"), BigDecimal("-1")))
    }

    @Test
    fun addMarginDerivationMatchesLongAndShortTenPercentTarget() {
        // Long: mark = 1000, liq = 966 (d = 3.4%), target liq = 900, Q = 2 -> deltaM = 2 * (966 - 900) = 132
        val longAdd = calculateAddMarginForTargetDistance(
            isLong = true,
            quantity = BigDecimal("2"),
            markPrice = BigDecimal("1000"),
            liquidationPrice = BigDecimal("966"),
        )
        assertEquals(0, BigDecimal("132").compareTo(longAdd))

        // Short with signed negative quantity: mark = 1000, liq = 1012 (d = 1.2%), target liq = 1100, Q = 0.5 -> deltaM = 0.5 * 88 = 44
        val shortAdd = calculateAddMarginForTargetDistance(
            isLong = false,
            quantity = BigDecimal("-0.5"),
            markPrice = BigDecimal("1000"),
            liquidationPrice = BigDecimal("1012"),
        )
        assertEquals(0, BigDecimal("44").compareTo(shortAdd))

        // Already >= 10% distance -> 0 add margin required
        val healthyLong = calculateAddMarginForTargetDistance(
            isLong = true,
            quantity = BigDecimal("1"),
            markPrice = BigDecimal("1000"),
            liquidationPrice = BigDecimal("850"),
        )
        assertEquals(0, BigDecimal.ZERO.compareTo(healthyLong))
        assertNull(roundRecommendedAddMargin(healthyLong))

        val healthyShort = calculateAddMarginForTargetDistance(
            isLong = false,
            quantity = BigDecimal("1"),
            markPrice = BigDecimal("1000"),
            liquidationPrice = BigDecimal("1100"),
        )
        assertEquals(0, BigDecimal.ZERO.compareTo(healthyShort))

        // Past liquidation: Long mark = 1000, liq = 1020 (d = -2%), target = 900, Q = 1 -> deltaM = 120
        val pastLiq = calculateAddMarginForTargetDistance(
            isLong = true,
            quantity = BigDecimal("1"),
            markPrice = BigDecimal("1000"),
            liquidationPrice = BigDecimal("1020"),
        )
        assertEquals(0, BigDecimal("120").compareTo(pastLiq))

        // Ceiling rounding prevents under-recommending
        assertEquals(BigDecimal("12.51"), roundRecommendedAddMargin(BigDecimal("12.501")))
        assertEquals(BigDecimal("12.50"), roundRecommendedAddMargin(BigDecimal("12.500")))
        assertEquals(BigDecimal("0.01"), roundRecommendedAddMargin(BigDecimal("0.0001")))

        // Invalid inputs return null
        assertNull(calculateAddMarginForTargetDistance(true, BigDecimal.ZERO, BigDecimal("1000"), BigDecimal("950")))
        assertNull(calculateAddMarginForTargetDistance(true, BigDecimal("1"), BigDecimal.ZERO, BigDecimal("950")))
        assertNull(calculateAddMarginForTargetDistance(false, BigDecimal("1"), BigDecimal("1000"), BigDecimal.ZERO))
    }

    @Test
    fun calculatePositionHealthIntegratesPositionFieldsAndMarkPriceOverride() {
        val position = PerpsPositionItem(
            positionId = "pos-1",
            marketId = "eth-usd",
            side = "long",
            quantity = "0.5",
            entryPrice = "3000",
            leverage = 10,
            margin = "150",
            markPrice = "2000",
            liquidationPrice = "1932",
            unrealizedPnl = "-50",
            displaySymbol = "ETH - USD",
            tokenSymbol = "ETH",
            priceScale = 2,
        )

        val metrics = calculatePositionHealth(position)
        assertNotNull(metrics)
        assertEquals(34, metrics.score)
        assertEquals(PositionHealthLevel.MODERATE, metrics.level)
        assertEquals(BigDecimal("3.40"), metrics.liquidationDistancePercent)
        // target liq = 2000 * 0.90 = 1800 -> deltaM = 0.5 * (1932 - 1800) = 66
        assertEquals(BigDecimal("66.00"), metrics.recommendedAddMarginDisplay)

        // Mark price override changes score dynamically (e.g. 2100 -> liq 1932 -> d = 168/2100 = 8% -> score 80)
        val overridden = calculatePositionHealth(position, markPriceOverride = "2100")
        assertNotNull(overridden)
        assertEquals(80, overridden.score)
        assertEquals(PositionHealthLevel.HEALTHY, overridden.level)
        assertEquals(BigDecimal("8.00"), overridden.liquidationDistancePercent)

        // Fully collateralized 1x long with liquidationPrice == 0 -> 100% distance, score 100, no add margin
        val oneXLong = calculatePositionHealth(position.copy(leverage = 1, liquidationPrice = "0"))
        assertNotNull(oneXLong)
        assertEquals(100, oneXLong.score)
        assertEquals(PositionHealthLevel.HEALTHY, oneXLong.level)
        assertEquals(BigDecimal("100.00"), oneXLong.liquidationDistancePercent)
        assertNull(oneXLong.recommendedAddMarginDisplay)

        // Short with zero liquidation price remains invalid
        assertNull(calculatePositionHealth(position.copy(side = "short", liquidationPrice = "0")))

        // Missing liquidation price returns null
        assertNull(calculatePositionHealth(position.copy(liquidationPrice = null)))
        assertNull(calculatePositionHealth(position.copy(liquidationPrice = "")))
    }

    @Test
    fun guideCardMatrixMatchesFourStatesAndStrictOrder() {
        assertEquals(
            listOf(
                PositionHealthGuideCard.HEALTHY_PROFIT_TAKE_PROFIT,
                PositionHealthGuideCard.HEALTHY_PROFIT_ADD_POSITION,
            ),
            resolvePositionHealthGuideCards(PositionHealthLevel.HEALTHY, BigDecimal("10.50")),
        )
        // Zero PnL is non-negative -> Healthy + Profit state
        assertEquals(
            listOf(
                PositionHealthGuideCard.HEALTHY_PROFIT_TAKE_PROFIT,
                PositionHealthGuideCard.HEALTHY_PROFIT_ADD_POSITION,
            ),
            resolvePositionHealthGuideCards(PositionHealthLevel.HEALTHY, BigDecimal.ZERO),
        )
        assertEquals(
            listOf(
                PositionHealthGuideCard.HEALTHY_LOSS_STOP_LOSS,
                PositionHealthGuideCard.HEALTHY_LOSS_REDUCE_POSITION,
            ),
            resolvePositionHealthGuideCards(PositionHealthLevel.HEALTHY, BigDecimal("-0.01")),
        )
        assertEquals(
            listOf(
                PositionHealthGuideCard.MODERATE_STOP_LOSS,
                PositionHealthGuideCard.MODERATE_ADJUST_POSITION,
            ),
            resolvePositionHealthGuideCards(PositionHealthLevel.MODERATE, BigDecimal("5.00")),
        )
        assertEquals(
            listOf(
                PositionHealthGuideCard.MODERATE_STOP_LOSS,
                PositionHealthGuideCard.MODERATE_ADJUST_POSITION,
            ),
            resolvePositionHealthGuideCards(PositionHealthLevel.MODERATE, BigDecimal("-5.00")),
        )
        // Critical: Reduce Position MUST be first, Stop Loss MUST be second
        val criticalCards = resolvePositionHealthGuideCards(PositionHealthLevel.CRITICAL, BigDecimal("-25.00"))
        assertEquals(
            listOf(
                PositionHealthGuideCard.CRITICAL_REDUCE_POSITION,
                PositionHealthGuideCard.CRITICAL_STOP_LOSS,
            ),
            criticalCards,
        )
        assertEquals(PositionHealthAction.REDUCE_POSITION, criticalCards[0].action)
        assertEquals(PositionHealthAction.STOP_LOSS, criticalCards[1].action)
    }

    @Test
    fun sliderPreviewUpdatesLiveWhileDraggingAndSnapsBackOnRelease() {
        val initial = PositionHealthSliderPreviewState(
            actualScore = 100,
            actualDistancePercent = BigDecimal("24.50"),
        )
        assertFalse(initial.isDragging)
        assertEquals(100, initial.displayScore)
        assertEquals(PositionHealthLevel.HEALTHY, initial.displayLevel)
        assertEquals("24.50%", initial.displayDistancePercentText)

        val draggedCritical = initial.onDragFraction(0.12f)
        assertTrue(draggedCritical.isDragging)
        assertEquals(12, draggedCritical.displayScore)
        assertEquals(PositionHealthLevel.CRITICAL, draggedCritical.displayLevel)
        assertEquals("1.20%", draggedCritical.displayDistancePercentText)

        val draggedModerate = draggedCritical.onDragFraction(0.34f)
        assertEquals(34, draggedModerate.displayScore)
        assertEquals(PositionHealthLevel.MODERATE, draggedModerate.displayLevel)
        assertEquals("3.40%", draggedModerate.displayDistancePercentText)

        val draggedHealthy = draggedModerate.onDragFraction(0.78f)
        assertEquals(78, draggedHealthy.displayScore)
        assertEquals(PositionHealthLevel.HEALTHY, draggedHealthy.displayLevel)
        assertEquals("7.80%", draggedHealthy.displayDistancePercentText)

        val clampedLow = draggedHealthy.onDragFraction(-0.5f)
        assertEquals(0, clampedLow.displayScore)
        assertEquals(PositionHealthLevel.CRITICAL, clampedLow.displayLevel)
        assertEquals("0.00%", clampedLow.displayDistancePercentText)

        val clampedHigh = draggedHealthy.onDragFraction(1.5f)
        assertEquals(100, clampedHigh.displayScore)
        assertEquals(PositionHealthLevel.HEALTHY, clampedHigh.displayLevel)
        assertEquals("10.00%", clampedHigh.displayDistancePercentText)

        val released = clampedHigh.onDragEnd()
        assertFalse(released.isDragging)
        assertEquals(100, released.displayScore)
        assertEquals(PositionHealthLevel.HEALTHY, released.displayLevel)
        assertEquals("24.50%", released.displayDistancePercentText)
    }

    @Test
    fun entryCardTierAndCalculatorLevelStayUnifiedAcrossFullScoreRange() {
        for (score in 0..100) {
            assertEquals(
                resolvePositionHealthLevel(score).toHealthTier(),
                PositionHealthTier.fromScore(score),
            )
        }
        assertEquals("2050.5", resolvePositionHealthMarkPrice(null, "", "0", "-5", "2050.5", "2100"))
        assertNull(resolvePositionHealthMarkPrice(null, "", "0", "invalid"))
    }
}
