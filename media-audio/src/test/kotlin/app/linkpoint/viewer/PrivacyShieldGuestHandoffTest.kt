package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PrivacyShieldGuestHandoffTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun guestHandoffForcesPrivacyShieldActiveWithoutMutatingManualPreference() {
        val state = PrivacyShieldState(
            manualEnabled = false,
            screenRecordingActive = false,
            guestHandoffActive = true,
        )

        assertTrue(state.isActive)
        assertFalse(state.manualEnabled)
        assertFalse(state.effectiveShowHoverTextWorld(savedShowHoverText = true, rlvaAllowsWorldHoverText = true))
        assertFalse(state.effectiveShowHoverTextHud(savedShowHoverText = true, rlvaAllowsHudHoverText = true))
        assertFalse(state.effectiveShowSpatialPins(rlvaAllowsLocation = true))
        assertFalse(state.effectiveShowAvatarNameplates(savedShowAvatarNameplates = true, rlvaAllowsNames = true))
        assertFalse(state.effectiveShowChatBubbles(savedShowChatBubbles = true, rlvaCanReceiveChat = true))
        assertTrue(state.effectiveHideLocation(rlvaHidesLocation = false))
    }

    @Test
    fun headerPillTapShowsGuestHandoffLockedNoticeAndNeverDisablesProtection() {
        val state = PrivacyShieldState(
            manualEnabled = false,
            guestHandoffActive = true,
        )
        var disabledCalled = false

        val outcome = PrivacyShieldPolicy.handleHeaderPillTap(
            state = state,
            onDisableManual = { disabledCalled = true },
        )

        assertEquals(PrivacyShieldPolicy.HeaderTapOutcome.SHOW_GUEST_HANDOFF_LOCKED_NOTICE, outcome)
        assertFalse(disabledCalled)
    }

    @Test
    fun controllerPreservesSavedManualEnabledAcrossGuestHandoffLifecycle() {
        var persistedManual = false
        val controller = PrivacyShieldController(
            initialManualEnabled = false,
            persistManualEnabled = { persistedManual = it },
        )

        assertFalse(controller.state.value.isActive)
        assertFalse(controller.state.value.manualEnabled)

        controller.setGuestHandoffActive(true)
        assertTrue(controller.state.value.guestHandoffActive)
        assertTrue(controller.state.value.isActive)
        assertFalse(controller.state.value.manualEnabled)
        assertFalse(persistedManual)

        // Attempting to disable manual shield while Guest Handoff is active must be ignored.
        controller.setManualEnabled(false)
        assertTrue(controller.state.value.isActive)
        assertTrue(controller.state.value.guestHandoffActive)
        assertFalse(persistedManual)

        // Exiting Guest Handoff restores the original saved manual preference (off).
        controller.setGuestHandoffActive(false)
        assertFalse(controller.state.value.guestHandoffActive)
        assertFalse(controller.state.value.isActive)
        assertFalse(controller.state.value.manualEnabled)
        assertFalse(persistedManual)
    }

    @Test
    fun controllerPreservesManualEnabledTrueAfterGuestHandoffExits() {
        var persistedManual = true
        val controller = PrivacyShieldController(
            initialManualEnabled = true,
            persistManualEnabled = { persistedManual = it },
        )

        controller.setGuestHandoffActive(true)
        assertTrue(controller.state.value.isActive)
        assertTrue(controller.state.value.manualEnabled)

        controller.setGuestHandoffActive(false)
        assertFalse(controller.state.value.guestHandoffActive)
        assertTrue(controller.state.value.isActive)
        assertTrue(controller.state.value.manualEnabled)
        assertTrue(persistedManual)
    }
}
