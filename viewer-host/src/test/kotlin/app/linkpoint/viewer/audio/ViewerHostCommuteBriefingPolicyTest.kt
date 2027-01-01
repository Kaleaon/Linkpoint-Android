package app.linkpoint.viewer.audio

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitState
import app.linkpoint.core.chat.ChatDigestMessage
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.ChatDigestUiState
import app.linkpoint.viewer.chat.ChatIntelligenceController
import app.linkpoint.viewer.clearActiveGridCachesLocked
import app.linkpoint.viewer.clearAllGridCachesLocked
import app.linkpoint.viewer.clearSessionTransientStateImpl
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.masterMuted
import app.linkpoint.viewer.data.spokenReadoutEnabled
import app.linkpoint.viewer.data.spokenReadoutHeadsetOnly
import app.linkpoint.viewer.data.syncAndroidDndToBusy
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class ViewerHostCommuteBriefingPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Before
    fun setUp() {
        ShadowTextToSpeech.addLanguageAvailability(Locale.getDefault())
        ShadowTextToSpeech.addLanguageAvailability(Locale.US)
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
    }

    private fun countNoisyReceivers(app: Application): Int = Shadows.shadowOf(app).registeredReceivers.count { wrapper ->
        wrapper.intentFilter?.hasAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY) == true
    }

    private suspend fun awaitSpokenReadoutCondition(
        host: ViewerHost,
        what: String,
        timeoutMs: Long = 3_000L,
        predicate: (SpokenReadoutState) -> Boolean,
    ) {
        try {
            withTimeout(timeoutMs) {
                while (!predicate(host.spokenReadout.state.value)) {
                    Thread.yield()
                    yield()
                }
            }
        } catch (_: TimeoutCancellationException) {
            throw AssertionError(
                "Timed out after ${timeoutMs}ms awaiting $what (last value=${host.spokenReadout.state.value})",
            )
        }
    }

    private suspend fun completeShadowTtsInit(host: ViewerHost, previousTts: TextToSpeech?): TextToSpeech {
        val _ = host.spokenReadout.state.awaitState(
            timeoutMs = 3_000L,
            what = "TTS engine starts initializing",
        ) { it.engineStatus != SpokenReadoutEngineStatus.UNINITIALIZED }
        val instance = withTimeout(3_000L) {
            while (true) {
                val candidate = ShadowTextToSpeech.getLastTextToSpeechInstance()
                if (candidate != null && candidate !== previousTts && Shadows.shadowOf(candidate).onInitListener != null) {
                    return@withTimeout candidate
                }
                Thread.yield()
                yield()
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }
        Thread.yield()
        withTimeout(3_000L) {
            while (host.spokenReadout.state.value.engineStatus == SpokenReadoutEngineStatus.INITIALIZING) {
                Shadows.shadowOf(instance).onInitListener?.onInit(TextToSpeech.SUCCESS)
                if (host.spokenReadout.state.value.engineStatus != SpokenReadoutEngineStatus.INITIALIZING) {
                    break
                }
                Thread.yield()
                yield()
            }
        }
        return instance
    }

    @Test
    fun systemAudioPolicyGateStaysObservingDuringActiveBackgroundBriefing() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("viewer_host_commute_briefing_policy_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))
        try {
            // Ensure UI surface, live spoken readout, and DND presence sync are all off.
            assertFalse(host.uiAudioSurfaceActive.value)
            assertFalse(host.audioSettings.value.spokenReadoutEnabled)
            assertFalse(host.syncAndroidDndToBusy.value)
            assertFalse(host.commuteBriefingController.state.value.isActive)

            // Transition foreground -> background with live readout & DND sync off so policy gate stops observing.
            host.lifecycleTracker.onActivityStarted()
            host.lifecycleTracker.onActivityStopped()
            assertFalse(host.uiAudioSurfaceActive.value)
            val _ = host.systemAudioPolicyGate.isObservingState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate stops observing in background",
            ) { !it }
            assertFalse(host.systemAudioPolicyGate.isObserving)

            // Start a background Spoken Briefing while 3D masterMuted is true and live readout is off.
            host.setAudio { it.copy(masterMuted = true) }
            assertTrue(host.audioSettings.value.masterMuted)
            assertTrue(host.commuteBriefingController.startOrResume())
            assertTrue(host.commuteBriefingController.state.value.isActive)

            // Reactive collector must start observing OS audio policy while briefing is active.
            val _ = host.systemAudioPolicyGate.isObservingState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate starts observing during background briefing",
            ) { it }
            assertTrue(host.systemAudioPolicyGate.isObserving)

            // Backgrounding again while briefing is active must keep observing.
            host.lifecycleTracker.onActivityStarted()
            host.lifecycleTracker.onActivityStopped()
            assertFalse(host.uiAudioSurfaceActive.value)
            assertTrue(host.systemAudioPolicyGate.isObserving)

            // Stopping the briefing while UI/live readout/DND sync are all false must stop observing.
            host.commuteBriefingController.stop()
            assertFalse(host.commuteBriefingController.state.value.isActive)
            val _ = host.systemAudioPolicyGate.isObservingState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate stops observing after briefing stops",
            ) { !it }
            assertFalse(host.systemAudioPolicyGate.isObserving)
        } finally {
            host.close()
        }
    }

    @Test
    fun coldBackgroundBriefingStartsOnFirstTapAndPlaysOncePolicyGateWarms() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("viewer_host_commute_briefing_cold_start_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))
        try {
            assertFalse(host.uiAudioSurfaceActive.value)
            assertFalse(host.audioSettings.value.spokenReadoutEnabled)
            assertFalse(host.syncAndroidDndToBusy.value)

            // Transition foreground -> background so SystemAudioPolicyGate stops observing and goes cold.
            host.lifecycleTracker.onActivityStarted()
            host.lifecycleTracker.onActivityStopped()
            val _ = host.systemAudioPolicyGate.isObservingState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate stops observing in background",
            ) { !it }
            assertFalse(host.systemAudioPolicyGate.isObserving)
            assertFalse(host.systemAudioPolicyGate.policyState.value.isCacheWarm)

            // First background tap must accept the briefing, keep isActive true, warm the gate, and start speaking.
            val previousTts = ShadowTextToSpeech.getLastTextToSpeechInstance()
            assertTrue(host.commuteBriefingController.startOrResume())
            assertTrue(host.commuteBriefingController.state.value.isActive)
            assertTrue(host.commuteBriefingController.state.value.isPlaying)

            val _ = completeShadowTtsInit(host, previousTts)
            val _ = host.systemAudioPolicyGate.policyState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate warms cache for cold background briefing",
            ) { it.isCacheWarm }
            assertTrue(host.systemAudioPolicyGate.isObserving)

            val _ = host.spokenReadout.state.awaitState(
                timeoutMs = 3_000L,
                what = "spoken readout starts speaking briefing after policy gate warms",
            ) { it.isSpeaking }
            assertEquals(0, host.spokenReadout.state.value.queueDepth)
            assertTrue(host.commuteBriefingController.state.value.isActive)
            assertTrue(host.commuteBriefingController.state.value.isPlaying)

            // Stopping the briefing returns the background policy gate to idle/stopped.
            host.commuteBriefingController.stop()
            assertFalse(host.commuteBriefingController.state.value.isActive)
            val _ = host.systemAudioPolicyGate.isObservingState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate stops observing after cold briefing stops",
            ) { !it }
            assertFalse(host.systemAudioPolicyGate.isObserving)
        } finally {
            host.close()
        }
    }

    @Test
    fun outputListenersRegisterDuringActiveBriefingAndUnregisterOnStopWhenSpokenReadoutDisabled() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("viewer_host_commute_briefing_listeners_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val baselineNoisyReceivers = countNoisyReceivers(app)
        val host = ViewerHost(app, Prefs(sp))
        try {
            assertFalse(host.audioSettings.value.spokenReadoutEnabled)
            assertFalse(host.commuteBriefingController.state.value.isActive)
            assertFalse(host.spokenReadoutOutputListenersRegistered.value)
            assertEquals(baselineNoisyReceivers, countNoisyReceivers(app))

            assertTrue(host.commuteBriefingController.startOrResume())
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners register while commute briefing is active",
            ) { it }
            assertEquals(baselineNoisyReceivers + 1, countNoisyReceivers(app))

            host.commuteBriefingController.stop()
            assertFalse(host.commuteBriefingController.state.value.isActive)
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners unregister when commute briefing stops",
            ) { !it }
            assertEquals(baselineNoisyReceivers, countNoisyReceivers(app))
        } finally {
            host.close()
        }
    }

    @Test
    fun actionAudioBecomingNoisyPausesActiveCommuteBriefingWhenHeadsetOnlyIsFalse() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("viewer_host_commute_briefing_noisy_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val baselineNoisyReceivers = countNoisyReceivers(app)
        val host = ViewerHost(app, Prefs(sp))
        try {
            host.setAudio { it.copy(spokenReadoutEnabled = false, spokenReadoutHeadsetOnly = false) }
            assertFalse(host.audioSettings.value.spokenReadoutEnabled)
            assertFalse(host.audioSettings.value.spokenReadoutHeadsetOnly)

            val _ = host.systemAudioPolicyGate.policyState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate warms cache",
            ) { it.isCacheWarm }

            val previousTts = ShadowTextToSpeech.getLastTextToSpeechInstance()
            assertTrue(host.commuteBriefingController.startOrResume())
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners register for active commute briefing",
            ) { it }
            assertEquals(baselineNoisyReceivers + 1, countNoisyReceivers(app))

            val _ = completeShadowTtsInit(host, previousTts)
            val _ = host.spokenReadout.state.awaitState(
                timeoutMs = 3_000L,
                what = "commute briefing begins speaking",
            ) { it.isSpeaking }
            assertTrue(host.commuteBriefingController.state.value.isPlaying)

            app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val pausedState = host.commuteBriefingController.state.awaitState(
                timeoutMs = 3_000L,
                what = "commute briefing pauses on ACTION_AUDIO_BECOMING_NOISY",
            ) { it.isPaused && !it.isPlaying }
            assertTrue(pausedState.isPaused)
            assertFalse(pausedState.isPlaying)
            assertFalse(host.spokenReadout.state.value.isSpeaking)

            host.commuteBriefingController.stop()
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners unregister after briefing stops",
            ) { !it }
            assertEquals(baselineNoisyReceivers, countNoisyReceivers(app))
        } finally {
            host.close()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionState(host: ViewerHost, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(host.session) as MutableStateFlow<ConnectionState>).value = state
    }

    private suspend fun seedReadyDigest(
        host: ViewerHost,
        threadKey: String,
        senderName: String,
        messageText: String,
    ) {
        host.setChatAiDigestEnabled(true)
        host.chatIntelligenceController.summarizeRetainedThread(
            threadKey = threadKey,
            threadTitle = senderName,
            messages = listOf(
                ChatDigestMessage(
                    id = 1L,
                    senderName = senderName,
                    text = messageText,
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
            minMessages = 1,
        )
        val _ = host.chatIntelligenceController.digestStates.awaitState(
            timeoutMs = 3_000L,
            what = "chat digest becomes ready for $threadKey",
        ) { states -> states[threadKey] is ChatDigestUiState.Ready }
    }

    @Test
    fun disconnectTransitionStopsActiveBriefingAndUnregistersOutputListeners() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("viewer_host_commute_briefing_disconnect_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val baselineNoisyReceivers = countNoisyReceivers(app)
        val host = ViewerHost(app, Prefs(sp))
        try {
            host.setAudio { it.copy(spokenReadoutEnabled = false, spokenReadoutHeadsetOnly = false) }
            setSessionState(host, ConnectionState.CONNECTED)

            val _ = host.systemAudioPolicyGate.policyState.awaitState(
                timeoutMs = 3_000L,
                what = "policy gate warms cache",
            ) { it.isCacheWarm }

            val imKey = ChatIntelligenceController.imThreadKey("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
            seedReadyDigest(host, imKey, senderName = "GridASender", messageText = "Private Grid A note")

            val previousTts = ShadowTextToSpeech.getLastTextToSpeechInstance()
            assertTrue(host.commuteBriefingController.startOrResume())
            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners register for active commute briefing",
            ) { it }
            assertEquals(baselineNoisyReceivers + 1, countNoisyReceivers(app))

            val tts = completeShadowTtsInit(host, previousTts)
            val _ = host.spokenReadout.state.awaitState(
                timeoutMs = 3_000L,
                what = "commute briefing begins speaking",
            ) { it.isSpeaking }
            assertTrue(Shadows.shadowOf(tts).lastSpokenText.orEmpty().contains("Private Grid A note"))

            // Non-CONNECTED transition must stop briefing BEFORE clearing spokenReadout queue.
            setSessionState(host, ConnectionState.DISCONNECTED)

            val stopped = host.commuteBriefingController.state.awaitState(
                timeoutMs = 3_000L,
                what = "commute briefing stops on disconnect",
            ) { !it.isActive && !it.isPlaying && !it.isPaused && it.totalItems == 0 }
            assertFalse(stopped.isActive)
            assertFalse(stopped.isPaused)
            assertEquals(0, stopped.totalItems)

            val _ = host.spokenReadoutOutputListenersRegistered.awaitState(
                timeoutMs = 3_000L,
                what = "output listeners unregister after disconnect stops briefing",
            ) { !it }
            assertEquals(baselineNoisyReceivers, countNoisyReceivers(app))
        } finally {
            host.close()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun sessionResetsStopBriefingAndPreventPreviousGridDigestReplay() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val app = ApplicationProvider.getApplicationContext<Application>()
        val emptyAnnouncement = CommuteBriefingStrings.fromContext(app).noUpdatesAnnouncement
        val imKey = ChatIntelligenceController.imThreadKey("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")

        val resetActions: List<Pair<String, suspend (ViewerHost) -> Unit>> = listOf(
            "logout" to { h -> h.clearSessionTransientStateImpl(userInitiated = true) },
            "grid_switch" to { h -> h.switchActiveGridCache(grid = Grid.OSGRID) },
            "active_grid_cache_clear" to { h -> h.withGridCacheLock { h.clearActiveGridCachesLocked() } },
            "all_grid_cache_clear" to { h -> h.withGridCacheLock { h.clearAllGridCachesLocked() } },
            "disable_ai_digests" to { h -> h.setChatAiDigestEnabled(false) },
        )

        try {
            for ((label, triggerReset) in resetActions) {
                val sp = app.getSharedPreferences("viewer_host_commute_briefing_reset_$label", Context.MODE_PRIVATE)
                val _ = sp.edit().clear().commit()
                val host = ViewerHost(app, Prefs(sp))
                try {
                    host.lifecycleTracker.onActivityStarted()
                    host.setAudio { it.copy(spokenReadoutEnabled = false, spokenReadoutHeadsetOnly = false) }
                    val _ = host.systemAudioPolicyGate.policyState.awaitState(
                        timeoutMs = 3_000L,
                        what = "policy gate warms cache for $label",
                    ) { it.isCacheWarm }

                    // Initialize ShadowTextToSpeech once so subsequent startOrResume() calls speak synchronously.
                    val previousTts = ShadowTextToSpeech.getLastTextToSpeechInstance()
                    assertTrue(host.commuteBriefingController.startOrResume())
                    val activeTts = completeShadowTtsInit(host, previousTts)
                    // Await durable evidence of speech, not only the transient
                    // isSpeaking flag: StateFlow conflation can hide a
                    // true->false flip (S0 -> S1 -> S0) without re-emitting.
                    awaitSpokenReadoutCondition(
                        host = host,
                        what = "TTS engine reaches READY state for $label",
                    ) {
                        it.engineStatus == SpokenReadoutEngineStatus.READY &&
                            (it.isSpeaking || Shadows.shadowOf(activeTts).lastSpokenText.orEmpty().isNotEmpty())
                    }
                    host.commuteBriefingController.stop()
                    val _ = host.spokenReadout.state.awaitState(
                        timeoutMs = 3_000L,
                        what = "spoken readout idle after warm-up stop for $label",
                    ) { !it.isSpeaking }

                    val secretSnippet = "PreviousGridSecret_$label"
                    seedReadyDigest(host, imKey, senderName = "GridASender", messageText = secretSnippet)

                    assertTrue("Briefing should start for $label", host.commuteBriefingController.startOrResume())
                    awaitSpokenReadoutCondition(
                        host = host,
                        what = "briefing speaks previous-grid digest before $label",
                    ) {
                        it.isSpeaking ||
                            Shadows.shadowOf(activeTts).lastSpokenText.orEmpty().contains(secretSnippet)
                    }
                    val initialSpoken = Shadows.shadowOf(activeTts).lastSpokenText.orEmpty()
                    assertTrue(
                        "Expected initial briefing to speak $secretSnippet, got: $initialSpoken",
                        initialSpoken.contains(secretSnippet),
                    )

                    // Pause so the briefing retains cached entries prior to reset.
                    // If the briefing already completed, there is nothing to
                    // pause; the reset assertions below still apply.
                    host.commuteBriefingController.pause()
                    if (host.commuteBriefingController.state.value.isActive) {
                        assertTrue(host.commuteBriefingController.state.value.isActive)
                        assertTrue(host.commuteBriefingController.state.value.isPaused)
                    }

                    // Trigger reset path -> sessionEpoch increments -> collector stops briefing & clears entries.
                    triggerReset(host)

                    val stopped = host.commuteBriefingController.state.awaitState(
                        timeoutMs = 3_000L,
                        what = "briefing stops and clears entries on $label",
                    ) { !it.isActive && !it.isPlaying && !it.isPaused && it.totalItems == 0 }
                    assertFalse("Expected briefing inactive after $label", stopped.isActive)
                    assertEquals("Expected cleared queue after $label", 0, stopped.totalItems)
                    val _ = host.spokenReadout.state.awaitState(
                        timeoutMs = 3_000L,
                        what = "spoken readout idle after $label stop",
                    ) { !it.isSpeaking }

                    // Restarting after reset must speak only empty-briefing announcement (or new-grid digest).
                    if (label == "grid_switch") {
                        val gridBKey = ChatIntelligenceController.localThreadKey()
                        seedReadyDigest(host, gridBKey, senderName = "GridBResident", messageText = "CurrentGridBMessage")
                        assertTrue(host.commuteBriefingController.startOrResume())
                        awaitSpokenReadoutCondition(
                            host = host,
                            what = "briefing speaks current-grid digest after $label",
                        ) {
                            it.isSpeaking ||
                                Shadows.shadowOf(activeTts).lastSpokenText.orEmpty().contains("CurrentGridBMessage")
                        }
                        val spoken = Shadows.shadowOf(activeTts).lastSpokenText.orEmpty()
                        assertTrue("Expected Grid B digest after grid switch, got: $spoken", spoken.contains("CurrentGridBMessage"))
                        assertFalse("Previous-grid digest must not replay after grid switch", spoken.contains(secretSnippet))
                    } else {
                        assertTrue(host.commuteBriefingController.startOrResume())
                        awaitSpokenReadoutCondition(
                            host = host,
                            what = "briefing speaks empty announcement after $label",
                        ) {
                            it.isSpeaking ||
                                Shadows.shadowOf(activeTts).lastSpokenText.orEmpty() == emptyAnnouncement
                        }
                        val spoken = Shadows.shadowOf(activeTts).lastSpokenText.orEmpty()
                        assertEquals("Expected empty briefing announcement after $label", emptyAnnouncement, spoken)
                        assertFalse("Previous-grid digest must not replay after $label", spoken.contains(secretSnippet))
                    }

                    host.commuteBriefingController.stop()
                } finally {
                    host.close()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
