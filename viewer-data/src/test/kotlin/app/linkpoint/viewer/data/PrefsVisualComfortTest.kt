package app.linkpoint.viewer.data

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.VisualComfortMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrefsVisualComfortTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun visualComfortModeAndSwitchesPersistAndFallbackSafely() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = Prefs(context)

        // Defaults to OFF.
        assertEquals(VisualComfortMode.OFF, prefs.visualComfortMode)
        assertFalse(prefs.visualComfortSettings.isActive)

        // Persists COMFORT and individual switch overrides.
        prefs.visualComfortMode = VisualComfortMode.COMFORT
        prefs.visualComfortStrobeRateCap = true
        prefs.visualComfortGlareCeiling = true
        prefs.visualComfortSmoothSkyLightning = false
        prefs.visualComfortAutoQuarantineStrobes = true

        val reloaded = Prefs(context)
        assertEquals(VisualComfortMode.COMFORT, reloaded.visualComfortMode)
        val settings = reloaded.visualComfortSettings
        assertEquals(VisualComfortMode.COMFORT, settings.mode)
        assertTrue(settings.strobeRateCapEnabled)
        assertTrue(settings.glareBloomCeilingEnabled)
        assertFalse(settings.smoothSkyLightningEnabled)
        assertTrue(settings.autoQuarantineStrobesEnabled)

        // STRICT mode persists.
        reloaded.visualComfortMode = VisualComfortMode.STRICT
        assertEquals(VisualComfortMode.STRICT, Prefs(context).visualComfortMode)
        assertTrue(Prefs(context).visualComfortSettings.freezeDiscreteTextureAnims)
    }
}
