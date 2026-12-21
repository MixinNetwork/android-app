package one.mixin.android.ui.wallet.home.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.random.Random

class HolidaySurpriseEffectTest {
    @Test
    fun christmasWindowCoversDec24ToJan4ExclusiveAcrossYearBoundary() {
        val tz = TimeZone.getTimeZone("Asia/Shanghai")

        assertFalse(isChristmasWindow(millis(tz, 2026, Calendar.DECEMBER, 23, 23, 59, 59, 999), tz))
        assertTrue(isChristmasWindow(millis(tz, 2026, Calendar.DECEMBER, 24, 0, 0, 0, 0), tz))
        assertTrue(isChristmasWindow(millis(tz, 2026, Calendar.DECEMBER, 25, 12, 0, 0, 0), tz))
        assertTrue(isChristmasWindow(millis(tz, 2026, Calendar.DECEMBER, 31, 23, 59, 59, 999), tz))
        assertTrue(isChristmasWindow(millis(tz, 2027, Calendar.JANUARY, 1, 0, 0, 0, 0), tz))
        assertTrue(isChristmasWindow(millis(tz, 2027, Calendar.JANUARY, 3, 23, 59, 59, 999), tz))
        assertFalse(isChristmasWindow(millis(tz, 2027, Calendar.JANUARY, 4, 0, 0, 0, 0), tz))
    }

    @Test
    fun christmasWindowUsesLocalTimeZone() {
        val shanghai = TimeZone.getTimeZone("Asia/Shanghai")
        val losAngeles = TimeZone.getTimeZone("America/Los_Angeles")
        // 2026-12-24 00:30:00 Asia/Shanghai == 2026-12-23 08:30:00 America/Los_Angeles
        val instant = millis(shanghai, 2026, Calendar.DECEMBER, 24, 0, 30, 0, 0)

        assertTrue(isChristmasWindow(instant, shanghai))
        assertFalse(isChristmasWindow(instant, losAngeles))
    }

    @Test
    fun motionPolicyResolvesAnimationsOffAndPowerSaveDegradation() {
        assertEquals(SnowMotionPolicy.DISABLED, resolveSnowMotionPolicy(0f, isPowerSaveMode = false))
        assertEquals(SnowMotionPolicy.DISABLED, resolveSnowMotionPolicy(-1f, isPowerSaveMode = false))
        assertEquals(SnowMotionPolicy.DISABLED, resolveSnowMotionPolicy(0f, isPowerSaveMode = true))
        assertEquals(SnowMotionPolicy.REDUCED, resolveSnowMotionPolicy(1f, isPowerSaveMode = true))
        assertEquals(SnowMotionPolicy.FULL, resolveSnowMotionPolicy(1f, isPowerSaveMode = false))
    }

    @Test
    fun snowLayerConfigUsesThreeLayersAndPowerSaveHalving() {
        val full = snowLayerConfigFor(SnowMotionPolicy.FULL)
        assertEquals(44, full.farCount)
        assertEquals(36, full.midCount)
        assertEquals(16, full.nearCount)
        assertEquals(96, full.totalCount)
        assertTrue(full.totalCount in 85..110)
        assertEquals(0L, full.minFrameIntervalMillis)
        assertTrue(full.gustsEnabled)
        assertTrue(full.sleighEnabled)

        val reduced = snowLayerConfigFor(SnowMotionPolicy.REDUCED)
        assertEquals(full.farCount / 2, reduced.farCount)
        assertEquals(full.midCount / 2, reduced.midCount)
        assertEquals(full.nearCount / 2, reduced.nearCount)
        assertEquals(full.totalCount / 2, reduced.totalCount)
        assertEquals(33L, reduced.minFrameIntervalMillis)
        assertFalse(reduced.gustsEnabled)
        assertFalse(reduced.sleighEnabled)

        val disabled = snowLayerConfigFor(SnowMotionPolicy.DISABLED)
        assertEquals(0, disabled.totalCount)
        assertFalse(disabled.gustsEnabled)
        assertFalse(disabled.sleighEnabled)
    }

