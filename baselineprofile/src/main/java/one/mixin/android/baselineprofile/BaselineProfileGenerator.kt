package one.mixin.android.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates a Baseline Profile covering cold startup and core Compose journeys
 * (wallet home, markets/trade lists, and perpetuals detail when signed in).
 *
 * Run with:
 * `./gradlew :app:generateGooglePlayBaselineProfile`
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        val targetAppId = InstrumentationRegistry.getArguments().getString("targetAppId")
            ?: "one.mixin.messenger"

        rule.collect(
            packageName = targetAppId,
            includeInStartupProfile = true,
        ) {
            pressHome()
            startActivityAndWait()
            device.waitForIdle()

            // Exercise core signed-in tabs when present; unauthenticated runs still capture startup.
            val walletTab = device.wait(Until.findObject(By.res(targetAppId, "nav_wallet")), 3_000L)
            if (walletTab != null) {
                walletTab.click()
                device.waitForIdle()
                scrollFirstScrollable()

                device.findObject(By.res(targetAppId, "nav_market"))?.let { marketTab ->
                    marketTab.click()
                    device.waitForIdle()
                    scrollFirstScrollable()
                }

                device.findObject(By.res(targetAppId, "nav_chat"))?.let { chatTab ->
                    chatTab.click()
                    device.waitForIdle()
                    scrollFirstScrollable()
                }
            }
        }
    }

    private fun MacrobenchmarkScope.scrollFirstScrollable() {
        val scrollable = device.findObject(By.scrollable(true)) ?: return
        scrollable.setGestureMargin(device.displayWidth / 5)
        scrollable.fling(Direction.DOWN)
        device.waitForIdle()
        scrollable.fling(Direction.UP)
        device.waitForIdle()
    }
}
