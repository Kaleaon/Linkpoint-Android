package app.linkpoint.viewer.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class QuickPrefsLayoutSettingsTest {

    @Test
    fun normalizationExcludesSensitiveKeysDropsUnknownsCollapsesDuplicatesAndSanitizesBounds() {
        val raw = QuickPrefsLayoutSettings(
            pinnedControls = listOf(
                QuickPrefsPinnedControl(
                    id = "draw_distance_meters",
                    prefKey = "draw_distance_meters",
                    customLabel = "  Far Clip  ",
                    customMin = 80f,
                    customMax = 200f,
                    customStep = 16f,
                ),
                // Duplicate prefKey -> must collapse preserving first occurrence
                QuickPrefsPinnedControl(
                    id = "draw_distance_dup",
                    prefKey = "draw_distance_meters",
                    customLabel = "Duplicate",
                ),
                // Excluded exact keys -> must be dropped fail-closed
                QuickPrefsPinnedControl(id = "rlva", prefKey = "rlva_enabled"),
                QuickPrefsPinnedControl(id = "mcp", prefKey = "mcp_bearer_token"),
                QuickPrefsPinnedControl(id = "lovense", prefKey = "lovense_enabled"),
                QuickPrefsPinnedControl(id = "biometric", prefKey = Prefs.KEY_BIOMETRIC_PAYMENT_CONFIRM),
                // Excluded prefixes -> must be dropped fail-closed
                QuickPrefsPinnedControl(id = "pwd", prefKey = "pwd:user@grid"),
                QuickPrefsPinnedControl(id = "mfa", prefKey = "mfa:secret"),
                QuickPrefsPinnedControl(id = "tos", prefKey = "tos_accepted_agni"),
                // Unregistered arbitrary key -> must be dropped fail-closed
                QuickPrefsPinnedControl(id = "arbitrary", prefKey = "unregistered_internal_flag"),
                // Inverted & non-finite slider bounds -> must reset bounds to null while preserving entry
                QuickPrefsPinnedControl(
                    id = "max_avatar_complexity",
                    prefKey = "max_avatar_complexity",
                    customLabel = "   ",
                    customMin = 300_000f,
                    customMax = 100_000f,
                    customStep = -5f,
                ),
                QuickPrefsPinnedControl(
                    id = "mesh_lod_factor",
                    prefKey = "mesh_lod_factor",
                    customMin = Float.NaN,
                    customMax = Float.POSITIVE_INFINITY,
                    customStep = 0f,
                ),
            ),
            sectionOrder = listOf(
                "  GRAPHICS_PERF  ",
                "unknown_section",
                QuickPrefsLayoutSettings.SECTION_GRAPHICS_PERF,
                QuickPrefsLayoutSettings.SECTION_SKY_LIGHTING,
            ),
            hiddenSectionIds = setOf(
                QuickPrefsLayoutSettings.SECTION_POSE_STAND,
                "unknown_hidden_section",
            ),
        )

        val normalized = raw.normalized()

        assertEquals(3, normalized.pinnedControls.size)
        val first = normalized.pinnedControls[0]
        assertEquals("draw_distance_meters", first.prefKey)
        assertEquals("Far Clip", first.customLabel)
        assertEquals(80f, first.customMin)
        assertEquals(200f, first.customMax)
        assertEquals(16f, first.customStep)

        val second = normalized.pinnedControls[1]
        assertEquals("max_avatar_complexity", second.prefKey)
        assertNull(second.customLabel)
        assertNull(second.customMin)
        assertNull(second.customMax)
        assertNull(second.customStep)

        val third = normalized.pinnedControls[2]
        assertEquals("mesh_lod_factor", third.prefKey)
        assertNull(third.customMin)
        assertNull(third.customMax)
        assertNull(third.customStep)

        // All 13 canonical sections must be present, with requested valid sections first
        assertEquals(QuickPrefsLayoutSettings.CANONICAL_SECTION_ORDER.size, normalized.sectionOrder.size)
        assertEquals(QuickPrefsLayoutSettings.SECTION_GRAPHICS_PERF, normalized.sectionOrder[0])
        assertEquals(QuickPrefsLayoutSettings.SECTION_SKY_LIGHTING, normalized.sectionOrder[1])
        assertEquals(setOf(QuickPrefsLayoutSettings.SECTION_POSE_STAND), normalized.hiddenSectionIds)
        assertTrue(normalized.isSectionHidden(QuickPrefsLayoutSettings.SECTION_POSE_STAND))
        assertFalse(QuickPrefsLayoutSettings.SECTION_POSE_STAND in normalized.visibleSectionOrder())
    }

    @Test
    fun failClosedDropsEveryExcludedExactKeyAndExcludedPrefix() {
        for (excludedKey in PrefsKeyRegistry.EXCLUDED_EXACT_KEYS) {
            val result = QuickPrefsLayoutSettings.DEFAULT.pinControl(excludedKey)
            assertTrue(
                "Excluded exact key '$excludedKey' must never be pinnable",
                result.pinnedControls.isEmpty(),
            )
        }
        for (excludedPrefix in PrefsKeyRegistry.EXCLUDED_PREFIXES) {
            val sampleKey = "${excludedPrefix}sample_account"
            val result = QuickPrefsLayoutSettings.DEFAULT.pinControl(sampleKey)
            assertTrue(
                "Excluded prefix key '$sampleKey' must never be pinnable",
                result.pinnedControls.isEmpty(),
            )
        }
    }

    @Test
    fun resolveSliderBoundsClampsOutOfRangeAndRecoversFromInvalidInputs() {
        val outOfRange = QuickPrefsPinnedControl(
            id = "draw_distance_meters",
            prefKey = "draw_distance_meters",
            customMin = 10f,
            customMax = 9999f,
            customStep = 1000f,
        )
        val clamped = outOfRange.resolveSliderBounds(defaultMin = 64f, defaultMax = 256f, defaultStep = 8f)
        assertEquals(64f, clamped.min)
        assertEquals(256f, clamped.max)
        assertEquals(192f, clamped.step)

        val narrowed = QuickPrefsPinnedControl(
            id = "draw_distance_meters",
            prefKey = "draw_distance_meters",
            customMin = 96f,
            customMax = 192f,
            customStep = 16f,
        ).resolveSliderBounds(defaultMin = 64f, defaultMax = 256f, defaultStep = 8f)
        assertEquals(96f, narrowed.min)
        assertEquals(192f, narrowed.max)
        assertEquals(16f, narrowed.step)
    }

    @Test
    fun jsonCodecRoundTripsAndRecoversSafelyFromCorruptPayloads() {
        val custom = QuickPrefsLayoutSettings.DEFAULT
            .pinControl("draw_distance_meters", customLabel = "Far Clip", customMin = 80f, customMax = 224f, customStep = 16f)
            .pinControl("max_avatar_complexity")
            .pinControl("show_hover_text")
            .movePinnedUp("show_hover_text")
            .moveSectionUp(QuickPrefsLayoutSettings.SECTION_GRAPHICS_PERF)
            .toggleSectionHidden(QuickPrefsLayoutSettings.SECTION_POSE_STAND)
            .toggleSectionHidden(QuickPrefsLayoutSettings.SECTION_BEACONS)

        val encoded = custom.encodeJson()
        val decoded = QuickPrefsLayoutSettings.decodeJson(encoded)
        assertEquals(custom, decoded)
        assertEquals(
            listOf("draw_distance_meters", "show_hover_text", "max_avatar_complexity"),
            decoded.pinnedControls.map { it.prefKey },
        )

        // Corrupt JSON payloads must recover safely to DEFAULT without throwing
        assertEquals(QuickPrefsLayoutSettings.DEFAULT, QuickPrefsLayoutSettings.decodeJson(null))
        assertEquals(QuickPrefsLayoutSettings.DEFAULT, QuickPrefsLayoutSettings.decodeJson(""))
        assertEquals(QuickPrefsLayoutSettings.DEFAULT, QuickPrefsLayoutSettings.decodeJson("{not-json"))
        assertEquals(QuickPrefsLayoutSettings.DEFAULT, QuickPrefsLayoutSettings.decodeJson("[]"))
        assertEquals(QuickPrefsLayoutSettings.DEFAULT, QuickPrefsLayoutSettings.decodeJson("{\"version\": 0}"))
        assertEquals(
            QuickPrefsLayoutSettings.DEFAULT,
            QuickPrefsLayoutSettings.decodeJson(
                "{\"version\":1,\"pinned\":[{\"prefKey\":\"rlva_enabled\"},{\"prefKey\":\"pwd:foo\"}],\"sectionOrder\":[\"bogus\"],\"hiddenSections\":[\"bogus\"]}",
            ),
        )
    }

    @Test
    fun prefsPersistenceAndSettingsBackupCodecRoundTripAndReset() {
        assertFalse(PrefsKeyRegistry.isExcludedKey(KEY_QUICK_PREFS_LAYOUT))
        val spec = PrefsKeyRegistry.resolve(KEY_QUICK_PREFS_LAYOUT)
        assertNotNull("KEY_QUICK_PREFS_LAYOUT must be registered in PrefsKeyRegistry", spec)
        assertEquals(SettingsCategory.APPEARANCE_UI, spec?.category)
        assertEquals(PrefValueType.STRING, spec?.valueType)

        val sp = QuickPrefsTestSharedPreferences()
        val prefs = Prefs(sp)
        val custom = QuickPrefsLayoutSettings.DEFAULT
            .pinControl("draw_distance_meters", customLabel = "View Distance")
            .pinControl("show_hover_text")
            .moveSectionUp(QuickPrefsLayoutSettings.SECTION_AUDIO)
            .toggleSectionHidden(QuickPrefsLayoutSettings.SECTION_POSE_STAND)

        prefs.quickPrefsLayoutSettings = custom

        // Simulate app restart with fresh Prefs over same SharedPreferences
        assertEquals(custom, Prefs(sp).quickPrefsLayoutSettings)

        // Verify SettingsBackupCodec export & import preserves layout
        val backup = prefs.exportSettingsBackup(
            appVersion = "2.5.0",
            now = Instant.parse("2026-12-26T15:00:00Z"),
        )
        val targetSp = QuickPrefsTestSharedPreferences()
        val targetPrefs = Prefs(targetSp)
        val importResult = targetPrefs.importSettingsBackup(
            backup,
            setOf(SettingsCategory.APPEARANCE_UI),
        )
        assertTrue(importResult.appliedEntryCount >= 1)
        assertEquals(custom, targetPrefs.quickPrefsLayoutSettings)

        // Verify Appearance & UI category reset restores defaults
        val _ = targetPrefs.resetSettingsCategories(setOf(SettingsCategory.APPEARANCE_UI))
        assertEquals(QuickPrefsLayoutSettings.DEFAULT, targetPrefs.quickPrefsLayoutSettings)
    }
}

private class QuickPrefsTestSharedPreferences : SharedPreferences {
    private val map = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
    override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (map[key] as? Set<String>)?.toMutableSet() ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private val removals = LinkedHashSet<String>()
        private var clearAll = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            if (key != null) {
                pending[key] = value
                val _ = removals.remove(key)
            }
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (key != null) {
                pending[key] = values?.toSet()
                val _ = removals.remove(key)
            }
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
            if (key != null) {
                pending[key] = value
                val _ = removals.remove(key)
            }
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
            if (key != null) {
                pending[key] = value
                val _ = removals.remove(key)
            }
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
            if (key != null) {
                pending[key] = value
                val _ = removals.remove(key)
            }
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
            if (key != null) {
                pending[key] = value
                val _ = removals.remove(key)
            }
        }

        override fun remove(key: String?): SharedPreferences.Editor = apply {
            if (key != null) {
                val _ = pending.remove(key)
                val _ = removals.add(key)
            }
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearAll = true
            pending.clear()
            removals.clear()
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearAll) map.clear()
            for (k in removals) {
                val _ = map.remove(k)
            }
            map.putAll(pending)
        }
    }
}
