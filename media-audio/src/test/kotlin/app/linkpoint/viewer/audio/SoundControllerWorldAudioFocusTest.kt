package app.linkpoint.viewer.audio

import android.media.AudioManager
import app.linkpoint.core.BackgroundPowerProfile
import app.linkpoint.core.audio.Listener
import app.linkpoint.core.audio.SoundAssets
import app.linkpoint.core.audio.SoundBackend
import app.linkpoint.core.audio.SoundEvent
import app.linkpoint.core.audio.SoundScene
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.voice.VoiceSessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class)
class SoundControllerWorldAudioFocusTest {

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        var mediaRequestCount = 0
        var mediaAbandonCount = 0
        var noisyRegisterCount = 0
        var noisyUnregisterCount = 0
        var isNoisyReceiverRegistered = false
        private var onNoisyCallback: (() -> Unit)? = null

        private val activeMediaListeners = LinkedHashMap<Long, (Int) -> Unit>()
        private val activeVoiceListeners = LinkedHashMap<Long, (Int) -> Unit>()
        private val activeMicListeners = LinkedHashMap<Long, (Int) -> Unit>()
        private val activeTonePreviewListeners = LinkedHashMap<Long, (Int) -> Unit>()

        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            val _ = activeVoiceListeners.put(token, onFocusChange)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonVoiceFocus(token: Long) {
            val _ = activeVoiceListeners.remove(token)
        }

        override fun requestMicCaptureFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            val _ = activeMicListeners.put(token, onFocusChange)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonMicCaptureFocus(token: Long) {
            val _ = activeMicListeners.remove(token)
        }

        override fun requestTonePreviewFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            val _ = activeTonePreviewListeners.put(token, onFocusChange)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonTonePreviewFocus(token: Long) {
            val _ = activeTonePreviewListeners.remove(token)
        }

        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            mediaRequestCount++
            val _ = activeMediaListeners.put(token, onFocusChange)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonMediaFocus(token: Long) {
            if (activeMediaListeners.remove(token) != null) {
                mediaAbandonCount++
            }
        }

