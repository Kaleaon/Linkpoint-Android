package app.linkpoint.viewer.chat

import app.linkpoint.core.chat.BoundedTranslationCache
import app.linkpoint.core.chat.ChatTranslationEngine
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.chat.TranslationExclusionPolicy
import app.linkpoint.core.chat.TranslationResult
import app.linkpoint.core.chat.TranslationSkipReason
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
 * On-device [ChatTranslationEngine] backed by Google ML Kit Language Identification and
 * On-Device Translation.
 *
 * - Runs all ML Kit calls off the main thread on [ioDispatcher] with coroutine cancellation support.
 * - Never sends chat text to external servers; only offline language pack downloads use the network
 *   and always honor [requireWifi].
 * - Preserves `secondlife://`, `sl://`, `hop://`, and `http(s)://` URIs verbatim across translation.
 * - Caches translations in a bounded LRU [BoundedTranslationCache].
 */
class MlKitChatTranslationEngine(
    private val cache: BoundedTranslationCache = BoundedTranslationCache(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD,
) : ChatTranslationEngine {

    private val lock = Any()
    private val languageIdentifier: LanguageIdentifier by lazy {
        LanguageIdentification.getClient(
            LanguageIdentificationOptions.Builder()
                .setConfidenceThreshold(confidenceThreshold)
                .build(),
        )
    }
    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }
    private val translators = object : LinkedHashMap<Pair<String, String>, Translator>(
        MAX_CACHED_TRANSLATORS,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, String>, Translator>?): Boolean {
            if (size > MAX_CACHED_TRANSLATORS) {
                eldest?.value?.close()
                return true
            }
            return false
        }
    }

    override suspend fun identifyLanguage(text: String): String? = withContext(ioDispatcher) {
        if (TranslationExclusionPolicy.shouldExclude(text)) return@withContext null
        val protected = TranslationExclusionPolicy.protectUris(text)
        val probe = protected.sanitizedText.trim()
        if (probe.isEmpty()) return@withContext null
        try {
            val tag = languageIdentifier.identifyLanguage(probe).awaitCancellable()
            if (tag == LanguageIdentifier.UNDETERMINED_LANGUAGE_TAG) {
                null
            } else {
                SupportedTranslationLanguages.normalizeCode(tag)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun translate(
        text: String,
        targetLanguage: String,
        sourceLanguageHint: String?,
        allowDownload: Boolean,
        requireWifi: Boolean,
    ): TranslationResult = withContext(ioDispatcher) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return@withContext TranslationResult.Skipped(TranslationSkipReason.BLANK)
        }
        if (TranslationExclusionPolicy.shouldExclude(trimmed)) {
            return@withContext TranslationResult.Skipped(TranslationSkipReason.EXCLUDED_CONTENT)
        }
        val normalizedTarget = SupportedTranslationLanguages.normalizeCode(targetLanguage)
            ?: return@withContext TranslationResult.Skipped(TranslationSkipReason.UNSUPPORTED_LANGUAGE)
        val targetMlKit = TranslateLanguage.fromLanguageTag(normalizedTarget)
            ?: return@withContext TranslationResult.Skipped(TranslationSkipReason.UNSUPPORTED_LANGUAGE)

        val normalizedHint = sourceLanguageHint?.let { SupportedTranslationLanguages.normalizeCode(it) }
        cache.get(trimmed, normalizedTarget, normalizedHint)?.let { cached ->
            return@withContext cached
        }

        val sourceCode = normalizedHint ?: identifyLanguage(trimmed)
            ?: return@withContext TranslationResult.Skipped(TranslationSkipReason.UNDETERMINED_LANGUAGE)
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
            cache.put(trimmed, normalizedTarget, normalizedHint, result)
            if (normalizedHint == null) {
                cache.put(trimmed, normalizedTarget, sourceCode, result)
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TranslationResult.Error(e.message?.takeIf { it.isNotBlank() } ?: "Translation failed")
        }
    }

    override suspend fun isModelDownloaded(languageCode: String): Boolean = withContext(ioDispatcher) {
        val normalized = SupportedTranslationLanguages.normalizeCode(languageCode) ?: return@withContext false
        val mlKitCode = TranslateLanguage.fromLanguageTag(normalized) ?: return@withContext false
        try {
            val model = TranslateRemoteModel.Builder(mlKitCode).build()
            modelManager.isModelDownloaded(model).awaitCancellable()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun listDownloadedModels(): Set<String> = withContext(ioDispatcher) {
        try {
            val models = modelManager.getDownloadedModels(TranslateRemoteModel::class.java).awaitCancellable()
            models.mapNotNull { SupportedTranslationLanguages.normalizeCode(it.language) }.toSet()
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
            val model = TranslateRemoteModel.Builder(mlKitCode).build()
            val conditions = DownloadConditions.Builder().apply {
                if (requireWifi) {
                    val _ = requireWifi()
                }
            }.build()
            modelManager.download(model, conditions).awaitCancellable()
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
            val model = TranslateRemoteModel.Builder(mlKitCode).build()
            modelManager.deleteDownloadedModel(model).awaitCancellable()
            synchronized(lock) {
                val iterator = translators.entries.iterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    if (entry.key.first == mlKitCode || entry.key.second == mlKitCode) {
                        entry.value.close()
                        iterator.remove()
                    }
                }
            }
            cache.clear()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override fun close() {
        synchronized(lock) {
            for (translator in translators.values) {
                val _ = runCatching { translator.close() }
            }
            translators.clear()
        }
        val _ = runCatching { languageIdentifier.close() }
        cache.clear()
    }

    private fun getOrCreateTranslator(
        sourceMlKit: String,
        targetMlKit: String,
    ): Translator = synchronized(lock) {
        translators.getOrPut(sourceMlKit to targetMlKit) {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(sourceMlKit)
                .setTargetLanguage(targetMlKit)
                .build()
            Translation.getClient(options)
        }
    }

    companion object {
        private const val DEFAULT_CONFIDENCE_THRESHOLD = 0.5f
        private const val MAX_CACHED_TRANSLATORS = 6
    }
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
