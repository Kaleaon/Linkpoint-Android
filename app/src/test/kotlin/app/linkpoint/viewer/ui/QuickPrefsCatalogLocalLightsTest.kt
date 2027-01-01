package app.linkpoint.viewer.ui

import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.world.RenderSettingBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.Locale

class QuickPrefsCatalogLocalLightsTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun renderAttachedLightsAndMaxLocalLightsAreRegisteredInQuickPrefsCatalog() {
        val attached = QuickPrefsCatalog.findByPrefKey("render_attached_lights")
        assertNotNull("render_attached_lights must be in QuickPrefsCatalog", attached)
        assertEquals(SettingsCategory.GRAPHICS_PHOTOTOOLS, attached?.category)
        assertTrue(attached?.control is QuickPrefsControlSpec.Toggle)

        val maxLights = QuickPrefsCatalog.findByPrefKey("max_local_lights")
        assertNotNull("max_local_lights must be in QuickPrefsCatalog", maxLights)
        assertEquals(SettingsCategory.GRAPHICS_PHOTOTOOLS, maxLights?.category)
        val slider = maxLights?.control as? QuickPrefsControlSpec.Slider
        assertNotNull("max_local_lights must be a Slider control", slider)
        requireNotNull(slider)
        assertEquals(RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO.toFloat(), slider.defaultMin, 0.001f)
        assertEquals(RenderSettingBounds.MAX_MAX_LOCAL_LIGHTS.toFloat(), slider.defaultMax, 0.001f)
        assertEquals(1f, slider.defaultStep, 0.001f)
        assertEquals("Auto", slider.valueFormatter(-1f, Locale.US))
        assertEquals("Off (0)", slider.valueFormatter(0f, Locale.US))
        assertEquals("12", slider.valueFormatter(12f, Locale.US))
        assertNotNull("max_local_lights must define readPolicyState", slider.readPolicyState)
    }
}
