package app.linkpoint.viewer.audio

import android.media.AudioManager
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.viewer.chat.MessageTranslationState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/** Origin surface of a long-form document read aloud by [DocumentAudioReaderController]. */
enum class DocumentAudioSourceKind {
    NOTECARD,
    GROUP_NOTICE,
}

/** High-level playback lifecycle state for [DocumentAudioReaderController]. */
enum class DocumentAudioPlaybackStatus {
    IDLE,
    PLAYING,
    PAUSED,
    COMPLETED,
    ERROR,
}

/** Input descriptor for starting long-form document playback. */
data class DocumentAudioDocument(
    val id: String,
    val title: String,
    val sourceKind: DocumentAudioSourceKind,
    val rawText: String,
    val contentKey: String? = null,
    val explicitLocaleTag: String? = null,
)

/** Observable state snapshot for the reader control bar, inline cards, and persistent mini-player. */
data class DocumentAudioReaderState(
    val documentId: String? = null,
    val title: String = "",
    val sourceKind: DocumentAudioSourceKind? = null,
    val status: DocumentAudioPlaybackStatus = DocumentAudioPlaybackStatus.IDLE,
    val engineStatus: SpokenReadoutEngineStatus = SpokenReadoutEngineStatus.UNINITIALIZED,
    val paragraphs: List<String> = emptyList(),
    val currentParagraphIndex: Int = 0,
    val currentChunkIndex: Int = 0,
    val playbackRate: Float = DocumentAudioReaderController.DEFAULT_PLAYBACK_RATE,
    val activeLocaleTag: String? = null,
    val missingLocaleTag: String? = null,
    val isSuppressedByDictation: Boolean = false,
) {
    val paragraphCount: Int
        get() = paragraphs.size

    val isActive: Boolean
        get() = documentId != null && status != DocumentAudioPlaybackStatus.IDLE

    val isPlaying: Boolean
        get() = status == DocumentAudioPlaybackStatus.PLAYING

    val isPaused: Boolean
        get() = status == DocumentAudioPlaybackStatus.PAUSED

    val canSkipPrevious: Boolean
        get() = paragraphs.isNotEmpty() && currentParagraphIndex > 0

    val canSkipNext: Boolean
        get() = paragraphs.isNotEmpty() && currentParagraphIndex < paragraphs.lastIndex

    val isEngineDegraded: Boolean
        get() = engineStatus == SpokenReadoutEngineStatus.UNAVAILABLE ||
            engineStatus == SpokenReadoutEngineStatus.LANGUAGE_MISSING

    fun isDocumentActive(id: String): Boolean = documentId == id && isActive

    fun isDocumentPlaying(id: String): Boolean = documentId == id && isPlaying
}

/**
 * Pure paragraph splitter and sentence-level sub-chunker for long-form notecards and group notices.
 *
 * Bypasses [SpokenReadoutFormatter.DEFAULT_MAX_UTTERANCE_CHARS] (240 chars) while ensuring every
 * chunk passed to Android `TextToSpeech` stays well within safe utterance bounds without dropping
 * or truncating text.
 */
object DocumentTextChunker {
    /**
     * Safe maximum characters per TTS utterance chunk. Well above the 240-char live-alert cap and
     * comfortably below Android `TextToSpeech.getMaxSpeechInputLength()` (typically 4,000 chars) so
     * pause, skip, and speed changes remain responsive.
     */
    const val DEFAULT_MAX_CHUNK_CHARS: Int = 1_200

    private val PARAGRAPH_BREAK_REGEX = Regex("\\n\\s*\\n+")
    private val SENTENCE_SPLIT_REGEX = Regex("(?<=[.!?。！？;])\\s+")

