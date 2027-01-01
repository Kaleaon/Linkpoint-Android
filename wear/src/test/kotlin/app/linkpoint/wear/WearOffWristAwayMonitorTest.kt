package app.linkpoint.wear

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearGestureItem
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearLocalChatMessage
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.data.WearOffWristAwayController
import app.linkpoint.wear.data.WearPresenceStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WearOffWristAwayMonitorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WearPresenceStore.resetForTesting()
    }

    @After
    fun tearDown() {
        WearPresenceStore.resetForTesting()
    }

    @Test
    fun `off-wrist controller debounces away transition and restores online on re-wear`() {
        var scheduledDelayMs: Long? = null
        var scheduledTask: (() -> Unit)? = null
        var cancelledCount = 0
        val dispatchedCommands = mutableListOf<WearCommand.SetPresence>()

        val controller = WearOffWristAwayController(
            debounceMs = 10_000L,
            scheduleDebounce = { delayMs, task ->
                scheduledDelayMs = delayMs
                scheduledTask = task
                {
                    cancelledCount++
                    scheduledTask = null
                }
            },
            onSendPresenceCommand = { cmd ->
                dispatchedCommands += cmd
            },
        )

        // Disabled by default: off-wrist event does nothing.
        controller.onBodyStateChanged(isOnBody = false)
        assertTrue(dispatchedCommands.isEmpty())
        assertEquals(null, scheduledDelayMs)

        // Enable opt-in monitor while connected and ONLINE.
        controller.updatePolicy(
            enabled = true,
            sessionConnected = true,
            presenceStatus = PresenceStatus.ONLINE,
        )

        // Off-wrist schedules a 10s debounced Away transition.
        controller.onBodyStateChanged(isOnBody = false)
        assertEquals(10_000L, scheduledDelayMs)
        assertTrue(dispatchedCommands.isEmpty())

        // Re-wearing before debounce fires cancels the pending transition without sending Away.
        controller.onBodyStateChanged(isOnBody = true)
        assertEquals(1, cancelledCount)
        assertTrue(dispatchedCommands.isEmpty())

        // Off-wrist again and let debounce expire -> sends PresenceStatus.AWAY.
        controller.onBodyStateChanged(isOnBody = false)
        scheduledTask!!.invoke()
        assertEquals(listOf(WearCommand.SetPresence(PresenceStatus.AWAY)), dispatchedCommands)

        // Re-wearing after auto-Away restores PresenceStatus.ONLINE.
        controller.onBodyStateChanged(isOnBody = true)
        assertEquals(
            listOf(
                WearCommand.SetPresence(PresenceStatus.AWAY),
                WearCommand.SetPresence(PresenceStatus.ONLINE),
            ),
            dispatchedCommands,
        )

        // Disconnected session cancels pending transition and does not emit Away.
        controller.onBodyStateChanged(isOnBody = false)
        controller.updatePolicy(
            enabled = true,
            sessionConnected = false,
            presenceStatus = PresenceStatus.ONLINE,
        )
        assertEquals(2, cancelledCount)
        assertEquals(2, dispatchedCommands.size)
    }

    @Test
    fun `presence store defaults off-wrist Away to disabled and clears local chat and gestures on disconnect`() {
        val _ = WearPresenceStore.read(context)
        assertFalse(WearPresenceStore.offWristAwayEnabled.value)
        WearPresenceStore.setOffWristAwayEnabled(context, true)
        assertTrue(WearPresenceStore.offWristAwayEnabled.value)

        WearPresenceStore.update(
            context,
            WearPresenceSnapshot(connected = true, regionName = "Ahern"),
        )
        WearPresenceStore.updateLocalChat(
            context,
            WearLocalChatSnapshot(
                connected = true,
                messages = listOf(WearLocalChatMessage(1L, "Alice", "Hello!", 1_000L)),
            ),
        )
        WearPresenceStore.updateActiveGestures(
            context,
            WearGesturesSnapshot(
                connected = true,
                gestures = listOf(WearGestureItem("11111111-1111-1111-1111-111111111111", "Wave", "/wave")),
            ),
        )
        assertEquals(1, WearPresenceStore.localChat.value.messages.size)
        assertEquals(1, WearPresenceStore.activeGestures.value.gestures.size)

        // Disconnecting presence immediately clears local chat and active gestures caches.
        WearPresenceStore.update(context, WearPresenceSnapshot.OFFLINE)
        assertTrue(WearPresenceStore.localChat.value.messages.isEmpty())
        assertTrue(WearPresenceStore.activeGestures.value.gestures.isEmpty())
    }
}
