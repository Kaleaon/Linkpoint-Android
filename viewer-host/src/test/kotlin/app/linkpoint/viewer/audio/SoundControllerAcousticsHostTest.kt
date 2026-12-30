package app.linkpoint.viewer.audio

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.AcousticEnvironmentState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class SoundControllerAcousticsHostTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `SoundController resolveAcousticEnvironment returns DRY when muted or idle and scans scene when active channels play`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("sound_ctrl_acoustics_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)
        try {
            val listener = Vec3(128f, 128f, 25f)
            host.session.scene.putForTest(SimObject(localId = 1L, position = Vec3(128f, 128f, 29f), scale = Vec3(12f, 12f, 0.5f)))
            host.session.scene.putForTest(SimObject(localId = 2L, position = Vec3(134f, 128f, 26f), scale = Vec3(0.5f, 12f, 6f)))
            host.session.scene.putForTest(SimObject(localId = 3L, position = Vec3(122f, 128f, 26f), scale = Vec3(0.5f, 12f, 6f)))
            host.session.scene.putForTest(SimObject(localId = 4L, position = Vec3(128f, 134f, 26f), scale = Vec3(12f, 0.5f, 6f)))
            host.session.scene.putForTest(SimObject(localId = 5L, position = Vec3(128f, 122f, 26f), scale = Vec3(12f, 0.5f, 6f)))

            // 1. Zero active channels -> immediately DRY without scanning scene.
            val idleState = host.soundController.resolveAcousticEnvironment(
                listenerPosition = listener,
                waterHeight = 20f,
                nowMs = 1_000L,
                activeChannels = 0,
            )
            assertEquals(AcousticEnvironmentState.DRY, idleState)

            // 2. Muted sound (masterMuted or soundOn = false) with active channels -> immediately DRY.
            host.setAudio { it.copy(masterMuted = true) }
            val mutedState = host.soundController.resolveAcousticEnvironment(
                listenerPosition = listener,
                waterHeight = 20f,
                nowMs = 2_000L,
                activeChannels = 2,
            )
            assertEquals(AcousticEnvironmentState.DRY, mutedState)

            host.setAudio { it.copy(masterMuted = false, soundOn = false) }
            val soundOffState = host.soundController.resolveAcousticEnvironment(
                listenerPosition = listener,
                waterHeight = 20f,
                nowMs = 3_000L,
                activeChannels = 2,
            )
            assertEquals(AcousticEnvironmentState.DRY, soundOffState)

            // 3. Audible sound + active channels + acoustics enabled -> scans live scene via forEachObject.
            host.setAudio { it.copy(masterMuted = false, soundOn = true, environmentAcousticsEnabled = true) }
            val activeState = host.soundController.resolveAcousticEnvironment(
                listenerPosition = listener,
                waterHeight = 20f,
                nowMs = 4_000L,
                activeChannels = 1,
            )
            assertEquals(1f, activeState.indoorEnclosureFactor, 1e-4f)
            assertTrue("Room size should reflect ~12m span", activeState.roomSizeMeters in 8f..16f)
        } finally {
            host.close()
        }
    }

    @Test
    fun `SoundController syncs SoundScene maxChannels with maxBinauralSources on init and runtime updates`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("sound_ctrl_caps_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.CONSTRAINED)
        val host = ViewerHost(app, prefs)
        try {
            assertEquals(
                "CONSTRAINED tier should initialize SoundScene.maxChannels to 8",
                DeviceTierDefaults.CONSTRAINED.maxBinauralAudioSources,
                host.soundController.maxSceneChannels,
            )
            assertEquals(
                DeviceTierDefaults.CONSTRAINED.maxBinauralAudioSources,
                host.soundController.maxBinauralSources,
            )

            host.soundController.updateMaxBinauralSources(6)
            assertEquals(6, host.soundController.maxSceneChannels)
            assertEquals(6, host.soundController.maxBinauralSources)

            host.soundController.updateMaxBinauralSources(12)
            assertEquals(12, host.soundController.maxSceneChannels)
            assertEquals(12, host.soundController.maxBinauralSources)
        } finally {
            host.close()
        }
    }
}
