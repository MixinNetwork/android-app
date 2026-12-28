package one.mixin.android.ui.qr

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BaseCameraxRebindStateTest {
    @Test
    fun focusReturnBeforeFinalizeDefersRebindUntilEditorExits() {
        val state = CameraRebindState()

        // Split-screen focus lost while video recording is active and stopping asynchronously.
        assertTrue(state.onFocusLost(isRecordingVideo = true, isEditFragmentVisible = false))
        assertTrue(state.cameraPausedForMultiWindow)

        // Focus returns before Finalize arrives: must defer instead of rebinding under pending editor.
        assertFalse(
            state.onFocusRegained(
                hasCamera = false,
                isRecordingVideo = true,
                isEditFragmentVisible = false,
            ),
        )
        assertFalse(state.cameraPausedForMultiWindow)
        assertTrue(state.pendingViewportRebind)

        // Finalize succeeds and opens EditFragment synchronously before isAdded becomes true.
        state.onEditorOpened()
        assertTrue(state.isEditOpen)
        assertFalse(state.consumePendingViewportRebind(isRecordingVideo = false, isEditFragmentVisible = false))
        assertTrue(state.pendingViewportRebind)

        // Once the editor exits, the deferred rebind runs once.
        assertTrue(state.onEditorClosed(isRecordingVideo = false))
        assertFalse(state.isEditOpen)
        assertFalse(state.pendingViewportRebind)
    }

    @Test
    fun focusReturnBeforeFinalizeRebindsWhenClipIsShortOrErrors() {
        val state = CameraRebindState()

        assertTrue(state.onFocusLost(isRecordingVideo = true, isEditFragmentVisible = false))
        assertFalse(
            state.onFocusRegained(
                hasCamera = false,
                isRecordingVideo = true,
                isEditFragmentVisible = false,
            ),
        )
        assertTrue(state.pendingViewportRebind)

        // Finalize ends without opening editor (short clip or error): pending rebind applies now.
        assertTrue(state.consumePendingViewportRebind(isRecordingVideo = false, isEditFragmentVisible = false))
        assertFalse(state.pendingViewportRebind)
    }

    @Test
    fun resizeAndFocusEventsAfterOpenEditBeforeFragmentIsAddedRemainDeferredUntilExit() {
        val state = CameraRebindState()

        // Viewport change during recording is deferred.
        assertFalse(state.onViewportChange(isRecordingVideo = true, isEditFragmentVisible = false))
        assertTrue(state.pendingViewportRebind)

        // Finalize opens editor synchronously; EditFragment.isAdded is still false (async transaction).
        state.onEditorOpened()

        // A resize arriving before isAdded becomes true must stay deferred.
        assertFalse(state.onViewportChange(isRecordingVideo = false, isEditFragmentVisible = false))
        assertTrue(state.pendingViewportRebind)

        // Focus loss and return before isAdded becomes true must also preserve pending rebind.
        assertTrue(state.onFocusLost(isRecordingVideo = false, isEditFragmentVisible = false))
        assertFalse(
            state.onFocusRegained(
                hasCamera = false,
                isRecordingVideo = false,
                isEditFragmentVisible = false,
            ),
        )
        assertTrue(state.pendingViewportRebind)

        // Editor closes -> pending rebind applies cleanly.
        assertTrue(state.onEditorClosed(isRecordingVideo = false))
        assertFalse(state.isEditOpen)
        assertFalse(state.pendingViewportRebind)
    }

    @Test
    fun editorClosingWhileUnfocusedDefersRebindUntilFocusReturns() {
        val state = CameraRebindState()

        state.onEditorOpened()
        assertTrue(state.onFocusLost(isRecordingVideo = false, isEditFragmentVisible = true))

        // Editor closes while split-screen focus is still lost: must not rebind while paused.
        assertFalse(state.onEditorClosed(isRecordingVideo = false))
        assertFalse(state.isEditOpen)

        // Focus returns after editor closed -> rebinds immediately.
        assertTrue(
            state.onFocusRegained(
                hasCamera = false,
                isRecordingVideo = false,
                isEditFragmentVisible = false,
            ),
        )
        assertFalse(state.pendingViewportRebind)
    }
}
