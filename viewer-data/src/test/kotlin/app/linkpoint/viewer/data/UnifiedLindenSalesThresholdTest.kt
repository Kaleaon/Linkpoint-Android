package app.linkpoint.viewer.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

private class ThresholdTestSharedPreferences : SharedPreferences {
    private val map = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)

    override fun getString(key: String, defValue: String?): String? = map[key] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = (map[key] as? Set<String>)?.toMutableSet() ?: defValues

    override fun getInt(key: String, defValue: Int): Int = map[key] as? Int ?: defValue

    override fun getLong(key: String, defValue: Long): Long = map[key] as? Long ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = map[key] as? Float ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue

    override fun contains(key: String): Boolean = map.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { pending[key] = value }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            pending[key] = values?.toSet()
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { pending[key] = value }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { pending[key] = value }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { pending[key] = value }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { pending[key] = value }

        override fun remove(key: String): SharedPreferences.Editor = apply { pending[key] = null }

        override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearAll) map.clear()
            for ((k, v) in pending) {
                if (v == null) map.remove(k) else map[k] = v
            }
        }
    }

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}

class UnifiedLindenSalesThresholdTest {

    @Test
    fun freshInstallDefaultsToTenForBothProperties() {
        val sp = ThresholdTestSharedPreferences()
        val prefs = Prefs(sp)

        assertEquals(10, prefs.uiSoundMoneyThreshold)
        assertEquals(10, prefs.lindenSalesMinThreshold)
        assertEquals(10, prefs.migrateUnifiedLindenSalesThresholdIfNeeded())
    }

    @Test
    fun writingEitherPropertySynchronizesBothPersistedKeys() {
        val sp = ThresholdTestSharedPreferences()
        val prefs = Prefs(sp)

        prefs.lindenSalesMinThreshold = 100
        assertEquals(100, prefs.uiSoundMoneyThreshold)
        assertEquals(100, prefs.lindenSalesMinThreshold)
        assertEquals(100, sp.getInt(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD, -1))
        assertEquals(100, sp.getInt(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, -1))

        prefs.uiSoundMoneyThreshold = 25
        assertEquals(25, prefs.uiSoundMoneyThreshold)
        assertEquals(25, prefs.lindenSalesMinThreshold)
        assertEquals(25, sp.getInt(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD, -1))
        assertEquals(25, sp.getInt(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, -1))

        prefs.uiSoundMoneyThreshold = -5
        assertEquals(0, prefs.uiSoundMoneyThreshold)
        assertEquals(0, prefs.lindenSalesMinThreshold)
    }

    @Test
    fun migrationSelectsCustomizedSalesKeyWhenAudioKeyIsAtLegacyDefault() {
        val sp = ThresholdTestSharedPreferences().apply {
            edit()
                .putInt(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD, 10)
                .putInt(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, 50)
                .apply()
        }
        val prefs = Prefs(sp)

        assertEquals(50, prefs.migrateUnifiedLindenSalesThresholdIfNeeded())
        assertEquals(50, prefs.uiSoundMoneyThreshold)
        assertEquals(50, prefs.lindenSalesMinThreshold)
        assertEquals(50, sp.getInt(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD, -1))
        assertEquals(50, sp.getInt(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, -1))
    }

    @Test
    fun migrationSelectsCustomizedAudioKeyWhenSalesKeyIsAtLegacyDefault() {
        val sp = ThresholdTestSharedPreferences().apply {
            edit()
                .putInt(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD, 25)
                .putInt(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, 0)
                .apply()
        }
        val prefs = Prefs(sp)

        assertEquals(25, prefs.migrateUnifiedLindenSalesThresholdIfNeeded())
        assertEquals(25, prefs.uiSoundMoneyThreshold)
        assertEquals(25, prefs.lindenSalesMinThreshold)
        assertEquals(25, sp.getInt(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD, -1))
        assertEquals(25, sp.getInt(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, -1))
    }

    @Test
    fun migrationHandlesSingleKeyLegacyBackups() {
        val audioOnlySp = ThresholdTestSharedPreferences().apply {
            edit().putInt(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD, 35).apply()
        }
        val audioOnlyPrefs = Prefs(audioOnlySp)
        assertEquals(35, audioOnlyPrefs.migrateUnifiedLindenSalesThresholdIfNeeded())
        assertEquals(35, audioOnlyPrefs.lindenSalesMinThreshold)
        assertEquals(35, audioOnlySp.getInt(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, -1))

        val salesOnlySp = ThresholdTestSharedPreferences().apply {
            edit().putInt(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, 0).apply()
        }
        val salesOnlyPrefs = Prefs(salesOnlySp)
        assertEquals(0, salesOnlyPrefs.migrateUnifiedLindenSalesThresholdIfNeeded())
        assertEquals(0, salesOnlyPrefs.uiSoundMoneyThreshold)
        assertEquals(0, salesOnlySp.getInt(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD, -1))
    }

    @Test
    fun bothThresholdKeysRemainRegisteredInPrefsKeyRegistry() {
        assertNotNull(PrefsKeyRegistry.resolve(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD))
        assertNotNull(PrefsKeyRegistry.resolve(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD))
    }
}
