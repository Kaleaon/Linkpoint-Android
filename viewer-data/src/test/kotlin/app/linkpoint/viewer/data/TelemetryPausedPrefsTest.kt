package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private class TelemetryPauseInMemoryPrefs : SharedPreferences {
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
            if (value == null) {
                removals += key
            } else {
                removals -= key
                staged[key] = value
            }
        }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) {
                removals += key
            } else {
                removals -= key
                staged[key] = values.toSet()
            }
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun remove(key: String): SharedPreferences.Editor = apply {
            staged.remove(key)
            removals += key
        }

        override fun clear(): SharedPreferences.Editor = apply {
            staged.clear()
            removals.clear()
            clearAll = true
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

class TelemetryPausedPrefsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun telemetryPausedOverrideDefaultsToNullAndPersistsAcrossInstances() {
        val backing = TelemetryPauseInMemoryPrefs()
        val prefs = Prefs(backing)

        assertNull("Override should default to null so reduced motion controls initial state", prefs.telemetryPausedOverride)

        prefs.telemetryPausedOverride = true
        assertTrue(prefs.telemetryPausedOverride == true)
        assertTrue(Prefs(backing).telemetryPausedOverride == true)

        prefs.telemetryPausedOverride = false
        assertFalse(prefs.telemetryPausedOverride == true)
        assertEquals(false, Prefs(backing).telemetryPausedOverride)

        prefs.telemetryPausedOverride = null
        assertNull(prefs.telemetryPausedOverride)
        assertNull(Prefs(backing).telemetryPausedOverride)
        assertFalse(backing.contains(KEY_TELEMETRY_PAUSED_OVERRIDE))
    }

    @Test
    fun telemetryPausedOverrideKeyIsAllowlistedInPrefsKeyRegistry() {
        val resolved = PrefsKeyRegistry.resolve(KEY_TELEMETRY_PAUSED_OVERRIDE)
        assertNotNull("Expected $KEY_TELEMETRY_PAUSED_OVERRIDE in PrefsKeyRegistry", resolved)
        assertEquals(SettingsCategory.APPEARANCE_UI, resolved?.category)
        assertEquals(PrefValueType.BOOLEAN, resolved?.valueType)
    }
}
