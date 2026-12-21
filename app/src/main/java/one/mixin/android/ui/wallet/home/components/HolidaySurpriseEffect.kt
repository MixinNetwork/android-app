package one.mixin.android.ui.wallet.home.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RadialGradient
import android.graphics.Shader
import android.icu.util.ChineseCalendar
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import one.mixin.android.BuildConfig
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

@Composable
internal fun Modifier.holidaySurpriseEffect(
    timeProvider: () -> Long = System::currentTimeMillis,
): Modifier {
    val context = LocalContext.current
    val isInspection = LocalInspectionMode.current
    val isDarkTheme = !MaterialTheme.colors.isLight
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestTimeProvider by rememberUpdatedState(timeProvider)

    var type by remember { mutableStateOf(SurpriseType.from(latestTimeProvider())) }
    var motionPolicy by remember {
        mutableStateOf(if (isInspection) SnowMotionPolicy.FULL else readSnowMotionPolicy(context))
    }

    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            type = SurpriseType.from(latestTimeProvider())
            if (!isInspection) {
                motionPolicy = readSnowMotionPolicy(context)
            }
        }
    }

    if (type == SurpriseType.CHRISTMAS && !isInspection) {
        DisposableEffect(context) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    if (intent.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) {
                        motionPolicy = readSnowMotionPolicy(context)
                    }
                }
            }
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            onDispose {
                try {
                    context.unregisterReceiver(receiver)
                } catch (_: IllegalArgumentException) {
                }
            }
        }
    }

    val activeType = type ?: return this
    if (motionPolicy == SnowMotionPolicy.DISABLED) return this

    val effect = remember(activeType) {
        when (activeType) {
            SurpriseType.CHRISTMAS -> ChristmasSnowEffect()
            SurpriseType.CHINESE_NEW_YEAR -> FireworksEffect()
        }
    }
    var frameTimeMillis by remember(activeType) { mutableLongStateOf(0L) }

    LaunchedEffect(effect, lifecycle, motionPolicy) {
        val minIntervalMillis = if (activeType == SurpriseType.CHRISTMAS) {
            snowLayerConfigFor(motionPolicy).minFrameIntervalMillis
        } else {
            0L
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            effect.onResume()
            var lastEmittedFrame = 0L
            while (true) {
                withFrameMillis { now ->
                    if (minIntervalMillis <= 0L || lastEmittedFrame == 0L || now - lastEmittedFrame >= minIntervalMillis) {
                        lastEmittedFrame = now
                        frameTimeMillis = now
                    }
                }
            }
        }
    }

    return drawBehind {
        if (size.width > 0f && size.height > 0f) {
            effect.draw(
                scope = this,
                frameTimeMillis = frameTimeMillis,
                isDarkTheme = isDarkTheme,
                motionPolicy = motionPolicy,
            )
        }
    }
}

internal enum class SurpriseType {
    CHRISTMAS,
    CHINESE_NEW_YEAR,
    ;

    companion object {
        fun from(
            timeInMillis: Long,
            timeZone: TimeZone = TimeZone.getDefault(),
        ): SurpriseType? =
            when {
                isChristmasWindow(timeInMillis, timeZone) -> CHRISTMAS
                isChineseNewYear(timeInMillis) -> CHINESE_NEW_YEAR
                else -> null
            }

        private fun isChineseNewYear(timeInMillis: Long): Boolean {
            val current = ChineseCalendar().apply {
                this.timeInMillis = timeInMillis
            }
            val year = current.get(ChineseCalendar.EXTENDED_YEAR)

            return when (current.get(ChineseCalendar.MONTH)) {
                0 -> {
                    val newYearDay = ChineseCalendar().apply {
                        clear()
                        set(ChineseCalendar.EXTENDED_YEAR, year)
                        set(ChineseCalendar.MONTH, 0)
                        set(ChineseCalendar.DAY_OF_MONTH, 1)
                        set(ChineseCalendar.HOUR_OF_DAY, 0)
                        set(ChineseCalendar.MINUTE, 0)
                        set(ChineseCalendar.SECOND, 0)
                        set(ChineseCalendar.MILLISECOND, 0)
                    }
                    val start = newYearDay.timeInMillis
                    val end = start + 6 * MILLIS_PER_DAY
                    timeInMillis in start..end
                }
                11 -> {
                    val nextYearDay = ChineseCalendar().apply {
                        clear()
                        set(ChineseCalendar.EXTENDED_YEAR, year + 1)
                        set(ChineseCalendar.MONTH, 0)
                        set(ChineseCalendar.DAY_OF_MONTH, 1)
                        set(ChineseCalendar.HOUR_OF_DAY, 0)
                        set(ChineseCalendar.MINUTE, 0)
                        set(ChineseCalendar.SECOND, 0)
                        set(ChineseCalendar.MILLISECOND, 0)
                    }
                    val start = nextYearDay.timeInMillis - MILLIS_PER_DAY
                    val end = nextYearDay.timeInMillis + 6 * MILLIS_PER_DAY
                    timeInMillis in start..end
                }
                else -> false
            }
        }
    }
}

/**
 * Christmas snow window: [Dec 24 00:00, next year Jan 4 00:00) in the given local time zone (11 days).
 */
internal fun isChristmasWindow(
    timeInMillis: Long,
    timeZone: TimeZone = TimeZone.getDefault(),
): Boolean {
    val calendar = Calendar.getInstance(timeZone).apply {
        this.timeInMillis = timeInMillis
    }
    val month = calendar.get(Calendar.MONTH)
    val day = calendar.get(Calendar.DAY_OF_MONTH)
    return (month == Calendar.DECEMBER && day >= 24) ||
        (month == Calendar.JANUARY && day in 1..3)
}

internal enum class SnowMotionPolicy {
    FULL,
    REDUCED,
    DISABLED,
}

internal data class SnowLayerConfig(
    val farCount: Int,
    val midCount: Int,
    val nearCount: Int,
    val minFrameIntervalMillis: Long,
    val gustsEnabled: Boolean,
    val sleighEnabled: Boolean,
) {
    val totalCount: Int
        get() = farCount + midCount + nearCount
}

internal fun resolveSnowMotionPolicy(
    animatorDurationScale: Float,
    isPowerSaveMode: Boolean,
): SnowMotionPolicy =
    when {
        animatorDurationScale <= 0f -> SnowMotionPolicy.DISABLED
        isPowerSaveMode -> SnowMotionPolicy.REDUCED
        else -> SnowMotionPolicy.FULL
    }

internal fun snowLayerConfigFor(policy: SnowMotionPolicy): SnowLayerConfig =
    when (policy) {
        SnowMotionPolicy.FULL -> SnowLayerConfig(
            farCount = MAX_FAR_PARTICLES,
            midCount = MAX_MID_PARTICLES,
            nearCount = MAX_NEAR_PARTICLES,
            minFrameIntervalMillis = 0L,
            gustsEnabled = true,
            sleighEnabled = true,
        )
        SnowMotionPolicy.REDUCED -> SnowLayerConfig(
            farCount = MAX_FAR_PARTICLES / 2,
            midCount = MAX_MID_PARTICLES / 2,
            nearCount = MAX_NEAR_PARTICLES / 2,
            minFrameIntervalMillis = 33L,
            gustsEnabled = false,
            sleighEnabled = false,
        )
        SnowMotionPolicy.DISABLED -> SnowLayerConfig(
            farCount = 0,
            midCount = 0,
            nearCount = 0,
            minFrameIntervalMillis = Long.MAX_VALUE,
            gustsEnabled = false,
            sleighEnabled = false,
        )
    }

private fun readSnowMotionPolicy(context: Context): SnowMotionPolicy {
    val animatorScale = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
    }.getOrDefault(1f)
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val isPowerSaveMode = powerManager?.isPowerSaveMode == true
    return resolveSnowMotionPolicy(
        animatorDurationScale = animatorScale,
        isPowerSaveMode = isPowerSaveMode,
    )
}

/**
 * Smooth edge alpha multiplier: fades particles in as they drift past the top edge and fades
 * them out smoothly over the bottom 20% of the card height.
 */
internal fun computeSnowEdgeAlpha(
    y: Float,
    height: Float,
    halfSize: Float,
): Float {
    if (height <= 0f || y >= height || y <= -halfSize) return 0f

    val topFade = if (halfSize > 0f && y < halfSize) {
        smoothStep(((y + halfSize) / (halfSize * 2f)).coerceIn(0f, 1f))
    } else {
        1f
    }

    val fadeStartY = height * (1f - SNOW_BOTTOM_FADE_FRACTION)
    val bottomFade = if (y > fadeStartY) {
        val fadeRange = height * SNOW_BOTTOM_FADE_FRACTION
        smoothStep(((height - y) / fadeRange).coerceIn(0f, 1f))
    } else {
        1f
    }

    return topFade * bottomFade
}

/**
 * Static bottom snowdrift height profile in dp: slender 2.0-5.0 dp naturally undulating snow rim
 * that tapers softly into the card's bottom rounded corners without obscuring card content.
 */
internal class SnowdriftProfile(
    random: Random = Random.Default,
) {
    private val backPhase1 = random.nextFloat() * TWO_PI
    private val backPhase2 = random.nextFloat() * TWO_PI
    private val backPhase3 = random.nextFloat() * TWO_PI
    private val backPhase4 = random.nextFloat() * TWO_PI

    private val frontPhase1 = random.nextFloat() * TWO_PI
    private val frontPhase2 = random.nextFloat() * TWO_PI
    private val frontPhase3 = random.nextFloat() * TWO_PI
    private val frontPhase4 = random.nextFloat() * TWO_PI

    fun backHeightDp(u: Float): Float {
        val clampedU = u.coerceIn(0f, 1f)
        val wave = normalizedWave(clampedU, backPhase1, backPhase2, backPhase3, backPhase4)
        val rawHeight = SNOWDRIFT_BACK_MIN_DP + (SNOWDRIFT_MAX_HEIGHT_DP - SNOWDRIFT_BACK_MIN_DP) * wave
        return applyCornerTaper(clampedU, rawHeight)
    }

    fun frontHeightDp(u: Float): Float {
        val clampedU = u.coerceIn(0f, 1f)
        val wave = normalizedWave(clampedU, frontPhase1, frontPhase2, frontPhase3, frontPhase4)
        val rawHeight = SNOWDRIFT_MIN_HEIGHT_DP + (SNOWDRIFT_FRONT_MAX_DP - SNOWDRIFT_MIN_HEIGHT_DP) * wave
        return applyCornerTaper(clampedU, rawHeight)
    }

    fun lightBackHeightDp(u: Float): Float {
        val clampedU = u.coerceIn(0f, 1f)
        val frontHeight = frontHeightDp(clampedU)
        val edgeDist = min(clampedU, 1f - clampedU)
        val edgeFactor = smoothStep((edgeDist / SNOWDRIFT_CORNER_TAPER_FRACTION).coerceIn(0f, 1f))
        val liftWave = (sin(clampedU * 2.3f * PI.toFloat() + frontPhase2) + 1f) * 0.5f
        val softLift = (
            SNOWDRIFT_LIGHT_BACK_MIN_LIFT_DP +
                (SNOWDRIFT_LIGHT_BACK_MAX_LIFT_DP - SNOWDRIFT_LIGHT_BACK_MIN_LIFT_DP) * liftWave
            ) * (0.4f + 0.6f * edgeFactor)
        return (frontHeight + softLift).coerceIn(frontHeight, SNOWDRIFT_LIGHT_MAX_HEIGHT_DP)
    }

    fun maxHeightDp(u: Float): Float = maxOf(backHeightDp(u), frontHeightDp(u))

    private fun normalizedWave(
        u: Float,
        p1: Float,
        p2: Float,
        p3: Float,
        p4: Float,
    ): Float {
        val raw =
            0.38f * sin(u * 2.3f * PI.toFloat() + p1) +
                0.28f * sin(u * 4.7f * PI.toFloat() + p2) +
                0.20f * sin(u * 8.1f * PI.toFloat() + p3) +
                0.14f * sin(u * 13.4f * PI.toFloat() + p4)
        return ((raw + 1f) * 0.5f).coerceIn(0f, 1f)
    }

    private fun applyCornerTaper(
        u: Float,
        heightDp: Float,
    ): Float {
        val edgeDist = min(u, 1f - u)
        val edgeFactor = smoothStep((edgeDist / SNOWDRIFT_CORNER_TAPER_FRACTION).coerceIn(0f, 1f))
        val edgeCapped = min(heightDp, SNOWDRIFT_CORNER_MAX_HEIGHT_DP)
        return (edgeCapped + (heightDp - edgeCapped) * edgeFactor)
            .coerceIn(SNOWDRIFT_MIN_HEIGHT_DP, SNOWDRIFT_MAX_HEIGHT_DP)
    }
}

