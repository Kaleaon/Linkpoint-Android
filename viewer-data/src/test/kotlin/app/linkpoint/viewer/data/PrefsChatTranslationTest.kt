package app.linkpoint.viewer.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class ChatTranslationInMemoryPrefs : SharedPreferences {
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

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}

class PrefsChatTranslationTest {

    @Test
    fun translationPreferencesPersistAndNormalize() {
        val sp = ChatTranslationInMemoryPrefs()
        val prefs = Prefs(sp)

        assertFalse(prefs.chatTranslationLocalAuto)
        assertTrue(prefs.chatTranslationAutoThreadIds.isEmpty())
        assertTrue(prefs.chatTranslationWifiOnly)
        assertTrue(prefs.chatTranslationTargetLanguage.isNotBlank())

        prefs.chatTranslationTargetLanguage = "JA"
        prefs.chatTranslationLocalAuto = true
        prefs.chatTranslationAutoThreadIds = setOf("im:111", "group:222")
        prefs.chatTranslationWifiOnly = false

        val reloaded = Prefs(sp)
        assertEquals("ja", reloaded.chatTranslationTargetLanguage)
        assertTrue(reloaded.chatTranslationLocalAuto)
        assertEquals(setOf("im:111", "group:222"), reloaded.chatTranslationAutoThreadIds)
        assertFalse(reloaded.chatTranslationWifiOnly)
    }

    @Test
    fun allChatTranslationKeysRegisteredInPrefsKeyRegistry() {
        val registeredKeys = PrefsKeyRegistry.EXACT_KEYS.map { it.key }.toSet()
        assertTrue("chat_translation_target_lang" in registeredKeys)
        assertTrue("chat_translation_local_auto" in registeredKeys)
        assertTrue("chat_translation_auto_threads" in registeredKeys)
        assertTrue("chat_translation_wifi_only" in registeredKeys)
    }

    @Test
    fun unsetTargetLanguageFollowsAppLanguageAndFallsBackToEnglishWhenUnsupported() {
        val sp = ChatTranslationInMemoryPrefs()
        val prefs = Prefs(sp)

        assertTrue(prefs.isChatTranslationFollowingAppLanguage)
        assertEquals(null, prefs.chatTranslationTargetLanguageOverride)

        prefs.appLanguageTag = "ja"
        assertEquals("ja", prefs.chatTranslationTargetLanguage)

        prefs.appLanguageTag = "pt-BR"
        assertEquals("pt", prefs.chatTranslationTargetLanguage)

        // Pinning an explicit override stops following app language changes.
        prefs.chatTranslationTargetLanguage = "es"
        assertFalse(prefs.isChatTranslationFollowingAppLanguage)
        assertEquals("es", prefs.chatTranslationTargetLanguageOverride)
        prefs.appLanguageTag = "fr"
        assertEquals("es", prefs.chatTranslationTargetLanguage)

        // Clearing the override restores follow-app-language immediately.
        prefs.clearChatTranslationTargetLanguageOverride()
        assertTrue(prefs.isChatTranslationFollowingAppLanguage)
        assertEquals(null, prefs.chatTranslationTargetLanguageOverride)
        assertEquals("fr", prefs.chatTranslationTargetLanguage)

        // Unsupported locale falls back to "en".
        val previousDefault = java.util.Locale.getDefault()
        try {
            prefs.appLanguageTag = ""
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("zu-ZA"))
            assertEquals("en", prefs.chatTranslationTargetLanguage)
        } finally {
            java.util.Locale.setDefault(previousDefault)
        }
    }

    @Test
    fun settingsBackupPreservesFollowAppLanguageVsPinnedOverride() {
        val followSp = ChatTranslationInMemoryPrefs()
        val followPrefs = Prefs(followSp)
        followPrefs.appLanguageTag = "ja"
        val followBackup = followPrefs.exportSettingsBackup(
            appVersion = "2.5.0",
            categories = setOf(SettingsCategory.SOCIAL_AO),
        )
        assertFalse(
            "Follow-app-language export should omit chat_translation_target_lang",
            "chat_translation_target_lang" in (followBackup.categories[SettingsCategory.SOCIAL_AO] ?: emptyMap()),
        )

        val pinnedSp = ChatTranslationInMemoryPrefs()
        val pinnedPrefs = Prefs(pinnedSp)
        pinnedPrefs.appLanguageTag = "de"
        pinnedPrefs.chatTranslationTargetLanguage = "es"
        assertFalse(pinnedPrefs.isChatTranslationFollowingAppLanguage)
        assertEquals("es", pinnedPrefs.chatTranslationTargetLanguage)

        // Restoring a follow-app-language backup clears the pinned override.
        val _ = pinnedPrefs.importSettingsBackup(followBackup, setOf(SettingsCategory.SOCIAL_AO))
        assertTrue(pinnedPrefs.isChatTranslationFollowingAppLanguage)
        assertEquals("de", pinnedPrefs.chatTranslationTargetLanguage)

        // Exporting a pinned override and importing into a follow-app-language store preserves the pin.
        pinnedPrefs.chatTranslationTargetLanguage = "es"
        val pinnedBackup = pinnedPrefs.exportSettingsBackup(
            appVersion = "2.5.0",
            categories = setOf(SettingsCategory.SOCIAL_AO),
        )
        val _ = followPrefs.importSettingsBackup(pinnedBackup, setOf(SettingsCategory.SOCIAL_AO))
        assertFalse(followPrefs.isChatTranslationFollowingAppLanguage)
        assertEquals("es", followPrefs.chatTranslationTargetLanguageOverride)
        assertEquals("es", followPrefs.chatTranslationTargetLanguage)
    }
}
