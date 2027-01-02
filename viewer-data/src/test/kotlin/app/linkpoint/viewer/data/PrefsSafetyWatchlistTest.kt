package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.SafetyWatchlistEntry
import app.linkpoint.core.scene.SafetyWatchlistTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

private class WatchlistTestSharedPreferences : SharedPreferences {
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

class PrefsSafetyWatchlistTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun watchlistPersistsPerAccountAndGridScopeIndependently() {
        val sp = WatchlistTestSharedPreferences()
        val prefs = Prefs(sp)
        val accountAgni = "secondlife_agni__alice_resident"
        val accountAditi = "secondlife_aditi__alice_resident"
        val accountBob = "secondlife_agni__bob_resident"

        val agniEntries = listOf(
            SafetyWatchlistEntry(
                avatarId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
                displayName = "Vex Crasher",
                tier = SafetyWatchlistTier.HOSTILE,
                anomalyTags = setOf(GriefGuardAnomalyKind.PARTICLE_FLOOD),
                note = "Club raid",
                createdAtMs = 1_000L,
                expiresAtMs = 99_000L,
            ),
        )
        val aditiEntries = listOf(
            SafetyWatchlistEntry(
                avatarId = UUID.fromString("22222222-2222-2222-2222-222222222222"),
                displayName = "Nyx Spammer",
                tier = SafetyWatchlistTier.BAN_ON_SIGHT,
                anomalyTags = setOf(GriefGuardAnomalyKind.SOUND_SPAM),
                note = "",
                createdAtMs = 2_000L,
                expiresAtMs = null,
            ),
        )

        prefs.saveSafetyWatchlist(accountAgni, agniEntries)
        prefs.saveSafetyWatchlist(accountAditi, aditiEntries)

        val reloaded = Prefs(sp)
        assertEquals(agniEntries, reloaded.loadSafetyWatchlist(accountAgni))
        assertEquals(aditiEntries, reloaded.loadSafetyWatchlist(accountAditi))
        assertTrue(reloaded.loadSafetyWatchlist(accountBob).isEmpty())
    }
}
