package one.mixin.android.util.analytics

import com.google.firebase.analytics.FirebaseAnalytics
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals

class AnalyticsTrackerTest {
    private val firebase = mock(FirebaseAnalytics::class.java)

    @Before
    fun setUp() = ReflectionHelpers.setField(AnalyticsTracker, "cachedFirebaseAnalytics", firebase)

    @After
    fun tearDown() = ReflectionHelpers.setField(AnalyticsTracker, "cachedFirebaseAnalytics", null)

    @Test
    fun fullCloseAndPartialReductionUseSeparateEvents() {
        for (isFullClose in listOf(true, false)) {
            AnalyticsTracker.trackPerpsClosePreviewConfirm(isFullClose)
            AnalyticsTracker.trackPerpsClosePreviewCancel(isFullClose)
            AnalyticsTracker.trackPerpsCloseEnd(isFullClose)
        }

        assertEquals(
            listOf(
                "perps_close_preview_confirm",
                "perps_close_preview_cancel",
                "perps_close_end",
                "perps_reduce_position_preview_confirm",
                "perps_reduce_position_preview_cancel",
                "perps_reduce_position_end",
            ),
            mockingDetails(firebase).invocations.map { it.arguments[0] },
        )
    }
}
