package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

private class PreferredBrowserInMemoryPrefs : SharedPreferences {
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
                val _ = removals.add(key)
            } else {
                val _ = removals.remove(key)
                staged[key] = value
            }
        }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) {
                val _ = removals.add(key)
            } else {
                val _ = removals.remove(key)
                staged[key] = values.toSet()
            }
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            val _ = removals.remove(key)
            staged[key] = value
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            val _ = removals.remove(key)
            staged[key] = value
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            val _ = removals.remove(key)
            staged[key] = value
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            val _ = removals.remove(key)
            staged[key] = value
        }

        override fun remove(key: String): SharedPreferences.Editor = apply {
            val _ = removals.add(key)
            val _ = staged.remove(key)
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
            for (k in removals) {
                val _ = data.remove(k)
            }
            data.putAll(staged)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class PreferredBrowserBehaviorPrefsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun defaultsToInAppAllWhenUnset() {
        val sp = PreferredBrowserInMemoryPrefs()
        val prefs = Prefs(sp)
        assertEquals(PreferredBrowserBehavior.IN_APP_ALL, prefs.preferredBrowserBehavior)
    }

    @Test
    fun persistsAndReloadsAllBrowserBehaviorModes() {
        val sp = PreferredBrowserInMemoryPrefs()
        val prefs = Prefs(sp)

        for (mode in PreferredBrowserBehavior.entries) {
            prefs.preferredBrowserBehavior = mode
            assertEquals(mode.storageKey, sp.getString(Prefs.KEY_PREFERRED_BROWSER_BEHAVIOR, null))
            assertEquals(mode, prefs.preferredBrowserBehavior)
        }
    }

    @Test
    fun unknownOrBlankStoredValueFallsBackToDefault() {
        val sp = PreferredBrowserInMemoryPrefs()
        sp.data[Prefs.KEY_PREFERRED_BROWSER_BEHAVIOR] = "legacy_unknown_mode"
        val prefs = Prefs(sp)
        assertEquals(PreferredBrowserBehavior.IN_APP_ALL, prefs.preferredBrowserBehavior)

        assertEquals(PreferredBrowserBehavior.IN_APP_ALL, PreferredBrowserBehavior.fromKey(null))
        assertEquals(PreferredBrowserBehavior.IN_APP_ALL, PreferredBrowserBehavior.fromKey("   "))
        assertEquals(
            PreferredBrowserBehavior.IN_APP_SECOND_LIFE_ONLY,
            PreferredBrowserBehavior.fromKey("  IN_APP_SL_ONLY "),
        )
        assertEquals(
            PreferredBrowserBehavior.SYSTEM_BROWSER,
            PreferredBrowserBehavior.fromKey("system_browser"),
        )
    }

    @Test
    fun keyIsRegisteredInPrefsKeyRegistryUnderGridsNavigation() {
        val spec = PrefsKeyRegistry.resolve(Prefs.KEY_PREFERRED_BROWSER_BEHAVIOR)
        assertNotNull("Expected KEY_PREFERRED_BROWSER_BEHAVIOR in PrefsKeyRegistry", spec)
        assertEquals(SettingsCategory.GRIDS_NAVIGATION, spec?.category)
        assertEquals(PrefValueType.STRING, spec?.valueType)
    }
}