    /**
     * Splits [text] into ordered non-blank paragraph blocks. Both [DocumentAudioReaderController]
     * and reader UIs use this splitter so active paragraph indices stay synchronized 1-to-1.
     */
    fun splitParagraphs(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val normalizedNewlines = text.replace("\r\n", "\n").replace('\r', '\n')
        return normalizedNewlines
            .split(PARAGRAPH_BREAK_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    /**
     * Splits a single [paragraph] into ordered TTS-safe chunks of at most [maxChunkChars]
     * characters, preferring sentence boundaries and falling back to word boundaries when an
     * individual sentence exceeds [maxChunkChars]. Never truncates or drops characters.
     */
    fun chunkParagraph(
        paragraph: String,
        maxChunkChars: Int = DEFAULT_MAX_CHUNK_CHARS,
    ): List<String> {
        val cleaned = SpokenReadoutFormatter.normalize(paragraph)
        if (cleaned.isEmpty()) return emptyList()
        val limit = maxChunkChars.coerceAtLeast(1)
        if (cleaned.length <= limit) return listOf(cleaned)

        val sentences = cleaned.split(SENTENCE_SPLIT_REGEX).filter { it.isNotBlank() }
        val result = ArrayList<String>()
        val current = StringBuilder()

        fun flushCurrent() {
            if (current.isNotEmpty()) {
                val _ = result.add(current.toString().trim())
                current.setLength(0)
            }
        }

        for (sentence in sentences) {
            if (sentence.length > limit) {
                flushCurrent()
                splitLongSegment(sentence, limit, result)
            } else if (current.isEmpty()) {
                val _ = current.append(sentence)
            } else if (current.length + 1 + sentence.length <= limit) {
                val _ = current.append(' ').append(sentence)
            } else {
                flushCurrent()
                val _ = current.append(sentence)
            }
        }
        flushCurrent()
        return result
    }

    private fun splitLongSegment(
        segment: String,
        limit: Int,
        out: MutableList<String>,
    ) {
        var start = 0
        while (start < segment.length) {
            val remaining = segment.length - start
            if (remaining <= limit) {
                val tail = segment.substring(start).trim()
                if (tail.isNotEmpty()) {
                    val _ = out.add(tail)
                }
                break
            }
            val endCandidate = start + limit
            val lastSpace = segment.lastIndexOf(' ', startIndex = endCandidate)
            val cut = if (lastSpace > start) lastSpace else endCandidate
            val piece = segment.substring(start, cut).trim()
            if (piece.isNotEmpty()) {
                val _ = out.add(piece)
            }
            start = if (lastSpace > start) cut + 1 else cut
            while (start < segment.length && segment[start] == ' ') {
                start++
            }
        }
    }
}

/**
 * Long-form document audio reader controller owned by `ViewerHost` alongside `spokenReadout` and
 * `parcelAudio`.
 *
 * - Splits notecard and group notice text off the main thread into ordered paragraphs and
 *   sentence-level TTS sub-chunks without the 240-character live-alert truncation cap.
 * - Exposes Play, Pause, Resume, Stop, Previous/Next Paragraph, and speed preset controls
 *   (`0.8x`, `1.0x`, `1.25x`, `1.5x`, `2.0x`) within [AudioSettings] speech-rate bounds.
 * - Resolves translated text and BCP-47 locale via [SpokenReadoutLocaleResolver] when an active
 *   translation exists in `ChatTranslationController.contentStates`.
 * - Arbitrates audio focus via [AppAudioFocusCoordinator.requestSpokenReadoutFocus] and
 *   [AppAudioFocusCoordinator.abandonSpokenReadoutFocus] so `ParcelAudioPlayer` ducks during
 *   playback and restores on pause/stop, live alerts from [SpokenReadoutCoordinator] preempt
 *   cleanly without overlapping, and voice, ringtone, or dictation events pause playback while
 *   preserving paragraph position.
 * - Allows explicit user-initiated playback even when automatic commute readout
 *   (`AudioSettings.spokenReadoutEnabled`) is off.
 */
class DocumentAudioReaderController(
    private val engine: SpokenReadoutTtsEngine,
    private val audioFocusCoordinator: AppAudioFocusCoordinator,
    private val settingsProvider: () -> AudioSettings,
    private val scope: CoroutineScope,
    private val policyGate: SystemAudioPolicyGate? = null,
    private val isVoiceOrRingingActive: () -> Boolean = { false },
    private val contentTranslationStatesProvider: () -> Map<String, MessageTranslationState> = { emptyMap() },
    private val splitDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val maxChunkChars: Int = DocumentTextChunker.DEFAULT_MAX_CHUNK_CHARS,
) {
    private data class PreparedParagraph(
        val text: String,
        val chunks: List<String>,
    )

    private val lock = Any()
    private val focusOwner = Any()
    private val utteranceSeq = AtomicLong(0L)
    private val sessionSeq = AtomicLong(0L)
    private val released = AtomicBoolean(false)

    private var activeDocument: DocumentAudioDocument? = null
    private var preparedParagraphs: List<PreparedParagraph> = emptyList()
    private var currentParagraphIndex: Int = 0
    private var currentChunkIndex: Int = 0
    private var status: DocumentAudioPlaybackStatus = DocumentAudioPlaybackStatus.IDLE
    private var engineStatus: SpokenReadoutEngineStatus = SpokenReadoutEngineStatus.UNINITIALIZED
    private var playbackRate: Float = DEFAULT_PLAYBACK_RATE
    private var activeLocaleTag: String? = null
    private var missingLocaleTag: String? = null
    private var activeUtteranceId: String? = null
    private var focusHeld: Boolean = false
    private var dictationListening: Boolean = false
    private var pendingPlayAfterInit: Boolean = false

    private val _state = MutableStateFlow(DocumentAudioReaderState())
    val state: StateFlow<DocumentAudioReaderState> = _state.asStateFlow()

    init {
        engine.setOnUnboundListener { onEngineUnbound() }
    }

    /**
     * Loads [document], splits it into paragraphs and sentence sub-chunks off the main thread, and
     * begins spoken playback at [startParagraphIndex].
     */
    fun playDocument(
        document: DocumentAudioDocument,
        startParagraphIndex: Int = 0,
    ) {
        if (released.get()) return
        val sessionId = sessionSeq.incrementAndGet()
        val shouldStopEngine: Boolean
        synchronized(lock) {
            shouldStopEngine = activeUtteranceId != null
            activeUtteranceId = null
            activeDocument = document
            missingLocaleTag = null
            publishStateLocked()
        }
        if (shouldStopEngine) {
            engine.stop()
        }

        val _ = scope.launch(splitDispatcher) {
            if (released.get() || sessionSeq.get() != sessionId) return@launch
            val resolved = SpokenReadoutLocaleResolver.resolveContent(
                rawText = document.rawText,
                contentKey = document.contentKey,
                explicitLocaleTag = document.explicitLocaleTag,
                contentTranslationStates = contentTranslationStatesProvider(),
                isLanguageSupported = { tag -> engine.isLanguageAvailable(tag) },
            )
            val paragraphs = DocumentTextChunker.splitParagraphs(resolved.text)
            val prepared = paragraphs.mapNotNull { paragraph ->
                val chunks = DocumentTextChunker.chunkParagraph(paragraph, maxChunkChars)
                if (chunks.isEmpty()) null else PreparedParagraph(text = paragraph, chunks = chunks)
            }
            if (released.get() || sessionSeq.get() != sessionId) return@launch

            val shouldInit: Boolean
            val shouldSpeak: Boolean
            val shouldAbandonFocus: Boolean
            synchronized(lock) {
                if (released.get() || sessionSeq.get() != sessionId) return@launch
                if (prepared.isEmpty()) {
                    activeDocument = null
                    preparedParagraphs = emptyList()
                    currentParagraphIndex = 0
                    currentChunkIndex = 0
                    status = DocumentAudioPlaybackStatus.IDLE
                    activeLocaleTag = null
                    missingLocaleTag = resolved.missingRequestedLocaleTag
                    pendingPlayAfterInit = false
                    shouldAbandonFocus = focusHeld
                    focusHeld = false
                    shouldInit = false
                    shouldSpeak = false
                    publishStateLocked()
                } else {
                    preparedParagraphs = prepared
                    currentParagraphIndex = startParagraphIndex.coerceIn(0, prepared.lastIndex)
                    currentChunkIndex = 0
                    activeLocaleTag = resolved.localeTag
                    missingLocaleTag = resolved.missingRequestedLocaleTag
                    shouldAbandonFocus = false
                    when {
                        dictationListening || isVoiceOrRingingActive() ||
                            audioFocusCoordinator.isVoiceFocusActive ||
                            audioFocusCoordinator.isRingtoneFocusActive ||
                            policyGate?.allowsSpokenReadout(bypassDnd = true) == false -> {
                            status = DocumentAudioPlaybackStatus.PAUSED
                            pendingPlayAfterInit = false
                            shouldInit = false
                            shouldSpeak = false
                        }

                        engineStatus == SpokenReadoutEngineStatus.UNAVAILABLE ||
                            engineStatus == SpokenReadoutEngineStatus.LANGUAGE_MISSING -> {
                            status = DocumentAudioPlaybackStatus.ERROR
                            pendingPlayAfterInit = false
                            shouldInit = false
                            shouldSpeak = false
                        }

                        engineStatus == SpokenReadoutEngineStatus.UNINITIALIZED -> {
                            status = DocumentAudioPlaybackStatus.PLAYING
                            pendingPlayAfterInit = true
                            shouldInit = true
                            shouldSpeak = false
                        }

                        engineStatus == SpokenReadoutEngineStatus.INITIALIZING -> {
                            status = DocumentAudioPlaybackStatus.PLAYING
                            pendingPlayAfterInit = true
                            shouldInit = false
                            shouldSpeak = false
                        }

                        else -> {
                            status = DocumentAudioPlaybackStatus.PLAYING
                            pendingPlayAfterInit = false
                            shouldInit = false
                            shouldSpeak = true
                        }
                    }
                    publishStateLocked()
                }
            }
            if (shouldAbandonFocus) {
                audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
            }
            if (shouldInit) {
                ensureEngineInitialized()
            } else if (shouldSpeak) {
                speakCurrentChunk(sessionId)
            }
        }
    }

    /**
     * Toggles Play/Pause for [document]:
     * - If [document] is currently playing, pauses playback.
     * - If [document] is paused (or completed), resumes playback.
     * - Otherwise loads and plays [document].
     */
    fun togglePlayPause(document: DocumentAudioDocument) {
        if (released.get()) return
        val action = synchronized(lock) {
            when {
                activeDocument?.id == document.id && status == DocumentAudioPlaybackStatus.PLAYING -> ToggleAction.PAUSE

                activeDocument?.id == document.id &&
                    (status == DocumentAudioPlaybackStatus.PAUSED || status == DocumentAudioPlaybackStatus.COMPLETED) &&
                    preparedParagraphs.isNotEmpty() -> ToggleAction.RESUME

                else -> ToggleAction.PLAY_NEW
            }
        }
        when (action) {
            ToggleAction.PAUSE -> pause()
            ToggleAction.RESUME -> resume()
            ToggleAction.PLAY_NEW -> playDocument(document)
        }
    }

    private enum class ToggleAction {
        PAUSE,
        RESUME,
        PLAY_NEW,
    }

    /** Pauses active playback while preserving the current paragraph position and releasing focus. */
    fun pause() {
        if (released.get()) return
        pauseInternal(
            externalLoss = false,
            transientExternalLoss = false,
        )
    }

    /** Resumes paused playback (or restarts from paragraph 0 if completed). */
    fun resume() {
        if (released.get()) return
        val sessionId = sessionSeq.get()
        val shouldInit: Boolean
        val shouldSpeak: Boolean
        synchronized(lock) {
            if (activeDocument == null || preparedParagraphs.isEmpty()) return
            if (status == DocumentAudioPlaybackStatus.PLAYING && activeUtteranceId != null) return
            if (dictationListening ||
                isVoiceOrRingingActive() ||
                audioFocusCoordinator.isVoiceFocusActive ||
                audioFocusCoordinator.isRingtoneFocusActive ||
                policyGate?.allowsSpokenReadout(bypassDnd = true) == false
            ) {
                status = DocumentAudioPlaybackStatus.PAUSED
                publishStateLocked()
                return
            }
            if (status == DocumentAudioPlaybackStatus.COMPLETED) {
                currentParagraphIndex = 0
                currentChunkIndex = 0
            }
            when (engineStatus) {
                SpokenReadoutEngineStatus.UNAVAILABLE,
                SpokenReadoutEngineStatus.LANGUAGE_MISSING,
                -> {
                    status = DocumentAudioPlaybackStatus.ERROR
                    pendingPlayAfterInit = false
                    shouldInit = false
                    shouldSpeak = false
                }

                SpokenReadoutEngineStatus.UNINITIALIZED -> {
                    status = DocumentAudioPlaybackStatus.PLAYING
                    pendingPlayAfterInit = true
                    shouldInit = true
                    shouldSpeak = false
                }

                SpokenReadoutEngineStatus.INITIALIZING -> {
                    status = DocumentAudioPlaybackStatus.PLAYING
                    pendingPlayAfterInit = true
                    shouldInit = false
                    shouldSpeak = false
                }

                SpokenReadoutEngineStatus.READY -> {
                    status = DocumentAudioPlaybackStatus.PLAYING
                    pendingPlayAfterInit = false
                    shouldInit = false
                    shouldSpeak = true
                }
            }
            publishStateLocked()
        }
        if (shouldInit) {
            ensureEngineInitialized()
        } else if (shouldSpeak) {
            speakCurrentChunk(sessionId)
        }
    }

    /** Stops playback, clears the active document, abandons audio focus, and hides the mini-player. */
    fun stop() {
        if (released.get()) return
        val _ = sessionSeq.incrementAndGet()
        val shouldStop: Boolean
        val shouldAbandon: Boolean
        synchronized(lock) {
            shouldStop = activeUtteranceId != null
            activeUtteranceId = null
            activeDocument = null
            preparedParagraphs = emptyList()
            currentParagraphIndex = 0
            currentChunkIndex = 0
            status = DocumentAudioPlaybackStatus.IDLE
            activeLocaleTag = null
            missingLocaleTag = null
            pendingPlayAfterInit = false
            shouldAbandon = focusHeld
            focusHeld = false
            publishStateLocked()
        }
        if (shouldStop) {
            engine.stop()
        }
        if (shouldAbandon) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
    }

    /** Advances to the next paragraph if available. Continues playing if already playing. */
    fun nextParagraph() {
        jumpToParagraphDelta(+1)
    }

    /** Moves to the previous paragraph if available. Continues playing if already playing. */
    fun previousParagraph() {
        jumpToParagraphDelta(-1)
    }

    /** Jumps directly to paragraph [index] (clamped to valid bounds). */
    fun jumpToParagraph(index: Int) {
        if (released.get()) return
        val sessionId = sessionSeq.get()
        val shouldStop: Boolean
        val shouldSpeak: Boolean
        synchronized(lock) {
            if (preparedParagraphs.isEmpty()) return
            val clamped = index.coerceIn(0, preparedParagraphs.lastIndex)
            currentParagraphIndex = clamped
            currentChunkIndex = 0
            val wasPlaying = status == DocumentAudioPlaybackStatus.PLAYING
            shouldStop = activeUtteranceId != null
            activeUtteranceId = null
            if (status == DocumentAudioPlaybackStatus.COMPLETED) {
                status = DocumentAudioPlaybackStatus.PAUSED
            }
            shouldSpeak = wasPlaying && engineStatus == SpokenReadoutEngineStatus.READY && !dictationListening
            publishStateLocked()
        }
        if (shouldStop) {
            engine.stop()
        }
        if (shouldSpeak) {
            speakCurrentChunk(sessionId)
        }
    }

    private fun jumpToParagraphDelta(delta: Int) {
        val target = synchronized(lock) {
            if (preparedParagraphs.isEmpty()) return
            val nextIndex = (currentParagraphIndex + delta).coerceIn(0, preparedParagraphs.lastIndex)
            if (nextIndex == currentParagraphIndex) return
            nextIndex
        }
        jumpToParagraph(target)
    }

    /**
     * Updates the speech playback rate within [AudioSettings.MIN_SPOKEN_READOUT_RATE]..
     * [AudioSettings.MAX_SPOKEN_READOUT_RATE]. If actively playing, immediately restarts the
     * current chunk at the new rate.
     */
    fun setPlaybackRate(rate: Float) {
        if (released.get()) return
        val clamped = if (rate.isFinite()) {
            rate.coerceIn(AudioSettings.MIN_SPOKEN_READOUT_RATE, AudioSettings.MAX_SPOKEN_READOUT_RATE)
        } else {
            DEFAULT_PLAYBACK_RATE
        }
        val sessionId = sessionSeq.get()
        val shouldRestart: Boolean
        synchronized(lock) {
            if (abs(playbackRate - clamped) < 0.001f) return
            playbackRate = clamped
            shouldRestart = status == DocumentAudioPlaybackStatus.PLAYING &&
                activeUtteranceId != null &&
                engineStatus == SpokenReadoutEngineStatus.READY
            if (shouldRestart) {
                activeUtteranceId = null
            }
            publishStateLocked()
        }
        if (shouldRestart) {
            engine.stop()
            speakCurrentChunk(sessionId)
        }
    }

    /** Cycles through [SUPPORTED_PLAYBACK_RATES] (`0.8x`, `1.0x`, `1.25x`, `1.5x`, `2.0x`). */
    fun cyclePlaybackRate(): Float {
        val next = synchronized(lock) {
            val currentIdx = SUPPORTED_PLAYBACK_RATES.indexOfFirst { abs(it - playbackRate) < 0.01f }
            if (currentIdx < 0) {
                DEFAULT_PLAYBACK_RATE
            } else {
                SUPPORTED_PLAYBACK_RATES[(currentIdx + 1) % SUPPORTED_PLAYBACK_RATES.size]
            }
        }
        setPlaybackRate(next)
        return next
    }

    /** Re-evaluates TTS language availability when the app or system locale changes. */
    fun refreshLocale(locale: Locale? = null) {
        if (released.get()) return
        val updated = engine.refreshLocale(locale) ?: return
        synchronized(lock) {
            if (engineStatus == SpokenReadoutEngineStatus.UNINITIALIZED ||
                engineStatus == SpokenReadoutEngineStatus.INITIALIZING
            ) {
                return
            }
            engineStatus = updated
            if (updated == SpokenReadoutEngineStatus.LANGUAGE_MISSING && status == DocumentAudioPlaybackStatus.PLAYING) {
                status = DocumentAudioPlaybackStatus.ERROR
            }
            publishStateLocked()
        }
    }

    /** Pauses active playback when dictation begins, preserving paragraph position. */
    fun onDictationStateChanged(listening: Boolean) {
        if (released.get()) return
        val shouldPause = synchronized(lock) {
            if (dictationListening == listening) return
            dictationListening = listening
            val wasPlaying = listening && status == DocumentAudioPlaybackStatus.PLAYING
            if (!wasPlaying) {
                publishStateLocked()
            }
            wasPlaying
        }
        if (shouldPause) {
            pauseInternal(externalLoss = false, transientExternalLoss = false)
        }
    }

    /** Pauses active playback when voice or an incoming ringtone becomes active. */
    fun onVoiceOrRingtoneBecameActive() {
        if (released.get()) return
        pauseInternal(externalLoss = false, transientExternalLoss = false)
    }

    /** Pauses active playback when OS audio policy transitions to a blocked state. */
    fun onSystemAudioPolicyChanged() {
        if (released.get()) return
        val gate = policyGate ?: return
        val cacheWarm = gate.policyState.value.isCacheWarm
        if (cacheWarm && gate.allowsSpokenReadout(bypassDnd = true, refreshIfCold = false)) return
        pauseInternal(externalLoss = false, transientExternalLoss = false)
    }

    /** Pauses active playback when headphones/output disconnect (`ACTION_AUDIO_BECOMING_NOISY`). */
    fun onAudioBecomingNoisy() {
        if (released.get()) return
        pauseInternal(externalLoss = false, transientExternalLoss = false)
    }

    /**
     * Reclaims inactive document buffers and releases the idle TTS service binding under memory
     * pressure without ever interrupting active playback.
     *
     * - [MemoryTrimTier.MODERATE]: no-op.
     * - [MemoryTrimTier.NORMAL]: evicts `activeDocument` and `preparedParagraphs` when `COMPLETED`,
     *   `IDLE`, or `ERROR` (preserving `PAUSED` position) and requests a soft TTS unbind when idle.
     * - [MemoryTrimTier.AGGRESSIVE]: also evicts `PAUSED` document buffers, resets status to `IDLE`,
     *   and requests a soft TTS unbind when idle.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        if (released.get() || tier == MemoryTrimTier.MODERATE) return
        val shouldAbandonFocus: Boolean
        synchronized(lock) {
            val loadingInFlight = status == DocumentAudioPlaybackStatus.IDLE &&
                activeDocument != null &&
                preparedParagraphs.isEmpty()
            if (status == DocumentAudioPlaybackStatus.PLAYING ||
                activeUtteranceId != null ||
                pendingPlayAfterInit ||
                loadingInFlight
            ) {
                return
            }
            val shouldEvictBuffers = when (status) {
                DocumentAudioPlaybackStatus.COMPLETED,
                DocumentAudioPlaybackStatus.IDLE,
                DocumentAudioPlaybackStatus.ERROR,
                -> true

                DocumentAudioPlaybackStatus.PAUSED -> tier.isAggressive

                DocumentAudioPlaybackStatus.PLAYING -> false
            }
            if (shouldEvictBuffers) {
                val _ = sessionSeq.incrementAndGet()
                val hadStateToClear = activeDocument != null ||
                    preparedParagraphs.isNotEmpty() ||
                    status != DocumentAudioPlaybackStatus.IDLE ||
                    currentParagraphIndex != 0 ||
                    currentChunkIndex != 0 ||
                    activeLocaleTag != null ||
                    missingLocaleTag != null
                activeDocument = null
                preparedParagraphs = emptyList()
                currentParagraphIndex = 0
                currentChunkIndex = 0
                status = DocumentAudioPlaybackStatus.IDLE
                activeLocaleTag = null
                missingLocaleTag = null
                pendingPlayAfterInit = false
                shouldAbandonFocus = focusHeld
                focusHeld = false
                if (hadStateToClear || shouldAbandonFocus) {
                    publishStateLocked()
                }
            } else {
                shouldAbandonFocus = false
            }
        }
        if (shouldAbandonFocus) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
        if (engine.unbind()) {
            onEngineUnbound()
        }
    }

    private fun onEngineUnbound() {
        if (released.get()) return
        val shouldReinitialize = synchronized(lock) {
            if (engineStatus == SpokenReadoutEngineStatus.INITIALIZING) {
                engineStatus = SpokenReadoutEngineStatus.UNINITIALIZED
                publishStateLocked()
                status == DocumentAudioPlaybackStatus.PLAYING && pendingPlayAfterInit
            } else if (status != DocumentAudioPlaybackStatus.PLAYING &&
                activeUtteranceId == null &&
                !pendingPlayAfterInit &&
                engineStatus != SpokenReadoutEngineStatus.UNINITIALIZED
            ) {
                engineStatus = SpokenReadoutEngineStatus.UNINITIALIZED
                publishStateLocked()
                false
            } else {
                false
            }
        }
        if (shouldReinitialize) {
            ensureEngineInitialized()
        }
    }

    /** Releases TTS resources and abandons audio focus cleanly. Idempotent. */
    fun release() {
        if (!released.compareAndSet(false, true)) return
        engine.setOnUnboundListener(null)
        val _ = sessionSeq.incrementAndGet()
        val shouldAbandon: Boolean
        synchronized(lock) {
            activeUtteranceId = null
            activeDocument = null
            preparedParagraphs = emptyList()
            currentParagraphIndex = 0
            currentChunkIndex = 0
            status = DocumentAudioPlaybackStatus.IDLE
            pendingPlayAfterInit = false
            shouldAbandon = focusHeld
            focusHeld = false
            publishStateLocked()
        }
        engine.shutdown()
        if (shouldAbandon) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
    }

    private fun pauseInternal(
        externalLoss: Boolean,
        transientExternalLoss: Boolean,
    ) {
        val shouldStop: Boolean
        val shouldAbandon: Boolean
        synchronized(lock) {
            shouldStop = activeUtteranceId != null
            activeUtteranceId = null
            pendingPlayAfterInit = false
            if (status == DocumentAudioPlaybackStatus.PLAYING) {
                status = DocumentAudioPlaybackStatus.PAUSED
            }
            shouldAbandon = focusHeld
            focusHeld = false
            publishStateLocked()
        }
        if (shouldStop) {
            engine.stop()
        }
        if (shouldAbandon) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(
                owner = focusOwner,
                externalLoss = externalLoss,
                transientExternalLoss = transientExternalLoss,
            )
        }
    }

    private fun ensureEngineInitialized() {
        val shouldCallInit = synchronized(lock) {
            if (engineStatus != SpokenReadoutEngineStatus.UNINITIALIZED) {
                false
            } else {
                engineStatus = SpokenReadoutEngineStatus.INITIALIZING
                publishStateLocked()
                true
            }
        }
        if (!shouldCallInit) return

        engine.initialize { initResult ->
            if (released.get()) return@initialize
            val sessionToSpeak: Long?
            synchronized(lock) {
                engineStatus = initResult
                val doc = activeDocument
                if (initResult == SpokenReadoutEngineStatus.READY && doc != null) {
                    // Re-check locale availability now that TTS engine is initialized.
                    val resolved = SpokenReadoutLocaleResolver.resolveContent(
                        rawText = doc.rawText,
                        contentKey = doc.contentKey,
                        explicitLocaleTag = doc.explicitLocaleTag,
                        contentTranslationStates = contentTranslationStatesProvider(),
                        isLanguageSupported = { tag -> engine.isLanguageAvailable(tag) },
                    )
                    activeLocaleTag = resolved.localeTag
                    missingLocaleTag = resolved.missingRequestedLocaleTag
                }
                if (initResult == SpokenReadoutEngineStatus.UNAVAILABLE ||
                    initResult == SpokenReadoutEngineStatus.LANGUAGE_MISSING
                ) {
                    pendingPlayAfterInit = false
                    if (activeDocument != null) {
                        status = DocumentAudioPlaybackStatus.ERROR
                    }
                    sessionToSpeak = null
                } else if (
                    initResult == SpokenReadoutEngineStatus.READY &&
                    pendingPlayAfterInit &&
                    status == DocumentAudioPlaybackStatus.PLAYING &&
                    !dictationListening
                ) {
                    pendingPlayAfterInit = false
                    sessionToSpeak = sessionSeq.get()
                } else {
                    pendingPlayAfterInit = false
                    sessionToSpeak = null
                }
                publishStateLocked()
            }
            if (sessionToSpeak != null) {
                speakCurrentChunk(sessionToSpeak)
            }
        }
    }

    private fun speakCurrentChunk(expectedSessionId: Long) {
        if (released.get()) return
        if (isVoiceOrRingingActive() ||
            audioFocusCoordinator.isVoiceFocusActive ||
            audioFocusCoordinator.isRingtoneFocusActive ||
            policyGate?.allowsSpokenReadout(bypassDnd = true) == false
        ) {
            pauseInternal(externalLoss = false, transientExternalLoss = false)
            return
        }

        val chunkText: String
        val utteranceId: String
        val localeTag: String?
        val rate: Float
        val needFocus: Boolean
        synchronized(lock) {
            if (released.get() ||
                sessionSeq.get() != expectedSessionId ||
                status != DocumentAudioPlaybackStatus.PLAYING ||
                engineStatus != SpokenReadoutEngineStatus.READY ||
                dictationListening
            ) {
                return
            }
            val paragraph = preparedParagraphs.getOrNull(currentParagraphIndex) ?: return
            val chunk = paragraph.chunks.getOrNull(currentChunkIndex) ?: return
            utteranceId = "doc-${utteranceSeq.incrementAndGet()}"
            activeUtteranceId = utteranceId
            chunkText = chunk
            localeTag = activeLocaleTag
            rate = playbackRate
            needFocus = !focusHeld
            publishStateLocked()
        }

        if (needFocus) {
            val focusResult = audioFocusCoordinator.requestSpokenReadoutFocus(focusOwner) { change ->
                onAudioFocusChange(change)
            }
            if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                synchronized(lock) {
                    if (activeUtteranceId == utteranceId) {
                        activeUtteranceId = null
                    }
                    if (status == DocumentAudioPlaybackStatus.PLAYING) {
                        status = DocumentAudioPlaybackStatus.PAUSED
                    }
                    publishStateLocked()
                }
                return
            }
            var abandonSuperseded = false
            synchronized(lock) {
                if (released.get() ||
                    sessionSeq.get() != expectedSessionId ||
                    activeUtteranceId != utteranceId ||
                    status != DocumentAudioPlaybackStatus.PLAYING ||
                    dictationListening
                ) {
                    if (activeUtteranceId == utteranceId) {
                        activeUtteranceId = null
                    }
                    focusHeld = false
                    abandonSuperseded = true
                    publishStateLocked()
                } else {
                    focusHeld = true
                }
            }
            if (abandonSuperseded) {
                audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
                return
            }
        }

        val volume = settingsProvider().effectiveExplicitBriefingVolume
        val started = engine.speak(
            utteranceId = utteranceId,
            text = chunkText,
            localeTag = localeTag,
            volume = volume,
            speechRate = rate,
            onDone = { completedId -> onChunkCompleted(completedId, expectedSessionId) },
            onError = { failedId, _ -> onChunkFailed(failedId, expectedSessionId) },
        )
        if (!started) {
            onChunkFailed(utteranceId, expectedSessionId)
        }
    }