private fun smoothStep(t: Float): Float = t * t * (3f - 2f * t)

internal enum class SnowLayer {
    FAR,
    MID,
    NEAR,
}

internal enum class SnowSpriteKind {
    SOFT_DOT,
    HALO_CRYSTAL,
    BRANCHED_SNOWFLAKE,
    STAR_DOT,
}

internal enum class SnowTintRole {
    PRIMARY,
    SECONDARY,
    TERTIARY,
}

internal class SnowParticle(
    val layer: SnowLayer,
    val spriteKind: SnowSpriteKind,
    val tintRole: SnowTintRole,
) {
    var x: Float = 0f
    var y: Float = 0f
    var sizeDp: Float = 0f
    var fallSpeedDpPerSec: Float = 0f
    var alphaFactor: Float = 0f
    var swayAmplitudeDpPerSec: Float = 0f
    var swayFrequency: Float = 0f
    var swayPhase: Float = 0f
    var rotationDeg: Float = 0f
    var rotationSpeedDegPerSec: Float = 0f
}

internal class SnowWindField(
    private val random: Random = Random.Default,
) {
    var currentWindDpPerSec: Float = 0f
        private set
    var targetWindDpPerSec: Float = 0f
        private set

    private var smoothedTargetDpPerSec: Float = 0f
    private var timeUntilNextShiftSeconds: Float = 0f
    private var elapsedSeconds: Float = 0f
    private var consecutiveSameSignCount: Int = 0
    private var lastNonZeroSign: Int = 0
    private val wavePhaseA: Float = random.nextFloat() * TWO_PI
    private val wavePhaseB: Float = random.nextFloat() * TWO_PI
    private val wavePhaseC: Float = random.nextFloat() * TWO_PI
    private var initialized: Boolean = false

    fun step(
        dtSeconds: Float,
        gustsEnabled: Boolean,
    ): Float {
        val clampedDt = dtSeconds.coerceIn(0f, MAX_FRAME_DELTA_SECONDS)
        if (clampedDt <= 0f) return currentWindDpPerSec

        if (!gustsEnabled) {
            targetWindDpPerSec = 0f
            val decay = 1f - exp(-clampedDt * WIND_POWER_SAVE_DAMPING)
            smoothedTargetDpPerSec += (0f - smoothedTargetDpPerSec) * decay
            currentWindDpPerSec += (0f - currentWindDpPerSec) * decay
            if (abs(currentWindDpPerSec) < 0.01f) {
                currentWindDpPerSec = 0f
                smoothedTargetDpPerSec = 0f
            }
            return currentWindDpPerSec
        }

        if (!initialized) {
            pickNextTarget()
            initialized = true
        }

        elapsedSeconds += clampedDt
        timeUntilNextShiftSeconds -= clampedDt
        if (timeUntilNextShiftSeconds <= 0f) {
            pickNextTarget()
        }

        val targetBlend = 1f - exp(-clampedDt * WIND_TARGET_DAMPING)
        smoothedTargetDpPerSec += (targetWindDpPerSec - smoothedTargetDpPerSec) * targetBlend

        val waveDpPerSec =
            sin(elapsedSeconds * 0.43f + wavePhaseA) * 4.2f +
                sin(elapsedSeconds * 0.91f + wavePhaseB) * 2.1f +
                sin(elapsedSeconds * 0.19f + wavePhaseC) * 2.7f

        val desiredWind = (smoothedTargetDpPerSec + waveDpPerSec)
            .coerceIn(-MAX_WIND_DP_PER_SEC, MAX_WIND_DP_PER_SEC)
        val responseBlend = 1f - exp(-clampedDt * WIND_RESPONSE_DAMPING)
        currentWindDpPerSec = (currentWindDpPerSec + (desiredWind - currentWindDpPerSec) * responseBlend)
            .coerceIn(-MAX_WIND_DP_PER_SEC, MAX_WIND_DP_PER_SEC)
        return currentWindDpPerSec
    }

    private fun pickNextTarget() {
        val roll = random.nextFloat()
        val isGust = roll < WIND_GUST_PROBABILITY
        val nextSign = when {
            !isGust && roll < WIND_GUST_PROBABILITY + WIND_CALM_PROBABILITY -> 0
            lastNonZeroSign != 0 && consecutiveSameSignCount >= 2 -> -lastNonZeroSign
            random.nextBoolean() -> 1
            else -> -1
        }

        if (nextSign == 0) {
            targetWindDpPerSec = nextRange(-WIND_CALM_MAX_DP_PER_SEC, WIND_CALM_MAX_DP_PER_SEC)
            timeUntilNextShiftSeconds = nextRange(WIND_CYCLE_MIN_SECONDS, WIND_CYCLE_MAX_SECONDS * 0.75f)
            consecutiveSameSignCount = 0
        } else {
            val speed = if (isGust) {
                nextRange(WIND_GUST_MIN_DP_PER_SEC, WIND_GUST_MAX_DP_PER_SEC)
            } else {
                nextRange(WIND_BREEZE_MIN_DP_PER_SEC, WIND_BREEZE_MAX_DP_PER_SEC)
            }
            targetWindDpPerSec = nextSign * speed
            timeUntilNextShiftSeconds = if (isGust) {
                nextRange(WIND_CYCLE_MIN_SECONDS, WIND_GUST_MAX_DURATION_SECONDS)
            } else {
                nextRange(WIND_CYCLE_MIN_SECONDS, WIND_CYCLE_MAX_SECONDS)
            }
            if (nextSign == lastNonZeroSign) {
                consecutiveSameSignCount++
            } else {
                lastNonZeroSign = nextSign
                consecutiveSameSignCount = 1
            }
        }
    }

    private fun nextRange(minValue: Float, maxValue: Float): Float =
        minValue + random.nextFloat() * (maxValue - minValue)
}

internal class SnowSimulation(
    private val random: Random = Random.Default,
) {
    private val farPool = Array(MAX_FAR_PARTICLES) { index ->
        SnowParticle(
            layer = SnowLayer.FAR,
            spriteKind = SnowSpriteKind.SOFT_DOT,
            tintRole = if (index % 3 == 0) SnowTintRole.SECONDARY else SnowTintRole.TERTIARY,
        )
    }
    private val midPool = Array(MAX_MID_PARTICLES) { index ->
        val isHaloCrystal = index % 5 < 3
        val tintRole = when (index % 3) {
            0 -> SnowTintRole.PRIMARY
            1 -> SnowTintRole.SECONDARY
            else -> SnowTintRole.TERTIARY
        }
        SnowParticle(
            layer = SnowLayer.MID,
            spriteKind = if (isHaloCrystal) SnowSpriteKind.HALO_CRYSTAL else SnowSpriteKind.SOFT_DOT,
            tintRole = tintRole,
        )
    }
    private val nearPool = Array(MAX_NEAR_PARTICLES) { index ->
        val isStarDot = index % 4 == 3
        SnowParticle(
            layer = SnowLayer.NEAR,
            spriteKind = if (isStarDot) SnowSpriteKind.STAR_DOT else SnowSpriteKind.BRANCHED_SNOWFLAKE,
            tintRole = if (isStarDot || index % 3 == 2) SnowTintRole.SECONDARY else SnowTintRole.PRIMARY,
        )
    }
    private val windField = SnowWindField(random)

    var activeFarCount: Int = 0
        private set
    var activeMidCount: Int = 0
        private set
    var activeNearCount: Int = 0
        private set

    val activeTotalCount: Int
        get() = activeFarCount + activeMidCount + activeNearCount

    val currentWindDpPerSec: Float
        get() = windField.currentWindDpPerSec

    private var gustsEnabled = true
    private var initialized = false
    private var elapsedSeconds = 0f

    fun sync(
        width: Float,
        height: Float,
        density: Float,
        policy: SnowMotionPolicy,
    ) {
        val config = snowLayerConfigFor(policy)
        activeFarCount = config.farCount.coerceAtMost(farPool.size)
        activeMidCount = config.midCount.coerceAtMost(midPool.size)
        activeNearCount = config.nearCount.coerceAtMost(nearPool.size)
        gustsEnabled = config.gustsEnabled
        if (!initialized && width > 0f && height > 0f) {
            for (i in farPool.indices) {
                resetParticle(farPool[i], width, height, density, initialDistribution = true)
            }
            for (i in midPool.indices) {
                resetParticle(midPool[i], width, height, density, initialDistribution = true)
            }
            for (i in nearPool.indices) {
                resetParticle(nearPool[i], width, height, density, initialDistribution = true)
            }
            initialized = true
        }
    }

    fun step(
        dtSeconds: Float,
        width: Float,
        height: Float,
        density: Float,
    ) {
        if (!initialized || width <= 0f || height <= 0f) return
        val clampedDt = dtSeconds.coerceIn(0f, MAX_FRAME_DELTA_SECONDS)
        if (clampedDt <= 0f) return

        elapsedSeconds += clampedDt
        val globalWindDpPerSec = windField.step(clampedDt, gustsEnabled)

        stepLayer(farPool, activeFarCount, clampedDt, width, height, density, globalWindDpPerSec, FAR_WIND_WEIGHT)
        stepLayer(midPool, activeMidCount, clampedDt, width, height, density, globalWindDpPerSec, MID_WIND_WEIGHT)
        stepLayer(nearPool, activeNearCount, clampedDt, width, height, density, globalWindDpPerSec, NEAR_WIND_WEIGHT)
    }

    inline fun forEachFarParticle(action: (SnowParticle) -> Unit) {
        for (i in 0 until activeFarCount) {
            action(farPool[i])
        }
    }

    inline fun forEachMidParticle(action: (SnowParticle) -> Unit) {
        for (i in 0 until activeMidCount) {
            action(midPool[i])
        }
    }

    inline fun forEachNearParticle(action: (SnowParticle) -> Unit) {
        for (i in 0 until activeNearCount) {
            action(nearPool[i])
        }
    }

    internal fun activeFarParticles(): List<SnowParticle> = farPool.take(activeFarCount)

    internal fun activeMidParticles(): List<SnowParticle> = midPool.take(activeMidCount)

    internal fun activeNearParticles(): List<SnowParticle> = nearPool.take(activeNearCount)

    private fun stepLayer(
        pool: Array<SnowParticle>,
        count: Int,
        dtSeconds: Float,
        width: Float,
        height: Float,
        density: Float,
        globalWindDpPerSec: Float,
        windScale: Float,
    ) {
        for (i in 0 until count) {
            val particle = pool[i]
            val halfSize = particle.sizeDp * density * 0.5f
            val swayDpPerSec =
                sin(elapsedSeconds * particle.swayFrequency + particle.swayPhase) *
                    particle.swayAmplitudeDpPerSec

            particle.x += (globalWindDpPerSec * windScale + swayDpPerSec) * density * dtSeconds
            particle.y += particle.fallSpeedDpPerSec * density * dtSeconds
            if (particle.rotationSpeedDegPerSec != 0f) {
                particle.rotationDeg = (particle.rotationDeg + particle.rotationSpeedDegPerSec * dtSeconds) % 360f
            }

            if (particle.x < -halfSize) {
                particle.x += width + halfSize * 2f
            } else if (particle.x > width + halfSize) {
                particle.x -= width + halfSize * 2f
            }

            if (particle.y > height + halfSize) {
                resetParticle(particle, width, height, density, initialDistribution = false)
            }
        }
    }

    private fun resetParticle(
        particle: SnowParticle,
        width: Float,
        height: Float,
        density: Float,
        initialDistribution: Boolean,
    ) {
        when (particle.layer) {
            SnowLayer.FAR -> {
                particle.sizeDp = nextRange(FAR_MIN_SIZE_DP, FAR_MAX_SIZE_DP)
                particle.fallSpeedDpPerSec = nextRange(FAR_MIN_SPEED_DP_PER_SEC, FAR_MAX_SPEED_DP_PER_SEC)
                particle.swayAmplitudeDpPerSec = nextRange(2.0f, 5.0f)
                particle.swayFrequency = nextRange(0.45f, 0.95f)
                particle.rotationDeg = 0f
                particle.rotationSpeedDegPerSec = 0f
            }
            SnowLayer.MID -> {
                particle.sizeDp = nextRange(MID_MIN_SIZE_DP, MID_MAX_SIZE_DP)
                particle.fallSpeedDpPerSec = nextRange(MID_MIN_SPEED_DP_PER_SEC, MID_MAX_SPEED_DP_PER_SEC)
                particle.swayAmplitudeDpPerSec = nextRange(4.0f, 8.5f)
                particle.swayFrequency = nextRange(0.65f, 1.25f)
                particle.rotationDeg = random.nextFloat() * 360f
                val direction = if (random.nextBoolean()) 1f else -1f
                particle.rotationSpeedDegPerSec =
                    direction * nextRange(MID_MIN_ROTATION_DEG_PER_SEC, MID_MAX_ROTATION_DEG_PER_SEC)
            }
            SnowLayer.NEAR -> {
                particle.sizeDp = nextRange(NEAR_MIN_SIZE_DP, NEAR_MAX_SIZE_DP)
                particle.fallSpeedDpPerSec = nextRange(NEAR_MIN_SPEED_DP_PER_SEC, NEAR_MAX_SPEED_DP_PER_SEC)
                particle.swayAmplitudeDpPerSec = nextRange(6.5f, 12.5f)
                particle.swayFrequency = nextRange(0.85f, 1.55f)
                particle.rotationDeg = random.nextFloat() * 360f
                val direction = if (random.nextBoolean()) 1f else -1f
                particle.rotationSpeedDegPerSec =
                    direction * nextRange(NEAR_MIN_ROTATION_DEG_PER_SEC, NEAR_MAX_ROTATION_DEG_PER_SEC)
            }
        }

        particle.alphaFactor = random.nextFloat()
        particle.swayPhase = random.nextFloat() * TWO_PI
        particle.x = random.nextFloat() * width

        val halfSize = particle.sizeDp * density * 0.5f
        particle.y = if (initialDistribution) {
            random.nextFloat() * height
        } else {
            -halfSize - random.nextFloat() * RESPAWN_TOP_STAGGER_DP * density
        }
    }

    private fun nextRange(minValue: Float, maxValue: Float): Float =
        minValue + random.nextFloat() * (maxValue - minValue)
}

