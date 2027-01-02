package app.linkpoint.viewer.voice

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.chat.TranslationResult
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.chat.AdHocTranslationOutcome
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Typed error states surfaced by on-device voice live captions for localized UI rendering. */
enum class VoiceCaptionError {
    LANGUAGE_UNAVAILABLE,
    RECOGNIZER_BUSY,
    AUDIO_INTERRUPTED,
    UNAVAILABLE,
}

/** Per-segment on-device translation lifecycle state for a finalized voice caption. */
enum class VoiceCaptionTranslationStatus {
    NONE,
    TRANSLATING,
    TRANSLATED,
    MODEL_DOWNLOAD_REQUIRED,
    SKIPPED,
    FAILED,
}

/**
 * Governance metadata surfaced when translating a voice caption requires downloading an offline
 * ML Kit language pack under metered-network or low-storage constraints.
 */
data class VoiceCaptionModelDownloadPrompt(
    val segmentId: Long,
    val sourceText: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val estimatedSizeMb: Int,
    val isMeteredConnection: Boolean,
    val wifiOnlyEnabled: Boolean,
    val isLowStorage: Boolean,
)

/** A single speaker-attributed live caption line (partial or finalized). */
data class VoiceCaptionSegment(
    val id: Long,
    val speakerId: UUID?,
    val speakerName: String,
    val text: String,
    val timestampMs: Long,
    val isFinal: Boolean,
    val translatedText: String? = null,
    val sourceLanguage: String? = null,
    val targetLanguage: String? = null,
    val translationStatus: VoiceCaptionTranslationStatus = VoiceCaptionTranslationStatus.NONE,
) {
    /**
     * Formats this caption segment consistently for 3D bubbles and off-screen radar pills using
     * the active [translationEnabled] and [displayMode] preferences.
     */
    fun formattedCaptionText(
        translationEnabled: Boolean,
        displayMode: VoiceCaptionDisplayMode,
        compact: Boolean = false,
    ): String {
        val translated = translatedText?.trim()?.takeIf { translationEnabled && it.isNotEmpty() }
            ?: return text
        return when (displayMode) {
            VoiceCaptionDisplayMode.TRANSLATED_ONLY -> translated

            VoiceCaptionDisplayMode.BILINGUAL -> if (compact) {
                "$translated ($text)"
            } else {
                "$translated\n$text"
            }
        }
    }
}

/**
 * Immutable snapshot of cleared voice caption transcript state returned by
 * [VoiceLiveCaptionController.clearTranscript] so callers can offer an Undo restore.
 */
class VoiceCaptionTranscriptSnapshot internal constructor(
    val segments: List<VoiceCaptionSegment>,
    val partialSegment: VoiceCaptionSegment?,
    internal val undoToken: Any,
) {
    /** Whether this snapshot has neither finalized segments nor a non-blank partial caption. */
    val isEmpty: Boolean
        get() = segments.isEmpty() && partialSegment?.text.isNullOrBlank()
}

