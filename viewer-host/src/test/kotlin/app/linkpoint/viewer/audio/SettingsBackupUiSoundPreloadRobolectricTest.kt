package app.linkpoint.viewer.audio

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerHostSettingsBackupController
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.persistAudioSettingsToPrefs
import kotlinx.coroutines.delay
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
        // Wait for the SoundFetcher coroutine launched by preloadConfiguredSounds()
        // to read the seeded disk-cache entry and record either a ready Sound or a parse failure.
        runBlocking {
            withTimeout(5_000L) {
                while (!host.sounds.isReady(restoredSoundId) && host.sounds.failure(restoredSoundId) == null) {
                    delay(10L)
                }
            }
        }
        assertTrue(
            "Expected reloadPreferencesFromStore() to trigger SoundFetcher preload for restored custom UUID",
            host.sounds.isReady(restoredSoundId) || host.sounds.failure(restoredSoundId) != null,
        )
    }
}