internal enum class SleighDirection {
    LEFT_TO_RIGHT,
    RIGHT_TO_LEFT,
}

internal enum class SleighMode {
    SKY_FLYBY,
    SNOW_GLIDE,
}

internal class SleighStardustSpec {
    var lagFraction: Float = 0f
    var lateralOffsetDp: Float = 0f
    var driftDownDp: Float = 0f
    var kickUpDp: Float = 0f
    var sizeDp: Float = 0f
    var twinklePhase: Float = 0f
    var twinkleSpeed: Float = 0f
    var isStarSprite: Boolean = false
    var isGoldSparkle: Boolean = true
}

/**
 * Smooth edge fade-in and fade-out for a sleigh crossing across normalized progress [0, 1].
 */
internal fun computeSleighEdgeAlpha(progress: Float): Float {
    if (progress <= 0f || progress >= 1f) return 0f
    val fadeIn = if (progress < SLEIGH_FADE_IN_FRACTION) {
        smoothStep((progress / SLEIGH_FADE_IN_FRACTION).coerceIn(0f, 1f))
    } else {
        1f
    }
    val fadeOutStart = 1f - SLEIGH_FADE_OUT_FRACTION
    val fadeOut = if (progress > fadeOutStart) {
        smoothStep(((1f - progress) / SLEIGH_FADE_OUT_FRACTION).coerceIn(0f, 1f))
    } else {
        1f
    }
    return (fadeIn * fadeOut).coerceIn(0f, 1f)
}

/**
 * State machine for rare, highly randomized Santa sleigh & reindeer appearances.
 * Randomly selects between sky flybys (~55%) across the upper 18%-45% band and snow-rim gliding
 * (~45%) hugging the static bottom snowdrift crest. Pauses cleanly with frame stepping and
 * cancels/skips under power-save or disabled-animation policies.
 */
internal class SleighFlybyController(
    private val random: Random = Random.Default,
    private val isDebug: Boolean = BuildConfig.DEBUG,
) {
    var isFlying: Boolean = false
        private set
    var mode: SleighMode = SleighMode.SKY_FLYBY
        private set
    var direction: SleighDirection = SleighDirection.LEFT_TO_RIGHT
        private set
    var progress: Float = 0f
        private set
    var flightDurationSeconds: Float = SLEIGH_FLIGHT_DURATION_MIN_SECONDS
        private set
    var cooldownRemainingSeconds: Float = nextInitialDelaySeconds()
        private set
    var visualScale: Float = 1f
        private set
    var alphaFactor: Float = 0.5f
        private set
    var useWarmTint: Boolean = false
        private set
    var activeStardustCount: Int = 0
        private set

    private var flightElapsedSeconds: Float = 0f
    private var startYFraction: Float = 0.30f
    private var endYFraction: Float = 0.30f
    private var arcLiftFraction: Float = 0.04f
    private var bobAmplitudeFraction: Float = 0.012f
    private var bobCycles: Float = 2.0f
    private var bobPhase: Float = 0f

    private val stardustPool = Array(SLEIGH_MAX_STARDUST_COUNT) { SleighStardustSpec() }

    fun step(
        dtSeconds: Float,
        enabled: Boolean,
    ) {
        if (!enabled) {
            if (isFlying) {
                isFlying = false
                progress = 0f
                flightElapsedSeconds = 0f
                cooldownRemainingSeconds = nextCooldownSeconds()
            }
            return
        }

        val clampedDt = dtSeconds.coerceIn(0f, MAX_FRAME_DELTA_SECONDS)
        if (clampedDt <= 0f) return

        if (!isFlying) {
            cooldownRemainingSeconds -= clampedDt
            if (cooldownRemainingSeconds <= 0f) {
                startFlight()
            }
            return
        }

        flightElapsedSeconds += clampedDt
        progress = (flightElapsedSeconds / flightDurationSeconds).coerceIn(0f, 1f)
        if (flightElapsedSeconds >= flightDurationSeconds) {
            isFlying = false
            progress = 0f
            flightElapsedSeconds = 0f
            cooldownRemainingSeconds = nextCooldownSeconds()
        }
    }

    fun xAt(
        progressSample: Float,
        width: Float,
        sleighWidthPx: Float,
    ): Float {
        val margin = sleighWidthPx * SLEIGH_EDGE_MARGIN_RATIO
        val span = width + margin * 2f
        return when (direction) {
            SleighDirection.LEFT_TO_RIGHT -> -margin + span * progressSample
            SleighDirection.RIGHT_TO_LEFT -> width + margin - span * progressSample
        }
    }

    fun yFractionAt(progressSample: Float): Float {
        val p = progressSample.coerceIn(0f, 1f)
        val linearY = startYFraction + (endYFraction - startYFraction) * p
        val archOffset = -arcLiftFraction * 4f * p * (1f - p)
        val bobOffset = sin(p * bobCycles * TWO_PI + bobPhase) * bobAmplitudeFraction
        return (linearY + archOffset + bobOffset)
            .coerceIn(SLEIGH_MIN_ALTITUDE_FRACTION, SLEIGH_MAX_ALTITUDE_FRACTION)
    }

    fun snowSurfaceYAt(
        x: Float,
        width: Float,
        height: Float,
        density: Float,
        snowdriftProfile: SnowdriftProfile,
    ): Float {
        if (width <= 0f || height <= 0f) return height
        val u = (x / width).coerceIn(0f, 1f)
        val maxDriftPx = (SNOWDRIFT_MAX_HEIGHT_DP * density).coerceAtMost(height * 0.15f)
        val heightScale = if (SNOWDRIFT_MAX_HEIGHT_DP * density > 0f) {
            maxDriftPx / (SNOWDRIFT_MAX_HEIGHT_DP * density)
        } else {
            1f
        }
        return height - snowdriftProfile.frontHeightDp(u) * density * heightScale
    }

    fun centerYAt(
        progressSample: Float,
        width: Float,
        height: Float,
        density: Float,
        sleighWidthPx: Float,
        sleighHeightPx: Float,
        snowdriftProfile: SnowdriftProfile,
    ): Float =
        when (mode) {
            SleighMode.SKY_FLYBY -> yFractionAt(progressSample) * height
            SleighMode.SNOW_GLIDE -> {
                val x = xAt(progressSample, width, sleighWidthPx)
                val surfaceY = snowSurfaceYAt(x, width, height, density, snowdriftProfile)
                surfaceY - (SLEIGH_RUNNER_BOTTOM_V - 0.5f) * sleighHeightPx + SLEIGH_RUNNER_NESTLE_DP * density
            }
        }

    fun pitchDegreesAt(
        progressSample: Float,
        width: Float,
        height: Float,
        density: Float,
        sleighWidthPx: Float,
        snowdriftProfile: SnowdriftProfile,
    ): Float {
        if (width <= 1f || height <= 1f) return 0f

        return when (mode) {
            SleighMode.SKY_FLYBY -> {
                val span = width + sleighWidthPx * SLEIGH_EDGE_MARGIN_RATIO * 2f
                if (span <= 1f) return 0f

                val p = progressSample.coerceIn(0f, 1f)
                val dLinearDp = endYFraction - startYFraction
                val dArchDp = -arcLiftFraction * (4f - 8f * p)
                val dBobDp = cos(p * bobCycles * TWO_PI + bobPhase) * bobCycles * TWO_PI * bobAmplitudeFraction
                val dyDp = (dLinearDp + dArchDp + dBobDp) * height
                val rawDeg = (atan(dyDp / span) * (180.0 / PI)).toFloat()
                    .coerceIn(-SLEIGH_MAX_PITCH_DEGREES, SLEIGH_MAX_PITCH_DEGREES)
                when (direction) {
                    SleighDirection.LEFT_TO_RIGHT -> rawDeg
                    SleighDirection.RIGHT_TO_LEFT -> -rawDeg
                }
            }
            SleighMode.SNOW_GLIDE -> {
                val x = xAt(progressSample, width, sleighWidthPx).coerceIn(0f, width)
                val halfSampleSpan = (sleighWidthPx * 0.28f).coerceIn(4f, width * 0.12f)
                val xLeft = (x - halfSampleSpan).coerceAtLeast(0f)
                val xRight = (x + halfSampleSpan).coerceAtMost(width)
                if (xRight - xLeft <= 0.5f) return 0f
                val yLeft = snowSurfaceYAt(xLeft, width, height, density, snowdriftProfile)
                val yRight = snowSurfaceYAt(xRight, width, height, density, snowdriftProfile)
                val slope = (yRight - yLeft) / (xRight - xLeft)
                (atan(slope) * (180.0 / PI)).toFloat()
                    .coerceIn(-SLEIGH_GLIDE_MAX_PITCH_DEGREES, SLEIGH_GLIDE_MAX_PITCH_DEGREES)
            }
        }
    }

    fun edgeAlpha(): Float = if (isFlying) computeSleighEdgeAlpha(progress) else 0f

    fun stardustAt(index: Int): SleighStardustSpec = stardustPool[index]

    private fun startFlight() {
        isFlying = true
        flightElapsedSeconds = 0f
        progress = 0f
        mode = if (random.nextFloat() < SLEIGH_SKY_MODE_PROBABILITY) {
            SleighMode.SKY_FLYBY
        } else {
            SleighMode.SNOW_GLIDE
        }
        direction = if (random.nextBoolean()) SleighDirection.LEFT_TO_RIGHT else SleighDirection.RIGHT_TO_LEFT
        flightDurationSeconds = nextRange(SLEIGH_FLIGHT_DURATION_MIN_SECONDS, SLEIGH_FLIGHT_DURATION_MAX_SECONDS)
        visualScale = nextRange(SLEIGH_SCALE_MIN, SLEIGH_SCALE_MAX)
        alphaFactor = random.nextFloat()
        useWarmTint = random.nextBoolean()

        bobAmplitudeFraction = nextRange(SLEIGH_BOB_MIN_FRACTION, SLEIGH_BOB_MAX_FRACTION)
        arcLiftFraction = nextRange(SLEIGH_ARC_LIFT_MIN_FRACTION, SLEIGH_ARC_LIFT_MAX_FRACTION)
        bobCycles = nextRange(SLEIGH_BOB_MIN_CYCLES, SLEIGH_BOB_MAX_CYCLES)
        bobPhase = random.nextFloat() * TWO_PI

        // Keep the full arc + bob envelope smoothly inside [18%, 45%] without hard clamping kinks.
        val minAnchorY = SLEIGH_MIN_ALTITUDE_FRACTION + arcLiftFraction + bobAmplitudeFraction
        val maxAnchorY = SLEIGH_MAX_ALTITUDE_FRACTION - bobAmplitudeFraction
        startYFraction = nextRange(minAnchorY, maxAnchorY)
        endYFraction = nextRange(minAnchorY, maxAnchorY)

        val maxTrailCount = if (mode == SleighMode.SKY_FLYBY) {
            SLEIGH_MAX_STARDUST_COUNT
        } else {
            SLEIGH_GLIDE_MAX_SPRAY_COUNT
        }
        activeStardustCount =
            SLEIGH_MIN_STARDUST_COUNT + random.nextInt(maxTrailCount - SLEIGH_MIN_STARDUST_COUNT + 1)
        val maxLag = if (mode == SleighMode.SKY_FLYBY) {
            SLEIGH_STARDUST_MAX_LAG
        } else {
            SLEIGH_GLIDE_SPRAY_MAX_LAG
        }
        val stepLag = (maxLag - SLEIGH_STARDUST_MIN_LAG) / activeStardustCount.toFloat()
        for (i in 0 until activeStardustCount) {
            val spec = stardustPool[i]
            val slotFraction = i / (activeStardustCount - 1).coerceAtLeast(1).toFloat()
            spec.lagFraction =
                SLEIGH_STARDUST_MIN_LAG + stepLag * i + random.nextFloat() * stepLag * 0.72f
            if (mode == SleighMode.SKY_FLYBY) {
                val spreadDp = 1.4f + slotFraction * 3.0f
                spec.lateralOffsetDp = nextRange(-spreadDp, spreadDp)
                spec.driftDownDp = slotFraction * nextRange(0.8f, 3.2f)
                spec.kickUpDp = 0f
                spec.sizeDp = nextRange(1.1f, 2.3f) * (1f - slotFraction * 0.35f)
                spec.isStarSprite = i % 2 == 0
                spec.isGoldSparkle = true
            } else {
                val spreadDp = 0.8f + slotFraction * 1.6f
                spec.lateralOffsetDp = nextRange(-spreadDp, spreadDp)
                spec.driftDownDp = 0f
                spec.kickUpDp = nextRange(1.8f, 4.6f) * (0.65f + 0.35f * slotFraction)
                spec.sizeDp = nextRange(1.0f, 2.1f) * (1f - slotFraction * 0.30f)
                spec.isGoldSparkle = i % 4 == 0
                spec.isStarSprite = spec.isGoldSparkle
            }
            spec.twinklePhase = random.nextFloat() * TWO_PI
            spec.twinkleSpeed = nextRange(4.0f, 7.5f)
        }
    }

    private fun nextInitialDelaySeconds(): Float =
        if (isDebug) {
            nextRange(SLEIGH_DEBUG_INITIAL_DELAY_MIN_SECONDS, SLEIGH_DEBUG_INITIAL_DELAY_MAX_SECONDS)
        } else {
            nextRange(SLEIGH_INITIAL_DELAY_MIN_SECONDS, SLEIGH_INITIAL_DELAY_MAX_SECONDS)
        }

    private fun nextCooldownSeconds(): Float =
        if (isDebug) {
            nextRange(SLEIGH_DEBUG_NEXT_INTERVAL_MIN_SECONDS, SLEIGH_DEBUG_NEXT_INTERVAL_MAX_SECONDS)
        } else {
            nextRange(SLEIGH_NEXT_INTERVAL_MIN_SECONDS, SLEIGH_NEXT_INTERVAL_MAX_SECONDS)
        }

    private fun nextRange(minValue: Float, maxValue: Float): Float =
        minValue + random.nextFloat() * (maxValue - minValue)
}

