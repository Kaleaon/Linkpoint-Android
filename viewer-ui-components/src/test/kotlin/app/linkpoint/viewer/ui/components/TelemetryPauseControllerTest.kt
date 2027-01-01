package app.linkpoint.viewer.ui.components

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TelemetryPauseControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveEffectiveTelemetryPausedFollowsReducedMotionOnlyWhenOverrideUnset() {
        assertFalse(resolveEffectiveTelemetryPaused(override = null, reducedMotionEnabled = false))
        assertTrue(resolveEffectiveTelemetryPaused(override = null, reducedMotionEnabled = true))

        assertTrue(resolveEffectiveTelemetryPaused(override = true, reducedMotionEnabled = false))
        assertTrue(resolveEffectiveTelemetryPaused(override = true, reducedMotionEnabled = true))

        assertFalse(resolveEffectiveTelemetryPaused(override = false, reducedMotionEnabled = false))
        assertFalse(resolveEffectiveTelemetryPaused(override = false, reducedMotionEnabled = true))
    }

    @Test
    fun controllerToggleAndSetPausedInvokeCallbackWithExpectedTargetState() {
        val recorded = mutableListOf<Boolean>()
        val liveController = TelemetryPauseController(
            isPaused = false,
            isPausedByReducedMotionDefault = false,
            onSetPaused = { recorded += it },
        )
        liveController.toggle()
        liveController.setPaused(false)

        val pausedController = TelemetryPauseController(
            isPaused = true,
            isPausedByReducedMotionDefault = true,
            onSetPaused = { recorded += it },
        )
        pausedController.toggle()
        pausedController.setPaused(true)

        assertEquals(listOf(true, false, false, true), recorded)
    }
}