    @Test
    fun edgeAlphaFadesInAtTopAndFadesOutAcrossBottomTwentyPercent() {
        val height = 200f
        val halfSize = 4f

        assertEquals(0f, computeSnowEdgeAlpha(-halfSize, height, halfSize), 0.0001f)
        assertEquals(0.5f, computeSnowEdgeAlpha(0f, height, halfSize), 0.0001f)
        assertEquals(1f, computeSnowEdgeAlpha(100f, height, halfSize), 0.0001f)
        assertEquals(1f, computeSnowEdgeAlpha(160f, height, halfSize), 0.0001f)
        assertEquals(0.5f, computeSnowEdgeAlpha(180f, height, halfSize), 0.0001f)
        assertEquals(0f, computeSnowEdgeAlpha(200f, height, halfSize), 0.0001f)
    }

    @Test
    fun simulationPreDistributesThreeLayersAndRecyclesFromAboveTopEdge() {
        val simulation = SnowSimulation(Random(42))
        val width = 360f
        val height = 200f
        val density = 2f

        simulation.sync(width, height, density, SnowMotionPolicy.FULL)

        val farParticles = simulation.activeFarParticles()
        val midParticles = simulation.activeMidParticles()
        val nearParticles = simulation.activeNearParticles()
        assertEquals(44, farParticles.size)
        assertEquals(36, midParticles.size)
        assertEquals(16, nearParticles.size)
        assertEquals(96, simulation.activeTotalCount)
        assertTrue(NEAR_WIND_WEIGHT > MID_WIND_WEIGHT && MID_WIND_WEIGHT > FAR_WIND_WEIGHT)

        farParticles.forEach { p ->
            assertTrue(p.y in 0f..height)
            assertTrue(p.sizeDp in FAR_MIN_SIZE_DP..FAR_MAX_SIZE_DP)
            assertTrue(p.fallSpeedDpPerSec in FAR_MIN_SPEED_DP_PER_SEC..FAR_MAX_SPEED_DP_PER_SEC)
            assertEquals(SnowSpriteKind.SOFT_DOT, p.spriteKind)
            assertEquals(0f, p.rotationSpeedDegPerSec, 0.0001f)
        }
        midParticles.forEach { p ->
            assertTrue(p.y in 0f..height)
            assertTrue(p.sizeDp in MID_MIN_SIZE_DP..MID_MAX_SIZE_DP)
            assertTrue(p.fallSpeedDpPerSec in MID_MIN_SPEED_DP_PER_SEC..MID_MAX_SPEED_DP_PER_SEC)
            assertTrue(abs(p.rotationSpeedDegPerSec) in MID_MIN_ROTATION_DEG_PER_SEC..MID_MAX_ROTATION_DEG_PER_SEC)
        }
        assertTrue(midParticles.any { it.spriteKind == SnowSpriteKind.HALO_CRYSTAL })
        assertTrue(midParticles.any { it.spriteKind == SnowSpriteKind.SOFT_DOT })

        nearParticles.forEach { p ->
            assertTrue(p.y in 0f..height)
            assertTrue(p.sizeDp in NEAR_MIN_SIZE_DP..NEAR_MAX_SIZE_DP)
            assertTrue(p.fallSpeedDpPerSec in NEAR_MIN_SPEED_DP_PER_SEC..NEAR_MAX_SPEED_DP_PER_SEC)
            assertTrue(abs(p.rotationSpeedDegPerSec) in NEAR_MIN_ROTATION_DEG_PER_SEC..NEAR_MAX_ROTATION_DEG_PER_SEC)
        }
        assertTrue(nearParticles.any { it.spriteKind == SnowSpriteKind.BRANCHED_SNOWFLAKE })
        assertTrue(nearParticles.any { it.spriteKind == SnowSpriteKind.STAR_DOT })

        // Force a particle just below the bottom edge and verify it recycles above y = 0.
        val recycled = nearParticles.first()
        recycled.y = height + recycled.sizeDp * density
        simulation.step(dtSeconds = 0.016f, width = width, height = height, density = density)
        assertTrue(recycled.y < 0f)

        // Switching to power save mode halves active particles across all three layers.
        simulation.sync(width, height, density, SnowMotionPolicy.REDUCED)
        assertEquals(22, simulation.activeFarCount)
        assertEquals(18, simulation.activeMidCount)
        assertEquals(8, simulation.activeNearCount)
        assertEquals(48, simulation.activeTotalCount)
    }

