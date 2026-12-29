package app.linkpoint.viewer.audio

import android.content.SharedPreferences
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.damageAlertSoundOn
import app.linkpoint.viewer.data.uiSoundMutedEventNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthReductionAudioTest {

    @Test
    fun healthReductionEffectBelongsToWorldEventsWithIsolatedCombatDamageBucketAndSynthesizesAudio() {
        assertEquals(UiSoundCategory.WORLD_EVENTS, UiSoundEffect.HEALTH_REDUCTION.category)
        assertEquals(UiSoundCooldownBucket.COMBAT_DAMAGE, UiSoundCooldownBucket.defaultFor(UiSoundEffect.HEALTH_REDUCTION))
        assertEquals(UiSoundCategory.WORLD_EVENTS, UiSoundCooldownBucket.COMBAT_DAMAGE.category)
        val pcm = LocalUiSounds.synthesize(UiSoundEffect.HEALTH_REDUCTION)
        assertTrue("Expected non-empty synthesized PCM for HEALTH_REDUCTION", pcm.isNotEmpty())
        assertTrue("Expected non-zero peak amplitude for HEALTH_REDUCTION", pcm.any { it != 0.toShort() })
    }

    @Test
    fun shouldPlayHealthReductionAlertRespectsThresholdAndUnifiedMuteFlags() {
        val enabled = AudioSettings(
            uiSoundsOn = true,
            worldEventSoundsOn = true,
            mutedUiSoundEffects = emptySet(),
            healthReductionThreshold = 10f,
        )
        assertTrue(enabled.damageAlertSoundOn)
        assertTrue(enabled.shouldPlayHealthReductionAlert(10f))
        assertTrue(enabled.shouldPlayHealthReductionAlert(25f))
        assertFalse(enabled.shouldPlayHealthReductionAlert(9.9f))
        assertFalse(enabled.shouldPlayHealthReductionAlert(0f))
        assertFalse(enabled.shouldPlayHealthReductionAlert(-5f))
        assertFalse(enabled.shouldPlayHealthReductionAlert(Float.NaN))

        // Disabled via per-event mute (single source of truth for damageAlertSoundOn)
        val effectMuted = enabled.withEffectMuted(UiSoundEffect.HEALTH_REDUCTION, true)
        assertFalse(effectMuted.damageAlertSoundOn)
        assertFalse(effectMuted.isEffectEnabled(UiSoundEffect.HEALTH_REDUCTION))
        assertFalse(effectMuted.shouldPlayHealthReductionAlert(25f))

        // Disabled via WORLD_EVENTS category mute
        assertFalse(enabled.copy(worldEventSoundsOn = false).shouldPlayHealthReductionAlert(25f))

        // Disabled via global UI sounds mute
        assertFalse(enabled.copy(uiSoundsOn = false).shouldPlayHealthReductionAlert(25f))

        // Custom higher threshold
        val highThreshold = enabled.copy(healthReductionThreshold = 25f)
        assertFalse(highThreshold.shouldPlayHealthReductionAlert(18f))
        assertTrue(highThreshold.shouldPlayHealthReductionAlert(25f))
    }

    @Test
    fun audioSettingsLoadMigratesLegacyDamageAlertSoundOffToMutedUiSoundEffects() {
        val prefs = Prefs(InMemorySharedPreferences())
        prefs.damageAlertSoundOn = false
        prefs.uiSoundMutedEventNames = emptySet()

        val migrated = AudioSettings.load(prefs)
        assertTrue(UiSoundEffect.HEALTH_REDUCTION in migrated.mutedUiSoundEffects)
        assertFalse(migrated.damageAlertSoundOn)
        assertFalse(migrated.isEffectEnabled(UiSoundEffect.HEALTH_REDUCTION))
        assertFalse(migrated.shouldPlayHealthReductionAlert(25f))

        // Default enabled legacy preference keeps HEALTH_REDUCTION unmuted.
        val enabledPrefs = Prefs(InMemorySharedPreferences())
        enabledPrefs.damageAlertSoundOn = true
        enabledPrefs.uiSoundMutedEventNames = emptySet()

        val loadedEnabled = AudioSettings.load(enabledPrefs)
        assertFalse(UiSoundEffect.HEALTH_REDUCTION in loadedEnabled.mutedUiSoundEffects)
        assertTrue(loadedEnabled.damageAlertSoundOn)
        assertTrue(loadedEnabled.shouldPlayHealthReductionAlert(25f))
    }

    @Test
    fun worldEventChimesDoNotBlockHealthReductionWhileRapidHealthDropsDebounce() {
        val settings = AudioSettings(
            uiSoundsOn = true,
            worldEventSoundsOn = true,
            mutedUiSoundEffects = emptySet(),
        )
        for (worldEvent in listOf(
            UiSoundEffect.FRIEND_ONLINE,
            UiSoundEffect.FRIEND_OFFLINE,
            UiSoundEffect.TELEPORT,
        )) {
            var now = 0L
            val policy = UiSoundPolicy(clockMs = { now })

            assertTrue(
                "Expected $worldEvent to play at t=0ms",
                policy.shouldPlay(worldEvent, settings),
            )

            now = 100L
            assertTrue(
                "Expected HEALTH_REDUCTION at t=100ms not to be blocked by $worldEvent at t=0ms",
                policy.shouldPlay(UiSoundEffect.HEALTH_REDUCTION, settings, respectDoNotDisturb = false),
            )
            assertFalse(
                "Expected second HEALTH_REDUCTION at t=100ms to be debounced within 500ms window",
                policy.shouldPlay(UiSoundEffect.HEALTH_REDUCTION, settings, respectDoNotDisturb = false),
            )

            now = 600L
            assertTrue(
                "Expected HEALTH_REDUCTION at t=600ms to play after 500ms cooldown",
                policy.shouldPlay(UiSoundEffect.HEALTH_REDUCTION, settings, respectDoNotDisturb = false),
            )
        }
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
            @Suppress("UNCHECKED_CAST")
            return (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        }
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply {
                if (key != null) {
                    val _ = removals.add(key)
                }
            }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                for (k in removals) {
                    val _ = data.remove(k)
                }
                data.putAll(pending)
            }
        }
    }
}
