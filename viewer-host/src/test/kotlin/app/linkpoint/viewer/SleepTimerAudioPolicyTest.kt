package app.linkpoint.viewer

import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.SleepTimerController
import app.linkpoint.viewer.audio.SleepTimerFadeCurve
import app.linkpoint.viewer.audio.SleepTimerPostFadeAction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerAudioPolicyTest {

    @Test
    fun sleepTimerPostFadeActionRoundTripsThroughKey() {
        SleepTimerPostFadeAction.entries.forEach { action ->
            assertEquals(action, SleepTimerPostFadeAction.fromKey(action.key))
        }
        assertEquals(SleepTimerPostFadeAction.PAUSE_STREAM, SleepTimerPostFadeAction.fromKey("unknown_key"))
        assertEquals(SleepTimerPostFadeAction.PAUSE_STREAM, SleepTimerPostFadeAction.fromKey(null))
    }

    @Test
    fun audioSettingsEffectiveSleepTimerAccessorsClampToDocumentedBounds() {
        val low = AudioSettings(sleepTimerDefaultMinutes = -5, sleepTimerFadeSeconds = 2)
        assertEquals(AudioSettings.MIN_SLEEP_TIMER_MINUTES, low.effectiveSleepTimerDefaultMinutes)
        assertEquals(AudioSettings.MIN_SLEEP_TIMER_FADE_SECONDS, low.effectiveSleepTimerFadeSeconds)

        val high = AudioSettings(sleepTimerDefaultMinutes = 9999, sleepTimerFadeSeconds = 999)
        assertEquals(AudioSettings.MAX_SLEEP_TIMER_MINUTES, high.effectiveSleepTimerDefaultMinutes)
        assertEquals(AudioSettings.MAX_SLEEP_TIMER_FADE_SECONDS, high.effectiveSleepTimerFadeSeconds)
    }

    @Test
    fun sleepTimerControllerIntegratesFadeExtendCancelAndExpirationInViewerHostModule() = runTest(StandardTestDispatcher()) {
        val fired = mutableListOf<SleepTimerPostFadeAction>()
        val controller = SleepTimerController(
            scope = backgroundScope,
            onExpired = { fired += it },
            clockMs = { testScheduler.currentTime },
            normalTickMs = 1_000L,
            fadeTickMs = 250L,
        )

        controller.startDurationMs(
            durationMs = 30_000L,
            fadeMs = 10_000L,
            postFadeAction = SleepTimerPostFadeAction.PAUSE_AND_AWAY,
        )
        advanceTimeBy(25_000L)
        runCurrent()
        assertTrue(controller.state.value.isFading)
        assertEquals(SleepTimerFadeCurve.computeMultiplier(5_000L, 10_000L), controller.volumeMultiplier.value, 0.05f)

        // Extend +15m restores volume immediately
        assertTrue(controller.extend(15))
        assertFalse(controller.state.value.isFading)
        assertEquals(1f, controller.volumeMultiplier.value, 0.0001f)

        // Manual stop cancels without firing
        controller.onPlaybackManuallyStopped()
        assertFalse(controller.state.value.isActive)
        advanceTimeBy(20 * 60_000L)
        runCurrent()
        assertTrue(fired.isEmpty())

        // Fresh short timer expires cleanly
        controller.startDurationMs(
            durationMs = 10_000L,
            fadeMs = 5_000L,
            postFadeAction = SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT,
        )
        advanceTimeBy(11_000L)
        runCurrent()
        assertEquals(listOf(SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT), fired)
    }
}
