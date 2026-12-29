package one.mixin.android.ui.home.web3.trade.perps

import one.mixin.android.api.response.perps.PerpsPositionItem
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.roundToInt

internal const val POSITION_HEALTH_MIN_SCORE = 0
internal const val POSITION_HEALTH_MAX_SCORE = 100
internal const val POSITION_HEALTH_MODERATE_THRESHOLD = 30
internal const val POSITION_HEALTH_HEALTHY_THRESHOLD = 60
internal val POSITION_HEALTH_TARGET_DISTANCE = BigDecimal("0.10")

private const val HEALTH_CALCULATION_SCALE = 16
private val ONE_HUNDRED = BigDecimal(100)

enum class PositionHealthLevel {
    HEALTHY,
    MODERATE,
    CRITICAL,
}

enum class PositionHealthAction {
    TAKE_PROFIT,
    STOP_LOSS,
    ADD_POSITION,
    REDUCE_POSITION,
    ADJUST_POSITION,
    ADD_MARGIN,
}

enum class PositionHealthGuideCard(
    val storageKey: String,
    val action: PositionHealthAction,
) {
    HEALTHY_PROFIT_TAKE_PROFIT("healthy_profit_take_profit", PositionHealthAction.TAKE_PROFIT),
    HEALTHY_PROFIT_ADD_POSITION("healthy_profit_add_position", PositionHealthAction.ADD_POSITION),
    HEALTHY_LOSS_STOP_LOSS("healthy_loss_stop_loss", PositionHealthAction.STOP_LOSS),
    HEALTHY_LOSS_REDUCE_POSITION("healthy_loss_reduce_position", PositionHealthAction.REDUCE_POSITION),
    MODERATE_STOP_LOSS("moderate_stop_loss", PositionHealthAction.STOP_LOSS),
    MODERATE_ADJUST_POSITION("moderate_adjust_position", PositionHealthAction.ADJUST_POSITION),
    CRITICAL_REDUCE_POSITION("critical_reduce_position", PositionHealthAction.REDUCE_POSITION),
    CRITICAL_STOP_LOSS("critical_stop_loss", PositionHealthAction.STOP_LOSS),
}

data class PositionHealthMetrics(
    val liquidationDistance: BigDecimal,
    val liquidationDistancePercent: BigDecimal,
    val score: Int,
    val level: PositionHealthLevel,
    val recommendedAddMargin: BigDecimal?,
    val recommendedAddMarginDisplay: BigDecimal?,
    val unrealizedPnl: BigDecimal,
    val isLong: Boolean,
    val markPrice: BigDecimal,
    val entryPrice: BigDecimal?,
    val liquidationPrice: BigDecimal,
)

data class PositionHealthSliderPreviewState(
    val actualScore: Int,
    val actualDistancePercent: BigDecimal,
    val draggedScore: Int? = null,
) {
    val isDragging: Boolean
        get() = draggedScore != null

    val displayScore: Int
        get() = (draggedScore ?: actualScore).coerceIn(POSITION_HEALTH_MIN_SCORE, POSITION_HEALTH_MAX_SCORE)

    val displayLevel: PositionHealthLevel
        get() = resolvePositionHealthLevel(displayScore)

    val displayDistancePercentText: String
        get() = formatPositionHealthPreviewDistancePercent(
            previewScore = displayScore,
            actualScore = actualScore,
            actualDistancePercent = actualDistancePercent,
            isPreviewing = isDragging,
        )

    fun onDragFraction(fraction: Float): PositionHealthSliderPreviewState {
        val clamped = fraction.coerceIn(0f, 1f)
        val preview = (clamped * POSITION_HEALTH_MAX_SCORE).roundToInt()
            .coerceIn(POSITION_HEALTH_MIN_SCORE, POSITION_HEALTH_MAX_SCORE)
        return copy(draggedScore = preview)
    }

    fun onDragEnd(): PositionHealthSliderPreviewState = copy(draggedScore = null)
}

