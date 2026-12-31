package app.linkpoint.viewer.chat

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.chat.ChatTranslationEngine
import app.linkpoint.core.chat.LanguagePackDownloadState
import app.linkpoint.core.chat.TranslationResult
import app.linkpoint.core.chat.TranslationSkipReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

private class FakeChatTranslationEngine : ChatTranslationEngine {
    val downloadedModels = LinkedHashSet<String>(setOf("en", "es"))
    var requireModelDownload = false
    var failTranslationWith: String? = null
    var failModelDownloadWith: String? = null
    var detectedLanguage: String = "es"
    var identifyLanguageCalls = 0
    var translateCalls = 0
    var clearCacheCalls = 0
    var releaseTranslatorsCalls = 0
    val trimMemoryCalls = mutableListOf<Boolean>()
    val updateLimitsCalls = mutableListOf<Pair<Int, Int>>()
    val recordedSourceHints = mutableListOf<String?>()
    val recordedExcludeSlashCommands = mutableListOf<Boolean>()
    var lastAllowDownload: Boolean? = null
    var lastRequireWifi: Boolean? = null
    var onTranslate: (suspend (text: String, targetLanguage: String, allowDownload: Boolean) -> TranslationResult?)? = null
    var deleteModelDelayMs: Long = 0L
    var onDeleteModel: (suspend (languageCode: String) -> Result<Unit>?)? = null

    override suspend fun identifyLanguage(text: String): String? {
        identifyLanguageCalls++
        return detectedLanguage
    }

    override suspend fun identifyLanguage(
        text: String,
        excludeSlashCommands: Boolean,
    ): String? {
        identifyLanguageCalls++
        return detectedLanguage
    }

