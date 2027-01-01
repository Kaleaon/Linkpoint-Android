package app.linkpoint.viewer.chat

import android.util.Log
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.ExternalStorageSnapshot
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.chat.ChatTranslationEngine
import app.linkpoint.core.chat.LanguagePackDownloadState
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.chat.TranslationExclusionPolicy
import app.linkpoint.core.chat.TranslationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * User-facing chat translation failures. The controller and engine stay
 * resource-free: the host maps each case to a localized string resource,
 * and the English [defaultMessage] keeps JVM tests and previews stable.
 */
enum class ChatTranslationError(
    val defaultMessage: String,
) {
    TRANSLATION_FAILED("Translation failed"),
    LANGUAGE_DETECTION_UNAVAILABLE("Language detection unavailable. Check Google Play services and retry when the model is ready."),
    DOWNLOAD_FAILED("Download failed"),
    DELETE_FAILED("Delete failed"),
    INSUFFICIENT_STORAGE("Insufficient storage space"),
    INSUFFICIENT_STORAGE_DOWNLOAD("Insufficient free storage to download language pack"),
    OFFLINE_PACK_REQUIRED("Offline language pack required"),
}

/**
 * Prompt emitted when a required offline language pack is not yet downloaded and the user
 * should confirm downloading ~30 MB (especially when Wi-Fi-only is enabled on a metered connection).
 */
data class PendingModelDownloadPrompt(
    val sourceLanguage: String,
    val targetLanguage: String,
    val estimatedSizeMb: Int,
    val isMeteredConnection: Boolean,
    val wifiOnlyEnabled: Boolean,
    val messageId: Long?,
    val rawText: String?,
    val isLowStorage: Boolean = false,
    val contentKey: String? = null,
)

/**
 * Coordinates on-demand message translations, per-conversation auto-translation, outgoing reply
 * previews, metered-network model download prompts, and offline language pack management.
 */
