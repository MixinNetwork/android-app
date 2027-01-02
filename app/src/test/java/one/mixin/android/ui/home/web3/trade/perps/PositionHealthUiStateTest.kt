package one.mixin.android.ui.home.web3.trade.perps

import one.mixin.android.R
import org.junit.Assert.assertEquals
import org.junit.Test

class PositionHealthUiStateTest {
    @Test
    fun mapsBoundaryScoresToExpectedTierColorAndLabel() {
        val cases = listOf(
            Triple(0, PositionHealthTier.CRITICAL, PositionHealthColorSemantic.RED),
            Triple(29, PositionHealthTier.CRITICAL, PositionHealthColorSemantic.RED),
            Triple(30, PositionHealthTier.MODERATE, PositionHealthColorSemantic.ORANGE),
            Triple(59, PositionHealthTier.MODERATE, PositionHealthColorSemantic.ORANGE),
            Triple(60, PositionHealthTier.HEALTHY, PositionHealthColorSemantic.GREEN),
            Triple(100, PositionHealthTier.HEALTHY, PositionHealthColorSemantic.GREEN),
        )

        cases.forEach { (score, expectedTier, expectedColor) ->
            val state = resolvePositionHealthUiState(score)
            assertEquals("score=$score score", score, state.score)
            assertEquals("score=$score tier", expectedTier, state.tier)
            assertEquals("score=$score color", expectedColor, state.colorSemantic)
            assertEquals("score=$score labelRes", expectedTier.labelRes, state.tierLabelRes)
        }
    }

    @Test
    fun formatsBadgeTextForEachTierAndBoundary() {
        assertEquals("Critical · 0", resolvePositionHealthUiState(0).formatBadgeText("Critical"))
        assertEquals("Critical · 18", resolvePositionHealthUiState(18).formatBadgeText("Critical"))
        assertEquals("Critical · 29", resolvePositionHealthUiState(29).formatBadgeText("Critical"))
        assertEquals("Moderate · 30", resolvePositionHealthUiState(30).formatBadgeText("Moderate"))
        assertEquals("Moderate · 40", resolvePositionHealthUiState(40).formatBadgeText("Moderate"))
        assertEquals("Moderate · 59", resolvePositionHealthUiState(59).formatBadgeText("Moderate"))
        assertEquals("Healthy · 60", resolvePositionHealthUiState(60).formatBadgeText("Healthy"))
        assertEquals("Healthy · 78", resolvePositionHealthUiState(78).formatBadgeText("Healthy"))
        assertEquals("Healthy · 100", resolvePositionHealthUiState(100).formatBadgeText("Healthy"))
    }

    @Test
    fun exposesExpectedTierMetadataAndScoreRanges() {
        assertEquals("60 - 100", PositionHealthTier.HEALTHY.scoreRangeLabel)
        assertEquals(R.string.perps_health_healthy, PositionHealthTier.HEALTHY.labelRes)
        assertEquals(R.string.perps_health_tier_healthy_description, PositionHealthTier.HEALTHY.descriptionRes)
        assertEquals(PositionHealthColorSemantic.GREEN, PositionHealthTier.HEALTHY.colorSemantic)

        assertEquals("30 - 59", PositionHealthTier.MODERATE.scoreRangeLabel)
        assertEquals(R.string.perps_health_moderate, PositionHealthTier.MODERATE.labelRes)
        assertEquals(R.string.perps_health_tier_moderate_description, PositionHealthTier.MODERATE.descriptionRes)
        assertEquals(PositionHealthColorSemantic.ORANGE, PositionHealthTier.MODERATE.colorSemantic)

        assertEquals("0 - 29", PositionHealthTier.CRITICAL.scoreRangeLabel)
        assertEquals(R.string.perps_health_critical, PositionHealthTier.CRITICAL.labelRes)
        assertEquals(R.string.perps_health_tier_critical_description, PositionHealthTier.CRITICAL.descriptionRes)
        assertEquals(PositionHealthColorSemantic.RED, PositionHealthTier.CRITICAL.colorSemantic)
    }

    @Test
    fun clampsOutOfRangeScores() {
        val belowMin = resolvePositionHealthUiState(-10)
        assertEquals(0, belowMin.score)
        assertEquals(PositionHealthTier.CRITICAL, belowMin.tier)
        assertEquals(PositionHealthColorSemantic.RED, belowMin.colorSemantic)

        val aboveMax = resolvePositionHealthUiState(150)
        assertEquals(100, aboveMax.score)
        assertEquals(PositionHealthTier.HEALTHY, aboveMax.tier)
        assertEquals(PositionHealthColorSemantic.GREEN, aboveMax.colorSemantic)
    }