internal fun calculateLiquidationDistance(
    isLong: Boolean,
    markPrice: BigDecimal,
    liquidationPrice: BigDecimal,
): BigDecimal? {
    if (markPrice <= BigDecimal.ZERO) return null
    if (isLong) {
        if (liquidationPrice < BigDecimal.ZERO) return null
    } else if (liquidationPrice <= BigDecimal.ZERO) {
        return null
    }
    val numerator = if (isLong) {
        markPrice.subtract(liquidationPrice)
    } else {
        liquidationPrice.subtract(markPrice)
    }
    return numerator.divide(markPrice, HEALTH_CALCULATION_SCALE, RoundingMode.HALF_UP)
}

internal fun calculatePositionHealthScore(liquidationDistance: BigDecimal): Int {
    if (liquidationDistance <= BigDecimal.ZERO) return POSITION_HEALTH_MIN_SCORE
    val normalized = liquidationDistance
        .divide(POSITION_HEALTH_TARGET_DISTANCE, HEALTH_CALCULATION_SCALE, RoundingMode.HALF_UP)
        .min(BigDecimal.ONE)
    return normalized
        .multiply(ONE_HUNDRED)
        .setScale(0, RoundingMode.HALF_UP)
        .toInt()
        .coerceIn(POSITION_HEALTH_MIN_SCORE, POSITION_HEALTH_MAX_SCORE)
}

internal fun resolvePositionHealthLevel(score: Int): PositionHealthLevel =
    when {
        score >= POSITION_HEALTH_HEALTHY_THRESHOLD -> PositionHealthLevel.HEALTHY
        score >= POSITION_HEALTH_MODERATE_THRESHOLD -> PositionHealthLevel.MODERATE
        else -> PositionHealthLevel.CRITICAL
    }

/**
 * Isolated margin linear derivation for reaching [targetDistance] (default 10%, score 100):
 * - Long target liquidation price:  P'_liq = P_mark * (1 - targetDistance)
 *   deltaM = Q * (P_liq - P'_liq) = Q * P_mark * (targetDistance - d)
 * - Short target liquidation price: P'_liq = P_mark * (1 + targetDistance)
 *   deltaM = Q * (P'_liq - P_liq) = Q * P_mark * (targetDistance - d)
 */
internal fun calculateAddMarginForTargetDistance(
    isLong: Boolean,
    quantity: BigDecimal,
    markPrice: BigDecimal,
    liquidationPrice: BigDecimal,
    targetDistance: BigDecimal = POSITION_HEALTH_TARGET_DISTANCE,
): BigDecimal? {
    val absQuantity = quantity.abs()
    if (absQuantity <= BigDecimal.ZERO || markPrice <= BigDecimal.ZERO) {
        return null
    }
    if (isLong) {
        if (liquidationPrice < BigDecimal.ZERO) return null
    } else if (liquidationPrice <= BigDecimal.ZERO) {
        return null
    }
    if (targetDistance <= BigDecimal.ZERO) return BigDecimal.ZERO
    val targetLiquidationPrice = if (isLong) {
        markPrice.multiply(BigDecimal.ONE.subtract(targetDistance))
    } else {
        markPrice.multiply(BigDecimal.ONE.add(targetDistance))
    }
    val priceDelta = if (isLong) {
        liquidationPrice.subtract(targetLiquidationPrice)
    } else {
        targetLiquidationPrice.subtract(liquidationPrice)
    }
    if (priceDelta <= BigDecimal.ZERO) return BigDecimal.ZERO
    return absQuantity.multiply(priceDelta)
}

internal fun roundRecommendedAddMargin(amount: BigDecimal?): BigDecimal? {
    if (amount == null || amount <= BigDecimal.ZERO) return null
    return amount.setScale(2, RoundingMode.CEILING)
}