    @Test
    fun windFieldSwitchesDirectionsSmoothlyWithinNaturalBounds() {
        val windField = SnowWindField(Random(7))
        var minWind = Float.MAX_VALUE
        var maxWind = -Float.MAX_VALUE
        var prevWind = 0f
        var maxSingleStepDelta = 0f

        // Simulate 45 seconds at 25fps (dt = 0.04s) across multiple gust/breeze cycles.
        repeat(1125) {
            val wind = windField.step(dtSeconds = 0.04f, gustsEnabled = true)
            assertTrue("Wind $wind exceeded natural bound", abs(wind) <= MAX_WIND_DP_PER_SEC)
            minWind = minOf(minWind, wind)
            maxWind = maxOf(maxWind, wind)
            maxSingleStepDelta = maxOf(maxSingleStepDelta, abs(wind - prevWind))
            prevWind = wind
        }

        assertTrue("Expected leftward breeze (minWind=$minWind)", minWind < -6f)
        assertTrue("Expected rightward breeze (maxWind=$maxWind)", maxWind > 6f)
        assertTrue("Expected smooth transitions (maxDelta=$maxSingleStepDelta)", maxSingleStepDelta < 6f)
    }

    @Test
    fun windFieldSuppressesGustFluctuationsInPowerSaveMode() {
        val powerSaveWind = SnowWindField(Random(11))
        repeat(200) {
            val wind = powerSaveWind.step(dtSeconds = 0.033f, gustsEnabled = false)
            assertEquals(0f, wind, 0.0001f)
        }

        // Transitioning from active gusting wind into power-save mode settles cleanly to 0 without jitter.
        val transitioningWind = SnowWindField(Random(23))
        repeat(150) {
            transitioningWind.step(dtSeconds = 0.04f, gustsEnabled = true)
        }
        repeat(200) {
            transitioningWind.step(dtSeconds = 0.033f, gustsEnabled = false)
        }
        assertEquals(0f, transitioningWind.currentWindDpPerSec, 0.0001f)

        // Verify SnowSimulation respects REDUCED policy gust suppression.
        val simulation = SnowSimulation(Random(99))
        simulation.sync(width = 360f, height = 200f, density = 2f, policy = SnowMotionPolicy.REDUCED)
        repeat(150) {
            simulation.step(dtSeconds = 0.033f, width = 360f, height = 200f, density = 2f)
            assertEquals(0f, simulation.currentWindDpPerSec, 0.0001f)
        }
    }

