package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private class RezPlatformInMemoryPrefs : SharedPreferences {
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

class RezPlatformSizePrefsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun defaultsToFiveMetersAndPersistsClampedRange() {
        val sp = RezPlatformInMemoryPrefs()
        val first = Prefs(sp)
        assertEquals(5f, first.rezPlatformSizeMeters, 1e-4f)

        first.rezPlatformSizeMeters = 20f
        assertEquals(20f, Prefs(sp).rezPlatformSizeMeters, 1e-4f)

        first.rezPlatformSizeMeters = 1f
        assertEquals(5f, Prefs(sp).rezPlatformSizeMeters, 1e-4f)

        first.rezPlatformSizeMeters = 120f
        assertEquals(64f, Prefs(sp).rezPlatformSizeMeters, 1e-4f)

        sp.data[Prefs.KEY_REZ_PLATFORM_SIZE_METERS] = Float.NaN
        assertEquals(5f, Prefs(sp).rezPlatformSizeMeters, 1e-4f)
    }

    @Test
    fun registeredInPrefsKeyRegistryAndRoundTripsThroughSettingsBackup() {
        val spec = PrefsKeyRegistry.resolve(Prefs.KEY_REZ_PLATFORM_SIZE_METERS)
        assertNotNull("KEY_REZ_PLATFORM_SIZE_METERS must be registered in PrefsKeyRegistry", spec)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, spec!!.category)
        assertEquals(PrefValueType.FLOAT, spec.valueType)

        val sourceSp = RezPlatformInMemoryPrefs()
        val sourcePrefs = Prefs(sourceSp)
        sourcePrefs.rezPlatformSizeMeters = 24f

        val doc = sourcePrefs.exportSettingsBackup(appVersion = "test")
        val exportedJson = SettingsBackupCodec.encode(doc)
        assertTrue(exportedJson.contains(Prefs.KEY_REZ_PLATFORM_SIZE_METERS))

        val parsed = SettingsBackupCodec.decode(exportedJson)
        assertTrue("Expected valid backup parse, got $parsed", parsed is SettingsBackupParseResult.Success)
        val decoded = (parsed as SettingsBackupParseResult.Success).document

        val destSp = RezPlatformInMemoryPrefs()
        val destPrefs = Prefs(destSp)
        val report = destPrefs.importSettingsBackup(decoded, SettingsCategory.entries.toSet())
        assertTrue(report.appliedEntryCount >= 1)
        assertEquals(24f, destPrefs.rezPlatformSizeMeters, 1e-4f)
    }
}