private interface HolidayEffect {
    fun onResume() {}

    fun draw(
        scope: DrawScope,
        frameTimeMillis: Long,
        isDarkTheme: Boolean,
        motionPolicy: SnowMotionPolicy,
    )
}

private class ChristmasSnowEffect : HolidayEffect {
    private val random = Random(System.currentTimeMillis())
    private val simulation = SnowSimulation(random)
    private val snowdriftProfile = SnowdriftProfile(random)
    private val sleighController = SleighFlybyController(random = random, isDebug = BuildConfig.DEBUG)
    private var lastFrameTimeMillis = 0L

    private val clipPath = Path()
    private val backDriftPath = Path()
    private val frontDriftPath = Path()
    private val frontCrestPath = Path()

    private var cachedClipWidth = -1f
    private var cachedClipHeight = -1f
    private var cachedClipRadius = -1f
    private var cachedClipInset = -1f

    private var cachedDriftWidth = -1f
    private var cachedDriftHeight = -1f
    private var cachedDriftDensity = -1f
    private var cachedDriftTheme: Boolean? = null
    private var backDriftBrush: Brush? = null
    private var frontDriftBrush: Brush? = null

    private var cachedStrokeDensity = -1f
    private var edgeStroke: Stroke = Stroke(width = 1f)
    private var edgeGlowStroke: Stroke = Stroke(width = 2f)

    override fun onResume() {
        lastFrameTimeMillis = 0L
    }

    override fun draw(
        scope: DrawScope,
        frameTimeMillis: Long,
        isDarkTheme: Boolean,
        motionPolicy: SnowMotionPolicy,
    ) {
        val width = scope.size.width
        val height = scope.size.height
        val density = scope.density
        val sleighEnabled = snowLayerConfigFor(motionPolicy).sleighEnabled

        simulation.sync(width, height, density, motionPolicy)

        val dtSeconds = computeDeltaSeconds(frameTimeMillis)
        if (dtSeconds > 0f) {
            simulation.step(dtSeconds, width, height, density)
            sleighController.step(dtSeconds, enabled = sleighEnabled)
        } else if (!sleighEnabled) {
            sleighController.step(0f, enabled = false)
        }

        val palette = if (isDarkTheme) SnowPalette.Dark else SnowPalette.Light
        val sprites = SnowSpriteCache
        ensureClipPath(
            width = width,
            height = height,
            cornerRadiusPx = SNOW_CARD_CORNER_RADIUS_DP * density,
            insetPx = SNOW_CARD_BORDER_WIDTH_DP * 0.5f * density,
        )
        ensureSnowdriftGeometry(
            width = width,
            height = height,
            density = density,
            isDarkTheme = isDarkTheme,
            palette = palette,
        )

        scope.clipPath(clipPath) {
            simulation.forEachFarParticle { particle ->
                drawParticle(particle, height, density, palette, sprites)
            }
            simulation.forEachMidParticle { particle ->
                drawParticle(particle, height, density, palette, sprites)
            }
            if (sleighController.isFlying && sleighController.mode == SleighMode.SKY_FLYBY) {
                drawSleigh(width, height, density, palette, sprites)
            }
            drawSnowdrift(palette)
            if (sleighController.isFlying && sleighController.mode == SleighMode.SNOW_GLIDE) {
                drawSleigh(width, height, density, palette, sprites)
            }
            simulation.forEachNearParticle { particle ->
                drawParticle(particle, height, density, palette, sprites)
            }
        }
    }

