package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioManager
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.AlertPriority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.concurrent.Executor

class SpokenReadoutColdBriefingAndNoisyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class SpokenRecord(
        val utteranceId: String,
        val text: String,
        val onDone: (String) -> Unit,
    )

    private class FakeTtsEngine : SpokenReadoutTtsEngine {
        val spoken = mutableListOf<SpokenRecord>()
        var stopCount = 0

        override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
            onReady(SpokenReadoutEngineStatus.READY)
        }

        override fun refreshLocale(locale: Locale?): SpokenReadoutEngineStatus? = null

        override fun isLanguageAvailable(localeTag: String): Boolean = true

        override fun speak(
            utteranceId: String,
            text: String,
            localeTag: String?,
            volume: Float,
            speechRate: Float,
            onDone: (String) -> Unit,
            onError: (String, Int) -> Unit,
        ): Boolean {
            spoken += SpokenRecord(utteranceId = utteranceId, text = text, onDone = onDone)
            return true
        }

        override fun stop() {
            stopCount++
        }

        override fun shutdown() = Unit
    }

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        var spokenRequestCount = 0
        var spokenAbandonCount = 0

        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonVoiceFocus(token: Long) = Unit

        override fun requestSpokenReadoutFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            spokenRequestCount++
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonSpokenReadoutFocus(token: Long) {
            spokenAbandonCount++
        }

        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonMediaFocus(token: Long) = Unit
    }

    private class ManualExecutor : Executor {
        private val pending = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            pending.addLast(command)
        }

        fun runAll() {
            while (pending.isNotEmpty()) {
                pending.removeFirst().run()
            }
        }
    }

    private fun createCoordinator(
        tts: FakeTtsEngine = FakeTtsEngine(),
        focusBridge: FakeFocusBridge = FakeFocusBridge(),
        policyGate: SystemAudioPolicyGate? = null,
        settings: () -> AudioSettings = {
            AudioSettings(
                spokenReadoutEnabled = false,
                spokenReadoutHeadsetOnly = false,
            )
        },
    ): Pair<SpokenReadoutCoordinator, AppAudioFocusCoordinator> {
        val focus = AppAudioFocusCoordinator(focusBridge)
        val coordinator = SpokenReadoutCoordinator(
            engine = tts,
            audioFocusCoordinator = focus,
            settingsProvider = settings,
            policyGate = policyGate,
            isHeadsetConnected = { false },
        )
        return coordinator to focus
    }

    @Test
    fun coldPolicyGateDefersExplicitBriefingUntilWarmWhileAutomaticReadoutFailsClosed() {
        val executor = ManualExecutor()
        val bridge = SystemAudioPolicyGate.AndroidPolicyBridge(
            audioModeProvider = { AudioManager.MODE_NORMAL },
            ringerModeProvider = { AudioManager.RINGER_MODE_NORMAL },
            interruptionFilterProvider = { NotificationManager.INTERRUPTION_FILTER_ALL },
            soundEffectsEnabledProvider = { true },
            refreshExecutor = executor,
            sdkInt = 34,
        )
        val gate = SystemAudioPolicyGate(bridge)
        assertFalse(gate.isObserving)
        assertFalse(gate.policyState.value.isCacheWarm)

        val tts = FakeTtsEngine()
        var settings = AudioSettings(spokenReadoutEnabled = true, spokenReadoutHeadsetOnly = false)
        val (coordinator, _) = createCoordinator(
            tts = tts,
            policyGate = gate,
            settings = { settings },
        )

        // Automatic non-briefing spoken readout must still fail closed synchronously while cold.
        coordinator.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Automatic message while cold",
            ),
        )
        assertTrue(tts.spoken.isEmpty())
        assertEquals(0, coordinator.state.value.queueDepth)

        // Disable automatic spoken readout and enqueue an explicit briefing while still cold.
        settings = AudioSettings(spokenReadoutEnabled = false, spokenReadoutHeadsetOnly = false)
        var interruptedCount = 0
        val accepted = coordinator.enqueueBriefingItem(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.PRIVATE_IM,
                priority = AlertPriority.HIGH,
                rawText = "Unread IM summary",
                isExplicitBriefing = true,
                onInterrupted = { interruptedCount++ },
            ),
        )
        assertTrue(accepted)
        assertTrue(gate.isObserving)
        assertFalse(gate.policyState.value.isCacheWarm)
        assertTrue(tts.spoken.isEmpty())
        assertEquals(1, coordinator.state.value.queueDepth)
        assertEquals(0, interruptedCount)

        // A cold policy notification must not drop the pending explicit briefing.
        coordinator.onSystemAudioPolicyChanged()
        assertEquals(1, coordinator.state.value.queueDepth)
        assertEquals(0, interruptedCount)

        // Complete async warmup -> cache is warm and onSystemAudioPolicyChanged drains and speaks.
        executor.runAll()
        assertTrue(gate.policyState.value.isCacheWarm)
        coordinator.onSystemAudioPolicyChanged()

        assertEquals(1, tts.spoken.size)
        assertEquals("Unread IM summary", tts.spoken.single().text)
        assertTrue(coordinator.state.value.isSpeaking)
        assertEquals(0, interruptedCount)
    }

    @Test
    fun coldExplicitBriefingDropsCleanlyWithOnInterruptedWhenWarmedPolicyBlocks() {
        val executor = ManualExecutor()
        val bridge = SystemAudioPolicyGate.AndroidPolicyBridge(
            audioModeProvider = { AudioManager.MODE_IN_CALL },
            ringerModeProvider = { AudioManager.RINGER_MODE_NORMAL },
            interruptionFilterProvider = { NotificationManager.INTERRUPTION_FILTER_ALL },
            soundEffectsEnabledProvider = { true },
            refreshExecutor = executor,
            sdkInt = 34,
        )
        val gate = SystemAudioPolicyGate(bridge)
        val tts = FakeTtsEngine()
        val (coordinator, focus) = createCoordinator(tts = tts, policyGate = gate)

        var interruptedCount = 0
        val accepted = coordinator.enqueueBriefingItem(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.GROUP_CHAT,
                priority = AlertPriority.HIGH,
                rawText = "Blocked briefing during call",
                isExplicitBriefing = true,
                onInterrupted = { interruptedCount++ },
            ),
        )
        assertTrue(accepted)
        assertEquals(1, coordinator.state.value.queueDepth)
        assertTrue(tts.spoken.isEmpty())
        assertEquals(0, interruptedCount)

        // Warmup resolves with MODE_IN_CALL -> pending briefing is dropped and onInterrupted fires.
        executor.runAll()
        assertTrue(gate.policyState.value.isCacheWarm)
        coordinator.onSystemAudioPolicyChanged()

        assertTrue(tts.spoken.isEmpty())
        assertFalse(coordinator.state.value.isSpeaking)
        assertEquals(0, coordinator.state.value.queueDepth)
        assertFalse(focus.isSpokenReadoutFocusActive)
        assertEquals(1, interruptedCount)
    }

    @Test
    fun stoppingPendingBriefingBeforeWarmupCancelsDeferredPlayback() {
        val executor = ManualExecutor()
        val bridge = SystemAudioPolicyGate.AndroidPolicyBridge(
            audioModeProvider = { AudioManager.MODE_NORMAL },
            ringerModeProvider = { AudioManager.RINGER_MODE_NORMAL },
            interruptionFilterProvider = { NotificationManager.INTERRUPTION_FILTER_ALL },
            soundEffectsEnabledProvider = { true },
            refreshExecutor = executor,
            sdkInt = 34,
        )
        val gate = SystemAudioPolicyGate(bridge)
        val tts = FakeTtsEngine()
        val (coordinator, _) = createCoordinator(tts = tts, policyGate = gate)

        var interruptedCount = 0
        assertTrue(
            coordinator.enqueueBriefingItem(
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.LOCAL_CHAT,
                    priority = AlertPriority.HIGH,
                    rawText = "Cancelled before warm",
                    isExplicitBriefing = true,
                    onInterrupted = { interruptedCount++ },
                ),
            ),
        )
        assertEquals(1, coordinator.state.value.queueDepth)

        coordinator.stopBriefingUtterances()
        assertEquals(0, coordinator.state.value.queueDepth)
        assertEquals(1, interruptedCount)

        executor.runAll()
        assertTrue(gate.policyState.value.isCacheWarm)
        coordinator.onSystemAudioPolicyChanged()
        assertTrue(tts.spoken.isEmpty())
    }

    @Test
    fun noisyDisconnectStopsExplicitBriefingUnconditionallyEvenWhenHeadsetOnlyIsFalse() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val (coordinator, focus) = createCoordinator(
            tts = tts,
            focusBridge = focusBridge,
            settings = {
                AudioSettings(
                    spokenReadoutEnabled = false,
                    spokenReadoutHeadsetOnly = false,
                )
            },
        )

        var interruptedCount = 0
        assertTrue(
            coordinator.enqueueBriefingItem(
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.PRIVATE_IM,
                    priority = AlertPriority.HIGH,
                    rawText = "Private IM summary",
                    isExplicitBriefing = true,
                    onInterrupted = { interruptedCount++ },
                ),
            ),
        )
        assertTrue(coordinator.state.value.isSpeaking)
        assertTrue(focus.isSpokenReadoutFocusActive)

        coordinator.onAudioBecomingNoisy()
        assertFalse(coordinator.state.value.isSpeaking)
        assertEquals(0, coordinator.state.value.queueDepth)
        assertEquals(1, tts.stopCount)
        assertFalse(focus.isSpokenReadoutFocusActive)
        assertEquals(1, interruptedCount)
    }

    @Test
    fun noisyDisconnectPreservesNonBriefingSpeakerReadoutWhenHeadsetOnlyIsFalse() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val (coordinator, focus) = createCoordinator(
            tts = tts,
            focusBridge = focusBridge,
            settings = {
                AudioSettings(
                    spokenReadoutEnabled = true,
                    spokenReadoutHeadsetOnly = false,
                )
            },
        )

        coordinator.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Speaker readout",
            ),
        )
        assertTrue(coordinator.state.value.isSpeaking)
        assertTrue(focus.isSpokenReadoutFocusActive)

        coordinator.onAudioBecomingNoisy()
        assertTrue(coordinator.state.value.isSpeaking)
        assertEquals(0, tts.stopCount)
        assertTrue(focus.isSpokenReadoutFocusActive)
    }
}
