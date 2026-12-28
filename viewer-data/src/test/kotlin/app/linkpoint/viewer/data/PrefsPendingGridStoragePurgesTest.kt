package app.linkpoint.viewer.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsPendingGridStoragePurgesTest {

    private class InMemorySharedPreferences : SharedPreferences {
        private val values = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)
        override fun getString(key: String?, defValue: String?): String? = (values[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (values[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String?, defValue: Int): Int = (values[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (values[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (values[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (values[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val updates = LinkedHashMap<String, Any?>()
            private val removals = LinkedHashSet<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) updates[key] = value
            }

            override fun putStringSet(key: String?, value: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) updates[key] = value?.toSet()
            }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) updates[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) updates[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) updates[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) updates[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) {
                    val _ = removals.add(key)
                    val _ = updates.remove(key)
                }
            }

            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
                updates.clear()
                removals.clear()
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) values.clear()
                for (key in removals) {
                    val _ = values.remove(key)
                }
                for ((key, value) in updates) {
                    if (value == null) {
                        val _ = values.remove(key)
                    } else {
                        values[key] = value
                    }
                }
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    @Test
    fun addLoadAndRemovePendingGridStoragePurgesPersistAcrossReloadAndClearKeyWhenEmpty() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        assertTrue(prefs.loadPendingGridStoragePurges().isEmpty())

        prefs.addPendingGridStoragePurge("   ")
        assertTrue(prefs.loadPendingGridStoragePurges().isEmpty())
        assertFalse(sp.contains(KEY_PENDING_GRID_STORAGE_PURGES))

        prefs.addPendingGridStoragePurge(" custom-old-grid-a ")
        prefs.addPendingGridStoragePurge("custom-old-grid-b")
        prefs.addPendingGridStoragePurge("custom-old-grid-a")

        val reloaded = Prefs(sp).loadPendingGridStoragePurges()
        assertEquals(setOf("custom-old-grid-a", "custom-old-grid-b"), reloaded)

        prefs.removePendingGridStoragePurge("custom-old-grid-a")
        assertEquals(setOf("custom-old-grid-b"), Prefs(sp).loadPendingGridStoragePurges())
        assertTrue(sp.contains(KEY_PENDING_GRID_STORAGE_PURGES))

        prefs.removePendingGridStoragePurge("custom-old-grid-b")
        assertTrue(Prefs(sp).loadPendingGridStoragePurges().isEmpty())
        assertFalse(
            "Removing the last pending grid purge key should clear the SharedPreferences entry",
            sp.contains(KEY_PENDING_GRID_STORAGE_PURGES),
        )
    }

    @Test
    fun pendingGridStoragePurgesKeyIsExcludedFromSettingsBackup() {
        assertTrue(KEY_PENDING_GRID_STORAGE_PURGES in PrefsKeyRegistry.EXCLUDED_EXACT_KEYS)
    }
}
