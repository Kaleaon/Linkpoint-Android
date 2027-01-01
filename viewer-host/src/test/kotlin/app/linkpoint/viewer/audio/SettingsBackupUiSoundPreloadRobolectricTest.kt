package app.linkpoint.viewer.audio

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerHostSettingsBackupController
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.friendPresenceSound
import app.linkpoint.viewer.data.radarAlertSound
import app.linkpoint.viewer.data.uiSoundMutedEventNames
import app.linkpoint.viewer.persistAudioSettingsToPrefs
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    /**
     * Seed [soundId] in the active grid's sound disk cache deterministically.
     *
     * `DiskByteCache.put` is write-behind and is dropped outright while disk
     * pressure is active (a state the background sweep requested by a grid
     * switch can set on a low-free-space CI runner), so a plain `put` does not
     * guarantee `SoundFetcher.request` sees the entry and creates a preload
     * entry when no ViewerAsset capability is available. Disable pressure /
     * auto-purge for this host and write synchronously, asserting the seed
     * actually landed before any preload assertion depends on it.
     */
    private fun seedSoundDiskCache(host: ViewerHost, soundId: UUID) {
        host.caches.setDiskSpacePolicy(
            DiskSpacePolicy(minFreeDiskBytes = 0L, maxAssetAgeMs = 0L, autoPurgeEnabled = false),
        )
        assertTrue(
            "Expected synchronous seed of sound_$soundId in the active grid disk cache",
            host.caches.sounds.putImmediate("sound_$soundId", byteArrayOf(0x4F, 0x67, 0x67, 0x53)),
        )
        assertTrue(host.caches.sounds.contains("sound_$soundId"))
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
        seedSoundDiskCache(host, restoredSoundId)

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

    @Test
    fun reloadPreferencesFromStoreMigratesLegacyGlobalCustomUiSoundUuidsAndPreloadsActiveGrid() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(
            "settings_backup_legacy_ui_sound_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        prefs.activeGridCacheKey = agniScope
        val host = ViewerHost(app, prefs).also { createdHosts += it }

        val legacySoundId = UUID.fromString("22345678-1234-4123-8123-123456789abc")
        seedSoundDiskCache(host, legacySoundId)

        // Simulate restoring a legacy backup that populated the legacy global key.
        val _ = sp.edit()
            .putString("ui_sound_custom_uuids", "${UiSoundEffect.MONEY_INCREASE.name}=$legacySoundId")
            .commit()

        ViewerHostSettingsBackupController(host).reloadPreferencesFromStore()

        assertEquals(
            legacySoundId,
            host.audioSettings.value.customSoundUuidFor(UiSoundEffect.MONEY_INCREASE),
        )
        assertFalse(sp.contains("ui_sound_custom_uuids"))
        assertTrue(sp.contains("${Prefs.KEY_UI_SOUND_CUSTOM_UUIDS_V2_PREFIX}$agniScope"))

        val _ = host.caches.sounds.remove("sound_$legacySoundId")
        runBlocking {
            val _ = host.sounds.fetch(legacySoundId)
        }
        assertTrue(
            "Expected reloadPreferencesFromStore() to preload migrated legacy custom sound UUID",
            host.sounds.isReady(legacySoundId) || host.sounds.failure(legacySoundId) != null,
        )
    }

    @Test
    fun switchActiveGridCacheIsolatesCustomUiSoundUuidsPreservesGlobalAudioAndPreventsCrossGridPreload() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(
            "grid_switch_ui_sound_scope_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs).also { createdHosts += it }

        val agniSoundId = UUID.fromString("32345678-1234-4123-8123-123456789abc")
        val osgridSoundId = UUID.fromString("42345678-1234-4123-8123-123456789abc")

        // Configure global audio toggles/volumes and an Agni-only custom sound UUID.
        host.setAudio {
            it.copy(
                masterVolume = 0.42f,
                uiSoundsVolume = 0.55f,
                chatSoundsOn = false,
            ).withCustomSoundUuid(UiSoundEffect.IM_RECEIVED, agniSoundId)
        }
        assertEquals(agniSoundId, host.audioSettings.value.customSoundUuidFor(UiSoundEffect.IM_RECEIVED))

        // Switch to OSgrid: Agni custom sound UUIDs must clear while global audio settings persist.
        runBlocking {
            withTimeout(10_000L) {
                host.switchActiveGridCache(Grid.OSGRID)
            }
        }
        assertTrue(host.audioSettings.value.customUiSoundUuids.isEmpty())
        assertEquals(0.42f, host.audioSettings.value.masterVolume, 0.0001f)
        assertEquals(0.55f, host.audioSettings.value.uiSoundsVolume, 0.0001f)
        assertFalse(host.audioSettings.value.chatSoundsOn)

        // Configure an OSgrid-only custom sound UUID, seed both UUIDs in OSgrid's disk cache, and preload.
        host.setAudio { it.withCustomSoundUuid(UiSoundEffect.MONEY_INCREASE, osgridSoundId) }
        seedSoundDiskCache(host, agniSoundId)
        seedSoundDiskCache(host, osgridSoundId)
        host.sounds.clear()

        var requested = host.uiSounds.preloadConfiguredSounds()
        if (osgridSoundId !in requested) {
            // An async cache sweep from the grid switch may have purged the
            // seed after its contains() assert, so the preload recorded no
            // entry. Re-seed once (contains asserted immediately before the
            // preload) and preload again.
            seedSoundDiskCache(host, osgridSoundId)
            requested = host.uiSounds.preloadConfiguredSounds()
        }
        assertTrue(
            "Expected OSgrid preload to synchronously request OSgrid custom sound UUID, requested=$requested",
            osgridSoundId in requested,
        )
        assertFalse(
            "Expected OSgrid preload never to request Agni-only custom sound UUID, requested=$requested",
            agniSoundId in requested,
        )

        // Remove disk cache entries before joining so only UUIDs requested by preloadConfiguredSounds() settle.
        val _ = host.caches.sounds.remove("sound_$agniSoundId")
        val _ = host.caches.sounds.remove("sound_$osgridSoundId")
        runBlocking {
            val _ = host.sounds.fetch(osgridSoundId)
        }
        assertTrue(
            "Expected OSgrid preload to request OSgrid custom sound UUID",
            host.sounds.isReady(osgridSoundId) || host.sounds.failure(osgridSoundId) != null,
        )
        assertFalse(
            "Expected OSgrid preload never to request Agni-only custom sound UUID",
            host.sounds.isReady(agniSoundId) || host.sounds.failure(agniSoundId) != null,
        )

        // Switching back to Agni restores Agni's custom sound map without leaking OSgrid's UUID.
        runBlocking {
            withTimeout(10_000L) {
                host.switchActiveGridCache(Grid.AGNI)
            }
        }
        assertEquals(agniSoundId, host.audioSettings.value.customSoundUuidFor(UiSoundEffect.IM_RECEIVED))
        assertNull(host.audioSettings.value.customSoundUuidFor(UiSoundEffect.MONEY_INCREASE))
        assertEquals(0.42f, host.audioSettings.value.masterVolume, 0.0001f)
    }
}
