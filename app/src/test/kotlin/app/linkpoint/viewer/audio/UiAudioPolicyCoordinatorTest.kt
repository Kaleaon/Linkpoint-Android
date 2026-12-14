package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class UiAudioPolicyCoordinatorTest {

    private class FakeSystemAudioBridge :
        SystemAudioPolicyGate.PolicyBridge,
        AppAudioFocusCoordinator.FocusBridge {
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
        var mediaRequestCount: Int = 0
        var mediaAbandonCount: Int = 0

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

        override fun requestVoiceFocus(onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonVoiceFocus() = Unit

        override fun requestMediaFocus(onFocusChange: (Int) -> Unit): Int {
            mediaRequestCount++
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonMediaFocus() {
            mediaAbandonCount++
        }

        override fun requestUiChimeFocus(): Int {
            focusRequestCount++
            if (throwOnRequestFocus) error("requestAudioFocus failed")
            return nextFocusResult
        }

        override fun abandonUiChimeFocus() {
            focusAbandonCount++
            if (throwOnAbandonFocus) error("abandonAudioFocusRequest failed")
        }
    }

    private fun createCoordinator(
        bridge: FakeSystemAudioBridge,
        audioFocusCoordinator: AppAudioFocusCoordinator = AppAudioFocusCoordinator(bridge),
        isAppInForeground: () -> Boolean,
        isVoiceActive: () -> Boolean,
    ): UiAudioPolicyCoordinator = UiAudioPolicyCoordinator(
        policyGate = SystemAudioPolicyGate(bridge),
        audioFocusCoordinator = audioFocusCoordinator,
        isAppInForeground = isAppInForeground,
        isVoiceActive = isVoiceActive,
    )

    private class FakeUiSoundPoolHandle(
        var throwOnPlay: Throwable? = null,
    ) : UiSoundPoolHandle {
        private var listener: ((sampleId: Int, status: Int) -> Unit)? = null
        private val nextSampleId = AtomicInteger(1)
        private val nextStreamId = AtomicInteger(100)

        val loadedPaths = CopyOnWriteArrayList<String>()
        val playedStreamIds = CopyOnWriteArrayList<Int>()
        val stoppedStreams = CopyOnWriteArrayList<Int>()

        override fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit) {
            this.listener = listener
        }

        override fun load(path: String): Int {
            loadedPaths += path
            val id = nextSampleId.getAndIncrement()
            listener?.invoke(id, 0)
            return id
        }

        override fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int {
            throwOnPlay?.let { throw it }
            val streamId = nextStreamId.getAndIncrement()
            playedStreamIds += streamId
            return streamId
        }

        override fun stop(streamId: Int) {
            stoppedStreams += streamId
        }

        override fun release() = Unit
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("ui_audio_policy_test").toFile()
        try {
            block(dir)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun suppressesAllChimesWhenBackgroundedWithZeroWritesAndZeroFocusRequests() = withTempDir { dir ->
        runTest {
            val bridge = FakeSystemAudioBridge()
            var inForeground = false
            val coordinator = createCoordinator(
                bridge = bridge,
                isAppInForeground = { inForeground },
                isVoiceActive = { false },
            )
            val pool = FakeUiSoundPoolHandle()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sounds = LocalUiSounds(
                scope = this,
                settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { pool },
                clockMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
            )

            sounds.play(UiSoundEffect.IM_RECEIVED)
            sounds.play(UiSoundEffect.FRIEND_ONLINE)
            sounds.play(UiSoundEffect.ALERT)
            sounds.play(UiSoundEffect.TELEPORT)
            sounds.play(UiSoundEffect.TELEPORT, userInitiated = true)
            advanceUntilIdle()

            assertEquals(0, pool.loadedPaths.size)
            assertEquals(0, pool.playedStreamIds.size)
            assertEquals(0, bridge.focusRequestCount)
            assertEquals(0, bridge.focusAbandonCount)

            // Returns to foreground -> cues play normally.
            inForeground = true
            sounds.play(UiSoundEffect.IM_RECEIVED)
            advanceUntilIdle()

            assertEquals(1, pool.playedStreamIds.size)
            assertEquals(1, bridge.focusRequestCount)
            assertEquals(1, bridge.focusAbandonCount)
        }
    }

    @Test
    fun suppressesAutomaticChimesInSilentAndVibrateRingerModes() {
        val bridge = FakeSystemAudioBridge()
        val coordinator = createCoordinator(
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
        val coordinator = createCoordinator(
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
    fun suppressesChimesWithoutRequestingFocusWhenVoiceOrCallAudioIsActive() = withTempDir { dir ->
        runTest {
            val bridge = FakeSystemAudioBridge()
            var voiceActive = true
            val coordinator = createCoordinator(
                bridge = bridge,
                isAppInForeground = { true },
                isVoiceActive = { voiceActive },
            )
            val pool = FakeUiSoundPoolHandle()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sounds = LocalUiSounds(
                scope = this,
                settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { pool },
                clockMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
            )

            // In-app WebRTC voice CONNECTING / CONNECTED.
            sounds.play(UiSoundEffect.IM_RECEIVED)
            sounds.play(UiSoundEffect.IM_RECEIVED, userInitiated = true)
            advanceUntilIdle()
            assertEquals(0, pool.playedStreamIds.size)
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
            assertEquals(0, pool.playedStreamIds.size)
            assertEquals(0, bridge.focusRequestCount)

            // Normal mode restores playback.
            bridge.currentAudioMode = AudioManager.MODE_NORMAL
            sounds.play(UiSoundEffect.TELEPORT)
            advanceUntilIdle()
            assertEquals(1, pool.playedStreamIds.size)
            assertEquals(1, bridge.focusRequestCount)
            assertEquals(1, bridge.focusAbandonCount)
        }
    }

    @Test
    fun soundEffectsDisabledBlocksPassiveChimesButAllowsUserInitiatedPreview() = withTempDir { dir ->
        runTest {
            val bridge = FakeSystemAudioBridge().apply {
                soundEffectsEnabled = false
            }
            var inForeground = true
            var voiceActive = false
            val coordinator = createCoordinator(
                bridge = bridge,
                isAppInForeground = { inForeground },
                isVoiceActive = { voiceActive },
            )
            val pool = FakeUiSoundPoolHandle()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sounds = LocalUiSounds(
                scope = this,
                settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { pool },
                clockMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
            )

            // Passive cues are suppressed when system sound effects are disabled.
            sounds.play(UiSoundEffect.IM_RECEIVED)
            sounds.play(UiSoundEffect.TELEPORT)
            sounds.play(UiSoundEffect.ALERT, userInitiated = false)
            advanceUntilIdle()
            assertEquals(0, pool.playedStreamIds.size)
            assertEquals(0, bridge.focusRequestCount)

            // Explicit user-initiated preview plays when foregrounded and not in a call.
            sounds.play(UiSoundEffect.IM_RECEIVED, userInitiated = true)
            advanceUntilIdle()
            assertEquals(1, pool.playedStreamIds.size)
            assertEquals(1, bridge.focusRequestCount)
            assertEquals(1, bridge.focusAbandonCount)

            // Still blocked during a call or in background even when userInitiated = true.
            voiceActive = true
            sounds.play(UiSoundEffect.TELEPORT, userInitiated = true)
            voiceActive = false
            inForeground = false
            sounds.play(UiSoundEffect.TELEPORT, userInitiated = true)
            advanceUntilIdle()
            assertEquals(1, pool.playedStreamIds.size)
            assertEquals(1, bridge.focusRequestCount)
        }
    }

    @Test
    fun respectsVolumeThresholdAndUiMuteIndependentlyOfWorldMasterMute() = withTempDir { dir ->
        runTest {
            val bridge = FakeSystemAudioBridge()
            val coordinator = createCoordinator(
                bridge = bridge,
                isAppInForeground = { true },
                isVoiceActive = { false },
            )
            val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.001f, masterVolume = 1f))
            val pool = FakeUiSoundPoolHandle()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sounds = LocalUiSounds(
                scope = this,
                settings = settings,
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { pool },
                clockMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
            )

            // At threshold (<= 0.001f) -> suppressed.
            sounds.play(UiSoundEffect.IM_RECEIVED, userInitiated = true)
            // UI sounds disabled -> suppressed.
            settings.value = AudioSettings(masterMuted = false, uiSoundsOn = false, uiSoundsVolume = 0.8f)
            sounds.play(UiSoundEffect.IM_RECEIVED)
            advanceUntilIdle()

            assertEquals(0, pool.playedStreamIds.size)
            assertEquals(0, bridge.focusRequestCount)

            // World master muted with UI sounds enabled -> UI chimes stay active.
            settings.value = AudioSettings(masterMuted = true, uiSoundsOn = true, uiSoundsVolume = 0.8f)
            sounds.play(UiSoundEffect.IM_RECEIVED)
            advanceUntilIdle()

            assertEquals(1, pool.playedStreamIds.size)
            assertEquals(1, bridge.focusRequestCount)
            assertEquals(1, bridge.focusAbandonCount)
        }
    }

    @Test
    fun overlappingChimesShareSingleTransientFocusLeaseAndAbandonOnceAfterLastCompletes() = withTempDir { dir ->
        runTest {
            val bridge = FakeSystemAudioBridge()
            val coordinator = createCoordinator(
                bridge = bridge,
                isAppInForeground = { true },
                isVoiceActive = { false },
            )
            val pool = FakeUiSoundPoolHandle()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sounds = LocalUiSounds(
                scope = this,
                settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { pool },
                clockMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
            )

            // IM_RECEIVED = 290ms + 80ms = 370ms; FRIEND_ONLINE = 230ms + 80ms = 310ms.
            sounds.play(UiSoundEffect.IM_RECEIVED)
            sounds.play(UiSoundEffect.FRIEND_ONLINE)
            runCurrent()

            // Both overlapping chimes share a single transient focus request.
            assertEquals(1, bridge.focusRequestCount)
            assertEquals(0, bridge.focusAbandonCount)
            assertTrue(coordinator.isFocusHeld)
            assertEquals(2, coordinator.activeLeases)

            // Shorter chime (FRIEND_ONLINE) completes -> focus remains held for IM_RECEIVED.
            advanceTimeBy(LocalUiSounds.durationMsFor(UiSoundEffect.FRIEND_ONLINE) + LocalUiSounds.TAIL_PADDING_MS)
            runCurrent()
            assertEquals(1, bridge.focusRequestCount)
            assertEquals(0, bridge.focusAbandonCount)
            assertTrue(coordinator.isFocusHeld)
            assertEquals(1, coordinator.activeLeases)

            // Longer chime (IM_RECEIVED) completes -> focus abandoned exactly once.
            advanceUntilIdle()
            assertEquals(1, bridge.focusRequestCount)
            assertEquals(1, bridge.focusAbandonCount)
            assertFalse(coordinator.isFocusHeld)
            assertEquals(0, coordinator.activeLeases)
        }
    }

    @Test
    fun skipsPlaybackWithoutFocusLeakWhenRequestAudioFocusIsFailedOrDelayed() = withTempDir { dir ->
        runTest {
            val bridge = FakeSystemAudioBridge()
            val coordinator = createCoordinator(
                bridge = bridge,
                isAppInForeground = { true },
                isVoiceActive = { false },
            )
            val pool = FakeUiSoundPoolHandle()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sounds = LocalUiSounds(
                scope = this,
                settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { pool },
                clockMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
            )

            bridge.nextFocusResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
            sounds.play(UiSoundEffect.IM_RECEIVED)
            advanceUntilIdle()

            bridge.nextFocusResult = AudioManager.AUDIOFOCUS_REQUEST_DELAYED
            sounds.play(UiSoundEffect.TELEPORT)
            advanceUntilIdle()

            assertEquals(0, pool.playedStreamIds.size)
            assertEquals(2, bridge.focusRequestCount)
            assertEquals(0, bridge.focusAbandonCount)
            assertFalse(coordinator.isFocusHeld)
            assertEquals(0, coordinator.activeLeases)
        }
    }

    @Test
    fun backgroundTransitionCancelsActiveChimeAndAbandonsFocusExactlyOnce() = withTempDir { dir ->
        runTest {
            val bridge = FakeSystemAudioBridge()
            var inForeground = true
            val coordinator = createCoordinator(
                bridge = bridge,
                isAppInForeground = { inForeground },
                isVoiceActive = { false },
            )
            val pool = FakeUiSoundPoolHandle()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sounds = LocalUiSounds(
                scope = this,
                settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { pool },
                clockMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
            )

            sounds.play(UiSoundEffect.TELEPORT)
            runCurrent()
            assertEquals(1, pool.playedStreamIds.size)
            assertEquals(1, bridge.focusRequestCount)
            assertTrue(coordinator.isFocusHeld)

            // App moves to background mid-chime -> stops stream, cancels timer, and abandons focus once.
            inForeground = false
            sounds.onAppBackgrounded()
            advanceUntilIdle()

            assertEquals(pool.playedStreamIds.toList(), pool.stoppedStreams.toList())
            assertFalse(coordinator.isFocusHeld)
            assertEquals(0, coordinator.activeLeases)
            assertEquals(1, bridge.focusAbandonCount)
        }
    }

    @Test
    fun failsSafeWhenBridgeQueriesOrSoundPoolPlaybackThrow() = withTempDir { dir ->
        runTest {
            val bridge = FakeSystemAudioBridge().apply {
                throwOnGetAudioMode = true
                throwOnGetRingerMode = true
                throwOnGetInterruptionFilter = true
                throwOnIsSoundEffectsEnabled = true
            }
            val coordinator = createCoordinator(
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

            // Throwing SoundPool.play still releases transient focus lease immediately.
            bridge.throwOnRequestFocus = false
            val pool = FakeUiSoundPoolHandle(throwOnPlay = IllegalStateException("SoundPool failure"))
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sounds = LocalUiSounds(
                scope = this,
                settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { pool },
                clockMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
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
    }

    @Test
    fun uiChimeCoMixesWithActiveParcelMusicKeepingMediaGainedWithoutExternalFocusRequest() = withTempDir { dir ->
        runTest {
            val bridge = FakeSystemAudioBridge()
            val focusCoordinator = AppAudioFocusCoordinator(bridge)
            assertEquals(MediaFocusState.GAINED, focusCoordinator.setMediaPlaybackWanted(true))
            assertTrue(focusCoordinator.isMediaFocusHeld)

            val coordinator = createCoordinator(
                bridge = bridge,
                audioFocusCoordinator = focusCoordinator,
                isAppInForeground = { true },
                isVoiceActive = { false },
            )
            val pool = FakeUiSoundPoolHandle()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sounds = LocalUiSounds(
                scope = this,
                settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { pool },
                clockMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
            )

            sounds.play(UiSoundEffect.IM_RECEIVED)
            runCurrent()
            assertEquals(1, pool.playedStreamIds.size)
            assertEquals(0, bridge.focusRequestCount)
            assertEquals(MediaFocusState.GAINED, focusCoordinator.mediaFocusState.value)
            assertTrue(focusCoordinator.isMediaFocusHeld)

            advanceUntilIdle()
            assertEquals(0, bridge.focusRequestCount)
            assertEquals(0, bridge.focusAbandonCount)
            assertEquals(MediaFocusState.GAINED, focusCoordinator.mediaFocusState.value)
        }
    }

    @Test
    fun suppressesUiChimesWhileIncomingCallRingtoneFocusIsActive() = withTempDir { dir ->
        runTest {
            val bridge = FakeSystemAudioBridge()
            val focusCoordinator = AppAudioFocusCoordinator(bridge)
            val ringtoneOwner = Any()
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, focusCoordinator.requestRingtoneFocus(ringtoneOwner) {})
            assertTrue(focusCoordinator.isRingtoneFocusActive)

            val coordinator = createCoordinator(
                bridge = bridge,
                audioFocusCoordinator = focusCoordinator,
                isAppInForeground = { true },
                isVoiceActive = { false },
            )
            val pool = FakeUiSoundPoolHandle()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sounds = LocalUiSounds(
                scope = this,
                settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)),
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { pool },
                clockMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
            )

            sounds.play(UiSoundEffect.IM_RECEIVED)
            sounds.play(UiSoundEffect.ALERT, userInitiated = true)
            advanceUntilIdle()

            assertEquals(0, pool.playedStreamIds.size)
            assertEquals(0, bridge.focusRequestCount)
            focusCoordinator.abandonRingtoneFocus(ringtoneOwner)
        }
    }

    @Test
    fun userInitiatedPreviewBypassesSoundEffectsDisabledButNeverSilentVibrateOrDnd() {
        val bridge = FakeSystemAudioBridge().apply { soundEffectsEnabled = false }
        val coordinator = createCoordinator(
            bridge = bridge,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )

        assertTrue(coordinator.canPlay(UiSoundEffect.IM_RECEIVED, 0.7f, userInitiated = true))

        bridge.currentRingerMode = AudioManager.RINGER_MODE_SILENT
        assertFalse(coordinator.canPlay(UiSoundEffect.IM_RECEIVED, 0.7f, userInitiated = true))

        bridge.currentRingerMode = AudioManager.RINGER_MODE_VIBRATE
        assertFalse(coordinator.canPlay(UiSoundEffect.IM_RECEIVED, 0.7f, userInitiated = true))

        bridge.currentRingerMode = AudioManager.RINGER_MODE_NORMAL
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        assertFalse(coordinator.canPlay(UiSoundEffect.IM_RECEIVED, 0.7f, userInitiated = true))
    }

    @Test
    fun viewerHostAndSoundScreenWirePolicyCoordinatorContracts() {
        val rootDir = listOf(File("."), File("..")).first {
            File(it, "app/src/main/kotlin/app/linkpoint/viewer/ViewerHost.kt").exists()
        }
        val viewerHostSrc = File(rootDir, "app/src/main/kotlin/app/linkpoint/viewer/ViewerHost.kt").readText()
        assertTrue(viewerHostSrc.contains("isAppInForeground = { appInForeground.value }"))
        assertTrue(viewerHostSrc.contains("uiSounds.onAppBackgrounded()"))
        assertTrue(viewerHostSrc.contains("notificationTonePreview.stop()"))
        assertTrue(viewerHostSrc.contains("policyGate = systemAudioPolicyGate"))
        assertTrue(viewerHostSrc.contains("audioFocusCoordinator = audioFocusCoordinator"))
        assertTrue(viewerHostSrc.contains("incomingCallRingtone.isRinging.value"))
        assertTrue(viewerHostSrc.contains("audioFocusCoordinator.isRingtoneFocusActive"))
        assertTrue(
            viewerHostSrc.contains("onPlayAlertSound = { record -> foregroundAlertRouter.onNotificationPresented(record) }"),
        )
        assertTrue(viewerHostSrc.contains("uiSounds.play(effect)"))

        val soundScreenSrc = File(rootDir, "app/src/main/kotlin/app/linkpoint/viewer/ui/SoundScreen.kt").readText()
        assertTrue(soundScreenSrc.contains("host.uiSounds.playPreview(UiSoundEffect.IM_RECEIVED)"))
        assertTrue(soundScreenSrc.contains("host.uiSounds.playPreview(UiSoundEffect.TELEPORT)"))
        assertTrue(soundScreenSrc.contains("host.previewNotificationTone(channel)"))
        assertTrue(soundScreenSrc.contains("host.stopNotificationTonePreview()"))
        assertTrue(soundScreenSrc.contains("Lifecycle.Event.ON_PAUSE"))
    }
}
