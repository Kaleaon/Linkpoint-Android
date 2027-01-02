package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.scene.SafetyWatchlistTier
import app.linkpoint.viewer.AlertClassification
import app.linkpoint.viewer.AlertPriority
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.PrivacyShieldRedactedSpokenStrings
import app.linkpoint.viewer.RadarAlertFormatter
import app.linkpoint.viewer.RadarAlertStrings
import app.linkpoint.viewer.chat.ChatTranslationConversationIds
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.voice.VoiceAudioRoutingState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Lifecycle & availability status of the backing Android `TextToSpeech` engine. */
enum class SpokenReadoutEngineStatus {
    UNINITIALIZED,
    INITIALIZING,
    READY,
    UNAVAILABLE,
    LANGUAGE_MISSING,
}

/** Observable state snapshot for UI settings notices, quick toggles, and `ViewerService` controls. */
data class SpokenReadoutState(
    val engineStatus: SpokenReadoutEngineStatus = SpokenReadoutEngineStatus.UNINITIALIZED,
    val isSpeaking: Boolean = false,
    val isMuted: Boolean = false,
    val isSuppressedByDictation: Boolean = false,
    val queueDepth: Int = 0,
    val activeLocaleTag: String? = null,
    val lastMissingLocaleTag: String? = null,
) {
    val isEngineDegraded: Boolean
        get() = engineStatus == SpokenReadoutEngineStatus.UNAVAILABLE ||
            engineStatus == SpokenReadoutEngineStatus.LANGUAGE_MISSING
}

/**
 * Classified alert event forwarded from [app.linkpoint.viewer.ForegroundAlertRouter] to
 * [SpokenReadoutCoordinator].
 */
sealed class SpokenAlertEvent {
    abstract val classification: AlertClassification
    open val accountScope: String? get() = null

    data class Chat(
        val entry: ChatEntry,
        override val classification: AlertClassification,
        override val accountScope: String? = null,
    ) : SpokenAlertEvent()

    data class GroupChat(
        val entry: GroupChatEntry,
        override val classification: AlertClassification,
    ) : SpokenAlertEvent()

    data class ConferenceChat(
        val entry: ConferenceChatEntry,
        override val classification: AlertClassification,
    ) : SpokenAlertEvent()

    data class RadarPresence(
        val event: RadarPresenceEvent,
        override val classification: AlertClassification,
        val watchlistTier: SafetyWatchlistTier? = null,
    ) : SpokenAlertEvent()

    data class ScriptDialogAlert(
        val dialog: ScriptDialog,
        override val classification: AlertClassification,
    ) : SpokenAlertEvent()
}

/** Pure speech request queued into [SpokenReadoutCoordinator]. */
data class SpokenReadoutItem(
    val channel: SpokenReadoutChannel,
    val priority: AlertPriority,
    val rawText: String,
    val senderId: UUID? = null,
    val senderName: String? = null,
    val messageId: Long? = null,
    val conversationId: String? = null,
    val soundEffect: UiSoundEffect? = null,
    val respectDoNotDisturb: Boolean = true,
    val enqueuedAtMs: Long = System.currentTimeMillis(),
    val explicitLocaleTag: String? = null,
    val isExplicitBriefing: Boolean = false,
    val preRedacted: Boolean = false,
    val onStarted: (() -> Unit)? = null,
    val onCompleted: (() -> Unit)? = null,
    val onInterrupted: (() -> Unit)? = null,
    val accountScope: String? = null,
    val senderNameRedacted: Boolean = false,
)

/** Resolved speech text and optional BCP-47 locale tag after querying [ChatTranslationController]. */
data class ResolvedSpokenText(
    val text: String,
    val localeTag: String?,
    val missingRequestedLocaleTag: String? = null,
)

/**
 * Pure translation and locale selector for spoken readout.
 *
 * - If [messageId] has a [MessageTranslationState.Translated] entry (and is not showing original),
 *   speaks `translatedText` in `targetLanguage` when supported by the TTS engine.
 * - Otherwise speaks [rawText] using [conversationDetectedLanguages] for [conversationId] when
 *   supported by the TTS engine.
 */
object SpokenReadoutLocaleResolver {
    fun resolve(
        rawText: String,
        messageId: Long?,
        conversationId: String?,
        explicitLocaleTag: String?,
        translationStates: Map<Long, MessageTranslationState>,
        detectedLanguages: Map<String, String>,
        isLanguageSupported: (String) -> Boolean,
    ): ResolvedSpokenText {
        val translated = messageId?.let { translationStates[it] as? MessageTranslationState.Translated }
        val textToSpeak: String
        val requestedTag: String?
        if (translated != null && !translated.showingOriginal && translated.translatedText.isNotBlank()) {
            textToSpeak = translated.translatedText
            requestedTag = translated.targetLanguage.trim().takeIf { it.isNotEmpty() }
        } else {
            textToSpeak = rawText
            requestedTag = explicitLocaleTag?.trim()?.takeIf { it.isNotEmpty() }
                ?: conversationId?.let { detectedLanguages[it] }?.trim()?.takeIf { it.isNotEmpty() }
        }
        if (requestedTag == null) {
            return ResolvedSpokenText(text = textToSpeak, localeTag = null)
        }
        return if (isLanguageSupported(requestedTag)) {
            ResolvedSpokenText(text = textToSpeak, localeTag = requestedTag)
        } else {
            ResolvedSpokenText(
                text = textToSpeak,
                localeTag = null,
                missingRequestedLocaleTag = requestedTag,
            )
        }
    }

    /**
     * Resolves spoken text and optional BCP-47 locale tag for non-chat reader content keyed by a
     * string [contentKey] in [app.linkpoint.viewer.chat.ChatTranslationController.contentStates].
     */
    fun resolveContent(
        rawText: String,
        contentKey: String?,
        explicitLocaleTag: String?,
        contentTranslationStates: Map<String, MessageTranslationState>,
        isLanguageSupported: (String) -> Boolean,
    ): ResolvedSpokenText {
        val state = contentKey?.let { contentTranslationStates[it] }
        val syntheticStates = if (state != null) mapOf(0L to state) else emptyMap()
        return resolve(
            rawText = rawText,
            messageId = if (state != null) 0L else null,
            conversationId = null,
            explicitLocaleTag = explicitLocaleTag,
            translationStates = syntheticStates,
            detectedLanguages = emptyMap(),
            isLanguageSupported = isLanguageSupported,
        )
    }
}

/**
 * Localized string templates for [SpokenReadoutFormatter.formatScriptDialog] so pure JVM unit
 * tests remain deterministic while Android resolves all strings via [LocalizedContextProvider].
 */
data class SpokenReadoutDialogStrings(
    val defaultObjectName: String = "",
    val textReplyRequested: String = "",
    val choicesInline: (choices: String) -> String = { it },
    val choicesOverflow: (count: Int, preview: String) -> String = { count, preview -> "$count: $preview" },
    val dialogHeader: (objectName: String) -> String = { objectName -> objectName },
) {
    companion object {
        fun fromContext(context: Context): SpokenReadoutDialogStrings {
            val localized = MediaAudioHostBridge.wrapLocalizedContext(context)
            return SpokenReadoutDialogStrings(
                defaultObjectName = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.SPOKEN_READOUT_DIALOG_DEFAULT_OBJECT),
                textReplyRequested = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.SPOKEN_READOUT_DIALOG_TEXT_REPLY_REQUESTED),
                choicesInline = { choices ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.SPOKEN_READOUT_DIALOG_CHOICES_INLINE, choices)
                },
                choicesOverflow = { count, preview ->
                    MediaAudioHostBridge.getQuantityString(
                        localized,
                        MediaAudioPluralsKey.SPOKEN_READOUT_DIALOG_CHOICES_OVERFLOW,
                        count,
                        count,
                        preview,
                    )
                },
                dialogHeader = { objectName ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.SPOKEN_READOUT_DIALOG_HEADER, objectName)
                },
            )
        }
    }
}

