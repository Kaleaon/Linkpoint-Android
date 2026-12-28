package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaTrustPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class InMemoryRlvaPrefsStore : SharedPreferences {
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
            if (value == null) removals += key else staged[key] = value
        }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) removals += key else staged[key] = values.toSet()
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { staged[key] = value }
        override fun remove(key: String): SharedPreferences.Editor = apply { removals += key }
        override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearAll) data.clear()
            removals.forEach { data.remove(it) }
            data.putAll(staged)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class PrefsRlvaTrustPolicyTest {

    @Test
    fun migratesLegacyOwnerOnlyToStrictOwnerOnlyAndPreservesDefaults() {
        val store = InMemoryRlvaPrefsStore()
        val prefs = Prefs(store)

        assertFalse("RLVa must remain disabled by default", prefs.rlvaEnabled)
        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, prefs.rlvaOwnerVerificationMode)

        val migrated = prefs.loadRlvaTrustPolicy("agni")
        assertEquals(RlvaTrustPreset.STRICT_OWNER_ONLY, migrated.preset)
        assertEquals(RlvaCommandCategory.entries.toSet(), migrated.allowedCategories)
        assertFalse(migrated.allowNonOwnerSafeCategories)
    }

    @Test
    fun persistsTrustPolicyPerGridScopeWithoutCrossGridLeakage() {
        val store = InMemoryRlvaPrefsStore()
        val prefs = Prefs(store)

        val furnitureSafe = RlvaTrustPolicy.forPreset(RlvaTrustPreset.FURNITURE_SAFE)
        val customEmpty = RlvaTrustPolicy(
            preset = RlvaTrustPreset.CUSTOM,
            allowedCategories = emptySet(),
            allowNonOwnerSafeCategories = false,
        )

        prefs.saveRlvaTrustPolicy(furnitureSafe, gridScope = "agni")
        prefs.saveRlvaTrustPolicy(customEmpty, gridScope = "osgrid")

        val loadedAgni = prefs.loadRlvaTrustPolicy("agni")
        assertEquals(RlvaTrustPreset.FURNITURE_SAFE, loadedAgni.preset)
        assertEquals(setOf(RlvaCommandCategory.MOVEMENT_AND_SIT), loadedAgni.allowedCategories)
        assertTrue(loadedAgni.allowNonOwnerSafeCategories)

        val loadedOsgrid = prefs.loadRlvaTrustPolicy("osgrid")
        assertEquals(RlvaTrustPreset.CUSTOM, loadedOsgrid.preset)
        assertTrue(loadedOsgrid.allowedCategories.isEmpty())
        assertFalse(loadedOsgrid.allowNonOwnerSafeCategories)
    }

    @Test
    fun decodesPersistedNonFurnitureSafePoliciesWithNonOwnerFlagFailClosed() {
        val store = InMemoryRlvaPrefsStore()
        val prefs = Prefs(store)

        prefs.saveRlvaTrustPolicy(RlvaTrustPolicy.forPreset(RlvaTrustPreset.FURNITURE_SAFE), gridScope = "agni")
        val agniKey = store.data.keys.single { it.startsWith(Prefs.KEY_RLVA_TRUST_POLICY_V1_PREFIX) }

        store.data[agniKey] = "CUSTOM|1|MOVEMENT_AND_SIT,OUTFIT_AND_INVENTORY"
        val loadedCustom = prefs.loadRlvaTrustPolicy("agni")
        assertEquals(RlvaTrustPreset.CUSTOM, loadedCustom.preset)
        assertFalse(loadedCustom.allowNonOwnerSafeCategories)
        assertEquals(
            setOf(RlvaCommandCategory.MOVEMENT_AND_SIT, RlvaCommandCategory.OUTFIT_AND_INVENTORY),
            loadedCustom.allowedCategories,
        )

        store.data[agniKey] = "ROLEPLAY_RELAY|true|MOVEMENT_AND_SIT,TELEPORT_AND_MAP"
        val loadedRelay = prefs.loadRlvaTrustPolicy("agni")
        assertEquals(RlvaTrustPreset.ROLEPLAY_RELAY, loadedRelay.preset)
        assertFalse(loadedRelay.allowNonOwnerSafeCategories)
        assertEquals(
            setOf(RlvaCommandCategory.MOVEMENT_AND_SIT, RlvaCommandCategory.TELEPORT_AND_MAP),
            loadedRelay.allowedCategories,
        )

        store.data[agniKey] = "FURNITURE_SAFE|1|MOVEMENT_AND_SIT"
        val loadedFurniture = prefs.loadRlvaTrustPolicy("agni")
        assertEquals(RlvaTrustPreset.FURNITURE_SAFE, loadedFurniture.preset)
        assertTrue(loadedFurniture.allowNonOwnerSafeCategories)
        assertEquals(setOf(RlvaCommandCategory.MOVEMENT_AND_SIT), loadedFurniture.allowedCategories)
    }
}