    private fun DrawScope.drawSleigh(
        width: Float,
        height: Float,
        density: Float,
        palette: SnowPalette,
        sprites: SnowSpriteCache,
    ) {
        val edgeAlpha = sleighController.edgeAlpha()
        if (edgeAlpha <= 0.004f) return

        val sleighScale = sleighController.visualScale
        val sleighWidthPx = SLEIGH_WIDTH_DP * density * sleighScale
        val sleighHeightPx = SLEIGH_HEIGHT_DP * density * sleighScale
        val progress = sleighController.progress
        val direction = sleighController.direction
        val mode = sleighController.mode
        val centerX = sleighController.xAt(progress, width, sleighWidthPx)
        val centerY = sleighController.centerYAt(
            progressSample = progress,
            width = width,
            height = height,
            density = density,
            sleighWidthPx = sleighWidthPx,
            sleighHeightPx = sleighHeightPx,
            snowdriftProfile = snowdriftProfile,
        )
        val pitchDeg = sleighController.pitchDegreesAt(
            progressSample = progress,
            width = width,
            height = height,
            density = density,
            sleighWidthPx = sleighWidthPx,
            snowdriftProfile = snowdriftProfile,
        )

        val tailDirSign = if (direction == SleighDirection.LEFT_TO_RIGHT) -1f else 1f
        val tailOffsetX = tailDirSign * sleighWidthPx * if (mode == SleighMode.SKY_FLYBY) 0.44f else 0.40f
        val tailOffsetY = sleighHeightPx * if (mode == SleighMode.SKY_FLYBY) 0.16f else 0.34f
        val maxLag = if (mode == SleighMode.SKY_FLYBY) SLEIGH_STARDUST_MAX_LAG else SLEIGH_GLIDE_SPRAY_MAX_LAG
        val elapsedPhase = progress * sleighController.flightDurationSeconds

        val count = sleighController.activeStardustCount
        for (i in 0 until count) {
            val spec = sleighController.stardustAt(i)
            val trailProgress = progress - spec.lagFraction
            if (trailProgress <= 0f || trailProgress >= 1f) continue

            val trailEdgeAlpha = computeSleighEdgeAlpha(trailProgress)
            val normalizedLag = (
                (spec.lagFraction - SLEIGH_STARDUST_MIN_LAG) /
                    (maxLag - SLEIGH_STARDUST_MIN_LAG)
                ).coerceIn(0f, 1f)
            val decay = (1f - normalizedLag).pow(1.55f)
            val twinkle = 0.68f + 0.32f * sin(elapsedPhase * spec.twinkleSpeed + spec.twinklePhase)
            val baseTrailAlpha = if (spec.isGoldSparkle) {
                if (mode == SleighMode.SKY_FLYBY) palette.sleighStardustAlpha else palette.sleighStardustAlpha * 0.72f
            } else {
                palette.sleighSnowSprayAlpha
            }
            val dustAlpha = (baseTrailAlpha * trailEdgeAlpha * decay * twinkle).coerceIn(0f, 1f)
            if (dustAlpha <= 0.008f) continue

            val dustX = sleighController.xAt(trailProgress, width, sleighWidthPx) + tailOffsetX
            val baseTrailY = sleighController.centerYAt(
                progressSample = trailProgress,
                width = width,
                height = height,
                density = density,
                sleighWidthPx = sleighWidthPx,
                sleighHeightPx = sleighHeightPx,
                snowdriftProfile = snowdriftProfile,
            ) + tailOffsetY
            val verticalSpreadPx = if (mode == SleighMode.SKY_FLYBY) {
                (spec.lateralOffsetDp + spec.driftDownDp) * density
            } else {
                val kickArc = sin(normalizedLag * PI.toFloat()) * spec.kickUpDp
                (-kickArc + spec.lateralOffsetDp * 0.35f) * density
            }
            val dustY = baseTrailY + verticalSpreadPx
            val sprite = if (spec.isStarSprite) sprites.starDot else sprites.softDot
            val colorFilter = if (spec.isGoldSparkle) {
                palette.sleighStardustFilter
            } else {
                palette.sleighSnowSprayFilter
            }
            val drawSizePx = (spec.sizeDp * density * if (spec.isStarSprite) 1.55f else 1.75f)
                .roundToInt()
                .coerceAtLeast(1)
            val halfDraw = drawSizePx / 2

            drawImage(
                image = sprite,
                dstOffset = IntOffset(
                    x = dustX.roundToInt() - halfDraw,
                    y = dustY.roundToInt() - halfDraw,
                ),
                dstSize = IntSize(drawSizePx, drawSizePx),
                alpha = dustAlpha,
                colorFilter = colorFilter,
            )
        }

        val silhouetteAlpha = (
            lerp(palette.sleighAlphaMin, palette.sleighAlphaMax, sleighController.alphaFactor) * edgeAlpha
            ).coerceIn(0f, 1f)
        val sleighColorFilter = if (sleighController.useWarmTint) {
            palette.sleighSecondaryFilter
        } else {
            palette.sleighPrimaryFilter
        }
        val drawWidthPx = sleighWidthPx.roundToInt().coerceAtLeast(1)
        val drawHeightPx = sleighHeightPx.roundToInt().coerceAtLeast(1)
        val noseLocalX = (SLEIGH_LEAD_NOSE_U - 0.5f) * drawWidthPx
        val noseLocalY = (SLEIGH_LEAD_NOSE_V - 0.5f) * drawHeightPx
        val noseTwinkle = 0.86f + 0.14f * sin(elapsedPhase * 6.5f)
        val noseGlowDiameterPx = (SLEIGH_NOSE_GLOW_DIAMETER_DP * density * sleighScale).roundToInt().coerceAtLeast(1)
        val noseHalfGlow = noseGlowDiameterPx / 2

        withTransform({
            translate(left = centerX, top = centerY)
            rotate(degrees = pitchDeg, pivot = Offset.Zero)
            if (direction == SleighDirection.RIGHT_TO_LEFT) {
                scale(scaleX = -1f, scaleY = 1f, pivot = Offset.Zero)
            }
        }) {
            drawImage(
                image = sprites.santaSleigh,
                dstOffset = IntOffset(-drawWidthPx / 2, -drawHeightPx / 2),
                dstSize = IntSize(drawWidthPx, drawHeightPx),
                alpha = silhouetteAlpha,
                colorFilter = sleighColorFilter,
            )
            drawImage(
                image = sprites.softDot,
                dstOffset = IntOffset(
                    x = noseLocalX.roundToInt() - noseHalfGlow,
                    y = noseLocalY.roundToInt() - noseHalfGlow,
                ),
                dstSize = IntSize(noseGlowDiameterPx, noseGlowDiameterPx),
                alpha = (palette.sleighNoseGlowAlpha * edgeAlpha * noseTwinkle).coerceIn(0f, 1f),
                colorFilter = palette.sleighNoseGlowFilter,
            )
            drawCircle(
                color = palette.sleighNoseColor.copy(
                    alpha = (palette.sleighNoseAlpha * edgeAlpha * noseTwinkle).coerceIn(0f, 1f),
                ),
                radius = SLEIGH_NOSE_DOT_DIAMETER_DP * 0.5f * density * sleighScale,
                center = Offset(noseLocalX, noseLocalY),
            )
        }
    }

    private fun DrawScope.drawParticle(
        particle: SnowParticle,
        height: Float,
        density: Float,
        palette: SnowPalette,
        sprites: SnowSpriteCache,
    ) {
        val sizePx = particle.sizeDp * density
        val halfSize = sizePx * 0.5f
        val edgeAlpha = computeSnowEdgeAlpha(particle.y, height, halfSize)
        if (edgeAlpha <= 0f) return

        val baseAlpha = when (particle.layer) {
            SnowLayer.FAR -> lerp(palette.farAlphaMin, palette.farAlphaMax, particle.alphaFactor)
            SnowLayer.MID -> lerp(palette.midAlphaMin, palette.midAlphaMax, particle.alphaFactor)
            SnowLayer.NEAR -> lerp(palette.nearAlphaMin, palette.nearAlphaMax, particle.alphaFactor)
        }
        val finalAlpha = (baseAlpha * edgeAlpha).coerceIn(0f, 1f)
        if (finalAlpha <= 0.004f) return

        val bitmap = when (particle.spriteKind) {
            SnowSpriteKind.SOFT_DOT -> sprites.softDot
            SnowSpriteKind.HALO_CRYSTAL -> sprites.haloCrystal
            SnowSpriteKind.BRANCHED_SNOWFLAKE -> sprites.branchedSnowflake
            SnowSpriteKind.STAR_DOT -> sprites.starDot
        }
        val colorFilter = when (particle.tintRole) {
            SnowTintRole.PRIMARY -> palette.primaryFilter
            SnowTintRole.SECONDARY -> palette.secondaryFilter
            SnowTintRole.TERTIARY -> palette.tertiaryFilter
        }

        // Visual sprites bake a soft outer halo around the core glyph, so draw slightly wider than
        // the core dp diameter while keeping physics halfSize aligned to the core size.
        val drawDiameterPx = when (particle.spriteKind) {
            SnowSpriteKind.SOFT_DOT -> sizePx * 1.60f
            SnowSpriteKind.HALO_CRYSTAL -> sizePx * 1.45f
            SnowSpriteKind.BRANCHED_SNOWFLAKE -> sizePx * 1.35f
            SnowSpriteKind.STAR_DOT -> sizePx * 1.40f
        }.roundToInt().coerceAtLeast(1)
        val halfDraw = drawDiameterPx / 2
        val dstOffset = IntOffset(
            x = particle.x.roundToInt() - halfDraw,
            y = particle.y.roundToInt() - halfDraw,
        )
        val dstSize = IntSize(drawDiameterPx, drawDiameterPx)

        if (particle.rotationSpeedDegPerSec != 0f) {
            rotate(
                degrees = particle.rotationDeg,
                pivot = Offset(particle.x, particle.y),
            ) {
                drawImage(
                    image = bitmap,
                    dstOffset = dstOffset,
                    dstSize = dstSize,
                    alpha = finalAlpha,
                    colorFilter = colorFilter,
                )
            }
        } else {
            drawImage(
                image = bitmap,
                dstOffset = dstOffset,
                dstSize = dstSize,
                alpha = finalAlpha,
                colorFilter = colorFilter,
            )
        }
    }

    private fun DrawScope.drawSnowdrift(palette: SnowPalette) {
        val backBrush = backDriftBrush ?: return
        val frontBrush = frontDriftBrush ?: return

        drawPath(path = backDriftPath, brush = backBrush)
        drawPath(path = frontDriftPath, brush = frontBrush)
        if (palette.driftEdgeGlowColor.alpha > 0f) {
            drawPath(
                path = frontCrestPath,
                color = palette.driftEdgeGlowColor,
                style = edgeGlowStroke,
            )
        }
        if (palette.driftEdgeColor.alpha > 0f) {
            drawPath(
                path = frontCrestPath,
                color = palette.driftEdgeColor,
                style = edgeStroke,
            )
        }
    }

    private fun ensureClipPath(
        width: Float,
        height: Float,
        cornerRadiusPx: Float,
        insetPx: Float,
    ) {
        // Clip along the border stroke midline so snow meets the inner border cleanly without outer AA bleed.
        val clampedInset = insetPx.coerceIn(0f, min(width, height) * 0.5f)
        val innerRadius = (cornerRadiusPx - clampedInset).coerceAtLeast(0f)
        if (
            cachedClipWidth == width &&
            cachedClipHeight == height &&
            cachedClipRadius == innerRadius &&
            cachedClipInset == clampedInset
        ) {
            return
        }
        clipPath.reset()
        clipPath.addRoundRect(
            RoundRect(
                left = clampedInset,
                top = clampedInset,
                right = width - clampedInset,
                bottom = height - clampedInset,
                cornerRadius = CornerRadius(innerRadius, innerRadius),
            ),
        )
        cachedClipWidth = width
        cachedClipHeight = height
        cachedClipRadius = innerRadius
        cachedClipInset = clampedInset
    }

    private fun ensureSnowdriftGeometry(
        width: Float,
        height: Float,
        density: Float,
        isDarkTheme: Boolean,
        palette: SnowPalette,
    ) {
        if (cachedStrokeDensity != density) {
            edgeStroke = Stroke(
                width = 0.85f * density,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            )
            edgeGlowStroke = Stroke(
                width = 1.85f * density,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            )
            cachedStrokeDensity = density
        }

        val geometryChanged = cachedDriftWidth != width ||
            cachedDriftHeight != height ||
            cachedDriftDensity != density
        val themeChanged = cachedDriftTheme != isDarkTheme
        if (!geometryChanged && !themeChanged) return

        val maxDriftPx = (SNOWDRIFT_MAX_HEIGHT_DP * density).coerceAtMost(height * 0.15f)
        val heightScale = if (SNOWDRIFT_MAX_HEIGHT_DP * density > 0f) {
            maxDriftPx / (SNOWDRIFT_MAX_HEIGHT_DP * density)
        } else {
            1f
        }
        if (geometryChanged || themeChanged) {
            if (isDarkTheme) {
                buildRidgePath(
                    targetPath = backDriftPath,
                    crestPath = null,
                    width = width,
                    height = height,
                    density = density * heightScale,
                    heightDpAt = snowdriftProfile::backHeightDp,
                )
            } else {
                buildRidgePath(
                    targetPath = backDriftPath,
                    crestPath = null,
                    width = width,
                    height = height,
                    density = density * heightScale,
                    heightDpAt = snowdriftProfile::lightBackHeightDp,
                )
            }
        }
        if (geometryChanged) {
            buildRidgePath(
                targetPath = frontDriftPath,
                crestPath = frontCrestPath,
                width = width,
                height = height,
                density = density * heightScale,
                heightDpAt = snowdriftProfile::frontHeightDp,
            )
        }

        val topY = (height - maxDriftPx).coerceAtLeast(0f)
        val backTopY = if (isDarkTheme) {
            topY
        } else {
            (height - SNOWDRIFT_LIGHT_MAX_HEIGHT_DP * density * heightScale).coerceAtLeast(0f)
        }
        val borderBottomY = (height - SNOW_CARD_BORDER_WIDTH_DP * density).coerceAtLeast(0f)
        val frontStartY = topY + maxDriftPx * 0.15f
        backDriftBrush = Brush.verticalGradient(
            colors = palette.driftBackColors,
            startY = backTopY,
            endY = borderBottomY.coerceAtLeast(backTopY + 1f),
        )
        frontDriftBrush = Brush.verticalGradient(
            colors = palette.driftFrontColors,
            startY = frontStartY,
            endY = borderBottomY.coerceAtLeast(frontStartY + 1f),
        )

        cachedDriftWidth = width
        cachedDriftHeight = height
        cachedDriftDensity = density
        cachedDriftTheme = isDarkTheme
    }