internal fun resolvePositionHealthMarkPrice(vararg candidates: String?): String? =
    candidates.firstOrNull { raw ->
        raw?.toBigDecimalOrNull()?.let { it > BigDecimal.ZERO } == true
    }

internal fun calculatePositionHealth(
    position: PerpsPositionItem,
    markPriceOverride: String? = null,
): PositionHealthMetrics? {
    val markPrice = resolvePositionHealthMarkPrice(markPriceOverride, position.markPrice)
        ?.toBigDecimalOrNull()
        ?: return null
    val liquidationPrice = position.liquidationPrice?.takeIf { it.isNotBlank() }?.toBigDecimalOrNull()
        ?: return null
    val isLong = !position.side.equals("short", ignoreCase = true)
    val distance = calculateLiquidationDistance(isLong, markPrice, liquidationPrice) ?: return null
    val distancePercent = distance.max(BigDecimal.ZERO)
        .multiply(ONE_HUNDRED)
        .setScale(2, RoundingMode.HALF_UP)
    val score = calculatePositionHealthScore(distance)
    val level = resolvePositionHealthLevel(score)
    val quantity = position.quantity.toBigDecimalOrNull()?.abs()
    val recommendedAddMargin = quantity?.let {
        calculateAddMarginForTargetDistance(
            isLong = isLong,
            quantity = it,
            markPrice = markPrice,
            liquidationPrice = liquidationPrice,
        )
    }
    val unrealizedPnl = position.unrealizedPnl?.toBigDecimalOrNull() ?: BigDecimal.ZERO
    val entryPrice = position.entryPrice.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
    return PositionHealthMetrics(
        liquidationDistance = distance,
        liquidationDistancePercent = distancePercent,
        score = score,
        level = level,
        recommendedAddMargin = recommendedAddMargin,
        recommendedAddMarginDisplay = roundRecommendedAddMargin(recommendedAddMargin),
        unrealizedPnl = unrealizedPnl,
        isLong = isLong,
        markPrice = markPrice,
        entryPrice = entryPrice,
        liquidationPrice = liquidationPrice,
    )
}

internal fun resolvePositionHealthGuideCards(
    level: PositionHealthLevel,
    unrealizedPnl: BigDecimal,
): List<PositionHealthGuideCard> =
    when (level) {
        PositionHealthLevel.HEALTHY -> {
            if (unrealizedPnl >= BigDecimal.ZERO) {
                listOf(
                    PositionHealthGuideCard.HEALTHY_PROFIT_TAKE_PROFIT,
                    PositionHealthGuideCard.HEALTHY_PROFIT_ADD_POSITION,
                )
            } else {
                listOf(
                    PositionHealthGuideCard.HEALTHY_LOSS_STOP_LOSS,
                    PositionHealthGuideCard.HEALTHY_LOSS_REDUCE_POSITION,
                )
            }
        }
        PositionHealthLevel.MODERATE -> listOf(
            PositionHealthGuideCard.MODERATE_STOP_LOSS,
            PositionHealthGuideCard.MODERATE_ADJUST_POSITION,
        )
        PositionHealthLevel.CRITICAL -> listOf(
            PositionHealthGuideCard.CRITICAL_REDUCE_POSITION,
            PositionHealthGuideCard.CRITICAL_STOP_LOSS,
        )
    }

internal fun formatPositionHealthDistancePercent(distancePercent: BigDecimal): String =
    "${distancePercent.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP).toPlainString()}%"

internal fun formatPositionHealthPreviewDistancePercent(
    previewScore: Int,
    actualScore: Int,
    actualDistancePercent: BigDecimal,
    isPreviewing: Boolean,
): String {
    if (!isPreviewing) {
        return formatPositionHealthDistancePercent(actualDistancePercent)
    }
    val clamped = previewScore.coerceIn(POSITION_HEALTH_MIN_SCORE, POSITION_HEALTH_MAX_SCORE)
    return String.format(Locale.US, "%.2f%%", clamped / 10.0)
}
