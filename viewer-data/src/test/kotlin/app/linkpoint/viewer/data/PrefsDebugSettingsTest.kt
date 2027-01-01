package app.linkpoint.viewer.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

private class DebugSettingsTestSharedPreferences : SharedPreferences {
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

class PrefsDebugSettingsTest {

    @Test
    fun `inspectDebugSettings lists all fixed exact keys and stored allowlisted dynamic keys`() {
        val sp = DebugSettingsTestSharedPreferences()
        val dynamicKey = "avatar_hover_z_test_avatar_123"
        sp.data[dynamicKey] = 0.42f
        sp.data["unknown_unregistered_key"] = "should_not_appear"
        val prefs = Prefs(sp = sp)

        val entries = prefs.inspectDebugSettings()
        val entryByKey = entries.associateBy { it.key }

        assertEquals(PrefsKeyRegistry.EXACT_KEYS.size + 1, entries.size)
        for (spec in PrefsKeyRegistry.EXACT_KEYS) {
            val found = entryByKey[spec.key]
            assertNotNull("Expected allowlisted exact key '${spec.key}' to be listed", found)
            assertEquals(spec.category, found?.category)
            assertEquals(spec.valueType, found?.valueType)
            assertFalse(found!!.isDynamic)
        }

        val dynamicEntry = entryByKey[dynamicKey]
        assertNotNull("Expected stored allowlisted dynamic key to be listed", dynamicEntry)
        assertTrue(dynamicEntry!!.isDynamic)
        assertTrue(dynamicEntry.isModified)
        assertEquals(TypedPrefValue.FloatVal(0.42f), dynamicEntry.storedValue)
        assertNull(entryByKey["unknown_unregistered_key"])
    }

    @Test
    fun `every excluded exact key and excluded prefix is hidden from listing and rejected on write reset and rollback`() {
        val sp = DebugSettingsTestSharedPreferences()
        val syntheticPrefixKeys = PrefsKeyRegistry.EXCLUDED_PREFIXES.map { prefix -> "${prefix}sample_id" }
        val allExcludedKeys = PrefsKeyRegistry.EXCLUDED_EXACT_KEYS + syntheticPrefixKeys

        for (key in allExcludedKeys) {
            sp.data[key] = "sentinel_secret_value"
        }
        val prefs = Prefs(sp = sp)

        val listedKeys = prefs.inspectDebugSettings().mapTo(HashSet()) { it.key }
        for (key in allExcludedKeys) {
            assertFalse("Excluded key '$key' must never appear in inspectDebugSettings()", key in listedKeys)
            assertNull("Excluded key '$key' must return null from inspectDebugSetting()", prefs.inspectDebugSetting(key))

            val writeResult = prefs.writeDebugSetting(key, TypedPrefValue.StringVal("tampered"))
            assertTrue("Excluded key '$key' must be rejected on write", writeResult is DebugSettingWriteResult.Failure)
            assertEquals(
                DebugSettingWriteError.FORBIDDEN_OR_UNKNOWN_KEY,
                (writeResult as DebugSettingWriteResult.Failure).error,
            )

            val resetResult = prefs.resetDebugSetting(key)
            assertTrue("Excluded key '$key' must be rejected on reset", resetResult is DebugSettingResetResult.Failure)
            assertEquals(
                DebugSettingWriteError.FORBIDDEN_OR_UNKNOWN_KEY,
                (resetResult as DebugSettingResetResult.Failure).error,
            )

            val rollbackApplied = prefs.restoreDebugSettingRollback(
                DebugSettingRollback(
                    key = key,
                    category = SettingsCategory.ADVANCED_STORAGE,
                    valueType = PrefValueType.STRING,
                    previousValue = TypedPrefValue.StringVal("overwritten"),
                ),
            )
            assertFalse("Excluded key '$key' must be rejected on rollback", rollbackApplied)
            assertEquals("Excluded key '$key' must remain untouched in SharedPreferences", "sentinel_secret_value", sp.data[key])
        }
    }

