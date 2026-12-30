package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioManager
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.AlertPriority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

class SpokenReadoutBriefingPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class SpokenRecord(
        val utteranceId: String,
        val text: String,
        val onDone: (String) -> Unit,
    )

    private class FakeTtsEngine(
        var initStatus: SpokenReadoutEngineStatus = SpokenReadoutEngineStatus.READY,
    ) : SpokenReadoutTtsEngine {
        val spoken = mutableListOf<SpokenRecord>()
        var stopCount = 0

        override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
            onReady(initStatus)
        }

        override fun refreshLocale(locale: Locale?): SpokenReadoutEngineStatus? = initStatus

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

    private class ColdCapablePolicyBridge(
        initialWarm: Boolean = false,
        private var mode: Int = AudioManager.MODE_NORMAL,
        private var ringer: Int = AudioManager.RINGER_MODE_NORMAL,
        private var interruptionFilter: Int = NotificationManager.INTERRUPTION_FILTER_ALL,
    ) : SystemAudioPolicyGate.PolicyBridge {
        private val _policyState = MutableStateFlow(
            SystemAudioPolicyGate.PolicyState(isCacheWarm = initialWarm, revision = 0L),
        )
        override val policyState: StateFlow<SystemAudioPolicyGate.PolicyState> = _policyState

        private val _isObservingState = MutableStateFlow(false)
        override val isObservingState: StateFlow<Boolean> = _isObservingState
        override val isObserving: Boolean
            get() = _isObservingState.value

        val startObservingCount = AtomicInteger(0)
        val warmUpCount = AtomicInteger(0)

        override fun startObserving() {
            val _ = startObservingCount.incrementAndGet()
            _isObservingState.value = true
        }

        override fun stopObserving() {
            _isObservingState.value = false
            _policyState.value = _policyState.value.copy(isCacheWarm = false)
        }

        override fun warmUpAsync() {
            val _ = warmUpCount.incrementAndGet()
        }

        fun completeWarmUp(
            mode: Int = this.mode,
            ringer: Int = this.ringer,
            interruptionFilter: Int = this.interruptionFilter,
        ) {
            this.mode = mode
            this.ringer = ringer
            this.interruptionFilter = interruptionFilter
            val prev = _policyState.value
            _policyState.value = SystemAudioPolicyGate.PolicyState(
                isCacheWarm = true,
                revision = prev.revision + 1L,
            )
        }

        override fun getAudioMode(): Int = if (_policyState.value.isCacheWarm) mode else AudioManager.MODE_IN_CALL

        override fun getRingerMode(): Int = if (_policyState.value.isCacheWarm) ringer else AudioManager.RINGER_MODE_SILENT

        override fun getCurrentInterruptionFilter(): Int = if (_policyState.value.isCacheWarm) {
            interruptionFilter
        } else {
            NotificationManager.INTERRUPTION_FILTER_NONE
        }

        override fun isSoundEffectsEnabled(): Boolean = _policyState.value.isCacheWarm
    }

    @Test
    fun coldExplicitBriefingDefersPolicyCheckTriggersWarmUpAndSpeaksOnceWarm() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val policyBridge = ColdCapablePolicyBridge(initialWarm = false)
        val policyGate = SystemAudioPolicyGate(policyBridge)
        val coordinator = SpokenReadoutCoordinator(
            engine = tts,
            audioFocusCoordinator = AppAudioFocusCoordinator(focusBridge),
            settingsProvider = { AudioSettings(spokenReadoutEnabled = false, spokenReadoutHeadsetOnly = false) },
            policyGate = policyGate,
            clockMs = { 1_000L },
        )

        var startedCount = 0
        var interruptedCount = 0
        val accepted = coordinator.enqueueBriefingItem(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.GROUP_CHAT,
                priority = AlertPriority.HIGH,
                rawText = "Unread group summary",
                enqueuedAtMs = 1_000L,
                onStarted = { startedCount++ },
                onInterrupted = { interruptedCount++ },
            ),
        )

        assertTrue(accepted)
        assertEquals(1, policyBridge.startObservingCount.get())
        assertEquals(1, policyBridge.warmUpCount.get())
        assertTrue(tts.spoken.isEmpty())
        assertEquals(0, startedCount)
        assertEquals(0, interruptedCount)
        assertEquals(1, coordinator.state.value.queueDepth)
        assertFalse(coordinator.state.value.isSpeaking)

        // Warm the policy gate with an allowed state and notify coordinator.
        policyBridge.completeWarmUp(
            mode = AudioManager.MODE_NORMAL,
            ringer = AudioManager.RINGER_MODE_NORMAL,
            interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY,
        )
        coordinator.onSystemAudioPolicyChanged()

        assertEquals(1, tts.spoken.size)
        assertEquals("Unread group summary", tts.spoken.single().text)
        assertEquals(1, startedCount)
        assertEquals(0, interruptedCount)
        assertTrue(coordinator.state.value.isSpeaking)
        assertEquals(0, coordinator.state.value.queueDepth)
    }

    @Test
    fun coldExplicitBriefingDroppedWithOnInterruptedWhenWarmedPolicyBlocks() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val policyBridge = ColdCapablePolicyBridge(initialWarm = false)
        val policyGate = SystemAudioPolicyGate(policyBridge)
        val coordinator = SpokenReadoutCoordinator(
            engine = tts,
            audioFocusCoordinator = AppAudioFocusCoordinator(focusBridge),
            settingsProvider = { AudioSettings(spokenReadoutEnabled = false, spokenReadoutHeadsetOnly = false) },
            policyGate = policyGate,
            clockMs = { 1_000L },
        )

        var startedCount = 0
        var interruptedCount = 0
        val accepted = coordinator.enqueueBriefingItem(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.PRIVATE_IM,
                priority = AlertPriority.HIGH,
                rawText = "Private IM summary",
                enqueuedAtMs = 1_000L,
                onStarted = { startedCount++ },
                onInterrupted = { interruptedCount++ },
            ),
        )

        assertTrue(accepted)
        assertEquals(1, coordinator.state.value.queueDepth)
        assertTrue(tts.spoken.isEmpty())

        // Policy gate warms into a blocked state (device muted / silent).
        policyBridge.completeWarmUp(
            mode = AudioManager.MODE_NORMAL,
            ringer = AudioManager.RINGER_MODE_SILENT,
        )
        coordinator.onSystemAudioPolicyChanged()

        assertTrue(tts.spoken.isEmpty())
        assertEquals(0, startedCount)
        assertEquals(1, interruptedCount)
        assertFalse(coordinator.state.value.isSpeaking)
        assertEquals(0, coordinator.state.value.queueDepth)

        // Also verify active phone call mode blocks after warm-up.
        policyBridge.stopObserving()
        var callInterrupted = 0
        assertTrue(
            coordinator.enqueueBriefingItem(
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.LOCAL_CHAT,
                    priority = AlertPriority.HIGH,
                    rawText = "Local chat summary",
                    enqueuedAtMs = 2_000L,
                    onInterrupted = { callInterrupted++ },
                ),
            ),
        )
        policyBridge.completeWarmUp(
            mode = AudioManager.MODE_IN_CALL,
            ringer = AudioManager.RINGER_MODE_NORMAL,
        )
        coordinator.onSystemAudioPolicyChanged()

        assertTrue(tts.spoken.isEmpty())
        assertEquals(1, callInterrupted)
        assertEquals(0, coordinator.state.value.queueDepth)
    }

    @Test
    fun coldAutomaticSpokenReadoutStillFailsClosedSynchronously() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val policyBridge = ColdCapablePolicyBridge(initialWarm = false)
        val policyGate = SystemAudioPolicyGate(policyBridge)
        val coordinator = SpokenReadoutCoordinator(
            engine = tts,
            audioFocusCoordinator = AppAudioFocusCoordinator(focusBridge),
            settingsProvider = { AudioSettings(spokenReadoutEnabled = true, spokenReadoutHeadsetOnly = false) },
            policyGate = policyGate,
            clockMs = { 1_000L },
        )

        coordinator.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Automatic chat readout",
                enqueuedAtMs = 1_000L,
            ),
        )

        assertTrue(tts.spoken.isEmpty())
        assertEquals(0, coordinator.state.value.queueDepth)
        assertEquals(0, policyBridge.startObservingCount.get())
        assertEquals(0, policyBridge.warmUpCount.get())
    }

    @Test
    fun coldExplicitBriefingCancelledBeforeWarmUpDoesNotPlayWhenGateWarms() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val policyBridge = ColdCapablePolicyBridge(initialWarm = false)
        val policyGate = SystemAudioPolicyGate(policyBridge)
        val coordinator = SpokenReadoutCoordinator(
            engine = tts,
            audioFocusCoordinator = AppAudioFocusCoordinator(focusBridge),
            settingsProvider = { AudioSettings(spokenReadoutEnabled = false, spokenReadoutHeadsetOnly = false) },
            policyGate = policyGate,
            clockMs = { 1_000L },
        )

        var interruptedCount = 0
        assertTrue(
            coordinator.enqueueBriefingItem(
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.GROUP_CHAT,
                    priority = AlertPriority.HIGH,
                    rawText = "Cancelled briefing",
                    enqueuedAtMs = 1_000L,
                    onInterrupted = { interruptedCount++ },
                ),
            ),
        )
        assertEquals(1, coordinator.state.value.queueDepth)

        coordinator.stopBriefingUtterances()
        assertEquals(0, coordinator.state.value.queueDepth)
        assertEquals(1, interruptedCount)

        policyBridge.completeWarmUp(
            mode = AudioManager.MODE_NORMAL,
            ringer = AudioManager.RINGER_MODE_NORMAL,
        )
        coordinator.onSystemAudioPolicyChanged()

        assertTrue(tts.spoken.isEmpty())
        assertFalse(coordinator.state.value.isSpeaking)
    }

    @Test
    fun coldExplicitBriefingTimesOutAndFailsClosedWithOnInterrupted() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val policyBridge = ColdCapablePolicyBridge(initialWarm = false)
        val policyGate = SystemAudioPolicyGate(policyBridge)
        var nowMs = 1_000L
        val coordinator = SpokenReadoutCoordinator(
            engine = tts,
            audioFocusCoordinator = AppAudioFocusCoordinator(focusBridge),
            settingsProvider = { AudioSettings(spokenReadoutEnabled = false, spokenReadoutHeadsetOnly = false) },
            policyGate = policyGate,
            clockMs = { nowMs },
            coldPolicyWarmUpTimeoutMs = 2_000L,
        )

        var interruptedCount = 0
        assertTrue(
            coordinator.enqueueBriefingItem(
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.GROUP_CHAT,
                    priority = AlertPriority.HIGH,
                    rawText = "Timed out briefing",
                    enqueuedAtMs = 1_000L,
                    onInterrupted = { interruptedCount++ },
                ),
            ),
        )
        assertEquals(1, coordinator.state.value.queueDepth)
        assertEquals(0, interruptedCount)

        // Advance clock past coldPolicyWarmUpTimeoutMs while gate remains cold and trigger refreshLocale/drain.
        nowMs = 4_000L
        coordinator.refreshLocale(Locale.US)

        assertTrue(tts.spoken.isEmpty())
        assertEquals(0, coordinator.state.value.queueDepth)
        assertEquals(1, interruptedCount)
    }

    @Test
    fun onAudioBecomingNoisyStopsExplicitBriefingsWhenHeadsetOnlyFalseWithoutStoppingLiveReadout() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val focus = AppAudioFocusCoordinator(focusBridge)
        val coordinator = SpokenReadoutCoordinator(
            engine = tts,
            audioFocusCoordinator = focus,
            settingsProvider = { AudioSettings(spokenReadoutEnabled = true, spokenReadoutHeadsetOnly = false) },
            isHeadsetConnected = { false },
        )

        // 1. Active + queued explicit briefings stop unconditionally on noisy disconnect even when headsetOnly == false.
        var activeInterrupted = 0
        var queuedInterrupted = 0
        assertTrue(
            coordinator.enqueueBriefingItem(
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.PRIVATE_IM,
                    priority = AlertPriority.HIGH,
                    rawText = "Private IM briefing one",
                    onInterrupted = { activeInterrupted++ },
                ),
            ),
        )
        assertTrue(
            coordinator.enqueueBriefingItem(
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.GROUP_CHAT,
                    priority = AlertPriority.HIGH,
                    rawText = "Group briefing two",
                    onInterrupted = { queuedInterrupted++ },
                ),
            ),
        )
        assertTrue(coordinator.state.value.isSpeaking)
        assertEquals(1, coordinator.state.value.queueDepth)
        assertTrue(focus.isSpokenReadoutFocusActive)

        coordinator.onAudioBecomingNoisy()

        assertFalse(coordinator.state.value.isSpeaking)
        assertEquals(0, coordinator.state.value.queueDepth)
        assertEquals(1, tts.stopCount)
        assertEquals(1, activeInterrupted)
        assertEquals(1, queuedInterrupted)
        assertFalse(focus.isSpokenReadoutFocusActive)

        // 2. Non-briefing automatic spoken readout still respects spokenReadoutHeadsetOnly == false.
        var liveInterrupted = 0
        coordinator.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Intentional speaker readout",
                onInterrupted = { liveInterrupted++ },
            ),
        )
        assertTrue(coordinator.state.value.isSpeaking)

        coordinator.onAudioBecomingNoisy()

        assertTrue(coordinator.state.value.isSpeaking)
        assertEquals(1, tts.stopCount)
        assertEquals(0, liveInterrupted)
        assertTrue(focus.isSpokenReadoutFocusActive)
    }
}
