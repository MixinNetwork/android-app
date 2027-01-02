package one.mixin.android.ui.home.web3.trade.perps

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PositionHealthGuidePreferencesTest {

    private class FakeTimestampStorage : PositionHealthTimestampStorage {
        private val map = mutableMapOf<String, Long>()

        override fun getHideUntil(key: String): Long = map[key] ?: 0L

        override fun setHideUntil(key: String, timestampMs: Long) {
            map[key] = timestampMs
        }
    }

    @Test
    fun dismissingOneCardKeepsSiblingVisibleAndDismissingBothHidesSection() {
        var now = 1_700_000_000_000L
        val store = PositionHealthGuideStore(FakeTimestampStorage(), clock = { now })

        val initial = store.visibleCards(PositionHealthLevel.HEALTHY, BigDecimal("10"))
        assertEquals(
            listOf(
                PositionHealthGuideCard.HEALTHY_PROFIT_TAKE_PROFIT,
                PositionHealthGuideCard.HEALTHY_PROFIT_ADD_POSITION,
            ),
            initial,
        )
        assertTrue(shouldShowPositionHealthGuideSection(initial))

        // Dismiss only the first card
        store.dismiss(PositionHealthGuideCard.HEALTHY_PROFIT_TAKE_PROFIT)
        val afterFirstDismiss = store.visibleCards(PositionHealthLevel.HEALTHY, BigDecimal("10"))
        assertEquals(listOf(PositionHealthGuideCard.HEALTHY_PROFIT_ADD_POSITION), afterFirstDismiss)
        assertTrue(shouldShowPositionHealthGuideSection(afterFirstDismiss))

        // Dismiss the second card -> section header must also hide
        store.dismiss(PositionHealthGuideCard.HEALTHY_PROFIT_ADD_POSITION)
        val afterSecondDismiss = store.visibleCards(PositionHealthLevel.HEALTHY, BigDecimal("10"))
        assertTrue(afterSecondDismiss.isEmpty())
        assertFalse(shouldShowPositionHealthGuideSection(afterSecondDismiss))
    }

    @Test
    fun dismissedCardStaysHiddenForFourteenDaysAndReappearsWhenExpired() {
        var now = 1_700_000_000_000L
        val store = PositionHealthGuideStore(FakeTimestampStorage(), clock = { now })

        val hideUntil = store.dismiss(PositionHealthGuideCard.CRITICAL_REDUCE_POSITION)
        assertEquals(now + POSITION_HEALTH_GUIDE_HIDE_DURATION_MS, hideUntil)
        assertTrue(store.isDismissed(PositionHealthGuideCard.CRITICAL_REDUCE_POSITION))

        // 1ms before expiration -> still hidden
        now = hideUntil - 1L
        assertTrue(store.isDismissed(PositionHealthGuideCard.CRITICAL_REDUCE_POSITION))
        assertEquals(
            listOf(PositionHealthGuideCard.CRITICAL_STOP_LOSS),
            store.visibleCards(PositionHealthLevel.CRITICAL, BigDecimal("-50")),
        )

        // Exactly at 14-day expiration -> reappears automatically in original order
        now = hideUntil
        assertFalse(store.isDismissed(PositionHealthGuideCard.CRITICAL_REDUCE_POSITION))
        assertEquals(
            listOf(
                PositionHealthGuideCard.CRITICAL_REDUCE_POSITION,
                PositionHealthGuideCard.CRITICAL_STOP_LOSS,
            ),
            store.visibleCards(PositionHealthLevel.CRITICAL, BigDecimal("-50")),
        )
    }

    @Test
    fun dismissingHealthyCardDoesNotSuppressCriticalWarningCard() {
        val now = 1_700_000_000_000L
        val store = PositionHealthGuideStore(FakeTimestampStorage(), clock = { now })

        store.dismiss(PositionHealthGuideCard.HEALTHY_LOSS_STOP_LOSS)
        assertTrue(store.isDismissed(PositionHealthGuideCard.HEALTHY_LOSS_STOP_LOSS))
        assertFalse(store.isDismissed(PositionHealthGuideCard.MODERATE_STOP_LOSS))
        assertFalse(store.isDismissed(PositionHealthGuideCard.CRITICAL_STOP_LOSS))

        val criticalVisible = store.visibleCards(PositionHealthLevel.CRITICAL, BigDecimal("-100"))
        assertEquals(
            listOf(
                PositionHealthGuideCard.CRITICAL_REDUCE_POSITION,
                PositionHealthGuideCard.CRITICAL_STOP_LOSS,
            ),
            criticalVisible,
        )
    }

    @Test
    fun hidesTakeProfitOrStopLossCardWhenAlreadyConfigured() {
        val store = PositionHealthGuideStore(FakeTimestampStorage(), clock = { 1_700_000_000_000L })

        val profitWithTp = store.visibleCards(
            level = PositionHealthLevel.HEALTHY,
            unrealizedPnl = BigDecimal("10"),
            hasTakeProfit = true,
            hasStopLoss = false,
        )
        assertEquals(listOf(PositionHealthGuideCard.HEALTHY_PROFIT_ADD_POSITION), profitWithTp)

        val moderateWithSl = store.visibleCards(
            level = PositionHealthLevel.MODERATE,
            unrealizedPnl = BigDecimal("-10"),
            hasTakeProfit = false,
            hasStopLoss = true,
        )
        assertEquals(listOf(PositionHealthGuideCard.MODERATE_ADJUST_POSITION), moderateWithSl)

        val criticalWithSl = store.visibleCards(
            level = PositionHealthLevel.CRITICAL,
            unrealizedPnl = BigDecimal("-10"),
            hasTakeProfit = false,
            hasStopLoss = true,
        )
        assertEquals(listOf(PositionHealthGuideCard.CRITICAL_REDUCE_POSITION), criticalWithSl)
    }

    @Test
    fun allGuideCardsHaveUniquePreferenceKeys() {
        val keys = PositionHealthGuideCard.entries.map(::getPositionHealthGuidePreferenceKey)
        assertEquals(keys.size, keys.distinct().size)
    }
}
