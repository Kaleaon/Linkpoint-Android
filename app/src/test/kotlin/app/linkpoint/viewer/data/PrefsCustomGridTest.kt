package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class InMemorySharedPreferences : SharedPreferences {
    val data = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
    override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (data[key] as? Set<String>)?.toMutableSet() ?: defValues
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
            if (value == null) removals += key else { removals -= key; staged[key] = value }
        }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) removals += key else { removals -= key; staged[key] = values.toSet() }
        }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { removals -= key; staged[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { removals -= key; staged[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { removals -= key; staged[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { removals -= key; staged[key] = value }
        override fun remove(key: String): SharedPreferences.Editor = apply { staged.remove(key); removals += key }
        override fun clear(): SharedPreferences.Editor = apply { clearAll = true; staged.clear(); removals.clear() }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            if (clearAll) data.clear()
            for (k in removals) data.remove(k)
            data.putAll(staged)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class PrefsCustomGridTest {

    @Test
    fun customGridsPersistDeduplicateAndResetActiveGridOnDelete() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val grid1 = Grid(
            key = LoginClient.customGridKey("http://craft.example.org:8002/", "craft"),
            label = "Craft World",
            loginUrl = "http://craft.example.org:8002/",
            gridInfoUrl = "http://craft.example.org:8002/get_grid_info",
        )
        val grid2 = Grid(
            key = LoginClient.customGridKey("http://metro.example.org:8002/", "metro"),
            label = "Metropolis",
            loginUrl = "http://metro.example.org:8002/",
        )

        prefs.addCustomGrid(grid1)
        prefs.addCustomGrid(grid2)
        prefs.gridKey = grid1.key

        // Seed scoped MFA entries to verify cleanup only touches the deleted custom grid.
        val grid1MfaKey = AccountKey.mfaStorageKey(grid1.key, "Test Resident")
        val grid2MfaKey = AccountKey.mfaStorageKey(grid2.key, "Test Resident")
        val agniMfaKey = AccountKey.mfaStorageKey(Grid.AGNI.key, "Test Resident")
        sp.edit()
            .putString(grid1MfaKey, "enc-1")
            .putString(grid2MfaKey, "enc-2")
            .putString(agniMfaKey, "enc-agni")
            .apply()

        // Reload via fresh Prefs instance over same SharedPreferences.
        val reloaded = Prefs(sp).loadCustomGrids()
        assertEquals(listOf(grid1, grid2), reloaded)

        // Updating label for same loginUrl replaces in place instead of duplicating.
        val updatedGrid1 = grid1.copy(label = "Craft World Updated")
        assertEquals(listOf(grid2, updatedGrid1), prefs.addCustomGrid(updatedGrid1))

        // Deleting a non-selected custom grid preserves current gridKey.
        prefs.removeCustomGrid(grid2.key)
        assertEquals(grid1.key, prefs.gridKey)
        assertFalse(sp.contains(grid2MfaKey))
        assertTrue(sp.contains(grid1MfaKey))

        // Deleting the currently selected custom grid resets gridKey to Agni and removes its MFA keys.
        val remaining = prefs.removeCustomGrid(grid1.key)
        assertTrue(remaining.isEmpty())
        assertEquals(Grid.AGNI.key, prefs.gridKey)
        assertFalse(sp.contains(grid1MfaKey))
        assertTrue(sp.contains(agniMfaKey))
    }

    @Test
    fun cacheLimitUpTo100GbAndSavedPasswordKeysManageCleanly() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        // Default is 2 GB (2048 MB), and max caps cleanly at 100 GiB (102,400 MB).
        assertEquals(2048, prefs.cacheTotalLimitMb)
        prefs.cacheTotalLimitMb = 102_400
        assertEquals(102_400, prefs.cacheTotalLimitMb)
        prefs.cacheTotalLimitMb = 500_000
        assertEquals(102_400, prefs.cacheTotalLimitMb)
        prefs.cacheTotalLimitMb = 10
        assertEquals(256, prefs.cacheTotalLimitMb)

        prefs.cacheLocationExternal = true
        assertTrue(prefs.cacheLocationExternal)

        // Verify custom grid deletion & clearAllSavedPasswords purge pwd:* without deleting mfa:*.
        val customGrid = Grid(
            key = LoginClient.customGridKey("http://examplegrid.org:8002/", "examplegrid"),
            label = "Example Grid",
            loginUrl = "http://examplegrid.org:8002/",
        )
        prefs.addCustomGrid(customGrid)
        val agniPwd = AccountKey.passwordStorageKey(Grid.AGNI.key, "Test Resident")
        val agniMfa = AccountKey.mfaStorageKey(Grid.AGNI.key, "Test Resident")
        val customPwd = AccountKey.passwordStorageKey(customGrid.key, "Test Resident")
        sp.edit()
            .putString(agniPwd, "cipher-pwd-1")
            .putString(agniMfa, "cipher-mfa-1")
            .putString(customPwd, "cipher-pwd-2")
            .apply()
        assertEquals(2, prefs.savedPasswordCount())

        prefs.removeCustomGrid(customGrid.key)
        assertFalse(sp.contains(customPwd))
        assertEquals(1, prefs.savedPasswordCount())

        prefs.clearAllSavedPasswords()
        assertEquals(0, prefs.savedPasswordCount())
        assertFalse(sp.contains(agniPwd))
        assertTrue(sp.contains(agniMfa))
    }

    @Test
    fun legacyCustomGridJsonDecodesWithEmptyRecoveryDefaultsAndSanitizesUnsafeUrls() {
        // Legacy serialized JSON from before registerUrl/passwordUrl/helpUrl existed.
        val legacyJson = """
            [
              {
                "key": "custom-legacy-12345678",
                "label": "Legacy Grid",
                "loginUrl": "http://legacy.example.org:8002/",
                "splashUrl": "http://legacy.example.org/welcome",
                "destinationsUrl": "",
                "gridInfoUrl": "http://legacy.example.org:8002/get_grid_info",
                "statusApiUrl": "",
                "termsUrl": ""
              }
            ]
        """.trimIndent()
        val decodedLegacy = Grid.decodeCustomList(legacyJson)
        assertEquals(1, decodedLegacy.size)
        assertEquals("Legacy Grid", decodedLegacy[0].label)
        assertEquals("", decodedLegacy[0].registerUrl)
        assertEquals("", decodedLegacy[0].passwordUrl)
        assertEquals("", decodedLegacy[0].helpUrl)

        // New custom grid with account URLs round-trips cleanly through Prefs.
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)
        val withRecovery = Grid(
            key = LoginClient.customGridKey("https://modern.example.org:8002/", "modern"),
            label = "Modern Grid",
            loginUrl = "https://modern.example.org:8002/",
            registerUrl = "https://modern.example.org/signup",
            passwordUrl = "https://modern.example.org/reset",
            helpUrl = "https://modern.example.org/help",
        )
        prefs.addCustomGrid(withRecovery)
        val reloaded = Prefs(sp).loadCustomGrids()
        assertEquals(listOf(withRecovery), reloaded)

        // Stored JSON with invalid schemes for recovery URLs is stripped on decode.
        val unsafeJson = """
            [
              {
                "key": "custom-unsafe-abcdef01",
                "label": "Unsafe Grid",
                "loginUrl": "https://unsafe.example.org:8002/",
                "registerUrl": "javascript:alert(1)",
                "passwordUrl": "file:///etc/passwd",
                "helpUrl": "ftp://unsafe.example.org/help"
              }
            ]
        """.trimIndent()
        val decodedUnsafe = Grid.decodeCustomList(unsafeJson)
        assertEquals(1, decodedUnsafe.size)
        assertEquals("", decodedUnsafe[0].registerUrl)
        assertEquals("", decodedUnsafe[0].passwordUrl)
        assertEquals("", decodedUnsafe[0].helpUrl)
    }
}
