package app.linkpoint.viewer.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

private class VoiceLiveCaptionsInMemoryPrefs : SharedPreferences {
    val data = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
    override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float {
        if (!data.containsKey(key)) return defValue
        val value = data[key]
        return value as? Float ?: throw ClassCastException("Expected Float for key=$key")
    }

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

class PrefsVoiceLiveCaptionsTest {

    @Test
    fun verticalOffsetDefaultsToZeroAndRoundTripsValidFractions() {
        val sp = VoiceLiveCaptionsInMemoryPrefs()
        val firstRun = Prefs(sp)
        assertEquals(0f, firstRun.voiceLiveCaptionsVerticalOffset, 0.0001f)

        firstRun.voiceLiveCaptionsVerticalOffset = -0.65f
        val secondRun = Prefs(sp)
        assertEquals(-0.65f, secondRun.voiceLiveCaptionsVerticalOffset, 0.0001f)

        secondRun.voiceLiveCaptionsVerticalOffset = 1f
        assertEquals(1f, Prefs(sp).voiceLiveCaptionsVerticalOffset, 0.0001f)
    }

    @Test
    fun corruptAndOutOfRangeVerticalOffsetValuesFallbackToDefaultBottomAnchor() {
        val sp = VoiceLiveCaptionsInMemoryPrefs()
        val prefs = Prefs(sp)

        sp.data["voice_live_captions_vertical_offset"] = Float.NaN
        assertEquals(0f, prefs.voiceLiveCaptionsVerticalOffset, 0.0001f)

        sp.data["voice_live_captions_vertical_offset"] = Float.POSITIVE_INFINITY
        assertEquals(0f, prefs.voiceLiveCaptionsVerticalOffset, 0.0001f)

        sp.data["voice_live_captions_vertical_offset"] = Float.NEGATIVE_INFINITY
        assertEquals(0f, prefs.voiceLiveCaptionsVerticalOffset, 0.0001f)

        sp.data["voice_live_captions_vertical_offset"] = -1.5f
        assertEquals(0f, prefs.voiceLiveCaptionsVerticalOffset, 0.0001f)

        sp.data["voice_live_captions_vertical_offset"] = 1.25f
        assertEquals(0f, prefs.voiceLiveCaptionsVerticalOffset, 0.0001f)

        sp.data["voice_live_captions_vertical_offset"] = "corrupt-string"
        assertEquals(0f, prefs.voiceLiveCaptionsVerticalOffset, 0.0001f)

        prefs.voiceLiveCaptionsVerticalOffset = -3.0f
        assertEquals(0f, prefs.voiceLiveCaptionsVerticalOffset, 0.0001f)
    }

    @Test
    fun verticalOffsetKeyIsRegisteredInPrefsKeyRegistry() {
        val resolved = PrefsKeyRegistry.resolve("voice_live_captions_vertical_offset")
        assertNotNull(resolved)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, resolved?.category)
        assertEquals(PrefValueType.FLOAT, resolved?.valueType)
    }
}