/** Pure, concise spoken phrasing and truncation helpers for chat, radar, and `llDialog` prompts. */
object SpokenReadoutFormatter {
    const val DEFAULT_MAX_UTTERANCE_CHARS: Int = 240
    private const val MAX_INLINE_DIALOG_CHOICES: Int = 4
    private val WHITESPACE_REGEX = Regex("\\s+")

    fun normalize(text: String): String = text.replace(WHITESPACE_REGEX, " ").trim()

    fun truncate(
        text: String,
        maxChars: Int = DEFAULT_MAX_UTTERANCE_CHARS,
    ): String {
        val cleaned = normalize(text)
        if (cleaned.length <= maxChars) return cleaned
        if (maxChars <= 1) return "…"
        val budget = maxChars - 1
        val lastSpace = cleaned.lastIndexOf(' ', startIndex = budget)
        val cut = if (lastSpace >= budget / 2) lastSpace else budget
        return cleaned.substring(0, cut).trimEnd() + "…"
    }

    fun formatSenderBody(
        senderName: String?,
        body: String,
        maxChars: Int = DEFAULT_MAX_UTTERANCE_CHARS,
    ): String {
        val cleanBody = normalize(body)
        if (cleanBody.isEmpty()) return ""
        val cleanSender = senderName?.let(::normalize)?.takeIf { it.isNotEmpty() }
        val combined = if (cleanSender != null) "$cleanSender: $cleanBody" else cleanBody
        return truncate(combined, maxChars)
    }

    /**
     * Formats a [ScriptDialog] (`llDialog` or `llTextBox`) into a concise spoken announcement with
     * object name, message text, and available choices.
     */
    fun formatScriptDialog(
        dialog: ScriptDialog,
        maxChars: Int = DEFAULT_MAX_UTTERANCE_CHARS,
        strings: SpokenReadoutDialogStrings = SpokenReadoutDialogStrings(),
    ): String {
        val objectName = normalize(dialog.objectName).ifEmpty { strings.defaultObjectName }
        val message = normalize(dialog.message)
        val choicesSummary = when {
            dialog.isTextBox -> strings.textReplyRequested

            dialog.visibleButtons.isEmpty() -> ""

            dialog.visibleButtons.size <= MAX_INLINE_DIALOG_CHOICES -> {
                val labels = dialog.visibleButtons.map(::normalize).filter { it.isNotEmpty() }
                if (labels.isEmpty()) "" else strings.choicesInline(labels.joinToString(", "))
            }

            else -> {
                val labels = dialog.visibleButtons.map(::normalize).filter { it.isNotEmpty() }
                if (labels.isEmpty()) {
                    ""
                } else {
                    strings.choicesOverflow(labels.size, labels.take(3).joinToString(", "))
                }
            }
        }
        val header = objectName.takeIf { it.isNotEmpty() }?.let(strings.dialogHeader).orEmpty()
        val parts = buildList {
            if (header.isNotEmpty()) {
                add(header)
            }
            if (message.isNotEmpty()) {
                add(if (message.endsWith('.') || message.endsWith('!') || message.endsWith('?')) message else "$message.")
            }
            if (choicesSummary.isNotEmpty()) {
                add(choicesSummary)
            }
        }
        return truncate(parts.joinToString(" "), maxChars)
    }
}

/** Injectable TTS engine abstraction so [SpokenReadoutCoordinator] stays JVM-testable. */
interface SpokenReadoutTtsEngine {
    fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit)
    fun isLanguageAvailable(localeTag: String): Boolean
    fun refreshLocale(locale: Locale? = null): SpokenReadoutEngineStatus? = null
    fun speak(
        utteranceId: String,
        text: String,
        localeTag: String?,
        volume: Float,
        speechRate: Float,
        onDone: (String) -> Unit,
        onError: (String, Int) -> Unit,
    ): Boolean
    fun stop()
    fun stopUtterance(utteranceId: String) {
        stop()
    }
    fun unbind(): Boolean = false
    fun setOnUnboundListener(listener: (() -> Unit)?) = Unit
    fun shutdown()
}

/**
 * Non-blocking Android [TextToSpeech] implementation.
 *
 * Initializes the system TTS service on [initDispatcher] (never blocking the main thread), configures
 * `USAGE_ASSISTANCE_ACCESSIBILITY` + `CONTENT_TYPE_SPEECH`, and degrades cleanly to
 * [SpokenReadoutEngineStatus.UNAVAILABLE] or [SpokenReadoutEngineStatus.LANGUAGE_MISSING] when no
 * TTS engine or language pack is installed.
 */
