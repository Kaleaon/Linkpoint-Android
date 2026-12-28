package app.linkpoint.viewer.audio

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.masterMuted
import app.linkpoint.viewer.data.spokenReadoutEnabled
import app.linkpoint.viewer.data.syncAndroidDndToBusy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ViewerHostCommuteBriefingPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

            // Start a background Spoken Briefing while 3D masterMuted is true and live readout is off.
            host.setAudio { it.copy(masterMuted = true) }
            assertTrue(host.audioSettings.value.masterMuted)
            assertTrue(host.commuteBriefingController.startOrResume())
            assertTrue(host.commuteBriefingController.state.value.isActive)

            // Reactive collector must start observing OS audio policy while briefing is active.
            val _ = host.systemAudioPolicyGate.isObservingState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate starts observing during background briefing",
            ) { it }
            assertTrue(host.systemAudioPolicyGate.isObserving)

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
}