    private inline fun buildRidgePath(
        targetPath: Path,
        crestPath: Path?,
        width: Float,
        height: Float,
        density: Float,
        heightDpAt: (Float) -> Float,
    ) {
        targetPath.reset()
        crestPath?.reset()

        val firstY = height - heightDpAt(0f) * density
        targetPath.moveTo(0f, height)
        targetPath.lineTo(0f, firstY)
        crestPath?.moveTo(0f, firstY)

        var prevX = 0f
        var prevY = firstY
        for (i in 1..SNOWDRIFT_SEGMENTS) {
            val u = i / SNOWDRIFT_SEGMENTS.toFloat()
            val x = width * u
            val y = height - heightDpAt(u) * density
            val midX = (prevX + x) * 0.5f
            val midY = (prevY + y) * 0.5f
            targetPath.quadraticTo(prevX, prevY, midX, midY)
            crestPath?.quadraticTo(prevX, prevY, midX, midY)
            prevX = x
            prevY = y
        }

        targetPath.lineTo(width, prevY)
        crestPath?.lineTo(width, prevY)
        targetPath.lineTo(width, height)
        targetPath.close()
    }

    private fun computeDeltaSeconds(frameTimeMillis: Long): Float {
        if (frameTimeMillis <= 0L) return 0f
        val last = lastFrameTimeMillis
        lastFrameTimeMillis = frameTimeMillis
        if (last == 0L || frameTimeMillis <= last) return 0f
        return ((frameTimeMillis - last) / 1000f).coerceAtMost(MAX_FRAME_DELTA_SECONDS)
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction
}

private class SnowPalette(
    primaryColor: Color,
    secondaryColor: Color,
    tertiaryColor: Color,
    val farAlphaMin: Float,
    val farAlphaMax: Float,
    val midAlphaMin: Float,
    val midAlphaMax: Float,
    val nearAlphaMin: Float,
    val nearAlphaMax: Float,
    val driftBackColors: List<Color>,
    val driftFrontColors: List<Color>,
    val driftEdgeColor: Color,
    val driftEdgeGlowColor: Color,
    sleighPrimaryColor: Color,
    sleighSecondaryColor: Color,
    val sleighAlphaMin: Float,
    val sleighAlphaMax: Float,
    sleighStardustColor: Color,
    val sleighStardustAlpha: Float,
    sleighSnowSprayColor: Color,
    val sleighSnowSprayAlpha: Float,
    val sleighNoseColor: Color,
    val sleighNoseAlpha: Float,
    val sleighNoseGlowAlpha: Float,
) {
    val primaryFilter: ColorFilter = ColorFilter.tint(primaryColor)
    val secondaryFilter: ColorFilter = ColorFilter.tint(secondaryColor)
    val tertiaryFilter: ColorFilter = ColorFilter.tint(tertiaryColor)
    val sleighPrimaryFilter: ColorFilter = ColorFilter.tint(sleighPrimaryColor)
    val sleighSecondaryFilter: ColorFilter = ColorFilter.tint(sleighSecondaryColor)
    val sleighStardustFilter: ColorFilter = ColorFilter.tint(sleighStardustColor)
    val sleighSnowSprayFilter: ColorFilter = ColorFilter.tint(sleighSnowSprayColor)
    val sleighNoseGlowFilter: ColorFilter = ColorFilter.tint(sleighNoseColor)

    companion object {
        val Light = SnowPalette(
            primaryColor = Color(0xFF7BAEE6),
            secondaryColor = Color(0xFF9BC3EC),
            tertiaryColor = Color(0xFFB8CEE4),
            farAlphaMin = 0.40f,
            farAlphaMax = 0.65f,
            midAlphaMin = 0.60f,
            midAlphaMax = 0.85f,
            nearAlphaMin = 0.68f,
            nearAlphaMax = 0.92f,
            driftBackColors = listOf(
                Color(0xFFC5DCF2).copy(alpha = 0.28f),
                Color(0xFFDFECF9).copy(alpha = 0.12f),
            ),
            driftFrontColors = listOf(
                Color(0xFFEAF3FC).copy(alpha = 0.72f),
                Color(0xFFDCEBF9).copy(alpha = 0.86f),
                Color(0xFFCCE1F6).copy(alpha = 0.94f),
            ),
            driftEdgeColor = Color.Transparent,
            driftEdgeGlowColor = Color.Transparent,
            sleighPrimaryColor = Color(0xFF5C7A9C),
            sleighSecondaryColor = Color(0xFF5C7A9C),
            sleighAlphaMin = 0.40f,
            sleighAlphaMax = 0.58f,
            sleighStardustColor = Color(0xFFE2B95E),
            sleighStardustAlpha = 0.72f,
            sleighSnowSprayColor = Color(0xFF9AC0E6),
            sleighSnowSprayAlpha = 0.62f,
            sleighNoseColor = Color(0xFFE85D5D),
            sleighNoseAlpha = 0.86f,
            sleighNoseGlowAlpha = 0.36f,
        )

        val Dark = SnowPalette(
            primaryColor = Color(0xFFFFFFFF),
            secondaryColor = Color(0xFFDCEBFF),
            tertiaryColor = Color(0xFFA8D0FF),
            farAlphaMin = 0.40f,
            farAlphaMax = 0.65f,
            midAlphaMin = 0.60f,
            midAlphaMax = 0.85f,
            nearAlphaMin = 0.78f,
            nearAlphaMax = 0.98f,
            driftBackColors = listOf(
                Color(0xFF8CB4DE).copy(alpha = 0.34f),
                Color(0xFF8CB4DE).copy(alpha = 0.18f),
            ),
            driftFrontColors = listOf(
                Color(0xFFF4F9FF).copy(alpha = 0.88f),
                Color(0xFFDCEBFA).copy(alpha = 0.72f),
            ),
            driftEdgeColor = Color(0xFFFFFFFF).copy(alpha = 0.86f),
            driftEdgeGlowColor = Color(0xFFDCEBFA).copy(alpha = 0.30f),
            sleighPrimaryColor = Color(0xFFEEF3FF),
            sleighSecondaryColor = Color(0xFFF6E9CE),
            sleighAlphaMin = 0.55f,
            sleighAlphaMax = 0.78f,
            sleighStardustColor = Color(0xFFFFE6A8),
            sleighStardustAlpha = 0.88f,
            sleighSnowSprayColor = Color(0xFFF4F8FF),
            sleighSnowSprayAlpha = 0.78f,
            sleighNoseColor = Color(0xFFFF6B6B),
            sleighNoseAlpha = 0.94f,
            sleighNoseGlowAlpha = 0.48f,
        )
    }
}

private object SnowSpriteCache {
    val softDot: ImageBitmap by lazy { createSoftDotBitmap(64) }
    val haloCrystal: ImageBitmap by lazy { createHaloCrystalBitmap(96) }
    val branchedSnowflake: ImageBitmap by lazy { createBranchedSnowflakeBitmap(96) }
    val starDot: ImageBitmap by lazy { createStarDotBitmap(64) }
    val santaSleigh: ImageBitmap by lazy { createSantaSleighBitmap(SLEIGH_BITMAP_WIDTH, SLEIGH_BITMAP_HEIGHT) }

    private fun createSoftDotBitmap(size: Int): ImageBitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = size * 0.5f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                center,
                center,
                center,
                intArrayOf(
                    0xFFFFFFFF.toInt(),
                    0xEBFFFFFF.toInt(),
                    0x7AFFFFFF,
                    0x1EFFFFFF,
                    0x00FFFFFF,
                ),
                floatArrayOf(0f, 0.32f, 0.60f, 0.82f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(center, center, center, paint)
        return bitmap.asImageBitmap()
    }

    private fun createHaloCrystalBitmap(size: Int): ImageBitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = size * 0.5f

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                center,
                center,
                center,
                intArrayOf(
                    0xB8FFFFFF.toInt(),
                    0x5CFFFFFF,
                    0x1AFFFFFF,
                    0x00FFFFFF,
                ),
                floatArrayOf(0f, 0.44f, 0.76f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(center, center, center, haloPaint)

        val lobePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE6FFFFFF.toInt()
            style = Paint.Style.FILL
        }
        val lobeOffset = size * 0.16f
        val lobeRadius = size * 0.145f
        for (i in 0 until 6) {
            val angle = (i * PI / 3.0).toFloat()
            val cx = center + cos(angle) * lobeOffset
            val cy = center + sin(angle) * lobeOffset
            canvas.drawCircle(cx, cy, lobeRadius, lobePaint)
        }