    @Test
    fun staticSnowdriftProfileStaysWithinSlenderBoundsAndCornerTaper() {
        val seeds = listOf(1, 7, 42, 128, 999)
        val sampledPositions = (0..100).map { it / 100f }

        seeds.forEach { seed ->
            val profile = SnowdriftProfile(Random(seed))
            var minSample = Float.MAX_VALUE
            var maxSample = -Float.MAX_VALUE

            sampledPositions.forEach { u ->
                val back = profile.backHeightDp(u)
                val front = profile.frontHeightDp(u)
                val lightBack = profile.lightBackHeightDp(u)
                val combined = profile.maxHeightDp(u)

                assertTrue("Back ridge $back out of [2, 5] dp at u=$u", back in SNOWDRIFT_MIN_HEIGHT_DP..SNOWDRIFT_MAX_HEIGHT_DP)
                assertTrue("Front ridge $front out of [2, 5] dp at u=$u", front in SNOWDRIFT_MIN_HEIGHT_DP..SNOWDRIFT_MAX_HEIGHT_DP)
                assertTrue(
                    "Light back shadow $lightBack should stay conformed in [$front, $SNOWDRIFT_LIGHT_MAX_HEIGHT_DP] dp at u=$u",
                    lightBack in front..SNOWDRIFT_LIGHT_MAX_HEIGHT_DP,
                )
                assertTrue("Combined $combined out of [2, 5] dp at u=$u", combined in SNOWDRIFT_MIN_HEIGHT_DP..SNOWDRIFT_MAX_HEIGHT_DP)

                minSample = minOf(minSample, front)
                maxSample = maxOf(maxSample, combined)
            }

            // Undulation must be natural (non-flat) yet slender.
            assertTrue("Expected natural undulation variation", maxSample - minSample >= 0.8f)

            // Static profile: repeated reads return exact same height.
            assertEquals(profile.frontHeightDp(0.37f), profile.frontHeightDp(0.37f), 0f)
            assertEquals(profile.backHeightDp(0.63f), profile.backHeightDp(0.63f), 0f)

            // Rounded corner boundaries stay softly tapered well below the 8dp card corner radius.
            listOf(-0.2f, 0f, 1f, 1.2f).forEach { edgeU ->
                val edgeBack = profile.backHeightDp(edgeU)
                val edgeFront = profile.frontHeightDp(edgeU)
                val edgeLightBack = profile.lightBackHeightDp(edgeU)
                assertTrue(edgeBack in SNOWDRIFT_MIN_HEIGHT_DP..SNOWDRIFT_CORNER_MAX_HEIGHT_DP)
                assertTrue(edgeFront in SNOWDRIFT_MIN_HEIGHT_DP..SNOWDRIFT_CORNER_MAX_HEIGHT_DP)
                assertTrue(edgeLightBack in edgeFront..SNOWDRIFT_LIGHT_MAX_HEIGHT_DP)
                assertTrue(edgeBack < SNOW_CARD_CORNER_RADIUS_DP)
                assertTrue(edgeFront < SNOW_CARD_CORNER_RADIUS_DP)
                assertTrue(edgeLightBack < SNOW_CARD_CORNER_RADIUS_DP)
            }
        }

        // Different seeds generate distinct natural profiles.
        val profileA = SnowdriftProfile(Random(101))
        val profileB = SnowdriftProfile(Random(202))
        val anyDifference = sampledPositions.any { u ->
            abs(profileA.backHeightDp(u) - profileB.backHeightDp(u)) > 0.15f
        }
        assertTrue("Expected distinct random undulation profiles across seeds", anyDifference)
    }

    @Test
    fun sleighEdgeAlphaFadesSmoothlyAtStartAndEnd() {
        assertEquals(0f, computeSleighEdgeAlpha(-0.1f), 0.0001f)
        assertEquals(0f, computeSleighEdgeAlpha(0f), 0.0001f)
        assertEquals(0.5f, computeSleighEdgeAlpha(SLEIGH_FADE_IN_FRACTION * 0.5f), 0.001f)
        assertEquals(1f, computeSleighEdgeAlpha(SLEIGH_FADE_IN_FRACTION), 0.0001f)
        assertEquals(1f, computeSleighEdgeAlpha(0.5f), 0.0001f)
        assertEquals(1f, computeSleighEdgeAlpha(1f - SLEIGH_FADE_OUT_FRACTION), 0.0001f)
        assertEquals(0.5f, computeSleighEdgeAlpha(1f - SLEIGH_FADE_OUT_FRACTION * 0.5f), 0.001f)
        assertEquals(0f, computeSleighEdgeAlpha(1f), 0.0001f)
        assertEquals(0f, computeSleighEdgeAlpha(1.1f), 0.0001f)

        var prevFadeIn = 0f
        for (i in 1..10) {
            val p = SLEIGH_FADE_IN_FRACTION * (i / 10f)
            val alpha = computeSleighEdgeAlpha(p)
            assertTrue("Expected monotonic fade-in at p=$p", alpha > prevFadeIn)
            prevFadeIn = alpha
        }

        var prevFadeOut = 1f
        for (i in 1..10) {
            val p = (1f - SLEIGH_FADE_OUT_FRACTION) + SLEIGH_FADE_OUT_FRACTION * (i / 10f)
            val alpha = computeSleighEdgeAlpha(p)
            assertTrue("Expected monotonic fade-out at p=$p", alpha < prevFadeOut)
            prevFadeOut = alpha
        }
    }