    @Test
    fun `type parser validates boolean int long finite float and string values`() {
        assertEquals(
            DebugSettingParseResult.Success(TypedPrefValue.BooleanVal(true)),
            DebugSettingValueParser.parse("true", PrefValueType.BOOLEAN),
        )
        assertEquals(
            DebugSettingParseResult.Success(TypedPrefValue.BooleanVal(false)),
            DebugSettingValueParser.parse(" FALSE ", PrefValueType.BOOLEAN),
        )
        assertEquals(
            DebugSettingWriteError.TYPE_MISMATCH,
            (DebugSettingValueParser.parse("yes", PrefValueType.BOOLEAN) as DebugSettingParseResult.Failure).error,
        )

        assertEquals(
            DebugSettingParseResult.Success(TypedPrefValue.IntVal(256)),
            DebugSettingValueParser.parse(" 256 ", PrefValueType.INT),
        )
        assertEquals(
            DebugSettingWriteError.INVALID_NUMBER,
            (DebugSettingValueParser.parse("256.5", PrefValueType.INT) as DebugSettingParseResult.Failure).error,
        )

        assertEquals(
            DebugSettingParseResult.Success(TypedPrefValue.LongVal(9_000_000_000L)),
            DebugSettingValueParser.parse("9000000000", PrefValueType.LONG),
        )
        assertEquals(
            DebugSettingWriteError.INVALID_NUMBER,
            (DebugSettingValueParser.parse("not_a_long", PrefValueType.LONG) as DebugSettingParseResult.Failure).error,
        )

        assertEquals(
            DebugSettingParseResult.Success(TypedPrefValue.FloatVal(128.5f)),
            DebugSettingValueParser.parse("128.5", PrefValueType.FLOAT),
        )
        assertEquals(
            DebugSettingWriteError.NON_FINITE_FLOAT,
            (DebugSettingValueParser.parse("NaN", PrefValueType.FLOAT) as DebugSettingParseResult.Failure).error,
        )
        assertEquals(
            DebugSettingWriteError.NON_FINITE_FLOAT,
            (DebugSettingValueParser.parse("Infinity", PrefValueType.FLOAT) as DebugSettingParseResult.Failure).error,
        )
        assertEquals(
            DebugSettingWriteError.NON_FINITE_FLOAT,
            (DebugSettingValueParser.parse("-Infinity", PrefValueType.FLOAT) as DebugSettingParseResult.Failure).error,
        )
        assertEquals(
            DebugSettingWriteError.INVALID_NUMBER,
            (DebugSettingValueParser.parse("abc", PrefValueType.FLOAT) as DebugSettingParseResult.Failure).error,
        )

        assertEquals(
            DebugSettingParseResult.Success(TypedPrefValue.StringVal("hello world")),
            DebugSettingValueParser.parse("hello world", PrefValueType.STRING),
        )
    }

    @Test
    fun `writeDebugSetting rejects non-finite floats type mismatches and invalid locale tags`() {
        val sp = DebugSettingsTestSharedPreferences()
        val prefs = Prefs(sp = sp)

        val nanResult = prefs.writeDebugSetting("draw_distance_meters", TypedPrefValue.FloatVal(Float.NaN))
        assertTrue(nanResult is DebugSettingWriteResult.Failure)
        assertEquals(DebugSettingWriteError.NON_FINITE_FLOAT, (nanResult as DebugSettingWriteResult.Failure).error)
        assertFalse(sp.contains("draw_distance_meters"))

        val infResult = prefs.writeDebugSetting("draw_distance_meters", TypedPrefValue.FloatVal(Float.POSITIVE_INFINITY))
        assertTrue(infResult is DebugSettingWriteResult.Failure)
        assertEquals(DebugSettingWriteError.NON_FINITE_FLOAT, (infResult as DebugSettingWriteResult.Failure).error)

        val mismatchResult = prefs.writeDebugSetting("draw_distance_meters", TypedPrefValue.IntVal(256))
        assertTrue(mismatchResult is DebugSettingWriteResult.Failure)
        assertEquals(DebugSettingWriteError.TYPE_MISMATCH, (mismatchResult as DebugSettingWriteResult.Failure).error)

        val invalidLocaleResult = prefs.writeDebugSetting(Prefs.KEY_APP_LANGUAGE_TAG, TypedPrefValue.StringVal("not-a-valid-locale-zzz"))
        assertTrue(invalidLocaleResult is DebugSettingWriteResult.Failure)
        assertEquals(DebugSettingWriteError.INVALID_LOCALE, (invalidLocaleResult as DebugSettingWriteResult.Failure).error)
    }

    @Test
    fun `single-key write reset and undo rollback work for both previously unset and previously set keys`() {
        val sp = DebugSettingsTestSharedPreferences()
        val prefs = Prefs(sp = sp)

        // Initially unset
        val initial = prefs.inspectDebugSetting("draw_distance_meters")
        assertNotNull(initial)
        assertFalse(initial!!.isModified)
        assertEquals("—", initial.displayValue())

        // Write value -> rollback captures null previousValue
        val write1 = prefs.writeDebugSetting("draw_distance_meters", TypedPrefValue.FloatVal(256f)) as DebugSettingWriteResult.Success
        assertEquals(TypedPrefValue.FloatVal(256f), write1.appliedValue)
        assertNull(write1.rollback.previousValue)
        assertEquals(256f, sp.getFloat("draw_distance_meters", 0f), 0.001f)

        // Overwrite value -> rollback captures 256f
        val write2 = prefs.writeDebugSetting("draw_distance_meters", TypedPrefValue.FloatVal(384f)) as DebugSettingWriteResult.Success
        assertEquals(TypedPrefValue.FloatVal(256f), write2.rollback.previousValue)
        assertEquals(384f, sp.getFloat("draw_distance_meters", 0f), 0.001f)

        // Undo write2 restores 256f
        assertTrue(prefs.restoreDebugSettingRollback(write2.rollback))
        assertEquals(256f, sp.getFloat("draw_distance_meters", 0f), 0.001f)

        // Reset to default removes key and captures 256f in rollback
        val reset = prefs.resetDebugSetting("draw_distance_meters") as DebugSettingResetResult.Success
        assertFalse(sp.contains("draw_distance_meters"))
        assertEquals(TypedPrefValue.FloatVal(256f), reset.rollback.previousValue)

        // Undo reset restores 256f
        assertTrue(prefs.restoreDebugSettingRollback(reset.rollback))
        assertEquals(256f, sp.getFloat("draw_distance_meters", 0f), 0.001f)

        // Undo original write1 removes key back to default
        assertTrue(prefs.restoreDebugSettingRollback(write1.rollback))
        assertFalse(sp.contains("draw_distance_meters"))
    }

