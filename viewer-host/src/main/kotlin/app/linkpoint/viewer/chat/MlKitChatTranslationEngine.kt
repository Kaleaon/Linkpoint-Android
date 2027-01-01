package app.linkpoint.viewer.chat

import android.content.Context
import android.util.Log
import app.linkpoint.core.chat.BoundedTranslationCache
import app.linkpoint.core.chat.ChatTranslationEngine
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.chat.TranslationExclusionPolicy
import app.linkpoint.core.chat.TranslationResult
import app.linkpoint.core.chat.TranslationSkipReason
import app.linkpoint.viewer.ui.qr.GmsAvailabilityChecker
import com.google.android.gms.common.api.OptionalModuleApi
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Abstraction over ML Kit [RemoteModelManager] so [MlKitChatTranslationEngine] can be verified
 * deterministically in JVM/Robolectric unit tests without requiring Google Play Services.
 */
interface RemoteModelBackend {
    suspend fun isModelDownloaded(mlKitCode: String): Boolean

    suspend fun getDownloadedLanguageCodes(): Set<String>

    suspend fun downloadModel(mlKitCode: String, requireWifi: Boolean)

    suspend fun deleteDownloadedModel(mlKitCode: String)
}

class AndroidMlKitRemoteModelBackend : RemoteModelBackend {
    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }

    override suspend fun isModelDownloaded(mlKitCode: String): Boolean {
        val model = TranslateRemoteModel.Builder(mlKitCode).build()
        return modelManager.isModelDownloaded(model).awaitCancellable()
    }

    override suspend fun getDownloadedLanguageCodes(): Set<String> {
        val models = modelManager.getDownloadedModels(TranslateRemoteModel::class.java).awaitCancellable()
        return models.mapNotNull { SupportedTranslationLanguages.normalizeCode(it.language) }.toSet()
    }

    override suspend fun downloadModel(mlKitCode: String, requireWifi: Boolean) {
        val model = TranslateRemoteModel.Builder(mlKitCode).build()
        val conditions = DownloadConditions.Builder().apply {
            if (requireWifi) {
                val _ = requireWifi()
            }
        }.build()
        modelManager.download(model, conditions).awaitCancellable()
    }

    override suspend fun deleteDownloadedModel(mlKitCode: String) {
        val model = TranslateRemoteModel.Builder(mlKitCode).build()
        modelManager.deleteDownloadedModel(model).awaitCancellable()
    }
}

/**
 * On-device [ChatTranslationEngine] backed by Google ML Kit Language Identification and
 * On-Device Translation.
 *
 * - Runs all ML Kit calls off the main thread on [ioDispatcher] with coroutine cancellation support.
 * - Never sends chat text to external servers; only offline language pack downloads use the network
 *   and always honor [requireWifi].
 * - Preserves `secondlife://`, `sl://`, `hop://`, and `http(s)://` URIs verbatim across translation.
 * - Caches translations in a bounded LRU [BoundedTranslationCache].
 */
