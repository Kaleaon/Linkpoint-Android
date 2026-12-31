package app.linkpoint.viewer.data

import app.linkpoint.viewer.world.RenderSettingBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PrefsLocalLightsTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun renderAttachedLightsAndMaxLocalLightsPersistAndClamp() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = Prefs(ctx)

        assertTrue(prefs.renderAttachedLights)
        assertEquals(RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO, prefs.maxLocalLights)

        prefs.renderAttachedLights = false
        prefs.maxLocalLights = 0
        assertFalse(prefs.renderAttachedLights)
        assertEquals(0, prefs.maxLocalLights)

        prefs.maxLocalLights = 12
        assertEquals(12, prefs.maxLocalLights)

        // Values outside [-1, 24] clamp safely.
        prefs.maxLocalLights = 99
        assertEquals(RenderSettingBounds.MAX_MAX_LOCAL_LIGHTS, prefs.maxLocalLights)
        prefs.maxLocalLights = -5
        assertEquals(RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO, prefs.maxLocalLights)

        // Re-reading from a fresh Prefs instance preserves persisted values.
        prefs.maxLocalLights = 6
        val reloaded = Prefs(ctx)
        assertFalse(reloaded.renderAttachedLights)
        assertEquals(6, reloaded.maxLocalLights)
    }

    @Test
    fun prefKeysAreRegisteredInPrefsKeyRegistry() {
        val attached = PrefsKeyRegistry.resolve("render_attached_lights")
        assertNotNull(attached)
        assertEquals(SettingsCategory.GRAPHICS_PHOTOTOOLS, attached?.category)
        assertEquals(PrefValueType.BOOLEAN, attached?.valueType)
        assertFalse(PrefsKeyRegistry.isExcludedKey("render_attached_lights"))

        val maxLights = PrefsKeyRegistry.resolve("max_local_lights")
        assertNotNull(maxLights)
        assertEquals(SettingsCategory.GRAPHICS_PHOTOTOOLS, maxLights?.category)
        assertEquals(PrefValueType.INT, maxLights?.valueType)
        assertFalse(PrefsKeyRegistry.isExcludedKey("max_local_lights"))
    }
}