/** UI-observable state for incoming WebRTC voice live captions and session transcripts. */
data class VoiceCaptionState(
    val supported: Boolean = false,
    val enabled: Boolean = false,
    val active: Boolean = false,
    val activeSpeakerName: String? = null,
    val segments: List<VoiceCaptionSegment> = emptyList(),
    val partialSegment: VoiceCaptionSegment? = null,
    val error: VoiceCaptionError? = null,
    val translationEnabled: Boolean = false,
    val spokenLanguageTag: String? = null,
    val displayMode: VoiceCaptionDisplayMode = VoiceCaptionDisplayMode.BILINGUAL,
    val layoutMode: VoiceCaptionLayoutMode = VoiceCaptionLayoutMode.BOTH,
    val verticalOffsetFraction: Float = 0f,
    val activeCaptionsBySpeaker: Map<UUID, VoiceCaptionSegment> = emptyMap(),
    val pendingModelDownload: VoiceCaptionModelDownloadPrompt? = null,
) {
    /**
     * Returns up to [maxLines] latest lines for the compact overlay, combining recent finalized
     * segments with any live partial caption at the bottom.
     */
    fun visibleLines(maxLines: Int = 2): List<VoiceCaptionSegment> {
        if (maxLines <= 0) return emptyList()
        val partial = partialSegment?.takeIf { it.text.isNotBlank() }
        if (partial == null) {
            return segments.takeLast(maxLines)
        }
        val finalSlots = (maxLines - 1).coerceAtLeast(0)
        return segments.takeLast(finalSlots) + partial
    }

    /**
     * Returns a bounded map of active live and recent finalized voice caption segments keyed by
     * `speakerId`, filtered by [maxAgeMs] relative to [nowMs] and prioritized by live speech and
     * recency.
     */
    fun activeSpeakerCaptions(
        nowMs: Long,
        maxAgeMs: Long = DEFAULT_SPATIAL_CAPTION_WINDOW_MS,
        maxSpeakers: Int = MAX_SPATIAL_CAPTION_SPEAKERS,
    ): Map<UUID, VoiceCaptionSegment> {
        if (maxSpeakers <= 0) return emptyMap()
        val source = if (activeCaptionsBySpeaker.isNotEmpty()) {
            activeCaptionsBySpeaker
        } else {
            buildActiveCaptionsBySpeaker(
                segments = segments,
                partialSegment = partialSegment,
                maxSpeakers = maxSpeakers,
            )
        }
        if (source.isEmpty()) return emptyMap()
        val effectiveWindow = maxAgeMs.coerceAtLeast(0L)
        val fresh = ArrayList<VoiceCaptionSegment>(source.size)
        for (seg in source.values) {
            if (seg.speakerId == null || seg.text.isBlank()) continue
            if (!seg.isFinal) {
                fresh += seg
            } else if (effectiveWindow > 0L) {
                val ageMs = (nowMs - seg.timestampMs).coerceAtLeast(0L)
                if (ageMs < effectiveWindow) {
                    fresh += seg
                }
            }
        }
        if (fresh.isEmpty()) return emptyMap()
        fresh.sortWith(
            compareBy<VoiceCaptionSegment> { it.isFinal }
                .thenByDescending { it.timestampMs }
                .thenByDescending { it.id },
        )
        val out = LinkedHashMap<UUID, VoiceCaptionSegment>(minOf(fresh.size, maxSpeakers))
        for (seg in fresh) {
            val id = seg.speakerId ?: continue
            if (out.size >= maxSpeakers) break
            out[id] = seg
        }
        return out
    }

    /**
     * Returns up to [maxLines] recent caption segments whose speaker has no resolved 3D scene
     * position (either `speakerId == null` or not in [positionedSpeakerIds]) for clean 2D bar
     * fallback in [VoiceCaptionLayoutMode.SPATIAL_AND_EDGE].
     */
    fun unpositionedFallbackLines(
        positionedSpeakerIds: Set<UUID>,
        maxLines: Int = 2,
    ): List<VoiceCaptionSegment> {
        if (maxLines <= 0) return emptyList()
        val unpositionedFinal = segments.filter { seg ->
            seg.text.isNotBlank() && (seg.speakerId == null || seg.speakerId !in positionedSpeakerIds)
        }
        val unpositionedPartial = partialSegment?.takeIf { seg ->
            seg.text.isNotBlank() && (seg.speakerId == null || seg.speakerId !in positionedSpeakerIds)
        }
        if (unpositionedPartial == null) {
            return unpositionedFinal.takeLast(maxLines)
        }
        val finalSlots = (maxLines - 1).coerceAtLeast(0)
        return unpositionedFinal.takeLast(finalSlots) + unpositionedPartial
    }

    /** Whether there is any finalized or partial caption content available to copy or save. */
    val hasTranscript: Boolean
        get() = segments.isNotEmpty() || !partialSegment?.text.isNullOrBlank()

    /**
     * Formats the session transcript as timestamped lines for copy/save.
     * Outputs bilingual lines with language pair, translated text, and original text when a
     * translation is present, and preserves single-language `Speaker: text` formatting otherwise.
     */
    fun formatTranscript(
        locale: Locale = LocaleFormatters.defaultLocale(),
        resolveSpeakerLabel: (VoiceCaptionSegment) -> String = { it.speakerName },
        formatTimestamp: (Long) -> String = { timestampMs -> formatCaptionTimestamp(timestampMs, locale) },
    ): String {
        val all = buildList {
            addAll(segments)
            val partial = partialSegment
            if (partial != null && partial.text.isNotBlank()) {
                add(partial)
            }
        }
        return all.joinToString(separator = "\n") { seg ->
            val time = formatTimestamp(seg.timestampMs)
            val speaker = resolveSpeakerLabel(seg)
            val translated = seg.translatedText?.takeIf { it.isNotBlank() }
            if (translated != null) {
                val src = seg.sourceLanguage?.takeIf { it.isNotBlank() }
                val dst = seg.targetLanguage?.takeIf { it.isNotBlank() }
                val langPair = if (src != null && dst != null) {
                    " [${src.uppercase(locale)}->${dst.uppercase(locale)}]"
                } else {
                    ""
                }
                "[$time] $speaker$langPair: $translated (${seg.text})"
            } else {
                "[$time] $speaker: ${seg.text}"
            }
        }
    }

    companion object {
        const val DEFAULT_SPATIAL_CAPTION_WINDOW_MS: Long = 6_000L
        const val MAX_SPATIAL_CAPTION_SPEAKERS: Int = 8

        /**
         * Builds a bounded per-speaker map of the latest live partial or finalized caption per
         * `speakerId`, prioritizing live partial segments and newest timestamps.
         */
        fun buildActiveCaptionsBySpeaker(
            segments: List<VoiceCaptionSegment>,
            partialSegment: VoiceCaptionSegment?,
            maxSpeakers: Int = MAX_SPATIAL_CAPTION_SPEAKERS,
        ): Map<UUID, VoiceCaptionSegment> {
            if (maxSpeakers <= 0) return emptyMap()
            val latestBySpeaker = LinkedHashMap<UUID, VoiceCaptionSegment>()
            for (seg in segments) {
                val id = seg.speakerId ?: continue
                if (seg.text.isBlank()) continue
                latestBySpeaker[id] = seg
            }
            val partial = partialSegment?.takeIf { it.text.isNotBlank() }
            if (partial != null && partial.speakerId != null) {
                latestBySpeaker[partial.speakerId] = partial
            }
            if (latestBySpeaker.size <= maxSpeakers) return latestBySpeaker
            val ordered = latestBySpeaker.values.sortedWith(
                compareBy<VoiceCaptionSegment> { it.isFinal }
                    .thenByDescending { it.timestampMs }
                    .thenByDescending { it.id },
            )
            val bounded = LinkedHashMap<UUID, VoiceCaptionSegment>(maxSpeakers)
            for (seg in ordered) {
                val id = seg.speakerId ?: continue
                if (bounded.size >= maxSpeakers) break
                bounded[id] = seg
            }
            return bounded
        }

        internal fun formatCaptionTimestamp(
            timestampMs: Long,
            locale: Locale = LocaleFormatters.defaultLocale(),
            zoneId: ZoneId = ZoneId.systemDefault(),
        ): String = DateTimeFormatter.ofPattern("HH:mm:ss", locale)
            .withDecimalStyle(DecimalStyle.of(locale))
            .format(Instant.ofEpochMilli(timestampMs).atZone(zoneId))
    }
}

/** Platform capability checks for API 33+ on-device pipe-fed speech recognition. */
object VoiceLiveCaptionCapabilities {
    /**
     * Live voice captions require Android 13 (API 33) for `RecognizerIntent.EXTRA_AUDIO_SOURCE`
     * and an installed on-device `SpeechRecognizer`.
     */
    fun isSupported(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return try {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context.applicationContext)
        } catch (_: RuntimeException) {
            false
        }
    }
}

/** Callback events emitted by a [VoiceCaptionRecognizerClient]. */
interface VoiceCaptionRecognizerCallback {
    fun onPartialCaption(text: String)
    fun onFinalCaption(text: String)
    fun onRecognizerError(errorCode: Int, recoverable: Boolean)
}

/** Abstraction over the pipe-fed on-device [SpeechRecognizer] for JVM unit testing. */
interface VoiceCaptionRecognizerClient {
    fun start(ringBuffer: VoiceCaptionPcmRingBuffer, callback: VoiceCaptionRecognizerCallback)
    fun start(
        ringBuffer: VoiceCaptionPcmRingBuffer,
        callback: VoiceCaptionRecognizerCallback,
        languageTagOverride: String?,
    ) {
        start(ringBuffer, callback)
    }
    fun stop()
    fun release()
}

/**
 * Android 13+ (API 33+) on-device [SpeechRecognizer] client fed from [VoiceCaptionPcmRingBuffer]
 * via a `ParcelFileDescriptor.createPipe()` stream.
 */