        val spokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = size * 0.048f
        }
        val spokeLen = size * 0.28f
        for (i in 0 until 6) {
            val angle = (-PI / 2.0 + i * PI / 3.0).toFloat()
            canvas.drawLine(
                center,
                center,
                center + cos(angle) * spokeLen,
                center + sin(angle) * spokeLen,
                spokePaint,
            )
        }

        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, size * 0.15f, corePaint)

        return bitmap.asImageBitmap()
    }

    private fun createBranchedSnowflakeBitmap(size: Int): ImageBitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = size * 0.5f

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                center,
                center,
                center,
                intArrayOf(
                    0x44FFFFFF,
                    0x1CFFFFFF,
                    0x00FFFFFF,
                ),
                floatArrayOf(0f, 0.56f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(center, center, center, glowPaint)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = size * 0.044f
        }
        val branchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xF0FFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = size * 0.032f
        }
        val hexPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = size * 0.026f
        }

        val armLength = size * 0.39f
        val ringRadius = armLength * 0.30f
        val innerBranchDist = armLength * 0.50f
        val innerBranchLen = armLength * 0.28f
        val outerBranchDist = armLength * 0.77f
        val outerBranchLen = armLength * 0.20f
        val branchSpread = (PI / 4.0).toFloat()

        for (i in 0 until 6) {
            val angle = (-PI / 2.0 + i * PI / 3.0).toFloat()
            val nextAngle = (-PI / 2.0 + ((i + 1) % 6) * PI / 3.0).toFloat()
            val cosA = cos(angle)
            val sinA = sin(angle)

            canvas.drawLine(
                center,
                center,
                center + cosA * armLength,
                center + sinA * armLength,
                linePaint,
            )

            canvas.drawLine(
                center + cosA * ringRadius,
                center + sinA * ringRadius,
                center + cos(nextAngle) * ringRadius,
                center + sin(nextAngle) * ringRadius,
                hexPaint,
            )

            drawBranchPair(
                canvas = canvas,
                originX = center + cosA * innerBranchDist,
                originY = center + sinA * innerBranchDist,
                angle = angle,
                spread = branchSpread,
                length = innerBranchLen,
                paint = branchPaint,
            )
            drawBranchPair(
                canvas = canvas,
                originX = center + cosA * outerBranchDist,
                originY = center + sinA * outerBranchDist,
                angle = angle,
                spread = branchSpread,
                length = outerBranchLen,
                paint = branchPaint,
            )
        }

        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, size * 0.052f, corePaint)

        return bitmap.asImageBitmap()
    }

    private fun drawBranchPair(
        canvas: Canvas,
        originX: Float,
        originY: Float,
        angle: Float,
        spread: Float,
        length: Float,
        paint: Paint,
    ) {
        val leftAngle = angle - spread
        val rightAngle = angle + spread
        canvas.drawLine(
            originX,
            originY,
            originX + cos(leftAngle) * length,
            originY + sin(leftAngle) * length,
            paint,
        )
        canvas.drawLine(
            originX,
            originY,
            originX + cos(rightAngle) * length,
            originY + sin(rightAngle) * length,
            paint,
        )
    }

    private fun createStarDotBitmap(size: Int): ImageBitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = size * 0.5f

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                center,
                center,
                center,
                intArrayOf(
                    0x68FFFFFF,
                    0x24FFFFFF,
                    0x00FFFFFF,
                ),
                floatArrayOf(0f, 0.50f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(center, center, center, haloPaint)

        val primaryRayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = size * 0.052f
        }
        val secondaryRayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = size * 0.036f
        }
        val primaryRadius = size * 0.36f
        val diagonalRadius = size * 0.21f * 0.7071f

        canvas.drawLine(center - primaryRadius, center, center + primaryRadius, center, primaryRayPaint)
        canvas.drawLine(center, center - primaryRadius, center, center + primaryRadius, primaryRayPaint)
        canvas.drawLine(
            center - diagonalRadius,
            center - diagonalRadius,
            center + diagonalRadius,
            center + diagonalRadius,
            secondaryRayPaint,
        )
        canvas.drawLine(
            center - diagonalRadius,
            center + diagonalRadius,
            center + diagonalRadius,
            center - diagonalRadius,
            secondaryRayPaint,
        )

        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, size * 0.11f, corePaint)

        return bitmap.asImageBitmap()
    }

    private fun createSantaSleighBitmap(
        width: Int,
        height: Int,
    ): ImageBitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val w = width.toFloat()
        val h = height.toFloat()

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.FILL
        }
        val runnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = h * 0.038f
        }
        val strutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE8FFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = h * 0.030f
        }
        val armPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = h * 0.042f
        }
        val reinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xD0FFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = h * 0.015f
        }
        val lowerTracePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x88FFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = h * 0.012f
        }
        val legPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = h * 0.028f
        }
        val antlerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xF2FFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = h * 0.018f
        }
        val backAntlerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xB8FFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = h * 0.015f
        }

        // Sleigh curved runner with front scroll tip.
        val runnerPath = AndroidPath().apply {
            moveTo(w * 0.055f, h * 0.840f)
            quadTo(w * 0.080f, h * 0.885f, w * 0.125f, h * 0.885f)
            lineTo(w * 0.295f, h * 0.875f)
            cubicTo(w * 0.340f, h * 0.870f, w * 0.362f, h * 0.815f, w * 0.355f, h * 0.745f)
            cubicTo(w * 0.350f, h * 0.700f, w * 0.332f, h * 0.695f, w * 0.326f, h * 0.730f)
        }
        canvas.drawPath(runnerPath, runnerPaint)
        canvas.drawLine(w * 0.120f, h * 0.875f, w * 0.130f, h * 0.725f, strutPaint)
        canvas.drawLine(w * 0.265f, h * 0.870f, w * 0.282f, h * 0.715f, strutPaint)

        // Sleek sleigh hull.
        val hullPath = AndroidPath().apply {
            moveTo(w * 0.055f, h * 0.460f)
            cubicTo(w * 0.038f, h * 0.540f, w * 0.052f, h * 0.730f, w * 0.105f, h * 0.755f)
            cubicTo(w * 0.175f, h * 0.765f, w * 0.255f, h * 0.755f, w * 0.305f, h * 0.695f)
            cubicTo(w * 0.332f, h * 0.645f, w * 0.342f, h * 0.565f, w * 0.334f, h * 0.510f)
            cubicTo(w * 0.324f, h * 0.500f, w * 0.312f, h * 0.555f, w * 0.285f, h * 0.590f)
            cubicTo(w * 0.240f, h * 0.615f, w * 0.165f, h * 0.605f, w * 0.115f, h * 0.550f)
            cubicTo(w * 0.092f, h * 0.515f, w * 0.080f, h * 0.450f, w * 0.055f, h * 0.460f)
            close()
        }
        canvas.drawPath(hullPath, fillPaint)

        // Gift sack behind Santa.
        val sackPath = AndroidPath().apply {
            moveTo(w * 0.098f, h * 0.570f)
            cubicTo(w * 0.084f, h * 0.480f, w * 0.094f, h * 0.370f, w * 0.125f, h * 0.345f)
            cubicTo(w * 0.132f, h * 0.315f, w * 0.150f, h * 0.315f, w * 0.155f, h * 0.348f)
            cubicTo(w * 0.184f, h * 0.375f, w * 0.194f, h * 0.470f, w * 0.184f, h * 0.580f)
            close()
        }
        canvas.drawPath(sackPath, fillPaint)

        // Santa torso, head, trailing cap, and rein-holding arm.
        val santaTorso = AndroidPath().apply {
            moveTo(w * 0.185f, h * 0.600f)
            cubicTo(w * 0.182f, h * 0.470f, w * 0.198f, h * 0.380f, w * 0.232f, h * 0.375f)
            cubicTo(w * 0.264f, h * 0.375f, w * 0.278f, h * 0.440f, w * 0.274f, h * 0.600f)
            close()
        }
        canvas.drawPath(santaTorso, fillPaint)
        canvas.drawCircle(w * 0.242f, h * 0.315f, h * 0.068f, fillPaint)

        val santaHat = AndroidPath().apply {
            moveTo(w * 0.260f, h * 0.275f)
            cubicTo(w * 0.245f, h * 0.195f, w * 0.212f, h * 0.195f, w * 0.184f, h * 0.255f)
            cubicTo(w * 0.205f, h * 0.255f, w * 0.220f, h * 0.275f, w * 0.224f, h * 0.295f)
            close()
        }
        canvas.drawPath(santaHat, fillPaint)
        canvas.drawCircle(w * 0.178f, h * 0.262f, h * 0.028f, fillPaint)

        val santaArm = AndroidPath().apply {
            moveTo(w * 0.252f, h * 0.420f)
            quadTo(w * 0.280f, h * 0.450f, w * 0.304f, h * 0.415f)
        }
        canvas.drawPath(santaArm, armPaint)

        // Slender reins linking sleigh and both reindeer.
        val upperRein = AndroidPath().apply {
            moveTo(w * 0.304f, h * 0.415f)
            quadTo(w * 0.460f, h * 0.495f, w * 0.625f, h * 0.405f)
            quadTo(w * 0.755f, h * 0.400f, w * 0.905f, h * 0.325f)
        }
        canvas.drawPath(upperRein, reinPaint)

        val lowerTrace = AndroidPath().apply {
            moveTo(w * 0.332f, h * 0.565f)
            quadTo(w * 0.470f, h * 0.595f, w * 0.605f, h * 0.530f)
            quadTo(w * 0.745f, h * 0.505f, w * 0.875f, h * 0.450f)
        }
        canvas.drawPath(lowerTrace, lowerTracePaint)

        // Rear leaping reindeer.
        drawLeapingReindeer(
            canvas = canvas,
            cx = w * 0.565f,
            cy = h * 0.555f,
            rx = w * 0.125f * 0.92f,
            ry = h * 0.340f * 0.92f,
            frontStrideOffset = 0.06f,
            hindStrideOffset = 0.05f,
            fillPaint = fillPaint,
            legPaint = legPaint,
            antlerPaint = antlerPaint,
            backAntlerPaint = backAntlerPaint,
        )

        // Lead leaping reindeer (nose tip aligns with SLEIGH_LEAD_NOSE_U / SLEIGH_LEAD_NOSE_V).
        drawLeapingReindeer(
            canvas = canvas,
            cx = w * SLEIGH_LEAD_REINDEER_CENTER_U,
            cy = h * SLEIGH_LEAD_REINDEER_CENTER_V,
            rx = w * SLEIGH_REINDEER_RADIUS_U,
            ry = h * SLEIGH_REINDEER_RADIUS_V,
            frontStrideOffset = -0.05f,
            hindStrideOffset = -0.04f,
            fillPaint = fillPaint,
            legPaint = legPaint,
            antlerPaint = antlerPaint,
            backAntlerPaint = backAntlerPaint,
        )

        return bitmap.asImageBitmap()
    }

    private fun drawLeapingReindeer(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        frontStrideOffset: Float,
        hindStrideOffset: Float,
        fillPaint: Paint,
        legPaint: Paint,
        antlerPaint: Paint,
        backAntlerPaint: Paint,
    ) {
        fun px(u: Float): Float = cx + u * rx
        fun py(v: Float): Float = cy + v * ry

        val bodyPath = AndroidPath().apply {
            moveTo(px(-0.46f), py(-0.02f))
            cubicTo(px(-0.22f), py(-0.10f), px(0.08f), py(-0.14f), px(0.28f), py(-0.22f))
            cubicTo(px(0.40f), py(-0.34f), px(0.46f), py(-0.50f), px(0.52f), py(-0.62f))
            cubicTo(px(0.60f), py(-0.66f), px(0.72f), py(-0.62f), px(0.80f), py(-0.55f))
            cubicTo(px(0.89f), py(-0.50f), px(0.96f), py(-0.48f), px(SLEIGH_REINDEER_NOSE_LOCAL_X), py(SLEIGH_REINDEER_NOSE_LOCAL_Y))
            cubicTo(px(0.95f), py(-0.38f), px(0.80f), py(-0.37f), px(0.68f), py(-0.40f))
            cubicTo(px(0.62f), py(-0.24f), px(0.56f), py(-0.05f), px(0.46f), py(0.05f))
            cubicTo(px(0.28f), py(0.18f), px(-0.04f), py(0.16f), px(-0.24f), py(0.14f))
            cubicTo(px(-0.38f), py(0.18f), px(-0.50f), py(0.16f), px(-0.52f), py(0.06f))
            cubicTo(px(-0.58f), py(0.02f), px(-0.62f), py(-0.04f), px(-0.56f), py(-0.06f))
            quadTo(px(-0.50f), py(-0.05f), px(-0.46f), py(-0.02f))
            close()
        }
        canvas.drawPath(bodyPath, fillPaint)

        // Alert ear.
        val earPath = AndroidPath().apply {
            moveTo(px(0.46f), py(-0.63f))
            quadTo(px(0.36f), py(-0.74f), px(0.44f), py(-0.73f))
            quadTo(px(0.50f), py(-0.70f), px(0.52f), py(-0.63f))
            close()
        }
        canvas.drawPath(earPath, fillPaint)

        // Background antler for silhouette depth.
        val backAntler = AndroidPath().apply {
            moveTo(px(0.54f), py(-0.62f))
            quadTo(px(0.48f), py(-0.84f), px(0.62f), py(-0.95f))
            moveTo(px(0.52f), py(-0.80f))
            lineTo(px(0.38f), py(-0.84f))
        }
        canvas.drawPath(backAntler, backAntlerPaint)

        // Foreground branching antler.
        val frontAntler = AndroidPath().apply {
            moveTo(px(0.58f), py(-0.62f))
            quadTo(px(0.56f), py(-0.86f), px(0.74f), py(-0.98f))
            moveTo(px(0.58f), py(-0.76f))
            lineTo(px(0.44f), py(-0.88f))
            moveTo(px(0.65f), py(-0.86f))
            lineTo(px(0.80f), py(-0.84f))
        }
        canvas.drawPath(frontAntler, antlerPaint)

        // Front reaching leg.
        val frontOuterLeg = AndroidPath().apply {
            moveTo(px(0.40f), py(0.02f))
            lineTo(px(0.66f), py(0.16f + frontStrideOffset))
            lineTo(px(0.88f), py(0.30f + frontStrideOffset))
        }
        canvas.drawPath(frontOuterLeg, legPaint)

        // Front tucked leg.
        val frontInnerLeg = AndroidPath().apply {
            moveTo(px(0.34f), py(0.05f))
            lineTo(px(0.52f), py(0.28f - frontStrideOffset))
            lineTo(px(0.44f), py(0.52f - frontStrideOffset))
        }
        canvas.drawPath(frontInnerLeg, legPaint)

        // Hind driving leg.
        val hindOuterLeg = AndroidPath().apply {
            moveTo(px(-0.42f), py(0.09f))
            lineTo(px(-0.68f), py(0.34f + hindStrideOffset))
            lineTo(px(-0.92f), py(0.62f + hindStrideOffset))
        }
        canvas.drawPath(hindOuterLeg, legPaint)

        // Hind trailing leg.
        val hindInnerLeg = AndroidPath().apply {
            moveTo(px(-0.36f), py(0.11f))
            lineTo(px(-0.56f), py(0.42f - hindStrideOffset))
            lineTo(px(-0.76f), py(0.74f - hindStrideOffset))
        }
        canvas.drawPath(hindInnerLeg, legPaint)
    }
}

