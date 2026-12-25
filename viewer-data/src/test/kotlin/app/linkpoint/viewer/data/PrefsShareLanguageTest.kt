package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.viewer.locale.AppLanguages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

private class ShareLanguageInMemoryPrefs : SharedPreferences {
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

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class PrefsShareLanguageTest {

    @Test
    fun shareLanguageWithObjectsDefaultsToTrueAndPersistsAcrossInstances() {
        val sp = ShareLanguageInMemoryPrefs()
        val first = Prefs(sp)
        assertTrue("shareLanguageWithObjects must default to true (matching SL LanguageIsPublic)", first.shareLanguageWithObjects)

        first.shareLanguageWithObjects = false
        assertFalse(Prefs(sp).shareLanguageWithObjects)

        Prefs(sp).shareLanguageWithObjects = true
        assertTrue(Prefs(sp).shareLanguageWithObjects)
    }

    @Test
    fun shareLanguageWithObjectsKeyIsRegisteredInPrefsKeyRegistry() {
        val resolved = PrefsKeyRegistry.resolve(Prefs.KEY_SHARE_LANGUAGE_WITH_OBJECTS)
        assertNotNull("KEY_SHARE_LANGUAGE_WITH_OBJECTS must be registered in PrefsKeyRegistry", resolved)
        assertEquals(SettingsCategory.APPEARANCE_UI, resolved?.category)
        assertEquals(PrefValueType.BOOLEAN, resolved?.valueType)
    }

    @Test
    fun toSecondLifeLanguageCodeMapsCanonicalRegionalAndSystemDefaultTags() {
        val expected = mapOf(
            "en" to "en",
            "es" to "es",
            "fr" to "fr",
            "de" to "de",
            "it" to "it",
            "pt-BR" to "pt",
            "ru" to "ru",
            "ja" to "ja",
            "ko" to "ko",
            "zh-CN" to "zh",
            "ar" to "ar",
        )
        for ((tag, code) in expected) {
            assertEquals("Expected $tag -> $code", code, AppLanguages.toSecondLifeLanguageCode(tag, Locale.US))
        }

        // Regional and underscore variants.
        assertEquals("pt", AppLanguages.toSecondLifeLanguageCode("pt_BR", Locale.US))
        assertEquals("zh", AppLanguages.toSecondLifeLanguageCode("zh-Hans-CN", Locale.US))
        assertEquals("es", AppLanguages.toSecondLifeLanguageCode("es-MX", Locale.US))

        // System default resolves via systemLocale and falls back to English for unsupported locales.
        assertEquals("ja", AppLanguages.toSecondLifeLanguageCode("", Locale.JAPAN))
        assertEquals("pt", AppLanguages.toSecondLifeLanguageCode("", Locale.forLanguageTag("pt-BR")))
        assertEquals("zh", AppLanguages.toSecondLifeLanguageCode("", Locale.SIMPLIFIED_CHINESE))
        assertEquals("en", AppLanguages.toSecondLifeLanguageCode("", Locale.forLanguageTag("xx-XX")))
    }
}
