package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioManager
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.AlertBackgroundChannel
import app.linkpoint.viewer.AlertClassification
import app.linkpoint.viewer.AlertPriority
import app.linkpoint.viewer.chat.MessageTranslationState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.UUID

class DocumentAudioReaderControllerTest {

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        testScope.cancel()
    }

    private data class SpokenUtterance(
        val utteranceId: String,
        val text: String,
        val localeTag: String?,
        val volume: Float,
        val speechRate: Float,
        val onDone: (String) -> Unit,
        val onError: (String, Int) -> Unit,
    )

    private class FakeTtsEngine(
        var initStatus: SpokenReadoutEngineStatus = SpokenReadoutEngineStatus.READY,
        var supportedLanguageTags: Set<String> = setOf("en", "es", "fr", "ja"),
        var speakResult: Boolean = true,
    ) : SpokenReadoutTtsEngine {
        val spoken = mutableListOf<SpokenUtterance>()
        var initCalls = 0
        var stopCount = 0
        var shutdownCount = 0
        var refreshStatusOverride: SpokenReadoutEngineStatus? = null

        override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
            initCalls++
            onReady(initStatus)
        }

        override fun refreshLocale(locale: Locale?): SpokenReadoutEngineStatus? {
            val next = refreshStatusOverride ?: return null
            initStatus = next
            return next
        }

        override fun isLanguageAvailable(localeTag: String): Boolean {
            val normalized = localeTag.trim().lowercase(Locale.ROOT)
            val lang = Locale.forLanguageTag(localeTag).language.lowercase(Locale.ROOT)
            return normalized in supportedLanguageTags || lang in supportedLanguageTags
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
            if (initStatus != SpokenReadoutEngineStatus.READY || !speakResult) {
                return false
            }
            val _ = spoken.add(
                SpokenUtterance(
                    utteranceId = utteranceId,
                    text = text,
                    localeTag = localeTag,
                    volume = volume,
                    speechRate = speechRate,
                    onDone = onDone,
                    onError = onError,
                ),
            )
            return true
        }

        fun completeLatest() {
            val latest = spoken.lastOrNull() ?: return
            latest.onDone(latest.utteranceId)
        }

        override fun stop() {
            stopCount++
        }

        override fun shutdown() {
            shutdownCount++
        }
    }

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        var spokenRequestCount = 0
        var spokenAbandonCount = 0
        var nextSpokenResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        private val activeSpokenCallbacks = LinkedHashMap<Long, (Int) -> Unit>()

        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonVoiceFocus(token: Long) = Unit

        override fun requestSpokenReadoutFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            spokenRequestCount++
            if (nextSpokenResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeSpokenCallbacks.put(token, onFocusChange)
            }
            return nextSpokenResult
        }

        override fun abandonSpokenReadoutFocus(token: Long) {
            if (activeSpokenCallbacks.remove(token) != null) {
                spokenAbandonCount++
            }
        }

        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonMediaFocus(token: Long) = Unit
    }

    private class FakePolicyBridge(
        var mode: Int = AudioManager.MODE_NORMAL,
        var ringer: Int = AudioManager.RINGER_MODE_NORMAL,
        var interruptionFilter: Int = NotificationManager.INTERRUPTION_FILTER_ALL,
        var soundEffects: Boolean = true,
    ) : SystemAudioPolicyGate.PolicyBridge {
        override fun getAudioMode(): Int = mode
        override fun getRingerMode(): Int = ringer
        override fun getCurrentInterruptionFilter(): Int = interruptionFilter
        override fun isSoundEffectsEnabled(): Boolean = soundEffects
    }

    @Test
    fun chunkerSplitsParagraphsAndLongTextWithout240CharTruncation() {
        val longSentence1 = "Welcome to the Autumn Market pavilion where creators share handcrafted builds and ambient music across the plaza."
        val longSentence2 = "Please keep avatars under eighty thousand complexity so everyone enjoys smooth frame rates throughout the evening showcase."
        val longSentence3 = "Visit the central fountain for complimentary landmarks, demo outfits, and schedule updates posted on the community kiosk."
        val longParagraph = "$longSentence1 $longSentence2 $longSentence3"
        assertTrue("Paragraph must exceed 240-char live alert cap", longParagraph.length > SpokenReadoutFormatter.DEFAULT_MAX_UTTERANCE_CHARS)

        val paragraphs = DocumentTextChunker.splitParagraphs("$longParagraph\r\n\r\nSecond short paragraph.\n\n   \nThird paragraph.")
        assertEquals(3, paragraphs.size)
        assertEquals(longParagraph, paragraphs[0])
        assertEquals("Second short paragraph.", paragraphs[1])
        assertEquals("Third paragraph.", paragraphs[2])

        // Default chunk limit keeps the full >240-char paragraph intact without truncation.
        val defaultChunks = DocumentTextChunker.chunkParagraph(longParagraph)
        assertEquals(listOf(longParagraph), defaultChunks)

        // Smaller chunk limit splits on sentence boundaries without dropping characters.
        val subChunks = DocumentTextChunker.chunkParagraph(longParagraph, maxChunkChars = 140)
        assertEquals(3, subChunks.size)
        assertTrue(subChunks.all { it.length <= 140 })
        assertEquals(longParagraph, subChunks.joinToString(" "))

        // Single sentence longer than maxChunkChars falls back to word boundaries cleanly.
        val giantSentence = List(30) { "word$it" }.joinToString(" ")
        val wordChunks = DocumentTextChunker.chunkParagraph(giantSentence, maxChunkChars = 40)
        assertTrue(wordChunks.size > 1)
        assertTrue(wordChunks.all { it.length <= 40 })
        assertEquals(giantSentence, wordChunks.joinToString(" "))
    }

    @Test
    fun playsFullMultiParagraphDocumentEvenWhenCommuteReadoutIsDisabled() {
        val engine = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val settings = AudioSettings(
            spokenReadoutEnabled = false,
            spokenReadoutVolume = 0.85f,
            spokenReadoutRate = 1.0f,
        )
        val controller = DocumentAudioReaderController(
            engine = engine,
            audioFocusCoordinator = coordinator,
            settingsProvider = { settings },
            scope = testScope,
            splitDispatcher = Dispatchers.Unconfined,
            maxChunkChars = 150,
        )

        val longFirstParagraph =
            "First sentence of a long notecard paragraph that exceeds two hundred forty characters overall so we verify long-form reading. " +
                "Second sentence ensures sentence-level sub-chunking works cleanly across multiple TTS utterances. " +
                "Third sentence verifies zero truncation across every single chunk."
        assertTrue(longFirstParagraph.length > SpokenReadoutFormatter.DEFAULT_MAX_UTTERANCE_CHARS)

        val doc = DocumentAudioDocument(
            id = "notecard-1",
            title = "Event Rules",
            sourceKind = DocumentAudioSourceKind.NOTECARD,
            rawText = "$longFirstParagraph\n\nSecond paragraph content.",
        )

        controller.playDocument(doc)

        assertEquals(DocumentAudioPlaybackStatus.PLAYING, controller.state.value.status)
        assertEquals(2, controller.state.value.paragraphCount)
        assertEquals(0, controller.state.value.currentParagraphIndex)
        assertEquals(1, engine.spoken.size)
        assertEquals(0.85f, engine.spoken.last().volume, 0.001f)

        // Advance through every chunk of paragraph 0 and then paragraph 1.
        val spokenTexts = mutableListOf<String>()
        while (controller.state.value.status == DocumentAudioPlaybackStatus.PLAYING) {
            val _ = spokenTexts.add(engine.spoken.last().text)
            engine.completeLatest()
        }

        assertEquals(DocumentAudioPlaybackStatus.COMPLETED, controller.state.value.status)
        assertTrue("Multiple chunks should be spoken", spokenTexts.size >= 3)
        assertEquals(
            "$longFirstParagraph Second paragraph content.",
            spokenTexts.joinToString(" "),
        )
        assertEquals(1, focusBridge.spokenAbandonCount)
    }

    @Test
    fun supportsPauseResumeSkipParagraphsStopAndSpeedPresets() {
        val engine = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val controller = DocumentAudioReaderController(
            engine = engine,
            audioFocusCoordinator = coordinator,
            settingsProvider = { AudioSettings(spokenReadoutEnabled = false) },
            scope = testScope,
            splitDispatcher = Dispatchers.Unconfined,
        )
        val doc = DocumentAudioDocument(
            id = "notecard-nav",
            title = "Guide",
            sourceKind = DocumentAudioSourceKind.NOTECARD,
            rawText = "Paragraph one.\n\nParagraph two.\n\nParagraph three.",
        )

        controller.playDocument(doc)
        assertEquals(0, controller.state.value.currentParagraphIndex)
        assertEquals("Paragraph one.", engine.spoken.last().text)

        // Skip forward to paragraph 1.
        controller.nextParagraph()
        assertEquals(1, controller.state.value.currentParagraphIndex)
        assertEquals("Paragraph two.", engine.spoken.last().text)

        // Change speed while playing -> restarts current paragraph at new rate.
        val nextRate = controller.cyclePlaybackRate() // 1.0 -> 1.25
        assertEquals(1.25f, nextRate, 0.001f)
        assertEquals(1.25f, controller.state.value.playbackRate, 0.001f)
        assertEquals(1.25f, engine.spoken.last().speechRate, 0.001f)
        assertEquals("Paragraph two.", engine.spoken.last().text)

        // Clamp out-of-bounds rate to AudioSettings bounds.
        controller.setPlaybackRate(5.0f)
        assertEquals(AudioSettings.MAX_SPOKEN_READOUT_RATE, controller.state.value.playbackRate, 0.001f)

        // Pause preserves paragraph index and abandons focus.
        controller.pause()
        assertEquals(DocumentAudioPlaybackStatus.PAUSED, controller.state.value.status)
        assertEquals(1, controller.state.value.currentParagraphIndex)
        assertEquals(1, focusBridge.spokenAbandonCount)

        // Skip previous while paused moves to paragraph 0 without starting speech.
        val spokenBeforePrev = engine.spoken.size
        controller.previousParagraph()
        assertEquals(DocumentAudioPlaybackStatus.PAUSED, controller.state.value.status)
        assertEquals(0, controller.state.value.currentParagraphIndex)
        assertEquals(spokenBeforePrev, engine.spoken.size)

        // Resume speaks paragraph 0.
        controller.resume()
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, controller.state.value.status)
        assertEquals("Paragraph one.", engine.spoken.last().text)

        // Stop resets to IDLE and hides active state.
        controller.stop()
        assertEquals(DocumentAudioPlaybackStatus.IDLE, controller.state.value.status)
        assertFalse(controller.state.value.isActive)
        assertNull(controller.state.value.documentId)
    }

    @Test
    fun resolvesTranslatedTextAndBcp47LocaleFromContentTranslationStates() {
        val engine = FakeTtsEngine(supportedLanguageTags = setOf("en", "es"))
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        var translations: Map<String, MessageTranslationState> = mapOf(
            "notecard:nc-1" to MessageTranslationState.Translated(
                translatedText = "Bienvenidos al mercado.\n\nDisfruten del evento.",
                sourceLanguage = "en",
                targetLanguage = "es",
            ),
        )
        val controller = DocumentAudioReaderController(
            engine = engine,
            audioFocusCoordinator = coordinator,
            settingsProvider = { AudioSettings() },
            scope = testScope,
            contentTranslationStatesProvider = { translations },
            splitDispatcher = Dispatchers.Unconfined,
        )

        val doc = DocumentAudioDocument(
            id = "nc-1",
            title = "Market Guide",
            sourceKind = DocumentAudioSourceKind.NOTECARD,
            rawText = "Welcome to the market.\n\nEnjoy the event.",
            contentKey = "notecard:nc-1",
        )

        controller.playDocument(doc)
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, controller.state.value.status)
        assertEquals("es", controller.state.value.activeLocaleTag)
        assertNull(controller.state.value.missingLocaleTag)
        assertEquals("Bienvenidos al mercado.", engine.spoken.last().text)
        assertEquals("es", engine.spoken.last().localeTag)

        // When translated language pack is missing, reports missingLocaleTag and falls back cleanly.
        translations = mapOf(
            "notecard:nc-2" to MessageTranslationState.Translated(
                translatedText = "こんにちは",
                sourceLanguage = "en",
                targetLanguage = "ja",
            ),
        )
        controller.playDocument(
            DocumentAudioDocument(
                id = "nc-2",
                title = "Japanese Guide",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Hello",
                contentKey = "notecard:nc-2",
            ),
        )
        assertEquals("ja", controller.state.value.missingLocaleTag)
        assertNull(controller.state.value.activeLocaleTag)
        assertEquals("こんにちは", engine.spoken.last().text)
    }

    @Test
    fun handlesDegradedTtsStatesUnavailableAndLanguageMissing() {
        val unavailableEngine = FakeTtsEngine(initStatus = SpokenReadoutEngineStatus.UNAVAILABLE)
        val coordinator = AppAudioFocusCoordinator(FakeFocusBridge())
        val controller = DocumentAudioReaderController(
            engine = unavailableEngine,
            audioFocusCoordinator = coordinator,
            settingsProvider = { AudioSettings() },
            scope = testScope,
            splitDispatcher = Dispatchers.Unconfined,
        )

        controller.playDocument(
            DocumentAudioDocument(
                id = "nc-err",
                title = "Error Card",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Some text.",
            ),
        )

        assertEquals(DocumentAudioPlaybackStatus.ERROR, controller.state.value.status)
        assertEquals(SpokenReadoutEngineStatus.UNAVAILABLE, controller.state.value.engineStatus)
        assertTrue(controller.state.value.isEngineDegraded)
        assertTrue(unavailableEngine.spoken.isEmpty())

        val missingLangEngine = FakeTtsEngine(initStatus = SpokenReadoutEngineStatus.LANGUAGE_MISSING)
        val missingLangController = DocumentAudioReaderController(
            engine = missingLangEngine,
            audioFocusCoordinator = AppAudioFocusCoordinator(FakeFocusBridge()),
            settingsProvider = { AudioSettings() },
            scope = testScope,
            splitDispatcher = Dispatchers.Unconfined,
        )
        missingLangController.playDocument(
            DocumentAudioDocument(
                id = "nc-lang",
                title = "Lang Card",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Some text.",
            ),
        )
        assertEquals(DocumentAudioPlaybackStatus.ERROR, missingLangController.state.value.status)
        assertEquals(SpokenReadoutEngineStatus.LANGUAGE_MISSING, missingLangController.state.value.engineStatus)
        assertTrue(missingLangController.state.value.isEngineDegraded)
    }

    @Test
    fun ducksParcelAudioPreemptsWithLiveAlertsAndPausesOnVoiceOrDictation() {
        val docEngine = FakeTtsEngine()
        val liveEngine = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(focusBridge)
        val policyBridge = FakePolicyBridge()
        val policyGate = SystemAudioPolicyGate(policyBridge)

        // Enable parcel music media focus to observe ducking & restoration.
        val initialMediaState = coordinator.setMediaPlaybackWanted(true)
        assertEquals(MediaFocusState.GAINED, initialMediaState)

        val liveSettings = AudioSettings(
            spokenReadoutEnabled = true,
            spokenReadoutLocalChat = true,
            spokenReadoutVolume = 1.0f,
            spokenReadoutRate = 1.0f,
        )
        val liveCoordinator = SpokenReadoutCoordinator(
            engine = liveEngine,
            audioFocusCoordinator = coordinator,
            settingsProvider = { liveSettings },
            policyGate = policyGate,
        )
        val docController = DocumentAudioReaderController(
            engine = docEngine,
            audioFocusCoordinator = coordinator,
            settingsProvider = { liveSettings },
            scope = testScope,
            policyGate = policyGate,
            splitDispatcher = Dispatchers.Unconfined,
        )

        val doc = DocumentAudioDocument(
            id = "notice-1",
            title = "Maintenance Notice",
            sourceKind = DocumentAudioSourceKind.GROUP_NOTICE,
            rawText = "First paragraph.\n\nSecond paragraph.\n\nThird paragraph.",
        )

        // Start document playback -> ParcelAudioPlayer ducks.
        docController.playDocument(doc)
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, docController.state.value.status)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Advance to paragraph 1.
        docController.nextParagraph()
        assertEquals(1, docController.state.value.currentParagraphIndex)

        // Live alert arrives -> preempts document playback without overlapping; paragraph 1 preserved.
        liveCoordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 101L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "Alice",
                    text = "Teleporting now!",
                    timestampMs = 1_000L,
                ),
                classification = AlertClassification(
                    soundEffect = UiSoundEffect.CHAT_MESSAGE,
                    priority = AlertPriority.HIGH,
                    backgroundChannel = AlertBackgroundChannel.LOCAL_CHAT,
                    respectDoNotDisturb = true,
                ),
            ),
        )
        assertEquals(DocumentAudioPlaybackStatus.PAUSED, docController.state.value.status)
        assertEquals(1, docController.state.value.currentParagraphIndex)
        assertEquals(1, liveEngine.spoken.size)

        // Complete live alert -> parcel music restores to GAINED.
        liveEngine.completeLatest()
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        // Resume document playback at paragraph 1 -> parcel music ducks again.
        docController.resume()
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, docController.state.value.status)
        assertEquals(1, docController.state.value.currentParagraphIndex)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Dictation starts -> pauses cleanly preserving paragraph 1 and restores parcel audio.
        docController.onDictationStateChanged(listening = true)
        assertEquals(DocumentAudioPlaybackStatus.PAUSED, docController.state.value.status)
        assertTrue(docController.state.value.isSuppressedByDictation)
        assertEquals(1, docController.state.value.currentParagraphIndex)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        // While dictation is active, resume stays paused.
        docController.resume()
        assertEquals(DocumentAudioPlaybackStatus.PAUSED, docController.state.value.status)

        // Dictation ends -> user can resume at paragraph 1.
        docController.onDictationStateChanged(listening = false)
        assertFalse(docController.state.value.isSuppressedByDictation)
        docController.resume()
        assertEquals(DocumentAudioPlaybackStatus.PLAYING, docController.state.value.status)

        // Voice / ringtone activation pauses cleanly preserving paragraph 1.
        docController.onVoiceOrRingtoneBecameActive()
        assertEquals(DocumentAudioPlaybackStatus.PAUSED, docController.state.value.status)
        assertEquals(1, docController.state.value.currentParagraphIndex)
        assertNotNull(docController.state.value.documentId)
    }
}
