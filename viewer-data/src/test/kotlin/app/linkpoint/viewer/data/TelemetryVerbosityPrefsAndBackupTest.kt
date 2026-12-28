package app.linkpoint.viewer.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class TelemetryVerbosityInMemoryPrefs : SharedPreferences {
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
            removals += key
            staged.remove(key)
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

class TelemetryVerbosityPrefsAndBackupTest {

    @Test
    fun defaultsToSimplePersistsAcrossReadsAndFallsBackSafelyForUnknownKeys() {
        val backing = TelemetryVerbosityInMemoryPrefs()
        val prefs = Prefs(backing)

        assertEquals(TelemetryVerbosity.SIMPLE, prefs.telemetryVerbosity)

        prefs.telemetryVerbosity = TelemetryVerbosity.ADVANCED
        assertEquals("advanced", backing.data[Prefs.KEY_TELEMETRY_VERBOSITY])
        assertEquals(TelemetryVerbosity.ADVANCED, Prefs(backing).telemetryVerbosity)

        prefs.telemetryVerbosity = TelemetryVerbosity.SIMPLE
        assertEquals("simple", backing.data[Prefs.KEY_TELEMETRY_VERBOSITY])
        assertEquals(TelemetryVerbosity.SIMPLE, Prefs(backing).telemetryVerbosity)

        // Unknown / corrupted stored values must safely fall back to SIMPLE
        backing.data[Prefs.KEY_TELEMETRY_VERBOSITY] = "unknown_mode"
        assertEquals(TelemetryVerbosity.SIMPLE, Prefs(backing).telemetryVerbosity)
        assertEquals(TelemetryVerbosity.SIMPLE, TelemetryVerbosity.fromKey(null))
        assertEquals(TelemetryVerbosity.SIMPLE, TelemetryVerbosity.fromKey(""))
        assertEquals(TelemetryVerbosity.ADVANCED, TelemetryVerbosity.fromKey("  ADVANCED  "))
    }

    @Test
    fun backupExportImportAndResetPreserveTelemetryVerbosity() {
        val sourceBacking = TelemetryVerbosityInMemoryPrefs()
        val sourcePrefs = Prefs(sourceBacking)
        sourcePrefs.telemetryVerbosity = TelemetryVerbosity.ADVANCED

        val document = sourcePrefs.exportSettingsBackup(
            appVersion = "test",
            categories = setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS),
        )
        val encoded = SettingsBackupCodec.encode(document)
        val parsed = SettingsBackupCodec.decode(encoded)
        assertTrue("Encoded backup must decode cleanly", parsed is SettingsBackupParseResult.Success)
        val decodedDoc = (parsed as SettingsBackupParseResult.Success).document

        val targetBacking = TelemetryVerbosityInMemoryPrefs()
        val targetPrefs = Prefs(targetBacking)
        assertEquals(TelemetryVerbosity.SIMPLE, targetPrefs.telemetryVerbosity)

        val importResult = targetPrefs.importSettingsBackup(
            document = decodedDoc,
            selectedCategories = setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS),
        )
        assertTrue(importResult.appliedEntryCount >= 1)
        assertEquals(TelemetryVerbosity.ADVANCED, targetPrefs.telemetryVerbosity)

        val _ = targetPrefs.resetSettingsCategories(setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS))
        assertEquals(TelemetryVerbosity.SIMPLE, targetPrefs.telemetryVerbosity)
    }
}