class AndroidSpokenReadoutTtsEngine(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val initDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val effectiveLocaleProvider: () -> Locale = { MediaAudioHostBridge.resolveEffectiveLocale(appContext) },
    private val ttsFactory: (Context, TextToSpeech.OnInitListener) -> TextToSpeech = { context, listener ->
        TextToSpeech(context, listener)
    },
) : SpokenReadoutTtsEngine {
    private val lock = Any()
    private var tts: TextToSpeech? = null
    private var initialized = false
    private var initializing = false
    private var shutDown = false
    private var initGeneration = 0L
    private var activeUtteranceId: String? = null
    private val pendingCallbacks = mutableListOf<(SpokenReadoutEngineStatus) -> Unit>()
    private val doneCallbacks = ConcurrentHashMap<String, (String) -> Unit>()
    private val errorCallbacks = ConcurrentHashMap<String, (String, Int) -> Unit>()

    override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
        val startGeneration: Long? = synchronized(lock) {
            if (shutDown) {
                onReady(SpokenReadoutEngineStatus.UNAVAILABLE)
                return
            }
            if (initialized) {
                val engine = tts
                val status = if (engine != null) SpokenReadoutEngineStatus.READY else SpokenReadoutEngineStatus.UNAVAILABLE
                onReady(status)
                return
            }
            pendingCallbacks += onReady
            if (initializing) {
                null
            } else {
                initializing = true
                initGeneration
            }
        }
        if (startGeneration == null) return

        val _ = scope.launch(initDispatcher) {
            var instance: TextToSpeech? = null
            var syncStatus: Int? = null
            try {
                val created = ttsFactory(appContext) { status ->
                    val current = instance
                    if (current != null) {
                        handleInitResult(startGeneration, current, status)
                    } else {
                        syncStatus = status
                    }
                }
                instance = created
                syncStatus?.let { status ->
                    handleInitResult(startGeneration, created, status)
                }
            } catch (_: RuntimeException) {
                handleInitResult(startGeneration, null, TextToSpeech.ERROR)
            }
        }
    }

    private fun handleInitResult(
        generation: Long,
        instance: TextToSpeech?,
        status: Int,
    ) {
        val callbacks: List<(SpokenReadoutEngineStatus) -> Unit>
        val resolvedStatus: SpokenReadoutEngineStatus
        var shutdownOrphan = false
        synchronized(lock) {
            if (shutDown || generation != initGeneration) {
                shutdownOrphan = instance != null
                callbacks = emptyList()
                resolvedStatus = SpokenReadoutEngineStatus.UNAVAILABLE
            } else {
                initializing = false
                callbacks = pendingCallbacks.toList()
                pendingCallbacks.clear()
                if (instance == null || status != TextToSpeech.SUCCESS) {
                    shutdownOrphan = instance != null
                    tts = null
                    initialized = false
                    activeUtteranceId = null
                    resolvedStatus = SpokenReadoutEngineStatus.UNAVAILABLE
                } else {
                    tts = instance
                    initialized = true
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                    val _ = runCatching { instance.setAudioAttributes(attrs) }
                    val _ = runCatching {
                        instance.setOnUtteranceProgressListener(
                            object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) = Unit

                                override fun onDone(utteranceId: String?) {
                                    val id = utteranceId ?: return
                                    synchronized(lock) {
                                        if (activeUtteranceId == id) {
                                            activeUtteranceId = null
                                        }
                                    }
                                    val _ = errorCallbacks.remove(id)
                                    doneCallbacks.remove(id)?.invoke(id)
                                }

                                @Deprecated("Deprecated in Android API 21")
                                override fun onError(utteranceId: String?) {
                                    val id = utteranceId ?: return
                                    synchronized(lock) {
                                        if (activeUtteranceId == id) {
                                            activeUtteranceId = null
                                        }
                                    }
                                    val _ = doneCallbacks.remove(id)
                                    errorCallbacks.remove(id)?.invoke(id, TextToSpeech.ERROR)
                                }

                                override fun onError(
                                    utteranceId: String?,
                                    errorCode: Int,
                                ) {
                                    val id = utteranceId ?: return
                                    synchronized(lock) {
                                        if (activeUtteranceId == id) {
                                            activeUtteranceId = null
                                        }
                                    }
                                    val _ = doneCallbacks.remove(id)
                                    errorCallbacks.remove(id)?.invoke(id, errorCode)
                                }
                            },
                        )
                    }
                    resolvedStatus = evaluateLanguageStatus(instance, effectiveLocaleProvider())
                }
            }
        }
        if (shutdownOrphan && instance != null) {
            val _ = runCatching { instance.shutdown() }
        }
        for (cb in callbacks) {
            cb(resolvedStatus)
        }
    }

    private fun evaluateLanguageStatus(
        instance: TextToSpeech,
        targetLocale: Locale,
    ): SpokenReadoutEngineStatus {
        val langStatus = runCatching {
            instance.isLanguageAvailable(targetLocale)
        }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        return if (
            langStatus == TextToSpeech.LANG_MISSING_DATA ||
            langStatus == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            SpokenReadoutEngineStatus.LANGUAGE_MISSING
        } else {
            val _ = runCatching { instance.setLanguage(targetLocale) }
            SpokenReadoutEngineStatus.READY
        }
    }

    override fun refreshLocale(locale: Locale?): SpokenReadoutEngineStatus? {
        val engine = synchronized(lock) {
            if (shutDown || !initialized) return null
            tts
        } ?: return null
        val targetLocale = locale ?: effectiveLocaleProvider()
        return evaluateLanguageStatus(engine, targetLocale)
    }

    override fun isLanguageAvailable(localeTag: String): Boolean {
        val engine = synchronized(lock) { tts } ?: return false
        val locale = Locale.forLanguageTag(localeTag)
        if (locale.language.isNullOrBlank()) return false
        val availability = runCatching { engine.isLanguageAvailable(locale) }
            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        return availability == TextToSpeech.LANG_AVAILABLE ||
            availability == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
            availability == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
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
        val engine = synchronized(lock) {
            val current = tts ?: return false
            activeUtteranceId = utteranceId
            current
        }
        doneCallbacks[utteranceId] = onDone
        errorCallbacks[utteranceId] = onError
        val targetLocale = localeTag?.let { Locale.forLanguageTag(it) }?.takeIf { !it.language.isNullOrBlank() }
            ?: effectiveLocaleProvider()
        val _ = runCatching { engine.setLanguage(targetLocale) }
        val _ = runCatching { engine.setSpeechRate(speechRate.coerceIn(0.5f, 2.0f)) }
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1f))
        }
        val result = runCatching {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        }.getOrDefault(TextToSpeech.ERROR)
        if (result != TextToSpeech.SUCCESS) {
            val _ = doneCallbacks.remove(utteranceId)
            val _ = errorCallbacks.remove(utteranceId)
            synchronized(lock) {
                if (activeUtteranceId == utteranceId) {
                    activeUtteranceId = null
                }
            }
            return false
        }
        return true
    }

    override fun stop() {
        val engine = synchronized(lock) {
            activeUtteranceId = null
            tts
        }
        doneCallbacks.clear()
        errorCallbacks.clear()
        if (engine != null) {
            val _ = runCatching { engine.stop() }
        }
    }

    override fun stopUtterance(utteranceId: String) {
        val _ = doneCallbacks.remove(utteranceId)
        val _ = errorCallbacks.remove(utteranceId)
        val engineToStop = synchronized(lock) {
            if (activeUtteranceId == utteranceId) {
                activeUtteranceId = null
                tts
            } else {
                null
            }
        }
        if (engineToStop != null) {
            val _ = runCatching { engineToStop.stop() }
        }
    }

    override fun unbind(): Boolean {
        val engine: TextToSpeech?
        synchronized(lock) {
            if (shutDown) return false
            initGeneration++
            initialized = false
            initializing = false
            activeUtteranceId = null
            pendingCallbacks.clear()
            engine = tts
            tts = null
        }
        doneCallbacks.clear()
        errorCallbacks.clear()
        if (engine != null) {
            val _ = runCatching {
                engine.stop()
                engine.shutdown()
            }
        }
        return true
    }

    override fun shutdown() {
        val engine: TextToSpeech?
        synchronized(lock) {
            shutDown = true
            initGeneration++
            initialized = false
            initializing = false
            activeUtteranceId = null
            pendingCallbacks.clear()
            engine = tts
            tts = null
        }
        doneCallbacks.clear()
        errorCallbacks.clear()
        if (engine != null) {
            val _ = runCatching {
                engine.stop()
                engine.shutdown()
            }
        }
    }
}

/** Detects whether any wired, USB, hearing aid, or Bluetooth headset/earbud output is connected. */
object AndroidHeadsetRouteDetector {
    fun isHeadsetOutputConnected(
        context: Context,
        voiceRoutingState: StateFlow<VoiceAudioRoutingState>? = null,
    ): Boolean {
        if (voiceRoutingState?.value?.isHeadsetActive == true) return true
        val am = context.getSystemService(AudioManager::class.java) ?: return false
        val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() ?: return false
        return outputs.any { isHeadsetDeviceType(it.type) }
    }

    internal fun isHeadsetDeviceType(deviceType: Int): Boolean {
        if (
            deviceType == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            deviceType == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            deviceType == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            deviceType == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            deviceType == AudioDeviceInfo.TYPE_USB_HEADSET ||
            deviceType == AudioDeviceInfo.TYPE_HEARING_AID
        ) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && deviceType == AudioDeviceInfo.TYPE_BLE_HEADSET) {
            return true
        }
        return false
    }
}

/**
 * Priority-aware commute spoken readout coordinator owned by [app.linkpoint.viewer.ViewerHost].
 *
 * Coordinates incoming chat, instant messages, group/conference chat, radar alerts, and `llDialog`
 * / `llTextBox` prompts with:
 * - [AppAudioFocusCoordinator]'s spoken readout lane (`USAGE_ASSISTANCE_ACCESSIBILITY`,
 *   `CONTENT_TYPE_SPEECH`, `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`) for parcel/external media ducking.
 * - Immediate interruption & suppression while [app.linkpoint.viewer.voice.ChatVoiceDictationController]
 *   is listening, or when WebRTC/Telecom voice or an incoming ringtone is active.
 * - [PrivacyShieldPolicy] redaction/suppression, DND rules, muted sender lists, and headset-only gating.
 * - Bounded backlog depth, stale low-priority local chat dropping, rapid same-sender coalescing,
 *   and word-boundary utterance truncation.
 * - [ChatTranslationController] translated text & detected conversation locale routing.
 */
