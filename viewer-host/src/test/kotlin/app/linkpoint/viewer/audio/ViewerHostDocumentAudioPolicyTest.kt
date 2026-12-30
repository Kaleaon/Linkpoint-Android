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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class ViewerHostDocumentAudioPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun sampleDocument(id: String = "doc-1") = DocumentAudioDocument(
        id = id,
        title = "Welcome Notecard",
        sourceKind = DocumentAudioSourceKind.NOTECARD,
        rawText = "First paragraph of the notecard.\n\nSecond paragraph of the notecard.",
    )

    private fun countNoisyReceivers(app: Application): Int = Shadows.shadowOf(app).registeredReceivers.count { wrapper ->
        wrapper.intentFilter?.hasAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY) == true
    }

    @Test
    fun actionAudioBecomingNoisyPausesDocumentPlaybackWhenSpokenReadoutDisabled() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("viewer_host_doc_audio_noisy_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val baselineNoisyReceivers = countNoisyReceivers(app)
        val host = ViewerHost(app, Prefs(sp))
        try {
            assertFalse(host.audioSettings.value.spokenReadoutEnabled)
            assertFalse(host.documentAudioReader.state.value.isPlaying)
            assertFalse(host.spokenReadoutOutputListenersRegistered.value)
            assertEquals(baselineNoisyReceivers, countNoisyReceivers(app))

            val _ = host.systemAudioPolicyGate.policyState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate warms cache",
            ) { it.isCacheWarm }

            host.documentAudioReader.playDocument(sampleDocument())
            val _ = host.documentAudioReader.state.awaitState(
                timeoutMs = 3_000L,
                what = "document audio reader starts playing",
            ) { it.isPlaying }
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners register while document is playing",
            ) { it }
            assertEquals(baselineNoisyReceivers + 1, countNoisyReceivers(app))

            app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val pausedState = host.documentAudioReader.state.awaitState(
                timeoutMs = 3_000L,
                what = "document audio reader pauses on ACTION_AUDIO_BECOMING_NOISY",
            ) { it.isPaused }
            assertFalse(pausedState.isPlaying)
            assertTrue(pausedState.isPaused)

            // Listener must be cleaned up after playback pauses when spokenReadoutEnabled is false.
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners unregister after noisy pause",
            ) { !it }
            assertEquals(baselineNoisyReceivers, countNoisyReceivers(app))
        } finally {
            host.close()
        }
    }

    @Test
    fun systemAudioPolicyGateStaysObservingDuringBackgroundDocumentPlayback() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("viewer_host_doc_audio_policy_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))
        try {
            // Ensure live spoken readout, DND presence sync, and commute briefing are all off.
            assertFalse(host.audioSettings.value.spokenReadoutEnabled)
            assertFalse(host.syncAndroidDndToBusy.value)
            assertFalse(host.commuteBriefingController.state.value.isActive)
            assertFalse(host.documentAudioReader.state.value.isPlaying)

            // Start in foreground so policy gate is observing and warm, then start explicit document playback.
            host.lifecycleTracker.onActivityStarted()
            assertTrue(host.uiAudioSurfaceActive.value)
            val _ = host.systemAudioPolicyGate.policyState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate warms cache in foreground",
            ) { it.isCacheWarm }

            host.documentAudioReader.playDocument(sampleDocument("doc-bg"))
            val _ = host.documentAudioReader.state.awaitState(
                timeoutMs = 3_000L,
                what = "document audio reader starts playing",
            ) { it.isPlaying }

            // Moving to background while document playback is active must keep OS policy observation active.
            host.lifecycleTracker.onActivityStopped()
            assertFalse(host.uiAudioSurfaceActive.value)
            assertTrue(host.systemAudioPolicyGate.isObserving)

            // Pausing document playback in background must stop observing (isPlaying is false even though isActive is true).
            host.documentAudioReader.pause()
            val _ = host.documentAudioReader.state.awaitState(
                timeoutMs = 3_000L,
                what = "document audio reader pauses",
            ) { it.isPaused }
            assertTrue(host.documentAudioReader.state.value.isActive)
            val _ = host.systemAudioPolicyGate.isObservingState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate stops observing after document pause in background",
            ) { !it }
            assertFalse(host.systemAudioPolicyGate.isObserving)

            // Returning to foreground, resuming playback, and backgrounding again retains policy observation until stop().
            host.lifecycleTracker.onActivityStarted()
            val _ = host.systemAudioPolicyGate.policyState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate warms cache after returning to foreground",
            ) { it.isCacheWarm }
            host.documentAudioReader.resume()
            val _ = host.documentAudioReader.state.awaitState(
                timeoutMs = 3_000L,
                what = "document audio reader resumes",
            ) { it.isPlaying }

            host.lifecycleTracker.onActivityStopped()
            assertFalse(host.uiAudioSurfaceActive.value)
            assertTrue(host.systemAudioPolicyGate.isObserving)

            host.documentAudioReader.stop()
            val _ = host.documentAudioReader.state.awaitState(
                timeoutMs = 3_000L,
                what = "document audio reader stops",
            ) { !it.isActive }
            val _ = host.systemAudioPolicyGate.isObservingState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate stops observing after document stop in background",
            ) { !it }
            assertFalse(host.systemAudioPolicyGate.isObserving)
        } finally {
            host.close()
        }
    }

    @Test
    fun outputListenersCleanUpAfterPauseAndStopUnlessSpokenReadoutEnabled() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("viewer_host_doc_audio_cleanup_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val baselineNoisyReceivers = countNoisyReceivers(app)
        val host = ViewerHost(app, Prefs(sp))
        try {
            assertFalse(host.audioSettings.value.spokenReadoutEnabled)
            assertFalse(host.spokenReadoutOutputListenersRegistered.value)
            assertEquals(baselineNoisyReceivers, countNoisyReceivers(app))

            // Keep UI surface active so policy cache stays warm across pause/resume transitions.
            host.lifecycleTracker.onActivityStarted()
            val _ = host.systemAudioPolicyGate.policyState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate warms cache in foreground",
            ) { it.isCacheWarm }

            // Play -> Pause cleans up listener.
            host.documentAudioReader.playDocument(sampleDocument("doc-cleanup"))
            val _ = host.documentAudioReader.state.awaitState(
                timeoutMs = 3_000L,
                what = "document audio reader starts playing",
            ) { it.isPlaying }
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners register on play",
            ) { it }
            assertEquals(baselineNoisyReceivers + 1, countNoisyReceivers(app))

            host.documentAudioReader.pause()
            val _ = host.documentAudioReader.state.awaitState(
                timeoutMs = 3_000L,
                what = "document audio reader pauses",
            ) { it.isPaused }
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners unregister on pause",
            ) { !it }
            assertEquals(baselineNoisyReceivers, countNoisyReceivers(app))

            // Resume -> Stop cleans up listener.
            host.documentAudioReader.resume()
            val _ = host.documentAudioReader.state.awaitState(
                timeoutMs = 3_000L,
                what = "document audio reader resumes",
            ) { it.isPlaying }
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners re-register on resume",
            ) { it }
            assertEquals(baselineNoisyReceivers + 1, countNoisyReceivers(app))

            host.documentAudioReader.stop()
            val _ = host.documentAudioReader.state.awaitState(
                timeoutMs = 3_000L,
                what = "document audio reader stops",
            ) { !it.isActive }
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners unregister on stop",
            ) { !it }
            assertEquals(baselineNoisyReceivers, countNoisyReceivers(app))

            // When spokenReadoutEnabled is true, stopping document playback keeps the listener registered.
            host.setAudio { it.copy(spokenReadoutEnabled = true) }
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners register when spokenReadoutEnabled is true",
            ) { it }
            assertEquals(baselineNoisyReceivers + 1, countNoisyReceivers(app))

            host.documentAudioReader.playDocument(sampleDocument("doc-cleanup-readout-on"))
            val _ = host.documentAudioReader.state.awaitState(
                timeoutMs = 3_000L,
                what = "document audio reader plays with spoken readout enabled",
            ) { it.isPlaying }
            assertTrue(host.spokenReadoutOutputListenersRegistered.value)
            assertEquals(baselineNoisyReceivers + 1, countNoisyReceivers(app))

            host.documentAudioReader.stop()
            val _ = host.documentAudioReader.state.awaitState(
                timeoutMs = 3_000L,
                what = "document audio reader stops with spoken readout enabled",
            ) { !it.isActive }
            assertTrue(host.spokenReadoutOutputListenersRegistered.value)
            assertEquals(baselineNoisyReceivers + 1, countNoisyReceivers(app))
        } finally {
            host.close()
        }
    }
}
