package one.mixin.android.ui.home.web3.trade.perps

import android.content.SharedPreferences
import one.mixin.android.extension.putLong

internal const val POSITION_HEALTH_GUIDE_HIDE_DURATION_MS = 14L * 24 * 60 * 60 * 1000
internal const val PREF_POSITION_HEALTH_HIDE_CARD_PREFIX = "pref_perps_health_hide_card_"

internal interface PositionHealthTimestampStorage {
    fun getHideUntil(key: String): Long
    fun setHideUntil(key: String, timestampMs: Long)
}

internal class SharedPreferencesPositionHealthStorage(
    private val preferences: SharedPreferences,
) : PositionHealthTimestampStorage {
    override fun getHideUntil(key: String): Long = preferences.getLong(key, 0L)

    override fun setHideUntil(key: String, timestampMs: Long) {
        preferences.putLong(key, timestampMs)
    }
}

internal fun getPositionHealthGuidePreferenceKey(card: PositionHealthGuideCard): String =
    "$PREF_POSITION_HEALTH_HIDE_CARD_PREFIX${card.storageKey}"

internal class PositionHealthGuideStore(
    private val storage: PositionHealthTimestampStorage,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(
        preferences: SharedPreferences,
        clock: () -> Long = System::currentTimeMillis,
    ) : this(SharedPreferencesPositionHealthStorage(preferences), clock)

    fun isDismissed(card: PositionHealthGuideCard, now: Long = clock()): Boolean =
        now < storage.getHideUntil(getPositionHealthGuidePreferenceKey(card))

    fun dismiss(card: PositionHealthGuideCard, now: Long = clock()): Long {
        val until = now + POSITION_HEALTH_GUIDE_HIDE_DURATION_MS
        storage.setHideUntil(getPositionHealthGuidePreferenceKey(card), until)
        return until
    }

    fun visibleCards(
        level: PositionHealthLevel,
        unrealizedPnl: java.math.BigDecimal,
        now: Long = clock(),
    ): List<PositionHealthGuideCard> =
        filterVisiblePositionHealthGuideCards(
            cards = resolvePositionHealthGuideCards(level, unrealizedPnl),
            isDismissed = { card -> isDismissed(card, now) },
        )
}

internal fun filterVisiblePositionHealthGuideCards(
    cards: List<PositionHealthGuideCard>,
    isDismissed: (PositionHealthGuideCard) -> Boolean,
): List<PositionHealthGuideCard> = cards.filterNot(isDismissed)

internal fun shouldShowPositionHealthGuideSection(
    visibleCards: List<PositionHealthGuideCard>,
): Boolean = visibleCards.isNotEmpty()