    override suspend fun isModelDownloaded(languageCode: String): Boolean = languageCode in downloadedModels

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
    ): TranslationResult {
        translateCalls++
        lastAllowDownload = allowDownload
        lastRequireWifi = requireWifi
        recordedSourceHints += sourceLanguageHint
        recordedExcludeSlashCommands += excludeSlashCommands
        onTranslate?.invoke(text, targetLanguage, allowDownload)?.let { return it }
        failTranslationWith?.let { return TranslationResult.Error(it) }
        val src = sourceLanguageHint ?: detectedLanguage
        if (src == targetLanguage) {
            return TranslationResult.Skipped(TranslationSkipReason.SAME_LANGUAGE)
        }
        if (requireModelDownload && !allowDownload) {
            return TranslationResult.ModelDownloadRequired(
                sourceLanguage = src,
                targetLanguage = targetLanguage,
                estimatedSizeMb = 30,
            )
        }
        if (requireModelDownload && allowDownload) {
            downloadedModels += src
            downloadedModels += targetLanguage
        }
        return TranslationResult.Translated(
            translatedText = "[$src->$targetLanguage] $text",
            sourceLanguage = src,
            targetLanguage = targetLanguage,
        )
    }

    override suspend fun listDownloadedModels(): Set<String> = synchronized(downloadedModels) {
        downloadedModels.toSet()
    }

    override suspend fun downloadModel(
        languageCode: String,
        requireWifi: Boolean,
    ): Result<Unit> {
        failModelDownloadWith?.let { return Result.failure(IllegalStateException(it)) }
        synchronized(downloadedModels) {
            downloadedModels += languageCode
        }
        return Result.success(Unit)
    }

    override suspend fun deleteModel(languageCode: String): Result<Unit> {
        onDeleteModel?.invoke(languageCode)?.let { return it }
        if (deleteModelDelayMs > 0L) {
            delay(deleteModelDelayMs)
        }
        synchronized(downloadedModels) {
            val _ = downloadedModels.remove(languageCode)
        }
        return Result.success(Unit)
    }

    override fun clearCache() {
        clearCacheCalls++
    }

    override fun trimMemory(aggressive: Boolean) {
        trimMemoryCalls += aggressive
    }

    override fun releaseTranslators() {
        releaseTranslatorsCalls++
    }

    override fun updateLimits(
        maxCachedTranslators: Int,
        maxCacheEntries: Int,
    ) {
        updateLimitsCalls += maxCachedTranslators to maxCacheEntries
    }

    override fun close() = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatTranslationControllerTest {

    private fun createController(
        engine: FakeChatTranslationEngine,
        scope: TestScope,
        targetLanguage: () -> String = { "en" },
        wifiOnly: () -> Boolean = { true },
        isMetered: () -> Boolean = { false },
        governance: TranslationModelGovernance? = null,
        maxMessageStates: Int = ChatTranslationController.DEFAULT_MAX_MESSAGE_STATES,
        maxConversationDetectedLanguages: Int = ChatTranslationController.DEFAULT_MAX_CONVERSATION_DETECTED_LANGUAGES,
    ): ChatTranslationController = ChatTranslationController(
        engine = engine,
        scope = scope,
        targetLanguageProvider = targetLanguage,
        wifiOnlyProvider = wifiOnly,
        isMeteredNetworkProvider = isMetered,
        governance = governance,
        maxMessageStates = maxMessageStates,
        maxConversationDetectedLanguages = maxConversationDetectedLanguages,
    )

    @Test
    fun onDemandTranslateAndToggleShowOriginal() = runTest {
        val engine = FakeChatTranslationEngine()
        val controller = createController(engine, this)

        controller.translateMessage(
            messageId = 42L,
            rawText = "Hola mundo",
            conversationId = ChatTranslationController.LOCAL_CONVERSATION_ID,
        )
        advanceUntilIdle()

        val state = controller.messageStates.value[42L] as? MessageTranslationState.Translated
        assertNotNull(state)
        assertEquals("[es->en] Hola mundo", state?.translatedText)
        assertEquals("es", state?.sourceLanguage)
        assertFalse(state?.showingOriginal ?: true)
        assertEquals("es", controller.conversationDetectedLanguages.value[ChatTranslationController.LOCAL_CONVERSATION_ID])

        controller.toggleShowOriginal(42L)
        val toggled = controller.messageStates.value[42L] as? MessageTranslationState.Translated
        assertTrue(toggled?.showingOriginal ?: false)

        controller.toggleShowOriginal(42L)
        val backToTranslated = controller.messageStates.value[42L] as? MessageTranslationState.Translated
        assertFalse(backToTranslated?.showingOriginal ?: true)
    }

    @Test
    fun autoTranslateSkipsOutgoingSystemAndSlashCommands() = runTest {
        val engine = FakeChatTranslationEngine()
        val controller = createController(engine, this)

        controller.autoTranslateIncoming(
            conversationId = "local",
            messageId = 1L,
            rawText = "Hola",
            isOutgoing = true,
        )
        controller.autoTranslateIncoming(
            conversationId = "local",
            messageId = 2L,
            rawText = "Region restart in 5 minutes",
            isOutgoing = false,
            isSystemMessage = true,
        )
        controller.autoTranslateIncoming(
            conversationId = "local",
            messageId = 3L,
            rawText = "/tp Sandbox 128 128 30",
            isOutgoing = false,
        )
        advanceUntilIdle()

        assertEquals(0, engine.translateCalls)
        assertTrue(controller.messageStates.value.isEmpty())
    }

    @Test
    fun meteredWifiOnlyPromptsBeforeDownloadingModel() = runTest {
        val engine = FakeChatTranslationEngine().apply {
            requireModelDownload = true
            detectedLanguage = "ja"
        }
        val controller = createController(
            engine = engine,
            scope = this,
            wifiOnly = { true },
            isMetered = { true },
        )

        controller.translateMessage(messageId = 7L, rawText = "こんにちは")
        advanceUntilIdle()

        val prompt = controller.pendingDownloadPrompt.value
        assertNotNull(prompt)
        assertEquals("ja", prompt?.sourceLanguage)
        assertEquals("en", prompt?.targetLanguage)
        assertTrue(prompt?.isMeteredConnection ?: false)
        assertTrue(prompt?.wifiOnlyEnabled ?: false)
        assertNull(controller.messageStates.value[7L])

        controller.confirmPendingModelDownload(allowMetered = true)
        advanceUntilIdle()

        assertNull(controller.pendingDownloadPrompt.value)
        val translated = controller.messageStates.value[7L] as? MessageTranslationState.Translated
        assertNotNull(translated)
        assertEquals("[ja->en] こんにちは", translated?.translatedText)
    }

    @Test
    fun outgoingTranslationRespectsRlvaGestureAndSlashExclusions() = runTest {
        val engine = FakeChatTranslationEngine().apply {
            detectedLanguage = "en"
        }
        val controller = createController(engine, this)

        val slash = controller.translateOutgoing(text = "/home", replyTargetLanguage = "es")
        assertTrue(slash is TranslationResult.Skipped)

        val rlva = controller.translateOutgoing(
            text = "Hello friend",
            replyTargetLanguage = "es",
            isRlvaRestricted = true,
        )
        assertTrue(rlva is TranslationResult.Skipped)

        val gesture = controller.translateOutgoing(
            text = "/wave",
            replyTargetLanguage = "es",
            matchesGestureTrigger = true,
        )
        assertTrue(gesture is TranslationResult.Skipped)

        val normal = controller.translateOutgoing(
            text = "See you at the plaza",
            replyTargetLanguage = "es",
        )
        assertTrue(normal is TranslationResult.Translated)
        assertEquals("[en->es] See you at the plaza", (normal as TranslationResult.Translated).translatedText)
    }

    @Test
    fun downloadAndDeleteLanguagePacksUpdateStateFlows() = runTest(StandardTestDispatcher()) {
        val engine = FakeChatTranslationEngine()
        val controller = createController(engine, this)

        controller.refreshDownloadedModels()
        advanceUntilIdle()
        assertEquals(setOf("en", "es"), controller.downloadedModels.value)

        controller.downloadLanguagePack("ja")
        advanceUntilIdle()
        assertTrue("ja" in controller.downloadedModels.value)
        assertEquals(
            LanguagePackDownloadState.Downloaded("ja"),
            controller.packDownloadStates.value["ja"],
        )

        controller.deleteLanguagePack("ja")
        advanceUntilIdle()
        assertFalse("ja" in controller.downloadedModels.value)
        assertNull(controller.packDownloadStates.value["ja"])
    }

    @Test
    fun translationErrorSurfacesFallbackErrorState() = runTest {
        val engine = FakeChatTranslationEngine().apply {
            failTranslationWith = "Offline model unavailable"
        }
        val controller = createController(engine, this)

        controller.translateMessage(messageId = 99L, rawText = "Bonjour")
        advanceUntilIdle()

        val state = controller.messageStates.value[99L] as? MessageTranslationState.Error
        assertNotNull(state)
        assertEquals("Offline model unavailable", state?.message)
    }

    @Test
    fun unmeteredWifiWithLowFreeDiskSkipsAutoDownloadAndSurfacesLowStoragePrompt() = runTest {
        val engine = FakeChatTranslationEngine().apply {
            requireModelDownload = true
            detectedLanguage = "ja"
        }
        val governance = TranslationModelGovernance(
            targetLanguageProvider = { "en" },
            maxModelsProvider = { 4 },
            freeDiskBytesProvider = { 128L * AssetCacheManager.BYTES_PER_MIB },
            minFreeDiskBytesProvider = { 512L * AssetCacheManager.BYTES_PER_MIB },
        )
        val controller = createController(
            engine = engine,
            scope = this,
            wifiOnly = { true },
            isMetered = { false },
            governance = governance,
        )

        controller.autoTranslateIncoming(
            conversationId = ChatTranslationController.LOCAL_CONVERSATION_ID,
            messageId = 101L,
            rawText = "こんにちは",
            isOutgoing = false,
        )
        advanceUntilIdle()

        val prompt = controller.pendingDownloadPrompt.value
        assertNotNull(prompt)
        assertTrue(prompt?.isLowStorage ?: false)
        assertEquals("ja", prompt?.sourceLanguage)
        assertEquals(false, engine.lastAllowDownload)
        assertFalse("ja" in engine.downloadedModels)
    }

    @Test
    fun downloadingPackAtTierCapEvictsOldestNonTargetPackAndProtectsTargetAndEnglish() = runTest(StandardTestDispatcher()) {
        val engine = FakeChatTranslationEngine().apply {
            downloadedModels.clear()
            downloadedModels.addAll(listOf("en", "es", "fr"))
        }
        val store = InMemoryTranslationModelLruStore(
            mapOf(
                "en" to 100L,
                "es" to 200L,
                "fr" to 300L,
            ),
        )
        val governance = TranslationModelGovernance(
            targetLanguageProvider = { "es" },
            maxModelsProvider = { 3 },
            freeDiskBytesProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            minFreeDiskBytesProvider = { 256L * AssetCacheManager.BYTES_PER_MIB },
            lruStore = store,
            clockMs = { 400L },
        )
        val controller = createController(
            engine = engine,
            scope = this,
            targetLanguage = { "es" },
            governance = governance,
        )

        controller.downloadLanguagePack("ja")
        advanceUntilIdle()

        // Cap is 3: en (pivot) and es (target) are protected, so fr is evicted to make room for ja.
        assertEquals(setOf("en", "es", "ja"), engine.downloadedModels)
        assertFalse("fr" in controller.downloadedModels.value)
        assertTrue("ja" in controller.downloadedModels.value)
        assertEquals(400L, governance.lastUsedSnapshot()["ja"])
    }

    @Test
    fun reclaimAndClearNonTargetLanguagePacksProtectTargetAndEnglishPivot() = runTest {
        val engine = FakeChatTranslationEngine().apply {
            downloadedModels.clear()
            downloadedModels.addAll(listOf("en", "es", "fr", "de"))
        }
        val store = InMemoryTranslationModelLruStore(
            mapOf(
                "en" to 100L,
                "es" to 200L,
                "de" to 300L,
                "fr" to 400L,
            ),
        )
        val governance = TranslationModelGovernance(
            targetLanguageProvider = { "es" },
            maxModelsProvider = { 4 },
            lruStore = store,
        )
        governance.setCachedStorageBytesForTest(4L * TranslationModelGovernance.ESTIMATED_BYTES_PER_PACK)
        val controller = createController(
            engine = engine,
            scope = this,
            targetLanguage = { "es" },
            governance = governance,
        )

        val reclaimed = controller.reclaimUnusedLanguagePacks(
            bytesToFree = TranslationModelGovernance.ESTIMATED_BYTES_PER_PACK,
        )
        assertEquals(1, reclaimed.filesRemoved)
        assertTrue(reclaimed.bytesFreed > 0L)
        // Oldest evictable is "de"; "en" and "es" must remain untouched.
        assertEquals(setOf("en", "es", "fr"), engine.downloadedModels)

        val cleared = controller.clearNonTargetLanguagePacks()
        assertEquals(1, cleared)
        assertEquals(setOf("en", "es"), engine.downloadedModels)
    }

    @Test
    fun resetSessionStateClearsTransientFlowsPreservesDownloadedModelsAndClearsEngineCache() = runTest {
        val engine = FakeChatTranslationEngine()
        var metered = false
        val controller = createController(
            engine = engine,
            scope = this,
            wifiOnly = { true },
            isMetered = { metered },
        )

        controller.downloadLanguagePack("ja")
        advanceUntilIdle()
        assertTrue("ja" in controller.downloadedModels.value)
        assertEquals(
            LanguagePackDownloadState.Downloaded("ja"),
            controller.packDownloadStates.value["ja"],
        )

        controller.autoTranslateIncoming(
            conversationId = ChatTranslationController.LOCAL_CONVERSATION_ID,
            messageId = 10L,
            rawText = "Hola mundo",
            isOutgoing = false,
        )
        advanceUntilIdle()
        assertNotNull(controller.messageStates.value[10L])
        assertEquals("es", controller.conversationDetectedLanguages.value[ChatTranslationController.LOCAL_CONVERSATION_ID])

        engine.requireModelDownload = true
        engine.detectedLanguage = "de"
        metered = true
        controller.translateMessage(messageId = 11L, rawText = "Guten Tag")
        advanceUntilIdle()
        assertNotNull(controller.pendingDownloadPrompt.value)

        controller.resetSessionState()

        assertTrue(controller.messageStates.value.isEmpty())
        assertTrue(controller.conversationDetectedLanguages.value.isEmpty())
        assertNull(controller.pendingDownloadPrompt.value)
        assertEquals(1, engine.clearCacheCalls)
        assertEquals(1, engine.releaseTranslatorsCalls)
        assertTrue("ja" in controller.downloadedModels.value)
        assertEquals(
            LanguagePackDownloadState.Downloaded("ja"),
            controller.packDownloadStates.value["ja"],
        )

        // autoTranslatedIds was cleared, so messageId 10L can be auto-translated again in a new session.
        engine.requireModelDownload = false
        engine.detectedLanguage = "es"
        metered = false
        val callsBefore = engine.translateCalls
        controller.autoTranslateIncoming(
            conversationId = ChatTranslationController.LOCAL_CONVERSATION_ID,
            messageId = 10L,
            rawText = "Hola de nuevo",
            isOutgoing = false,
        )
        advanceUntilIdle()
        assertEquals(callsBefore + 1, engine.translateCalls)
        assertNotNull(controller.messageStates.value[10L])
    }

    @Test
    fun resetSessionStateCancelsInFlightJobsAndDropsLateCompletions() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var cancelled = false
        val engine = FakeChatTranslationEngine().apply {
            onTranslate = { text, target, _ ->
                if (text == "cancellable") {
                    val _ = started.complete(Unit)
                    try {
                        release.await()
                    } finally {
                        cancelled = true
                    }
                    TranslationResult.Translated("late", "es", target)
                } else {
                    withContext(NonCancellable) {
                        release.await()
                    }
                    TranslationResult.Translated("stale", "es", target)
                }
            }
        }
        val controller = createController(engine, this)

        controller.translateMessage(
            messageId = 1L,
            rawText = "cancellable",
            conversationId = ChatTranslationController.LOCAL_CONVERSATION_ID,
        )
        controller.autoTranslateIncoming(
            conversationId = ChatTranslationController.imConversationId("peer-1"),
            messageId = 2L,
            rawText = "non-cancellable",
            isOutgoing = false,
        )
        runCurrent()
        started.await()

        controller.resetSessionState()
        val _ = release.complete(Unit)
        advanceUntilIdle()

        assertTrue("In-flight translation job must be cancelled on resetSessionState", cancelled)
        assertTrue(controller.messageStates.value.isEmpty())
        assertTrue(controller.conversationDetectedLanguages.value.isEmpty())
        assertNull(controller.pendingDownloadPrompt.value)
    }

    @Test
    fun staleJobFinallyDoesNotRemoveNewSessionJobWithSameMessageId() = runTest {
        val firstStarted = CompletableDeferred<Unit>()
        val firstRelease = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val secondRelease = CompletableDeferred<Unit>()
        var secondCancelled = false
        val engine = FakeChatTranslationEngine().apply {
            onTranslate = { text, target, _ ->
                if (text == "grid-a") {
                    val _ = firstStarted.complete(Unit)
                    withContext(NonCancellable) {
                        firstRelease.await()
                    }
                    TranslationResult.Translated("stale-a", "es", target)
                } else {
                    val _ = secondStarted.complete(Unit)
                    try {
                        secondRelease.await()
                    } finally {
                        secondCancelled = true
                    }
                    TranslationResult.Translated("fresh-b", "es", target)
                }
            }
        }
        val controller = createController(engine, this)

        controller.translateMessage(messageId = 7L, rawText = "grid-a")
        runCurrent()
        firstStarted.await()

        controller.resetSessionState()

        controller.translateMessage(messageId = 7L, rawText = "grid-b")
        runCurrent()
        secondStarted.await()

        // Let the stale job finish and run its finally block while the new job for messageId 7L is active.
        val _ = firstRelease.complete(Unit)
        runCurrent()

        // A subsequent reset must still find and cancel the new job for messageId 7L.
        controller.resetSessionState()
        advanceUntilIdle()

        assertTrue("New session job must remain tracked and be cancelled by subsequent reset", secondCancelled)
        assertTrue(controller.messageStates.value.isEmpty())
    }

    @Test
    fun resetSessionStateDropsLateTranslateOutgoingPromptAndResult() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val engine = FakeChatTranslationEngine().apply {
            onTranslate = { _, target, _ ->
                val _ = started.complete(Unit)
                withContext(NonCancellable) {
                    release.await()
                }
                TranslationResult.ModelDownloadRequired(
                    sourceLanguage = "en",
                    targetLanguage = target,
                    estimatedSizeMb = 30,
                )
            }
        }
        val controller = createController(
            engine = engine,
            scope = this,
            wifiOnly = { true },
            isMetered = { true },
        )

        val deferred = async {
            controller.translateOutgoing(text = "Hello there", replyTargetLanguage = "ja")
        }
        runCurrent()
        started.await()

        controller.resetSessionState()
        val _ = release.complete(Unit)
        val result = deferred.await()

        assertTrue(result is TranslationResult.Skipped)
        assertNull(controller.pendingDownloadPrompt.value)
    }

    @Test
    fun resetSessionStateAndCloseIncrementObservableSessionEpoch() = runTest {
        val engine = FakeChatTranslationEngine()
        val controller = createController(engine, this)

        assertEquals(0L, controller.sessionEpoch.value)

        controller.resetSessionState()
        assertEquals(1L, controller.sessionEpoch.value)

        controller.resetSessionState()
        assertEquals(2L, controller.sessionEpoch.value)

        controller.close()
        assertEquals(3L, controller.sessionEpoch.value)
    }

    @Test
    fun translateOutgoingSucceedsInNewEpochAfterResetSkipsInFlightAttempt() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var callIndex = 0
        val engine = FakeChatTranslationEngine().apply {
            detectedLanguage = "en"
            onTranslate = { text, target, _ ->
                val attempt = ++callIndex
                if (attempt == 1) {
                    val _ = started.complete(Unit)
                    withContext(NonCancellable) {
                        release.await()
                    }
                    TranslationResult.Translated("[stale->$target] $text", "en", target)
                } else {
                    TranslationResult.Translated("[fresh->$target] $text", "en", target)
                }
            }
        }
        val controller = createController(engine, this)
        val initialEpoch = controller.sessionEpoch.value

        val firstDeferred = async {
            controller.translateOutgoing(text = "Hello world", replyTargetLanguage = "es")
        }
        runCurrent()
        started.await()

        controller.resetSessionState()
        assertEquals(initialEpoch + 1L, controller.sessionEpoch.value)

        val _ = release.complete(Unit)
        val firstResult = firstDeferred.await()
        assertEquals(TranslationResult.Skipped(TranslationSkipReason.BLANK), firstResult)

        val retryResult = controller.translateOutgoing(text = "Hello world", replyTargetLanguage = "es")
        assertTrue(retryResult is TranslationResult.Translated)
        assertEquals(
            "[fresh->es] Hello world",
            (retryResult as TranslationResult.Translated).translatedText,
        )
    }

    @Test
    fun messageStatesAutoTranslatedIdsAndDetectedLanguagesStayWithinConfiguredCaps() = runTest {
        val engine = FakeChatTranslationEngine()
        val controller = createController(
            engine = engine,
            scope = this,
            maxMessageStates = 3,
            maxConversationDetectedLanguages = 2,
        )

        for (i in 1L..6L) {
            controller.autoTranslateIncoming(
                conversationId = ChatTranslationController.imConversationId("peer-$i"),
                messageId = i,
                rawText = "Hola $i",
                isOutgoing = false,
            )
            advanceUntilIdle()
        }

        assertEquals(3, controller.messageStates.value.size)
        assertEquals(setOf(4L, 5L, 6L), controller.messageStates.value.keys)
        assertEquals(3, controller.autoTranslatedIdCount())

        assertEquals(2, controller.conversationDetectedLanguages.value.size)
        assertEquals(
            setOf(
                ChatTranslationController.imConversationId("peer-5"),
                ChatTranslationController.imConversationId("peer-6"),
            ),
            controller.conversationDetectedLanguages.value.keys,
        )

        // Evicted oldest messageId (1L) is no longer blocked by autoTranslatedIds if seen again.
        val callsBefore = engine.translateCalls
        controller.autoTranslateIncoming(
            conversationId = ChatTranslationController.LOCAL_CONVERSATION_ID,
            messageId = 1L,
            rawText = "Hola de nuevo",
            isOutgoing = false,
        )
        advanceUntilIdle()
        assertEquals(callsBefore + 1, engine.translateCalls)
        assertEquals(setOf(5L, 6L, 1L), controller.messageStates.value.keys)
        assertEquals(3, controller.autoTranslatedIdCount())
    }

    @Test
    fun trimMemoryForwardsTierToEngineAndPrunesCachedStatesOnAggressivePressure() = runTest {
        val engine = FakeChatTranslationEngine()
        val controller = createController(engine, this)

        controller.autoTranslateIncoming(
            conversationId = ChatTranslationController.LOCAL_CONVERSATION_ID,
            messageId = 10L,
            rawText = "Hola mundo",
            isOutgoing = false,
        )
        advanceUntilIdle()
        assertEquals(1, controller.messageStates.value.size)

        controller.trimMemory(MemoryTrimTier.NORMAL)
        assertEquals(listOf(false), engine.trimMemoryCalls)
        assertEquals(1, controller.messageStates.value.size)

        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(listOf(false, true), engine.trimMemoryCalls)
        assertTrue(controller.messageStates.value.isEmpty())
        assertEquals(0, controller.autoTranslatedIdCount())
    }

    @Test
    fun governanceReclaimableStorageBytesExcludesProtectedPacksScalesProportionallyAndUpdatesOnTargetChange() {
        var targetLanguage = "es"
        var dirQueryCalls = 0
        val governance = TranslationModelGovernance(
            targetLanguageProvider = { targetLanguage },
            modelDirectoriesProvider = {
                dirQueryCalls++
                emptyList()
            },
        )
        val packSize = TranslationModelGovernance.ESTIMATED_BYTES_PER_PACK

        // Only "en" (pivot) and "es" (target) downloaded -> full bytes reported, 0 reclaimable.
        val twoPacksTotal = governance.refreshStorageSnapshot(downloadedModels = setOf("en", "es"))
        assertEquals(2L * packSize, twoPacksTotal)
        assertEquals(2L * packSize, governance.cachedStorageBytes())
        assertEquals(0L, governance.reclaimableStorageBytes())
        val protectedSnapshot = governance.externalStorageSnapshot()
        assertEquals(2L * packSize, protectedSnapshot.sharedBytes)
        assertEquals(0L, protectedSnapshot.sharedReclaimableBytes)
        assertEquals(1, dirQueryCalls)

        // Switching target language updates reclaimable bytes immediately with zero disk I/O.
        targetLanguage = "fr"
        assertEquals(packSize, governance.reclaimableStorageBytes())
        val retargetedSnapshot = governance.externalStorageSnapshot()
        assertEquals(2L * packSize, retargetedSnapshot.sharedBytes)
        assertEquals(packSize, retargetedSnapshot.sharedReclaimableBytes)
        assertEquals("Target change must not perform disk I/O", 1, dirQueryCalls)

        // With 4 packs ("en", "es", "fr", "de") and target "fr", 2 of 4 are evictable -> half of total.
        governance.setCachedStorageBytesForTest(
            bytes = 100L * AssetCacheManager.BYTES_PER_MIB,
            downloadedModels = setOf("en", "es", "fr", "de"),
        )
        assertEquals(50L * AssetCacheManager.BYTES_PER_MIB, governance.reclaimableStorageBytes())

        // Switching target back to "en" leaves 3 of 4 packs evictable -> 75% of total.
        targetLanguage = "en"
        assertEquals(75L * AssetCacheManager.BYTES_PER_MIB, governance.reclaimableStorageBytes())

        // When all downloaded packs are evictable (neither "en" nor target), full bytes are reclaimable.
        targetLanguage = "ja"
        governance.setCachedStorageBytesForTest(
            bytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            downloadedModels = setOf("fr", "de"),
        )
        assertEquals(64L * AssetCacheManager.BYTES_PER_MIB, governance.reclaimableStorageBytes())
        assertEquals(1, dirQueryCalls)
    }

    @Test
    fun controllerReclaimableStorageBytesTracksDownloadsClearsAndTargetLanguageChanges() = runTest {
        var targetLanguage = "es"
        val governance = TranslationModelGovernance(
            targetLanguageProvider = { targetLanguage },
        )
        val engine = FakeChatTranslationEngine().apply {
            downloadedModels.clear()
            downloadedModels.addAll(setOf("en", "es"))
        }
        val controller = createController(
            engine = engine,
            scope = this,
            targetLanguage = { targetLanguage },
            governance = governance,
        )
        val packSize = TranslationModelGovernance.ESTIMATED_BYTES_PER_PACK

        val initialTotal = controller.refreshStorageSnapshot()
        assertEquals(2L * packSize, initialTotal)
        assertEquals(0L, controller.reclaimableStorageBytes())
        assertEquals(0L, controller.externalStorageSnapshot().sharedReclaimableBytes)

        // Downloading an extra non-target pack ("fr") adds 1 reclaimable pack out of 3.
        controller.downloadLanguagePack("fr")
        advanceUntilIdle()
        assertEquals(3L * packSize, controller.cachedStorageBytes())
        assertEquals(packSize, controller.reclaimableStorageBytes())

        // Changing target language to "en" immediately makes both "es" and "fr" reclaimable.
        targetLanguage = "en"
        assertEquals(2L * packSize, controller.reclaimableStorageBytes())

        // Clearing non-target packs removes "es" and "fr", leaving only protected "en" (0 reclaimable).
        val removed = controller.clearNonTargetLanguagePacks()
        assertEquals(2, removed)
        assertEquals(packSize, controller.cachedStorageBytes())
        assertEquals(0L, controller.reclaimableStorageBytes())
        assertEquals(packSize, controller.externalStorageSnapshot().sharedBytes)
        assertEquals(0L, controller.externalStorageSnapshot().sharedReclaimableBytes)
    }

    @Test
    fun updateLimitsPrunesEldestNonLoadingStatesAndAutoIdsWhilePreservingLoading() = runTest {
        val engine = FakeChatTranslationEngine()
        val controller = createController(
            engine = engine,
            scope = this,
            maxMessageStates = 5,
        )
        assertEquals(5, controller.currentMaxMessageStates)

        for (id in 1L..3L) {
            controller.autoTranslateIncoming(
                conversationId = "local",
                messageId = id,
                rawText = "Hola $id",
                isOutgoing = false,
            )
        }
        advanceUntilIdle()

        val inFlightGate = CompletableDeferred<TranslationResult>()
        engine.onTranslate = { text, _, _ ->
            if (text == "Hola 4") inFlightGate.await() else null
        }
        controller.translateMessage(
            messageId = 4L,
            rawText = "Hola 4",
            conversationId = "local",
        )
        runCurrent()
        assertTrue(controller.messageStates.value[4L] is MessageTranslationState.Loading)

        controller.autoTranslateIncoming(
            conversationId = "local",
            messageId = 5L,
            rawText = "Hola 5",
            isOutgoing = false,
        )
        runCurrent()
        assertEquals(5, controller.messageStates.value.size)
        assertEquals(4, controller.autoTranslatedIdCount())

        controller.updateLimits(
            maxLiveTranslators = 2,
            translationCacheMaxEntries = 64,
            maxMessageStates = 2,
        )

        assertEquals(2, controller.currentMaxMessageStates)
        assertEquals(listOf(2 to 64), engine.updateLimitsCalls)
        assertEquals(2, controller.messageStates.value.size)
        assertTrue("In-flight Loading entry must be preserved", controller.messageStates.value[4L] is MessageTranslationState.Loading)
        assertTrue("Most recent Translated entry must be preserved", controller.messageStates.value[5L] is MessageTranslationState.Translated)
        assertNull(controller.messageStates.value[1L])
        assertNull(controller.messageStates.value[2L])
        assertNull(controller.messageStates.value[3L])
        assertEquals(2, controller.autoTranslatedIdCount())

        // In-flight translation completes cleanly after limit downgrade.
        val _ = inFlightGate.complete(TranslationResult.Translated("[es->en] Hola 4", "es", "en"))
        advanceUntilIdle()
        assertTrue(controller.messageStates.value[4L] is MessageTranslationState.Translated)

        // Upward reclassification raises the cap without clearing existing states.
        controller.updateLimits(
            maxLiveTranslators = 4,
            translationCacheMaxEntries = 128,
            maxMessageStates = 10,
        )
        assertEquals(10, controller.currentMaxMessageStates)
        assertEquals(listOf(2 to 64, 4 to 128), engine.updateLimitsCalls)
        assertEquals(2, controller.messageStates.value.size)
    }

    @Test
    fun translateContentToggleOriginalAndClearStateWorkByStringKey() = runTest {
        val engine = FakeChatTranslationEngine()
        val controller = createController(engine, this)

        controller.translateContent(
            contentKey = "profile_about:avatar-1",
            rawText = "Hola, soy residente en Second Life.",
        )
        advanceUntilIdle()

        val state = controller.contentStates.value["profile_about:avatar-1"] as? MessageTranslationState.Translated
        assertNotNull(state)
        assertEquals("[es->en] Hola, soy residente en Second Life.", state?.translatedText)
        assertEquals("es", state?.sourceLanguage)
        assertFalse(state?.showingOriginal ?: true)
        assertEquals(listOf(false), engine.recordedExcludeSlashCommands)

        controller.toggleContentOriginal("profile_about:avatar-1")
        val showingOrig = controller.contentStates.value["profile_about:avatar-1"] as? MessageTranslationState.Translated
        assertTrue(showingOrig?.showingOriginal == true)

        // Calling translateContent again while showing original flips back without calling engine.
        val callsBefore = engine.translateCalls
        controller.translateContent(
            contentKey = "profile_about:avatar-1",
            rawText = "Hola, soy residente en Second Life.",
        )
        advanceUntilIdle()
        assertEquals(callsBefore, engine.translateCalls)
        val flippedBack = controller.contentStates.value["profile_about:avatar-1"] as? MessageTranslationState.Translated
        assertFalse(flippedBack?.showingOriginal ?: true)

        controller.clearContentState("profile_about:avatar-1")
        assertNull(controller.contentStates.value["profile_about:avatar-1"])
    }

    @Test
    fun translateContentChunksMultiParagraphNotecardWithSingleLanguageIdAndPreservesSlurlsAndSlashPrefix() = runTest {
        val engine = FakeChatTranslationEngine().apply {
            detectedLanguage = "es"
        }
        val controller = createController(engine, this)
        val notecardBody = listOf(
            "secondlife://Ahern/128/128/24",
            "/ Bienvenidos al evento nocturno",
            "Trae a tus amigos a la fiesta.",
        ).joinToString("\n\n")

        controller.translateContent(
            contentKey = "notecard:event-1",
            rawText = notecardBody,
        )
        advanceUntilIdle()

        assertEquals(1, engine.identifyLanguageCalls)
        assertEquals(2, engine.translateCalls)
        assertEquals(listOf("es", "es"), engine.recordedSourceHints)
        assertEquals(listOf(false, false), engine.recordedExcludeSlashCommands)

        val state = controller.contentStates.value["notecard:event-1"] as? MessageTranslationState.Translated
        assertNotNull(state)
        assertEquals(
            "secondlife://Ahern/128/128/24\n\n[es->en] / Bienvenidos al evento nocturno\n\n[es->en] Trae a tus amigos a la fiesta.",
            state?.translatedText,
        )
    }

    @Test
    fun translateContentMeteredPromptIncludesContentKeyAndRetriesOnConfirm() = runTest {
        val engine = FakeChatTranslationEngine().apply {
            detectedLanguage = "ja"
            requireModelDownload = true
        }
        val controller = createController(
            engine = engine,
            scope = this,
            wifiOnly = { true },
            isMetered = { true },
        )

        controller.translateContent(
            contentKey = "script_dialog:obj-1:10",
            rawText = "メニューを選択してください",
        )
        advanceUntilIdle()

        assertNull(controller.contentStates.value["script_dialog:obj-1:10"])
        val prompt = controller.pendingDownloadPrompt.value
        assertNotNull(prompt)
        assertEquals("script_dialog:obj-1:10", prompt?.contentKey)
        assertNull(prompt?.messageId)
        assertEquals("ja", prompt?.sourceLanguage)
        assertEquals("en", prompt?.targetLanguage)
        assertTrue(prompt?.isMeteredConnection == true)
        assertTrue(prompt?.wifiOnlyEnabled == true)

        controller.confirmPendingModelDownload(allowMetered = true)
        advanceUntilIdle()

        assertNull(controller.pendingDownloadPrompt.value)
        val state = controller.contentStates.value["script_dialog:obj-1:10"] as? MessageTranslationState.Translated
        assertNotNull(state)
        assertEquals("[ja->en] メニューを選択してください", state?.translatedText)
    }

    @Test
    fun resetSessionStateCancelsInFlightContentJobsAndClearsContentStates() = runTest {
        val gate = CompletableDeferred<TranslationResult>()
        val engine = FakeChatTranslationEngine()
        val controller = createController(engine, this)

        controller.translateContent(
            contentKey = "profile_about:resident-1",
            rawText = "Hola mundo",
        )
        advanceUntilIdle()
        assertTrue(controller.contentStates.value["profile_about:resident-1"] is MessageTranslationState.Translated)

        engine.onTranslate = { text, _, _ ->
            if (text == "Segunda biografía") gate.await() else null
        }
        controller.translateContent(
            contentKey = "profile_fl_about:resident-1",
            rawText = "Segunda biografía",
        )
        runCurrent()
        assertTrue(controller.contentStates.value["profile_fl_about:resident-1"] is MessageTranslationState.Loading)

        controller.resetSessionState()
        assertTrue(controller.contentStates.value.isEmpty())

        val _ = gate.complete(TranslationResult.Translated("[es->en] Segunda biografía", "es", "en"))
        advanceUntilIdle()
        assertTrue(
            "Stale in-flight content job must not repopulate contentStates after resetSessionState",
            controller.contentStates.value.isEmpty(),
        )
    }

    @Test
    fun translateContentSurfacesGracefulErrorWhenLanguageDetectionUnavailable() = runTest {
        val engine = FakeChatTranslationEngine().apply {
            onTranslate = { _, _, _ ->
                TranslationResult.Error(
                    message = ChatTranslationError.LANGUAGE_DETECTION_UNAVAILABLE.defaultMessage,
                    kind = TranslationResult.Error.Kind.LANGUAGE_DETECTION_UNAVAILABLE,
                )
            }
        }
        val controller = createController(engine, this)

        controller.translateContent(
            contentKey = "notecard:offline-1",
            rawText = "Bonjour tout le monde",
        )
        advanceUntilIdle()

        val error = controller.contentStates.value["notecard:offline-1"] as? MessageTranslationState.Error
        assertNotNull(error)
        assertEquals(ChatTranslationError.LANGUAGE_DETECTION_UNAVAILABLE.defaultMessage, error?.message)
    }

    @Test
    fun reclaimUnusedLanguagePacksRunsWithBoundedConcurrencyAndSingleStateFlowEmission() = runTest {
        val evictable = listOf("de", "fr", "it", "ja", "ko", "pt", "ru", "zh")
        val engine = FakeChatTranslationEngine().apply {
            downloadedModels.clear()
            downloadedModels.addAll(listOf("en", "es"))
        }
        val store = InMemoryTranslationModelLruStore(
            buildMap {
                put("en", 10L)
                put("es", 20L)
                evictable.forEachIndexed { index, code -> put(code, 100L + index * 10L) }
            },
        )
        val governance = TranslationModelGovernance(
            targetLanguageProvider = { "es" },
            maxModelsProvider = { 16 },
            lruStore = store,
        )
        val controller = createController(
            engine = engine,
            scope = this,
            targetLanguage = { "es" },
            governance = governance,
        )
        controller.refreshDownloadedModels()
        for (code in evictable) {
            controller.downloadLanguagePack(code)
        }
        advanceUntilIdle()
        val packBytes = TranslationModelGovernance.ESTIMATED_BYTES_PER_PACK
        governance.setCachedStorageBytesForTest(10L * packBytes, engine.downloadedModels.toSet())

        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val perPackDelayMs = 1_000L
        engine.onDeleteModel = { code ->
            val current = inFlight.incrementAndGet()
            peakInFlight.accumulateAndGet(current, ::maxOf)
            try {
                delay(perPackDelayMs)
                synchronized(engine.downloadedModels) {
                    val _ = engine.downloadedModels.remove(code)
                }
                Result.success(Unit)
            } finally {
                val _ = inFlight.decrementAndGet()
            }
        }

        val downloadedEmissions = mutableListOf<Set<String>>()
        val stateEmissions = mutableListOf<Map<String, LanguagePackDownloadState>>()
        val collectDownloaded = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.downloadedModels.drop(1).collect { downloadedEmissions += it }
        }
        val collectStates = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.packDownloadStates.drop(1).collect { stateEmissions += it }
        }

        val startTime = currentTime
        val reclaimed = controller.reclaimUnusedLanguagePacks(bytesToFree = evictable.size * packBytes)
        val elapsedMs = currentTime - startTime

        collectDownloaded.cancel()
        collectStates.cancel()

        assertEquals(evictable.size, reclaimed.filesRemoved)
        assertTrue(reclaimed.bytesFreed >= evictable.size * packBytes)
        assertEquals(4, peakInFlight.get())
        // 8 packs at 1_000ms each would take 8_000ms serially (exceeding the 5_000ms timeout);
        // with concurrency cap 4 it completes in 2 waves (2_000ms).
        assertEquals(2_000L, elapsedMs)
        assertTrue(elapsedMs < evictable.size * perPackDelayMs)
        assertEquals(1, downloadedEmissions.size)
        assertEquals(1, stateEmissions.size)
        assertEquals(setOf("en", "es"), engine.downloadedModels)
        assertEquals(setOf("en", "es"), controller.downloadedModels.value)
        for (code in evictable) {
            assertNull(controller.packDownloadStates.value[code])
            assertNull(governance.lastUsedSnapshot()[code])
        }
    }

    @Test
    fun clearNonTargetLanguagePacksRunsConcurrentlyWithSingleBatchedStateFlowEmission() = runTest {
        val evictable = listOf("de", "fr", "it", "ja", "ko", "pt")
        val engine = FakeChatTranslationEngine().apply {
            downloadedModels.clear()
            downloadedModels.addAll(listOf("en", "es"))
        }
        val governance = TranslationModelGovernance(
            targetLanguageProvider = { "es" },
            maxModelsProvider = { 16 },
            lruStore = InMemoryTranslationModelLruStore(),
        )
        val controller = createController(
            engine = engine,
            scope = this,
            targetLanguage = { "es" },
            governance = governance,
        )
        controller.refreshDownloadedModels()
        for (code in evictable) {
            controller.downloadLanguagePack(code)
        }
        advanceUntilIdle()

        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val perPackDelayMs = 500L
        engine.onDeleteModel = { code ->
            val current = inFlight.incrementAndGet()
            peakInFlight.accumulateAndGet(current, ::maxOf)
            try {
                delay(perPackDelayMs)
                synchronized(engine.downloadedModels) {
                    val _ = engine.downloadedModels.remove(code)
                }
                Result.success(Unit)
            } finally {
                val _ = inFlight.decrementAndGet()
            }
        }

        val downloadedEmissions = mutableListOf<Set<String>>()
        val stateEmissions = mutableListOf<Map<String, LanguagePackDownloadState>>()
        val collectDownloaded = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.downloadedModels.drop(1).collect { downloadedEmissions += it }
        }
        val collectStates = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.packDownloadStates.drop(1).collect { stateEmissions += it }
        }

        val startTime = currentTime
        val cleared = controller.clearNonTargetLanguagePacks()
        val elapsedMs = currentTime - startTime

        collectDownloaded.cancel()
        collectStates.cancel()

        assertEquals(evictable.size, cleared)
        assertEquals(4, peakInFlight.get())
        // 6 packs at 500ms each would take 3_000ms serially; with cap 4 it finishes in 1_000ms.
        assertEquals(1_000L, elapsedMs)
        assertTrue(elapsedMs < evictable.size * perPackDelayMs)
        assertEquals(1, downloadedEmissions.size)
        assertEquals(1, stateEmissions.size)
        assertEquals(setOf("en", "es"), engine.downloadedModels)
        assertEquals(setOf("en", "es"), controller.downloadedModels.value)
        assertTrue(controller.packDownloadStates.value.isEmpty())
    }

    @Test
    fun reclaimUnusedLanguagePacksFallsBackToNextOldestWaveOnPartialFailure() = runTest {
        val engine = FakeChatTranslationEngine().apply {
            downloadedModels.clear()
            downloadedModels.addAll(listOf("en", "es"))
        }
        val store = InMemoryTranslationModelLruStore(
            mapOf(
                "en" to 10L,
                "es" to 20L,
                "de" to 100L,
                "fr" to 200L,
                "it" to 300L,
                "ja" to 400L,
            ),
        )
        val governance = TranslationModelGovernance(
            targetLanguageProvider = { "es" },
            maxModelsProvider = { 16 },
            lruStore = store,
        )
        val controller = createController(
            engine = engine,
            scope = this,
            targetLanguage = { "es" },
            governance = governance,
        )
        controller.refreshDownloadedModels()
        for (code in listOf("de", "fr", "it", "ja")) {
            controller.downloadLanguagePack(code)
        }
        advanceUntilIdle()
        // Restore deterministic oldest-first LRU ordering after downloads.
        store.save(
            mapOf(
                "en" to 10L,
                "es" to 20L,
                "de" to 100L,
                "fr" to 200L,
                "it" to 300L,
                "ja" to 400L,
            ),
        )
        val governanceReloaded = TranslationModelGovernance(
            targetLanguageProvider = { "es" },
            maxModelsProvider = { 16 },
            lruStore = store,
        )
        val packBytes = TranslationModelGovernance.ESTIMATED_BYTES_PER_PACK
        governanceReloaded.setCachedStorageBytesForTest(6L * packBytes, engine.downloadedModels.toSet())
        val controllerReloaded = createController(
            engine = engine,
            scope = this,
            targetLanguage = { "es" },
            governance = governanceReloaded,
        )
        controllerReloaded.refreshDownloadedModels()
        advanceUntilIdle()

        val attempted = mutableListOf<String>()
        engine.onDeleteModel = { code ->
            synchronized(attempted) {
                val _ = attempted.add(code)
            }
            if (code == "fr") {
                Result.failure(IllegalStateException("IPC error"))
            } else {
                synchronized(engine.downloadedModels) {
                    val _ = engine.downloadedModels.remove(code)
                }
                Result.success(Unit)
            }
        }

        val downloadedEmissions = mutableListOf<Set<String>>()
        val collectDownloaded = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controllerReloaded.downloadedModels.drop(1).collect { downloadedEmissions += it }
        }

        val reclaimed = controllerReloaded.reclaimUnusedLanguagePacks(bytesToFree = 2L * packBytes)
        collectDownloaded.cancel()

        assertEquals(2, reclaimed.filesRemoved)
        assertEquals(setOf("de", "fr", "it"), attempted.toSet())
        assertFalse("Newer pack ja should not be attempted once bytesToFree is met", "ja" in attempted)
        assertEquals(setOf("en", "es", "fr", "ja"), engine.downloadedModels)
        assertEquals(setOf("en", "es", "fr", "ja"), controllerReloaded.downloadedModels.value)
        assertEquals(1, downloadedEmissions.size)
    }

    @Test
    fun reclaimAndClearReturnEmptyWithoutStateFlowEmissionsWhenAllDeletionsFail() = runTest {
        val engine = FakeChatTranslationEngine().apply {
            downloadedModels.clear()
            downloadedModels.addAll(listOf("en", "es"))
        }
        val governance = TranslationModelGovernance(
            targetLanguageProvider = { "es" },
            maxModelsProvider = { 16 },
            lruStore = InMemoryTranslationModelLruStore(),
        )
        val controller = createController(
            engine = engine,
            scope = this,
            targetLanguage = { "es" },
            governance = governance,
        )
        controller.refreshDownloadedModels()
        controller.downloadLanguagePack("de")
        controller.downloadLanguagePack("fr")
        advanceUntilIdle()

        engine.onDeleteModel = { Result.failure(IllegalStateException("delete failed")) }

        val downloadedEmissions = mutableListOf<Set<String>>()
        val stateEmissions = mutableListOf<Map<String, LanguagePackDownloadState>>()
        val collectDownloaded = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.downloadedModels.drop(1).collect { downloadedEmissions += it }
        }
        val collectStates = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.packDownloadStates.drop(1).collect { stateEmissions += it }
        }

        val reclaimed = controller.reclaimUnusedLanguagePacks(
            bytesToFree = 2L * TranslationModelGovernance.ESTIMATED_BYTES_PER_PACK,
        )
        val cleared = controller.clearNonTargetLanguagePacks()

        collectDownloaded.cancel()
        collectStates.cancel()

        assertEquals(0, reclaimed.filesRemoved)
        assertEquals(0L, reclaimed.bytesFreed)
        assertEquals(0, cleared)
        assertTrue(downloadedEmissions.isEmpty())
        assertTrue(stateEmissions.isEmpty())
        assertEquals(setOf("en", "es", "de", "fr"), controller.downloadedModels.value)
    }

    @Test
    fun reclaimUnusedLanguagePacksReconcilesPartialDeletionsOnTimeoutCancellation() = runTest {
        val engine = FakeChatTranslationEngine().apply {
            downloadedModels.clear()
            downloadedModels.addAll(listOf("en", "es"))
        }
        val governance = TranslationModelGovernance(
            targetLanguageProvider = { "es" },
            maxModelsProvider = { 16 },
            lruStore = InMemoryTranslationModelLruStore(),
        )
        val controller = createController(
            engine = engine,
            scope = this,
            targetLanguage = { "es" },
            governance = governance,
        )
        controller.refreshDownloadedModels()
        for (code in listOf("de", "fr", "it", "ja")) {
            controller.downloadLanguagePack(code)
        }
        advanceUntilIdle()

        engine.onDeleteModel = { code ->
            if (code == "de" || code == "fr") {
                delay(100L)
                synchronized(engine.downloadedModels) {
                    val _ = engine.downloadedModels.remove(code)
                }
                Result.success(Unit)
            } else {
                delay(10_000L)
                Result.success(Unit)
            }
        }

        val downloadedEmissions = mutableListOf<Set<String>>()
        val stateEmissions = mutableListOf<Map<String, LanguagePackDownloadState>>()
        val collectDownloaded = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.downloadedModels.drop(1).collect { downloadedEmissions += it }
        }
        val collectStates = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.packDownloadStates.drop(1).collect { stateEmissions += it }
        }

        val timedOutResult = withTimeoutOrNull(1_000L) {
            controller.reclaimUnusedLanguagePacks(
                bytesToFree = 4L * TranslationModelGovernance.ESTIMATED_BYTES_PER_PACK,
            )
        }

        collectDownloaded.cancel()
        collectStates.cancel()

        assertNull("TimeoutCancellationException must propagate to withTimeoutOrNull", timedOutResult)
        assertEquals(setOf("en", "es", "it", "ja"), engine.downloadedModels)
        assertEquals(setOf("en", "es", "it", "ja"), controller.downloadedModels.value)
        assertNull(controller.packDownloadStates.value["de"])
        assertNull(controller.packDownloadStates.value["fr"])
        assertNotNull(controller.packDownloadStates.value["it"])
        assertNotNull(controller.packDownloadStates.value["ja"])
        assertNull(governance.lastUsedSnapshot()["de"])
        assertNull(governance.lastUsedSnapshot()["fr"])
        assertEquals(1, downloadedEmissions.size)
        assertEquals(1, stateEmissions.size)
    }
}