    @Test
    fun sleighControllerRespectsRareRandomIntervalsInReleaseAndDebug() {
        val seeds = listOf(1, 7, 19, 42, 73, 128, 256, 999)

        seeds.forEach { seed ->
            val releaseController = SleighFlybyController(Random(seed), isDebug = false)
            assertFalse(releaseController.isFlying)
            assertTrue(
                "Release initial delay ${releaseController.cooldownRemainingSeconds} out of [20, 45]",
                releaseController.cooldownRemainingSeconds in
                    SLEIGH_INITIAL_DELAY_MIN_SECONDS..SLEIGH_INITIAL_DELAY_MAX_SECONDS,
            )

            advanceUntilFlying(releaseController, maxSeconds = 46f)
            assertTrue(releaseController.isFlying)
            assertTrue(
                "Duration ${releaseController.flightDurationSeconds} out of [3.8, 5.5]",
                releaseController.flightDurationSeconds in
                    SLEIGH_FLIGHT_DURATION_MIN_SECONDS..SLEIGH_FLIGHT_DURATION_MAX_SECONDS,
            )
            assertTrue(releaseController.visualScale in SLEIGH_SCALE_MIN..SLEIGH_SCALE_MAX)
            val logicalWidthDp = SLEIGH_WIDTH_DP * releaseController.visualScale
            val logicalHeightDp = SLEIGH_HEIGHT_DP * releaseController.visualScale
            assertTrue("Logical width $logicalWidthDp out of [48, 56] dp", logicalWidthDp in 48f..56f)
            assertTrue("Logical height $logicalHeightDp out of [14, 18] dp", logicalHeightDp in 14f..18f)
            assertTrue(
                releaseController.activeStardustCount in SLEIGH_MIN_STARDUST_COUNT..SLEIGH_MAX_STARDUST_COUNT,
            )

            advanceUntilLanded(releaseController, maxSeconds = 6f)
            assertFalse(releaseController.isFlying)
            assertTrue(
                "Release cooldown ${releaseController.cooldownRemainingSeconds} out of [60, 150]",
                releaseController.cooldownRemainingSeconds in
                    SLEIGH_NEXT_INTERVAL_MIN_SECONDS..SLEIGH_NEXT_INTERVAL_MAX_SECONDS,
            )

            val debugController = SleighFlybyController(Random(seed), isDebug = true)
            assertTrue(
                "Debug initial delay ${debugController.cooldownRemainingSeconds} out of [4, 9]",
                debugController.cooldownRemainingSeconds in
                    SLEIGH_DEBUG_INITIAL_DELAY_MIN_SECONDS..SLEIGH_DEBUG_INITIAL_DELAY_MAX_SECONDS,
            )
            advanceUntilFlying(debugController, maxSeconds = 10f)
            assertTrue(debugController.isFlying)
            advanceUntilLanded(debugController, maxSeconds = 6f)
            assertFalse(debugController.isFlying)
            assertTrue(
                "Debug cooldown ${debugController.cooldownRemainingSeconds} out of [14, 28]",
                debugController.cooldownRemainingSeconds in
                    SLEIGH_DEBUG_NEXT_INTERVAL_MIN_SECONDS..SLEIGH_DEBUG_NEXT_INTERVAL_MAX_SECONDS,
            )
        }
    }