class MlKitChatTranslationEngine internal constructor(
    private val context: Context? = null,
    private val cache: BoundedTranslationCache = BoundedTranslationCache(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD,
    private val governance: TranslationModelGovernance? = null,
    maxCachedTranslators: Int = DEFAULT_MAX_CACHED_TRANSLATORS,
    private val remoteModelBackend: RemoteModelBackend = AndroidMlKitRemoteModelBackend(),
    private val translatorFactory: (sourceMlKit: String, targetMlKit: String) -> Translator = ::createDefaultTranslator,
    private val errorMessageProvider: (ChatTranslationError) -> String = { it.defaultMessage },
    private val gmsAvailabilityChecker: GmsAvailabilityChecker = GmsAvailabilityChecker.Default,
    private val languageIdentifierFactory: () -> LanguageIdentifier = {
        createDefaultLanguageIdentifier(confidenceThreshold)
    },
    private val languageIdModuleAvailabilityChecker: suspend (Context, LanguageIdentifier) -> Boolean =
        ::ensureLanguageIdModuleAvailable,
) : ChatTranslationEngine {
    constructor(
        context: Context? = null,
        cache: BoundedTranslationCache = BoundedTranslationCache(),
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD,
        governance: TranslationModelGovernance? = null,
        maxCachedTranslators: Int = DEFAULT_MAX_CACHED_TRANSLATORS,
        errorMessageProvider: (ChatTranslationError) -> String = { it.defaultMessage },
        gmsAvailabilityChecker: GmsAvailabilityChecker = GmsAvailabilityChecker.Default,
    ) : this(
        context = context?.applicationContext ?: context,
        cache = cache,
        ioDispatcher = ioDispatcher,
        confidenceThreshold = confidenceThreshold,
        governance = governance,
        maxCachedTranslators = maxCachedTranslators,
        remoteModelBackend = AndroidMlKitRemoteModelBackend(),
        translatorFactory = ::createDefaultTranslator,
        errorMessageProvider = errorMessageProvider,
        gmsAvailabilityChecker = gmsAvailabilityChecker,
    )

    init {
        require(maxCachedTranslators > 0) { "maxCachedTranslators must be positive" }
    }

    private val lock = Any()
    private val cacheLock = Any()
    private var maxCachedTranslatorsLimit: Int = maxCachedTranslators
    private var cacheGeneration = 0L
    private var languageIdentifier: LanguageIdentifier? = null

    val currentMaxCachedTranslators: Int
        get() = synchronized(lock) { maxCachedTranslatorsLimit }

    val currentMaxCacheEntries: Int
        get() = cache.maxEntries

    private fun getOrCreateLanguageIdentifier(): LanguageIdentifier = synchronized(lock) {
        languageIdentifier ?: languageIdentifierFactory().also {
            languageIdentifier = it
        }
    }
    private val translators = object : LinkedHashMap<Pair<String, String>, Translator>(
        maxCachedTranslators,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, String>, Translator>?): Boolean {
            if (size > maxCachedTranslatorsLimit) {
                val _ = runCatching { eldest?.value?.close() }
                return true
            }
            return false
        }
    }

    private sealed interface LanguageDetection {
        data class Detected(val code: String) : LanguageDetection
        data object Undetermined : LanguageDetection
        data object Unavailable : LanguageDetection
    }

    override suspend fun identifyLanguage(text: String): String? = identifyLanguage(
        text = text,
        excludeSlashCommands = true,
    )

    override suspend fun identifyLanguage(
        text: String,
        excludeSlashCommands: Boolean,
    ): String? = withContext(ioDispatcher) {
        (detectLanguage(text, excludeSlashCommands = excludeSlashCommands) as? LanguageDetection.Detected)?.code
    }

    // Called only on ioDispatcher; preserve the public nullable probe API, but distinguish
    // an unavailable detector from genuinely undetermined text for explicit translation.
    private suspend fun detectLanguage(
        text: String,
        excludeSlashCommands: Boolean = true,
    ): LanguageDetection {
        if (TranslationExclusionPolicy.shouldExclude(text, excludeSlashCommands = excludeSlashCommands)) {
            return LanguageDetection.Undetermined
        }
        val protected = TranslationExclusionPolicy.protectUris(text)
        val probe = protected.sanitizedText.trim()
        if (probe.isEmpty()) return LanguageDetection.Undetermined
        val appContext = context
        if (appContext != null && !gmsAvailabilityChecker.isPlayServicesAvailable(appContext)) {
            return LanguageDetection.Unavailable
        }
        return try {
            val identifier = getOrCreateLanguageIdentifier()
            if (appContext != null && !languageIdModuleAvailabilityChecker(appContext, identifier)) {
                return LanguageDetection.Unavailable
            }
            val tag = identifier.identifyLanguage(probe).awaitCancellable()
            val normalized = if (tag == LanguageIdentifier.UNDETERMINED_LANGUAGE_TAG) {
                null
            } else {
                SupportedTranslationLanguages.normalizeCode(tag)
            }
            normalized?.let { LanguageDetection.Detected(it) } ?: LanguageDetection.Undetermined
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LanguageDetection.Unavailable
        }
    }

    override suspend fun translate(
        text: String,
        targetLanguage: String,
        sourceLanguageHint: String?,
        allowDownload: Boolean,
        requireWifi: Boolean,
    ): TranslationResult = translate(
        text = text,
        targetLanguage = targetLanguage,
        sourceLanguageHint = sourceLanguageHint,
        allowDownload = allowDownload,
        requireWifi = requireWifi,
        excludeSlashCommands = true,
    )

    override suspend fun translate(
        text: String,
        targetLanguage: String,
        sourceLanguageHint: String?,
        allowDownload: Boolean,
        requireWifi: Boolean,
        excludeSlashCommands: Boolean,
    ): TranslationResult = withContext(ioDispatcher) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return@withContext TranslationResult.Skipped(TranslationSkipReason.BLANK)
        }
        if (TranslationExclusionPolicy.shouldExclude(trimmed, excludeSlashCommands = excludeSlashCommands)) {
            return@withContext TranslationResult.Skipped(TranslationSkipReason.EXCLUDED_CONTENT)
        }
        val normalizedTarget = SupportedTranslationLanguages.normalizeCode(targetLanguage)
            ?: return@withContext TranslationResult.Skipped(TranslationSkipReason.UNSUPPORTED_LANGUAGE)
        val targetMlKit = TranslateLanguage.fromLanguageTag(normalizedTarget)
            ?: return@withContext TranslationResult.Skipped(TranslationSkipReason.UNSUPPORTED_LANGUAGE)

        val normalizedHint = sourceLanguageHint?.let { SupportedTranslationLanguages.normalizeCode(it) }
        val generationAtStart = synchronized(cacheLock) { cacheGeneration }
        cache.get(trimmed, normalizedTarget, normalizedHint)?.let { cached ->
            return@withContext cached
        }

        val sourceCode = normalizedHint ?: when (
            val detection = detectLanguage(trimmed, excludeSlashCommands = excludeSlashCommands)
        ) {
            is LanguageDetection.Detected -> detection.code

            LanguageDetection.Undetermined ->
                return@withContext TranslationResult.Skipped(TranslationSkipReason.UNDETERMINED_LANGUAGE)

            LanguageDetection.Unavailable ->
                return@withContext TranslationResult.Error(
                    message = errorMessageProvider(ChatTranslationError.LANGUAGE_DETECTION_UNAVAILABLE),
                    kind = TranslationResult.Error.Kind.LANGUAGE_DETECTION_UNAVAILABLE,
                )
        }
        if (sourceCode == normalizedTarget) {
            return@withContext TranslationResult.Skipped(TranslationSkipReason.SAME_LANGUAGE)
        }
        val sourceMlKit = TranslateLanguage.fromLanguageTag(sourceCode)
            ?: return@withContext TranslationResult.Skipped(TranslationSkipReason.UNSUPPORTED_LANGUAGE)

        // Check if required offline models are already installed (English is bundled as pivot)
        val sourceReady = isModelDownloaded(sourceCode)
        val targetReady = isModelDownloaded(normalizedTarget)
        if ((!sourceReady || !targetReady) && !allowDownload) {
            return@withContext TranslationResult.ModelDownloadRequired(
                sourceLanguage = sourceCode,
                targetLanguage = normalizedTarget,
            )
        }

        val protected = TranslationExclusionPolicy.protectUris(trimmed)
        try {
            if (!sourceReady || !targetReady) {
                if (governance != null) {
                    if (!governance.hasSufficientFreeDisk()) {
                        return@withContext TranslationResult.ModelDownloadRequired(
                            sourceLanguage = sourceCode,
                            targetLanguage = normalizedTarget,
                        )
                    }
                    evictExcessModelsLockedToIo(setOf(sourceCode, normalizedTarget))
                }
            }
            val translator = getOrCreateTranslator(sourceMlKit, targetMlKit)
            if (!sourceReady || !targetReady) {
                val conditions = DownloadConditions.Builder().apply {
                    if (requireWifi) {
                        val _ = requireWifi()
                    }
                }.build()
                translator.downloadModelIfNeeded(conditions).awaitCancellable()
            }
            val rawTranslated = translator.translate(protected.sanitizedText).awaitCancellable()
            val restored = TranslationExclusionPolicy.restoreUris(rawTranslated, protected.tokens)
            val result = TranslationResult.Translated(
                translatedText = restored,
                sourceLanguage = sourceCode,
                targetLanguage = normalizedTarget,
                fromCache = false,
            )
            governance?.recordUsage(sourceCode, normalizedTarget)
            synchronized(cacheLock) {
                if (cacheGeneration == generationAtStart) {
                    cache.put(trimmed, normalizedTarget, normalizedHint, result)
                    if (normalizedHint == null) {
                        cache.put(trimmed, normalizedTarget, sourceCode, result)
                    }
                }
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val _ = runCatching {
                Log.w("MlKitTranslation", "ML Kit translation failed (${e::class.java.simpleName}): ${e.message}", e)
            }
            TranslationResult.Error(
                errorMessageProvider(ChatTranslationError.TRANSLATION_FAILED),
            )
        }
    }

    override suspend fun isModelDownloaded(languageCode: String): Boolean = withContext(ioDispatcher) {
        val normalized = SupportedTranslationLanguages.normalizeCode(languageCode) ?: return@withContext false
        val mlKitCode = TranslateLanguage.fromLanguageTag(normalized) ?: return@withContext false
        try {
            remoteModelBackend.isModelDownloaded(mlKitCode)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun listDownloadedModels(): Set<String> = withContext(ioDispatcher) {
        try {
            remoteModelBackend.getDownloadedLanguageCodes()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptySet()
        }
    }

    override suspend fun downloadModel(
        languageCode: String,
        requireWifi: Boolean,
    ): Result<Unit> = withContext(ioDispatcher) {
        val normalized = SupportedTranslationLanguages.normalizeCode(languageCode)
            ?: return@withContext Result.failure(IllegalArgumentException("Unsupported language: $languageCode"))
        val mlKitCode = TranslateLanguage.fromLanguageTag(normalized)
            ?: return@withContext Result.failure(IllegalArgumentException("Unsupported language: $languageCode"))
        try {
            if (governance != null) {
                if (!governance.hasSufficientFreeDisk()) {
                    return@withContext Result.failure(
                        IllegalStateException(
                            errorMessageProvider(ChatTranslationError.INSUFFICIENT_STORAGE_DOWNLOAD),
                        ),
                    )
                }
                evictExcessModelsLockedToIo(setOf(normalized))
            }
            remoteModelBackend.downloadModel(mlKitCode, requireWifi)
            governance?.recordUsage(normalized)
            val _ = governance?.refreshStorageSnapshot(downloadedModels = listDownloadedModels())
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun deleteModel(languageCode: String): Result<Unit> = withContext(ioDispatcher) {
        val normalized = SupportedTranslationLanguages.normalizeCode(languageCode)
            ?: return@withContext Result.failure(IllegalArgumentException("Unsupported language: $languageCode"))
        val mlKitCode = TranslateLanguage.fromLanguageTag(normalized)
            ?: return@withContext Result.failure(IllegalArgumentException("Unsupported language: $languageCode"))
        try {
            remoteModelBackend.deleteDownloadedModel(mlKitCode)
            synchronized(lock) {
                val iterator = translators.entries.iterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    if (entry.key.first == mlKitCode || entry.key.second == mlKitCode) {
                        val _ = runCatching { entry.value.close() }
                        iterator.remove()
                    }
                }
            }
            governance?.removeUsage(normalized)
            clearCache()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun evictExcessModelsLockedToIo(incomingLanguages: Set<String>) {
        val gov = governance ?: return
        val downloaded = listDownloadedModels()
        val victims = gov.selectEvictionCandidates(downloaded, incomingLanguages)
        for (victim in victims) {
            val _ = deleteModel(victim)
        }
    }

    override fun clearCache() {
        synchronized(cacheLock) {
            cacheGeneration++
            cache.clear()
        }
    }

    override fun trimMemory(aggressive: Boolean) {
        clearCache()
        if (aggressive) {
            closeAllTranslatorsLocked()
            return
        }
        synchronized(lock) {
            val iterator = translators.entries.iterator()
            while (translators.size > NORMAL_TRIM_RETAINED_TRANSLATORS && iterator.hasNext()) {
                val entry = iterator.next()
                val _ = runCatching { entry.value.close() }
                iterator.remove()
            }
        }
    }

    override fun releaseTranslators() {
        clearCache()
        closeAllTranslatorsLocked()
    }

    override fun updateLimits(
        maxCachedTranslators: Int,
        maxCacheEntries: Int,
    ) {
        require(maxCachedTranslators > 0) { "maxCachedTranslators must be positive" }
        require(maxCacheEntries > 0) { "maxCacheEntries must be positive" }
        synchronized(lock) {
            maxCachedTranslatorsLimit = maxCachedTranslators
            val iterator = translators.entries.iterator()
            while (translators.size > maxCachedTranslatorsLimit && iterator.hasNext()) {
                val entry = iterator.next()
                val _ = runCatching { entry.value.close() }
                iterator.remove()
            }
        }
        cache.updateLimits(maxCacheEntries)
    }

    override fun close() {
        closeAllTranslatorsLocked()
        val identifier = synchronized(lock) {
            languageIdentifier.also { languageIdentifier = null }
        }
        val _ = runCatching { identifier?.close() }
        clearCache()
    }

    fun cachedTranslatorCount(): Int = synchronized(lock) { translators.size }

    private fun closeAllTranslatorsLocked() {
        synchronized(lock) {
            for (translator in translators.values) {
                val _ = runCatching { translator.close() }
            }
            translators.clear()
        }
    }

    private fun getOrCreateTranslator(
        sourceMlKit: String,
        targetMlKit: String,
    ): Translator = synchronized(lock) {
        translators.getOrPut(sourceMlKit to targetMlKit) {
            translatorFactory(sourceMlKit, targetMlKit)
        }
    }

    companion object {
        private const val DEFAULT_CONFIDENCE_THRESHOLD = 0.5f
        const val DEFAULT_MAX_CACHED_TRANSLATORS = 6
        private const val NORMAL_TRIM_RETAINED_TRANSLATORS = 1

        private fun createDefaultLanguageIdentifier(
            confidenceThreshold: Float,
        ): LanguageIdentifier = LanguageIdentification.getClient(
            LanguageIdentificationOptions.Builder()
                .setConfidenceThreshold(confidenceThreshold)
                .build(),
        )

        private fun createDefaultTranslator(
            sourceMlKit: String,
            targetMlKit: String,
        ): Translator {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(sourceMlKit)
                .setTargetLanguage(targetMlKit)
                .build()
            return Translation.getClient(options)
        }
    }
}

private suspend fun ensureLanguageIdModuleAvailable(
    context: Context,
    moduleApi: OptionalModuleApi,
): Boolean = try {
    val moduleInstallClient = ModuleInstall.getClient(context)
    val availability = moduleInstallClient.areModulesAvailable(moduleApi).awaitCancellable()
    if (availability.areModulesAvailable()) {
        true
    } else {
        val request = ModuleInstallRequest.newBuilder()
            .addApi(moduleApi)
            .build()
        val installResponse = moduleInstallClient.installModules(request).awaitCancellable()
        installResponse.areModulesAlreadyInstalled()
    }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    false
}

private suspend fun <T> Task<T>.awaitCancellable(): T = suspendCancellableCoroutine { cont ->
    val _ = addOnSuccessListener { result ->
        if (cont.isActive) {
            cont.resume(result)
        }
    }.addOnFailureListener { exc ->
        if (cont.isActive) {
            cont.resumeWithException(exc)
        }
    }.addOnCanceledListener {
        if (cont.isActive) {
            val _ = cont.cancel()
        }
    }
}