class AndroidPipeVoiceCaptionRecognizer(
    context: Context,
    private val languageTagProvider: () -> String = { resolveLanguageTag(context) },
) : VoiceCaptionRecognizerClient {
    private val appContext = context.applicationContext ?: context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val stateLock = Any()

    private var activeRingBuffer: VoiceCaptionPcmRingBuffer? = null
    private var activeCallback: VoiceCaptionRecognizerCallback? = null
    private var activeLanguageTagOverride: String? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var readPipeFd: ParcelFileDescriptor? = null
    private var writePipeFd: ParcelFileDescriptor? = null
    private var pumpThread: Thread? = null
    private var sessionGeneration: Long = 0L

    override fun start(ringBuffer: VoiceCaptionPcmRingBuffer, callback: VoiceCaptionRecognizerCallback) {
        startInternal(ringBuffer, callback, languageTagOverride = null)
    }

    override fun start(
        ringBuffer: VoiceCaptionPcmRingBuffer,
        callback: VoiceCaptionRecognizerCallback,
        languageTagOverride: String?,
    ) {
        startInternal(ringBuffer, callback, languageTagOverride = languageTagOverride)
    }

    private fun startInternal(
        ringBuffer: VoiceCaptionPcmRingBuffer,
        callback: VoiceCaptionRecognizerCallback,
        languageTagOverride: String?,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val gen: Long
        synchronized(stateLock) {
            if (running.getAndSet(true)) return
            activeRingBuffer = ringBuffer
            activeCallback = callback
            activeLanguageTagOverride = languageTagOverride?.takeIf { it.isNotBlank() }
            gen = ++sessionGeneration
        }
        ringBuffer.reset()
        postOnMain { startSessionOnMain(gen) }
    }

    override fun stop() {
        val prevBuffer: VoiceCaptionPcmRingBuffer?
        val prevThread: Thread?
        synchronized(stateLock) {
            if (!running.getAndSet(false)) return
            sessionGeneration++
            prevBuffer = activeRingBuffer
            activeRingBuffer = null
            activeCallback = null
            activeLanguageTagOverride = null
            prevThread = pumpThread
            pumpThread = null
        }
        prevBuffer?.close()
        closePipes()
        prevThread?.interrupt()
        postOnMain { destroyRecognizerOnMain() }
    }

    override fun release() {
        stop()
    }

    private fun startSessionOnMain(expectedGeneration: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val ringBuffer: VoiceCaptionPcmRingBuffer
        val callback: VoiceCaptionRecognizerCallback
        synchronized(stateLock) {
            if (!running.get() || sessionGeneration != expectedGeneration) return
            ringBuffer = activeRingBuffer ?: return
            callback = activeCallback ?: return
        }

        destroyRecognizerOnMain()
        closePipes()

        val pipe = try {
            ParcelFileDescriptor.createPipe()
        } catch (_: IOException) {
            callback.onRecognizerError(SpeechRecognizer.ERROR_AUDIO, recoverable = false)
            return
        }
        val readFd = pipe[0]
        val writeFd = pipe[1]

        val recognizer = try {
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
                closeQuietly(readFd)
                closeQuietly(writeFd)
                callback.onRecognizerError(SpeechRecognizer.ERROR_CLIENT, recoverable = false)
                return
            }
            SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
        } catch (_: RuntimeException) {
            closeQuietly(readFd)
            closeQuietly(writeFd)
            callback.onRecognizerError(SpeechRecognizer.ERROR_CLIENT, recoverable = false)
            return
        }

        synchronized(stateLock) {
            if (!running.get() || sessionGeneration != expectedGeneration) {
                closeQuietly(readFd)
                closeQuietly(writeFd)
                val _ = runCatching { recognizer.destroy() }
                return
            }
            speechRecognizer = recognizer
            readPipeFd = readFd
            writePipeFd = writeFd
        }

        recognizer.setRecognitionListener(
            object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!isGenerationActive(expectedGeneration)) return
                    val text = extractBestTranscript(partialResults)
                    if (text.isNotEmpty()) {
                        callback.onPartialCaption(text)
                    }
                }

                override fun onSegmentResults(segmentResults: Bundle) {
                    if (!isGenerationActive(expectedGeneration)) return
                    val text = extractBestTranscript(segmentResults)
                    if (text.isNotEmpty()) {
                        callback.onFinalCaption(text)
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (!isGenerationActive(expectedGeneration)) return
                    val text = extractBestTranscript(results)
                    if (text.isNotEmpty()) {
                        callback.onFinalCaption(text)
                    }
                    scheduleRestart(expectedGeneration)
                }

                override fun onEndOfSegmentedSession() {
                    if (!isGenerationActive(expectedGeneration)) return
                    scheduleRestart(expectedGeneration)
                }

                override fun onError(error: Int) {
                    if (!isGenerationActive(expectedGeneration)) return
                    val recoverable = error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    callback.onRecognizerError(error, recoverable = recoverable)
                    if (recoverable) {
                        scheduleRestart(expectedGeneration)
                    }
                }
            },
        )

        val resolvedLanguageTag = synchronized(stateLock) { activeLanguageTagOverride } ?: languageTagProvider()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, resolvedLanguageTag)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, VoiceCaptionPcmRingBuffer.TARGET_SAMPLE_RATE_HZ)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, VoiceCaptionPcmRingBuffer.TARGET_CHANNEL_COUNT)
            putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        }

        startPumpThread(expectedGeneration, ringBuffer, writeFd)
        try {
            recognizer.startListening(intent)
        } catch (_: RuntimeException) {
            closePipes()
            destroyRecognizerOnMain()
            callback.onRecognizerError(SpeechRecognizer.ERROR_CLIENT, recoverable = false)
        }
    }

    private fun startPumpThread(
        expectedGeneration: Long,
        ringBuffer: VoiceCaptionPcmRingBuffer,
        writeFd: ParcelFileDescriptor,
    ) {
        val thread = Thread(
            {
                val chunk = ByteArray(PUMP_CHUNK_BYTES)
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(writeFd).use { out ->
                        while (isGenerationActive(expectedGeneration) && !Thread.currentThread().isInterrupted) {
                            val read = ringBuffer.read(chunk, 0, chunk.size, timeoutMs = 150L)
                            if (read < 0) break
                            if (read > 0) {
                                out.write(chunk, 0, read)
                            }
                        }
                    }
                } catch (_: IOException) {
                    // Pipe closed on stop/restart.
                }
            },
            "LinkpointVoiceCaptionPipe",
        ).apply {
            isDaemon = true
        }
        synchronized(stateLock) {
            pumpThread?.interrupt()
            pumpThread = thread
        }
        thread.start()
    }

    private fun scheduleRestart(previousGeneration: Long) {
        val nextGen: Long
        synchronized(stateLock) {
            if (!running.get() || sessionGeneration != previousGeneration) return
            nextGen = ++sessionGeneration
        }
        mainHandler.postDelayed({ startSessionOnMain(nextGen) }, RESTART_DELAY_MS)
    }

    private fun isGenerationActive(expectedGeneration: Long): Boolean = synchronized(stateLock) {
        running.get() && sessionGeneration == expectedGeneration
    }

    private fun destroyRecognizerOnMain() {
        val current = synchronized(stateLock) {
            val r = speechRecognizer
            speechRecognizer = null
            r
        }
        if (current != null) {
            val _ = runCatching { current.setRecognitionListener(null) }
            val _ = runCatching { current.cancel() }
            val _ = runCatching { current.destroy() }
        }
    }

    private fun closePipes() {
        val r: ParcelFileDescriptor?
        val w: ParcelFileDescriptor?
        synchronized(stateLock) {
            r = readPipeFd
            w = writePipeFd
            readPipeFd = null
            writePipeFd = null
        }
        closeQuietly(w)
        closeQuietly(r)
    }

    private fun postOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            val _ = mainHandler.post(block)
        }
    }

    private fun extractBestTranscript(bundle: Bundle?): String {
        val matches = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return ""
        return matches.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    }

    private fun closeQuietly(pfd: ParcelFileDescriptor?) {
        if (pfd != null) {
            val _ = runCatching { pfd.close() }
        }
    }

    companion object {
        private const val PUMP_CHUNK_BYTES = 1600 // 50 ms of 16 kHz mono PCM16
        private const val RESTART_DELAY_MS = 200L

        internal fun resolveLanguageTag(context: Context): String = MediaAudioHostBridge.resolveEffectiveLanguageTag(context)

        fun resolveLanguageTagForRefresh(context: Context): String {
            val localized = MediaAudioHostBridge.wrapLocalizedContext(context)
            val configTag = runCatching {
                val locales = localized.resources?.configuration?.locales
                if (locales != null && !locales.isEmpty) locales[0]?.toLanguageTag().orEmpty() else ""
            }.getOrDefault("")
            if (configTag.isNotBlank() && configTag != "und") {
                return configTag
            }
            return resolveLanguageTag(context)
        }
    }
}