    private fun onChunkCompleted(
        utteranceId: String,
        expectedSessionId: Long,
    ) {
        val shouldSpeakNext: Boolean
        val shouldAbandonFocus: Boolean
        synchronized(lock) {
            if (released.get() || activeUtteranceId != utteranceId || sessionSeq.get() != expectedSessionId) {
                return
            }
            activeUtteranceId = null
            if (status != DocumentAudioPlaybackStatus.PLAYING) {
                shouldSpeakNext = false
                shouldAbandonFocus = focusHeld
                focusHeld = false
                publishStateLocked()
            } else {
                val currentParagraph = preparedParagraphs.getOrNull(currentParagraphIndex)
                val nextChunk = currentChunkIndex + 1
                when {
                    currentParagraph != null && nextChunk < currentParagraph.chunks.size -> {
                        currentChunkIndex = nextChunk
                        shouldSpeakNext = true
                        shouldAbandonFocus = false
                    }

                    currentParagraphIndex + 1 < preparedParagraphs.size -> {
                        currentParagraphIndex += 1
                        currentChunkIndex = 0
                        shouldSpeakNext = true
                        shouldAbandonFocus = false
                    }

                    else -> {
                        status = DocumentAudioPlaybackStatus.COMPLETED
                        shouldSpeakNext = false
                        shouldAbandonFocus = focusHeld
                        focusHeld = false
                    }
                }
                publishStateLocked()
            }
        }
        if (shouldSpeakNext) {
            speakCurrentChunk(expectedSessionId)
        } else if (shouldAbandonFocus) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
    }

