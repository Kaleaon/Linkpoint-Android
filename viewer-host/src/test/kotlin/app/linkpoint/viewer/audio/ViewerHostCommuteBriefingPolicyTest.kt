package app.linkpoint.viewer.audio

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.masterMuted
import app.linkpoint.viewer.data.spokenReadoutEnabled
import app.linkpoint.viewer.data.spokenReadoutHeadsetOnly
import app.linkpoint.viewer.data.syncAndroidDndToBusy
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class ViewerHostCommuteBriefingPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Before
    fun setUp() {
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
    }

    private fun countNoisyReceivers(app: Application): Int = Shadows.shadowOf(app).registeredReceivers.count { wrapper ->
        wrapper.intentFilter?.hasAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY) == true
    }

    @Test
    fun systemAudioPolicyGateStaysObservingDuringActiveBackgroundBriefing() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("viewer_host_commute_briefing_policy_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))
        try {
            // Ensure UI surface, live spoken readout, and DND presence sync are all off.
            assertFalse(host.uiAudioSurfaceActive.value)
            assertFalse(host.audioSettings.value.spokenReadoutEnabled)
            assertFalse(host.syncAndroidDndToBusy.value)
            assertFalse(host.commuteBriefingController.state.value.isActive)

            // Transition foreground -> background with live readout & DND sync off so policy gate stops observing.
            host.lifecycleTracker.onActivityStarted()
            host.lifecycleTracker.onActivityStopped()
            assertFalse(host.uiAudioSurfaceActive.value)
            val _ = host.systemAudioPolicyGate.isObservingState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate stops observing in background",
            ) { !it }
            assertFalse(host.systemAudioPolicyGate.isObserving)
            assertFalse(host.systemAudioPolicyGate.policyState.value.isCacheWarm)

            // Start a background Spoken Briefing while 3D masterMuted is true, live readout is off,
            // and SystemAudioPolicyGate is cold.
            host.setAudio { it.copy(masterMuted = true) }
            assertTrue(host.audioSettings.value.masterMuted)
            assertTrue(host.commuteBriefingController.startOrResume())
            assertTrue(host.commuteBriefingController.state.value.isActive)
            assertTrue(host.commuteBriefingController.state.value.isPlaying)

            // Policy gate must start observing and warm its cache so the deferred briefing plays.
            val _ = host.systemAudioPolicyGate.isObservingState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate starts observing during background briefing",
            ) { it }
            assertTrue(host.systemAudioPolicyGate.isObserving)
            val _ = host.systemAudioPolicyGate.policyState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate warms cache for cold background briefing",
            ) { it.isCacheWarm }
            assertTrue(host.commuteBriefingController.state.value.isActive)
            assertTrue(host.commuteBriefingController.state.value.isPlaying)

            // Backgrounding again while briefing is active must keep observing.
            host.lifecycleTracker.onActivityStarted()
            host.lifecycleTracker.onActivityStopped()
            assertFalse(host.uiAudioSurfaceActive.value)
            assertTrue(host.systemAudioPolicyGate.isObserving)

            // Stopping the briefing while UI/live readout/DND sync are all false must stop observing.
            host.commuteBriefingController.stop()
            assertFalse(host.commuteBriefingController.state.value.isActive)
            val _ = host.systemAudioPolicyGate.isObservingState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate stops observing after briefing stops",
            ) { !it }
            assertFalse(host.systemAudioPolicyGate.isObserving)
        } finally {
            host.close()
        }
    }

    @Test
    fun activeBriefingRegistersOutputListenersAndPausesOnNoisyDisconnectWhenHeadsetOnlyIsFalse() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("viewer_host_commute_briefing_noisy_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val baselineNoisyReceivers = countNoisyReceivers(app)
        val host = ViewerHost(app, Prefs(sp))
        try {
            host.setAudio {
                it.copy(
                    spokenReadoutEnabled = false,
                    spokenReadoutHeadsetOnly = false,
                )
            }
            assertFalse(host.audioSettings.value.spokenReadoutEnabled)
            assertFalse(host.audioSettings.value.spokenReadoutHeadsetOnly)
            assertFalse(host.commuteBriefingController.state.value.isActive)
            assertFalse(host.spokenReadoutOutputListenersRegistered.value)
            assertEquals(baselineNoisyReceivers, countNoisyReceivers(app))

            // Background the app so policy gate is cold before starting the briefing.
            host.lifecycleTracker.onActivityStarted()
            host.lifecycleTracker.onActivityStopped()
            val _ = host.systemAudioPolicyGate.isObservingState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate stops observing in background",
            ) { !it }
            assertFalse(host.systemAudioPolicyGate.policyState.value.isCacheWarm)

            assertTrue(host.commuteBriefingController.startOrResume())
            assertTrue(host.commuteBriefingController.state.value.isActive)
            assertTrue(host.commuteBriefingController.state.value.isPlaying)

            val _ = host.systemAudioPolicyGate.policyState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate warms cache for active briefing",
            ) { it.isCacheWarm }
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners register while commute briefing is active",
            ) { it }
            assertEquals(baselineNoisyReceivers + 1, countNoisyReceivers(app))

            // Headset disconnect (ACTION_AUDIO_BECOMING_NOISY) must pause active briefing even when headsetOnly is false.
            app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val pausedState = host.commuteBriefingController.state.awaitState(
                timeoutMs = 3_000L,
                what = "commute briefing pauses on ACTION_AUDIO_BECOMING_NOISY",
            ) { it.isPaused }
            assertTrue(pausedState.isActive)
            assertFalse(pausedState.isPlaying)
            assertTrue(pausedState.isPaused)

            // Stopping the briefing unregisters the output listeners cleanly.
            host.commuteBriefingController.stop()
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners unregister when commute briefing stops",
            ) { !it }
            assertEquals(baselineNoisyReceivers, countNoisyReceivers(app))
        } finally {
            host.close()
        }
    }
}