    @Test
    fun sleighControllerCoversBothDirectionsAndDualModes() {
        val controller = SleighFlybyController(Random(2026), isDebug = true)
        val width = 360f
        val sleighWidthPx = SLEIGH_WIDTH_DP * 2f

        var leftToRightCount = 0
        var rightToLeftCount = 0
        var skyCount = 0
        var glideCount = 0

        repeat(60) {
            advanceUntilFlying(controller, maxSeconds = 30f)
            assertTrue(controller.isFlying)

            val startX = controller.xAt(0f, width, sleighWidthPx)
            val midX = controller.xAt(0.5f, width, sleighWidthPx)
            val endX = controller.xAt(1f, width, sleighWidthPx)
            when (controller.direction) {
                SleighDirection.LEFT_TO_RIGHT -> {
                    leftToRightCount++
                    assertTrue(startX < 0f && midX > startX && endX > width)
                }
                SleighDirection.RIGHT_TO_LEFT -> {
                    rightToLeftCount++
                    assertTrue(startX > width && midX < startX && endX < 0f)
                }
            }

            when (controller.mode) {
                SleighMode.SKY_FLYBY -> {
                    skyCount++
                    var minY = Float.MAX_VALUE
                    var maxY = -Float.MAX_VALUE
                    for (step in 0..40) {
                        val p = step / 40f
                        val yFraction = controller.yFractionAt(p)
                        assertTrue(
                            "Sky altitude $yFraction out of [0.18, 0.45]",
                            yFraction in SLEIGH_MIN_ALTITUDE_FRACTION..SLEIGH_MAX_ALTITUDE_FRACTION,
                        )
                        minY = minOf(minY, yFraction)
                        maxY = maxOf(maxY, yFraction)
                    }
                    assertTrue("Expected gentle arc/bob variation in sky mode", maxY - minY > 0.01f)
                    assertTrue(
                        controller.activeStardustCount in SLEIGH_MIN_STARDUST_COUNT..SLEIGH_MAX_STARDUST_COUNT,
                    )
                    for (i in 0 until controller.activeStardustCount) {
                        assertTrue(controller.stardustAt(i).isGoldSparkle)
                    }
                }
                SleighMode.SNOW_GLIDE -> {
                    glideCount++
                    assertTrue(
                        controller.activeStardustCount in SLEIGH_MIN_STARDUST_COUNT..SLEIGH_GLIDE_MAX_SPRAY_COUNT,
                    )
                    var snowSprayCount = 0
                    var goldGlintCount = 0
                    for (i in 0 until controller.activeStardustCount) {
                        if (controller.stardustAt(i).isGoldSparkle) {
                            goldGlintCount++
                        } else {
                            snowSprayCount++
                        }
                    }
                    assertTrue("Expected white snow spray particles in glide mode", snowSprayCount >= 4)
                    assertTrue("Expected subtle gold glint particles in glide mode", goldGlintCount >= 1)
                }
            }

            advanceUntilLanded(controller, maxSeconds = 6f)
        }

        assertTrue("Expected LEFT_TO_RIGHT flights (got $leftToRightCount)", leftToRightCount > 10)
        assertTrue("Expected RIGHT_TO_LEFT flights (got $rightToLeftCount)", rightToLeftCount > 10)
        assertTrue("Expected SKY_FLYBY appearances (got $skyCount)", skyCount in 20..45)
        assertTrue("Expected SNOW_GLIDE appearances (got $glideCount)", glideCount in 15..40)
    }

    @Test
    fun sleighSnowGlideHugsSnowdriftCrestAndAlignsLocalSlope() {
        val controller = SleighFlybyController(Random(17), isDebug = true)
        val profile = SnowdriftProfile(Random(33))
        val width = 360f
        val height = 200f
        val density = 2f

        var verifiedLeftToRight = false
        var verifiedRightToLeft = false
        var attempts = 0
        while ((!verifiedLeftToRight || !verifiedRightToLeft) && attempts < 40) {
            attempts++
            advanceUntilFlying(controller, maxSeconds = 30f)
            if (controller.mode == SleighMode.SNOW_GLIDE) {
                val sleighWidthPx = SLEIGH_WIDTH_DP * density * controller.visualScale
                val sleighHeightPx = SLEIGH_HEIGHT_DP * density * controller.visualScale
                var sawNonZeroSlope = false

                for (i in 1..19) {
                    val p = i / 20f
                    val x = controller.xAt(p, width, sleighWidthPx)
                    val surfaceY = controller.snowSurfaceYAt(x, width, height, density, profile)
                    assertTrue(
                        "Snow surface $surfaceY outside drift band",
                        surfaceY in (height - SNOWDRIFT_MAX_HEIGHT_DP * density)..(height - SNOWDRIFT_MIN_HEIGHT_DP * density),
                    )

                    val centerY = controller.centerYAt(
                        progressSample = p,
                        width = width,
                        height = height,
                        density = density,
                        sleighWidthPx = sleighWidthPx,
                        sleighHeightPx = sleighHeightPx,
                        snowdriftProfile = profile,
                    )
                    val runnerBottomY =
                        centerY + (SLEIGH_RUNNER_BOTTOM_V - 0.5f) * sleighHeightPx - SLEIGH_RUNNER_NESTLE_DP * density
                    assertEquals(surfaceY, runnerBottomY, 0.01f)

                    val pitchDeg = controller.pitchDegreesAt(
                        progressSample = p,
                        width = width,
                        height = height,
                        density = density,
                        sleighWidthPx = sleighWidthPx,
                        snowdriftProfile = profile,
                    )
                    assertTrue(
                        "Glide pitch $pitchDeg exceeded bound",
                        abs(pitchDeg) <= SLEIGH_GLIDE_MAX_PITCH_DEGREES,
                    )

                    // Compare pitch sign against sampled local terrain slope dy/dx.
                    val clampedX = x.coerceIn(0f, width)
                    val halfSpan = (sleighWidthPx * 0.28f).coerceIn(4f, width * 0.12f)
                    val xLeft = (clampedX - halfSpan).coerceAtLeast(0f)
                    val xRight = (clampedX + halfSpan).coerceAtMost(width)
                    val yDelta =
                        controller.snowSurfaceYAt(xRight, width, height, density, profile) -
                            controller.snowSurfaceYAt(xLeft, width, height, density, profile)
                    if (abs(yDelta) > 0.25f) {
                        sawNonZeroSlope = true
                        assertTrue(
                            "Expected pitch $pitchDeg to match terrain slope sign (yDelta=$yDelta)",
                            pitchDeg * yDelta > 0f,
                        )
                    }
                }

                assertTrue("Expected measurable slope along snowdrift contour", sawNonZeroSlope)
                if (controller.direction == SleighDirection.LEFT_TO_RIGHT) {
                    verifiedLeftToRight = true
                } else {
                    verifiedRightToLeft = true
                }
            }
            advanceUntilLanded(controller, maxSeconds = 6f)
        }

        assertTrue("Expected at least one LEFT_TO_RIGHT snow glide", verifiedLeftToRight)
        assertTrue("Expected at least one RIGHT_TO_LEFT snow glide", verifiedRightToLeft)
    }

