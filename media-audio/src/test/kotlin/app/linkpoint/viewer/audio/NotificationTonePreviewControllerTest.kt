package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioManager
import android.os.Build
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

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
        var isNoisyReceiverRegistered = false
        private var onNoisyCallback: (() -> Unit)? = null
        var nextTonePreviewResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        private val activeVoiceTokens = LinkedHashSet<Long>()
        private val activeRingtoneTokens = LinkedHashSet<Long>()
        private val activeTonePreviewListeners = LinkedHashMap<Long, (Int) -> Unit>()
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
            val _ = activeRingtoneTokens.add(token)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonRingtoneFocus(token: Long) {
            if (activeRingtoneTokens.remove(token)) {
                ringtoneAbandonCount++
            }
        }

        override fun requestTonePreviewFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            tonePreviewRequestCount++
            if (nextTonePreviewResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeTonePreviewListeners.put(token, onFocusChange)
            }
            return nextTonePreviewResult
        }

        override fun abandonTonePreviewFocus(token: Long) {
            if (activeTonePreviewListeners.remove(token) != null) {
                tonePreviewAbandonCount++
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

        override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) {
            isNoisyReceiverRegistered = true
            onNoisyCallback = onNoisy
        }

        override fun unregisterAudioBecomingNoisyReceiver() {
            isNoisyReceiverRegistered = false
            onNoisyCallback = null
        }

        fun dispatchTonePreviewFocusLoss(change: Int) {
            activeTonePreviewListeners.values.lastOrNull()?.invoke(change)
        }

        fun dispatchAudioBecomingNoisy() {
            onNoisyCallback?.invoke()
        }
    }

    private class FakeTonePreviewBridge : NotificationTonePreviewController.TonePreviewPlayerBridge {
        var playCalls = 0
        var stopCalls = 0
        var lastPlayedUri: String? = null
        var currentlyPlaying = false
        var playResult = true
        val activeTokens = LinkedHashMap<Long, String?>()
        val stoppedTokens = mutableListOf<Long>()
        var onPlay: ((Long, String?) -> Unit)? = null
        var onStop: ((Long) -> Unit)? = null

        override fun play(
            token: Long,
            uriString: String?,
        ): Boolean {
            playCalls++
            lastPlayedUri = uriString
            onPlay?.invoke(token, uriString)
            if (playResult) {
                val _ = activeTokens.put(token, uriString)
                currentlyPlaying = true
            }
            return playResult
        }

        override fun stop(token: Long) {
            stoppedTokens += token
            if (activeTokens.remove(token) != null) {
                stopCalls++
                currentlyPlaying = activeTokens.isNotEmpty()
                onStop?.invoke(token)
            }
        }

        override fun isPlaying(token: Long): Boolean = currentlyPlaying && token in activeTokens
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

    @Test
    fun externalPermanentFocusLossDuringPreviewStopsPreviewAndKeepsParcelMediaPausedUntilRecovery() = runTest {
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
        assertEquals(1, focusBridge.mediaRequestCount)

        assertTrue(controller.preview("content://tone/external-loss"))
        assertTrue(controller.isPreviewing.value)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // External app takes AUDIOFOCUS_LOSS -> preview stops and parcel media stays PAUSED.
        focusBridge.dispatchTonePreviewFocusLoss(AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(controller.isPreviewing.value)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, focusBridge.mediaRequestCount)
        assertEquals(1, playerBridge.stopCalls)

        // Explicit user recovery restores parcel media focus.
        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertEquals(2, focusBridge.mediaRequestCount)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun supersededPreviewOrphanCleanupDoesNotStopNewerPreviewOrAbandonNewerFocus() = runTest {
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

        var nestedStarted = false
        var firstToken = -1L
        playerBridge.onPlay = { token, uri ->
            if (uri == "content://tone/first") {
                firstToken = token
                // Simulate a newer preview() interleaving while the first preview is in bridge.play().
                nestedStarted = controller.preview("content://tone/second")
            }
        }

        val firstResult = controller.preview("content://tone/first")
        assertFalse(firstResult)
        assertTrue(nestedStarted)
        assertTrue(controller.isPreviewing.value)
        assertTrue(coordinator.isTonePreviewFocusActive)
        assertFalse(firstToken in playerBridge.activeTokens)
        assertEquals(1, playerBridge.activeTokens.size)
        assertEquals("content://tone/second", playerBridge.activeTokens.values.single())

        controller.stop()
        assertFalse(controller.isPreviewing.value)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertTrue(playerBridge.activeTokens.isEmpty())
    }

    @Test
    fun previewRunsBridgePlayOffCallerThreadAndStopsCleanlyWhenCanceledMidStart() {
        val policyBridge = FakePolicyBridge()
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val playerBridge = FakeTonePreviewBridge()
        val playEntered = java.util.concurrent.CountDownLatch(1)
        val allowPlayFinish = java.util.concurrent.CountDownLatch(1)
        val stoppedAfterPlay = java.util.concurrent.CountDownLatch(1)
        val playThreadName = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val callerThreadName = Thread.currentThread().name

        playerBridge.onPlay = { _, _ ->
            playThreadName.set(Thread.currentThread().name)
            playEntered.countDown()
            assertTrue(allowPlayFinish.await(5, java.util.concurrent.TimeUnit.SECONDS))
        }
        playerBridge.onStop = { _ ->
            stoppedAfterPlay.countDown()
        }

        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "tone-preview-io-test")
        }
        val ioDispatcher = executor.asCoroutineDispatcher()
        val controllerScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + ioDispatcher)
        try {
            val controller = NotificationTonePreviewController(
                scope = controllerScope,
                policyGate = SystemAudioPolicyGate(policyBridge),
                audioFocusCoordinator = coordinator,
                isAppInForeground = { true },
                isVoiceOrRingingActive = { false },
                bridge = playerBridge,
                ioDispatcher = ioDispatcher,
            )

            assertTrue(controller.preview("content://tone/async-cancel"))
            assertTrue("bridge.play should start on IO dispatcher", playEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(
                "bridge.play must execute off caller thread",
                playThreadName.get() != null && playThreadName.get() != callerThreadName,
            )

            // Cancel while bridge.play is still in flight on IO.
            controller.stop()
            allowPlayFinish.countDown()

            assertTrue(
                "Canceled mid-start preview must stop ringtone immediately",
                stoppedAfterPlay.await(5, java.util.concurrent.TimeUnit.SECONDS),
            )
            assertFalse(controller.isPreviewing.value)
            assertFalse(coordinator.isTonePreviewFocusActive)
            assertTrue("Canceled mid-start preview must stop ringtone immediately", playerBridge.activeTokens.isEmpty())
            assertEquals(1, focusBridge.tonePreviewAbandonCount)
        } finally {
            controllerScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            ioDispatcher.close()
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun externalTransientFocusLossDuringPreviewStopsPreviewAndDefersParcelMediaRestoreUntilGain() = runTest {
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
        assertEquals(1, focusBridge.mediaRequestCount)

        assertTrue(controller.preview("content://tone/transient-loss"))
        assertTrue(controller.isPreviewing.value)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // External AUDIOFOCUS_LOSS_TRANSIENT stops preview and keeps parcel media PAUSED.
        focusBridge.dispatchTonePreviewFocusLoss(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(controller.isPreviewing.value)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, playerBridge.stopCalls)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, focusBridge.mediaRequestCount)
        assertEquals(0, focusBridge.tonePreviewAbandonCount)

        // Delayed AUDIOFOCUS_GAIN abandons the parked preview token and restores parcel media.
        focusBridge.dispatchTonePreviewFocusLoss(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(1, focusBridge.tonePreviewAbandonCount)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(2, focusBridge.mediaRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertFalse(controller.isPreviewing.value)
    }

    @Test
    fun externalTransientFocusLossEscalatingToPermanentLossDuringPreviewKeepsParcelMediaPausedUntilRecovery() = runTest {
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
        assertTrue(controller.preview("content://tone/transient-to-perm"))
        assertTrue(controller.isPreviewing.value)

        focusBridge.dispatchTonePreviewFocusLoss(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(controller.isPreviewing.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(0, focusBridge.tonePreviewAbandonCount)

        // Escalation to AUDIOFOCUS_LOSS abandons parked token and requires explicit recovery.
        focusBridge.dispatchTonePreviewFocusLoss(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(1, focusBridge.tonePreviewAbandonCount)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, focusBridge.mediaRequestCount)

        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertEquals(2, focusBridge.mediaRequestCount)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun audioBecomingNoisyStopsNotificationTonePreviewImmediatelyAndReleasesFocus() = runTest {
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

        assertTrue(controller.preview("content://tone/noisy"))
        assertTrue(controller.isPreviewing.value)
        assertTrue(coordinator.isTonePreviewFocusActive)
        assertTrue(focusBridge.isNoisyReceiverRegistered)

        focusBridge.dispatchAudioBecomingNoisy()

        assertFalse(controller.isPreviewing.value)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertFalse(focusBridge.isNoisyReceiverRegistered)
        assertEquals(1, playerBridge.stopCalls)
        assertEquals(1, focusBridge.tonePreviewAbandonCount)

        // Parcel media was idle and must not be marked permanently lost.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
    }

    @Test
    fun onSystemAudioPolicyChangedStopsActivePreviewAcrossBlockedPoliciesAndIgnoresAllowedUpdates() = runTest {
        val blockedTransitions: List<Pair<String, (FakePolicyBridge) -> Unit>> = listOf(
            "silent" to { it.currentRingerMode = AudioManager.RINGER_MODE_SILENT },
            "vibrate" to { it.currentRingerMode = AudioManager.RINGER_MODE_VIBRATE },
            "dnd" to { it.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_NONE },
            "in_call" to { it.currentAudioMode = AudioManager.MODE_IN_CALL },
        )

        for ((label, applyBlock) in blockedTransitions) {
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
            assertTrue("expected preview start for $label", controller.preview("content://tone/$label"))
            assertTrue(controller.isPreviewing.value)
            assertTrue(coordinator.isTonePreviewFocusActive)
            assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

            // Policy update while still allowed (including touch sound effects toggled off) must not stop playback.
            policyBridge.soundEffectsEnabled = false
            controller.onSystemAudioPolicyChanged()
            assertTrue("touch sounds toggle must not stop preview for $label", controller.isPreviewing.value)
            assertEquals(0, playerBridge.stopCalls)
            assertEquals(0, focusBridge.tonePreviewAbandonCount)

            // Transition to blocked OS audio policy stops active preview immediately and abandons focus once.
            applyBlock(policyBridge)
            controller.onSystemAudioPolicyChanged()
            assertFalse("preview should stop on $label", controller.isPreviewing.value)
            assertFalse(coordinator.isTonePreviewFocusActive)
            assertEquals(1, playerBridge.stopCalls)
            assertEquals(1, focusBridge.tonePreviewAbandonCount)
            assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

            // Subsequent policy updates while already idle remain no-ops.
            controller.onSystemAudioPolicyChanged()
            assertEquals(1, playerBridge.stopCalls)
            assertEquals(1, focusBridge.tonePreviewAbandonCount)
        }
    }

    @Test
    fun defersPreviewWhilePolicyCacheIsColdAndStartsWhenWarmedWithinWindow() = runTest {
        val pendingRefreshTasks = ArrayList<Runnable>()
        val manualExecutor = Executor { runnable ->
            val _ = pendingRefreshTasks.add(runnable)
        }
        val policyBridge = SystemAudioPolicyGate.AndroidPolicyBridge(
            audioModeProvider = { AudioManager.MODE_NORMAL },
            ringerModeProvider = { AudioManager.RINGER_MODE_NORMAL },
            interruptionFilterProvider = { NotificationManager.INTERRUPTION_FILTER_ALL },
            soundEffectsEnabledProvider = { false },
            clockMs = { testScheduler.currentTime },
            ttlMs = 2_000L,
            refreshExecutor = manualExecutor,
            sdkInt = Build.VERSION_CODES.S,
        )
        val policyGate = SystemAudioPolicyGate(policyBridge)
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val playerBridge = FakeTonePreviewBridge()
        val controller = NotificationTonePreviewController(
            scope = this,
            policyGate = policyGate,
            audioFocusCoordinator = coordinator,
            isAppInForeground = { true },
            isVoiceOrRingingActive = { false },
            bridge = playerBridge,
            pollIntervalMs = 100L,
            maxPreviewDurationMs = 1_000L,
        )

        assertFalse(policyGate.policyState.value.isCacheWarm)
        assertTrue(controller.preview("content://tone/cold-first"))
        // Replacement keeps only the latest deferred preview.
        assertTrue(controller.preview("content://tone/cold-second"))
        runCurrent()

        // While cache is still cold, nothing plays and no audio focus is requested.
        assertEquals(0, playerBridge.playCalls)
        assertEquals(0, focusBridge.tonePreviewRequestCount)
        assertFalse(controller.isPreviewing.value)
        assertEquals(1, pendingRefreshTasks.size)

        // Warmup completes within the bounded replay window -> latest deferred preview plays.
        advanceTimeBy(100L)
        pendingRefreshTasks.removeAt(0).run()
        runCurrent()

        assertTrue(policyGate.policyState.value.isCacheWarm)
        assertEquals(1, playerBridge.playCalls)
        assertEquals("content://tone/cold-second", playerBridge.lastPlayedUri)
        assertTrue(controller.isPreviewing.value)
        assertEquals(1, focusBridge.tonePreviewRequestCount)

        controller.stop()
    }

    @Test
    fun deferredPreviewCancelsOnBlockedOsPolicyTimeoutBackgroundStopOrVoiceRingtone() = runTest {
        fun newColdSetup(
            ringerMode: () -> Int = { AudioManager.RINGER_MODE_NORMAL },
            interruptionFilter: () -> Int = { NotificationManager.INTERRUPTION_FILTER_ALL },
            audioMode: () -> Int = { AudioManager.MODE_NORMAL },
            inForeground: () -> Boolean = { true },
            voiceOrRinging: () -> Boolean = { false },
        ): Triple<ArrayList<Runnable>, FakeTonePreviewBridge, Pair<AppAudioFocusCoordinator, NotificationTonePreviewController>> {
            val pendingRefreshTasks = ArrayList<Runnable>()
            val policyBridge = SystemAudioPolicyGate.AndroidPolicyBridge(
                audioModeProvider = audioMode,
                ringerModeProvider = ringerMode,
                interruptionFilterProvider = interruptionFilter,
                soundEffectsEnabledProvider = { true },
                clockMs = { testScheduler.currentTime },
                ttlMs = 2_000L,
                refreshExecutor = Executor { runnable ->
                    val _ = pendingRefreshTasks.add(runnable)
                },
                sdkInt = Build.VERSION_CODES.S,
            )
            val focusCoordinator = AppAudioFocusCoordinator(FakeFocusBridge())
            val playerBridge = FakeTonePreviewBridge()
            val controller = NotificationTonePreviewController(
                scope = this,
                policyGate = SystemAudioPolicyGate(policyBridge),
                audioFocusCoordinator = focusCoordinator,
                isAppInForeground = inForeground,
                isVoiceOrRingingActive = voiceOrRinging,
                bridge = playerBridge,
            )
            return Triple(pendingRefreshTasks, playerBridge, focusCoordinator to controller)
        }

        // 1. OS snapshot warms to Silent, Vibrate, DND, or Call mode -> suppressed.
        for ((ringer, filter, mode) in listOf(
            Triple(AudioManager.RINGER_MODE_SILENT, NotificationManager.INTERRUPTION_FILTER_ALL, AudioManager.MODE_NORMAL),
            Triple(AudioManager.RINGER_MODE_VIBRATE, NotificationManager.INTERRUPTION_FILTER_ALL, AudioManager.MODE_NORMAL),
            Triple(AudioManager.RINGER_MODE_NORMAL, NotificationManager.INTERRUPTION_FILTER_PRIORITY, AudioManager.MODE_NORMAL),
            Triple(AudioManager.RINGER_MODE_NORMAL, NotificationManager.INTERRUPTION_FILTER_ALL, AudioManager.MODE_IN_CALL),
        )) {
            val (tasks, player, pair) = newColdSetup(
                ringerMode = { ringer },
                interruptionFilter = { filter },
                audioMode = { mode },
            )
            val controller = pair.second
            assertTrue(controller.preview("content://tone/blocked"))
            runCurrent()
            tasks.removeAt(0).run()
            runCurrent()
            assertEquals(0, player.playCalls)
            assertFalse(controller.isPreviewing.value)
        }

        // 2. Replay window expires before warmup -> suppressed even when warmup arrives later.
        run {
            val (tasks, player, pair) = newColdSetup()
            val controller = pair.second
            assertTrue(controller.preview("content://tone/expired"))
            advanceTimeBy(NotificationTonePreviewController.DEFAULT_COLD_START_REPLAY_WINDOW_MS + 10L)
            runCurrent()
            tasks.removeAt(0).run()
            runCurrent()
            assertEquals(0, player.playCalls)
        }

        // 3. App backgrounds before warmup -> suppressed.
        run {
            var inForeground = true
            val (tasks, player, pair) = newColdSetup(inForeground = { inForeground })
            val controller = pair.second
            assertTrue(controller.preview("content://tone/bg"))
            runCurrent()
            inForeground = false
            tasks.removeAt(0).run()
            runCurrent()
            assertEquals(0, player.playCalls)
        }

        // 4. Explicit stop() before warmup -> suppressed.
        run {
            val (tasks, player, pair) = newColdSetup()
            val controller = pair.second
            assertTrue(controller.preview("content://tone/stopped"))
            runCurrent()
            controller.stop()
            tasks.removeAt(0).run()
            runCurrent()
            assertEquals(0, player.playCalls)
        }

        // 5. Ringtone focus activates (and even abandons) before warmup -> canceled immediately.
        run {
            val (tasks, player, pair) = newColdSetup()
            val (focusCoordinator, controller) = pair
            assertTrue(controller.preview("content://tone/ringtone"))
            runCurrent()
            val ringtoneOwner = Any()
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, focusCoordinator.requestRingtoneFocus(ringtoneOwner) {})
            runCurrent()
            focusCoordinator.abandonRingtoneFocus(ringtoneOwner)
            tasks.removeAt(0).run()
            runCurrent()
            assertEquals(0, player.playCalls)
        }
    }

    @Test
    fun previewAndStopExecuteFocusAndRingtoneIpcOffCallerThreadWithInjectedDispatcher() {
        val policyBridge = FakePolicyBridge()
        val callerThreadName = Thread.currentThread().name
        val requestThreads = java.util.concurrent.CopyOnWriteArrayList<String>()
        val abandonThreads = java.util.concurrent.CopyOnWriteArrayList<String>()
        val noisyThreads = java.util.concurrent.CopyOnWriteArrayList<String>()
        val stopThreads = java.util.concurrent.CopyOnWriteArrayList<String>()

        val focusBridge = object : AppAudioFocusCoordinator.FocusBridge {
            var tonePreviewRequestCount = 0
            var tonePreviewAbandonCount = 0
            private val activeTokens = LinkedHashSet<Long>()

            override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            override fun abandonVoiceFocus(token: Long) = Unit
            override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            override fun abandonMediaFocus(token: Long) = Unit

            override fun requestTonePreviewFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
                requestThreads += Thread.currentThread().name
                tonePreviewRequestCount++
                val _ = activeTokens.add(token)
                return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }

            override fun abandonTonePreviewFocus(token: Long) {
                abandonThreads += Thread.currentThread().name
                if (activeTokens.remove(token)) {
                    tonePreviewAbandonCount++
                }
            }

            override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) {
                noisyThreads += Thread.currentThread().name
            }

            override fun unregisterAudioBecomingNoisyReceiver() {
                noisyThreads += Thread.currentThread().name
            }
        }
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val playerBridge = FakeTonePreviewBridge().apply {
            onStop = { _ -> stopThreads += Thread.currentThread().name }
        }
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "tone-preview-ipc-worker")
        }
        val ioDispatcher = executor.asCoroutineDispatcher()
        val controllerScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + ioDispatcher)
        try {
            val controller = NotificationTonePreviewController(
                scope = controllerScope,
                policyGate = SystemAudioPolicyGate(policyBridge),
                audioFocusCoordinator = coordinator,
                isAppInForeground = { true },
                isVoiceOrRingingActive = { false },
                bridge = playerBridge,
                ioDispatcher = ioDispatcher,
            )

            assertTrue(controller.preview("content://tone/offload-ipc"))
            assertTrue("isPreviewing must update synchronously on caller thread", controller.isPreviewing.value)
            // Drain worker so preview completes.
            val _ = executor.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(1, focusBridge.tonePreviewRequestCount)
            assertEquals(1, playerBridge.playCalls)
            assertTrue(coordinator.isTonePreviewFocusActive)

            controller.stop()
            assertFalse("stop() must clear isPreviewing synchronously on caller thread", controller.isPreviewing.value)
            val _ = executor.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(1, focusBridge.tonePreviewAbandonCount)
            assertEquals(1, playerBridge.stopCalls)
            assertFalse(coordinator.isTonePreviewFocusActive)

            assertTrue("Expected focus request off caller thread", requestThreads.isNotEmpty() && requestThreads.all { it != callerThreadName })
            assertTrue("Expected focus abandon off caller thread", abandonThreads.isNotEmpty() && abandonThreads.all { it != callerThreadName })
            assertTrue("Expected noisy receiver registration off caller thread", noisyThreads.isNotEmpty() && noisyThreads.all { it != callerThreadName })
            assertTrue("Expected bridge.stop off caller thread", stopThreads.isNotEmpty() && stopThreads.all { it != callerThreadName })
        } finally {
            controllerScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            ioDispatcher.close()
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun rapidAlternatingPreviewAndStopAndInFlightFocusCancelNeverLeakFocusOrOrphanStreams() {
        val policyBridge = FakePolicyBridge()
        val focusEntered = java.util.concurrent.CountDownLatch(1)
        val allowFocusReturn = java.util.concurrent.CountDownLatch(1)
        val blockFirstFocus = java.util.concurrent.atomic.AtomicBoolean(true)

        val focusBridge = object : AppAudioFocusCoordinator.FocusBridge {
            val activeTokens = java.util.Collections.synchronizedSet(LinkedHashSet<Long>())
            val requestCount = java.util.concurrent.atomic.AtomicInteger(0)
            val abandonCount = java.util.concurrent.atomic.AtomicInteger(0)

            override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            override fun abandonVoiceFocus(token: Long) = Unit
            override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            override fun abandonMediaFocus(token: Long) = Unit

            override fun requestTonePreviewFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
                val _ = requestCount.incrementAndGet()
                if (blockFirstFocus.compareAndSet(true, false)) {
                    focusEntered.countDown()
                    assertTrue(allowFocusReturn.await(5, java.util.concurrent.TimeUnit.SECONDS))
                }
                val _ = activeTokens.add(token)
                return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }

            override fun abandonTonePreviewFocus(token: Long) {
                if (activeTokens.remove(token)) {
                    val _ = abandonCount.incrementAndGet()
                }
            }
        }
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val playerBridge = FakeTonePreviewBridge()
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "tone-preview-race-worker")
        }
        val ioDispatcher = executor.asCoroutineDispatcher()
        val controllerScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + ioDispatcher)
        try {
            val controller = NotificationTonePreviewController(
                scope = controllerScope,
                policyGate = SystemAudioPolicyGate(policyBridge),
                audioFocusCoordinator = coordinator,
                isAppInForeground = { true },
                isVoiceOrRingingActive = { false },
                bridge = playerBridge,
                ioDispatcher = ioDispatcher,
            )

            // 1) Cancel while requestTonePreviewFocus is in flight: must abandon lease and never call bridge.play.
            assertTrue(controller.preview("content://tone/canceled-during-focus"))
            assertTrue(focusEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            controller.stop()
            allowFocusReturn.countDown()
            val _ = executor.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS)

            assertEquals("Canceled play during focus request must never call bridge.play", 0, playerBridge.playCalls)
            assertFalse(controller.isPreviewing.value)
            assertFalse(coordinator.isTonePreviewFocusActive)
            assertTrue("No focus tokens may remain active", focusBridge.activeTokens.isEmpty())
            assertEquals(focusBridge.requestCount.get(), focusBridge.abandonCount.get())

            // 2) Rapid alternating preview() and stop() bursts: final state idle with zero leaked leases/streams.
            repeat(10) { idx ->
                assertTrue(controller.preview("content://tone/burst-$idx"))
                controller.stop()
            }
            val _ = executor.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS)

            assertFalse(controller.isPreviewing.value)
            assertFalse(coordinator.isTonePreviewFocusActive)
            assertTrue("No active ringtone tokens may remain", playerBridge.activeTokens.isEmpty())
            assertTrue("No focus tokens may remain active", focusBridge.activeTokens.isEmpty())
            assertEquals(focusBridge.requestCount.get(), focusBridge.abandonCount.get())
        } finally {
            controllerScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            ioDispatcher.close()
            val _ = executor.shutdownNow()
        }
    }
}