        override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) {
            noisyRegisterCount++
            isNoisyReceiverRegistered = true
            onNoisyCallback = onNoisy
        }

        override fun unregisterAudioBecomingNoisyReceiver() {
            if (isNoisyReceiverRegistered) {
                noisyUnregisterCount++
                isNoisyReceiverRegistered = false
                onNoisyCallback = null
            }
        }

        fun dispatchMediaFocusChange(change: Int) {
            activeMediaListeners.values.lastOrNull()?.invoke(change)
        }

        fun dispatchAudioBecomingNoisy() {
            onNoisyCallback?.invoke()
        }
    }

    private class RecordingSoundBackend : SoundBackend {
        val playingChannels = LinkedHashSet<Int>()
        var suspendCalls = 0
        var resumeCalls = 0
        var isSuspended = false

        override fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float) {
            val _ = playingChannels.add(channel)
        }

        override fun setVolume(channel: Int, left: Float, right: Float) = Unit

        override fun stop(channel: Int) {
            val _ = playingChannels.remove(channel)
        }

        override fun suspend() {
            suspendCalls++
            isSuspended = true
            playingChannels.clear()
        }

        override fun resume() {
            resumeCalls++
            isSuspended = false
        }
    }

    private object AlwaysReadyAssets : SoundAssets {
        override fun request(soundId: UUID): Boolean = true
        override fun isReady(soundId: UUID): Boolean = true
    }

    @Test
    fun duckedScalesMasterVolumePausedSuspendsImmediatelyAndGainedResumesCleanly() = runTest {
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val backend = RecordingSoundBackend()
        val scene = SoundScene(backend = backend, assets = AlwaysReadyAssets)
        val onSuspendedCount = AtomicInteger(0)
        val outputController = SoundController.WorldAudioOutputController(
            scene = scene,
            backend = backend,
            onSuspended = { val _ = onSuspendedCount.incrementAndGet() },
        )

        val connectionState = MutableStateFlow(ConnectionState.CONNECTED)
        val powerProfile = MutableStateFlow(BackgroundPowerProfile.FOREGROUND)
        val settings = MutableStateFlow(
            AudioSettings(
                masterMuted = false,
                masterVolume = 1.0f,
                soundOn = true,
                soundVolume = 0.8f,
            ),
        )

        val wantedJob = backgroundScope.launch {
            SoundController.bindWorldAudioWanted(
                connectionState = connectionState,
                powerProfile = powerProfile,
                settings = settings,
                audioFocusCoordinator = coordinator,
            )
        }
        val outputJob = backgroundScope.launch {
            SoundController.bindWorldAudioFocusOutput(
                settings = settings,
                focusState = coordinator.worldAudioFocusState,
                outputController = outputController,
            )
        }
        runCurrent()

        // Active GAINED state: full configured volume, not suspended.
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        assertEquals(0.8f, scene.masterVolume, 0.0001f)
        assertFalse(outputController.isOutputSuspended)
        assertFalse(backend.isSuspended)

        // Start a 3D sound channel in SoundScene.
        scene.onEvent(
            SoundEvent.Trigger(
                soundId = UUID.randomUUID(),
                objectId = UUID.randomUUID(),
                ownerId = UUID.randomUUID(),
                position = Vec3(1f, 0f, 0f),
                gain = 1f,
            ),
        )
        scene.tick(Listener(Vec3.ZERO, Vec3(1f, 0f, 0f)), SceneStore())
        assertEquals(1, scene.activeChannels)
        assertEquals(1, backend.playingChannels.size)

        // DUCKED (e.g. voice call) -> masterVolume scaled by DUCK_VOLUME_MULTIPLIER (0.2f), still playing.
        val voiceOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
        runCurrent()
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        assertEquals(0.8f * AppAudioFocusCoordinator.DUCK_VOLUME_MULTIPLIER, scene.masterVolume, 0.0001f)
        assertFalse(outputController.isOutputSuspended)
        assertEquals(0, backend.suspendCalls)

        // Voice ends -> GAINED restores effectiveSoundVolume.
        coordinator.abandonVoiceFocus(voiceOwner, externalLoss = false)
        runCurrent()
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        assertEquals(0.8f, scene.masterVolume, 0.0001f)

        // PAUSED (e.g. mic capture) -> immediately suspends SoundScene and SoundBackend.
        val micOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestMicCaptureFocus(micOwner) {})
        runCurrent()
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        assertEquals(0f, scene.masterVolume, 0.0001f)
        assertTrue(outputController.isOutputSuspended)
        assertTrue(backend.isSuspended)
        assertEquals(1, backend.suspendCalls)
        assertEquals(1, onSuspendedCount.get())
        assertEquals(0, scene.activeChannels)
        assertTrue(backend.playingChannels.isEmpty())

        // Mic capture ends -> GAINED resumes backend and scene cleanly with full volume.
        coordinator.abandonMicCaptureFocus(micOwner)
        runCurrent()
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        assertEquals(0.8f, scene.masterVolume, 0.0001f)
        assertFalse(outputController.isOutputSuspended)
        assertFalse(backend.isSuspended)
        assertEquals(1, backend.resumeCalls)

        wantedJob.cancel()
        outputJob.cancel()
    }

    @Test
    fun worldAudioWantedLifecycleAndExplicitUserRecoveryAfterNoisyDisconnectAndExternalLoss() = runTest {
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val backend = RecordingSoundBackend()
        val scene = SoundScene(backend = backend, assets = AlwaysReadyAssets)
        val outputController = SoundController.WorldAudioOutputController(scene = scene, backend = backend)

        val connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
        val powerProfile = MutableStateFlow(BackgroundPowerProfile.FOREGROUND)
        val settings = MutableStateFlow(
            AudioSettings(
                masterMuted = false,
                masterVolume = 1.0f,
                soundOn = true,
                soundVolume = 0.8f,
                uiSoundsOn = true,
                uiSoundsVolume = 0.7f,
            ),
        )

        val wantedJob = backgroundScope.launch {
            SoundController.bindWorldAudioWanted(
                connectionState = connectionState,
                powerProfile = powerProfile,
                settings = settings,
                audioFocusCoordinator = coordinator,
            )
        }
        val outputJob = backgroundScope.launch {
            SoundController.bindWorldAudioFocusOutput(
                settings = settings,
                focusState = coordinator.worldAudioFocusState,
                outputController = outputController,
            )
        }
        runCurrent()

        // Disconnected -> worldAudioWanted is false and no OS focus requested.
        assertFalse(coordinator.isWorldAudioWanted)
        assertEquals(0, focusBridge.mediaRequestCount)
        assertFalse(focusBridge.isNoisyReceiverRegistered)

        // Connect in foreground with audible 3D sound -> acquires focus and registers noisy receiver.
        connectionState.value = ConnectionState.CONNECTED
        runCurrent()
        assertTrue(coordinator.isWorldAudioWanted)
        assertTrue(coordinator.isMediaFocusHeld)
        assertTrue(focusBridge.isNoisyReceiverRegistered)
        assertEquals(1, focusBridge.mediaRequestCount)

        // Headphone disconnect -> PAUSED, backend suspended, UI chime settings untouched.
        focusBridge.dispatchAudioBecomingNoisy()
        runCurrent()
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        assertTrue(backend.isSuspended)
        assertTrue(settings.value.uiSoundsOn)
        assertEquals(0.7f, settings.value.uiSoundsVolume, 0.0001f)

        // Unrelated settings change (UI chimes / music) must NOT auto-resume 3D world audio.
        settings.value = settings.value.copy(uiSoundsVolume = 0.5f, musicVolume = 0.4f)
        runCurrent()
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        assertTrue(backend.isSuspended)
        assertEquals(1, focusBridge.mediaRequestCount)

        // Adjusting 3D sound volume explicitly recovers focus.
        settings.value = settings.value.copy(soundVolume = 0.6f)
        runCurrent()
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        assertFalse(backend.isSuspended)
        assertEquals(0.6f, scene.masterVolume, 0.0001f)
        assertEquals(2, focusBridge.mediaRequestCount)

        // Permanent external AUDIOFOCUS_LOSS -> PAUSED, then master volume adjustment recovers focus.
        focusBridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        runCurrent()
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        assertTrue(backend.isSuspended)

        settings.value = settings.value.copy(masterVolume = 0.9f)
        runCurrent()
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        assertFalse(backend.isSuspended)
        assertEquals(0.54f, scene.masterVolume, 0.0001f)

        // Muting clears worldAudioWanted and unregisters noisy receiver; unmuting restores it.
        settings.value = settings.value.copy(masterMuted = true)
        runCurrent()
        assertFalse(coordinator.isWorldAudioWanted)
        assertFalse(focusBridge.isNoisyReceiverRegistered)

        settings.value = settings.value.copy(masterMuted = false)
        runCurrent()
        assertTrue(coordinator.isWorldAudioWanted)
        assertTrue(focusBridge.isNoisyReceiverRegistered)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // Backgrounding clears worldAudioWanted and unregisters noisy receiver.
        powerProfile.value = BackgroundPowerProfile.BACKGROUND_PAUSED
        runCurrent()
        assertFalse(coordinator.isWorldAudioWanted)
        assertFalse(focusBridge.isNoisyReceiverRegistered)

        wantedJob.cancel()
        outputJob.cancel()
    }

    @Test
    fun stereoPanTestDucksContinuousWorldAudioDuringSweepAndRestoresAfterward() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val backend = RecordingSoundBackend()
        val scene = SoundScene(backend = backend, assets = AlwaysReadyAssets)
        val outputController = SoundController.WorldAudioOutputController(scene = scene, backend = backend)

        val settings = MutableStateFlow(
            AudioSettings(
                masterMuted = false,
                masterVolume = 1.0f,
                soundOn = true,
                soundVolume = 0.8f,
            ),
        )
        val connectionState = MutableStateFlow(ConnectionState.CONNECTED)
        val powerProfile = MutableStateFlow(BackgroundPowerProfile.FOREGROUND)

        val wantedJob = testScope.backgroundScope.launch {
            SoundController.bindWorldAudioWanted(
                connectionState = connectionState,
                powerProfile = powerProfile,
                settings = settings,
                audioFocusCoordinator = coordinator,
            )
        }
        val outputJob = testScope.backgroundScope.launch {
            SoundController.bindWorldAudioFocusOutput(
                settings = settings,
                focusState = coordinator.worldAudioFocusState,
                outputController = outputController,
            )
        }
        testScope.runCurrent()

        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        assertEquals(0.8f, scene.masterVolume, 0.0001f)

        val sweepGate = CompletableDeferred<Unit>()
        val activeJob = AtomicReference<Job?>(null)
        val activeFocusCleanup = AtomicReference<(() -> Unit)?>(null)
        val job = SoundController.playStereoPanTest(
            cfg = settings.value,
            scope = testScope,
            activeJob = activeJob,
            dispatcher = dispatcher,
            audioFocusCoordinator = coordinator,
            activeFocusCleanup = activeFocusCleanup,
        ) {
            sweepGate.await()
        }
        assertNotNull(job)
        testScope.runCurrent()

        // While stereo pan test plays on TONE_PREVIEW, continuous 3D world audio is ducked.
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        assertEquals(0.8f * AppAudioFocusCoordinator.DUCK_VOLUME_MULTIPLIER, scene.masterVolume, 0.0001f)
        assertFalse(backend.isSuspended)

        // Sweep finishes -> continuous 3D world audio returns to full configured volume.
        val _ = sweepGate.complete(Unit)
        testScope.runCurrent()
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        assertEquals(0.8f, scene.masterVolume, 0.0001f)

        wantedJob.cancel()
        outputJob.cancel()
    }

    @Test
    fun backgroundAndFocusPauseComposeCleanlyWhileSpatialVoiceTicksContinueRunning() = runTest {
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val backend = RecordingSoundBackend()
        val scene = SoundScene(backend = backend, assets = AlwaysReadyAssets)
        val outputController = SoundController.WorldAudioOutputController(scene = scene, backend = backend)

        val connectionState = MutableStateFlow(ConnectionState.CONNECTED)
        val powerProfile = MutableStateFlow(BackgroundPowerProfile.FOREGROUND)
        val voiceState = MutableStateFlow(VoiceSessionState.CONNECTED)
        val isSpatialChannel = MutableStateFlow(true)
        val settings = MutableStateFlow(
            AudioSettings(masterMuted = false, masterVolume = 1.0f, soundOn = true, soundVolume = 0.8f),
        )

        val voiceSpatialTicks = AtomicInteger(0)
        val wantedJob = backgroundScope.launch {
            SoundController.bindWorldAudioWanted(
                connectionState = connectionState,
                powerProfile = powerProfile,
                settings = settings,
                audioFocusCoordinator = coordinator,
            )
        }
        val outputJob = backgroundScope.launch {
            SoundController.bindWorldAudioFocusOutput(
                settings = settings,
                focusState = coordinator.worldAudioFocusState,
                outputController = outputController,
            )
        }
        val tickJob = backgroundScope.launch {
            SoundController.runTickLoop(
                powerProfile = powerProfile,
                voiceState = voiceState,
                isSpatialChannel = isSpatialChannel,
                foregroundTickMs = 25L,
                onSuspend = {
                    val _ = coordinator.setWorldAudioWanted(false)
                    outputController.setBackgroundSuspended(true)
                },
                onResume = {
                    val cfg = settings.value
                    val wanted = SoundController.shouldWantWorldAudio(connectionState.value, powerProfile.value, cfg)
                    val focus = coordinator.setWorldAudioWanted(wanted)
                    outputController.resumeFromBackground(cfg, focus)
                },
                onFullTick = {
                    val _ = voiceSpatialTicks.incrementAndGet()
                },
                onVoiceSpatialTick = {
                    val _ = voiceSpatialTicks.incrementAndGet()
                },
            )
        }
        runCurrent()

        // Pause 3D world audio via Telecom voice hold in foreground: output suspends, voice ticks continue.
        coordinator.setTelecomVoiceActive(true)
        coordinator.setTelecomVoiceHeld(true)
        runCurrent()
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        assertTrue(outputController.isOutputSuspended)
        assertEquals(1, backend.suspendCalls)

        val ticksBeforePausedWindow = voiceSpatialTicks.get()
        advanceTimeBy(100L)
        runCurrent()
        assertTrue(
            "Spatial voice updates must keep running while 3D world audio is focus-paused",
            voiceSpatialTicks.get() > ticksBeforePausedWindow,
        )

        // Background while focus-paused: no double-suspend, stays suspended even though worldAudioWanted clears.
        powerProfile.value = BackgroundPowerProfile.BACKGROUND_PAUSED.copy(backgroundVoiceSpatialTickMs = 30L)
        runCurrent()
        assertTrue(outputController.isOutputSuspended)
        assertEquals(1, backend.suspendCalls)
        assertEquals(0, backend.resumeCalls)

        val ticksBeforeBgWindow = voiceSpatialTicks.get()
        advanceTimeBy(120L)
        runCurrent()
        assertTrue(
            "Spatial voice updates must keep running while backgrounded during spatial voice call",
            voiceSpatialTicks.get() > ticksBeforeBgWindow,
        )

        // Return to foreground while Telecom hold is still active: stays suspended until hold ends.
        powerProfile.value = BackgroundPowerProfile.FOREGROUND
        runCurrent()
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        assertTrue(outputController.isOutputSuspended)
        assertEquals(0, backend.resumeCalls)

        // Hold ends -> worldAudioFocusState moves to DUCKED -> backend resumes at ducked volume.
        coordinator.setTelecomVoiceHeld(false)
        runCurrent()
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        assertFalse(outputController.isOutputSuspended)
        assertEquals(1, backend.resumeCalls)
        assertEquals(0.8f * AppAudioFocusCoordinator.DUCK_VOLUME_MULTIPLIER, scene.masterVolume, 0.0001f)

        tickJob.cancel()
        wantedJob.cancel()
        outputJob.cancel()
    }

    @Test
    fun muteWhenMinimizedImmediatelySuspendsWorldAudioAndReleasesFocusBeforeAgentPause() = runTest {
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val backend = RecordingSoundBackend()
        val scene = SoundScene(backend = backend, assets = AlwaysReadyAssets)
        val onSuspendedCount = AtomicInteger(0)
        val outputController = SoundController.WorldAudioOutputController(
            scene = scene,
            backend = backend,
            onSuspended = { val _ = onSuspendedCount.incrementAndGet() },
        )

        val connectionState = MutableStateFlow(ConnectionState.CONNECTED)
        val powerProfile = MutableStateFlow(BackgroundPowerProfile.FOREGROUND)
        val appInForeground = MutableStateFlow(true)
        val settings = MutableStateFlow(
            AudioSettings(
                masterMuted = false,
                masterVolume = 1.0f,
                muteWhenMinimized = true,
                soundOn = true,
                soundVolume = 0.8f,
            ),
        )

        val wantedJob = backgroundScope.launch {
            SoundController.bindWorldAudioWanted(
                connectionState = connectionState,
                powerProfile = powerProfile,
                settings = settings,
                audioFocusCoordinator = coordinator,
                appInForeground = appInForeground,
            )
        }
        val outputJob = backgroundScope.launch {
            SoundController.bindWorldAudioFocusOutput(
                settings = settings,
                focusState = coordinator.worldAudioFocusState,
                outputController = outputController,
                appInForeground = appInForeground,
            )
        }
        runCurrent()

        // Active in foreground.
        assertTrue(SoundController.shouldWantWorldAudio(ConnectionState.CONNECTED, BackgroundPowerProfile.FOREGROUND, settings.value, appInForeground = true))
        assertEquals(1, focusBridge.mediaRequestCount)
        assertEquals(0, focusBridge.mediaAbandonCount)
        assertFalse(outputController.isOutputSuspended)
        assertEquals(0.8f, scene.masterVolume, 0.0001f)

        // App leaves foreground while powerProfile is STILL FOREGROUND (before 10s AgentPause delay).
        appInForeground.value = false
        runCurrent()
        assertFalse(SoundController.shouldWantWorldAudio(ConnectionState.CONNECTED, BackgroundPowerProfile.FOREGROUND, settings.value, appInForeground = false))
        assertEquals("World audio focus must be released immediately on minimize", 1, focusBridge.mediaAbandonCount)
        assertTrue("3D output must suspend immediately on minimize", outputController.isOutputSuspended)
        assertTrue(backend.isSuspended)
        assertEquals(1, backend.suspendCalls)
        assertEquals(1, onSuspendedCount.get())
        assertEquals(0f, scene.masterVolume, 0.0001f)
        assertFalse(scene.enabled)

        // Return to foreground: world audio focus is re-acquired and 3D output resumes cleanly.
        appInForeground.value = true
        runCurrent()
        assertEquals(2, focusBridge.mediaRequestCount)
        assertFalse(outputController.isOutputSuspended)
        assertFalse(backend.isSuspended)
        assertEquals(1, backend.resumeCalls)
        assertEquals(0.8f, scene.masterVolume, 0.0001f)
        assertTrue(scene.enabled)

        wantedJob.cancel()
        outputJob.cancel()
    }

    @Test
    fun muteWhenMinimizedDisabledKeepsWorldAudioActiveWhenBackgroundedBeforeAgentPause() = runTest {
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val backend = RecordingSoundBackend()
        val scene = SoundScene(backend = backend, assets = AlwaysReadyAssets)
        val outputController = SoundController.WorldAudioOutputController(
            scene = scene,
            backend = backend,
        )

        val connectionState = MutableStateFlow(ConnectionState.CONNECTED)
        val powerProfile = MutableStateFlow(BackgroundPowerProfile.FOREGROUND)
        val appInForeground = MutableStateFlow(true)
        val settings = MutableStateFlow(
            AudioSettings(
                masterMuted = false,
                masterVolume = 1.0f,
                muteWhenMinimized = false,
                soundOn = true,
                soundVolume = 0.8f,
            ),
        )

        val wantedJob = backgroundScope.launch {
            SoundController.bindWorldAudioWanted(
                connectionState = connectionState,
                powerProfile = powerProfile,
                settings = settings,
                audioFocusCoordinator = coordinator,
                appInForeground = appInForeground,
            )
        }
        val outputJob = backgroundScope.launch {
            SoundController.bindWorldAudioFocusOutput(
                settings = settings,
                focusState = coordinator.worldAudioFocusState,
                outputController = outputController,
                appInForeground = appInForeground,
            )
        }
        runCurrent()

        appInForeground.value = false
        runCurrent()

        assertTrue(SoundController.shouldWantWorldAudio(ConnectionState.CONNECTED, BackgroundPowerProfile.FOREGROUND, settings.value, appInForeground = false))
        assertEquals(0, focusBridge.mediaAbandonCount)
        assertFalse(outputController.isOutputSuspended)
        assertFalse(backend.isSuspended)
        assertEquals(0.8f, scene.masterVolume, 0.0001f)
        assertTrue(scene.enabled)

        wantedJob.cancel()
        outputJob.cancel()
    }

    @Test
    fun muteWhenMinimizedSuspends3dOutputImmediatelyWhileKeepingActiveSpatialVoiceCallRunning() = runTest {
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val backend = RecordingSoundBackend()
        val scene = SoundScene(backend = backend, assets = AlwaysReadyAssets)
        val outputController = SoundController.WorldAudioOutputController(
            scene = scene,
            backend = backend,
        )

        val connectionState = MutableStateFlow(ConnectionState.CONNECTED)
        val powerProfile = MutableStateFlow(BackgroundPowerProfile.FOREGROUND)
        val appInForeground = MutableStateFlow(true)
        val voiceState = MutableStateFlow(VoiceSessionState.CONNECTED)
        val isSpatialChannel = MutableStateFlow(true)
        val settings = MutableStateFlow(AudioSettings(muteWhenMinimized = true, soundVolume = 0.8f))
        val voiceSpatialTicks = AtomicInteger(0)

        val voiceOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})

        val wantedJob = backgroundScope.launch {
            SoundController.bindWorldAudioWanted(
                connectionState = connectionState,
                powerProfile = powerProfile,
                settings = settings,
                audioFocusCoordinator = coordinator,
                appInForeground = appInForeground,
            )
        }
        val outputJob = backgroundScope.launch {
            SoundController.bindWorldAudioFocusOutput(
                settings = settings,
                focusState = coordinator.worldAudioFocusState,
                outputController = outputController,
                appInForeground = appInForeground,
            )
        }
        val tickJob = backgroundScope.launch {
            SoundController.runTickLoop(
                powerProfile = powerProfile,
                voiceState = voiceState,
                isSpatialChannel = isSpatialChannel,
                foregroundTickMs = 25L,
                onSuspend = { outputController.setBackgroundSuspended(true) },
                onResume = { outputController.resumeFromBackground(settings.value, coordinator.worldAudioFocusState.value, appInForeground.value) },
                onFullTick = { val _ = voiceSpatialTicks.incrementAndGet() },
                onVoiceSpatialTick = { val _ = voiceSpatialTicks.incrementAndGet() },
            )
        }
        runCurrent()

        // Active voice call ducks world audio in foreground.
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        assertFalse(outputController.isOutputSuspended)

        // Minimize app -> 3D world audio suspends immediately, voice call spatial ticks keep running.
        appInForeground.value = false
        powerProfile.value = BackgroundPowerProfile.BACKGROUND_PAUSED.copy(backgroundVoiceSpatialTickMs = 30L)
        runCurrent()
        assertTrue(outputController.isOutputSuspended)
        assertTrue(backend.isSuspended)

        val ticksBefore = voiceSpatialTicks.get()
        advanceTimeBy(120L)
        runCurrent()
        assertTrue(
            "Spatial voice ticks must keep running while minimized with muteWhenMinimized enabled",
            voiceSpatialTicks.get() > ticksBefore,
        )

        // Return to foreground -> 3D world audio resumes at ducked volume while voice call is still active.
        appInForeground.value = true
        powerProfile.value = BackgroundPowerProfile.FOREGROUND
        runCurrent()
        assertFalse(outputController.isOutputSuspended)
        assertFalse(backend.isSuspended)
        assertEquals(0.8f * AppAudioFocusCoordinator.DUCK_VOLUME_MULTIPLIER, scene.masterVolume, 0.0001f)

        coordinator.abandonVoiceFocus(voiceOwner, externalLoss = false)
        tickJob.cancel()
        wantedJob.cancel()
        outputJob.cancel()
    }
}