private class FireworksEffect : HolidayEffect {
    private val particles = ArrayList<FireworkParticle>()
    private val freeParticles = ArrayList<FireworkParticle>()
    private val random = Random(System.currentTimeMillis())
    private var lastAnimationTime = 0L

    override fun onResume() {
        lastAnimationTime = 0L
    }

    override fun draw(
        scope: DrawScope,
        frameTimeMillis: Long,
        isDarkTheme: Boolean,
        motionPolicy: SnowMotionPolicy,
    ) {
        val dt = frameDelta(frameTimeMillis)
        updateParticles(dt)
        particles.forEach { it.draw(scope) }

        if (random.nextBoolean() && particles.size < 120) {
            val cx = random.nextFloat() * scope.size.width
            val cy = random.nextFloat() * (scope.size.height - scope.px(16f)).coerceAtLeast(0f)
            val color = FIREWORK_COLORS[random.nextInt(FIREWORK_COLORS.size)]
            repeat(8) {
                val angle = random.nextInt(270) - 225
                particles.add(
                    obtainParticle().apply {
                        x = cx
                        y = cy
                        vx = cos(PI / 180.0 * angle).toFloat() * 1.5f
                        vy = sin(PI / 180.0 * angle).toFloat()
                        this.color = color
                        alpha = 1f
                        currentTime = 0f
                        scale = 1f.coerceAtLeast(random.nextFloat() * 1.5f)
                        lifeTime = (1000 + random.nextInt(1000)).toFloat()
                        velocity = 20f + random.nextFloat() * 4f
                    },
                )
            }
        }
    }

    private fun frameDelta(frameTimeMillis: Long): Long {
        val lastTime = lastAnimationTime
        lastAnimationTime = frameTimeMillis
        return if (lastTime == 0L || frameTimeMillis <= lastTime) {
            0L
        } else {
            min(17L, frameTimeMillis - lastTime)
        }
    }

    private fun updateParticles(dt: Long) {
        var index = 0
        while (index < particles.size) {
            val particle = particles[index]
            if (particle.currentTime >= particle.lifeTime) {
                recycleParticle(index, particle)
                continue
            }

            val progress = (particle.currentTime / particle.lifeTime).coerceIn(0f, 1f)
            particle.alpha = 1f - decelerate(progress)
            particle.x += particle.vx * particle.velocity * dt / 500f
            particle.y += particle.vy * particle.velocity * dt / 500f
            particle.vy += dt / 100f
            particle.currentTime += dt
            index++
        }
    }

    private fun obtainParticle(): FireworkParticle =
        if (freeParticles.isEmpty()) {
            FireworkParticle()
        } else {
            freeParticles.removeAt(0)
        }

    private fun recycleParticle(
        index: Int,
        particle: FireworkParticle,
    ) {
        particles.removeAt(index)
        if (freeParticles.size < 40) {
            freeParticles.add(particle)
        }
    }

    private fun decelerate(progress: Float): Float {
        val inverse = 1f - progress
        return 1f - inverse * inverse
    }
}

private class FireworkParticle {
    var x = 0f
    var y = 0f
    var vx = 0f
    var vy = 0f
    var velocity = 0f
    var alpha = 0f
    var lifeTime = 0f
    var currentTime = 0f
    var scale = 0f
    var color = Color.Unspecified

    fun draw(scope: DrawScope) {
        scope.drawCircle(
            color = color.copy(alpha = alpha.coerceIn(0f, 1f)),
            radius = scope.px(0.75f) * scale.coerceAtLeast(0.8f),
            center = Offset(x, y),
        )
    }
}

private val FIREWORK_COLORS = listOf(
    Color(0xFFFD141D),
    Color(0xFFFF8729),
    Color(0xFF0096DF),
    Color(0xFFC530F6),
    Color(0xFF29F336),
    Color(0xFFF2CA36),
)

internal const val MAX_FAR_PARTICLES = 44
internal const val MAX_MID_PARTICLES = 36
internal const val MAX_NEAR_PARTICLES = 16

internal const val FAR_MIN_SIZE_DP = 2.2f
internal const val FAR_MAX_SIZE_DP = 4.0f
internal const val FAR_MIN_SPEED_DP_PER_SEC = 16f
internal const val FAR_MAX_SPEED_DP_PER_SEC = 28f
internal const val FAR_WIND_WEIGHT = 0.45f

internal const val MID_MIN_SIZE_DP = 4.0f
internal const val MID_MAX_SIZE_DP = 6.5f
internal const val MID_MIN_SPEED_DP_PER_SEC = 28f
internal const val MID_MAX_SPEED_DP_PER_SEC = 48f
internal const val MID_MIN_ROTATION_DEG_PER_SEC = 8f
internal const val MID_MAX_ROTATION_DEG_PER_SEC = 22f
internal const val MID_WIND_WEIGHT = 0.78f

internal const val NEAR_MIN_SIZE_DP = 6.5f
internal const val NEAR_MAX_SIZE_DP = 11.0f
internal const val NEAR_MIN_SPEED_DP_PER_SEC = 44f
internal const val NEAR_MAX_SPEED_DP_PER_SEC = 70f
internal const val NEAR_MIN_ROTATION_DEG_PER_SEC = 14f
internal const val NEAR_MAX_ROTATION_DEG_PER_SEC = 36f
internal const val NEAR_WIND_WEIGHT = 1.15f

internal const val MAX_WIND_DP_PER_SEC = 32f
private const val WIND_CYCLE_MIN_SECONDS = 3.0f
private const val WIND_CYCLE_MAX_SECONDS = 8.0f
private const val WIND_GUST_MAX_DURATION_SECONDS = 4.5f
private const val WIND_GUST_PROBABILITY = 0.20f
private const val WIND_CALM_PROBABILITY = 0.22f
private const val WIND_CALM_MAX_DP_PER_SEC = 2.5f
private const val WIND_BREEZE_MIN_DP_PER_SEC = 7.0f
private const val WIND_BREEZE_MAX_DP_PER_SEC = 16.0f
private const val WIND_GUST_MIN_DP_PER_SEC = 20.0f
private const val WIND_GUST_MAX_DP_PER_SEC = 28.0f
private const val WIND_TARGET_DAMPING = 1.15f
private const val WIND_RESPONSE_DAMPING = 2.6f
private const val WIND_POWER_SAVE_DAMPING = 3.0f

internal const val SNOWDRIFT_MIN_HEIGHT_DP = 2.0f
private const val SNOWDRIFT_BACK_MIN_DP = 2.4f
private const val SNOWDRIFT_FRONT_MAX_DP = 4.2f
internal const val SNOWDRIFT_LIGHT_MAX_HEIGHT_DP = 4.5f
private const val SNOWDRIFT_LIGHT_BACK_MIN_LIFT_DP = 0.25f
private const val SNOWDRIFT_LIGHT_BACK_MAX_LIFT_DP = 0.42f
internal const val SNOWDRIFT_MAX_HEIGHT_DP = 5.0f
internal const val SNOWDRIFT_CORNER_MAX_HEIGHT_DP = 3.0f
private const val SNOWDRIFT_CORNER_TAPER_FRACTION = 0.08f
private const val SNOWDRIFT_SEGMENTS = 48
internal const val SNOW_CARD_CORNER_RADIUS_DP = 8f
private const val SNOW_CARD_BORDER_WIDTH_DP = 0.8f

internal const val SLEIGH_WIDTH_DP = 52f
internal const val SLEIGH_HEIGHT_DP = 16.5f
internal const val SLEIGH_SCALE_MIN = 0.93f
internal const val SLEIGH_SCALE_MAX = 1.07f
internal const val SLEIGH_NOSE_DOT_DIAMETER_DP = 1.6f
private const val SLEIGH_NOSE_GLOW_DIAMETER_DP = 3.8f
private const val SLEIGH_BITMAP_WIDTH = 260
private const val SLEIGH_BITMAP_HEIGHT = 84
private const val SLEIGH_LEAD_REINDEER_CENTER_U = 0.832f
private const val SLEIGH_LEAD_REINDEER_CENTER_V = 0.465f
private const val SLEIGH_REINDEER_RADIUS_U = 0.125f
private const val SLEIGH_REINDEER_RADIUS_V = 0.340f
private const val SLEIGH_REINDEER_NOSE_LOCAL_X = 0.96f
private const val SLEIGH_REINDEER_NOSE_LOCAL_Y = -0.44f
private const val SLEIGH_LEAD_NOSE_U =
    SLEIGH_LEAD_REINDEER_CENTER_U + SLEIGH_REINDEER_RADIUS_U * SLEIGH_REINDEER_NOSE_LOCAL_X
private const val SLEIGH_LEAD_NOSE_V =
    SLEIGH_LEAD_REINDEER_CENTER_V + SLEIGH_REINDEER_RADIUS_V * SLEIGH_REINDEER_NOSE_LOCAL_Y

internal const val SLEIGH_INITIAL_DELAY_MIN_SECONDS = 20.0f
internal const val SLEIGH_INITIAL_DELAY_MAX_SECONDS = 45.0f
internal const val SLEIGH_NEXT_INTERVAL_MIN_SECONDS = 60.0f
internal const val SLEIGH_NEXT_INTERVAL_MAX_SECONDS = 150.0f
internal const val SLEIGH_DEBUG_INITIAL_DELAY_MIN_SECONDS = 4.0f
internal const val SLEIGH_DEBUG_INITIAL_DELAY_MAX_SECONDS = 9.0f
internal const val SLEIGH_DEBUG_NEXT_INTERVAL_MIN_SECONDS = 14.0f
internal const val SLEIGH_DEBUG_NEXT_INTERVAL_MAX_SECONDS = 28.0f
internal const val SLEIGH_SKY_MODE_PROBABILITY = 0.55f
internal const val SLEIGH_FLIGHT_DURATION_MIN_SECONDS = 3.8f
internal const val SLEIGH_FLIGHT_DURATION_MAX_SECONDS = 5.5f
internal const val SLEIGH_MIN_ALTITUDE_FRACTION = 0.18f
internal const val SLEIGH_MAX_ALTITUDE_FRACTION = 0.45f
internal const val SLEIGH_MIN_STARDUST_COUNT = 6
internal const val SLEIGH_MAX_STARDUST_COUNT = 10
internal const val SLEIGH_GLIDE_MAX_SPRAY_COUNT = 9
internal const val SLEIGH_FADE_IN_FRACTION = 0.14f
internal const val SLEIGH_FADE_OUT_FRACTION = 0.16f
internal const val SLEIGH_RUNNER_BOTTOM_V = 0.885f
internal const val SLEIGH_RUNNER_NESTLE_DP = 0.4f
internal const val SLEIGH_GLIDE_MAX_PITCH_DEGREES = 12.0f

private const val SLEIGH_EDGE_MARGIN_RATIO = 0.45f
private const val SLEIGH_ARC_LIFT_MIN_FRACTION = 0.025f
private const val SLEIGH_ARC_LIFT_MAX_FRACTION = 0.055f
private const val SLEIGH_BOB_MIN_FRACTION = 0.008f
private const val SLEIGH_BOB_MAX_FRACTION = 0.016f
private const val SLEIGH_BOB_MIN_CYCLES = 1.5f
private const val SLEIGH_BOB_MAX_CYCLES = 2.6f
private const val SLEIGH_MAX_PITCH_DEGREES = 8.0f
private const val SLEIGH_STARDUST_MIN_LAG = 0.018f
private const val SLEIGH_STARDUST_MAX_LAG = 0.155f
private const val SLEIGH_GLIDE_SPRAY_MAX_LAG = 0.125f

private const val RESPAWN_TOP_STAGGER_DP = 12f
private const val SNOW_BOTTOM_FADE_FRACTION = 0.20f
private const val MAX_FRAME_DELTA_SECONDS = 0.05f
private const val TWO_PI = (2.0 * PI).toFloat()
private const val MILLIS_PER_DAY = 86_400_000L

private fun DrawScope.px(value: Float): Float = value.dp.toPx()