    @Test
    fun sleighControllerSkipsAndCancelsWhenDisabledOrPowerSave() {
        val disabledController = SleighFlybyController(Random(55), isDebug = true)
        repeat(4000) {
            disabledController.step(dtSeconds = 0.05f, enabled = false)
            assertFalse(disabledController.isFlying)
            assertEquals(0f, disabledController.edgeAlpha(), 0.0001f)
        }

        val interruptingController = SleighFlybyController(Random(88), isDebug = true)
        advanceUntilFlying(interruptingController, maxSeconds = 10f)
        repeat(15) {
            interruptingController.step(dtSeconds = 0.05f, enabled = true)
        }
        assertTrue(interruptingController.isFlying)
        assertTrue(interruptingController.edgeAlpha() > 0f)

        // Entering power-save or animations-off immediately clears an active crossing.
        interruptingController.step(dtSeconds = 0.05f, enabled = false)
        assertFalse(interruptingController.isFlying)
        assertEquals(0f, interruptingController.edgeAlpha(), 0.0001f)
        assertTrue(
            interruptingController.cooldownRemainingSeconds in
                SLEIGH_DEBUG_NEXT_INTERVAL_MIN_SECONDS..SLEIGH_DEBUG_NEXT_INTERVAL_MAX_SECONDS,
        )

        // Remains inactive while disabled.
        repeat(1000) {
            interruptingController.step(dtSeconds = 0.05f, enabled = false)
            assertFalse(interruptingController.isFlying)
        }
    }

    private fun advanceUntilFlying(
        controller: SleighFlybyController,
        maxSeconds: Float,
    ) {
        val maxSteps = (maxSeconds / 0.05f).toInt() + 10
        repeat(maxSteps) {
            if (controller.isFlying) return
            controller.step(dtSeconds = 0.05f, enabled = true)
        }
    }

    private fun advanceUntilLanded(
        controller: SleighFlybyController,
        maxSeconds: Float,
    ) {
        val maxSteps = (maxSeconds / 0.05f).toInt() + 10
        repeat(maxSteps) {
            if (!controller.isFlying) return
            controller.step(dtSeconds = 0.05f, enabled = true)
        }
    }

    private fun millis(
        timeZone: TimeZone,
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int,
        millisecond: Int,
    ): Long = Calendar.getInstance(timeZone).apply {
        clear()
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month)
        set(Calendar.DAY_OF_MONTH, day)
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, second)
        set(Calendar.MILLISECOND, millisecond)
    }.timeInMillis
}
