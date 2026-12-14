package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioManager
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationTonePreviewControllerTest {

    private class FakePolicyBridge : SystemAudioPolicyGate.PolicyBridge {
        var currentAudioMode: Int = AudioManager.MODE_NORMAL
        var currentRingerMode: Int = AudioManager.RINGER_MODE_NORMAL
        var interruptionFilter: Int = NotificationManager.INTERRUPTION_FILTER_ALL
        var soundEffectsEnabled: Boolean = true

        override fun getAudioMode(): Int = currentAudioMode
        override fun getRingerMode(): Int = currentRingerMode
        override fun getCurrentInterruptionFilter(): Int = interruptionFilter
        override fun isSoundEffectsEnabled(): Boolean = soundEffectsEnabled
    }

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        var voiceRequestCount = 0
        var voiceAbandonCount = 0
        var ringtoneRequestCount = 0
        var ringtoneAbandonCount = 0
        var tonePreviewRequestCount = 0
        var tonePreviewAbandonCount = 0
        var mediaRequestCount = 0
        var mediaAbandonCount = 0
        var nextTonePreviewResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        private var tonePreviewListener: ((Int) -> Unit)? = null

        override fun requestVoiceFocus(onFocusChange: (Int) -> Unit): Int {
            voiceRequestCount++
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonVoiceFocus() {
            voiceAbandonCount++
        }

        override fun requestRingtoneFocus(onFocusChange: (Int) -> Unit): Int {
            ringtoneRequestCount++
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonRingtoneFocus() {
            ringtoneAbandonCount++
        }

        override fun requestTonePreviewFocus(onFocusChange: (Int) -> Unit): Int {
            tonePreviewRequestCount++
            if (nextTonePreviewResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                tonePreviewListener = onFocusChange
            }
            return nextTonePreviewResult
        }

        override fun abandonTonePreviewFocus() {
            tonePreviewAbandonCount++
            tonePreviewListener = null
        }

        override fun requestMediaFocus(onFocusChange: (Int) -> Unit): Int {
            mediaRequestCount++
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonMediaFocus() {
            mediaAbandonCount++
        }

        fun dispatchTonePreviewFocusLoss(change: Int) {
            tonePreviewListener?.invoke(change)
        }
    }

    private class FakeTonePreviewBridge : NotificationTonePreviewController.TonePreviewPlayerBridge {
        var playCalls = 0
        var stopCalls = 0
        var lastPlayedUri: String? = null
        var currentlyPlaying = false
        var playResult = true

        override fun play(uriString: String?): Boolean {
            playCalls++
            lastPlayedUri = uriString
            currentlyPlaying = playResult
            return playResult
        }

        override fun stop() {
            stopCalls++
            currentlyPlaying = false
        }

        override fun isPlaying(): Boolean = currentlyPlaying
    }

    @Test
    fun previewAcquiresFocusDucksParcelMediaAndRestoresWhenPlaybackCompletes() = runTest {
        val policyBridge = FakePolicyBridge()
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val playerBridge = FakeTonePreviewBridge()
        val controller = NotificationTonePreviewController(
            scope = this,
            policyGate = SystemAudioPolicyGate(policyBridge),
            audioFocusCoordinator = coordinator,
            isAppInForeground = { true },
            isVoiceOrRingingActive = { false },
            bridge = playerBridge,
            pollIntervalMs = 100L,
            maxPreviewDurationMs = 1_000L,
        )

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)

        assertTrue(controller.preview("content://media/internal/audio/media/42"))
        assertTrue(controller.isPreviewing.value)
        assertTrue(coordinator.isTonePreviewFocusActive)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertEquals(1, playerBridge.playCalls)
        assertEquals("content://media/internal/audio/media/42", playerBridge.lastPlayedUri)

        // Tone finishes playing -> completion monitor stops preview and restores parcel media.
        playerBridge.currentlyPlaying = false
        advanceTimeBy(150L)
        runCurrent()

        assertFalse(controller.isPreviewing.value)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertEquals(1, focusBridge.tonePreviewAbandonCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun suppressesPreviewUnderOsSilentVibrateDndCallModeVoiceOrRingingWithoutDuckingParcelMedia() = runTest {
        val policyBridge = FakePolicyBridge()
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val playerBridge = FakeTonePreviewBridge()
        var voiceOrRinging = false
        val controller = NotificationTonePreviewController(
            scope = this,
            policyGate = SystemAudioPolicyGate(policyBridge),
            audioFocusCoordinator = coordinator,
            isAppInForeground = { true },
            isVoiceOrRingingActive = { voiceOrRinging },
            bridge = playerBridge,
        )

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))

        // OS Silent
        policyBridge.currentRingerMode = AudioManager.RINGER_MODE_SILENT
        assertFalse(controller.preview(null))
        // OS Vibrate
        policyBridge.currentRingerMode = AudioManager.RINGER_MODE_VIBRATE
        assertFalse(controller.preview(null))
        policyBridge.currentRingerMode = AudioManager.RINGER_MODE_NORMAL

        // OS Do Not Disturb
        for (filter in listOf(
            NotificationManager.INTERRUPTION_FILTER_NONE,
            NotificationManager.INTERRUPTION_FILTER_ALARMS,
            NotificationManager.INTERRUPTION_FILTER_PRIORITY,
        )) {
            policyBridge.interruptionFilter = filter
            assertFalse(controller.preview(null))
        }
        policyBridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL

        // Android call / communication / ringtone audio modes
        for (mode in listOf(
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_RINGTONE,
        )) {
            policyBridge.currentAudioMode = mode
            assertFalse(controller.preview(null))
        }
        policyBridge.currentAudioMode = AudioManager.MODE_NORMAL

        // In-app voice call or incoming call ringing
        voiceOrRinging = true
        assertFalse(controller.preview(null))
        voiceOrRinging = false

        assertEquals(0, playerBridge.playCalls)
        assertEquals(0, focusBridge.tonePreviewRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)

        // Explicit user-initiated tone preview bypasses SOUND_EFFECTS_ENABLED when OS allows alerts.
        policyBridge.soundEffectsEnabled = false
        assertTrue(controller.preview(null))
        assertEquals(1, playerBridge.playCalls)
        assertEquals(1, focusBridge.tonePreviewRequestCount)
        controller.stop()
    }

    @Test
    fun stopAndPreemptionByVoiceOrRingtoneImmediatelyStopPreviewAndReleaseFocus() = runTest {
        val policyBridge = FakePolicyBridge()
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val playerBridge = FakeTonePreviewBridge()
        val controller = NotificationTonePreviewController(
            scope = this,
            policyGate = SystemAudioPolicyGate(policyBridge),
            audioFocusCoordinator = coordinator,
            isAppInForeground = { true },
            isVoiceOrRingingActive = { false },
            bridge = playerBridge,
        )

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))

        // Explicit stop (e.g. ON_PAUSE, background, or launchTonePicker) stops playback and restores parcel media.
        assertTrue(controller.preview("content://tone/1"))
        assertTrue(controller.isPreviewing.value)
        controller.stop()
        assertFalse(controller.isPreviewing.value)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertEquals(1, playerBridge.stopCalls)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        // Preemption by incoming call ringtone stops active preview immediately.
        assertTrue(controller.preview("content://tone/2"))
        assertTrue(controller.isPreviewing.value)
        val ringtoneOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestRingtoneFocus(ringtoneOwner) {})
        assertFalse(controller.isPreviewing.value)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertTrue(coordinator.isRingtoneFocusActive)
        assertEquals(2, playerBridge.stopCalls)
        coordinator.abandonRingtoneFocus(ringtoneOwner)

        // Preemption by voice call stops active preview immediately.
        assertTrue(controller.preview("content://tone/3"))
        assertTrue(controller.isPreviewing.value)
        val voiceOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
        assertFalse(controller.isPreviewing.value)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertTrue(coordinator.isVoiceFocusActive)
        assertEquals(3, playerBridge.stopCalls)
        coordinator.abandonVoiceFocus(voiceOwner)

        // External focus loss also stops active preview immediately.
        assertTrue(controller.preview("content://tone/4"))
        focusBridge.dispatchTonePreviewFocusLoss(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(controller.isPreviewing.value)
        assertEquals(4, playerBridge.stopCalls)
    }

    @Test
    fun silentNotificationToneSentinelDoesNotPlayOrAcquireFocus() = runTest {
        val policyBridge = FakePolicyBridge()
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val playerBridge = FakeTonePreviewBridge()
        val controller = NotificationTonePreviewController(
            scope = this,
            policyGate = SystemAudioPolicyGate(policyBridge),
            audioFocusCoordinator = coordinator,
            isAppInForeground = { true },
            isVoiceOrRingingActive = { false },
            bridge = playerBridge,
        )

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertFalse(controller.preview(Prefs.NOTIFICATION_TONE_SILENT))
        assertFalse(controller.isPreviewing.value)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertEquals(0, playerBridge.playCalls)
        assertEquals(0, focusBridge.tonePreviewRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }
}
