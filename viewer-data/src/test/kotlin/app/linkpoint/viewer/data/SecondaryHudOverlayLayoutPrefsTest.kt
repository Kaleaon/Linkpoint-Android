package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.viewer.audio.SoundRadarMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class SecondaryHudInMemoryPrefs : SharedPreferences {
    val data = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
    override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val staged = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            if (value == null) removals += key else staged[key] = value
        }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) removals += key else staged[key] = values.toSet()
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { staged[key] = value }
        override fun remove(key: String): SharedPreferences.Editor = apply {
            staged.remove(key)
            removals += key
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearAll = true
            staged.clear()
            removals.clear()
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearAll) data.clear()
            for (k in removals) data.remove(k)
            data.putAll(staged)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class SecondaryHudOverlayLayoutPrefsTest {

    @Test
    fun hud2dClusterIdIncludesAllTenBoundedClustersAndPersistsOrientationPositions() {
        val promoted = listOf(
            Hud2dClusterId.DESKTOP_CAMERA_HUD,
            Hud2dClusterId.MACRO_STRIP,
            Hud2dClusterId.VOICE_CAPTIONS,
            Hud2dClusterId.HOP_ITINERARY,
        )
        assertEquals(10, Hud2dClusterId.entries.size)
        for (cluster in promoted) {
            assertTrue("Expected $cluster in Hud2dClusterId.entries", cluster in Hud2dClusterId.entries)
        }

        val sp = SecondaryHudInMemoryPrefs()
        val prefs = Prefs(sp)
        var layout = HudOverlayLayoutSettings.DEFAULT
        for ((idx, cluster) in promoted.withIndex()) {
            val portraitPos = Hud2dClusterPosition(x = 0.125f * (idx + 1), y = 0.25f)
            val landscapePos = Hud2dClusterPosition(x = 0.875f - 0.125f * idx, y = 0.75f)
            layout = layout
                .withClusterPosition(cluster, portraitPos, Hud2dLayoutOrientation.PORTRAIT)
                .withClusterPosition(cluster, landscapePos, Hud2dLayoutOrientation.LANDSCAPE)
        }
        prefs.hudOverlayLayoutSettings = layout

        val reloaded = Prefs(sp).hudOverlayLayoutSettings
        for ((idx, cluster) in promoted.withIndex()) {
            assertEquals(
                Hud2dClusterPosition(x = 0.125f * (idx + 1), y = 0.25f),
                reloaded.clusterPositionFor(cluster, Hud2dLayoutOrientation.PORTRAIT),
            )
            assertEquals(
                Hud2dClusterPosition(x = 0.875f - 0.125f * idx, y = 0.75f),
                reloaded.clusterPositionFor(cluster, Hud2dLayoutOrientation.LANDSCAPE),
            )
        }
    }

    @Test
    fun secondaryOverlayScalesClampPersistAndRegisterInPrefsKeyRegistry() {
        val newKeys = listOf(
            Prefs.KEY_HUD_SHOW_HOP_ITINERARY to PrefValueType.BOOLEAN,
            "hud_scale_desktop_camera_hud" to PrefValueType.FLOAT,
            "hud_scale_macro_strip" to PrefValueType.FLOAT,
            "hud_scale_voice_captions" to PrefValueType.FLOAT,
            "hud_scale_hop_itinerary" to PrefValueType.FLOAT,
            "hud_scale_sound_radar" to PrefValueType.FLOAT,
        )
        for ((key, expectedType) in newKeys) {
            assertFalse("Key '$key' must not be excluded", PrefsKeyRegistry.isExcludedKey(key))
            val spec = PrefsKeyRegistry.resolve(key)
            assertNotNull("Key '$key' must be registered", spec)
            assertEquals(SettingsCategory.CONTROLS_AUDIO, spec?.category)
            assertEquals(expectedType, spec?.valueType)
        }

        val raw = HudOverlayLayoutSettings(
            desktopCameraHudScale = 0.25f,
            macroStripScale = 1.15f,
            voiceCaptionsScale = 2.5f,
            hopItineraryScale = Float.NaN,
            soundRadarScale = 0.85f,
        ).normalized()

        assertEquals(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE, raw.desktopCameraHudScale, 0.0001f)
        assertEquals(1.15f, raw.macroStripScale, 0.0001f)
        assertEquals(HudOverlayLayoutSettings.MAX_CLUSTER_SCALE, raw.voiceCaptionsScale, 0.0001f)
        assertEquals(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE, raw.hopItineraryScale, 0.0001f)
        assertEquals(0.85f, raw.soundRadarScale, 0.0001f)
        assertFalse(raw.isDefault)
        assertEquals(75, raw.desktopCameraHudScalePercent)
        assertEquals(115, raw.macroStripScalePercent)
        assertEquals((HudOverlayLayoutSettings.MAX_CLUSTER_SCALE * 100f).toInt(), raw.voiceCaptionsScalePercent)
        assertEquals(100, raw.hopItineraryScalePercent)
        assertEquals(85, raw.soundRadarScalePercent)

        val sp = SecondaryHudInMemoryPrefs()
        val prefs = Prefs(sp)
        prefs.hudOverlayLayoutSettings = raw

        val reloaded = Prefs(sp).hudOverlayLayoutSettings
        assertEquals(raw.desktopCameraHudScale, reloaded.desktopCameraHudScale, 0.0001f)
        assertEquals(raw.macroStripScale, reloaded.macroStripScale, 0.0001f)
        assertEquals(raw.voiceCaptionsScale, reloaded.voiceCaptionsScale, 0.0001f)
        assertEquals(raw.hopItineraryScale, reloaded.hopItineraryScale, 0.0001f)
        assertEquals(raw.soundRadarScale, reloaded.soundRadarScale, 0.0001f)
    }

    @Test
    fun hudClusterVisibilityBridgesLegacySecondaryOverlayKeysWithoutResettingUserToggles() {
        val sp = SecondaryHudInMemoryPrefs()
        // Simulate existing user toggles stored under legacy Prefs keys before upgrade.
        sp.data[Prefs.KEY_HUD_SHOW_DESKTOP_CAMERA_HUD] = false
        sp.data["hud_macro_strip_visible"] = false
        sp.data["voice_live_captions_enabled"] = true
        sp.data["sound_radar_mode"] = SoundRadarMode.ALWAYS_ON.key
        sp.data[Prefs.KEY_HUD_SHOW_HOP_ITINERARY] = false

        val prefs = Prefs(sp)
        val loaded = prefs.hudClusterVisibilitySettings
        assertFalse(loaded.showDesktopCameraHud)
        assertFalse(loaded.showMacroStrip)
        assertTrue(loaded.showVoiceCaptions)
        assertFalse(loaded.showHopItinerary)
        assertEquals(SoundRadarMode.ALWAYS_ON, loaded.soundRadarMode)
        assertTrue(loaded.showSoundRadar)

        // Updating via unified HudClusterVisibilitySettings writes back to the exact same legacy keys.
        prefs.hudClusterVisibilitySettings = loaded.copy(
            showDesktopCameraHud = true,
            showMacroStrip = true,
            showVoiceCaptions = false,
            showHopItinerary = true,
            soundRadarMode = SoundRadarMode.OFF,
        )
        assertEquals(true, sp.data[Prefs.KEY_HUD_SHOW_DESKTOP_CAMERA_HUD])
        assertEquals(true, sp.data["hud_macro_strip_visible"])
        assertEquals(false, sp.data["voice_live_captions_enabled"])
        assertEquals(true, sp.data[Prefs.KEY_HUD_SHOW_HOP_ITINERARY])
        assertEquals(SoundRadarMode.OFF.key, sp.data["sound_radar_mode"])

        val restarted = Prefs(sp).hudClusterVisibilitySettings
        assertTrue(restarted.showDesktopCameraHud)
        assertTrue(restarted.showMacroStrip)
        assertFalse(restarted.showVoiceCaptions)
        assertTrue(restarted.showHopItinerary)
        assertEquals(SoundRadarMode.OFF, restarted.soundRadarMode)
        assertFalse(restarted.showSoundRadar)
    }

    @Test
    fun sideToolbarScaleClampsPersistsAndRegistersInPrefsKeyRegistryWithoutChangingClusterIds() {
        assertEquals(10, Hud2dClusterId.entries.size)
        assertFalse(
            "Key 'hud_scale_side_toolbar' must not be excluded",
            PrefsKeyRegistry.isExcludedKey("hud_scale_side_toolbar"),
        )
        val spec = PrefsKeyRegistry.resolve("hud_scale_side_toolbar")
        assertNotNull("Key 'hud_scale_side_toolbar' must be registered", spec)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, spec?.category)
        assertEquals(PrefValueType.FLOAT, spec?.valueType)

        val clampedLow = HudOverlayLayoutSettings(sideToolbarScale = 0.20f).normalized()
        assertEquals(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE, clampedLow.sideToolbarScale, 0.0001f)
        assertEquals(75, clampedLow.sideToolbarScalePercent)
        assertFalse(clampedLow.isDefault)

        val clampedHigh = HudOverlayLayoutSettings(sideToolbarScale = 3.0f).normalized()
        assertEquals(HudOverlayLayoutSettings.MAX_CLUSTER_SCALE, clampedHigh.sideToolbarScale, 0.0001f)
        assertEquals(140, clampedHigh.sideToolbarScalePercent)
        assertFalse(clampedHigh.isDefault)

        val nanSanitized = HudOverlayLayoutSettings(sideToolbarScale = Float.NaN).normalized()
        assertEquals(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE, nanSanitized.sideToolbarScale, 0.0001f)
        assertTrue(nanSanitized.isDefault)

        val sp = SecondaryHudInMemoryPrefs()
        val prefs = Prefs(sp)
        prefs.hudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(sideToolbarScale = 1.25f)

        val reloaded = Prefs(sp).hudOverlayLayoutSettings
        assertEquals(1.25f, reloaded.sideToolbarScale, 0.0001f)
        assertEquals(125, reloaded.sideToolbarScalePercent)
    }
}