    private fun onChunkFailed(
        utteranceId: String,
        expectedSessionId: Long,
    ) {
        val shouldAbandonFocus: Boolean
        synchronized(lock) {
            if (released.get() || activeUtteranceId != utteranceId || sessionSeq.get() != expectedSessionId) {
                return
            }
            activeUtteranceId = null
            status = DocumentAudioPlaybackStatus.ERROR
            shouldAbandonFocus = focusHeld
            focusHeld = false
            publishStateLocked()
        }
        if (shouldAbandonFocus) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
    }

    private fun onAudioFocusChange(focusChange: Int) {
        if (focusChange != AudioManager.AUDIOFOCUS_LOSS &&
            focusChange != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            return
        }
        pauseInternal(
            externalLoss = focusChange == AudioManager.AUDIOFOCUS_LOSS,
            transientExternalLoss = focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
        )
    }

    private fun publishStateLocked() {
        val doc = activeDocument
        _state.value = DocumentAudioReaderState(
            documentId = doc?.id,
            title = doc?.title.orEmpty(),
            sourceKind = doc?.sourceKind,
            status = status,
            engineStatus = engineStatus,
            paragraphs = preparedParagraphs.map { it.text },
            currentParagraphIndex = currentParagraphIndex,
            currentChunkIndex = currentChunkIndex,
            playbackRate = playbackRate,
            activeLocaleTag = activeLocaleTag,
            missingLocaleTag = missingLocaleTag,
            isSuppressedByDictation = dictationListening,
        )
    }

    companion object {
        const val DEFAULT_PLAYBACK_RATE: Float = 1.0f

        /** Ordered speed presets exposed in the reader bar and mini-player controls. */
        val SUPPORTED_PLAYBACK_RATES: List<Float> = listOf(0.8f, 1.0f, 1.25f, 1.5f, 2.0f)
    }
}
