package app.linkpoint.viewer.audio

import android.content.SharedPreferences
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.viewer.AlertEventClassifier
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.friendPresenceSound
import app.linkpoint.viewer.data.radarAlertSound
import app.linkpoint.viewer.data.uiSoundMutedEventNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class FriendAndRadarChimeAudioSettingsTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun radarAlertEffectUsesWorldEventsRadarChannelAndCooldownAndSynthesizesAudio() {
        assertEquals(UiSoundCategory.WORLD_EVENTS, UiSoundEffect.RADAR_ALERT.category)
        assertEquals(
            BackgroundNotificationChannel.RADAR_ALERTS,
            LocalUiSoundSynthesizer.notificationChannelFor(UiSoundEffect.RADAR_ALERT),
        )
        assertEquals(
            UiSoundCooldownBucket.RADAR_ALERT,
            UiSoundCooldownBucket.defaultFor(UiSoundEffect.RADAR_ALERT),
        )
        val pcm = LocalUiSounds.synthesize(UiSoundEffect.RADAR_ALERT)
        assertTrue("Expected non-empty synthesized PCM for RADAR_ALERT", pcm.isNotEmpty())
        assertTrue("Expected non-zero peak amplitude for RADAR_ALERT", pcm.any { it != 0.toShort() })
    }

    @Test
    fun mutingRadarAlertLeavesGeneralAlertEnabledForCriticalWorldEvents() {
        val radarMuted = AudioSettings().withEffectMuted(UiSoundEffect.RADAR_ALERT, true)
        assertFalse(radarMuted.radarAlertSoundOn)
        assertFalse(radarMuted.isEffectEnabled(UiSoundEffect.RADAR_ALERT))
        assertTrue(radarMuted.isEffectEnabled(UiSoundEffect.ALERT))

        val radarEvent = RadarPresenceEvent(
            avatarId = UUID.randomUUID(),
            displayName = "Alice",
            zone = RadarPresenceZone.CHAT_RANGE,
            transition = RadarPresenceTransition.ENTER,
            distanceMeters = 10.0,
            timestampMs = 1_000L,
        )
        val radarClassification = AlertEventClassifier.classifyRadarPresence(radarEvent)
        assertEquals(UiSoundEffect.RADAR_ALERT, radarClassification.soundEffect)

        val lureClassification = AlertEventClassifier.classifyOffer(
            PendingOffer.Lure(
                id = UUID.randomUUID(),
                fromName = "Bob",
                text = "Come visit",
                fromAgentId = UUID.randomUUID(),
            ),
        )
        assertEquals(UiSoundEffect.ALERT, lureClassification.soundEffect)

        val dialogClassification = AlertEventClassifier.classifyDialog(
            ScriptDialog(
                objectId = UUID.randomUUID(),
                objectName = "Vendor",
                ownerName = "Owner",
                message = "Choose",
                channel = 1,
                imageId = UUID.randomUUID(),
                buttons = listOf("OK"),
            ),
        )
        assertEquals(UiSoundEffect.ALERT, dialogClassification.soundEffect)

        val permClassification = AlertEventClassifier.classifyScriptPermission(
            ScriptPermissionPrompt(
                taskId = UUID.randomUUID(),
                itemId = UUID.randomUUID(),
                objectName = "HUD",
                objectOwner = "Owner",
                questions = 0x10,
            ),
        )
        assertEquals(UiSoundEffect.ALERT, permClassification.soundEffect)

        val mcpClassification = AlertEventClassifier.classifyMcpApproval(
            McpPendingApproval(
                id = "req-1",
                clientName = "client",
                toolName = "say_chat",
                toolTitle = "Say Chat",
                category = McpToolCategory.entries.first(),
                argumentsSummary = "Say hello",
                createdAtMs = 1_000L,
                expiresAtMs = 60_000L,
                canApproveForSession = true,
            ),
        )
        assertEquals(UiSoundEffect.ALERT, mcpClassification.soundEffect)

        val policy = UiSoundPolicy(clockMs = { 0L })
        assertFalse(policy.shouldPlay(radarClassification.soundEffect, radarMuted))
        assertTrue(policy.shouldPlay(lureClassification.soundEffect, radarMuted))
    }

    @Test
    fun friendPresenceSoundOnIsTrueWhenEitherOnlineOrOfflineEffectIsUnmuted() {
        val bothEnabled = AudioSettings()
        assertTrue(bothEnabled.friendPresenceSoundOn)

        val onlyOfflineEnabled = bothEnabled.withEffectMuted(UiSoundEffect.FRIEND_ONLINE, true)
        assertTrue(onlyOfflineEnabled.friendPresenceSoundOn)

        val onlyOnlineEnabled = bothEnabled.withEffectMuted(UiSoundEffect.FRIEND_OFFLINE, true)
        assertTrue(onlyOnlineEnabled.friendPresenceSoundOn)

        val bothMuted = onlyOfflineEnabled.withEffectMuted(UiSoundEffect.FRIEND_OFFLINE, true)
        assertFalse(bothMuted.friendPresenceSoundOn)
    }

    @Test
    fun audioSettingsLoadMigratesLegacyRadarAndFriendPresenceFlags() {
        val legacyMutedPrefs = Prefs(InMemorySharedPreferences())
        legacyMutedPrefs.radarAlertSound = false
        legacyMutedPrefs.friendPresenceSound = false
        legacyMutedPrefs.uiSoundMutedEventNames = emptySet()

        val migrated = AudioSettings.load(legacyMutedPrefs)
        assertTrue(UiSoundEffect.RADAR_ALERT in migrated.mutedUiSoundEffects)
        assertTrue(UiSoundEffect.FRIEND_ONLINE in migrated.mutedUiSoundEffects)
        assertTrue(UiSoundEffect.FRIEND_OFFLINE in migrated.mutedUiSoundEffects)
        assertFalse(UiSoundEffect.ALERT in migrated.mutedUiSoundEffects)
        assertFalse(migrated.radarAlertSoundOn)
        assertFalse(migrated.friendPresenceSoundOn)

        val defaultPrefs = Prefs(InMemorySharedPreferences())
        val loadedDefault = AudioSettings.load(defaultPrefs)
        assertTrue(loadedDefault.radarAlertSoundOn)
        assertTrue(loadedDefault.friendPresenceSoundOn)
        assertFalse(UiSoundEffect.RADAR_ALERT in loadedDefault.mutedUiSoundEffects)
        assertFalse(UiSoundEffect.FRIEND_ONLINE in loadedDefault.mutedUiSoundEffects)
        assertFalse(UiSoundEffect.FRIEND_OFFLINE in loadedDefault.mutedUiSoundEffects)
    }

    @Test
    fun uiSoundRowEffectiveStateResolvesRadarAlertSuppressionAndCustomUuidOverride() {
        val baseSettings = AudioSettings(uiSoundsOn = true, worldEventSoundsOn = true)
        val silentRadarTone = mapOf(
            BackgroundNotificationChannel.RADAR_ALERTS to Prefs.NOTIFICATION_TONE_SILENT,
        )

        val silentState = UiSoundRowEffectiveState.resolve(
            effect = UiSoundEffect.RADAR_ALERT,
            settings = baseSettings,
            notificationToneUris = silentRadarTone,
        )
        assertEquals(UiSoundEffectiveSource.SILENT_NOTIFICATION_TONE, silentState.source)
        assertFalse(silentState.canPlayForeground)
        assertFalse(silentState.canPreview)

        val customUuid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        val customUuidState = UiSoundRowEffectiveState.resolve(
            effect = UiSoundEffect.RADAR_ALERT,
            settings = baseSettings.withCustomSoundUuid(UiSoundEffect.RADAR_ALERT, customUuid),
            notificationToneUris = silentRadarTone,
        )
        assertEquals(UiSoundEffectiveSource.CUSTOM_SL_SOUND, customUuidState.source)
        assertTrue(customUuidState.canPlayForeground)
        assertTrue(customUuidState.canPreview)

        val categoryMutedState = UiSoundRowEffectiveState.resolve(
            effect = UiSoundEffect.RADAR_ALERT,
            settings = baseSettings.copy(worldEventSoundsOn = false),
            notificationToneUris = emptyMap(),
        )
        assertEquals(UiSoundEffectiveSource.PARENT_MUTED, categoryMutedState.source)
        assertFalse(categoryMutedState.canPlayForeground)
        assertFalse(categoryMutedState.canPreview)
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
