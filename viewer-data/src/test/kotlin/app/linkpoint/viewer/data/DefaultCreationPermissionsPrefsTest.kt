package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.model.CategoryDefaultPermissions
import app.linkpoint.core.model.CreationPermissionCategory
import app.linkpoint.core.model.DefaultCreationPermissions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class DefaultPermsInMemoryPrefs : SharedPreferences {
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
            val _ = staged.remove(key)
            val _ = removals.add(key)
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

class DefaultCreationPermissionsPrefsTest {

    @Test
    fun roundTripPersistsAllSixCategoriesAndSanitizesOnLoad() {
        val sp = DefaultPermsInMemoryPrefs()
        val prefs = Prefs(sp)

        // Fresh prefs load full-perm defaults.
        assertEquals(DefaultCreationPermissions.DEFAULT, prefs.loadDefaultCreationPermissions())

        val custom = DefaultCreationPermissions(
            objects = CategoryDefaultPermissions(
                nextOwnerModify = false,
                nextOwnerCopy = true,
                nextOwnerTransfer = false,
                shareWithGroup = true,
                allowEveryoneCopy = false,
            ),
            uploads = CategoryDefaultPermissions(
                nextOwnerModify = false,
                nextOwnerCopy = true,
                nextOwnerTransfer = false,
                shareWithGroup = true,
                allowEveryoneCopy = true,
            ),
            scripts = CategoryDefaultPermissions(
                nextOwnerModify = false,
                nextOwnerCopy = false,
                nextOwnerTransfer = true,
                shareWithGroup = false,
                allowEveryoneCopy = false,
            ),
            notecards = CategoryDefaultPermissions(
                nextOwnerModify = true,
                nextOwnerCopy = true,
                nextOwnerTransfer = false,
                shareWithGroup = false,
                allowEveryoneCopy = true,
            ),
            gestures = CategoryDefaultPermissions(
                nextOwnerModify = true,
                nextOwnerCopy = false,
                nextOwnerTransfer = true,
                shareWithGroup = true,
                allowEveryoneCopy = false,
            ),
            wearables = CategoryDefaultPermissions(
                nextOwnerModify = false,
                nextOwnerCopy = true,
                nextOwnerTransfer = true,
                shareWithGroup = false,
                allowEveryoneCopy = false,
            ),
        )

        prefs.saveDefaultCreationPermissions(custom)
        assertEquals(custom, prefs.loadDefaultCreationPermissions())

        // Corrupt stored Objects entry (both Copy and Transfer off) and verify load sanitizes it.
        sp.data[Prefs.KEY_DEFAULT_CREATION_PERMS_OBJECTS] = "mctge"
        val reloaded = prefs.loadDefaultCreationPermissions()
        assertTrue(reloaded.objects.nextOwnerCopy || reloaded.objects.nextOwnerTransfer)
        assertEquals(custom.uploads, reloaded.uploads)
    }

    @Test
    fun allSixPreferenceKeysAreRegisteredInPrefsKeyRegistry() {
        val registeredKeys = PrefsKeyRegistry.exactKeysFor(SettingsCategory.APPEARANCE_UI)

        val expected = listOf(
            Prefs.KEY_DEFAULT_CREATION_PERMS_OBJECTS,
            Prefs.KEY_DEFAULT_CREATION_PERMS_UPLOADS,
            Prefs.KEY_DEFAULT_CREATION_PERMS_SCRIPTS,
            Prefs.KEY_DEFAULT_CREATION_PERMS_NOTECARDS,
            Prefs.KEY_DEFAULT_CREATION_PERMS_GESTURES,
            Prefs.KEY_DEFAULT_CREATION_PERMS_WEARABLES,
        )
        assertEquals(CreationPermissionCategory.entries.size, expected.size)
        for (key in expected) {
            assertTrue("Expected $key to be registered in PrefsKeyRegistry", key in registeredKeys)
        }
    }
}
