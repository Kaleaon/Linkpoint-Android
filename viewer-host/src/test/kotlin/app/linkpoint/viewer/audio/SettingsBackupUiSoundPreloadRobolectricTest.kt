package app.linkpoint.viewer.audio

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerHostSettingsBackupController
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.friendPresenceSound
import app.linkpoint.viewer.data.radarAlertSound
import app.linkpoint.viewer.data.uiSoundMutedEventNames
import app.linkpoint.viewer.persistAudioSettingsToPrefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class SettingsBackupUiSoundPreloadRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    @Test
    fun reloadPreferencesFromStorePreloadsRestoredCustomSlSoundUuids() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(
            "settings_backup_ui_sound_preload_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs).also { createdHosts += it }

        val restoredSoundId = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        // Seed disk cache with an entry so SoundFetcher.request() attempts to load it
        // even without an active region ViewerAsset capability.
        host.caches.sounds.put("sound_$restoredSoundId", byteArrayOf(0x4F, 0x67, 0x67, 0x53))

        // Simulate backup restore mutating SharedPreferences directly before reloadPreferencesFromStore().
        val restoredAudio = AudioSettings().withCustomSoundUuid(UiSoundEffect.MONEY_INCREASE, restoredSoundId)
        persistAudioSettingsToPrefs(prefs, restoredAudio)

        assertFalse(host.sounds.isReady(restoredSoundId))
        assertNull(host.sounds.failure(restoredSoundId))

        ViewerHostSettingsBackupController(host).reloadPreferencesFromStore()

        assertEquals(
            restoredSoundId,
            host.audioSettings.value.customSoundUuidFor(UiSoundEffect.MONEY_INCREASE),
        )
        // preloadConfiguredSounds() synchronously created the SoundFetcher entry during
        // reloadPreferencesFromStore(); remove the seeded disk-cache entry so the fetch()
        // below can only join that preload entry (a fetch-created entry would find no
        // capability and no cache, settle nothing, and fail the assertion), then join the
        // in-flight preload until it records a ready Sound or a parse failure.
        val _ = host.caches.sounds.remove("sound_$restoredSoundId")
        runBlocking {
            val _ = host.sounds.fetch(restoredSoundId)
        }
        assertTrue(
            "Expected reloadPreferencesFromStore() to trigger SoundFetcher preload for restored custom UUID",
            host.sounds.isReady(restoredSoundId) || host.sounds.failure(restoredSoundId) != null,
        )
    }

    @Test
    fun reloadPreferencesFromStoreMigratesLegacyRadarAndFriendPresenceSoundFlags() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(
            "settings_backup_legacy_chimes_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs).also { createdHosts += it }

        // Simulate restoring a legacy backup with radarAlertSound=false & friendPresenceSound=false
        // and no RADAR_ALERT/FRIEND_ONLINE/FRIEND_OFFLINE entries in uiSoundMutedEventNames.
        prefs.radarAlertSound = false
        prefs.friendPresenceSound = false
        prefs.uiSoundMutedEventNames = emptySet()

        ViewerHostSettingsBackupController(host).reloadPreferencesFromStore()

        val restored = host.audioSettings.value
        assertTrue(UiSoundEffect.RADAR_ALERT in restored.mutedUiSoundEffects)
        assertTrue(UiSoundEffect.FRIEND_ONLINE in restored.mutedUiSoundEffects)
        assertTrue(UiSoundEffect.FRIEND_OFFLINE in restored.mutedUiSoundEffects)
        assertFalse(UiSoundEffect.ALERT in restored.mutedUiSoundEffects)
        assertFalse(host.radarAlertSound.value)
        assertFalse(host.friendPresenceSound.value)

        // Mutating via host setters keeps AudioSettings, StateFlows, and legacy Prefs keys in sync.
        host.setRadarAlertSound(true)
        assertFalse(UiSoundEffect.RADAR_ALERT in host.audioSettings.value.mutedUiSoundEffects)
        assertTrue(host.radarAlertSound.value)
        assertTrue(prefs.radarAlertSound)

        host.setFriendPresenceSound(true)
        assertFalse(UiSoundEffect.FRIEND_ONLINE in host.audioSettings.value.mutedUiSoundEffects)
        assertFalse(UiSoundEffect.FRIEND_OFFLINE in host.audioSettings.value.mutedUiSoundEffects)
        assertTrue(host.friendPresenceSound.value)
        assertTrue(prefs.friendPresenceSound)
    }
}
