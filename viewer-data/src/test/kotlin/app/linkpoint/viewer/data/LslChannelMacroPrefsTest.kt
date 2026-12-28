package app.linkpoint.viewer.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class ScriptConsoleInMemoryPrefs : SharedPreferences {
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

class LslChannelMacroPrefsTest {

    @Test
    fun codecRoundTripsPositiveAndNegativeChannelsAndCapsToMaxMacros() {
        val macros = listOf(
            LslChannelMacro(id = "m1", label = "Reset Door", channel = 42, payload = "reset", chatType = 1),
            LslChannelMacro(id = "m2", label = "HUD Ping", channel = -420, payload = "status \"full\"", chatType = 0),
            LslChannelMacro(id = "m3", label = "Alert", channel = 0, payload = "ping", chatType = 2),
        )
        val encoded = LslChannelMacro.encodeJson(macros)
        val decoded = LslChannelMacro.decodeJson(encoded)
        assertEquals(macros, decoded)

        assertTrue(LslChannelMacro.decodeJson(null).isEmpty())
        assertTrue(LslChannelMacro.decodeJson("").isEmpty())
        assertTrue(LslChannelMacro.decodeJson("{not-valid-json").isEmpty())

        val overflow = (1..(LslChannelMacro.MAX_MACROS + 10)).map { i ->
            LslChannelMacro(id = "id_$i", label = "Macro $i", channel = i, payload = "cmd $i", chatType = 1)
        }
        val capped = LslChannelMacro.decodeJson(LslChannelMacro.encodeJson(overflow))
        assertEquals(LslChannelMacro.MAX_MACROS, capped.size)
        assertEquals("id_1", capped.first().id)
        assertEquals("id_${LslChannelMacro.MAX_MACROS}", capped.last().id)
    }

    @Test
    fun prefsPersistMirrorObjectChatAndMacrosAndRegisterForBackup() {
        val backing = ScriptConsoleInMemoryPrefs()
        val prefs = Prefs(backing)

        // Defaults: mirror object chat is true, macros list is empty
        assertTrue(prefs.scriptDebugMirrorObjectChat)
        assertTrue(prefs.lslChannelMacros.isEmpty())

        prefs.scriptDebugMirrorObjectChat = false
        val savedMacros = listOf(
            LslChannelMacro(id = "hud_reset", label = "Reset", channel = -99, payload = "reset", chatType = 1),
            LslChannelMacro(id = "door_open", label = "Open", channel = 42, payload = "open", chatType = 2),
        )
        prefs.lslChannelMacros = savedMacros

        // Reloading from backing storage preserves values
        val reloaded = Prefs(backing)
        assertFalse(reloaded.scriptDebugMirrorObjectChat)
        assertEquals(savedMacros, reloaded.lslChannelMacros)

        // Verify keys are registered in PrefsKeyRegistry under SOCIAL_AO
        val mirrorSpec = PrefsKeyRegistry.resolve(Prefs.KEY_SCRIPT_DEBUG_MIRROR_OBJECT_CHAT)
        val macrosSpec = PrefsKeyRegistry.resolve(Prefs.KEY_SCRIPT_DEBUG_LSL_MACROS)
        assertNotNull(mirrorSpec)
        assertNotNull(macrosSpec)
        assertEquals(SettingsCategory.SOCIAL_AO, mirrorSpec!!.category)
        assertEquals(SettingsCategory.SOCIAL_AO, macrosSpec!!.category)

        // Verify backup export/import/reset preserves and resets both prefs
        val doc = reloaded.exportSettingsBackup(
            appVersion = "test",
            categories = setOf(SettingsCategory.SOCIAL_AO),
        )
        val decoded = (SettingsBackupCodec.decode(SettingsBackupCodec.encode(doc)) as SettingsBackupParseResult.Success).document

        val targetPrefs = Prefs(ScriptConsoleInMemoryPrefs())
        val _ = targetPrefs.importSettingsBackup(
            document = decoded,
            selectedCategories = setOf(SettingsCategory.SOCIAL_AO),
        )
        assertFalse(targetPrefs.scriptDebugMirrorObjectChat)
        assertEquals(savedMacros, targetPrefs.lslChannelMacros)

        val _ = targetPrefs.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO))
        assertTrue(targetPrefs.scriptDebugMirrorObjectChat)
        assertTrue(targetPrefs.lslChannelMacros.isEmpty())
    }
}
