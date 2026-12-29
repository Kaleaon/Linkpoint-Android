package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerCapturePolicyTest {
    @Test
    fun shouldCaptureAllowsPassiveFloatersAndBlocksFocusedFloater() {
        assertTrue(
            "Passive visible desktop floaters without focus must allow mouselook pointer capture",
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = false,
                isInPip = false,
                dockedPanelOpen = false,
                theaterCockpitActive = false,
                desktopFloaterFocused = false,
            ),
        )
        assertFalse(
            "Focused desktop floater must suppress hardware pointer capture",
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = false,
                isInPip = false,
                dockedPanelOpen = false,
                theaterCockpitActive = false,
                desktopFloaterFocused = true,
            ),
        )
    }

    @Test
    fun focusingFloaterReleasesCapturePolicyDrivenAndViewportClickRecapturesWhenNonModal() {
        val tracker = PointerCaptureStateTracker()
        var desktopFloaterFocused = false
        var desktopModalOverlayOpen = false

        fun shouldCaptureNow(
            desktopFloaterFocusedOverride: Boolean = desktopFloaterFocused,
        ): Boolean = PointerCapturePolicy.shouldCapture(
            isMouselook = true,
            worldActive = true,
            windowHasFocus = true,
            overlayOpen = desktopModalOverlayOpen,
            textInputFocused = false,
            desktopFloaterFocused = desktopFloaterFocusedOverride,
        )

        // Acquire capture while passive floaters are open and unfocused.
        assertTrue(shouldCaptureNow())
        tracker.onPolicyUpdated(true)
        assertEquals(
            PointerCaptureLossAction.NONE,
            tracker.onPointerCaptureChanged(hasCapture = true, shouldCapture = true, isMouselookForced = false),
        )
        assertTrue(tracker.isCaptured)

        // Focusing a desktop floater causes a policy-driven release without exiting mouselook.
        desktopFloaterFocused = true
        assertFalse(shouldCaptureNow())
        tracker.onPolicyUpdated(false)
        assertEquals(
            PointerCaptureLossAction.NONE,
            tracker.onPointerCaptureChanged(hasCapture = false, shouldCapture = false, isMouselookForced = false),
        )
        assertFalse(tracker.isCaptured)
        assertFalse(tracker.awaitingClickRecapture)
        assertFalse(tracker.shouldRecaptureOnViewportClick(shouldCapture = shouldCaptureNow(), pointerCaptured = false))

        // Primary mouse click on the viewport evaluates recapture with non-modal floater focus cleared.
        assertTrue(
            tracker.shouldRecaptureOnViewportClick(
                shouldCapture = shouldCaptureNow(desktopFloaterFocusedOverride = desktopModalOverlayOpen),
                pointerCaptured = false,
            ),
        )

        // Synchronously clearing desktopFloaterFocused on touch-down allows recapture.
        desktopFloaterFocused = false
        assertTrue(shouldCaptureNow())
        tracker.onPolicyUpdated(true)
        assertEquals(
            PointerCaptureLossAction.NONE,
            tracker.onPointerCaptureChanged(hasCapture = true, shouldCapture = true, isMouselookForced = false),
        )
        assertTrue(tracker.isCaptured)

        // Desktop modal overlay keeps capture blocked even on viewport clicks.
        desktopModalOverlayOpen = true
        desktopFloaterFocused = true
        assertFalse(shouldCaptureNow())
        tracker.onPolicyUpdated(false)
        assertEquals(
            PointerCaptureLossAction.NONE,
            tracker.onPointerCaptureChanged(hasCapture = false, shouldCapture = false, isMouselookForced = false),
        )
        assertFalse(
            tracker.shouldRecaptureOnViewportClick(
                shouldCapture = shouldCaptureNow(desktopFloaterFocusedOverride = desktopModalOverlayOpen),
                pointerCaptured = false,
            ),
        )
    }
}