class SpokenReadoutCoordinator(
    private val engine: SpokenReadoutTtsEngine,
    private val audioFocusCoordinator: AppAudioFocusCoordinator,
    private val settingsProvider: () -> AudioSettings,
    private val policyGate: SystemAudioPolicyGate? = null,
    private val isVoiceOrRingingActive: () -> Boolean = { false },
    private val isDoNotDisturb: () -> Boolean = { false },
    private val mutedIdsProvider: () -> Set<UUID> = { emptySet() },
    private val isPrivacyShieldActive: () -> Boolean = { false },
    private val isHeadsetConnected: () -> Boolean = { true },
    private val translationStatesProvider: () -> Map<Long, MessageTranslationState> = { emptyMap() },
    private val detectedLanguagesProvider: () -> Map<String, String> = { emptyMap() },
    private val radarStringsProvider: () -> RadarAlertStrings = { RadarAlertStrings() },
    private val dialogStringsProvider: () -> SpokenReadoutDialogStrings = { SpokenReadoutDialogStrings() },
    private val redactedSpokenStringsProvider: () -> PrivacyShieldRedactedSpokenStrings =
        { PrivacyShieldRedactedSpokenStrings() },
    private val canShowRadarNames: () -> Boolean = { true },
    private val canShowRadarLocation: () -> Boolean = { true },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val maxQueueDepth: Int = DEFAULT_MAX_QUEUE_DEPTH,
    private val coalesceWindowMs: Long = DEFAULT_COALESCE_WINDOW_MS,
    private val staleLowPriorityAgeMs: Long = DEFAULT_STALE_LOW_PRIORITY_AGE_MS,
    private val coldPolicyWarmUpTimeoutMs: Long = DEFAULT_COLD_POLICY_WARMUP_TIMEOUT_MS,
    private val maxUtteranceChars: Int = SpokenReadoutFormatter.DEFAULT_MAX_UTTERANCE_CHARS,
    private val isDoNotDisturbForAccount: (String) -> Boolean = { isDoNotDisturb() },
    private val mutedIdsForAccount: (String) -> Set<UUID> = { mutedIdsProvider() },
    private val canShowNameFor: (UUID?) -> Boolean = { canShowRadarNames() },
    private val redactedResidentNameProvider: () -> String = { PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME },
) {
    private data class QueuedUtterance(
        val id: String,
        val channel: SpokenReadoutChannel,
        val priority: AlertPriority,
        val senderKey: String?,
        val senderId: UUID?,
        val senderName: String?,
        val bodyText: String,
        val spokenText: String,
        val localeTag: String?,
        val enqueuedAtMs: Long,
        val redacted: Boolean,
        val isExplicitBriefing: Boolean = false,
        val onStarted: (() -> Unit)? = null,
        val onCompleted: (() -> Unit)? = null,
        val onInterrupted: (() -> Unit)? = null,
        val respectDoNotDisturb: Boolean = true,
        val accountScope: String? = null,
    )

    private fun isDoNotDisturbFor(accountScope: String?): Boolean = if (accountScope != null) {
        isDoNotDisturbForAccount(accountScope)
    } else {
        isDoNotDisturb()
    }

    private fun mutedIdsFor(accountScope: String?): Set<UUID> = if (accountScope != null) {
        mutedIdsForAccount(accountScope)
    } else {
        mutedIdsProvider()
    }

    private fun resolveRedactedResidentName(): String = redactedResidentNameProvider().trim().ifEmpty { PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME }

    private fun resolveSpokenSenderName(
        rawSenderName: String?,
        senderId: UUID?,
        isExempt: Boolean,
    ): Pair<String?, Boolean> {
        if (isExempt) {
            return rawSenderName to false
        }
        val normalizedId = senderId?.takeUnless { it == NULL_UUID }
        if (canShowNameFor(normalizedId)) {
            return rawSenderName to false
        }
        val redactedLabel = if (rawSenderName.isNullOrBlank()) null else resolveRedactedResidentName()
        return redactedLabel to true
    }

    private val lock = Any()
    private val focusOwner = Any()
    private val utteranceSeq = AtomicLong(0L)
    private val released = AtomicBoolean(false)

    private val queue = ArrayList<QueuedUtterance>()
    private var activeUtterance: QueuedUtterance? = null
    private var engineStatus: SpokenReadoutEngineStatus = SpokenReadoutEngineStatus.UNINITIALIZED
    private var sessionMuted: Boolean = false
    private var dictationListening: Boolean = false
    private var focusHeld: Boolean = false
    private var lastMissingLocaleTag: String? = null

    private val _state = MutableStateFlow(SpokenReadoutState())
    val state: StateFlow<SpokenReadoutState> = _state.asStateFlow()

    init {
        engine.setOnUnboundListener { onEngineUnbound() }
    }

    /** Lazily warms up the TTS engine in the background when Commute Mode is enabled. */
    fun warmUpIfEnabled() {
        if (released.get()) return
        if (!settingsProvider().spokenReadoutEnabled) return
        ensureEngineInitialized()
    }

    /** Notifies the coordinator that [AudioSettings] changed (e.g. Commute Mode toggled off). */
    fun onSettingsChanged(settings: AudioSettings) {
        if (released.get()) return
        if (!settings.spokenReadoutEnabled) {
            stopAndClearInternal(abandonFocus = true)
        } else {
            ensureEngineInitialized()
        }
    }

    /**
     * Re-evaluates TTS language availability against [locale] (or the active per-app locale when
     * `null`) whenever the in-app or system language changes.
     */
    fun refreshLocale(locale: Locale? = null) {
        if (released.get()) return
        val updatedStatus = engine.refreshLocale(locale) ?: return
        val shouldDrain = synchronized(lock) {
            if (
                engineStatus == SpokenReadoutEngineStatus.UNINITIALIZED ||
                engineStatus == SpokenReadoutEngineStatus.INITIALIZING
            ) {
                return
            }
            engineStatus = updatedStatus
            publishStateLocked()
            updatedStatus == SpokenReadoutEngineStatus.READY &&
                activeUtterance == null &&
                queue.isNotEmpty() &&
                !sessionMuted &&
                !dictationListening
        }
        if (shouldDrain) {
            drainNext()
        }
    }

    /** Converts a classified [SpokenAlertEvent] from `ForegroundAlertRouter` and enqueues it. */
    fun onAlertEvent(event: SpokenAlertEvent) {
        val now = clockMs()
        val item = when (event) {
            is SpokenAlertEvent.Chat -> {
                val channel = when (event.entry.kind) {
                    ChatKind.LOCAL -> SpokenReadoutChannel.LOCAL_CHAT
                    ChatKind.IM, ChatKind.OBJECT_IM -> SpokenReadoutChannel.PRIVATE_IM
                    ChatKind.SYSTEM -> return
                }
                val convId = when (event.entry.kind) {
                    ChatKind.LOCAL -> ChatTranslationConversationIds.LOCAL_CONVERSATION_ID

                    ChatKind.IM, ChatKind.OBJECT_IM -> {
                        val peerKey = (event.entry.sessionId ?: event.entry.fromId)?.toString()
                        peerKey?.let(ChatTranslationConversationIds::imConversationId)
                    }

                    ChatKind.SYSTEM -> null
                }
                val (resolvedSenderName, senderNameRedacted) = resolveSpokenSenderName(
                    rawSenderName = event.entry.fromName,
                    senderId = event.entry.fromId,
                    isExempt = event.entry.kind == ChatKind.OBJECT_IM || event.entry.outgoing,
                )
                SpokenReadoutItem(
                    channel = channel,
                    priority = event.classification.priority,
                    rawText = event.entry.text,
                    senderId = event.entry.fromId,
                    senderName = resolvedSenderName,
                    messageId = event.entry.id,
                    conversationId = convId,
                    soundEffect = event.classification.soundEffect,
                    respectDoNotDisturb = event.classification.respectDoNotDisturb,
                    enqueuedAtMs = now,
                    accountScope = event.accountScope,
                    senderNameRedacted = senderNameRedacted,
                )
            }

            is SpokenAlertEvent.GroupChat -> {
                val (resolvedSenderName, senderNameRedacted) = resolveSpokenSenderName(
                    rawSenderName = event.entry.fromName,
                    senderId = event.entry.fromId,
                    isExempt = event.entry.outgoing,
                )
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.GROUP_CHAT,
                    priority = event.classification.priority,
                    rawText = event.entry.text,
                    senderId = event.entry.fromId,
                    senderName = resolvedSenderName,
                    messageId = event.entry.id,
                    conversationId = ChatTranslationConversationIds.groupConversationId(event.entry.groupId.toString()),
                    soundEffect = event.classification.soundEffect,
                    respectDoNotDisturb = event.classification.respectDoNotDisturb,
                    enqueuedAtMs = now,
                    senderNameRedacted = senderNameRedacted,
                )
            }

            is SpokenAlertEvent.ConferenceChat -> {
                val (resolvedSenderName, senderNameRedacted) = resolveSpokenSenderName(
                    rawSenderName = event.entry.fromName,
                    senderId = event.entry.fromId,
                    isExempt = event.entry.outgoing,
                )
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.PRIVATE_IM,
                    priority = event.classification.priority,
                    rawText = event.entry.text,
                    senderId = event.entry.fromId,
                    senderName = resolvedSenderName,
                    messageId = event.entry.id,
                    conversationId = ChatTranslationConversationIds.imConversationId(event.entry.sessionId.toString()),
                    soundEffect = event.classification.soundEffect,
                    respectDoNotDisturb = event.classification.respectDoNotDisturb,
                    enqueuedAtMs = now,
                    senderNameRedacted = senderNameRedacted,
                )
            }

            is SpokenAlertEvent.RadarPresence -> {
                val avatarId = event.event.avatarId.takeUnless { it == NULL_UUID }
                val formatted = RadarAlertFormatter.formatMessage(
                    event = event.event,
                    canShowNames = canShowNameFor(avatarId),
                    canShowLocation = canShowRadarLocation(),
                    strings = radarStringsProvider(),
                    watchlistTier = event.watchlistTier,
                )
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.RADAR_ALERTS,
                    priority = event.classification.priority,
                    rawText = formatted,
                    senderId = event.event.avatarId,
                    senderName = null,
                    soundEffect = event.classification.soundEffect,
                    respectDoNotDisturb = event.classification.respectDoNotDisturb,
                    enqueuedAtMs = now,
                )
            }

            is SpokenAlertEvent.ScriptDialogAlert -> SpokenReadoutItem(
                channel = SpokenReadoutChannel.SCRIPT_DIALOGS,
                priority = event.classification.priority,
                rawText = SpokenReadoutFormatter.formatScriptDialog(
                    dialog = event.dialog,
                    maxChars = maxUtteranceChars,
                    strings = dialogStringsProvider(),
                ),
                senderId = event.dialog.objectId,
                senderName = null,
                soundEffect = event.classification.soundEffect,
                respectDoNotDisturb = event.classification.respectDoNotDisturb,
                enqueuedAtMs = now,
            )
        }
        enqueue(item)
    }

    /** Convenience helper for enqueueing a [ScriptDialog] directly. */
    fun enqueueScriptDialog(
        dialog: ScriptDialog,
        priority: AlertPriority = AlertPriority.HIGH,
    ) {
        enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.SCRIPT_DIALOGS,
                priority = priority,
                rawText = SpokenReadoutFormatter.formatScriptDialog(
                    dialog = dialog,
                    maxChars = maxUtteranceChars,
                    strings = dialogStringsProvider(),
                ),
                senderId = dialog.objectId,
                senderName = null,
                soundEffect = UiSoundEffect.ALERT,
                respectDoNotDisturb = true,
                enqueuedAtMs = clockMs(),
            ),
        )
    }

    /** Enqueues a single [SpokenReadoutItem] subject to policy, coalescing, and backlog bounds. */
    fun enqueue(item: SpokenReadoutItem) {
        val _ = enqueueInternal(item)
    }

    /**
     * Enqueues an explicit user-initiated briefing utterance (e.g. Android Auto Spoken Briefing),
     * returning `true` when accepted for playback and `false` when suppressed or blocked by policy.
     */
    fun enqueueBriefingItem(item: SpokenReadoutItem): Boolean = enqueueInternal(
        item.copy(
            isExplicitBriefing = true,
            respectDoNotDisturb = false,
        ),
    )

    private fun enqueueInternal(item: SpokenReadoutItem): Boolean {
        if (released.get()) return false
        val settings = settingsProvider()
        if (!item.isExplicitBriefing) {
            if (!settings.spokenReadoutEnabled) return false
            if (!settings.isSpokenReadoutChannelEnabled(item.channel)) return false
            if (settings.spokenReadoutHeadsetOnly && !isHeadsetConnected()) return false
        }
        if (isDoNotDisturbFor(item.accountScope) && item.respectDoNotDisturb) return false
        if (item.senderId != null && item.senderId in mutedIdsFor(item.accountScope)) return false
        val gate = policyGate
        val awaitingPolicyWarmUp = item.isExplicitBriefing && gate != null && !gate.policyState.value.isCacheWarm
        if (!awaitingPolicyWarmUp && gate?.allowsSpokenReadout(bypassDnd = !item.respectDoNotDisturb) == false) {
            return false
        }
        if (isVoiceOrRingingActive() || audioFocusCoordinator.isVoiceFocusActive || audioFocusCoordinator.isRingtoneFocusActive) {
            return false
        }

        val privacyActive = isPrivacyShieldActive()
        val spokenText: String
        val bodyText: String
        val localeTag: String?
        val senderKey: String?
        val senderName: String?
        var missingLocale: String? = null

        if (privacyActive) {
            if (item.isExplicitBriefing && item.preRedacted) {
                val normalized = SpokenReadoutFormatter.normalize(item.rawText)
                if (normalized.isEmpty()) return false
                spokenText = SpokenReadoutFormatter.truncate(normalized, maxUtteranceChars)
                bodyText = spokenText
                localeTag = null
                senderKey = null
                senderName = null
            } else {
                val redactedStrings = redactedSpokenStringsProvider()
                val redacted = PrivacyShieldPolicy.redactSpokenReadout(
                    channel = item.channel,
                    soundEffect = item.soundEffect,
                    privacyShieldActive = true,
                    redactedLocalMessage = redactedStrings.localMessage,
                    redactedGroupMessage = redactedStrings.groupMessage,
                    redactedRadarMessage = redactedStrings.radarMessage,
                    redactedDialogMessage = redactedStrings.dialogMessage,
                ) ?: return false
                spokenText = SpokenReadoutFormatter.truncate(redacted, maxUtteranceChars)
                bodyText = spokenText
                localeTag = null
                senderKey = null
                senderName = null
            }
        } else {
            val resolved = SpokenReadoutLocaleResolver.resolve(
                rawText = item.rawText,
                messageId = item.messageId,
                conversationId = item.conversationId,
                explicitLocaleTag = item.explicitLocaleTag,
                // Host translation maps belong to the primary account; companion message IDs can collide.
                translationStates = if (item.accountScope == null) translationStatesProvider() else emptyMap(),
                detectedLanguages = if (item.accountScope == null) detectedLanguagesProvider() else emptyMap(),
                isLanguageSupported = { tag -> engine.isLanguageAvailable(tag) },
            )
            missingLocale = resolved.missingRequestedLocaleTag
            bodyText = SpokenReadoutFormatter.normalize(resolved.text)
            if (bodyText.isEmpty()) return false
            spokenText = SpokenReadoutFormatter.formatSenderBody(
                senderName = item.senderName,
                body = bodyText,
                maxChars = maxUtteranceChars,
            )
            if (spokenText.isEmpty()) return false
            localeTag = resolved.localeTag
            senderName = item.senderName?.let(SpokenReadoutFormatter::normalize)?.takeIf { it.isNotEmpty() }
            val normalizedSenderId = item.senderId?.takeUnless { it == NULL_UUID }
            senderKey = when {
                normalizedSenderId != null -> "${item.channel.name}:$normalizedSenderId"
                !item.senderNameRedacted && senderName != null -> "${item.channel.name}:$senderName"
                else -> null
            }
        }

        val shouldInit: Boolean
        val shouldDrain: Boolean
        val dropped = ArrayList<QueuedUtterance>()
        synchronized(lock) {
            if (dictationListening) return false
            if (engineStatus == SpokenReadoutEngineStatus.UNAVAILABLE) return false
            if (engineStatus == SpokenReadoutEngineStatus.LANGUAGE_MISSING && item.isExplicitBriefing) return false
            if (sessionMuted) {
                if (item.isExplicitBriefing) {
                    sessionMuted = false
                } else {
                    return false
                }
            }
            if (missingLocale != null) {
                lastMissingLocaleTag = missingLocale
            }
            val now = item.enqueuedAtMs
            pruneStaleLowPriorityLocked(now, dropped)

            val coalesced = if (!item.isExplicitBriefing && !privacyActive && senderKey != null) {
                tryCoalesceLocked(
                    senderKey = senderKey,
                    accountScope = item.accountScope,
                    channel = item.channel,
                    incomingSenderName = senderName,
                    incomingBody = bodyText,
                    incomingPriority = item.priority,
                    incomingLocaleTag = localeTag,
                    incomingRespectDoNotDisturb = item.respectDoNotDisturb,
                    nowMs = now,
                )
            } else {
                false
            }

            if (!coalesced) {
                val candidate = QueuedUtterance(
                    id = "sr-${utteranceSeq.incrementAndGet()}",
                    channel = item.channel,
                    priority = item.priority,
                    senderKey = senderKey,
                    senderId = item.senderId,
                    senderName = senderName,
                    bodyText = bodyText,
                    spokenText = spokenText,
                    localeTag = localeTag,
                    enqueuedAtMs = now,
                    redacted = privacyActive,
                    isExplicitBriefing = item.isExplicitBriefing,
                    onStarted = item.onStarted,
                    onCompleted = item.onCompleted,
                    onInterrupted = item.onInterrupted,
                    respectDoNotDisturb = item.respectDoNotDisturb,
                    accountScope = item.accountScope,
                )
                if (!makeRoomForLocked(candidate.priority, dropped)) {
                    publishStateLocked()
                    return false
                }
                insertByPriorityLocked(candidate)
            }

            shouldInit = engineStatus == SpokenReadoutEngineStatus.UNINITIALIZED
            shouldDrain = engineStatus == SpokenReadoutEngineStatus.READY && activeUtterance == null
            publishStateLocked()
        }

        notifyInterrupted(dropped)
        if (awaitingPolicyWarmUp) {
            gate.startObserving()
            gate.warmUpAsync()
        }
        if (shouldInit) {
            ensureEngineInitialized()
        } else if (shouldDrain) {
            drainNext()
        }
        return true
    }

    /**
     * Immediately interrupts any active utterance when dictation starts (`listening = true`) and
     * suppresses new utterances until dictation returns to idle (`listening = false`).
     */
    fun onDictationStateChanged(listening: Boolean) {
        if (released.get()) return
        val shouldStop: Boolean
        val shouldAbandonFocus: Boolean
        val interrupted: QueuedUtterance?
        synchronized(lock) {
            if (dictationListening == listening) return
            dictationListening = listening
            if (listening) {
                interrupted = activeUtterance
                shouldStop = interrupted != null
                activeUtterance = null
                shouldAbandonFocus = focusHeld
                focusHeld = false
            } else {
                interrupted = null
                shouldStop = false
                shouldAbandonFocus = false
            }
            publishStateLocked()
        }
        if (shouldStop) {
            engine.stop()
        }
        if (shouldAbandonFocus) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
        interrupted?.onInterrupted?.invoke()
    }

    /** Immediately stops active readout and releases focus when voice or an incoming ringtone starts. */
    fun onVoiceOrRingtoneBecameActive() {
        if (released.get()) return
        val shouldStop: Boolean
        val shouldAbandonFocus: Boolean
        val interrupted: QueuedUtterance?
        synchronized(lock) {
            interrupted = activeUtterance
            shouldStop = interrupted != null
            activeUtterance = null
            shouldAbandonFocus = focusHeld
            focusHeld = false
            publishStateLocked()
        }
        if (shouldStop) {
            engine.stop()
        }
        if (shouldAbandonFocus) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
        interrupted?.onInterrupted?.invoke()
    }

    /**
     * Immediately stops active spoken readout and abandons audio focus when Android OS audio
     * policy transitions to a blocked state (external call, Silent/Vibrate, or Do Not Disturb).
     */
    fun onSystemAudioPolicyChanged() {
        if (released.get()) return
        val gate = policyGate ?: return
        val activeBypassDnd: Boolean
        val hasPendingBriefing: Boolean
        synchronized(lock) {
            val active = activeUtterance
            activeBypassDnd = active != null && !active.respectDoNotDisturb
            hasPendingBriefing = active == null && queue.any { it.isExplicitBriefing }
        }
        val cacheWarm = gate.policyState.value.isCacheWarm
        val warmAndBypassDndAllowed = cacheWarm && gate.allowsSpokenReadout(bypassDnd = true, refreshIfCold = false)
        val warmAndStrictAllowed = warmAndBypassDndAllowed && gate.allowsSpokenReadout(bypassDnd = false, refreshIfCold = false)
        val activeAllowed = if (activeBypassDnd) warmAndBypassDndAllowed else warmAndStrictAllowed
        if (cacheWarm && !hasPendingBriefing && activeAllowed) return
        val shouldStop: Boolean
        val shouldAbandonFocus: Boolean
        val interrupted = ArrayList<QueuedUtterance>()
        synchronized(lock) {
            val active = activeUtterance
            val currentActiveAllowed = if (active == null) {
                true
            } else if (!active.respectDoNotDisturb) {
                warmAndBypassDndAllowed
            } else {
                warmAndStrictAllowed
            }
            if (active != null && !currentActiveAllowed) {
                interrupted += active
                activeUtterance = null
                shouldStop = true
                shouldAbandonFocus = focusHeld
                focusHeld = false
            } else {
                shouldStop = false
                shouldAbandonFocus = false
            }
            val nowMs = if (!cacheWarm) clockMs() else 0L
            if ((cacheWarm && !warmAndBypassDndAllowed) || !cacheWarm) {
                val iterator = queue.iterator()
                while (iterator.hasNext()) {
                    val queued = iterator.next()
                    if (
                        queued.isExplicitBriefing &&
                        (cacheWarm || nowMs - queued.enqueuedAtMs > coldPolicyWarmUpTimeoutMs)
                    ) {
                        interrupted += queued
                        iterator.remove()
                    }
                }
            }
            publishStateLocked()
        }
        if (shouldStop) {
            engine.stop()
        }
        if (shouldAbandonFocus) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
        notifyInterrupted(interrupted)
        // A cold notification can be the last observer stopping. Do not query (and thereby
        // restart) the policy cache from its own invalidation callback.
        if (warmAndBypassDndAllowed) {
            drainNext()
        }
    }

    /**
     * Immediately stops active spoken readout, clears pending utterances, and abandons audio focus
     * when headset output disconnects (`ACTION_AUDIO_BECOMING_NOISY` or removed headset device).
     *
     * Explicit commute briefings are always stopped unconditionally on noisy disconnect so private
     * summaries do not leak to the device speaker. Non-briefing automatic readout utterances obey
     * `spokenReadoutHeadsetOnly` so intentional speaker playback is not suppressed.
     */
    fun onAudioBecomingNoisy() {
        if (released.get()) return
        if (settingsProvider().spokenReadoutHeadsetOnly) {
            stopAndClearInternal(abandonFocus = true)
        } else {
            stopBriefingUtterances()
        }
    }

    /** Skips the currently spoken utterance and advances to the next queued item, if any. */
    fun skipCurrent() {
        if (released.get()) return
        val interrupted: QueuedUtterance?
        val hasMore: Boolean
        val shouldAbandonFocus: Boolean
        synchronized(lock) {
            interrupted = activeUtterance
            activeUtterance = null
            hasMore = queue.isNotEmpty() && !sessionMuted && !dictationListening
            shouldAbandonFocus = !hasMore && focusHeld
            if (shouldAbandonFocus) {
                focusHeld = false
            }
            publishStateLocked()
        }
        if (interrupted != null) {
            engine.stop()
        }
        if (!hasMore && shouldAbandonFocus) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
        interrupted?.onInterrupted?.invoke()
        if (hasMore) {
            drainNext()
        }
    }

    /** Toggles transient mute/pause for spoken readout (used by notification & quick controls). */
    fun toggleMuted(): Boolean {
        val next = synchronized(lock) { !sessionMuted }
        setMuted(next)
        return next
    }

    /** Sets transient mute/pause state, immediately silencing active playback when muted. */
    fun setMuted(muted: Boolean) {
        if (released.get()) return
        val shouldStop: Boolean
        val shouldAbandonFocus: Boolean
        val interrupted = ArrayList<QueuedUtterance>()
        synchronized(lock) {
            if (sessionMuted == muted) return
            sessionMuted = muted
            if (muted) {
                activeUtterance?.let { interrupted += it }
                shouldStop = activeUtterance != null
                activeUtterance = null
                interrupted.addAll(queue)
                queue.clear()
                shouldAbandonFocus = focusHeld
                focusHeld = false
            } else {
                shouldStop = false
                shouldAbandonFocus = false
            }
            publishStateLocked()
        }
        if (shouldStop) {
            engine.stop()
        }
        if (shouldAbandonFocus) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
        notifyInterrupted(interrupted)
    }

    /** Stops active playback and clears any pending utterances. */
    fun clearQueue() {
        stopAndClearInternal(abandonFocus = true)
    }

    /**
     * Stops any active or queued explicit briefing utterances without disturbing unrelated live
     * readout items, and abandons spoken readout focus if no utterances remain.
     */
    fun stopBriefingUtterances() = stopMatchingUtterances { it.isExplicitBriefing }

    /** Remove all queued or active speech for a detached companion, without affecting other accounts. */
    fun stopCompanionUtterances(accountScope: String) = stopMatchingUtterances { it.accountScope == accountScope }

    private fun stopMatchingUtterances(matches: (QueuedUtterance) -> Boolean) {
        if (released.get()) return
        val shouldStop: Boolean
        val shouldDrainNext: Boolean
        val shouldAbandonFocus: Boolean
        val interrupted = ArrayList<QueuedUtterance>()
        synchronized(lock) {
            val activeMatches = activeUtterance?.let(matches) == true
            if (activeMatches) {
                activeUtterance?.let { interrupted += it }
                activeUtterance = null
            }
            val iterator = queue.iterator()
            while (iterator.hasNext()) {
                val queued = iterator.next()
                if (matches(queued)) {
                    interrupted += queued
                    iterator.remove()
                }
            }
            shouldStop = activeMatches
            val hasMore = activeUtterance == null && queue.isNotEmpty() && !sessionMuted && !dictationListening
            shouldDrainNext = activeMatches && hasMore
            shouldAbandonFocus = activeUtterance == null && !hasMore && focusHeld
            if (shouldAbandonFocus) {
                focusHeld = false
            }
            publishStateLocked()
        }
        if (shouldStop) {
            engine.stop()
        }
        if (shouldDrainNext) {
            drainNext()
        } else if (shouldAbandonFocus) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
        notifyInterrupted(interrupted)
    }

    /**
     * Releases this coordinator's claim on the backing TTS engine under [MemoryTrimTier.NORMAL] and
     * [MemoryTrimTier.AGGRESSIVE] pressure when idle, without interrupting active or queued speech.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        if (released.get() || tier == MemoryTrimTier.MODERATE) return
        val isIdle = synchronized(lock) {
            activeUtterance == null && queue.isEmpty()
        }
        if (!isIdle) return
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
                queue.isNotEmpty() && activeUtterance == null && !sessionMuted && !dictationListening
            } else if (activeUtterance == null && queue.isEmpty() && engineStatus != SpokenReadoutEngineStatus.UNINITIALIZED) {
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
        val shouldAbandonFocus: Boolean
        val interrupted = ArrayList<QueuedUtterance>()
        synchronized(lock) {
            activeUtterance?.let { interrupted += it }
            activeUtterance = null
            interrupted.addAll(queue)
            queue.clear()
            shouldAbandonFocus = focusHeld
            focusHeld = false
            publishStateLocked()
        }
        engine.shutdown()
        if (shouldAbandonFocus) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
        notifyInterrupted(interrupted)
    }

    private fun stopAndClearInternal(abandonFocus: Boolean) {
        val shouldStop: Boolean
        val shouldAbandon: Boolean
        val interrupted = ArrayList<QueuedUtterance>()
        synchronized(lock) {
            activeUtterance?.let { interrupted += it }
            shouldStop = activeUtterance != null
            activeUtterance = null
            interrupted.addAll(queue)
            queue.clear()
            shouldAbandon = abandonFocus && focusHeld
            if (shouldAbandon) {
                focusHeld = false
            }
            publishStateLocked()
        }
        if (shouldStop) {
            engine.stop()
        }
        if (shouldAbandon) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
        notifyInterrupted(interrupted)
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

        engine.initialize { status ->
            if (released.get()) return@initialize
            val dropped = ArrayList<QueuedUtterance>()
            val shouldDrain = synchronized(lock) {
                engineStatus = status
                if (status == SpokenReadoutEngineStatus.UNAVAILABLE) {
                    dropped.addAll(queue)
                    queue.clear()
                } else if (status != SpokenReadoutEngineStatus.READY) {
                    val iterator = queue.iterator()
                    while (iterator.hasNext()) {
                        val queued = iterator.next()
                        if (queued.isExplicitBriefing || queued.onInterrupted != null) {
                            dropped += queued
                            iterator.remove()
                        }
                    }
                }
                publishStateLocked()
                status == SpokenReadoutEngineStatus.READY &&
                    activeUtterance == null &&
                    queue.isNotEmpty() &&
                    !sessionMuted &&
                    !dictationListening
            }
            notifyInterrupted(dropped)
            if (shouldDrain) {
                drainNext()
            }
        }
    }

    private fun drainNext() {
        if (released.get()) return
        val settings = settingsProvider()
        val nextItem = synchronized(lock) { queue.firstOrNull() }
        val nextIsExplicitBriefing = nextItem?.isExplicitBriefing == true
        val voiceOrRingingBlocked = isVoiceOrRingingActive() ||
            audioFocusCoordinator.isVoiceFocusActive ||
            audioFocusCoordinator.isRingtoneFocusActive
        val gate = policyGate
        if (
            !voiceOrRingingBlocked &&
            nextIsExplicitBriefing &&
            gate != null &&
            !gate.policyState.value.isCacheWarm &&
            clockMs() - nextItem.enqueuedAtMs <= coldPolicyWarmUpTimeoutMs
        ) {
            return
        }
        val blocked = (!nextIsExplicitBriefing && !settings.spokenReadoutEnabled) ||
            (!nextIsExplicitBriefing && settings.spokenReadoutHeadsetOnly && !isHeadsetConnected()) ||
            gate?.allowsSpokenReadout(bypassDnd = true) == false ||
            voiceOrRingingBlocked

        if (blocked) {
            val interrupted = ArrayList<QueuedUtterance>()
            val shouldAbandon = synchronized(lock) {
                val had = focusHeld
                focusHeld = false
                activeUtterance?.let { interrupted += it }
                activeUtterance = null
                interrupted.addAll(queue)
                queue.clear()
                publishStateLocked()
                had
            }
            if (shouldAbandon) {
                audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
            }
            notifyInterrupted(interrupted)
            return
        }

        val next: QueuedUtterance?
        val needFocus: Boolean
        val shouldAbandonFocus: Boolean
        val dropped = ArrayList<QueuedUtterance>()
        synchronized(lock) {
            if (
                engineStatus != SpokenReadoutEngineStatus.READY ||
                activeUtterance != null ||
                sessionMuted ||
                dictationListening
            ) {
                return
            }
            pruneStaleLowPriorityLocked(clockMs(), dropped)
            var eligible: QueuedUtterance? = null
            while (queue.isNotEmpty()) {
                val candidate = queue.removeAt(0)
                val blockedBySlDnd = isDoNotDisturbFor(candidate.accountScope) && candidate.respectDoNotDisturb
                val blockedByOsDnd = policyGate?.allowsSpokenReadout(bypassDnd = !candidate.respectDoNotDisturb) == false
                val blockedByMute = candidate.senderId?.let { it in mutedIdsFor(candidate.accountScope) } == true
                if (!blockedBySlDnd && !blockedByOsDnd && !blockedByMute) {
                    eligible = candidate
                    break
                }
                dropped += candidate
            }
            if (eligible == null) {
                shouldAbandonFocus = focusHeld
                focusHeld = false
                next = null
                needFocus = false
                publishStateLocked()
            } else {
                next = eligible
                activeUtterance = next
                needFocus = !focusHeld
                shouldAbandonFocus = false
                publishStateLocked()
            }
        }

        if (shouldAbandonFocus) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
        notifyInterrupted(dropped)
        if (next == null) {
            return
        }

        if (needFocus) {
            val result = audioFocusCoordinator.requestSpokenReadoutFocus(focusOwner) { change ->
                onAudioFocusChange(change)
            }
            if (result != android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val interrupted: QueuedUtterance?
                synchronized(lock) {
                    if (activeUtterance?.id == next.id) {
                        interrupted = activeUtterance
                        activeUtterance = null
                    } else {
                        interrupted = null
                    }
                    publishStateLocked()
                }
                interrupted?.onInterrupted?.invoke()
                return
            }
            var abandonSuperseded = false
            var interruptedSuperseded: QueuedUtterance? = null
            synchronized(lock) {
                if (
                    activeUtterance?.id != next.id ||
                    sessionMuted ||
                    dictationListening ||
                    (isDoNotDisturbFor(next.accountScope) && next.respectDoNotDisturb) ||
                    next.senderId?.let { it in mutedIdsFor(next.accountScope) } == true ||
                    policyGate?.allowsSpokenReadout(bypassDnd = !next.respectDoNotDisturb) == false
                ) {
                    // Superseded while acquiring focus.
                    if (activeUtterance?.id == next.id) {
                        interruptedSuperseded = activeUtterance
                        activeUtterance = null
                    }
                    focusHeld = false
                    publishStateLocked()
                    abandonSuperseded = true
                } else {
                    focusHeld = true
                }
            }
            if (abandonSuperseded) {
                audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
                interruptedSuperseded?.onInterrupted?.invoke()
                return
            }
        }

        next.onStarted?.invoke()
        val volume = if (next.isExplicitBriefing) {
            settings.effectiveExplicitBriefingVolume
        } else {
            settings.effectiveSpokenReadoutVolume
        }
        val started = engine.speak(
            utteranceId = next.id,
            text = next.spokenText,
            localeTag = next.localeTag,
            volume = volume,
            speechRate = settings.effectiveSpokenReadoutRate,
            onDone = { completedId -> onUtteranceCompleted(completedId) },
            onError = { failedId, _ -> onUtteranceCompleted(failedId) },
        )
        if (!started) {
            onUtteranceCompleted(next.id)
        }
    }

    private fun onUtteranceCompleted(utteranceId: String) {
        val completed: QueuedUtterance
        synchronized(lock) {
            val active = activeUtterance ?: return
            if (active.id != utteranceId) return
            completed = active
            activeUtterance = null
            publishStateLocked()
        }
        completed.onCompleted?.invoke()
        val shouldDrainNext: Boolean
        val shouldAbandonFocus: Boolean
        synchronized(lock) {
            val canContinue = !released.get() && !sessionMuted && !dictationListening &&
                activeUtterance == null && queue.isNotEmpty()
            shouldDrainNext = canContinue
            shouldAbandonFocus = !canContinue && activeUtterance == null && focusHeld
            if (shouldAbandonFocus) {
                focusHeld = false
            }
            publishStateLocked()
        }
        if (shouldDrainNext) {
            drainNext()
        } else if (shouldAbandonFocus) {
            audioFocusCoordinator.abandonSpokenReadoutFocus(focusOwner)
        }
    }

    private fun onAudioFocusChange(focusChange: Int) {
        if (
            focusChange != android.media.AudioManager.AUDIOFOCUS_LOSS &&
            focusChange != android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            return
        }
        val interrupted: QueuedUtterance?
        val shouldStop: Boolean
        val shouldAbandon: Boolean
        synchronized(lock) {
            interrupted = activeUtterance
            shouldStop = interrupted != null
            activeUtterance = null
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
                externalLoss = focusChange == android.media.AudioManager.AUDIOFOCUS_LOSS,
                transientExternalLoss = focusChange == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            )
        }
        interrupted?.onInterrupted?.invoke()
    }

    private fun notifyInterrupted(utterances: List<QueuedUtterance>) {
        for (utterance in utterances) {
            utterance.onInterrupted?.invoke()
        }
    }

    private fun pruneStaleLowPriorityLocked(
        nowMs: Long,
        dropped: MutableList<QueuedUtterance>,
    ) {
        if (staleLowPriorityAgeMs <= 0L) return
        val iterator = queue.iterator()
        while (iterator.hasNext()) {
            val item = iterator.next()
            if (item.priority == AlertPriority.LOW && nowMs - item.enqueuedAtMs > staleLowPriorityAgeMs) {
                dropped += item
                iterator.remove()
            }
        }
    }

    private fun tryCoalesceLocked(
        senderKey: String,
        accountScope: String?,
        channel: SpokenReadoutChannel,
        incomingSenderName: String?,
        incomingBody: String,
        incomingPriority: AlertPriority,
        incomingLocaleTag: String?,
        incomingRespectDoNotDisturb: Boolean,
        nowMs: Long,
    ): Boolean {
        if (coalesceWindowMs <= 0L) return false
        for (i in queue.indices.reversed()) {
            val existing = queue[i]
            if (existing.redacted) continue
            if (existing.senderKey == senderKey &&
                existing.accountScope == accountScope &&
                existing.channel == channel &&
                existing.senderName == incomingSenderName &&
                nowMs - existing.enqueuedAtMs <= coalesceWindowMs
            ) {
                val mergedBody = "${existing.bodyText}. $incomingBody"
                val mergedSpoken = SpokenReadoutFormatter.formatSenderBody(
                    senderName = existing.senderName,
                    body = mergedBody,
                    maxChars = maxUtteranceChars,
                )
                val mergedPriority = if (incomingPriority.ordinal > existing.priority.ordinal) {
                    incomingPriority
                } else {
                    existing.priority
                }
                val updated = existing.copy(
                    priority = mergedPriority,
                    bodyText = mergedBody,
                    spokenText = mergedSpoken,
                    localeTag = incomingLocaleTag ?: existing.localeTag,
                    enqueuedAtMs = nowMs,
                    respectDoNotDisturb = existing.respectDoNotDisturb && incomingRespectDoNotDisturb,
                )
                val _ = queue.removeAt(i)
                insertByPriorityLocked(updated)
                return true
            }
        }
        return false
    }

    private fun makeRoomForLocked(
        incomingPriority: AlertPriority,
        dropped: MutableList<QueuedUtterance>,
    ): Boolean {
        if (queue.size < maxQueueDepth) return true
        // Prefer dropping the oldest LOW priority item under burst load.
        val oldestLowIndex = queue.indexOfFirst { it.priority == AlertPriority.LOW }
        if (oldestLowIndex >= 0) {
            dropped += queue.removeAt(oldestLowIndex)
            return true
        }
        // Otherwise drop the oldest item with priority <= incomingPriority.
        val lowestPriority = queue.minByOrNull { it.priority.ordinal }?.priority ?: return false
        if (incomingPriority.ordinal < lowestPriority.ordinal) {
            return false
        }
        val dropIndex = queue.indexOfFirst { it.priority == lowestPriority }
        if (dropIndex >= 0) {
            dropped += queue.removeAt(dropIndex)
            return true
        }
        return false
    }

    private fun insertByPriorityLocked(item: QueuedUtterance) {
        val insertIndex = queue.indexOfFirst { it.priority.ordinal < item.priority.ordinal }
        if (insertIndex < 0) {
            val _ = queue.add(item)
        } else {
            queue.add(insertIndex, item)
        }
    }

    private fun publishStateLocked() {
        _state.value = SpokenReadoutState(
            engineStatus = engineStatus,
            isSpeaking = activeUtterance != null,
            isMuted = sessionMuted,
            isSuppressedByDictation = dictationListening,
            queueDepth = queue.size,
            activeLocaleTag = activeUtterance?.localeTag,
            lastMissingLocaleTag = lastMissingLocaleTag,
        )
    }

    companion object {
        const val DEFAULT_MAX_QUEUE_DEPTH: Int = 16
        const val DEFAULT_COALESCE_WINDOW_MS: Long = 4_000L
        const val DEFAULT_STALE_LOW_PRIORITY_AGE_MS: Long = 15_000L
        const val DEFAULT_COLD_POLICY_WARMUP_TIMEOUT_MS: Long = 5_000L
        private val NULL_UUID: UUID = UUID(0L, 0L)
    }
}
