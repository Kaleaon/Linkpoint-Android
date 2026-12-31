package app.linkpoint.viewer.security

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.PrivacyShieldController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class GuestHandoffPolicyAndControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun entryAndExitPoliciesFailClosedWhenBiometricsUnavailable() {
        assertTrue(
            BiometricGatePolicy.evaluateGuestHandoffEntry(BiometricCapability.NONE_ENROLLED) is GateDecision.FallbackUnavailable,
        )
        assertTrue(
            BiometricGatePolicy.evaluateGuestHandoffEntry(BiometricCapability.NO_HARDWARE) is GateDecision.FallbackUnavailable,
        )
        assertEquals(
            GateDecision.AllowDirectly,
            BiometricGatePolicy.evaluateGuestHandoffEntry(BiometricCapability.AVAILABLE),
        )

        assertTrue(
            BiometricGatePolicy.evaluateGuestHandoffExit(
                guestHandoffActive = true,
                capability = BiometricCapability.NONE_ENROLLED,
            ) is GateDecision.FallbackUnavailable,
        )
        assertEquals(
            GateDecision.RequirePrompt,
            BiometricGatePolicy.evaluateGuestHandoffExit(
                guestHandoffActive = true,
                capability = BiometricCapability.AVAILABLE,
            ),
        )
    }

    @Test
    fun paymentGateOverridesZeroAndBelowThresholdBypassDuringGuestHandoff() {
        // Even with gate disabled, threshold = 0, amount = 1, and unavailable hardware, guest handoff blocks.
        assertEquals(
            GateDecision.BlockedByGuestHandoff,
            BiometricGatePolicy.evaluatePaymentGate(
                enabled = false,
                thresholdLinden = 0,
                amountLinden = 1,
                capability = BiometricCapability.NO_HARDWARE,
                guestHandoffActive = true,
            ),
        )
        assertEquals(
            GateDecision.BlockedByGuestHandoff,
            BiometricGatePolicy.evaluatePaymentGate(
                enabled = true,
                thresholdLinden = 500,
                amountLinden = 10,
                capability = BiometricCapability.AVAILABLE,
                guestHandoffActive = true,
            ),
        )
        // Normal behavior resumes when guestHandoffActive is false.
        assertEquals(
            GateDecision.AllowDirectly,
            BiometricGatePolicy.evaluatePaymentGate(
                enabled = true,
                thresholdLinden = 500,
                amountLinden = 10,
                capability = BiometricCapability.AVAILABLE,
                guestHandoffActive = false,
            ),
        )
    }

    @Test
    fun dispatchGuestHandoffExitOnlyUnlocksOnVerifiedBiometricSuccess() {
        var unlocked = false
        var failedCount = 0
        BiometricGatePolicy.dispatchGuestHandoffExit(
            guestHandoffActive = true,
            capability = BiometricCapability.NONE_ENROLLED,
            prompt = { error("Should not prompt when unavailable") },
            onUnlocked = { unlocked = true },
            onDenied = { failedCount++ },
        )
        assertFalse(unlocked)
        assertEquals(1, failedCount)

        for (failure in listOf(
            BiometricAuthResult.Cancelled,
            BiometricAuthResult.Failed(10, "Cancelled"),
            BiometricAuthResult.NotAvailable(BiometricCapability.UNAVAILABLE),
        )) {
            unlocked = false
            failedCount = 0
            BiometricGatePolicy.dispatchGuestHandoffExit(
                guestHandoffActive = true,
                capability = BiometricCapability.AVAILABLE,
                prompt = { cb -> cb(failure) },
                onUnlocked = { unlocked = true },
                onDenied = { failedCount++ },
            )
            assertFalse("Must fail closed on $failure", unlocked)
            assertEquals(1, failedCount)
        }

        unlocked = false
        failedCount = 0
        BiometricGatePolicy.dispatchGuestHandoffExit(
            guestHandoffActive = true,
            capability = BiometricCapability.AVAILABLE,
            prompt = { cb -> cb(BiometricAuthResult.Succeeded) },
            onUnlocked = { unlocked = true },
            onDenied = { failedCount++ },
        )
        assertTrue(unlocked)
        assertEquals(0, failedCount)
    }

    @Test
    fun controllerCoordinatesPrivacyShieldSessionSyncScreenPinningAndLogoutReset() {
        val privacyShield = PrivacyShieldController(
            initialManualEnabled = false,
            persistManualEnabled = {},
        )
        var syncedActive = false
        var persistedPinning = true
        val controller = GuestHandoffController(
            initialScreenPinningEnabled = true,
            persistScreenPinningEnabled = { persistedPinning = it },
            onActiveChanged = { active ->
                privacyShield.setGuestHandoffActive(active)
                syncedActive = active
            },
        )

        val blocked = controller.enter(BiometricCapability.NONE_ENROLLED)
        assertTrue(blocked is GuestHandoffEntryResult.BlockedUnavailable)
        assertFalse(controller.state.value.active)
        assertFalse(privacyShield.state.value.isActive)
        assertFalse(syncedActive)

        val entered = controller.enter(BiometricCapability.AVAILABLE)
        assertEquals(GuestHandoffEntryResult.Entered, entered)
        assertTrue(controller.state.value.active)
        assertTrue(controller.state.value.screenPinningEnabled)
        assertTrue(privacyShield.state.value.isActive)
        assertTrue(privacyShield.state.value.guestHandoffActive)
        assertFalse(privacyShield.state.value.manualEnabled)
        assertTrue(syncedActive)

        // Screen pinning toggle cannot be mutated while Guest Handoff is active.
        controller.setScreenPinningEnabled(false)
        assertTrue(controller.state.value.screenPinningEnabled)
        assertTrue(persistedPinning)

        controller.setLockTaskActive(true)
        assertTrue(controller.state.value.lockTaskActive)

        controller.exitVerified()
        assertFalse(controller.state.value.active)
        assertFalse(controller.state.value.lockTaskActive)
        assertFalse(privacyShield.state.value.isActive)
        assertFalse(privacyShield.state.value.guestHandoffActive)
        assertFalse(syncedActive)

        // Screen pinning toggle can be updated once unlocked.
        controller.setScreenPinningEnabled(false)
        assertFalse(controller.state.value.screenPinningEnabled)
        assertFalse(persistedPinning)

        assertEquals(GuestHandoffEntryResult.Entered, controller.enter(BiometricCapability.AVAILABLE))
        assertTrue(controller.state.value.active)

        controller.resetOnLogout()
        assertFalse(controller.state.value.active)
        assertFalse(privacyShield.state.value.isActive)
        assertFalse(syncedActive)
    }
}