    @Test
    fun `app_language_tag routes reads writes resets and undo rollback through localeSp`() {
        val sp = DebugSettingsTestSharedPreferences()
        val localeSp = DebugSettingsTestSharedPreferences()
        val prefs = Prefs(sp = sp, localeSp = localeSp)

        // Write valid locale tag -> stored in localeSp, NOT in sp
        val writeResult = prefs.writeDebugSetting(Prefs.KEY_APP_LANGUAGE_TAG, TypedPrefValue.StringVal("ja")) as DebugSettingWriteResult.Success
        assertEquals("ja", localeSp.getString(Prefs.KEY_APP_LANGUAGE_TAG, null))
        assertFalse(sp.contains(Prefs.KEY_APP_LANGUAGE_TAG))

        // Inspect reflects localeSp value as modified
        val inspected = prefs.inspectDebugSetting(Prefs.KEY_APP_LANGUAGE_TAG)
        assertNotNull(inspected)
        assertTrue(inspected!!.isModified)
        assertEquals(TypedPrefValue.StringVal("ja"), inspected.storedValue)
        assertEquals("ja", inspected.displayValue())

        // Also appears as modified in inspectDebugSettings()
        val listed = prefs.inspectDebugSettings().first { it.key == Prefs.KEY_APP_LANGUAGE_TAG }
        assertTrue(listed.isModified)
        assertEquals("ja", listed.displayValue())

        // Reset removes from localeSp
        val resetResult = prefs.resetDebugSetting(Prefs.KEY_APP_LANGUAGE_TAG) as DebugSettingResetResult.Success
        assertFalse(localeSp.contains(Prefs.KEY_APP_LANGUAGE_TAG))
        assertFalse(prefs.inspectDebugSetting(Prefs.KEY_APP_LANGUAGE_TAG)!!.isModified)

        // Undo reset restores "ja" in localeSp
        assertTrue(prefs.restoreDebugSettingRollback(resetResult.rollback))
        assertEquals("ja", localeSp.getString(Prefs.KEY_APP_LANGUAGE_TAG, null))
        assertFalse(sp.contains(Prefs.KEY_APP_LANGUAGE_TAG))

        // Undo initial write removes from localeSp again
        assertTrue(prefs.restoreDebugSettingRollback(writeResult.rollback))
        assertFalse(localeSp.contains(Prefs.KEY_APP_LANGUAGE_TAG))
    }

    @Test
    fun `float debug setting parser accepts comma and dot decimals in de-DE and en-US and rejects malformed inputs`() {
        for (locale in listOf(Locale.GERMANY, Locale.US)) {
            assertEquals(
                DebugSettingParseResult.Success(TypedPrefValue.FloatVal(1.25f)),
                DebugSettingValueParser.parse("1,25", PrefValueType.FLOAT, locale = locale),
            )
            assertEquals(
                DebugSettingParseResult.Success(TypedPrefValue.FloatVal(1.25f)),
                DebugSettingValueParser.parse("1.25", PrefValueType.FLOAT, locale = locale),
            )
            assertEquals(
                DebugSettingParseResult.Success(TypedPrefValue.FloatVal(-12.5f)),
                DebugSettingValueParser.parse(" -12,5 ", PrefValueType.FLOAT, locale = locale),
            )
            assertEquals(
                DebugSettingWriteError.INVALID_NUMBER,
                (DebugSettingValueParser.parse("1,2,3", PrefValueType.FLOAT, locale = locale) as DebugSettingParseResult.Failure).error,
            )
            assertEquals(
                DebugSettingWriteError.INVALID_NUMBER,
                (DebugSettingValueParser.parse("1.2,3", PrefValueType.FLOAT, locale = locale) as DebugSettingParseResult.Failure).error,
            )
            assertEquals(
                DebugSettingWriteError.NON_FINITE_FLOAT,
                (DebugSettingValueParser.parse("NaN", PrefValueType.FLOAT, locale = locale) as DebugSettingParseResult.Failure).error,
            )
            assertEquals(
                DebugSettingWriteError.NON_FINITE_FLOAT,
                (DebugSettingValueParser.parse("Infinity", PrefValueType.FLOAT, locale = locale) as DebugSettingParseResult.Failure).error,
            )
            assertEquals(
                DebugSettingWriteError.NON_FINITE_FLOAT,
                (DebugSettingValueParser.parse("-Infinity", PrefValueType.FLOAT, locale = locale) as DebugSettingParseResult.Failure).error,
            )
        }
    }
}