class ChatTranslationController(
    private val engine: ChatTranslationEngine,
    private val scope: CoroutineScope,
    private val targetLanguageProvider: () -> String,
    private val wifiOnlyProvider: () -> Boolean,
    private val isMeteredNetworkProvider: () -> Boolean,
    private val governance: TranslationModelGovernance? = null,
    private val errorMessageProvider: (ChatTranslationError) -> String = { it.defaultMessage },
    maxMessageStates: Int = DEFAULT_MAX_MESSAGE_STATES,
    private val maxConversationDetectedLanguages: Int = DEFAULT_MAX_CONVERSATION_DETECTED_LANGUAGES,
    private val maxContentStates: Int = DEFAULT_MAX_CONTENT_STATES,
) {
    init {
        require(maxMessageStates > 0) { "maxMessageStates must be positive" }
        require(maxConversationDetectedLanguages > 0) { "maxConversationDetectedLanguages must be positive" }
        require(maxContentStates > 0) { "maxContentStates must be positive" }
    }
    private val _messageStates = MutableStateFlow<Map<Long, MessageTranslationState>>(emptyMap())
    val messageStates: StateFlow<Map<Long, MessageTranslationState>> = _messageStates.asStateFlow()

    private val _contentStates = MutableStateFlow<Map<String, MessageTranslationState>>(emptyMap())
    val contentStates: StateFlow<Map<String, MessageTranslationState>> = _contentStates.asStateFlow()

    private val _conversationDetectedLanguages = MutableStateFlow<Map<String, String>>(emptyMap())
    val conversationDetectedLanguages: StateFlow<Map<String, String>> = _conversationDetectedLanguages.asStateFlow()

    private val _downloadedModels = MutableStateFlow<Set<String>>(emptySet())
    val downloadedModels: StateFlow<Set<String>> = _downloadedModels.asStateFlow()

    private val _packDownloadStates = MutableStateFlow<Map<String, LanguagePackDownloadState>>(emptyMap())
    val packDownloadStates: StateFlow<Map<String, LanguagePackDownloadState>> = _packDownloadStates.asStateFlow()

    private val _pendingDownloadPrompt = MutableStateFlow<PendingModelDownloadPrompt?>(null)
    val pendingDownloadPrompt: StateFlow<PendingModelDownloadPrompt?> = _pendingDownloadPrompt.asStateFlow()

    private val _sessionEpoch = MutableStateFlow(0L)
    val sessionEpoch: StateFlow<Long> = _sessionEpoch.asStateFlow()

    private val inFlightJobs = HashMap<Long, Job>()
    private val inFlightContentJobs = HashMap<String, Job>()
    private val autoTranslatedIds = LinkedHashSet<Long>()
    private val stateLock = Any()
    private var maxMessageStatesLimit: Int = maxMessageStates

    val currentMaxMessageStates: Int
        get() = synchronized(stateLock) { maxMessageStatesLimit }

    val translationEngine: ChatTranslationEngine
        get() = engine

    fun autoTranslatedIdCount(): Int = synchronized(stateLock) { autoTranslatedIds.size }

    /**
     * Updates runtime translation limits (e.g., after device tier reclassification). Prunes
     * eldest non-loading message states and excess auto-translated IDs before forwarding
     * translator and cache caps to [engine].
     */
    fun updateLimits(
        maxLiveTranslators: Int,
        translationCacheMaxEntries: Int,
        maxMessageStates: Int,
    ) {
        require(maxLiveTranslators > 0) { "maxLiveTranslators must be positive" }
        require(translationCacheMaxEntries > 0) { "translationCacheMaxEntries must be positive" }
        require(maxMessageStates > 0) { "maxMessageStates must be positive" }
        synchronized(stateLock) {
            maxMessageStatesLimit = maxMessageStates
            val current = _messageStates.value
            if (current.size > maxMessageStatesLimit) {
                val updated = LinkedHashMap<Long, MessageTranslationState>(current.size)
                updated.putAll(current)
                val iterator = updated.entries.iterator()
                while (updated.size > maxMessageStatesLimit && iterator.hasNext()) {
                    val entry = iterator.next()
                    if (entry.value !is MessageTranslationState.Loading) {
                        iterator.remove()
                    }
                }
                _messageStates.value = updated
            }
            val autoIterator = autoTranslatedIds.iterator()
            while (autoTranslatedIds.size > maxMessageStatesLimit && autoIterator.hasNext()) {
                val _ = autoIterator.next()
                autoIterator.remove()
            }
        }
        engine.updateLimits(
            maxCachedTranslators = maxLiveTranslators,
            maxCacheEntries = translationCacheMaxEntries,
        )
    }

    private fun isSessionEpochCurrent(expectedEpoch: Long): Boolean = synchronized(stateLock) {
        _sessionEpoch.value == expectedEpoch
    }

    /**
     * Releases in-memory translation caches and idle native translators according to [tier]
     * without deleting downloaded offline language packs. Under aggressive memory pressure,
     * cached per-message translation states are also pruned.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        if (tier.isAggressive) {
            synchronized(stateLock) {
                val current = _messageStates.value
                if (current.isNotEmpty()) {
                    val retained = current.filterValues { it is MessageTranslationState.Loading }
                    _messageStates.value = retained
                    val _ = autoTranslatedIds.retainAll(retained.keys)
                }
                val currentContent = _contentStates.value
                if (currentContent.isNotEmpty()) {
                    _contentStates.value = currentContent.filterValues { it is MessageTranslationState.Loading }
                }
            }
        }
        engine.trimMemory(tier.isAggressive)
    }

    /**
     * Clears all transient per-session and per-grid translation state, cancels active translation
     * jobs, empties the engine's in-memory cache, and closes cached native translators while
     * preserving downloaded offline language packs.
     */
    fun resetSessionState() {
        val jobsToCancel = synchronized(stateLock) {
            val snapshot = inFlightJobs.values.toList() + inFlightContentJobs.values.toList()
            inFlightJobs.clear()
            inFlightContentJobs.clear()
            autoTranslatedIds.clear()
            _messageStates.value = emptyMap()
            _contentStates.value = emptyMap()
            _conversationDetectedLanguages.value = emptyMap()
            _pendingDownloadPrompt.value = null
            // Publish the epoch last, as the commit marker for the reset: any
            // observer that sees the new epoch must already see the cleared
            // state above. Bumping it first let epoch collectors wake and read
            // the pre-clear maps while this thread still held the lock.
            _sessionEpoch.value += 1L
            snapshot
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
        engine.clearCache()
        engine.releaseTranslators()
    }

    /**
     * Translates a single message on demand (from `ChatMessageActionSheet` or retry).
     * If a required language pack is missing and Wi-Fi-only is enabled on a metered network,
     * surfaces [pendingDownloadPrompt] before downloading.
     */
    fun translateMessage(
        messageId: Long,
        rawText: String,
        conversationId: String? = null,
        isSystemMessage: Boolean = false,
        allowMeteredDownload: Boolean = false,
    ) {
        if (TranslationExclusionPolicy.shouldExclude(rawText, isSystemMessage = isSystemMessage)) {
            return
        }
        val existing = _messageStates.value[messageId]
        if (existing is MessageTranslationState.Translated && !allowMeteredDownload) {
            // If already translated and currently showing original, flip back to translation
            if (existing.showingOriginal) {
                toggleShowOriginal(messageId)
                return
            }
        }
        val targetLang = SupportedTranslationLanguages.normalizeCode(targetLanguageProvider()) ?: "en"
        synchronized(stateLock) {
            val capturedEpoch = _sessionEpoch.value
            inFlightJobs[messageId]?.cancel()
            putBoundedMessageStateLocked(messageId, MessageTranslationState.Loading)
            val job = scope.launch {
                val currentJob = coroutineContext[Job]
                try {
                    val wifiOnly = wifiOnlyProvider()
                    val metered = isMeteredNetworkProvider()
                    val lowStorage = governance?.hasSufficientFreeDisk() == false
                    val canAutoDownload = !lowStorage && (allowMeteredDownload || !wifiOnly || !metered)
                    val firstAttempt = engine.translate(
                        text = rawText,
                        targetLanguage = targetLang,
                        allowDownload = false,
                        requireWifi = wifiOnly && !allowMeteredDownload,
                    )
                    val resolved = when (firstAttempt) {
                        is TranslationResult.ModelDownloadRequired -> {
                            if (!canAutoDownload) {
                                synchronized(stateLock) {
                                    if (_sessionEpoch.value != capturedEpoch) return@launch
                                    _pendingDownloadPrompt.value = PendingModelDownloadPrompt(
                                        sourceLanguage = firstAttempt.sourceLanguage,
                                        targetLanguage = firstAttempt.targetLanguage,
                                        estimatedSizeMb = firstAttempt.estimatedSizeMb,
                                        isMeteredConnection = metered,
                                        wifiOnlyEnabled = wifiOnly,
                                        messageId = messageId,
                                        rawText = rawText,
                                        isLowStorage = lowStorage,
                                    )
                                    _messageStates.update { it - messageId }
                                }
                                return@launch
                            }
                            if (!isSessionEpochCurrent(capturedEpoch)) return@launch
                            evictExcessModelsBeforeDownload(
                                setOf(firstAttempt.sourceLanguage, firstAttempt.targetLanguage),
                            )
                            if (!isSessionEpochCurrent(capturedEpoch)) return@launch
                            engine.translate(
                                text = rawText,
                                targetLanguage = targetLang,
                                sourceLanguageHint = firstAttempt.sourceLanguage,
                                allowDownload = true,
                                requireWifi = wifiOnly && !allowMeteredDownload,
                            )
                        }

                        else -> firstAttempt
                    }
                    applyMessageResult(messageId, conversationId, resolved, capturedEpoch)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val _ = runCatching {
                        Log.w("ChatTranslation", "Message translation failed (${e::class.java.simpleName}): ${e.message}", e)
                    }
                    synchronized(stateLock) {
                        if (_sessionEpoch.value == capturedEpoch) {
                            putBoundedMessageStateLocked(
                                messageId,
                                MessageTranslationState.Error(
                                    errorMessageProvider(ChatTranslationError.TRANSLATION_FAILED),
                                ),
                            )
                        }
                    }
                } finally {
                    synchronized(stateLock) {
                        if (_sessionEpoch.value == capturedEpoch && inFlightJobs[messageId] === currentJob) {
                            val _ = inFlightJobs.remove(messageId)
                        }
                    }
                }
            }
            if (job.isActive) {
                inFlightJobs[messageId] = job
            }
        }
    }

    /**
     * Automatically translates an incoming foreign-language message when auto-translate is enabled
     * for [conversationId]. Skips outgoing messages, system notices, excluded content, and messages
     * already in the target language.
     */
    fun autoTranslateIncoming(
        conversationId: String,
        messageId: Long,
        rawText: String,
        isOutgoing: Boolean,
        isSystemMessage: Boolean = false,
    ) {
        if (isOutgoing || TranslationExclusionPolicy.shouldExclude(rawText, isSystemMessage = isSystemMessage)) {
            return
        }
        val targetLang = SupportedTranslationLanguages.normalizeCode(targetLanguageProvider()) ?: "en"
        synchronized(stateLock) {
            if (messageId in autoTranslatedIds || _messageStates.value.containsKey(messageId)) {
                return
            }
            recordAutoTranslatedIdLocked(messageId)
            val capturedEpoch = _sessionEpoch.value
            val job = scope.launch {
                val currentJob = coroutineContext[Job]
                try {
                    val wifiOnly = wifiOnlyProvider()
                    val metered = isMeteredNetworkProvider()
                    val lowStorage = governance?.hasSufficientFreeDisk() == false
                    val canAutoDownload = !lowStorage && (!wifiOnly || !metered)
                    val firstAttempt = engine.translate(
                        text = rawText,
                        targetLanguage = targetLang,
                        allowDownload = false,
                        requireWifi = wifiOnly,
                    )
                    val result = when (firstAttempt) {
                        is TranslationResult.ModelDownloadRequired -> {
                            if (!canAutoDownload) {
                                firstAttempt
                            } else {
                                if (!isSessionEpochCurrent(capturedEpoch)) return@launch
                                evictExcessModelsBeforeDownload(
                                    setOf(firstAttempt.sourceLanguage, firstAttempt.targetLanguage),
                                )
                                if (!isSessionEpochCurrent(capturedEpoch)) return@launch
                                engine.translate(
                                    text = rawText,
                                    targetLanguage = targetLang,
                                    sourceLanguageHint = firstAttempt.sourceLanguage,
                                    allowDownload = true,
                                    requireWifi = wifiOnly,
                                )
                            }
                        }

                        else -> firstAttempt
                    }
                    var shouldRefreshModels = false
                    synchronized(stateLock) {
                        if (_sessionEpoch.value != capturedEpoch) return@launch
                        when (result) {
                            is TranslationResult.Translated -> {
                                governance?.recordUsage(result.sourceLanguage, result.targetLanguage)
                                putBoundedConversationLanguageLocked(conversationId, result.sourceLanguage)
                                putBoundedMessageStateLocked(
                                    messageId,
                                    MessageTranslationState.Translated(
                                        translatedText = result.translatedText,
                                        sourceLanguage = result.sourceLanguage,
                                        targetLanguage = result.targetLanguage,
                                        showingOriginal = false,
                                    ),
                                )
                                shouldRefreshModels = true
                            }

                            is TranslationResult.ModelDownloadRequired -> {
                                // Surface prompt once if none is currently pending
                                if (_pendingDownloadPrompt.value == null) {
                                    _pendingDownloadPrompt.value = PendingModelDownloadPrompt(
                                        sourceLanguage = result.sourceLanguage,
                                        targetLanguage = result.targetLanguage,
                                        estimatedSizeMb = result.estimatedSizeMb,
                                        isMeteredConnection = metered,
                                        wifiOnlyEnabled = wifiOnly,
                                        messageId = messageId,
                                        rawText = rawText,
                                        isLowStorage = lowStorage,
                                    )
                                }
                            }

                            is TranslationResult.Skipped -> Unit

                            is TranslationResult.Error -> {
                                // Keep auto-translate silent on transient errors unless explicitly requested
                            }
                        }
                    }
                    if (shouldRefreshModels) {
                        refreshDownloadedModelsAsync()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                } finally {
                    synchronized(stateLock) {
                        if (_sessionEpoch.value == capturedEpoch && inFlightJobs[messageId] === currentJob) {
                            val _ = inFlightJobs.remove(messageId)
                        }
                    }
                }
            }
            if (job.isActive) {
                inFlightJobs[messageId] = job
            }
        }
    }

    /** Toggles an already-translated message between translated text and original text. */
    fun toggleShowOriginal(messageId: Long) {
        synchronized(stateLock) {
            val existing = _messageStates.value[messageId] as? MessageTranslationState.Translated ?: return
            putBoundedMessageStateLocked(messageId, existing.copy(showingOriginal = !existing.showingOriginal))
        }
    }

    /** Clears inline translation state for [messageId] (e.g., when dismissing an error). */
    fun clearMessageState(messageId: Long) {
        synchronized(stateLock) {
            inFlightJobs.remove(messageId)?.cancel()
            val _ = autoTranslatedIds.remove(messageId)
            _messageStates.update { it - messageId }
        }
    }

    /**
     * Translates arbitrary non-chat reader content (notecards, resident biographies, script dialog
     * prompts) on demand using a stable string [contentKey].
     *
     * - Allows slash-prefixed lines (`excludeSlashCommands = false`) while preserving SLURLs/URLs.
     * - Uses paragraph-aware chunked translation for multi-paragraph content, identifying the
     *   source language once on the first non-empty translatable sample and passing
     *   `sourceLanguageHint` to the engine for every paragraph.
     * - Surfaces [pendingDownloadPrompt] with [PendingModelDownloadPrompt.contentKey] when a
     *   required offline language pack is missing and Wi-Fi-only blocks metered downloads.
     */
    fun translateContent(
        contentKey: String,
        rawText: String,
        allowMeteredDownload: Boolean = false,
    ) {
        if (TranslationExclusionPolicy.shouldExclude(rawText, excludeSlashCommands = false)) {
            return
        }
        val existing = _contentStates.value[contentKey]
        if (existing is MessageTranslationState.Translated && !allowMeteredDownload) {
            if (existing.showingOriginal) {
                toggleContentOriginal(contentKey)
                return
            }
        }
        val targetLang = SupportedTranslationLanguages.normalizeCode(targetLanguageProvider()) ?: "en"
        synchronized(stateLock) {
            val capturedEpoch = _sessionEpoch.value
            inFlightContentJobs[contentKey]?.cancel()
            putBoundedContentStateLocked(contentKey, MessageTranslationState.Loading)
            val job = scope.launch {
                val currentJob = coroutineContext[Job]
                try {
                    val wifiOnly = wifiOnlyProvider()
                    val metered = isMeteredNetworkProvider()
                    val lowStorage = governance?.hasSufficientFreeDisk() == false
                    val canAutoDownload = !lowStorage && (allowMeteredDownload || !wifiOnly || !metered)
                    val requireWifi = wifiOnly && !allowMeteredDownload
                    val resolved = translateContentParagraphs(
                        rawText = rawText,
                        targetLang = targetLang,
                        canAutoDownload = canAutoDownload,
                        requireWifi = requireWifi,
                        capturedEpoch = capturedEpoch,
                    )
                    if (!isSessionEpochCurrent(capturedEpoch)) return@launch
                    when (resolved) {
                        is TranslationResult.ModelDownloadRequired -> {
                            synchronized(stateLock) {
                                if (_sessionEpoch.value != capturedEpoch) return@launch
                                _pendingDownloadPrompt.value = PendingModelDownloadPrompt(
                                    sourceLanguage = resolved.sourceLanguage,
                                    targetLanguage = resolved.targetLanguage,
                                    estimatedSizeMb = resolved.estimatedSizeMb,
                                    isMeteredConnection = metered,
                                    wifiOnlyEnabled = wifiOnly,
                                    messageId = null,
                                    rawText = rawText,
                                    isLowStorage = lowStorage,
                                    contentKey = contentKey,
                                )
                                _contentStates.update { it - contentKey }
                            }
                        }

                        else -> applyContentResult(contentKey, resolved, capturedEpoch)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val _ = runCatching {
                        Log.w("ChatTranslation", "Content translation failed (${e::class.java.simpleName}): ${e.message}", e)
                    }
                    synchronized(stateLock) {
                        if (_sessionEpoch.value == capturedEpoch) {
                            putBoundedContentStateLocked(
                                contentKey,
                                MessageTranslationState.Error(
                                    errorMessageProvider(ChatTranslationError.TRANSLATION_FAILED),
                                ),
                            )
                        }
                    }
                } finally {
                    synchronized(stateLock) {
                        if (_sessionEpoch.value == capturedEpoch && inFlightContentJobs[contentKey] === currentJob) {
                            val _ = inFlightContentJobs.remove(contentKey)
                        }
                    }
                }
            }
            if (job.isActive) {
                inFlightContentJobs[contentKey] = job
            }
        }
    }

    /** Toggles already-translated reader content between translated text and original text. */
    fun toggleContentOriginal(contentKey: String) {
        synchronized(stateLock) {
            val existing = _contentStates.value[contentKey] as? MessageTranslationState.Translated ?: return
            putBoundedContentStateLocked(contentKey, existing.copy(showingOriginal = !existing.showingOriginal))
        }
    }

    /** Clears translation state and cancels any in-flight job for [contentKey]. */
    fun clearContentState(contentKey: String) {
        synchronized(stateLock) {
            inFlightContentJobs.remove(contentKey)?.cancel()
            _contentStates.update { it - contentKey }
        }
    }

    private suspend fun translateContentParagraphs(
        rawText: String,
        targetLang: String,
        canAutoDownload: Boolean,
        requireWifi: Boolean,
        capturedEpoch: Long,
    ): TranslationResult {
        val segments = splitParagraphSegments(rawText)
        val translatableIndices = segments.indices.filter { index ->
            val segment = segments[index]
            !segment.isSeparator && !TranslationExclusionPolicy.shouldExclude(segment.text, excludeSlashCommands = false)
        }
        if (translatableIndices.isEmpty()) {
            return TranslationResult.Skipped(app.linkpoint.core.chat.TranslationSkipReason.EXCLUDED_CONTENT)
        }
        if (translatableIndices.size == 1 && segments.size == 1) {
            return translateSingleChunkWithDownload(
                chunk = rawText,
                targetLang = targetLang,
                sourceLanguageHint = null,
                canAutoDownload = canAutoDownload,
                requireWifi = requireWifi,
                capturedEpoch = capturedEpoch,
            )
        }

        // Multi-paragraph content: identify source language once on the first translatable sample
        // and pass sourceLanguageHint to every paragraph translation.
        val firstSample = segments[translatableIndices.first()].text
        val identifiedCode = SupportedTranslationLanguages.normalizeCode(
            engine.identifyLanguage(firstSample, excludeSlashCommands = false),
        )
        if (!isSessionEpochCurrent(capturedEpoch)) {
            return TranslationResult.Skipped(app.linkpoint.core.chat.TranslationSkipReason.BLANK)
        }
        if (identifiedCode != null && identifiedCode == targetLang) {
            return TranslationResult.Skipped(app.linkpoint.core.chat.TranslationSkipReason.SAME_LANGUAGE)
        }

        var sharedSourceLanguage: String? = identifiedCode
        var translatedAny = false
        var lastSkipReason = app.linkpoint.core.chat.TranslationSkipReason.UNDETERMINED_LANGUAGE
        val output = StringBuilder(rawText.length)
        var modelDownloadedDuringRun = false

        for (index in segments.indices) {
            val segment = segments[index]
            if (segment.isSeparator || TranslationExclusionPolicy.shouldExclude(segment.text, excludeSlashCommands = false)) {
                val _ = output.append(segment.text)
                continue
            }
            val chunkResult = translateSingleChunkWithDownload(
                chunk = segment.text,
                targetLang = targetLang,
                sourceLanguageHint = sharedSourceLanguage,
                canAutoDownload = canAutoDownload && !modelDownloadedDuringRun,
                requireWifi = requireWifi,
                capturedEpoch = capturedEpoch,
                onAutoDownloadTriggered = { modelDownloadedDuringRun = true },
            )
            if (!isSessionEpochCurrent(capturedEpoch)) {
                return TranslationResult.Skipped(app.linkpoint.core.chat.TranslationSkipReason.BLANK)
            }
            when (chunkResult) {
                is TranslationResult.Translated -> {
                    if (sharedSourceLanguage == null) {
                        sharedSourceLanguage = chunkResult.sourceLanguage
                    }
                    translatedAny = true
                    val _ = output.append(chunkResult.translatedText)
                }

                is TranslationResult.Skipped -> {
                    lastSkipReason = chunkResult.reason
                    val _ = output.append(segment.text)
                }

                is TranslationResult.ModelDownloadRequired -> return chunkResult

                is TranslationResult.Error -> return chunkResult
            }
        }

        if (!translatedAny) {
            return TranslationResult.Skipped(lastSkipReason)
        }
        return TranslationResult.Translated(
            translatedText = output.toString(),
            sourceLanguage = sharedSourceLanguage ?: targetLang,
            targetLanguage = targetLang,
            fromCache = false,
        )
    }

    private suspend fun translateSingleChunkWithDownload(
        chunk: String,
        targetLang: String,
        sourceLanguageHint: String?,
        canAutoDownload: Boolean,
        requireWifi: Boolean,
        capturedEpoch: Long,
        onAutoDownloadTriggered: () -> Unit = {},
    ): TranslationResult {
        val firstAttempt = engine.translate(
            text = chunk,
            targetLanguage = targetLang,
            sourceLanguageHint = sourceLanguageHint,
            allowDownload = false,
            requireWifi = requireWifi,
            excludeSlashCommands = false,
        )
        return when (firstAttempt) {
            is TranslationResult.ModelDownloadRequired -> {
                if (!canAutoDownload) {
                    firstAttempt
                } else {
                    if (!isSessionEpochCurrent(capturedEpoch)) {
                        return TranslationResult.Skipped(app.linkpoint.core.chat.TranslationSkipReason.BLANK)
                    }
                    evictExcessModelsBeforeDownload(
                        setOf(firstAttempt.sourceLanguage, firstAttempt.targetLanguage),
                    )
                    if (!isSessionEpochCurrent(capturedEpoch)) {
                        return TranslationResult.Skipped(app.linkpoint.core.chat.TranslationSkipReason.BLANK)
                    }
                    onAutoDownloadTriggered()
                    engine.translate(
                        text = chunk,
                        targetLanguage = targetLang,
                        sourceLanguageHint = firstAttempt.sourceLanguage,
                        allowDownload = true,
                        requireWifi = requireWifi,
                        excludeSlashCommands = false,
                    )
                }
            }

            else -> firstAttempt
        }
    }

    /**
     * Translates outgoing composer text into [replyTargetLanguage] for live preview or send.
     * Enforces slash-command, RLVa, gesture-trigger, and SLURL guardrails.
     */
    suspend fun translateOutgoing(
        text: String,
        replyTargetLanguage: String,
        isRlvaRestricted: Boolean = false,
        matchesGestureTrigger: Boolean = false,
    ): TranslationResult {
        if (
            TranslationExclusionPolicy.shouldExclude(
                text = text,
                isSystemMessage = false,
                isRlvaRestricted = isRlvaRestricted,
                matchesGestureTrigger = matchesGestureTrigger,
            )
        ) {
            return TranslationResult.Skipped(app.linkpoint.core.chat.TranslationSkipReason.EXCLUDED_CONTENT)
        }
        val capturedEpoch = synchronized(stateLock) { _sessionEpoch.value }
        val wifiOnly = wifiOnlyProvider()
        val metered = isMeteredNetworkProvider()
        val lowStorage = governance?.hasSufficientFreeDisk() == false
        val canAutoDownload = !lowStorage && (!wifiOnly || !metered)
        val firstAttempt = engine.translate(
            text = text,
            targetLanguage = replyTargetLanguage,
            allowDownload = false,
            requireWifi = wifiOnly,
        )
        val result = when (firstAttempt) {
            is TranslationResult.ModelDownloadRequired -> {
                if (!canAutoDownload) {
                    firstAttempt
                } else {
                    if (!isSessionEpochCurrent(capturedEpoch)) {
                        return TranslationResult.Skipped(app.linkpoint.core.chat.TranslationSkipReason.BLANK)
                    }
                    evictExcessModelsBeforeDownload(
                        setOf(firstAttempt.sourceLanguage, firstAttempt.targetLanguage),
                    )
                    if (!isSessionEpochCurrent(capturedEpoch)) {
                        return TranslationResult.Skipped(app.linkpoint.core.chat.TranslationSkipReason.BLANK)
                    }
                    engine.translate(
                        text = text,
                        targetLanguage = replyTargetLanguage,
                        sourceLanguageHint = firstAttempt.sourceLanguage,
                        allowDownload = true,
                        requireWifi = wifiOnly,
                    )
                }
            }

            else -> firstAttempt
        }
        synchronized(stateLock) {
            if (_sessionEpoch.value != capturedEpoch) {
                return TranslationResult.Skipped(app.linkpoint.core.chat.TranslationSkipReason.BLANK)
            }
            if (result is TranslationResult.Translated) {
                governance?.recordUsage(result.sourceLanguage, result.targetLanguage)
            }
            if (result is TranslationResult.ModelDownloadRequired && _pendingDownloadPrompt.value == null) {
                _pendingDownloadPrompt.value = PendingModelDownloadPrompt(
                    sourceLanguage = result.sourceLanguage,
                    targetLanguage = result.targetLanguage,
                    estimatedSizeMb = result.estimatedSizeMb,
                    isMeteredConnection = metered,
                    wifiOnlyEnabled = wifiOnly,
                    messageId = null,
                    rawText = null,
                    isLowStorage = lowStorage,
                )
            }
        }
        return result
    }

    /**
     * Translates arbitrary on-demand text (such as OCR text from Visual Lens) into the user's
     * configured target language using the shared [MlKitChatTranslationEngine] and
     * [TranslationModelGovernance] rules while preserving embedded SLURLs and URLs verbatim.
     */
    suspend fun translateAdHoc(
        text: String,
        allowMeteredDownload: Boolean = false,
        sourceLanguageHint: String? = null,
    ): AdHocTranslationOutcome {
        val targetLang = SupportedTranslationLanguages.normalizeCode(targetLanguageProvider()) ?: "en"
        val normalizedHint = SupportedTranslationLanguages.normalizeCode(sourceLanguageHint)
        val wifiOnly = wifiOnlyProvider()
        val metered = isMeteredNetworkProvider()
        val lowStorage = governance?.hasSufficientFreeDisk() == false
        val canDownloadNow = !lowStorage && (allowMeteredDownload || !wifiOnly || !metered)
        val firstAttempt = engine.translate(
            text = text,
            targetLanguage = targetLang,
            sourceLanguageHint = normalizedHint,
            allowDownload = false,
            requireWifi = wifiOnly && !allowMeteredDownload,
        )
        val resolved = when (firstAttempt) {
            is TranslationResult.ModelDownloadRequired -> {
                if (!canDownloadNow) {
                    firstAttempt
                } else {
                    evictExcessModelsBeforeDownload(
                        setOf(firstAttempt.sourceLanguage, firstAttempt.targetLanguage),
                    )
                    engine.translate(
                        text = text,
                        targetLanguage = targetLang,
                        sourceLanguageHint = firstAttempt.sourceLanguage,
                        allowDownload = true,
                        requireWifi = wifiOnly && !allowMeteredDownload,
                    )
                }
            }

            else -> firstAttempt
        }
        if (resolved is TranslationResult.Translated) {
            governance?.recordUsage(resolved.sourceLanguage, resolved.targetLanguage)
        }
        return AdHocTranslationOutcome(
            result = resolved,
            isMeteredConnection = metered,
            wifiOnlyEnabled = wifiOnly,
            isLowStorage = lowStorage,
        )
    }

    /** Confirms a pending offline model download prompt (optionally allowing metered network). */
    fun confirmPendingModelDownload(allowMetered: Boolean = true) {
        val prompt = _pendingDownloadPrompt.value ?: return
        _pendingDownloadPrompt.value = null
        if (prompt.isLowStorage) {
            return
        }
        val contentKey = prompt.contentKey
        val msgId = prompt.messageId
        val rawText = prompt.rawText
        when {
            contentKey != null && rawText != null -> {
                translateContent(
                    contentKey = contentKey,
                    rawText = rawText,
                    allowMeteredDownload = allowMetered,
                )
            }

            msgId != null && rawText != null -> {
                translateMessage(
                    messageId = msgId,
                    rawText = rawText,
                    allowMeteredDownload = allowMetered,
                )
            }

            else -> {
                downloadLanguagePack(prompt.sourceLanguage, allowMeteredOverride = allowMetered)
                downloadLanguagePack(prompt.targetLanguage, allowMeteredOverride = allowMetered)
            }
        }
    }

    fun dismissPendingModelDownload() {
        _pendingDownloadPrompt.value = null
    }

    fun refreshDownloadedModels() {
        refreshDownloadedModelsAsync()
    }

    /** Returns the cached ML Kit language pack byte usage (zero-I/O). */
    fun cachedStorageBytes(): Long = governance?.cachedStorageBytes() ?: 0L

    /** Returns the estimated ML Kit language pack bytes reclaimable by Clear All Grids (zero-I/O). */
    fun reclaimableStorageBytes(): Long = governance?.reclaimableStorageBytes() ?: 0L

    /** Returns an atomic zero-I/O snapshot of total and reclaimable ML Kit language pack bytes. */
    fun externalStorageSnapshot(): ExternalStorageSnapshot = governance?.externalStorageSnapshot() ?: ExternalStorageSnapshot(sharedReclaimableBytes = 0L)

    /** Refreshes the cached ML Kit language pack byte usage snapshot off the UI thread. */
    suspend fun refreshStorageSnapshot(): Long {
        val downloaded = runCatching { engine.listDownloadedModels() }.getOrDefault(_downloadedModels.value)
        _downloadedModels.value = downloaded
        return governance?.refreshStorageSnapshot(downloadedModels = downloaded) ?: 0L
    }

    fun downloadLanguagePack(
        languageCode: String,
        allowMeteredOverride: Boolean = false,
    ) {
        val normalized = SupportedTranslationLanguages.normalizeCode(languageCode) ?: return
        if (governance?.hasSufficientFreeDisk() == false) {
            _packDownloadStates.update {
                it + (
                    normalized to LanguagePackDownloadState.Failed(
                        languageCode = normalized,
                        message = errorMessageProvider(ChatTranslationError.INSUFFICIENT_STORAGE),
                    )
                    )
            }
            return
        }
        val wifiOnly = wifiOnlyProvider() && !allowMeteredOverride
        _packDownloadStates.update { it + (normalized to LanguagePackDownloadState.Downloading(normalized)) }
        scope.launch {
            evictExcessModelsBeforeDownload(setOf(normalized))
            val result = engine.downloadModel(normalized, requireWifi = wifiOnly)
            result.fold(
                onSuccess = {
                    governance?.recordUsage(normalized)
                    _packDownloadStates.update { it + (normalized to LanguagePackDownloadState.Downloaded(normalized)) }
                    _downloadedModels.update { it + normalized }
                    val _ = governance?.refreshStorageSnapshot(downloadedModels = _downloadedModels.value)
                },
                onFailure = { err ->
                    val _ = runCatching {
                        Log.w("ChatTranslation", "Language pack download failed for $normalized (${err::class.java.simpleName}): ${err.message}", err)
                    }
                    _packDownloadStates.update {
                        it + (
                            normalized to LanguagePackDownloadState.Failed(
                                languageCode = normalized,
                                message = errorMessageProvider(ChatTranslationError.DOWNLOAD_FAILED),
                            )
                            )
                    }
                },
            )
        }
    }

    fun deleteLanguagePack(languageCode: String) {
        val normalized = SupportedTranslationLanguages.normalizeCode(languageCode) ?: return
        scope.launch {
            val result = engine.deleteModel(normalized)
            result.fold(
                onSuccess = {
                    governance?.removeUsage(normalized)
                    _downloadedModels.update { it - normalized }
                    _packDownloadStates.update { it - normalized }
                    val _ = governance?.refreshStorageSnapshot(downloadedModels = _downloadedModels.value)
                },
                onFailure = { err ->
                    val _ = runCatching {
                        Log.w("ChatTranslation", "Language pack delete failed for $normalized (${err::class.java.simpleName}): ${err.message}", err)
                    }
                    _packDownloadStates.update {
                        it + (
                            normalized to LanguagePackDownloadState.Failed(
                                languageCode = normalized,
                                message = errorMessageProvider(ChatTranslationError.DELETE_FAILED),
                            )
                            )
                    }
                },
            )
        }
    }

    /**
     * Evicts oldest unused non-target, non-pivot downloaded language packs until [bytesToFree] is
     * satisfied or no evictable packs remain. Never deletes `"en"` or the configured target language.
     */
    suspend fun reclaimUnusedLanguagePacks(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val beforeBytes = governance?.cachedStorageBytes() ?: 0L
        val downloaded = runCatching { engine.listDownloadedModels() }.getOrDefault(emptySet())
        val candidates = governance?.selectLowDiskEvictionCandidates(downloaded)
            ?: selectDefaultEvictionCandidates(downloaded)
        if (candidates.isEmpty()) return PurgeResult()

        val deleted = ConcurrentHashMap.newKeySet<String>()
        var estimatedFreed = 0L
        var afterBytes = 0L
        try {
            var nextIndex = 0
            val packBytes = TranslationModelGovernance.ESTIMATED_BYTES_PER_PACK
            while (estimatedFreed < bytesToFree && nextIndex < candidates.size) {
                val remainingBytes = bytesToFree - estimatedFreed
                val packsNeeded = ((remainingBytes - 1L) / packBytes + 1L)
                    .coerceAtMost((candidates.size - nextIndex).toLong())
                    .toInt()
                val wave = candidates.subList(nextIndex, nextIndex + packsNeeded)
                nextIndex += packsNeeded
                val beforeWaveCount = deleted.size
                deleteLanguagePacksConcurrently(wave, deleted)
                val waveRemoved = deleted.size - beforeWaveCount
                estimatedFreed += waveRemoved.toLong() * packBytes
            }
        } finally {
            if (deleted.isNotEmpty()) {
                afterBytes = reconcileDeletedLanguagePacks(
                    downloaded = downloaded,
                    deleted = deleted.toSet(),
                )
            }
        }
        val removedCount = deleted.size
        if (removedCount == 0) return PurgeResult()
        val measuredFreed = (beforeBytes - afterBytes).coerceAtLeast(0L)
        val reportedFreed = if (measuredFreed > 0L) measuredFreed else estimatedFreed
        return PurgeResult(filesRemoved = removedCount, bytesFreed = reportedFreed)
    }

    /**
     * Synchronous bridge invoked by `AssetCacheManager.autoPurgeIfNeeded()` off `AssetCacheManager.lock`
     * on background maintenance threads. Uses a bounded timeout so Play Services stalls cannot hang sweeps.
     */
    fun reclaimUnusedLanguagePacksBlocking(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return runCatching {
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(RECLAIM_TIMEOUT_MS) {
                    reclaimUnusedLanguagePacks(bytesToFree)
                } ?: PurgeResult()
            }
        }.getOrDefault(PurgeResult())
    }

    /**
     * Deletes all downloaded non-target, non-pivot ML Kit language packs (e.g., when clearing all
     * cached app data). Always preserves `"en"` and the user's configured target language.
     */
    suspend fun clearNonTargetLanguagePacks(): Int {
        val downloaded = runCatching { engine.listDownloadedModels() }.getOrDefault(emptySet())
        val candidates = governance?.selectLowDiskEvictionCandidates(downloaded)
            ?: selectDefaultEvictionCandidates(downloaded)
        if (candidates.isEmpty()) return 0
        val deleted = ConcurrentHashMap.newKeySet<String>()
        try {
            deleteLanguagePacksConcurrently(candidates, deleted)
        } finally {
            if (deleted.isNotEmpty()) {
                val _ = reconcileDeletedLanguagePacks(
                    downloaded = downloaded,
                    deleted = deleted.toSet(),
                )
            }
        }
        return deleted.size
    }

    private suspend fun deleteLanguagePacksConcurrently(
        candidates: List<String>,
        deletedOut: MutableSet<String>,
    ) {
        if (candidates.isEmpty()) return
        val semaphore = Semaphore(MAX_CONCURRENT_MODEL_DELETIONS)
        coroutineScope {
            val jobs = candidates.map { victim ->
                async {
                    semaphore.withPermit {
                        val deleted = engine.deleteModel(victim)
                        if (deleted.isSuccess) {
                            val _ = deletedOut.add(victim)
                        }
                    }
                }
            }
            val _ = jobs.awaitAll()
        }
    }

    private fun reconcileDeletedLanguagePacks(
        downloaded: Set<String>,
        deleted: Set<String>,
    ): Long {
        if (deleted.isEmpty()) return 0L
        for (victim in deleted) {
            governance?.removeUsage(victim)
        }
        val remainingDownloaded = downloaded - deleted
        _downloadedModels.update { it - deleted }
        _packDownloadStates.update { it - deleted }
        return governance?.refreshStorageSnapshot(downloadedModels = remainingDownloaded) ?: 0L
    }

    fun close() {
        val jobsToCancel = synchronized(stateLock) {
            val snapshot = inFlightJobs.values.toList() + inFlightContentJobs.values.toList()
            inFlightJobs.clear()
            inFlightContentJobs.clear()
            autoTranslatedIds.clear()
            // Same commit-marker ordering as resetSessionState().
            _sessionEpoch.value += 1L
            snapshot
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
        engine.close()
    }

    private fun applyMessageResult(
        messageId: Long,
        conversationId: String?,
        result: TranslationResult,
        expectedEpoch: Long,
    ) {
        var shouldRefreshModels = false
        synchronized(stateLock) {
            if (_sessionEpoch.value != expectedEpoch) return
            when (result) {
                is TranslationResult.Translated -> {
                    governance?.recordUsage(result.sourceLanguage, result.targetLanguage)
                    if (conversationId != null) {
                        putBoundedConversationLanguageLocked(conversationId, result.sourceLanguage)
                    }
                    putBoundedMessageStateLocked(
                        messageId,
                        MessageTranslationState.Translated(
                            translatedText = result.translatedText,
                            sourceLanguage = result.sourceLanguage,
                            targetLanguage = result.targetLanguage,
                            showingOriginal = false,
                        ),
                    )
                    shouldRefreshModels = true
                }

                is TranslationResult.Skipped -> {
                    _messageStates.update { it - messageId }
                }

                is TranslationResult.ModelDownloadRequired -> {
                    putBoundedMessageStateLocked(
                        messageId,
                        MessageTranslationState.Error(
                            errorMessageProvider(ChatTranslationError.OFFLINE_PACK_REQUIRED),
                        ),
                    )
                }

                is TranslationResult.Error -> {
                    putBoundedMessageStateLocked(
                        messageId,
                        MessageTranslationState.Error(result.message),
                    )
                }
            }
        }
        if (shouldRefreshModels) {
            refreshDownloadedModelsAsync()
        }
    }

    private suspend fun evictExcessModelsBeforeDownload(incomingLanguages: Set<String>) {
        val gov = governance ?: return
        val downloaded = runCatching { engine.listDownloadedModels() }.getOrDefault(emptySet())
        val victims = gov.selectEvictionCandidates(downloaded, incomingLanguages)
        for (victim in victims) {
            val deleted = engine.deleteModel(victim)
            if (deleted.isSuccess) {
                gov.removeUsage(victim)
                _downloadedModels.update { it - victim }
                _packDownloadStates.update { it - victim }
            }
        }
    }

    private fun selectDefaultEvictionCandidates(downloadedModels: Set<String>): List<String> {
        val target = SupportedTranslationLanguages.normalizeCode(targetLanguageProvider())
            ?: TranslationModelGovernance.ENGLISH_PIVOT_CODE
        val protectedSet = setOf(TranslationModelGovernance.ENGLISH_PIVOT_CODE, target)
        return downloadedModels
            .mapNotNull { SupportedTranslationLanguages.normalizeCode(it) }
            .filter { it !in protectedSet }
            .sorted()
    }

    private fun refreshDownloadedModelsAsync() {
        scope.launch {
            try {
                val downloaded = engine.listDownloadedModels()
                _downloadedModels.value = downloaded
                val _ = governance?.refreshStorageSnapshot(downloadedModels = downloaded)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    private fun putBoundedMessageStateLocked(
        messageId: Long,
        state: MessageTranslationState,
    ) {
        val current = _messageStates.value
        val updated = LinkedHashMap<Long, MessageTranslationState>(
            minOf(current.size + 1, maxMessageStatesLimit + 1),
        )
        updated.putAll(current)
        val _ = updated.remove(messageId)
        updated[messageId] = state
        while (updated.size > maxMessageStatesLimit) {
            val oldestKey = updated.entries.iterator().next().key
            val _ = updated.remove(oldestKey)
        }
        _messageStates.value = updated
    }

    private fun recordAutoTranslatedIdLocked(messageId: Long) {
        val _ = autoTranslatedIds.remove(messageId)
        val _ = autoTranslatedIds.add(messageId)
        val iterator = autoTranslatedIds.iterator()
        while (autoTranslatedIds.size > maxMessageStatesLimit && iterator.hasNext()) {
            val _ = iterator.next()
            iterator.remove()
        }
    }

    private fun putBoundedConversationLanguageLocked(
        conversationId: String,
        languageCode: String,
    ) {
        val current = _conversationDetectedLanguages.value
        val updated = LinkedHashMap<String, String>(
            minOf(current.size + 1, maxConversationDetectedLanguages + 1),
        )
        updated.putAll(current)
        val _ = updated.remove(conversationId)
        updated[conversationId] = languageCode
        while (updated.size > maxConversationDetectedLanguages) {
            val oldestKey = updated.entries.iterator().next().key
            val _ = updated.remove(oldestKey)
        }
        _conversationDetectedLanguages.value = updated
    }

    private fun applyContentResult(
        contentKey: String,
        result: TranslationResult,
        expectedEpoch: Long,
    ) {
        var shouldRefreshModels = false
        synchronized(stateLock) {
            if (_sessionEpoch.value != expectedEpoch) return
            when (result) {
                is TranslationResult.Translated -> {
                    governance?.recordUsage(result.sourceLanguage, result.targetLanguage)
                    putBoundedContentStateLocked(
                        contentKey,
                        MessageTranslationState.Translated(
                            translatedText = result.translatedText,
                            sourceLanguage = result.sourceLanguage,
                            targetLanguage = result.targetLanguage,
                            showingOriginal = false,
                        ),
                    )
                    shouldRefreshModels = true
                }

                is TranslationResult.Skipped -> {
                    _contentStates.update { it - contentKey }
                }

                is TranslationResult.ModelDownloadRequired -> {
                    putBoundedContentStateLocked(
                        contentKey,
                        MessageTranslationState.Error(
                            errorMessageProvider(ChatTranslationError.OFFLINE_PACK_REQUIRED),
                        ),
                    )
                }

                is TranslationResult.Error -> {
                    putBoundedContentStateLocked(
                        contentKey,
                        MessageTranslationState.Error(result.message),
                    )
                }
            }
        }
        if (shouldRefreshModels) {
            refreshDownloadedModelsAsync()
        }
    }

    private fun putBoundedContentStateLocked(
        contentKey: String,
        state: MessageTranslationState,
    ) {
        val current = _contentStates.value
        val updated = LinkedHashMap<String, MessageTranslationState>(
            minOf(current.size + 1, maxContentStates + 1),
        )
        updated.putAll(current)
        val _ = updated.remove(contentKey)
        updated[contentKey] = state
        while (updated.size > maxContentStates) {
            val oldestKey = updated.entries.iterator().next().key
            val _ = updated.remove(oldestKey)
        }
        _contentStates.value = updated
    }

    private data class ParagraphSegment(
        val text: String,
        val isSeparator: Boolean,
    )

    private fun splitParagraphSegments(rawText: String): List<ParagraphSegment> {
        val matches = PARAGRAPH_BREAK_REGEX.findAll(rawText).toList()
        if (matches.isEmpty()) {
            return listOf(ParagraphSegment(text = rawText, isSeparator = false))
        }
        val segments = ArrayList<ParagraphSegment>(matches.size * 2 + 1)
        var cursor = 0
        for (match in matches) {
            if (match.range.first > cursor) {
                segments += ParagraphSegment(
                    text = rawText.substring(cursor, match.range.first),
                    isSeparator = false,
                )
            }
            segments += ParagraphSegment(text = match.value, isSeparator = true)
            cursor = match.range.last + 1
        }
        if (cursor < rawText.length) {
            segments += ParagraphSegment(
                text = rawText.substring(cursor),
                isSeparator = false,
            )
        }
        return segments
    }

    companion object {
        const val LOCAL_CONVERSATION_ID = "local"
        const val DEFAULT_MAX_MESSAGE_STATES = DeviceTierDefaults.DEFAULT_MAX_TRANSLATION_MESSAGE_STATES
        const val DEFAULT_MAX_CONTENT_STATES = 64
        const val DEFAULT_MAX_CONVERSATION_DETECTED_LANGUAGES = 64
        private const val RECLAIM_TIMEOUT_MS = 5_000L
        private const val MAX_CONCURRENT_MODEL_DELETIONS = 4
        private val PARAGRAPH_BREAK_REGEX = Regex("""\r?\n[ \t]*\r?\n+""")
        fun imConversationId(peerId: String): String = "im:$peerId"
        fun groupConversationId(groupId: String): String = "group:$groupId"
    }
}
