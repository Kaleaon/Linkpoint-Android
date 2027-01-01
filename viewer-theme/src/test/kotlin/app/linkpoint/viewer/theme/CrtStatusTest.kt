package app.linkpoint.viewer.theme

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CrtStatusTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveCrtStatusCoversAllStatesAndPrecedence() {
        assertEquals(CrtStatus.ON, resolveCrtStatus(crtEffectsEnabled = true))
        assertEquals(CrtStatus.OFF, resolveCrtStatus(crtEffectsEnabled = false))
        assertEquals(
            CrtStatus.PAUSED_POWER,
            resolveCrtStatus(
                crtEffectsEnabled = true,
                crtPausedByPowerPolicy = true,
                highContrast = true,
                reducedMotion = true,
            ),
        )
        assertEquals(
            CrtStatus.PAUSED_POWER,
            resolveCrtStatus(
                crtEffectsEnabled = false,
                crtPausedByPowerPolicy = true,
            ),
        )
        assertEquals(
            CrtStatus.PAUSED_A11Y,
            resolveCrtStatus(
                crtEffectsEnabled = true,
                highContrast = true,
            ),
        )
        assertEquals(
            CrtStatus.PAUSED_A11Y,
            resolveCrtStatus(
                crtEffectsEnabled = true,
                reducedMotion = true,
            ),
        )
        assertEquals(
            CrtStatus.PAUSED_A11Y,
            resolveCrtStatus(
                crtEffectsEnabled = true,
                crtPausedByReducedMotion = true,
                uiEffectsCrtEnabled = false,
            ),
        )
        assertEquals(
            CrtStatus.OFF,
            resolveCrtStatus(
                crtEffectsEnabled = false,
                highContrast = true,
                reducedMotion = true,
            ),
        )
        assertEquals(
            CrtStatus.OFF,
            resolveCrtStatus(
                crtEffectsEnabled = true,
                uiEffectsCrtEnabled = false,
            ),
        )
    }

    @Test
    fun isPausedMatchesPowerAndA11yStatesOnly() {
        assertFalse(CrtStatus.OFF.isPaused)
        assertFalse(CrtStatus.ON.isPaused)
        assertTrue(CrtStatus.PAUSED_POWER.isPaused)
        assertTrue(CrtStatus.PAUSED_A11Y.isPaused)
        assertFalse(CrtStatus.SUPPRESSED_VIEWPORT.isPaused)
    }
}
