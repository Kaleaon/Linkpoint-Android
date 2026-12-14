package app.linkpoint.viewer.voice

import android.app.NotificationManager
import android.media.AudioManager
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.IncomingCallAlertMode
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.audio.MediaFocusState
import app.linkpoint.viewer.audio.SystemAudioPolicyGate
import app.linkpoint.viewer.resolveIncomingCallAlertMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class IncomingCallRingtoneAndRoutingTest {

    private class FakeRingtoneBridge(
        override val isNativeLoopingSupported: Boolean,
    ) : IncomingCallRingtoneController.RingtonePlayerBridge {
        var playCalls = 0
        var stopCalls = 0
        var currentlyPlaying = false
        val activeTokens = LinkedHashSet<Long>()
        val stoppedTokens = mutableListOf<Long>()
        var onPlay: ((Long) -> Unit)? = null

        override fun play(token: Long): Boolean {
            playCalls++
            onPlay?.invoke(token)
            val _ = activeTokens.add(token)
            currentlyPlaying = true
            return true
        }

        override fun stop(token: Long) {
            stoppedTokens += token
            if (activeTokens.remove(token)) {
                stopCalls++
                currentlyPlaying = activeTokens.isNotEmpty()
            }
        }

        override fun isPlaying(token: Long): Boolean = currentlyPlaying && token in activeTokens
    }

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        var voiceRequestCount = 0
        var voiceAbandonCount = 0
        var ringtoneRequestCount = 0
        var ringtoneAbandonCount = 0
        var mediaRequestCount = 0
        var mediaAbandonCount = 0
        private val activeVoiceTokens = LinkedHashSet<Long>()
        private val activeRingtoneListeners = LinkedHashMap<Long, (Int) -> Unit>()
        private val activeMediaTokens = LinkedHashSet<Long>()

        override fun requestVoiceFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            voiceRequestCount++
            val _ = activeVoiceTokens.add(token)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonVoiceFocus(token: Long) {
            if (activeVoiceTokens.remove(token)) {
                voiceAbandonCount++
            }
        }

        override fun requestRingtoneFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            ringtoneRequestCount++
            val _ = activeRingtoneListeners.put(token, onFocusChange)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonRingtoneFocus(token: Long) {
            if (activeRingtoneListeners.remove(token) != null) {
                ringtoneAbandonCount++
            }
        }

        override fun requestMediaFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            mediaRequestCount++
            val _ = activeMediaTokens.add(token)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonMediaFocus(token: Long) {
            if (activeMediaTokens.remove(token)) {
                mediaAbandonCount++
            }
        }

        fun dispatchRingtoneFocusLoss(change: Int) {
            activeRingtoneListeners.values.lastOrNull()?.invoke(change)
        }
    }

    private fun sampleCall(callId: String = "call-1"): IncomingVoiceCall = IncomingVoiceCall(
        callId = callId,
        sessionId = UUID.randomUUID(),
        callerName = "Aria Lindqvist",
        sessionName = "Aria Lindqvist",
    )

    @Test
    fun `foreground ringtone ducks parcel media and restores it cleanly when stopped without accepting`() = runTest {
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val ringtoneBridge = FakeRingtoneBridge(isNativeLoopingSupported = true)
        val controller = IncomingCallRingtoneController(
            scope = this,
            audioFocusCoordinator = coordinator,
            bridge = ringtoneBridge,
        )

        // Start parcel media first.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)

        // Incoming foreground call starts ringing -> ducks parcel media.
        controller.start("call-1")
        assertTrue(controller.isRinging.value)
        assertTrue(coordinator.isRingtoneFocusActive)
        assertEquals(1, ringtoneBridge.playCalls)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Repeated start for the same call is idempotent.
        controller.start("call-1")
        assertEquals(1, ringtoneBridge.playCalls)

        // Stopping on silence / decline / timeout stops ringtone and restores parcel media.
        controller.stop()
        assertFalse(controller.isRinging.value)
        assertFalse(coordinator.isRingtoneFocusActive)
        assertEquals(1, ringtoneBridge.stopCalls)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)

        // Repeated stop is idempotent.
        controller.stop()
        assertEquals(1, ringtoneBridge.stopCalls)
        assertEquals(1, focusBridge.ringtoneAbandonCount)
    }

    @Test
    fun `stopping ringtone when voice accepts keeps parcel media ducked`() = runTest {
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val ringtoneBridge = FakeRingtoneBridge(isNativeLoopingSupported = true)
        val controller = IncomingCallRingtoneController(
            scope = this,
            audioFocusCoordinator = coordinator,
            bridge = ringtoneBridge,
        )

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        controller.start("call-accept")
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Voice takes over before ringtone abandons focus.
        val voiceOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
        controller.stop()

        assertFalse(controller.isRinging.value)
        assertTrue(coordinator.isVoiceFocusActive)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
    }

    @Test
    fun `API 26-27 replay fallback restarts ringtone cycle until stopped`() = runTest {
        val ringtoneBridge = FakeRingtoneBridge(isNativeLoopingSupported = false)
        val controller = IncomingCallRingtoneController(
            scope = this,
            audioFocusCoordinator = null,
            bridge = ringtoneBridge,
            replayPollIntervalMs = 200L,
        )

        controller.start("call-api26")
        assertEquals(1, ringtoneBridge.playCalls)
        assertTrue(controller.isRinging.value)

        // Simulate ringtone cycle completing on API 26-27.
        ringtoneBridge.currentlyPlaying = false
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(2, ringtoneBridge.playCalls)
        assertTrue(ringtoneBridge.currentlyPlaying)

        // Stop cancels the replay loop cleanly.
        controller.stop()
        ringtoneBridge.currentlyPlaying = false
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(2, ringtoneBridge.playCalls)
        assertFalse(controller.isRinging.value)
    }

    @Test
    fun `external audio focus loss stops foreground ringtone`() = runTest {
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val ringtoneBridge = FakeRingtoneBridge(isNativeLoopingSupported = true)
        val controller = IncomingCallRingtoneController(
            scope = this,
            audioFocusCoordinator = coordinator,
            bridge = ringtoneBridge,
        )

        controller.start("call-ext-loss")
        assertTrue(controller.isRinging.value)

        focusBridge.dispatchRingtoneFocusLoss(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(controller.isRinging.value)
        assertEquals(1, ringtoneBridge.stopCalls)
    }

    @Test
    fun `alert routing suppresses foreground ringtone and background notifications on DND or toggle off`() {
        val call = sampleCall("call-42")

        // Foreground + allowed -> foreground ringtone only.
        assertEquals(
            IncomingCallAlertMode.FOREGROUND_RINGTONE,
            resolveIncomingCallAlertMode(
                incoming = call,
                doNotDisturb = false,
                notifyIncomingVoiceCalls = true,
                appInForeground = true,
                silencedCallId = null,
            ),
        )

        // Background + allowed -> background CallStyle notification.
        assertEquals(
            IncomingCallAlertMode.BACKGROUND_NOTIFICATION,
            resolveIncomingCallAlertMode(
                incoming = call,
                doNotDisturb = false,
                notifyIncomingVoiceCalls = true,
                appInForeground = false,
                silencedCallId = null,
            ),
        )

        // Do Not Disturb suppresses both foreground ringing and background notifications.
        assertEquals(
            IncomingCallAlertMode.NONE,
            resolveIncomingCallAlertMode(
                incoming = call,
                doNotDisturb = true,
                notifyIncomingVoiceCalls = true,
                appInForeground = true,
                silencedCallId = null,
            ),
        )
        assertEquals(
            IncomingCallAlertMode.NONE,
            resolveIncomingCallAlertMode(
                incoming = call,
                doNotDisturb = true,
                notifyIncomingVoiceCalls = true,
                appInForeground = false,
                silencedCallId = null,
            ),
        )

        // Incoming Voice Calls toggle off suppresses both foreground ringing and background notifications.
        assertEquals(
            IncomingCallAlertMode.NONE,
            resolveIncomingCallAlertMode(
                incoming = call,
                doNotDisturb = false,
                notifyIncomingVoiceCalls = false,
                appInForeground = true,
                silencedCallId = null,
            ),
        )
        assertEquals(
            IncomingCallAlertMode.NONE,
            resolveIncomingCallAlertMode(
                incoming = call,
                doNotDisturb = false,
                notifyIncomingVoiceCalls = false,
                appInForeground = false,
                silencedCallId = null,
            ),
        )

        // Silence mutes the current call without dismissing it, while a new call rings again.
        assertEquals(
            IncomingCallAlertMode.NONE,
            resolveIncomingCallAlertMode(
                incoming = call,
                doNotDisturb = false,
                notifyIncomingVoiceCalls = true,
                appInForeground = true,
                silencedCallId = "call-42",
            ),
        )
        assertEquals(
            IncomingCallAlertMode.FOREGROUND_RINGTONE,
            resolveIncomingCallAlertMode(
                incoming = sampleCall("call-99"),
                doNotDisturb = false,
                notifyIncomingVoiceCalls = true,
                appInForeground = true,
                silencedCallId = "call-42",
            ),
        )

        // No incoming call -> NONE.
        assertEquals(
            IncomingCallAlertMode.NONE,
            resolveIncomingCallAlertMode(
                incoming = null,
                doNotDisturb = false,
                notifyIncomingVoiceCalls = true,
                appInForeground = true,
                silencedCallId = null,
            ),
        )
    }

    @Test
    fun `foreground ringtone under OS Silent Vibrate or DND neither plays audio nor ducks parcel music`() = runTest {
        val policyBridge = object : SystemAudioPolicyGate.PolicyBridge {
            var currentAudioMode: Int = AudioManager.MODE_NORMAL
            var currentRingerMode: Int = AudioManager.RINGER_MODE_NORMAL
            var interruptionFilter: Int = NotificationManager.INTERRUPTION_FILTER_ALL
            override fun getAudioMode(): Int = currentAudioMode
            override fun getRingerMode(): Int = currentRingerMode
            override fun getCurrentInterruptionFilter(): Int = interruptionFilter
            override fun isSoundEffectsEnabled(): Boolean = true
        }
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val ringtoneBridge = FakeRingtoneBridge(isNativeLoopingSupported = true)
        val controller = IncomingCallRingtoneController(
            scope = this,
            audioFocusCoordinator = coordinator,
            bridge = ringtoneBridge,
            policyGate = SystemAudioPolicyGate(policyBridge),
        )

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)

        // OS Silent
        policyBridge.currentRingerMode = AudioManager.RINGER_MODE_SILENT
        controller.start("call-silent")
        // OS Vibrate
        policyBridge.currentRingerMode = AudioManager.RINGER_MODE_VIBRATE
        controller.start("call-vibrate")
        policyBridge.currentRingerMode = AudioManager.RINGER_MODE_NORMAL

        // OS Do Not Disturb
        for (filter in listOf(
            NotificationManager.INTERRUPTION_FILTER_NONE,
            NotificationManager.INTERRUPTION_FILTER_ALARMS,
            NotificationManager.INTERRUPTION_FILTER_PRIORITY,
        )) {
            policyBridge.interruptionFilter = filter
            controller.start("call-dnd-$filter")
        }

        assertFalse(controller.isRinging.value)
        assertFalse(coordinator.isRingtoneFocusActive)
        assertEquals(0, ringtoneBridge.playCalls)
        assertEquals(0, focusBridge.ringtoneRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun `foreground ringtone does not start when voice focus is already active`() = runTest {
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val ringtoneBridge = FakeRingtoneBridge(isNativeLoopingSupported = true)
        val controller = IncomingCallRingtoneController(
            scope = this,
            audioFocusCoordinator = coordinator,
            bridge = ringtoneBridge,
        )

        val voiceOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
        controller.start("call-during-voice")

        assertFalse(controller.isRinging.value)
        assertFalse(coordinator.isRingtoneFocusActive)
        assertEquals(0, ringtoneBridge.playCalls)
        assertEquals(0, focusBridge.ringtoneRequestCount)
        assertTrue(coordinator.isVoiceFocusActive)
    }

    @Test
    fun `foreground ringtone is suppressed during MODE_RINGTONE and other non-normal audio modes without ducking parcel music`() = runTest {
        val policyBridge = object : SystemAudioPolicyGate.PolicyBridge {
            var currentAudioMode: Int = AudioManager.MODE_NORMAL
            override fun getAudioMode(): Int = currentAudioMode
            override fun getRingerMode(): Int = AudioManager.RINGER_MODE_NORMAL
            override fun getCurrentInterruptionFilter(): Int = NotificationManager.INTERRUPTION_FILTER_ALL
            override fun isSoundEffectsEnabled(): Boolean = true
        }
        val policyGate = SystemAudioPolicyGate(policyBridge)
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val ringtoneBridge = FakeRingtoneBridge(isNativeLoopingSupported = true)
        val controller = IncomingCallRingtoneController(
            scope = this,
            audioFocusCoordinator = coordinator,
            bridge = ringtoneBridge,
            policyGate = policyGate,
        )

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)

        for (blockedMode in listOf(
            AudioManager.MODE_RINGTONE,
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_CALL_SCREENING,
        )) {
            policyBridge.currentAudioMode = blockedMode
            assertFalse("Expected audio mode $blockedMode to suppress incoming ringtone", policyGate.allowsIncomingRingtone())
            controller.start("call-mode-$blockedMode")
        }

        assertFalse(controller.isRinging.value)
        assertFalse(coordinator.isRingtoneFocusActive)
        assertEquals(0, ringtoneBridge.playCalls)
        assertEquals(0, focusBridge.ringtoneRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)

        // Normal mode allows incoming ringtone again.
        policyBridge.currentAudioMode = AudioManager.MODE_NORMAL
        assertTrue(policyGate.allowsIncomingRingtone())
        controller.start("call-mode-normal")
        assertTrue(controller.isRinging.value)
        assertEquals(1, ringtoneBridge.playCalls)
        controller.stop()
    }

    @Test
    fun `external permanent focus loss stops foreground ringtone and keeps parcel media paused until recovery`() = runTest {
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val ringtoneBridge = FakeRingtoneBridge(isNativeLoopingSupported = true)
        val controller = IncomingCallRingtoneController(
            scope = this,
            audioFocusCoordinator = coordinator,
            bridge = ringtoneBridge,
        )

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, focusBridge.mediaRequestCount)

        controller.start("call-perm-loss")
        assertTrue(controller.isRinging.value)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // External app triggers AUDIOFOCUS_LOSS -> ringtone stops and parcel media stays PAUSED.
        focusBridge.dispatchRingtoneFocusLoss(AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(controller.isRinging.value)
        assertFalse(coordinator.isRingtoneFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, focusBridge.mediaRequestCount)
        assertEquals(1, ringtoneBridge.stopCalls)

        // Explicit user recovery restores parcel media focus.
        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertEquals(2, focusBridge.mediaRequestCount)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun `superseded ringtone start orphan cleanup preserves newer ringtone playback and focus`() = runTest {
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val ringtoneBridge = FakeRingtoneBridge(isNativeLoopingSupported = true)
        val controller = IncomingCallRingtoneController(
            scope = this,
            audioFocusCoordinator = coordinator,
            bridge = ringtoneBridge,
        )

        var firstToken = -1L
        ringtoneBridge.onPlay = { token ->
            if (firstToken == -1L) {
                firstToken = token
                // Simulate a second incoming call interleaving while the first call is in bridge.play().
                controller.start("call-second")
            }
        }

        controller.start("call-first")

        assertTrue(controller.isRinging.value)
        assertTrue(coordinator.isRingtoneFocusActive)
        assertFalse(firstToken in ringtoneBridge.activeTokens)
        assertEquals(1, ringtoneBridge.activeTokens.size)

        controller.stop()
        assertFalse(controller.isRinging.value)
        assertFalse(coordinator.isRingtoneFocusActive)
        assertTrue(ringtoneBridge.activeTokens.isEmpty())
    }
}
