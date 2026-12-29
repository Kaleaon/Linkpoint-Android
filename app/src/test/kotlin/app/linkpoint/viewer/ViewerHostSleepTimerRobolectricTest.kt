package app.linkpoint.viewer

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioPlayer
import app.linkpoint.viewer.audio.SleepTimerPostFadeAction
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.sleepTimerDefaultMinutes
import app.linkpoint.viewer.data.sleepTimerFadeSeconds
import app.linkpoint.viewer.data.sleepTimerPostFadeAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ViewerHostSleepTimerRobolectricTest {

    @Test
    fun viewerHostSetAudioPersistsAndReloadsSleepTimerDefaultsWithClamping() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = context.host
        val originalAudio = host.audioSettings.value
        try {
            host.setAudio {
                it.copy(
                    sleepTimerDefaultMinutes = 45,
                    sleepTimerFadeSeconds = 60,
                    sleepTimerPostFadeAction = SleepTimerPostFadeAction.PAUSE_AND_AWAY,
                )
            }
            val prefs = Prefs(context)
            assertEquals(45, prefs.sleepTimerDefaultMinutes)
            assertEquals(60, prefs.sleepTimerFadeSeconds)
            assertEquals(SleepTimerPostFadeAction.PAUSE_AND_AWAY, prefs.sleepTimerPostFadeAction)

            val reloaded = AudioSettings.load(prefs)
            assertEquals(45, reloaded.sleepTimerDefaultMinutes)
            assertEquals(60, reloaded.sleepTimerFadeSeconds)
            assertEquals(SleepTimerPostFadeAction.PAUSE_AND_AWAY, reloaded.sleepTimerPostFadeAction)

            host.setAudio {
                it.copy(
                    sleepTimerDefaultMinutes = 0,
                    sleepTimerFadeSeconds = 999,
                    sleepTimerPostFadeAction = SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT,
                )
            }
            val reloadedClamped = AudioSettings.load(prefs)
            assertEquals(AudioSettings.MIN_SLEEP_TIMER_MINUTES, reloadedClamped.sleepTimerDefaultMinutes)
            assertEquals(AudioSettings.MAX_SLEEP_TIMER_FADE_SECONDS, reloadedClamped.sleepTimerFadeSeconds)
            assertEquals(SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT, reloadedClamped.sleepTimerPostFadeAction)
        } finally {
            host.setAudio { originalAudio }
        }
    }

    @Test
    fun parcelAudioPlayerStopForSleepTimerClearsContinuityWithoutTriggeringManualStopCallback() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sleepMultiplier = MutableStateFlow(1f)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var manualStopCalls = 0
        val player = ParcelAudioPlayer(
            context = context,
            session = context.host.session,
            prefs = Prefs(context),
            scope = scope,
            settings = MutableStateFlow(AudioSettings()),
            sleepTimerVolumeMultiplier = sleepMultiplier,
            onManualPlaybackStopped = { manualStopCalls++ },
        )

        try {
            player.pauseFromMediaControls()
            assertEquals(1, manualStopCalls)
            player.stopFromMediaControls()
            assertEquals(2, manualStopCalls)

            player.stopForSleepTimer()
            assertFalse(player.state.value.mediaContinuityActive)
            assertEquals(2, manualStopCalls)
        } finally {
            player.release()
            scope.cancel()
        }
    }

    @Test
    fun viewerHostPauseAndAwayLeavesPresenceConfigInactivityTimeoutsUnchanged() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = context.host
        try {
            val initialConfig: PresenceConfig = host.session.presenceConfig.value
            host.startSleepTimer(
                durationMinutes = 15,
                fadeSeconds = 30,
                postFadeAction = SleepTimerPostFadeAction.PAUSE_AND_AWAY,
            )
            assertTrue(host.sleepTimer.state.value.isActive)
            assertEquals(SleepTimerPostFadeAction.PAUSE_AND_AWAY, host.sleepTimer.state.value.postFadeAction)

            host.cancelSleepTimer()
            assertFalse(host.sleepTimer.state.value.isActive)
            assertEquals(initialConfig, host.session.presenceConfig.value)
            assertFalse(host.session.presenceConfig.value.status == PresenceStatus.AWAY)
        } finally {
            host.cancelSleepTimer()
        }
    }
}