    @Test
    fun honorsExplicitTierOverride() {
        val state = resolvePositionHealthUiState(score = 78, tier = PositionHealthTier.MODERATE)
        assertEquals(78, state.score)
        assertEquals(PositionHealthTier.MODERATE, state.tier)
        assertEquals(PositionHealthColorSemantic.ORANGE, state.colorSemantic)
        assertEquals(R.string.perps_health_moderate, state.tierLabelRes)
        assertEquals("Moderate · 78", state.formatBadgeText("Moderate"))
    }

    @Test
    fun routesAllSixPositionHealthActionsToExpectedDestinations() {
        assertEquals(
            mapOf(
                PositionHealthAction.TAKE_PROFIT to PositionHealthActionDestination.TAKE_PROFIT,
                PositionHealthAction.STOP_LOSS to PositionHealthActionDestination.STOP_LOSS,
                PositionHealthAction.ADD_POSITION to PositionHealthActionDestination.ADD_POSITION,
                PositionHealthAction.REDUCE_POSITION to PositionHealthActionDestination.REDUCE_POSITION,
                PositionHealthAction.ADJUST_POSITION to PositionHealthActionDestination.REDUCE_POSITION,
                PositionHealthAction.ADD_MARGIN to PositionHealthActionDestination.ADD_MARGIN,
            ),
            PositionHealthAction.entries.associateWith(::resolvePositionHealthActionDestination),
        )
    }

    @Test
    fun mapsEveryGuideCardToConsistentActionDestinationAndUiSpec() {
        val expected = mapOf(
            PositionHealthGuideCard.HEALTHY_PROFIT_TAKE_PROFIT to Triple(
                PositionHealthActionDestination.TAKE_PROFIT,
                R.string.Take_Profit,
                GuideCardIconType.TAKE_PROFIT,
            ),
            PositionHealthGuideCard.HEALTHY_PROFIT_ADD_POSITION to Triple(
                PositionHealthActionDestination.ADD_POSITION,
                R.string.perps_health_guide_add_position_action,
                GuideCardIconType.ADD_POSITION,
            ),
            PositionHealthGuideCard.HEALTHY_LOSS_STOP_LOSS to Triple(
                PositionHealthActionDestination.STOP_LOSS,
                R.string.Stop_Loss,
                GuideCardIconType.STOP_LOSS,
            ),
            PositionHealthGuideCard.HEALTHY_LOSS_REDUCE_POSITION to Triple(
                PositionHealthActionDestination.REDUCE_POSITION,
                R.string.perps_reduce_position,
                GuideCardIconType.REDUCE_POSITION,
            ),
            PositionHealthGuideCard.MODERATE_STOP_LOSS to Triple(
                PositionHealthActionDestination.STOP_LOSS,
                R.string.Stop_Loss,
                GuideCardIconType.STOP_LOSS,
            ),
            PositionHealthGuideCard.MODERATE_ADJUST_POSITION to Triple(
                PositionHealthActionDestination.REDUCE_POSITION,
                R.string.perps_health_guide_adjust_position_action,
                GuideCardIconType.REDUCE_POSITION,
            ),
            PositionHealthGuideCard.CRITICAL_REDUCE_POSITION to Triple(
                PositionHealthActionDestination.REDUCE_POSITION,
                R.string.perps_reduce_position,
                GuideCardIconType.REDUCE_POSITION,
            ),
            PositionHealthGuideCard.CRITICAL_STOP_LOSS to Triple(
                PositionHealthActionDestination.STOP_LOSS,
                R.string.Stop_Loss,
                GuideCardIconType.STOP_LOSS,
            ),
        )

        assertEquals(PositionHealthGuideCard.entries.toSet(), expected.keys)
        expected.forEach { (card, specExpectation) ->
            val (expectedDestination, expectedActionRes, expectedIconType) = specExpectation
            val spec = guideCardUiSpec(card)
            assertEquals("card=$card destination", expectedDestination, resolvePositionHealthActionDestination(card.action))
            assertEquals("card=$card actionRes", expectedActionRes, spec.actionRes)
            assertEquals("card=$card iconType", expectedIconType, spec.iconType)
        }
    }
}
