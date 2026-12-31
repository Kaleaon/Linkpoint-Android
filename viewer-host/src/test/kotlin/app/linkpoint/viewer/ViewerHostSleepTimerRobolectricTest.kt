package app.linkpoint.viewer

import android.app.Application

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.ReconnectAttemptResult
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class ViewerHostSleepTimerRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun viewerHostSetAudioPersistsAndReloadsSleepTimerDefaultsWithClamping() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(context)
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
            host.close()
        }
    }

    @Test
    fun parcelAudioPlayerStopForSleepTimerClearsContinuityWithoutTriggeringManualStopCallback() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(context)
        val playerScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
        val sleepMultiplier = MutableStateFlow(1f)
        var manualStopCalls = 0
        val player = ParcelAudioPlayer(
            context = context,
            session = host.session,
            prefs = host.prefs,
            scope = playerScope,
            settings = host.audioSettings,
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
            playerScope.cancel()
            host.close()
        }
    }

    @Test
    fun viewerHostPauseAndAwayLeavesPresenceConfigInactivityTimeoutsUnchanged() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(context)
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
            host.close()
        }
    }

    @Test
    fun pauseAndDisconnectExpiryCancelsActiveAutoReconnectWhileDisconnected() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(context)
        try {
            assertEquals(ConnectionState.DISCONNECTED, host.session.state.value)
            setUserWantsConnected(host, true)
            val controller = autoReconnectController(host)
            val reconnectAttempts = AtomicInteger(0)
            val started = controller.start(
                shouldContinue = { getUserWantsConnected(host) },
                attemptReconnect = {
                    reconnectAttempts.incrementAndGet()
                    ReconnectAttemptResult.RETRY
                },
            )
            assertTrue("Expected autoReconnectController to start", started)
            runBlocking {
                withTimeout(5_000L) {
                    val _ = host.autoReconnectState.first { it.isActive }
                }
            }
            assertTrue(controller.isActive)

            invokeHandleSleepTimerExpired(host, SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT)

            assertFalse("userWantsConnected must be cleared on PAUSE_AND_DISCONNECT expiry", getUserWantsConnected(host))
            assertEquals(
                "AutoReconnectController must transition to Idle on PAUSE_AND_DISCONNECT expiry",
                AutoReconnectState.Idle,
                host.autoReconnectState.value,
            )
            assertFalse("AutoReconnectController must no longer be active", controller.isActive)
            val attemptsAfterExpiry = reconnectAttempts.get()
            runBlocking {
                kotlinx.coroutines.delay(150L)
            }
            assertEquals(
                "No further auto-reconnect attempts may run after PAUSE_AND_DISCONNECT expiry",
                attemptsAfterExpiry,
                reconnectAttempts.get(),
            )
        } finally {
            host.close()
        }
    }

    private fun autoReconnectController(host: ViewerHost): AutoReconnectController {
        val field = ViewerHost::class.java.getDeclaredField("autoReconnectController")
        field.isAccessible = true
        return field.get(host) as AutoReconnectController
    }

    private fun getUserWantsConnected(host: ViewerHost): Boolean {
        val getter = ViewerHost::class.java.declaredMethods.first {
            it.name.startsWith("getUserWantsConnected") && it.parameterCount == 0
        }.apply { isAccessible = true }
        return getter.invoke(host) as Boolean
    }

    private fun setUserWantsConnected(host: ViewerHost, value: Boolean) {
        val setter = ViewerHost::class.java.declaredMethods.first {
            it.name.startsWith("setUserWantsConnected") && it.parameterCount == 1
        }.apply { isAccessible = true }
        val _ = setter.invoke(host, value)
    }

    private fun invokeHandleSleepTimerExpired(host: ViewerHost, action: SleepTimerPostFadeAction) {
        val domainField = ViewerHost::class.java.getDeclaredField("audioVoiceDomain")
        domainField.isAccessible = true
        val domain = domainField.get(host)!!
        val method = domain.javaClass.declaredMethods.first {
            it.name.startsWith("handleSleepTimerExpired") &&
                it.parameterTypes.contentEquals(arrayOf(SleepTimerPostFadeAction::class.java))
        }.apply { isAccessible = true }
        val _ = method.invoke(domain, action)
    }
}
