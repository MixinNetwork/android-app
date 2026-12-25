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
        assertEquals("60-100", PositionHealthTier.HEALTHY.scoreRangeLabel)
        assertEquals(R.string.perps_health_healthy, PositionHealthTier.HEALTHY.labelRes)
        assertEquals(R.string.perps_health_tier_healthy_description, PositionHealthTier.HEALTHY.descriptionRes)
        assertEquals(PositionHealthColorSemantic.GREEN, PositionHealthTier.HEALTHY.colorSemantic)

        assertEquals("30-59", PositionHealthTier.MODERATE.scoreRangeLabel)
        assertEquals(R.string.perps_health_moderate, PositionHealthTier.MODERATE.labelRes)
        assertEquals(R.string.perps_health_tier_moderate_description, PositionHealthTier.MODERATE.descriptionRes)
        assertEquals(PositionHealthColorSemantic.ORANGE, PositionHealthTier.MODERATE.colorSemantic)

        assertEquals("0-29", PositionHealthTier.CRITICAL.scoreRangeLabel)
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
}
