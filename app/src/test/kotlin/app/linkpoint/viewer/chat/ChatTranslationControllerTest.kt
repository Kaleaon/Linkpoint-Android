package app.linkpoint.viewer.chat

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.chat.ChatTranslationEngine
import app.linkpoint.core.chat.LanguagePackDownloadState
import app.linkpoint.core.chat.TranslationResult
import app.linkpoint.core.chat.TranslationSkipReason
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeChatTranslationEngine : ChatTranslationEngine {
    val downloadedModels = LinkedHashSet<String>(setOf("en", "es"))
    var requireModelDownload = false
    var failTranslationWith: String? = null
    var failModelDownloadWith: String? = null
    var detectedLanguage: String = "es"
    var translateCalls = 0
    var lastAllowDownload: Boolean? = null
    var lastRequireWifi: Boolean? = null

    override suspend fun identifyLanguage(text: String): String? = detectedLanguage

    override suspend fun isModelDownloaded(languageCode: String): Boolean = languageCode in downloadedModels

    override suspend fun translate(
        text: String,
        targetLanguage: String,
        sourceLanguageHint: String?,
        allowDownload: Boolean,
        requireWifi: Boolean,
    ): TranslationResult {
        translateCalls++
        lastAllowDownload = allowDownload
        lastRequireWifi = requireWifi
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

    override suspend fun listDownloadedModels(): Set<String> = downloadedModels.toSet()

    override suspend fun downloadModel(
        languageCode: String,
        requireWifi: Boolean,
    ): Result<Unit> {
        failModelDownloadWith?.let { return Result.failure(IllegalStateException(it)) }
        downloadedModels += languageCode
        return Result.success(Unit)
    }

    override suspend fun deleteModel(languageCode: String): Result<Unit> {
        downloadedModels.remove(languageCode)
        return Result.success(Unit)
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
    ): ChatTranslationController = ChatTranslationController(
        engine = engine,
        scope = scope,
        targetLanguageProvider = targetLanguage,
        wifiOnlyProvider = wifiOnly,
        isMeteredNetworkProvider = isMetered,
        governance = governance,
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
}
