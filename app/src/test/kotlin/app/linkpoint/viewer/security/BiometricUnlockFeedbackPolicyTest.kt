package app.linkpoint.viewer.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BiometricUnlockFeedbackPolicyTest {

    @Test
    fun profileSelectionNeverAutoUnlocks() {
        assertFalse(BiometricUnlockFeedbackPolicy.autoUnlockOnProfileSelection)
    }

    @Test
    fun successfulUnlockHasNoFeedback() {
        val outcome = BiometricUnlockFeedbackPolicy.outcomeFor(
            BiometricAuthResult.Succeeded,
            storedPasswordFound = true,
        )
        assertEquals(BiometricUnlockOutcome.UNLOCKED, outcome)
        assertNull(BiometricUnlockFeedbackPolicy.feedbackFor(outcome))
    }

    @Test
    fun succeededPromptWithMissingSavedPasswordIsNotFound() {
        val outcome = BiometricUnlockFeedbackPolicy.outcomeFor(
            BiometricAuthResult.Succeeded,
            storedPasswordFound = false,
        )
        assertEquals(BiometricUnlockOutcome.NOT_FOUND, outcome)
        val feedback = BiometricUnlockFeedbackPolicy.feedbackFor(outcome)
        assertEquals(BiometricUnlockMessage.NOT_FOUND, feedback?.message)
        assertEquals(BiometricUnlockAnnouncement.ASSERTIVE, feedback?.announcement)
        assertEquals(BiometricUnlockBannerRole.ERROR, feedback?.bannerRole)
        assertEquals(false, feedback?.canRetry)
        assertEquals(true, feedback?.shouldClearSavedPasswordAvailability)
        assertEquals(true, feedback?.shouldFocusPasswordField)
    }

    @Test
    fun cancellationIsPoliteStatusAndRetryable() {
        val outcome = BiometricUnlockFeedbackPolicy.outcomeFor(
            BiometricAuthResult.Cancelled,
            storedPasswordFound = true,
        )
        assertEquals(BiometricUnlockOutcome.CANCELLED, outcome)
        val feedback = BiometricUnlockFeedbackPolicy.feedbackFor(outcome)
        assertEquals(BiometricUnlockMessage.CANCELLED, feedback?.message)
        assertEquals(BiometricUnlockAnnouncement.POLITE, feedback?.announcement)
        assertEquals(BiometricUnlockBannerRole.STATUS, feedback?.bannerRole)
        assertEquals(true, feedback?.canRetry)
        assertEquals(false, feedback?.shouldClearSavedPasswordAvailability)
        assertEquals(true, feedback?.shouldFocusPasswordField)
    }

    @Test
    fun unavailableIsAssertiveErrorAndNotRetryable() {
        val outcome = BiometricUnlockFeedbackPolicy.outcomeFor(
            BiometricAuthResult.NotAvailable(BiometricCapability.NONE_ENROLLED),
            storedPasswordFound = true,
        )
        assertEquals(BiometricUnlockOutcome.UNAVAILABLE, outcome)
        val feedback = BiometricUnlockFeedbackPolicy.feedbackFor(outcome)
        assertEquals(BiometricUnlockMessage.UNAVAILABLE, feedback?.message)
        assertEquals(BiometricUnlockAnnouncement.ASSERTIVE, feedback?.announcement)
        assertEquals(BiometricUnlockBannerRole.ERROR, feedback?.bannerRole)
        assertEquals(false, feedback?.canRetry)
        assertEquals(false, feedback?.shouldClearSavedPasswordAvailability)
        assertEquals(true, feedback?.shouldFocusPasswordField)
    }

    @Test
    fun failureIsAssertiveErrorAndRetryable() {
        val outcome = BiometricUnlockFeedbackPolicy.outcomeFor(
            BiometricAuthResult.Failed(errorCode = 7, message = "lockout"),
            storedPasswordFound = true,
        )
        assertEquals(BiometricUnlockOutcome.FAILED, outcome)
        val feedback = BiometricUnlockFeedbackPolicy.feedbackFor(outcome)
        assertEquals(BiometricUnlockMessage.FAILED, feedback?.message)
        assertEquals(BiometricUnlockAnnouncement.ASSERTIVE, feedback?.announcement)
        assertEquals(BiometricUnlockBannerRole.ERROR, feedback?.bannerRole)
        assertEquals(true, feedback?.canRetry)
        assertEquals(false, feedback?.shouldClearSavedPasswordAvailability)
        assertEquals(true, feedback?.shouldFocusPasswordField)
    }

    @Test
    fun everyNonSuccessOutcomeFocusesPasswordField() {
        for (outcome in BiometricUnlockOutcome.entries) {
            val feedback = BiometricUnlockFeedbackPolicy.feedbackFor(outcome)
            if (outcome == BiometricUnlockOutcome.UNLOCKED) {
                assertNull(feedback)
            } else {
                assertTrue(outcome.name, feedback?.shouldFocusPasswordField == true)
            }
        }
    }

    @Test
    fun attemptGuardRejectsDoubleLaunchAndStaleAccountCallbacks() {
        val guard = BiometricUnlockAttemptGuard()
        val first = guard.begin("agni|Alice Resident")
        assertTrue(first != null)
        assertNull("second launch while a prompt is in flight", guard.begin("agni|Alice Resident"))
        assertFalse(
            "callback after the form switched accounts is stale",
            guard.complete(first!!, "agni|Bob Resident"),
        )
        val second = guard.begin("agni|Bob Resident")
        assertTrue(second != null && second != first)
        assertFalse("superseded generation cannot complete", guard.complete(first, "agni|Bob Resident"))
        assertTrue(guard.complete(second!!, "agni|Bob Resident"))
    }

    @Test
    fun everyResetEventClearsFeedback() {
        val current = BiometricUnlockFeedbackPolicy.feedbackFor(BiometricUnlockOutcome.FAILED)
        for (event in BiometricUnlockResetEvent.entries) {
            assertNull(event.name, BiometricUnlockFeedbackPolicy.reduce(current, event))
            assertNull(event.name, BiometricUnlockFeedbackPolicy.reduce(null, event))
        }
    }
}