/**
 * Coordinates opt-in incoming WebRTC voice live captions:
 * - Gates audio tapping and recognizer lifecycle on API 33+ on-device availability, user opt-in,
 *   and active voice connection.
 * - Feeds decoded remote PCM frames into a bounded [VoiceCaptionPcmRingBuffer].
 * - Correlates partial and finalized caption segments with the active speaking remote participant
 *   from [VoiceController.participants] so each caption displays the speaker's name.
 */
class VoiceLiveCaptionController(
    private val isSupportedProvider: () -> Boolean,
    private val recognizerClient: VoiceCaptionRecognizerClient,
    private val setAudioTap: (enabled: Boolean, sink: VoiceRemoteAudioSink?) -> Unit,
    private val resolveSpeakerName: (UUID) -> String?,
    private val localAgentIdProvider: () -> UUID? = { null },
    private val unknownSpeakerLabel: String = "—",
    private val initialEnabled: Boolean = false,
    maxStoredSegments: Int = DEFAULT_MAX_SEGMENTS,
    private val speakerHoldWindowMs: Long = DEFAULT_SPEAKER_HOLD_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    internal val ringBuffer: VoiceCaptionPcmRingBuffer = VoiceCaptionPcmRingBuffer(),
    initialTranslationEnabled: Boolean = false,
    initialSpokenLanguageTag: String? = null,
    initialDisplayMode: VoiceCaptionDisplayMode = VoiceCaptionDisplayMode.BILINGUAL,
    initialLayoutMode: VoiceCaptionLayoutMode = VoiceCaptionLayoutMode.BOTH,
    initialVerticalOffsetFraction: Float = 0f,
    translationScope: CoroutineScope? = null,
    private val translationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val translateAdHoc: (
        suspend (text: String, allowMeteredDownload: Boolean) -> AdHocTranslationOutcome
    )? = null,
) {
    constructor(
        context: Context,
        voiceEngine: AndroidWebRtcVoiceEngine,
        resolveSpeakerName: (UUID) -> String?,
        localAgentIdProvider: () -> UUID?,
        initialEnabled: Boolean = false,
        maxStoredSegments: Int = DEFAULT_MAX_SEGMENTS,
        ringBufferCapacityBytes: Int = VoiceCaptionPcmRingBuffer.DEFAULT_CAPACITY_BYTES,
        initialTranslationEnabled: Boolean = false,
        initialSpokenLanguageTag: String? = null,
        initialDisplayMode: VoiceCaptionDisplayMode = VoiceCaptionDisplayMode.BILINGUAL,
        initialLayoutMode: VoiceCaptionLayoutMode = VoiceCaptionLayoutMode.BOTH,
        initialVerticalOffsetFraction: Float = 0f,
        translationScope: CoroutineScope? = null,
        translateAdHoc: (
            suspend (text: String, allowMeteredDownload: Boolean) -> AdHocTranslationOutcome
        )? = null,
    ) : this(
        isSupportedProvider = { VoiceLiveCaptionCapabilities.isSupported(context) },
        recognizerClient = AndroidPipeVoiceCaptionRecognizer(context),
        setAudioTap = { enabled, sink -> voiceEngine.setRemoteAudioTap(enabled, sink) },
        resolveSpeakerName = resolveSpeakerName,
        localAgentIdProvider = localAgentIdProvider,
        initialEnabled = initialEnabled,
        maxStoredSegments = maxStoredSegments,
        ringBuffer = VoiceCaptionPcmRingBuffer(capacityBytes = ringBufferCapacityBytes),
        initialTranslationEnabled = initialTranslationEnabled,
        initialSpokenLanguageTag = initialSpokenLanguageTag,
        initialDisplayMode = initialDisplayMode,
        initialLayoutMode = initialLayoutMode,
        initialVerticalOffsetFraction = initialVerticalOffsetFraction,
        translationScope = translationScope,
        translateAdHoc = translateAdHoc,
    )

    private val lock = Any()
    private val supported: Boolean = isSupportedProvider()
    private var enabled: Boolean = supported && initialEnabled
    private var maxStoredSegmentsLimit: Int = maxStoredSegments.coerceAtLeast(1)

    val maxStoredSegments: Int
        get() = synchronized(lock) { maxStoredSegmentsLimit }

    val ringBufferCapacityBytes: Int
        get() = ringBuffer.capacityBytes
    private var translationEnabled: Boolean = initialTranslationEnabled
    private var spokenLanguageTag: String? = initialSpokenLanguageTag?.trim()?.takeIf { it.isNotEmpty() }
    private var displayMode: VoiceCaptionDisplayMode = initialDisplayMode
    private var layoutMode: VoiceCaptionLayoutMode = initialLayoutMode
    private var verticalOffsetFraction: Float = sanitizeVerticalOffsetFraction(initialVerticalOffsetFraction)
    private var activeTranslationScope: CoroutineScope? = translationScope
    private var translationGeneration: Long = 0L
    private val translationJobs = mutableMapOf<Long, Job>()
    private var voiceSessionState: VoiceSessionState = VoiceSessionState.IDLE
    private var pipelineActive: Boolean = false
    private var nextSegmentId: Long = 1L

    // Identity is unique to this clear on this controller; never retain cleared transcript text here.
    private var pendingTranscriptUndoToken: Any? = null
    private var lastActiveSpeakerId: UUID? = null
    private var lastActiveSpeakerName: String? = null
    private var lastSpeakerSeenAtMs: Long = 0L
    private var currentParticipants: Map<UUID, VoiceParticipant> = emptyMap()
    private var observerJobs: List<Job> = emptyList()

    private val _state = MutableStateFlow(
        VoiceCaptionState(
            supported = supported,
            enabled = enabled,
            active = false,
            translationEnabled = translationEnabled,
            spokenLanguageTag = spokenLanguageTag,
            displayMode = displayMode,
            layoutMode = layoutMode,
            verticalOffsetFraction = verticalOffsetFraction,
        ),
    )
    val state: StateFlow<VoiceCaptionState> = _state.asStateFlow()

    private val pcmSink = VoiceRemoteAudioSink { audioData, bitsPerSample, sampleRate, channels, frames, _ ->
        if (!pipelineActive) return@VoiceRemoteAudioSink
        val _ = ringBuffer.writePcm16(
            audioData = audioData,
            bitsPerSample = bitsPerSample,
            sampleRate = sampleRate,
            channelCount = channels,
            numberOfFrames = frames,
        )
    }

    private val recognizerCallback = object : VoiceCaptionRecognizerCallback {
        override fun onPartialCaption(text: String) {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return
            synchronized(lock) {
                if (!pipelineActive) return
                val (speakerId, speakerName) = resolveCurrentSpeakerLocked()
                val partial = VoiceCaptionSegment(
                    id = nextSegmentId,
                    speakerId = speakerId,
                    speakerName = speakerName,
                    text = trimmed,
                    timestampMs = clockMs(),
                    isFinal = false,
                )
                val currentSegments = _state.value.segments
                _state.value = _state.value.copy(
                    activeSpeakerName = speakerName.takeIf { it != unknownSpeakerLabel },
                    partialSegment = partial,
                    activeCaptionsBySpeaker = VoiceCaptionState.buildActiveCaptionsBySpeaker(
                        segments = currentSegments,
                        partialSegment = partial,
                    ),
                    error = null,
                )
            }
        }

        override fun onFinalCaption(text: String) {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return
            var translateSegmentId: Long? = null
            var capturedGeneration = 0L
            synchronized(lock) {
                if (!pipelineActive) return
                val (speakerId, speakerName) = resolveCurrentSpeakerLocked()
                val shouldTranslate = translationEnabled && translateAdHoc != null && activeTranslationScope != null
                val finalized = VoiceCaptionSegment(
                    id = nextSegmentId++,
                    speakerId = speakerId,
                    speakerName = speakerName,
                    text = trimmed,
                    timestampMs = clockMs(),
                    isFinal = true,
                    translationStatus = if (shouldTranslate) {
                        VoiceCaptionTranslationStatus.TRANSLATING
                    } else {
                        VoiceCaptionTranslationStatus.NONE
                    },
                )
                val updated = (_state.value.segments + finalized).takeLast(maxStoredSegmentsLimit)
                val nextPendingPrompt = cancelEvictedTranslationJobsLocked(updated)
                _state.value = _state.value.copy(
                    activeSpeakerName = speakerName.takeIf { it != unknownSpeakerLabel },
                    segments = updated,
                    partialSegment = null,
                    activeCaptionsBySpeaker = VoiceCaptionState.buildActiveCaptionsBySpeaker(
                        segments = updated,
                        partialSegment = null,
                    ),
                    error = null,
                    pendingModelDownload = nextPendingPrompt,
                )
                if (shouldTranslate) {
                    translateSegmentId = finalized.id
                    capturedGeneration = translationGeneration
                }
            }
            val segId = translateSegmentId
            if (segId != null) {
                launchSegmentTranslation(
                    segmentId = segId,
                    sourceText = trimmed,
                    generation = capturedGeneration,
                    allowMeteredDownload = false,
                )
            }
        }

        override fun onRecognizerError(errorCode: Int, recoverable: Boolean) {
            synchronized(lock) {
                if (!pipelineActive) return
                val currentSegments = _state.value.segments
                val rebuiltMap = VoiceCaptionState.buildActiveCaptionsBySpeaker(
                    segments = currentSegments,
                    partialSegment = null,
                )
                if (recoverable) {
                    _state.value = _state.value.copy(
                        partialSegment = null,
                        activeCaptionsBySpeaker = rebuiltMap,
                    )
                } else {
                    _state.value = _state.value.copy(
                        partialSegment = null,
                        activeCaptionsBySpeaker = rebuiltMap,
                        error = mapError(errorCode),
                    )
                }
            }
        }
    }

    /** Subscribes to [voiceController]'s session state and participant speaking updates. */
    fun startObserving(scope: CoroutineScope, voiceController: VoiceController) {
        synchronized(lock) {
            if (activeTranslationScope == null) {
                activeTranslationScope = scope
            }
            observerJobs.forEach { it.cancel() }
            observerJobs = listOf(
                scope.launch {
                    voiceController.state.collect { onVoiceSessionStateChanged(it) }
                },
                scope.launch {
                    voiceController.participants.collect { onParticipantsUpdated(it) }
                },
            )
        }
    }

    /** Enables or disables on-device translation of finalized voice captions. */
    fun setTranslationEnabled(enable: Boolean) {
        synchronized(lock) {
            if (translationEnabled == enable) return
            translationEnabled = enable
            if (!enable) {
                cancelTranslationJobsLocked()
                val cleanedSegments = _state.value.segments.map { seg ->
                    if (seg.translationStatus == VoiceCaptionTranslationStatus.TRANSLATING) {
                        seg.copy(translationStatus = VoiceCaptionTranslationStatus.NONE)
                    } else {
                        seg
                    }
                }
                _state.value = _state.value.copy(
                    translationEnabled = false,
                    segments = cleanedSegments,
                    activeCaptionsBySpeaker = VoiceCaptionState.buildActiveCaptionsBySpeaker(
                        segments = cleanedSegments,
                        partialSegment = _state.value.partialSegment,
                    ),
                    pendingModelDownload = null,
                )
            } else {
                _state.value = _state.value.copy(translationEnabled = true)
            }
        }
    }

    /**
     * Sets an optional BCP-47 spoken language override for the on-device speech recognizer.
     * Pass `null` or blank to follow the active app locale. Restarts an active recognition
     * session cleanly while preserving finalized transcript segments.
     */
    fun setSpokenLanguageTag(languageTag: String?) {
        val normalized = languageTag?.trim()?.takeIf { it.isNotEmpty() }
        synchronized(lock) {
            if (spokenLanguageTag == normalized) return
            spokenLanguageTag = normalized
            _state.value = _state.value.copy(
                spokenLanguageTag = normalized,
                error = null,
            )
            if (pipelineActive) {
                stopPipelineLocked()
                reconcilePipelineLocked()
            }
        }
    }

    /** Sets whether translated captions render as bilingual or translated-only lines. */
    fun setDisplayMode(mode: VoiceCaptionDisplayMode) {
        synchronized(lock) {
            if (displayMode == mode) return
            displayMode = mode
            _state.value = _state.value.copy(displayMode = mode)
        }
    }

    /** Sets the spatial presentation mode for live captions independently of translation mode. */
    fun setLayoutMode(mode: VoiceCaptionLayoutMode) {
        synchronized(lock) {
            if (layoutMode == mode) return
            layoutMode = mode
            _state.value = _state.value.copy(layoutMode = mode)
        }
    }

    /** Sets the normalized vertical offset fraction (`-1f..1f`) for the live caption rail. */
    fun setVerticalOffsetFraction(fraction: Float) {
        val sanitized = sanitizeVerticalOffsetFraction(fraction)
        synchronized(lock) {
            if (verticalOffsetFraction == sanitized) return
            verticalOffsetFraction = sanitized
            _state.value = _state.value.copy(verticalOffsetFraction = sanitized)
        }
    }

    private fun sanitizeVerticalOffsetFraction(fraction: Float): Float = if (fraction.isFinite() && fraction in -1f..1f) fraction else 0f

    /**
     * Confirms a pending governed offline language-pack download and retries translating the
     * triggering caption segment. Low-storage blocks cannot be bypassed.
     */
    fun confirmPendingModelDownload() {
        var promptToRetry: VoiceCaptionModelDownloadPrompt? = null
        var capturedGeneration = 0L
        synchronized(lock) {
            val prompt = _state.value.pendingModelDownload ?: return
            if (prompt.isLowStorage) {
                _state.value = _state.value.copy(pendingModelDownload = null)
                return
            }
            val updatedSegments = _state.value.segments.map { seg ->
                if (seg.id == prompt.segmentId) {
                    seg.copy(translationStatus = VoiceCaptionTranslationStatus.TRANSLATING)
                } else {
                    seg
                }
            }
            _state.value = _state.value.copy(
                segments = updatedSegments,
                pendingModelDownload = null,
            )
            if (translationEnabled && translateAdHoc != null && activeTranslationScope != null) {
                promptToRetry = prompt
                capturedGeneration = translationGeneration
            }
        }
        val prompt = promptToRetry ?: return
        launchSegmentTranslation(
            segmentId = prompt.segmentId,
            sourceText = prompt.sourceText,
            generation = capturedGeneration,
            allowMeteredDownload = true,
        )
    }

    /** Dismisses the pending offline model download banner while keeping original captions visible. */
    fun dismissPendingModelDownload() {
        synchronized(lock) {
            if (_state.value.pendingModelDownload != null) {
                _state.value = _state.value.copy(pendingModelDownload = null)
            }
        }
    }

    /** Enables or disables live captions. Ignored when unsupported on the current device/API. */
    fun setEnabled(enable: Boolean) {
        synchronized(lock) {
            if (!supported) {
                enabled = false
                _state.value = _state.value.copy(supported = false, enabled = false, active = false)
                return
            }
            if (enabled == enable) return
            enabled = enable
            _state.value = _state.value.copy(
                enabled = enable,
                error = if (!enable) null else _state.value.error,
            )
            reconcilePipelineLocked()
        }
    }

    /** Updates the observed WebRTC voice session state and reconciles capture/recognition. */
    fun onVoiceSessionStateChanged(newState: VoiceSessionState) {
        synchronized(lock) {
            val wasConnected = voiceSessionState == VoiceSessionState.CONNECTED
            if (wasConnected && newState != VoiceSessionState.CONNECTED) {
                pendingTranscriptUndoToken = null
            }
            voiceSessionState = newState
            if (!wasConnected && newState == VoiceSessionState.CONNECTED) {
                // New voice session starts fresh speaker tracking.
                lastActiveSpeakerId = null
                lastActiveSpeakerName = null
                lastSpeakerSeenAtMs = 0L
            }
            reconcilePipelineLocked()
        }
    }

    /** Updates the current WebRTC voice participant energy/speaking snapshot. */
    fun onParticipantsUpdated(participants: Map<UUID, VoiceParticipant>) {
        synchronized(lock) {
            currentParticipants = participants
            val localId = localAgentIdProvider()
            val topSpeaker = participants.values
                .asSequence()
                .filter { it.speaking && it.agentId != localId }
                .maxByOrNull { it.level }
            if (topSpeaker != null) {
                val resolved = resolveDisplayName(topSpeaker.agentId)
                lastActiveSpeakerId = topSpeaker.agentId
                lastActiveSpeakerName = resolved
                lastSpeakerSeenAtMs = clockMs()
                if (_state.value.activeSpeakerName != resolved) {
                    _state.value = _state.value.copy(activeSpeakerName = resolved)
                }
            }
        }
    }

    /**
     * Restarts an active on-device recognition session so the recognizer rebuilds its
     * `RecognizerIntent` with the latest active app locale while keeping finalized [VoiceCaptionState.segments].
     */
    fun refreshLocale(refreshContext: Context? = null) {
        val languageTagOverride = refreshContext?.let {
            AndroidPipeVoiceCaptionRecognizer.resolveLanguageTagForRefresh(it)
        }
        synchronized(lock) {
            if (!pipelineActive) return
            stopPipelineLocked()
            reconcilePipelineLocked(languageTagOverride = languageTagOverride)
        }
    }

    /** Updates the maximum number of retained finalized caption segments and trims excess history. */
    fun updateMaxStoredSegments(newMaxSegments: Int) {
        val clamped = newMaxSegments.coerceAtLeast(1)
        synchronized(lock) {
            maxStoredSegmentsLimit = clamped
            retainSegmentsLocked(maxCount = clamped, clearPartial = false)
        }
    }

    /**
     * Releases evictable caption history according to [tier] while keeping any active live partial
     * caption intact under [MemoryTrimTier.NORMAL] pressure (and while the pipeline is active).
     */
    fun trimMemory(tier: MemoryTrimTier) {
        synchronized(lock) {
            when (tier) {
                MemoryTrimTier.MODERATE -> Unit

                MemoryTrimTier.NORMAL -> {
                    val targetCount = (maxStoredSegmentsLimit / 2).coerceAtLeast(1)
                    retainSegmentsLocked(maxCount = targetCount, clearPartial = false)
                    if (!pipelineActive) {
                        ringBuffer.clear()
                    }
                }

                MemoryTrimTier.AGGRESSIVE -> {
                    if (!pipelineActive) {
                        pendingTranscriptUndoToken = null
                        retainSegmentsLocked(maxCount = 0, clearPartial = true)
                        ringBuffer.clear()
                    } else {
                        val targetCount = (maxStoredSegmentsLimit / 4)
                            .coerceAtLeast(1)
                            .coerceAtMost(AGGRESSIVE_ACTIVE_MAX_SEGMENTS)
                        retainSegmentsLocked(maxCount = targetCount, clearPartial = false)
                    }
                }
            }
        }
    }

    /**
     * Clears stored session transcript lines and any live partial caption, returning a
     * [VoiceCaptionTranscriptSnapshot] that can be passed to [restoreTranscript] for Undo.
     */
    @IgnorableReturnValue
    fun clearTranscript(): VoiceCaptionTranscriptSnapshot = synchronized(lock) {
        val current = _state.value
        val snapshot = VoiceCaptionTranscriptSnapshot(
            segments = current.segments,
            partialSegment = current.partialSegment,
            undoToken = Any(),
        )
        pendingTranscriptUndoToken = snapshot.undoToken.takeUnless { snapshot.isEmpty }
        cancelTranslationJobsLocked()
        _state.value = current.copy(
            segments = emptyList(),
            partialSegment = null,
            activeCaptionsBySpeaker = emptyMap(),
            error = null,
            pendingModelDownload = null,
        )
        snapshot
    }

    /**
     * Restores a previously cleared [snapshot] ahead of any newer captions captured since
     * [clearTranscript], honoring [maxStoredSegmentsLimit] and preserving any active live partial.
     */
    @IgnorableReturnValue
    fun restoreTranscript(snapshot: VoiceCaptionTranscriptSnapshot): Boolean = synchronized(lock) {
        if (snapshot.isEmpty || pendingTranscriptUndoToken !== snapshot.undoToken) return@synchronized false
        pendingTranscriptUndoToken = null
        val current = _state.value
        val existingIds = current.segments.mapTo(HashSet(current.segments.size)) { it.id }
        val prepended = snapshot.segments.filter { it.id !in existingIds }
        val merged = prepended + current.segments
        val retained = if (merged.size > maxStoredSegmentsLimit) {
            merged.takeLast(maxStoredSegmentsLimit)
        } else {
            merged
        }
        val nextPartial = current.partialSegment
            ?: snapshot.partialSegment?.takeIf { it.text.isNotBlank() }
        val nextPendingPrompt = cancelEvictedTranslationJobsLocked(retained)
        _state.value = current.copy(
            segments = retained,
            partialSegment = nextPartial,
            activeCaptionsBySpeaker = VoiceCaptionState.buildActiveCaptionsBySpeaker(
                segments = retained,
                partialSegment = nextPartial,
            ),
            pendingModelDownload = nextPendingPrompt,
        )
        true
    }

    /** Stops captioning and clears session-scoped transcript data (e.g. on logout/account switch). */
    fun resetForDisconnect() {
        synchronized(lock) {
            pendingTranscriptUndoToken = null
            cancelTranslationJobsLocked()
            voiceSessionState = VoiceSessionState.IDLE
            currentParticipants = emptyMap()
            lastActiveSpeakerId = null
            lastActiveSpeakerName = null
            lastSpeakerSeenAtMs = 0L
            stopPipelineLocked()
            _state.value = _state.value.copy(
                active = false,
                activeSpeakerName = null,
                segments = emptyList(),
                partialSegment = null,
                activeCaptionsBySpeaker = emptyMap(),
                error = null,
                pendingModelDownload = null,
            )
        }
    }

    /** Releases observers, audio tap, ring buffer, and recognizer resources. */
    fun release() {
        synchronized(lock) {
            pendingTranscriptUndoToken = null
            cancelTranslationJobsLocked()
            observerJobs.forEach { it.cancel() }
            observerJobs = emptyList()
            stopPipelineLocked()
            recognizerClient.release()
            _state.value = _state.value.copy(pendingModelDownload = null)
        }
    }

    private fun launchSegmentTranslation(
        segmentId: Long,
        sourceText: String,
        generation: Long,
        allowMeteredDownload: Boolean,
    ) {
        val translator = translateAdHoc ?: return
        val scope = synchronized(lock) { activeTranslationScope } ?: return
        val job = scope.launch(translationDispatcher) {
            val outcome = try {
                translator(sourceText, allowMeteredDownload)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                synchronized(lock) {
                    translationJobs.remove(segmentId)
                    if (generation != translationGeneration || !translationEnabled) return@synchronized
                    patchSegmentLocked(segmentId) { seg ->
                        seg.copy(translationStatus = VoiceCaptionTranslationStatus.FAILED)
                    }
                }
                return@launch
            }
            synchronized(lock) {
                translationJobs.remove(segmentId)
                if (generation != translationGeneration || !translationEnabled) return@synchronized
                when (val res = outcome.result) {
                    is TranslationResult.Translated -> {
                        patchSegmentLocked(segmentId) { seg ->
                            seg.copy(
                                translatedText = res.translatedText,
                                sourceLanguage = res.sourceLanguage,
                                targetLanguage = res.targetLanguage,
                                translationStatus = VoiceCaptionTranslationStatus.TRANSLATED,
                            )
                        }
                        if (_state.value.pendingModelDownload?.segmentId == segmentId) {
                            _state.value = _state.value.copy(pendingModelDownload = null)
                        }
                    }

                    is TranslationResult.ModelDownloadRequired -> {
                        patchSegmentLocked(segmentId) { seg ->
                            seg.copy(
                                sourceLanguage = res.sourceLanguage,
                                targetLanguage = res.targetLanguage,
                                translationStatus = VoiceCaptionTranslationStatus.MODEL_DOWNLOAD_REQUIRED,
                            )
                        }
                        _state.value = _state.value.copy(
                            pendingModelDownload = VoiceCaptionModelDownloadPrompt(
                                segmentId = segmentId,
                                sourceText = sourceText,
                                sourceLanguage = res.sourceLanguage,
                                targetLanguage = res.targetLanguage,
                                estimatedSizeMb = res.estimatedSizeMb,
                                isMeteredConnection = outcome.isMeteredConnection,
                                wifiOnlyEnabled = outcome.wifiOnlyEnabled,
                                isLowStorage = outcome.isLowStorage,
                            ),
                        )
                    }

                    is TranslationResult.Skipped -> {
                        patchSegmentLocked(segmentId) { seg ->
                            seg.copy(translationStatus = VoiceCaptionTranslationStatus.SKIPPED)
                        }
                    }

                    is TranslationResult.Error -> {
                        patchSegmentLocked(segmentId) { seg ->
                            seg.copy(translationStatus = VoiceCaptionTranslationStatus.FAILED)
                        }
                    }
                }
            }
        }
        synchronized(lock) {
            if (generation != translationGeneration || !translationEnabled) {
                job.cancel()
            } else {
                translationJobs.put(segmentId, job)?.cancel()
            }
        }
    }

    private fun patchSegmentLocked(
        segmentId: Long,
        transform: (VoiceCaptionSegment) -> VoiceCaptionSegment,
    ) {
        val current = _state.value.segments
        val idx = current.indexOfFirst { it.id == segmentId }
        if (idx < 0) return
        val updated = current.toMutableList()
        updated[idx] = transform(current[idx])
        _state.value = _state.value.copy(
            segments = updated,
            activeCaptionsBySpeaker = VoiceCaptionState.buildActiveCaptionsBySpeaker(
                segments = updated,
                partialSegment = _state.value.partialSegment,
            ),
        )
    }

    private fun retainSegmentsLocked(
        maxCount: Int,
        clearPartial: Boolean,
    ) {
        val current = _state.value
        val kept = when {
            maxCount <= 0 -> emptyList()
            current.segments.size > maxCount -> current.segments.takeLast(maxCount)
            else -> current.segments
        }
        val nextPartial = if (clearPartial) null else current.partialSegment
        if (kept.size == current.segments.size && nextPartial == current.partialSegment) {
            return
        }
        val nextPendingPrompt = cancelEvictedTranslationJobsLocked(kept)
        _state.value = current.copy(
            segments = kept,
            partialSegment = nextPartial,
            activeCaptionsBySpeaker = VoiceCaptionState.buildActiveCaptionsBySpeaker(
                segments = kept,
                partialSegment = nextPartial,
            ),
            pendingModelDownload = nextPendingPrompt,
        )
    }

    private fun cancelEvictedTranslationJobsLocked(
        keptSegments: List<VoiceCaptionSegment>,
    ): VoiceCaptionModelDownloadPrompt? {
        val currentPrompt = _state.value.pendingModelDownload
        if (translationJobs.isEmpty() && currentPrompt == null) {
            return null
        }
        val keptIds = keptSegments.mapTo(HashSet(keptSegments.size)) { it.id }
        val iterator = translationJobs.entries.iterator()
        while (iterator.hasNext()) {
            val (segmentId, job) = iterator.next()
            if (segmentId !in keptIds) {
                iterator.remove()
                job.cancel()
            }
        }
        return currentPrompt?.takeIf { it.segmentId in keptIds }
    }

    private fun cancelTranslationJobsLocked() {
        translationGeneration++
        translationJobs.values.forEach { it.cancel() }
        translationJobs.clear()
    }

    private fun reconcilePipelineLocked(languageTagOverride: String? = null) {
        val shouldRun = supported && enabled && voiceSessionState == VoiceSessionState.CONNECTED
        if (shouldRun && !pipelineActive) {
            pipelineActive = true
            ringBuffer.reset()
            setAudioTap(true, pcmSink)
            val effectiveLanguageTag = spokenLanguageTag ?: languageTagOverride?.takeIf { it.isNotBlank() }
            if (effectiveLanguageTag != null) {
                recognizerClient.start(ringBuffer, recognizerCallback, effectiveLanguageTag)
            } else {
                recognizerClient.start(ringBuffer, recognizerCallback)
            }
            _state.value = _state.value.copy(active = true, error = null)
        } else if (!shouldRun && pipelineActive) {
            stopPipelineLocked()
        }
    }

    private fun stopPipelineLocked() {
        pipelineActive = false
        setAudioTap(false, null)
        ringBuffer.close()
        recognizerClient.stop()
        _state.value = _state.value.copy(
            active = false,
            partialSegment = null,
            activeCaptionsBySpeaker = VoiceCaptionState.buildActiveCaptionsBySpeaker(
                segments = _state.value.segments,
                partialSegment = null,
            ),
        )
    }

    private fun resolveCurrentSpeakerLocked(): Pair<UUID?, String> {
        val localId = localAgentIdProvider()
        val now = clockMs()
        val activeSpeaking = currentParticipants.values
            .asSequence()
            .filter { it.speaking && it.agentId != localId }
            .maxByOrNull { it.level }
        if (activeSpeaking != null) {
            val name = resolveDisplayName(activeSpeaking.agentId)
            lastActiveSpeakerId = activeSpeaking.agentId
            lastActiveSpeakerName = name
            lastSpeakerSeenAtMs = now
            return activeSpeaking.agentId to name
        }
        val heldId = lastActiveSpeakerId
        val heldName = lastActiveSpeakerName
        if (heldId != null && heldName != null && (now - lastSpeakerSeenAtMs) <= speakerHoldWindowMs) {
            val resolvedHeldName = resolveDisplayName(heldId)
            lastActiveSpeakerName = resolvedHeldName
            return heldId to resolvedHeldName
        }
        return null to unknownSpeakerLabel
    }

    private fun resolveDisplayName(agentId: UUID): String {
        val resolved = resolveSpeakerName(agentId)?.trim()
        return if (!resolved.isNullOrEmpty() && resolved != "—") {
            resolved
        } else {
            agentId.toString().take(8)
        }
    }

    companion object {
        const val DEFAULT_MAX_SEGMENTS: Int = 200
        const val DEFAULT_SPEAKER_HOLD_MS: Long = 2_500L
        private const val AGGRESSIVE_ACTIVE_MAX_SEGMENTS: Int = 16

        internal fun mapError(errorCode: Int): VoiceCaptionError = when (errorCode) {
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            -> VoiceCaptionError.LANGUAGE_UNAVAILABLE

            SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                VoiceCaptionError.RECOGNIZER_BUSY

            SpeechRecognizer.ERROR_AUDIO ->
                VoiceCaptionError.AUDIO_INTERRUPTED

            else ->
                VoiceCaptionError.UNAVAILABLE
        }
    }
}
