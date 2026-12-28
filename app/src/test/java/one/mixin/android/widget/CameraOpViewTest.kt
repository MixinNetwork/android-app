package one.mixin.android.widget

import android.app.Application
import android.os.Looper
import android.view.MotionEvent
import one.mixin.android.MixinApplication
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [35])
class CameraOpViewTest {
    @Test
    fun stopProgressFinalizesDurationStopsTimerAndIgnoresSubsequentUpEvent() {
        val context = RuntimeEnvironment.getApplication()
        MixinApplication.appContext = context
        val view = CameraOpView(context)
        view.setMaxDuration(30)

        var stopCount = 0
        var lastStoppedTime = -1f
        view.setCameraOpCallback(
            object : CameraOpView.CameraOpCallback {
                override fun onClick() = Unit

                override fun readyForProgress() = Unit

                override fun onProgressStop(time: Float) {
                    stopCount += 1
                    lastStoppedTime = time
                }
            },
        )

        val downEvent = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 50f, 50f, 0)
        view.onLongPress(downEvent)
        downEvent.recycle()
        assertTrue(view.isRecording())

        view.startProgress()
        // Advance 1.5s so progress ticks multiple times past the 1s minimum clip duration.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1500))

        assertTrue(view.stopProgress())
        assertFalse(view.isRecording())
        assertEquals(1, stopCount)
        assertTrue(view.time >= 1f, "Expected finalized duration >= 1s, got ${view.time}")
        assertEquals(view.time, lastStoppedTime)

        val finalizedTime = view.time
        // Subsequent timer ticks must not fire after stopProgress().
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        assertEquals(1, stopCount)
        assertEquals(finalizedTime, view.time)

        // Releasing the shutter later must not trigger onProgressStop a second time.
        val upEvent = MotionEvent.obtain(0L, 2000L, MotionEvent.ACTION_UP, 50f, 50f, 0)
        view.onTouchEvent(upEvent)
        upEvent.recycle()
        assertEquals(1, stopCount)
        assertFalse(view.stopProgress())
    }

    @Test
    fun stopProgressReturnsFalseWhenNotRecording() {
        val context = RuntimeEnvironment.getApplication()
        MixinApplication.appContext = context
        val view = CameraOpView(context)
        view.setMaxDuration(30)

        var stopCount = 0
        view.setCameraOpCallback(
            object : CameraOpView.CameraOpCallback {
                override fun onClick() = Unit

                override fun readyForProgress() = Unit

                override fun onProgressStop(time: Float) {
                    stopCount += 1
                }
            },
        )

        assertFalse(view.stopProgress())
        assertEquals(0, stopCount)
        assertEquals(0f, view.time)
    }

    @Test
    fun cancelProgressStopsTimerWithoutCallbackOrDurationReset() {
        val context = RuntimeEnvironment.getApplication()
        MixinApplication.appContext = context
        val view = CameraOpView(context)
        view.setMaxDuration(30)
        view.time = 2.5f

        var stopCount = 0
        view.setCameraOpCallback(
            object : CameraOpView.CameraOpCallback {
                override fun onClick() = Unit

                override fun readyForProgress() = Unit

                override fun onProgressStop(time: Float) {
                    stopCount += 1
                }
            },
        )

        val downEvent = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 50f, 50f, 0)
        view.onLongPress(downEvent)
        downEvent.recycle()
        view.startProgress()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))

        view.cancelProgress()
        assertFalse(view.isRecording())
        assertEquals(0, stopCount)
        assertEquals(2.5f, view.time)

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(0, stopCount)
        assertEquals(2.5f, view.time)
    }
}
