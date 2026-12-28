package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.login.Grid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

private class RoleplayCleanupTestSharedPreferences : SharedPreferences {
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

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}

class PrefsRoleplayAndLogoffCleanupTest {

    @Test
    fun roleplayPersonasHudTapMacrosAndLogoffPrefixAreClassifiedCorrectlyInRegistryAndBackup() {
        val avatarId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val roleplayKey = "${Prefs.KEY_ROLEPLAY_PERSONAS_PREFIX}agni_$avatarId"
        val hudMacroKey = "${Prefs.KEY_HUD_TAP_MACROS_PREFIX}agni_$avatarId"
        val logoffKey = "${Prefs.KEY_LAST_LOGOFF_EPOCH_SEC_V1_PREFIX}agni_alice_resident"

        val resolvedRoleplay = PrefsKeyRegistry.resolve(roleplayKey)
        assertNotNull("Expected $roleplayKey to resolve", resolvedRoleplay)
        assertEquals(SettingsCategory.SOCIAL_AO, resolvedRoleplay!!.category)
        assertEquals(PrefValueType.STRING, resolvedRoleplay.valueType)

        val resolvedHudMacro = PrefsKeyRegistry.resolve(hudMacroKey)
        assertNotNull("Expected $hudMacroKey to resolve", resolvedHudMacro)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, resolvedHudMacro!!.category)
        assertEquals(PrefValueType.STRING, resolvedHudMacro.valueType)

        assertTrue(
            "Expected $logoffKey to be excluded from backup/reset",
            PrefsKeyRegistry.isExcludedKey(logoffKey),
        )
        assertNull(
            "Expected $logoffKey to resolve to null",
            PrefsKeyRegistry.resolve(logoffKey),
        )

        val sourceSp = RoleplayCleanupTestSharedPreferences()
        val sourcePrefs = Prefs(sourceSp)
        val persona = RoleplayPersona(
            id = "p1",
            displayName = "Lyra",
            defaultChatRange = PersonaChatRange.WHISPER,
        )
        sourcePrefs.saveRoleplayPersonas(
            avatarId = avatarId,
            state = RoleplayPersonaStoreState(activePersonaId = persona.id, personas = listOf(persona)),
            gridScope = "agni",
        )
        sourceSp.data[hudMacroKey] = """[{"id":"m1","label":"Wave"}]"""
        val aliceScope = sourcePrefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        sourcePrefs.setLastLogoffEpochSec(aliceScope, 1_750_000_000L)
        val actualLogoffKey = "${Prefs.KEY_LAST_LOGOFF_EPOCH_SEC_V1_PREFIX}${ChatLogStore.sanitizeKey(aliceScope)}"
        assertTrue(sourceSp.contains(actualLogoffKey))

        val exported = sourcePrefs.exportSettingsBackup(
            appVersion = "2.5.0",
            categories = setOf(SettingsCategory.SOCIAL_AO, SettingsCategory.CONTROLS_AUDIO),
            now = Instant.parse("2026-12-24T12:00:00Z"),
        )
        assertTrue(roleplayKey in exported.categories[SettingsCategory.SOCIAL_AO].orEmpty())
        assertTrue(hudMacroKey in exported.categories[SettingsCategory.CONTROLS_AUDIO].orEmpty())
        assertFalse(
            exported.categories.values.any { categoryEntries -> actualLogoffKey in categoryEntries },
        )

        // Resetting SOCIAL_AO and CONTROLS_AUDIO clears roleplay personas and HUD tap macros but preserves logoff timestamp.
        val _ = sourcePrefs.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO, SettingsCategory.CONTROLS_AUDIO))
        assertFalse(sourceSp.contains(roleplayKey))
        assertFalse(sourceSp.contains(hudMacroKey))
        assertTrue(sourceSp.contains(actualLogoffKey))
    }

    @Test
    fun removeSavedAccountDeletesLastLogoffTimestampOnlyForRemovedAccount() {
        val sp = RoleplayCleanupTestSharedPreferences()
        val prefs = Prefs(sp)
        val aliceProfile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val bobProfile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident")
        val _ = prefs.upsertSavedAccount(aliceProfile)
        val _ = prefs.upsertSavedAccount(bobProfile)

        val aliceScope = prefs.canonicalAccountScope(aliceProfile.gridKey, aliceProfile.residentName)
        val bobScope = prefs.canonicalAccountScope(bobProfile.gridKey, bobProfile.residentName)
        prefs.setLastLogoffEpochSec(aliceScope, 1_750_000_001L)
        prefs.setLastLogoffEpochSec(bobScope, 1_750_000_002L)

        val aliceKey = "${Prefs.KEY_LAST_LOGOFF_EPOCH_SEC_V1_PREFIX}${ChatLogStore.sanitizeKey(aliceScope)}"
        val bobKey = "${Prefs.KEY_LAST_LOGOFF_EPOCH_SEC_V1_PREFIX}${ChatLogStore.sanitizeKey(bobScope)}"
        assertTrue(sp.contains(aliceKey))
        assertTrue(sp.contains(bobKey))

        val _ = prefs.removeSavedAccount(aliceProfile.gridKey, aliceProfile.residentName)

        assertFalse("Removed account logoff key must be deleted", sp.contains(aliceKey))
        assertNull(prefs.getLastLogoffEpochSec(aliceScope))
        assertTrue("Other account logoff key must remain", sp.contains(bobKey))
        assertEquals(1_750_000_002L, prefs.getLastLogoffEpochSec(bobScope))
    }
}
