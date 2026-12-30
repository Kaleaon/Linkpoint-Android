package app.linkpoint.viewer.audio

import android.media.AudioManager
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.AlertPriority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class SharedSpokenReadoutTtsEngineTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        testScope.cancel()
    }

    private data class ActiveUtterance(
        val utteranceId: String,
        val text: String,
        val localeTag: String?,
        val onDone: (String) -> Unit,
        val onError: (String, Int) -> Unit,
    )

    private class RebindableFakeTtsEngine(
        var initStatus: SpokenReadoutEngineStatus = SpokenReadoutEngineStatus.READY,
        var supportedLanguageTags: Set<String> = setOf("en", "es", "fr", "ja"),
        var deferInit: Boolean = false,
    ) : SpokenReadoutTtsEngine {
        var bound = false
        var terminalShutdown = false
        var initCalls = 0
        var unbindCalls = 0
        var shutdownCalls = 0
        var stopAllCalls = 0
        val stoppedUtteranceIds = mutableListOf<String>()
        val spokenIds = mutableListOf<String>()
        var refreshStatusOverride: SpokenReadoutEngineStatus? = null
        val refreshedLocales = mutableListOf<Locale?>()
        private val activeUtterances = LinkedHashMap<String, ActiveUtterance>()
        private val pendingInitCallbacks = mutableListOf<(SpokenReadoutEngineStatus) -> Unit>()
        private var currentUtteranceId: String? = null
        private var onUnboundListener: (() -> Unit)? = null

        val pendingInitCount: Int
            get() = pendingInitCallbacks.size

        override fun setOnUnboundListener(listener: (() -> Unit)?) {
            onUnboundListener = listener
        }

        override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
            if (terminalShutdown) {
                onReady(SpokenReadoutEngineStatus.UNAVAILABLE)
                return
            }
            if (bound) {
                onReady(initStatus)
                return
            }
            if (deferInit) {
                if (pendingInitCallbacks.isEmpty()) {
                    initCalls++
                }
                val _ = pendingInitCallbacks.add(onReady)
                return
            }
            initCalls++
            if (initStatus == SpokenReadoutEngineStatus.READY || initStatus == SpokenReadoutEngineStatus.LANGUAGE_MISSING) {
                bound = true
            }
            onReady(initStatus)
        }

        override fun isLanguageAvailable(localeTag: String): Boolean {
            if (!bound || terminalShutdown) return false
            val normalized = localeTag.trim().lowercase(Locale.ROOT)
            val lang = Locale.forLanguageTag(localeTag).language.lowercase(Locale.ROOT)
            return normalized in supportedLanguageTags || lang in supportedLanguageTags
        }

        override fun refreshLocale(locale: Locale?): SpokenReadoutEngineStatus? {
            if (!bound || terminalShutdown) return null
            refreshedLocales += locale
            val next = refreshStatusOverride ?: return initStatus
            initStatus = next
            return next
        }

        override fun speak(
            utteranceId: String,
            text: String,
            localeTag: String?,
            volume: Float,
            speechRate: Float,
            onDone: (String) -> Unit,
            onError: (String, Int) -> Unit,
        ): Boolean {
            if (!bound || terminalShutdown || initStatus != SpokenReadoutEngineStatus.READY) {
                return false
            }
            val _ = spokenIds.add(utteranceId)
            currentUtteranceId = utteranceId
            activeUtterances[utteranceId] = ActiveUtterance(
                utteranceId = utteranceId,
                text = text,
                localeTag = localeTag,
                onDone = onDone,
                onError = onError,
            )
            return true
        }

        override fun stop() {
            stopAllCalls++
            currentUtteranceId = null
            activeUtterances.clear()
        }

        override fun stopUtterance(utteranceId: String) {
            val _ = stoppedUtteranceIds.add(utteranceId)
            val _ = activeUtterances.remove(utteranceId)
            if (currentUtteranceId == utteranceId) {
                currentUtteranceId = null
            }
        }

        override fun unbind(): Boolean {
            if (terminalShutdown) return false
            unbindCalls++
            bound = false
            currentUtteranceId = null
            activeUtterances.clear()
            pendingInitCallbacks.clear()
            onUnboundListener?.invoke()
            return true
        }

        override fun shutdown() {
            shutdownCalls++
            terminalShutdown = true
            bound = false
            currentUtteranceId = null
            activeUtterances.clear()
            pendingInitCallbacks.clear()
        }

        fun completePendingInit(status: SpokenReadoutEngineStatus = initStatus): Int {
            val callbacks = pendingInitCallbacks.toList()
            pendingInitCallbacks.clear()
            if (callbacks.isEmpty()) return 0
            if (!terminalShutdown &&
                (status == SpokenReadoutEngineStatus.READY || status == SpokenReadoutEngineStatus.LANGUAGE_MISSING)
            ) {
                bound = true
            }
            for (cb in callbacks) {
                cb(status)
            }
            return callbacks.size
        }

        fun hasCallbackFor(utteranceId: String): Boolean = activeUtterances.containsKey(utteranceId)

        fun complete(utteranceId: String): Boolean {
            val entry = activeUtterances.remove(utteranceId) ?: return false
            if (currentUtteranceId == utteranceId) {
                currentUtteranceId = null
            }
            entry.onDone(utteranceId)
            return true
        }

        fun completeLatest(): Boolean {
            val latest = currentUtteranceId ?: activeUtterances.keys.lastOrNull() ?: return false
            return complete(latest)
        }
    }

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        private val activeSpokenCallbacks = LinkedHashMap<Long, (Int) -> Unit>()

        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonVoiceFocus(token: Long) = Unit

        override fun requestSpokenReadoutFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            val _ = activeSpokenCallbacks.put(token, onFocusChange)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonSpokenReadoutFocus(token: Long) {
            val _ = activeSpokenCallbacks.remove(token)
        }

        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonMediaFocus(token: Long) = Unit
    }

    private fun createControllers(
        delegate: RebindableFakeTtsEngine = RebindableFakeTtsEngine(),
        settings: AudioSettings = AudioSettings(spokenReadoutEnabled = true),
    ): Triple<SharedSpokenReadoutTtsEngine, SpokenReadoutCoordinator, DocumentAudioReaderController> {
        val shared = SharedSpokenReadoutTtsEngine(delegate)
        val focusCoordinator = AppAudioFocusCoordinator(FakeFocusBridge())
        val spokenReadout = SpokenReadoutCoordinator(
            engine = shared.createClient(),
            audioFocusCoordinator = focusCoordinator,
            settingsProvider = { settings },
        )
        val documentReader = DocumentAudioReaderController(
            engine = shared.createClient(),
            audioFocusCoordinator = focusCoordinator,
            settingsProvider = { settings },
            scope = testScope,
            splitDispatcher = Dispatchers.Unconfined,
        )
        return Triple(shared, spokenReadout, documentReader)
    }

    @Test
    fun clientStopDoesNotCancelOrDropOtherClientsCompletionCallbacks() {
        val delegate = RebindableFakeTtsEngine()
        val shared = SharedSpokenReadoutTtsEngine(delegate)
        val clientA = shared.createClient()
        val clientB = shared.createClient()

        clientA.initialize {}
        clientB.initialize {}
        assertEquals(1, delegate.initCalls)

        var completedA = false
        var completedB = false
        assertTrue(
            clientA.speak(
                utteranceId = "sr-1",
                text = "Live alert",
                localeTag = "en",
                volume = 1f,
                speechRate = 1f,
                onDone = { completedA = true },
                onError = { _, _ -> },
            ),
        )
        assertTrue(
            clientB.speak(
                utteranceId = "doc-1",
                text = "Notecard paragraph",
                localeTag = "en",
                volume = 1f,
                speechRate = 1f,
                onDone = { completedB = true },
                onError = { _, _ -> },
            ),
        )

        // Client A stopping must not stop or clear Client B's active utterance callbacks.
        clientA.stop()
        assertEquals(0, delegate.stopAllCalls)
        assertTrue(delegate.stoppedUtteranceIds.isEmpty())
        assertTrue(delegate.hasCallbackFor("doc-1"))

        assertTrue(delegate.complete("doc-1"))
        assertTrue(completedB)
        assertFalse(completedA)

        // Calling stop on idle Client B also must not disturb Client A when Client A speaks next.
        assertTrue(
            clientA.speak(
                utteranceId = "sr-2",
                text = "Follow-up alert",
                localeTag = "en",
                volume = 1f,
                speechRate = 1f,
                onDone = { completedA = true },
                onError = { _, _ -> },
            ),
        )
        clientB.stop()
        assertTrue(delegate.hasCallbackFor("sr-2"))
        assertTrue(delegate.complete("sr-2"))
        assertTrue(completedA)
    }

    @Test
    fun commuteReadoutFollowedByDocumentPlaybackSharesOneEngineBinding() {
        val delegate = RebindableFakeTtsEngine()
        val (_, spokenReadout, documentReader) = createControllers(delegate)

        spokenReadout.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Hello from local chat",
                senderName = "Alice",
            ),
        )
        assertEquals(1, delegate.initCalls)
        assertTrue(spokenReadout.state.value.isSpeaking)

        // Starting document playback preempts live readout via audio focus and reuses the single binding.
        documentReader.playDocument(
            DocumentAudioDocument(
                id = "note-1",
                title = "Welcome Notecard",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "First paragraph.\n\nSecond paragraph.",
            ),
        )
        assertEquals(1, delegate.initCalls)
        assertFalse(spokenReadout.state.value.isSpeaking)
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, documentReader.state.value.status)

        assertTrue(delegate.completeLatest())
        assertEquals(1, documentReader.state.value.currentParagraphIndex)
        assertTrue(delegate.completeLatest())
        assertEquals(DocumentAudioPlaybackStatus.COMPLETED, documentReader.state.value.status)
    }

    @Test
    fun trimMemoryNormalClearsCompletedDocumentAndUnbindsIdleSharedEngineThenRebindsOnNextPlayback() {
        val delegate = RebindableFakeTtsEngine()
        val (_, spokenReadout, documentReader) = createControllers(delegate)

        spokenReadout.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Live chat message",
            ),
        )
        assertTrue(delegate.completeLatest())
        assertEquals(SpokenReadoutEngineStatus.READY, spokenReadout.state.value.engineStatus)

        val doc = DocumentAudioDocument(
            id = "note-completed",
            title = "Event Guide",
            sourceKind = DocumentAudioSourceKind.NOTECARD,
            rawText = "Paragraph one.",
        )
        documentReader.playDocument(doc)
        assertTrue(delegate.completeLatest())
        assertEquals(DocumentAudioPlaybackStatus.COMPLETED, documentReader.state.value.status)
        assertEquals(1, documentReader.state.value.paragraphs.size)
        assertEquals(1, delegate.initCalls)
        assertTrue(delegate.bound)

        // MODERATE trim must be a no-op.
        spokenReadout.trimMemory(MemoryTrimTier.MODERATE)
        documentReader.trimMemory(MemoryTrimTier.MODERATE)
        assertTrue(delegate.bound)
        assertEquals(1, documentReader.state.value.paragraphs.size)

        // NORMAL trim clears COMPLETED document buffers and unbinds the shared engine when idle.
        spokenReadout.trimMemory(MemoryTrimTier.NORMAL)
        documentReader.trimMemory(MemoryTrimTier.NORMAL)
        assertFalse(delegate.bound)
        assertTrue(delegate.unbindCalls >= 1)
        assertEquals(0, delegate.shutdownCalls)
        assertEquals(DocumentAudioPlaybackStatus.IDLE, documentReader.state.value.status)
        assertNull(documentReader.state.value.documentId)
        assertTrue(documentReader.state.value.paragraphs.isEmpty())
        assertEquals(SpokenReadoutEngineStatus.UNINITIALIZED, spokenReadout.state.value.engineStatus)
        assertEquals(SpokenReadoutEngineStatus.UNINITIALIZED, documentReader.state.value.engineStatus)

        // Next enqueue rebinds cleanly and speaks normally.
        spokenReadout.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "After soft unbind",
            ),
        )
        assertTrue(delegate.bound)
        assertEquals(2, delegate.initCalls)
        assertTrue(spokenReadout.state.value.isSpeaking)
        assertTrue(delegate.completeLatest())

        // Soft unbind again, then playDocument rebinds cleanly.
        spokenReadout.trimMemory(MemoryTrimTier.NORMAL)
        assertFalse(delegate.bound)
        documentReader.playDocument(doc)
        assertTrue(delegate.bound)
        assertEquals(3, delegate.initCalls)
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, documentReader.state.value.status)
    }

    @Test
    fun trimMemoryNormalPreservesPausedDocumentWhileUnbindingIdleEngineAndAggressiveEvictsPaused() {
        val delegate = RebindableFakeTtsEngine()
        val (_, spokenReadout, documentReader) = createControllers(delegate)

        val doc = DocumentAudioDocument(
            id = "note-paused",
            title = "Long Rules",
            sourceKind = DocumentAudioSourceKind.NOTECARD,
            rawText = "Paragraph one.\n\nParagraph two.",
        )
        documentReader.playDocument(doc)
        assertTrue(delegate.completeLatest())
        assertEquals(1, documentReader.state.value.currentParagraphIndex)
        documentReader.pause()
        assertEquals(DocumentAudioPlaybackStatus.PAUSED, documentReader.state.value.status)

        // NORMAL trim preserves paused document buffers & paragraph index, while unbinding idle engine.
        spokenReadout.trimMemory(MemoryTrimTier.NORMAL)
        documentReader.trimMemory(MemoryTrimTier.NORMAL)
        assertFalse(delegate.bound)
        assertEquals(DocumentAudioPlaybackStatus.PAUSED, documentReader.state.value.status)
        assertEquals("note-paused", documentReader.state.value.documentId)
        assertEquals(2, documentReader.state.value.paragraphs.size)
        assertEquals(1, documentReader.state.value.currentParagraphIndex)
        assertEquals(SpokenReadoutEngineStatus.UNINITIALIZED, documentReader.state.value.engineStatus)

        // Resuming after NORMAL trim rebinds automatically and resumes at paragraph 1.
        documentReader.resume()
        assertTrue(delegate.bound)
        assertEquals(2, delegate.initCalls)
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, documentReader.state.value.status)
        assertEquals(1, documentReader.state.value.currentParagraphIndex)

        // Pause again and apply AGGRESSIVE trim: evicts paused buffers, resets to IDLE, and unbinds.
        documentReader.pause()
        spokenReadout.trimMemory(MemoryTrimTier.AGGRESSIVE)
        documentReader.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertFalse(delegate.bound)
        assertEquals(DocumentAudioPlaybackStatus.IDLE, documentReader.state.value.status)
        assertNull(documentReader.state.value.documentId)
        assertTrue(documentReader.state.value.paragraphs.isEmpty())
        assertEquals(0, documentReader.state.value.currentParagraphIndex)
        assertEquals(SpokenReadoutEngineStatus.UNINITIALIZED, documentReader.state.value.engineStatus)
    }

    @Test
    fun trimMemoryNeverInterruptsActiveSpeechAndDefersUnbindUntilIdle() {
        val delegate = RebindableFakeTtsEngine()
        val (_, spokenReadout, documentReader) = createControllers(delegate)

        // Document reader is actively speaking; live readout is idle.
        documentReader.playDocument(
            DocumentAudioDocument(
                id = "note-active",
                title = "Active Notecard",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Currently playing paragraph.",
            ),
        )
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, documentReader.state.value.status)

        spokenReadout.trimMemory(MemoryTrimTier.NORMAL)
        documentReader.trimMemory(MemoryTrimTier.NORMAL)
        spokenReadout.trimMemory(MemoryTrimTier.AGGRESSIVE)
        documentReader.trimMemory(MemoryTrimTier.AGGRESSIVE)

        assertTrue(delegate.bound)
        assertEquals(0, delegate.unbindCalls)
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, documentReader.state.value.status)
        assertTrue(delegate.completeLatest())
        assertEquals(DocumentAudioPlaybackStatus.COMPLETED, documentReader.state.value.status)

        // Live readout is actively speaking; document reader is completed.
        spokenReadout.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.PRIVATE_IM,
                priority = AlertPriority.HIGH,
                rawText = "Active live readout",
            ),
        )
        assertTrue(spokenReadout.state.value.isSpeaking)

        // AGGRESSIVE trim clears completed document buffers but does NOT unbind while live readout is speaking.
        documentReader.trimMemory(MemoryTrimTier.AGGRESSIVE)
        spokenReadout.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertTrue(delegate.bound)
        assertEquals(0, delegate.unbindCalls)
        assertTrue(spokenReadout.state.value.isSpeaking)
        assertEquals(DocumentAudioPlaybackStatus.IDLE, documentReader.state.value.status)
        assertTrue(documentReader.state.value.paragraphs.isEmpty())
    }

    @Test
    fun refreshLocaleUpdatesBothControllersConsistentlyOnSharedEngine() {
        val delegate = RebindableFakeTtsEngine()
        val (_, spokenReadout, documentReader) = createControllers(delegate)

        spokenReadout.warmUpIfEnabled()
        documentReader.playDocument(
            DocumentAudioDocument(
                id = "note-locale",
                title = "Locale Note",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Hello world.",
            ),
        )
        assertTrue(delegate.completeLatest())
        assertEquals(SpokenReadoutEngineStatus.READY, spokenReadout.state.value.engineStatus)
        assertEquals(SpokenReadoutEngineStatus.READY, documentReader.state.value.engineStatus)

        delegate.refreshStatusOverride = SpokenReadoutEngineStatus.LANGUAGE_MISSING
        spokenReadout.refreshLocale(Locale.JAPANESE)
        documentReader.refreshLocale(Locale.JAPANESE)

        assertEquals(SpokenReadoutEngineStatus.LANGUAGE_MISSING, spokenReadout.state.value.engineStatus)
        assertEquals(SpokenReadoutEngineStatus.LANGUAGE_MISSING, documentReader.state.value.engineStatus)
    }

    @Test
    fun terminalShutdownRunsOnceAfterBothControllersReleaseClientHandles() {
        val delegate = RebindableFakeTtsEngine()
        val (shared, spokenReadout, documentReader) = createControllers(delegate)

        spokenReadout.warmUpIfEnabled()
        assertTrue(delegate.bound)

        // Releasing one controller must not terminally shut down the shared delegate.
        spokenReadout.release()
        assertEquals(0, delegate.shutdownCalls)
        assertFalse(delegate.terminalShutdown)

        // The remaining controller can still play normally until host teardown.
        documentReader.playDocument(
            DocumentAudioDocument(
                id = "note-after-partial-release",
                title = "Still Working",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Playback continues.",
            ),
        )
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, documentReader.state.value.status)

        documentReader.release()
        assertEquals(0, delegate.shutdownCalls)

        // Host teardown shuts down the shared delegate exactly once (idempotent).
        shared.shutdown()
        shared.shutdown()
        assertEquals(1, delegate.shutdownCalls)
        assertTrue(delegate.terminalShutdown)
    }

    @Test
    fun trimMemoryDuringColdDocumentAudioInitBlocksUnbindAndStartsPlaybackWhenReady() {
        val delegate = RebindableFakeTtsEngine(deferInit = true)
        val (_, spokenReadout, documentReader) = createControllers(delegate)

        documentReader.playDocument(
            DocumentAudioDocument(
                id = "note-cold-init",
                title = "Cold Start Notecard",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Paragraph spoken after async cold bind.",
            ),
        )
        assertEquals(1, delegate.initCalls)
        assertEquals(1, delegate.pendingInitCount)
        assertEquals(SpokenReadoutEngineStatus.INITIALIZING, documentReader.state.value.engineStatus)
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, documentReader.state.value.status)

        // Both NORMAL and AGGRESSIVE trims from the idle spoken readout controller must not unbind.
        spokenReadout.trimMemory(MemoryTrimTier.NORMAL)
        documentReader.trimMemory(MemoryTrimTier.NORMAL)
        spokenReadout.trimMemory(MemoryTrimTier.AGGRESSIVE)
        documentReader.trimMemory(MemoryTrimTier.AGGRESSIVE)

        assertEquals(0, delegate.unbindCalls)
        assertEquals(1, delegate.pendingInitCount)
        assertEquals(SpokenReadoutEngineStatus.INITIALIZING, documentReader.state.value.engineStatus)
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, documentReader.state.value.status)

        // Completing the deferred initialization starts document audio playback cleanly.
        assertEquals(1, delegate.completePendingInit(SpokenReadoutEngineStatus.READY))
        assertTrue(delegate.bound)
        assertEquals(SpokenReadoutEngineStatus.READY, documentReader.state.value.engineStatus)
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, documentReader.state.value.status)
        assertEquals(1, delegate.spokenIds.size)

        // Once playback completes and both controllers are idle, NORMAL trim unbinds normally.
        assertTrue(delegate.completeLatest())
        assertEquals(DocumentAudioPlaybackStatus.COMPLETED, documentReader.state.value.status)
        spokenReadout.trimMemory(MemoryTrimTier.NORMAL)
        documentReader.trimMemory(MemoryTrimTier.NORMAL)
        assertFalse(delegate.bound)
        assertTrue(delegate.unbindCalls >= 1)
    }

    @Test
    fun trimMemoryDuringColdSpokenReadoutInitBlocksUnbindAndDrainsQueueWhenReady() {
        val delegate = RebindableFakeTtsEngine(deferInit = true)
        val (_, spokenReadout, documentReader) = createControllers(delegate)

        spokenReadout.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.PRIVATE_IM,
                priority = AlertPriority.HIGH,
                rawText = "Queued alert during cold TTS init",
                senderName = "Bob",
            ),
        )
        assertEquals(1, delegate.initCalls)
        assertEquals(1, delegate.pendingInitCount)
        assertEquals(SpokenReadoutEngineStatus.INITIALIZING, spokenReadout.state.value.engineStatus)
        assertEquals(1, spokenReadout.state.value.queueDepth)

        // Both NORMAL and AGGRESSIVE trims from the idle document reader must not unbind.
        documentReader.trimMemory(MemoryTrimTier.NORMAL)
        spokenReadout.trimMemory(MemoryTrimTier.NORMAL)
        documentReader.trimMemory(MemoryTrimTier.AGGRESSIVE)
        spokenReadout.trimMemory(MemoryTrimTier.AGGRESSIVE)

        assertEquals(0, delegate.unbindCalls)
        assertEquals(1, delegate.pendingInitCount)
        assertEquals(SpokenReadoutEngineStatus.INITIALIZING, spokenReadout.state.value.engineStatus)
        assertEquals(1, spokenReadout.state.value.queueDepth)

        // Completing the deferred initialization drains the queued alert cleanly.
        assertEquals(1, delegate.completePendingInit(SpokenReadoutEngineStatus.READY))
        assertTrue(delegate.bound)
        assertEquals(SpokenReadoutEngineStatus.READY, spokenReadout.state.value.engineStatus)
        assertTrue(spokenReadout.state.value.isSpeaking)
        assertEquals(1, delegate.spokenIds.size)

        // Once speech completes and both controllers are idle, NORMAL trim unbinds normally.
        assertTrue(delegate.completeLatest())
        assertFalse(spokenReadout.state.value.isSpeaking)
        documentReader.trimMemory(MemoryTrimTier.NORMAL)
        spokenReadout.trimMemory(MemoryTrimTier.NORMAL)
        assertFalse(delegate.bound)
        assertTrue(delegate.unbindCalls >= 1)
    }

    @Test
    fun clientHandleShutdownDuringPendingInitAllowsRemainingIdleClientToUnbind() {
        val delegate = RebindableFakeTtsEngine(deferInit = true)
        val shared = SharedSpokenReadoutTtsEngine(delegate)
        val clientA = shared.createClient()
        val clientB = shared.createClient()

        val receivedStatuses = mutableListOf<SpokenReadoutEngineStatus>()
        clientA.initialize { status -> val _ = receivedStatuses.add(status) }

        // While clientA awaits initialization, clientB cannot soft-unbind the shared delegate.
        assertFalse(clientB.unbind())
        assertEquals(0, delegate.unbindCalls)

        // Releasing clientA clears its pending init count so clientB can unbind immediately.
        clientA.shutdown()
        assertTrue(clientB.unbind())
        assertEquals(1, delegate.unbindCalls)
        assertTrue(receivedStatuses.isEmpty())
    }

    @Test
    fun faultyDelegateDuplicateOnReadyAndSynchronousThrowDoNotLeakOrUnderflowPendingInitCount() {
        var throwOnInit = false
        var duplicateCallbackOnInit = false
        val deferredCallbacks = mutableListOf<(SpokenReadoutEngineStatus) -> Unit>()
        var unbindCalls = 0
        val faultyDelegate = object : SpokenReadoutTtsEngine {
            override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
                if (throwOnInit) {
                    throw IllegalStateException("Simulated sync init failure")
                }
                if (duplicateCallbackOnInit) {
                    onReady(SpokenReadoutEngineStatus.READY)
                    onReady(SpokenReadoutEngineStatus.READY)
                    return
                }
                val _ = deferredCallbacks.add(onReady)
            }

            override fun isLanguageAvailable(localeTag: String): Boolean = true

            override fun speak(
                utteranceId: String,
                text: String,
                localeTag: String?,
                volume: Float,
                speechRate: Float,
                onDone: (String) -> Unit,
                onError: (String, Int) -> Unit,
            ): Boolean = true

            override fun stop() = Unit

            override fun unbind(): Boolean {
                unbindCalls++
                return true
            }

            override fun shutdown() = Unit
        }

        val shared = SharedSpokenReadoutTtsEngine(faultyDelegate)
        val clientA = shared.createClient()
        val clientB = shared.createClient()

        // Start a deferred init on clientA, then trigger a second init on clientA whose delegate
        // invokes onReady twice. The duplicate callback must decrement only its own init request.
        clientA.initialize {}
        duplicateCallbackOnInit = true
        clientA.initialize {}
        duplicateCallbackOnInit = false

        // First deferred init on clientA is still pending, so unbind must remain blocked.
        assertFalse(clientB.unbind())
        assertEquals(0, unbindCalls)

        // Completing the deferred init unblocks unbind.
        deferredCallbacks.removeAt(0).invoke(SpokenReadoutEngineStatus.READY)
        assertTrue(clientB.unbind())
        assertEquals(1, unbindCalls)

        // Synchronous exception from delegate.initialize() must decrement pendingInitCount once.
        throwOnInit = true
        var caught = false
        try {
            clientA.initialize {}
        } catch (_: IllegalStateException) {
            caught = true
        }
        assertTrue(caught)
        assertTrue(clientB.unbind())
        assertEquals(2, unbindCalls)
    }

    @Test
    fun documentAudioReaderRecoversAfterDirectUnbindWhileInitializing() {
        val delegate = RebindableFakeTtsEngine(deferInit = true)
        val focusCoordinator = AppAudioFocusCoordinator(FakeFocusBridge())
        val documentReader = DocumentAudioReaderController(
            engine = delegate,
            audioFocusCoordinator = focusCoordinator,
            settingsProvider = { AudioSettings(spokenReadoutEnabled = true) },
            scope = testScope,
            splitDispatcher = Dispatchers.Unconfined,
        )

        documentReader.playDocument(
            DocumentAudioDocument(
                id = "note-direct-unbind",
                title = "Direct Unbind Recovery",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Playback recovers after unbind during init.",
            ),
        )
        assertEquals(1, delegate.initCalls)
        assertEquals(1, delegate.pendingInitCount)
        assertEquals(SpokenReadoutEngineStatus.INITIALIZING, documentReader.state.value.engineStatus)
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, documentReader.state.value.status)

        // Directly unbinding the engine drops pending callbacks and notifies onEngineUnbound().
        // The controller must reset INITIALIZING and immediately re-initialize.
        assertTrue(delegate.unbind())
        assertEquals(2, delegate.initCalls)
        assertEquals(1, delegate.pendingInitCount)
        assertEquals(SpokenReadoutEngineStatus.INITIALIZING, documentReader.state.value.engineStatus)
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, documentReader.state.value.status)

        // Completing the recovery initialization starts playback cleanly.
        assertEquals(1, delegate.completePendingInit(SpokenReadoutEngineStatus.READY))
        assertEquals(SpokenReadoutEngineStatus.READY, documentReader.state.value.engineStatus)
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, documentReader.state.value.status)
        assertEquals(1, delegate.spokenIds.size)
        assertTrue(delegate.completeLatest())
        assertEquals(DocumentAudioPlaybackStatus.COMPLETED, documentReader.state.value.status)
    }

    @Test
    fun spokenReadoutCoordinatorRecoversAfterDirectUnbindWhileInitializing() {
        val delegate = RebindableFakeTtsEngine(deferInit = true)
        val focusCoordinator = AppAudioFocusCoordinator(FakeFocusBridge())
        val spokenReadout = SpokenReadoutCoordinator(
            engine = delegate,
            audioFocusCoordinator = focusCoordinator,
            settingsProvider = { AudioSettings(spokenReadoutEnabled = true) },
        )

        spokenReadout.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Queued message recovers after unbind during init",
            ),
        )
        assertEquals(1, delegate.initCalls)
        assertEquals(1, delegate.pendingInitCount)
        assertEquals(SpokenReadoutEngineStatus.INITIALIZING, spokenReadout.state.value.engineStatus)
        assertEquals(1, spokenReadout.state.value.queueDepth)

        // Directly unbinding the engine drops pending callbacks and notifies onEngineUnbound().
        // The coordinator must reset INITIALIZING and immediately re-initialize.
        assertTrue(delegate.unbind())
        assertEquals(2, delegate.initCalls)
        assertEquals(1, delegate.pendingInitCount)
        assertEquals(SpokenReadoutEngineStatus.INITIALIZING, spokenReadout.state.value.engineStatus)
        assertEquals(1, spokenReadout.state.value.queueDepth)

        // Completing the recovery initialization drains the queued utterance cleanly.
        assertEquals(1, delegate.completePendingInit(SpokenReadoutEngineStatus.READY))
        assertEquals(SpokenReadoutEngineStatus.READY, spokenReadout.state.value.engineStatus)
        assertTrue(spokenReadout.state.value.isSpeaking)
        assertEquals(1, delegate.spokenIds.size)
        assertTrue(delegate.completeLatest())
        assertFalse(spokenReadout.state.value.isSpeaking)
    }

    @Test
    fun spokenReadoutCoordinatorResetsInitializingWithoutReinitWhenPausedForDictation() {
        val delegate = RebindableFakeTtsEngine(deferInit = true)
        val focusCoordinator = AppAudioFocusCoordinator(FakeFocusBridge())
        val spokenReadout = SpokenReadoutCoordinator(
            engine = delegate,
            audioFocusCoordinator = focusCoordinator,
            settingsProvider = { AudioSettings(spokenReadoutEnabled = true) },
        )

        spokenReadout.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Queued message while dictation starts",
            ),
        )
        assertEquals(1, delegate.initCalls)
        assertEquals(SpokenReadoutEngineStatus.INITIALIZING, spokenReadout.state.value.engineStatus)

        spokenReadout.onDictationStateChanged(true)
        assertTrue(delegate.unbind())
        assertEquals(1, delegate.initCalls)
        assertEquals(0, delegate.pendingInitCount)
        assertEquals(SpokenReadoutEngineStatus.UNINITIALIZED, spokenReadout.state.value.engineStatus)

        // Once dictation ends, a new enqueue re-initializes cleanly instead of remaining wedged.
        spokenReadout.onDictationStateChanged(false)
        spokenReadout.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Follow-up message after dictation",
            ),
        )
        assertEquals(2, delegate.initCalls)
        assertEquals(1, delegate.completePendingInit(SpokenReadoutEngineStatus.READY))
        assertTrue(spokenReadout.state.value.isSpeaking)
        assertEquals(1, delegate.spokenIds.size)
    }
}
