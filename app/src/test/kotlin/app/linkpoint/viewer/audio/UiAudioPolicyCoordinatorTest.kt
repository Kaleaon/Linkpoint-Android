package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class UiAudioPolicyCoordinatorTest {

    private class FakeSystemAudioBridge : UiAudioPolicyCoordinator.SystemAudioBridge {
        var currentAudioMode: Int = AudioManager.MODE_NORMAL
        var currentRingerMode: Int = AudioManager.RINGER_MODE_NORMAL
        var interruptionFilter: Int = NotificationManager.INTERRUPTION_FILTER_ALL
        var soundEffectsEnabled: Boolean = true
        var nextFocusResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        var throwOnGetAudioMode: Boolean = false
        var throwOnGetRingerMode: Boolean = false
        var throwOnGetInterruptionFilter: Boolean = false
        var throwOnIsSoundEffectsEnabled: Boolean = false
        var throwOnRequestFocus: Boolean = false
        var throwOnAbandonFocus: Boolean = false

        var focusRequestCount: Int = 0
        var focusAbandonCount: Int = 0

        override fun getAudioMode(): Int {
            if (throwOnGetAudioMode) error("AudioManager mode query failed")
            return currentAudioMode
        }

        override fun getRingerMode(): Int {
            if (throwOnGetRingerMode) error("AudioManager ringer query failed")
            return currentRingerMode
        }

        override fun getCurrentInterruptionFilter(): Int {
            if (throwOnGetInterruptionFilter) error("NotificationManager DND query failed")
            return interruptionFilter
        }

        override fun isSoundEffectsEnabled(): Boolean {
            if (throwOnIsSoundEffectsEnabled) error("Settings.System query failed")
            return soundEffectsEnabled
        }

        override fun requestTransientFocus(): Int {
            focusRequestCount++
            if (throwOnRequestFocus) error("requestAudioFocus failed")
            return nextFocusResult
        }

        override fun abandonTransientFocus() {
            focusAbandonCount++
            if (throwOnAbandonFocus) error("abandonAudioFocusRequest failed")
        }
    }

    @Test
    fun suppressesAllChimesWhenBackgroundedWithZeroWritesAndZeroFocusRequests() = runTest {
        val bridge = FakeSystemAudioBridge()
        var inForeground = false
        val coordinator = UiAudioPolicyCoordinator(
            bridge = bridge,
            isAppInForeground = { inForeground },
            isVoiceActive = { false },
        )
        val played = mutableListOf<ShortArray>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sounds = LocalUiSounds(
            scope = this,
            settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
            policyCoordinator = coordinator,
            dispatcher = dispatcher,
            pcmPlayer = { pcm -> played += pcm },
        )

        sounds.play(UiSoundEffect.IM_RECEIVED)
        sounds.play(UiSoundEffect.FRIEND_ONLINE)
        sounds.play(UiSoundEffect.ALERT)
        sounds.play(UiSoundEffect.TELEPORT)
        sounds.play(UiSoundEffect.TELEPORT, userInitiated = true)
        advanceUntilIdle()

        assertEquals(0, played.size)
        assertEquals(0, bridge.focusRequestCount)
        assertEquals(0, bridge.focusAbandonCount)

        // Returns to foreground -> cues play normally.
        inForeground = true
        sounds.play(UiSoundEffect.IM_RECEIVED)
        advanceUntilIdle()

        assertEquals(1, played.size)
        assertEquals(1, bridge.focusRequestCount)
        assertEquals(1, bridge.focusAbandonCount)
    }

    @Test
    fun suppressesAutomaticChimesInSilentAndVibrateRingerModes() {
        val bridge = FakeSystemAudioBridge()
        val coordinator = UiAudioPolicyCoordinator(
            bridge = bridge,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )

        bridge.currentRingerMode = AudioManager.RINGER_MODE_SILENT
        assertFalse(coordinator.canPlay(UiSoundEffect.IM_RECEIVED, 0.7f))
        assertNull(coordinator.acquireFocusLease(UiSoundEffect.IM_RECEIVED, 0.7f))

        bridge.currentRingerMode = AudioManager.RINGER_MODE_VIBRATE
        assertFalse(coordinator.canPlay(UiSoundEffect.ALERT, 0.7f))
        assertNull(coordinator.acquireFocusLease(UiSoundEffect.ALERT, 0.7f))
        assertEquals(0, bridge.focusRequestCount)

        bridge.currentRingerMode = AudioManager.RINGER_MODE_NORMAL
        assertTrue(coordinator.canPlay(UiSoundEffect.IM_RECEIVED, 0.7f))
    }

    @Test
    fun suppressesAutomaticChimesUnderOsDoNotDisturbAndAllowsAllOrUnknown() {
        val bridge = FakeSystemAudioBridge()
        val coordinator = UiAudioPolicyCoordinator(
            bridge = bridge,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )

        for (blockedFilter in listOf(
            NotificationManager.INTERRUPTION_FILTER_NONE,
            NotificationManager.INTERRUPTION_FILTER_ALARMS,
            NotificationManager.INTERRUPTION_FILTER_PRIORITY,
        )) {
            bridge.interruptionFilter = blockedFilter
            assertFalse(
                "Expected DND filter $blockedFilter to block UI chimes",
                coordinator.canPlay(UiSoundEffect.IM_RECEIVED, 0.7f),
            )
            assertNull(coordinator.acquireFocusLease(UiSoundEffect.IM_RECEIVED, 0.7f))
        }
        assertEquals(0, bridge.focusRequestCount)

        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL
        assertTrue(coordinator.canPlay(UiSoundEffect.IM_RECEIVED, 0.7f))

        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        assertTrue(coordinator.canPlay(UiSoundEffect.IM_RECEIVED, 0.7f))
    }

    @Test
    fun suppressesChimesWithoutRequestingFocusWhenVoiceOrCallAudioIsActive() = runTest {
        val bridge = FakeSystemAudioBridge()
        var voiceActive = true
        val coordinator = UiAudioPolicyCoordinator(
            bridge = bridge,
            isAppInForeground = { true },
            isVoiceActive = { voiceActive },
        )
        val played = mutableListOf<ShortArray>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sounds = LocalUiSounds(
            scope = this,
            settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
            policyCoordinator = coordinator,
            dispatcher = dispatcher,
            pcmPlayer = { pcm -> played += pcm },
        )

        // In-app WebRTC voice CONNECTING / CONNECTED.
        sounds.play(UiSoundEffect.IM_RECEIVED)
        sounds.play(UiSoundEffect.IM_RECEIVED, userInitiated = true)
        advanceUntilIdle()
        assertEquals(0, played.size)
        assertEquals(0, bridge.focusRequestCount)

        // Voice idle, but Android AudioManager is in call / communication / ringtone mode.
        voiceActive = false
        for (blockedMode in listOf(
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_RINGTONE,
        )) {
            bridge.currentAudioMode = blockedMode
            sounds.play(UiSoundEffect.ALERT)
            sounds.play(UiSoundEffect.TELEPORT, userInitiated = true)
        }
        advanceUntilIdle()
        assertEquals(0, played.size)
        assertEquals(0, bridge.focusRequestCount)

        // Normal mode restores playback.
        bridge.currentAudioMode = AudioManager.MODE_NORMAL
        sounds.play(UiSoundEffect.TELEPORT)
        advanceUntilIdle()
        assertEquals(1, played.size)
        assertEquals(1, bridge.focusRequestCount)
        assertEquals(1, bridge.focusAbandonCount)
    }

    @Test
    fun soundEffectsDisabledBlocksPassiveChimesButAllowsUserInitiatedPreview() = runTest {
        val bridge = FakeSystemAudioBridge().apply {
            soundEffectsEnabled = false
        }
        var inForeground = true
        var voiceActive = false
        val coordinator = UiAudioPolicyCoordinator(
            bridge = bridge,
            isAppInForeground = { inForeground },
            isVoiceActive = { voiceActive },
        )
        val played = mutableListOf<ShortArray>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sounds = LocalUiSounds(
            scope = this,
            settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
            policyCoordinator = coordinator,
            dispatcher = dispatcher,
            pcmPlayer = { pcm -> played += pcm },
        )

        // Passive cues are suppressed when system sound effects are disabled.
        sounds.play(UiSoundEffect.IM_RECEIVED)
        sounds.play(UiSoundEffect.TELEPORT)
        sounds.play(UiSoundEffect.ALERT, userInitiated = false)
        advanceUntilIdle()
        assertEquals(0, played.size)
        assertEquals(0, bridge.focusRequestCount)

        // Explicit user-initiated preview plays when foregrounded and not in a call.
        sounds.play(UiSoundEffect.IM_RECEIVED, userInitiated = true)
        advanceUntilIdle()
        assertEquals(1, played.size)
        assertEquals(1, bridge.focusRequestCount)
        assertEquals(1, bridge.focusAbandonCount)

        // Still blocked during a call or in background even when userInitiated = true.
        voiceActive = true
        sounds.play(UiSoundEffect.TELEPORT, userInitiated = true)
        voiceActive = false
        inForeground = false
        sounds.play(UiSoundEffect.TELEPORT, userInitiated = true)
        advanceUntilIdle()
        assertEquals(1, played.size)
        assertEquals(1, bridge.focusRequestCount)
    }

    @Test
    fun respectsVolumeThresholdAndUiMuteIndependentlyOfWorldMasterMute() = runTest {
        val bridge = FakeSystemAudioBridge()
        val coordinator = UiAudioPolicyCoordinator(
            bridge = bridge,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.001f, masterVolume = 1f))
        val played = mutableListOf<ShortArray>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sounds = LocalUiSounds(
            scope = this,
            settings = settings,
            policyCoordinator = coordinator,
            dispatcher = dispatcher,
            pcmPlayer = { pcm -> played += pcm },
        )

        // At threshold (<= 0.001f) -> suppressed.
        sounds.play(UiSoundEffect.IM_RECEIVED, userInitiated = true)
        // UI sounds disabled -> suppressed.
        settings.value = AudioSettings(masterMuted = false, uiSoundsOn = false, uiSoundsVolume = 0.8f)
        sounds.play(UiSoundEffect.IM_RECEIVED)
        advanceUntilIdle()

        assertEquals(0, played.size)
        assertEquals(0, bridge.focusRequestCount)

        // World master muted with UI sounds enabled -> UI chimes stay active.
        settings.value = AudioSettings(masterMuted = true, uiSoundsOn = true, uiSoundsVolume = 0.8f)
        sounds.play(UiSoundEffect.IM_RECEIVED)
        advanceUntilIdle()

        assertEquals(1, played.size)
        assertEquals(1, bridge.focusRequestCount)
        assertEquals(1, bridge.focusAbandonCount)
    }

    @Test
    fun overlappingChimesShareSingleTransientFocusLeaseAndAbandonOnceAfterLastCompletes() = runTest {
        val bridge = FakeSystemAudioBridge()
        val coordinator = UiAudioPolicyCoordinator(
            bridge = bridge,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val firstGate = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()
        var callIndex = 0
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sounds = LocalUiSounds(
            scope = this,
            settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
            policyCoordinator = coordinator,
            dispatcher = dispatcher,
            pcmPlayer = {
                val idx = callIndex++
                if (idx == 0) firstGate.await() else secondGate.await()
            },
        )

        sounds.play(UiSoundEffect.IM_RECEIVED)
        sounds.play(UiSoundEffect.FRIEND_ONLINE)
        advanceUntilIdle()

        // Both overlapping chimes share a single transient focus request.
        assertEquals(1, bridge.focusRequestCount)
        assertEquals(0, bridge.focusAbandonCount)
        assertTrue(coordinator.isFocusHeld)
        assertEquals(2, coordinator.activeLeases)

        // First chime completes -> focus remains held for second chime.
        firstGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, bridge.focusRequestCount)
        assertEquals(0, bridge.focusAbandonCount)
        assertTrue(coordinator.isFocusHeld)
        assertEquals(1, coordinator.activeLeases)

        // Second chime completes -> focus abandoned exactly once.
        secondGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, bridge.focusRequestCount)
        assertEquals(1, bridge.focusAbandonCount)
        assertFalse(coordinator.isFocusHeld)
        assertEquals(0, coordinator.activeLeases)
    }

    @Test
    fun skipsPlaybackWithoutFocusLeakWhenRequestAudioFocusIsFailedOrDelayed() = runTest {
        val bridge = FakeSystemAudioBridge()
        val coordinator = UiAudioPolicyCoordinator(
            bridge = bridge,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val played = mutableListOf<ShortArray>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sounds = LocalUiSounds(
            scope = this,
            settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
            policyCoordinator = coordinator,
            dispatcher = dispatcher,
            pcmPlayer = { pcm -> played += pcm },
        )

        bridge.nextFocusResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        sounds.play(UiSoundEffect.IM_RECEIVED)
        advanceUntilIdle()

        bridge.nextFocusResult = AudioManager.AUDIOFOCUS_REQUEST_DELAYED
        sounds.play(UiSoundEffect.TELEPORT)
        advanceUntilIdle()

        assertEquals(0, played.size)
        assertEquals(2, bridge.focusRequestCount)
        assertEquals(0, bridge.focusAbandonCount)
        assertFalse(coordinator.isFocusHeld)
        assertEquals(0, coordinator.activeLeases)
    }

    @Test
    fun backgroundTransitionCancelsActiveChimeAndAbandonsFocusExactlyOnce() = runTest {
        val bridge = FakeSystemAudioBridge()
        var inForeground = true
        val coordinator = UiAudioPolicyCoordinator(
            bridge = bridge,
            isAppInForeground = { inForeground },
            isVoiceActive = { false },
        )
        val playbackStarted = CompletableDeferred<Unit>()
        val playbackGate = CompletableDeferred<Unit>()
        var cancelled = false
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sounds = LocalUiSounds(
            scope = this,
            settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
            policyCoordinator = coordinator,
            dispatcher = dispatcher,
            pcmPlayer = {
                playbackStarted.complete(Unit)
                try {
                    playbackGate.await()
                } finally {
                    cancelled = true
                }
            },
        )

        sounds.play(UiSoundEffect.TELEPORT)
        advanceUntilIdle()
        assertTrue(playbackStarted.isCompleted)
        assertEquals(1, bridge.focusRequestCount)
        assertTrue(coordinator.isFocusHeld)

        // App moves to background mid-chime -> cancels job and abandons focus once.
        inForeground = false
        sounds.onAppBackgrounded()
        advanceUntilIdle()

        assertTrue(cancelled)
        assertFalse(coordinator.isFocusHeld)
        assertEquals(0, coordinator.activeLeases)
        assertEquals(1, bridge.focusAbandonCount)
    }

    @Test
    fun failsSafeWhenBridgeQueriesOrPcmPlaybackThrow() = runTest {
        val bridge = FakeSystemAudioBridge().apply {
            throwOnGetAudioMode = true
            throwOnGetRingerMode = true
            throwOnGetInterruptionFilter = true
            throwOnIsSoundEffectsEnabled = true
        }
        val coordinator = UiAudioPolicyCoordinator(
            bridge = bridge,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )

        // Throwing system service queries fall back safely without throwing on caller thread.
        assertTrue(coordinator.canPlay(UiSoundEffect.IM_RECEIVED, 0.7f))

        // Throwing requestTransientFocus returns null and does not leak focus.
        bridge.throwOnRequestFocus = true
        assertNull(coordinator.acquireFocusLease(UiSoundEffect.IM_RECEIVED, 0.7f))
        assertFalse(coordinator.isFocusHeld)

        // Throwing pcmPlayer still releases transient focus lease in finally.
        bridge.throwOnRequestFocus = false
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sounds = LocalUiSounds(
            scope = this,
            settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
            policyCoordinator = coordinator,
            dispatcher = dispatcher,
            pcmPlayer = { error("AudioTrack failure") },
        )
        sounds.play(UiSoundEffect.ALERT)
        advanceUntilIdle()

        assertFalse(coordinator.isFocusHeld)
        assertEquals(0, coordinator.activeLeases)
        assertEquals(1, bridge.focusAbandonCount)

        // Double-releasing a lease is strictly idempotent.
        val lease = coordinator.acquireFocusLease(UiSoundEffect.ALERT, 0.7f)
        assertNotNull(lease)
        coordinator.releaseFocusLease(lease!!)
        coordinator.releaseFocusLease(lease)
        assertEquals(2, bridge.focusAbandonCount)
    }

    @Test
    fun viewerHostAndSoundScreenWirePolicyCoordinatorContracts() {
        val rootDir = listOf(File("."), File("..")).first {
            File(it, "app/src/main/kotlin/app/linkpoint/viewer/ViewerHost.kt").exists()
        }
        val viewerHostSrc = File(rootDir, "app/src/main/kotlin/app/linkpoint/viewer/ViewerHost.kt").readText()
        assertTrue(viewerHostSrc.contains("isAppInForeground = { appInForeground.value }"))
        assertTrue(viewerHostSrc.contains("uiSounds.onAppBackgrounded()"))
        assertTrue(viewerHostSrc.contains("onPlayAlertSound = { playUiSound(UiSoundEffect.ALERT) }"))
        assertTrue(viewerHostSrc.contains("uiSounds.play(effect)"))

        val soundScreenSrc = File(rootDir, "app/src/main/kotlin/app/linkpoint/viewer/ui/SoundScreen.kt").readText()
        assertTrue(soundScreenSrc.contains("host.uiSounds.playPreview(UiSoundEffect.IM_RECEIVED)"))
        assertTrue(soundScreenSrc.contains("host.uiSounds.playPreview(UiSoundEffect.TELEPORT)"))
    }
}
