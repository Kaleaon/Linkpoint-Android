package app.linkpoint.viewer.chat

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.chat.ChatAiCapabilityStatus
import app.linkpoint.core.chat.ChatDigestBullet
import app.linkpoint.core.chat.ChatDigestMessage
import app.linkpoint.core.chat.ChatDigestRequest
import app.linkpoint.core.chat.ChatDigestTier
import app.linkpoint.core.chat.DeterministicChatIntelligenceEngine
import app.linkpoint.core.chat.SmartReplyKey
import app.linkpoint.core.chat.SmartReplySuggestion
import app.linkpoint.viewer.NotificationPrivacyPolicy
import app.linkpoint.viewer.PrivacyShieldPolicy
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.summarization.SummarizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class ChatIntelligenceControllerTest {

    private fun sampleUnreadMessages(count: Int): List<ChatDigestMessage> = (1..count).map { idx ->
        ChatDigestMessage(
            id = idx.toLong(),
            senderName = if (idx % 2 == 0) "Maya" else "Liam",
            text = when (idx) {
                2 -> "Join us at secondlife://Moonbay/128/128/25"
                4 -> "Kalea are you coming soon?"
                else -> "Message number $idx"
            },
            timestampMs = idx * 1_000L,
            isOutgoing = false,
            isSystem = false,
        )
    }

    @Test
    fun `two-tier engine uses Tier 1 AICore when available and falls back to Tier 2 on failure`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val tier1Backend = object : GenAiSummarizerBackend {
            override suspend fun checkFeatureStatus(): ChatAiCapabilityStatus = ChatAiCapabilityStatus.AVAILABLE

            override suspend fun downloadFeatureIfSupported(): Boolean = false

            override suspend fun summarizeConversation(transcript: String): String = "- Maya shared Moonbay venue SLURL\n- Liam asked if Kalea is coming\n- Group meetup starting soon"
        }
        val failingSmartReply = object : MlKitSmartReplyBackend {
            override suspend fun suggestReplies(messages: List<ChatDigestMessage>): List<String> = emptyList()
        }
        val engine = MlKitChatIntelligenceEngine(
            summarizerBackend = tier1Backend,
            smartReplyBackend = failingSmartReply,
            computeDispatcher = dispatcher,
        )

        val result = engine.summarize(
            ChatDigestRequest(
                threadKey = "group_1",
                threadTitle = "Crew",
                messages = sampleUnreadMessages(6),
                selfDisplayName = "Kalea Resident",
            ),
        )

        assertEquals(ChatDigestTier.AICORE_GENAI, result.tier)
        assertEquals(3, result.bullets.size)
        assertEquals(listOf("secondlife://Moonbay/128/128/25"), result.slurls)

        // Now verify fallback when AICore is unavailable or throws
        val unavailableBackend = object : GenAiSummarizerBackend {
            override suspend fun checkFeatureStatus(): ChatAiCapabilityStatus = ChatAiCapabilityStatus.UNAVAILABLE

            override suspend fun downloadFeatureIfSupported(): Boolean = false

            override suspend fun summarizeConversation(transcript: String): String? = throw IllegalStateException("AICore unavailable")
        }
        val fallbackEngine = MlKitChatIntelligenceEngine(
            summarizerBackend = unavailableBackend,
            smartReplyBackend = failingSmartReply,
            computeDispatcher = dispatcher,
        )
        val fallbackResult = fallbackEngine.summarize(
            ChatDigestRequest(
                threadKey = "group_1",
                threadTitle = "Crew",
                messages = sampleUnreadMessages(6),
                selfDisplayName = "Kalea Resident",
            ),
        )
        assertEquals(ChatDigestTier.EXTRACTIVE_FALLBACK, fallbackResult.tier)
        assertTrue(fallbackResult.bullets.isNotEmpty())
    }

    @Test
    fun `smart replies enforce 250ms timeout budget and fall back to Second Life context ranking`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val slowBackend = object : MlKitSmartReplyBackend {
            override suspend fun suggestReplies(messages: List<ChatDigestMessage>): List<String> {
                delay(1_000L)
                return listOf("Too late")
            }
        }
        val unavailableSummarizer = object : GenAiSummarizerBackend {
            override suspend fun checkFeatureStatus(): ChatAiCapabilityStatus = ChatAiCapabilityStatus.UNAVAILABLE

            override suspend fun downloadFeatureIfSupported(): Boolean = false

            override suspend fun summarizeConversation(transcript: String): String? = null
        }
        val engine = MlKitChatIntelligenceEngine(
            summarizerBackend = unavailableSummarizer,
            smartReplyBackend = slowBackend,
            computeDispatcher = dispatcher,
            smartReplyTimeoutMs = 250L,
        )

        val result = engine.suggestReplies(
            recentMessages = listOf(
                ChatDigestMessage(
                    id = 1L,
                    senderName = "Maya",
                    text = "TP to secondlife://BlueMoon/64/64/24!",
                    timestampMs = 1_000L,
                ),
            ),
        )

        assertTrue(result.timedOut)
        assertFalse(result.usedMlKit)
        assertEquals(3, result.suggestions.size)
        assertEquals(SmartReplySuggestion.Contextual(SmartReplyKey.ON_MY_WAY_EXCL), result.suggestions.first())
    }

    @Test
    fun `controller captures unread slice, respects per-thread opt-out, dismisses, and resets on epoch change`() = runTest {
        val optedOut = mutableSetOf<String>()
        val controller = ChatIntelligenceController(
            engine = DeterministicChatIntelligenceEngine(),
            scope = this,
            digestEnabledProvider = { true },
            smartReplyEnabledProvider = { true },
            unreadThresholdProvider = { 5 },
            optedOutThreadsProvider = { optedOut.toSet() },
            selfDisplayNameProvider = { "Kalea Resident" },
        )

        val started = controller.captureAndSummarizeUnread(
            threadKey = "group_alpha",
            threadTitle = "Alpha",
            messages = sampleUnreadMessages(8),
            unreadCount = 8,
        )
        assertTrue(started)
        advanceUntilIdle()

        val state = controller.digestStates.value["group_alpha"] as? ChatDigestUiState.Ready
        assertNotNull(state)
        assertTrue(state!!.expanded)
        assertEquals(8, state.unreadCount)
        assertTrue(state.digest.bullets.isNotEmpty())

        // Toggle collapse & dismiss
        controller.toggleDigestExpanded("group_alpha")
        assertFalse((controller.digestStates.value["group_alpha"] as ChatDigestUiState.Ready).expanded)
        controller.dismissDigest("group_alpha")
        assertNull(controller.digestStates.value["group_alpha"])

        // Per-thread opt-out suppresses digest and smart replies
        optedOut.add("im_secret")
        assertFalse(
            controller.captureAndSummarizeUnread(
                threadKey = "im_secret",
                threadTitle = "Secret",
                messages = sampleUnreadMessages(10),
                unreadCount = 10,
            ),
        )
        controller.requestSmartReplies(
            threadKey = "im_secret",
            recentMessages = sampleUnreadMessages(2),
            isPeerMuted = false,
        )
        advanceUntilIdle()
        assertTrue(controller.smartReplies.value["im_secret"].isNullOrEmpty())

        // Non-opted-out thread gets smart replies and clears on aggressive trim / resetSessionState
        controller.requestSmartReplies(
            threadKey = "im_friend",
            recentMessages = sampleUnreadMessages(2),
            isPeerMuted = false,
        )
        advanceUntilIdle()
        assertEquals(3, controller.smartReplies.value["im_friend"]?.size)

        controller.trimMemory(MemoryTrimTier.MODERATE)
        assertEquals(3, controller.smartReplies.value["im_friend"]?.size)

        controller.resetSessionState()
        assertTrue(controller.smartReplies.value.isEmpty())
        assertTrue(controller.digestStates.value.isEmpty())
        assertEquals(1L, controller.sessionEpoch.value)
    }

    @Test
    fun `governance enforces Wi-Fi-only and free disk space safety floor`() {
        var wifiOnly = true
        var metered = true
        var freeDisk = 1_024L * 1_024L * 1_024L
        val governance = ChatAiModelGovernance(
            wifiOnlyProvider = { wifiOnly },
            isMeteredNetworkProvider = { metered },
            freeDiskBytesProvider = { freeDisk },
            minFreeDiskBytesProvider = { 512L * 1_024L * 1_024L },
        )

        assertTrue(governance.hasSufficientFreeDisk())
        assertFalse(governance.canDownloadModel())
        assertTrue(governance.canDownloadModel(allowMeteredOverride = true))

        metered = false
        assertTrue(governance.canDownloadModel())

        freeDisk = 100L * 1_024L * 1_024L
        assertFalse(governance.hasSufficientFreeDisk())
        assertFalse(governance.canDownloadModel(allowMeteredOverride = true))
    }

    @Test
    fun `cancelThreadJobs with clearState false clears stuck Loading state but preserves Ready state`() = runTest {
        val slowEngine = object : app.linkpoint.core.chat.ChatIntelligenceEngine {
            override suspend fun checkSummarizerCapability(): ChatAiCapabilityStatus = ChatAiCapabilityStatus.UNAVAILABLE

            override suspend fun summarize(
                request: ChatDigestRequest,
                allowTier1Download: Boolean,
            ): app.linkpoint.core.chat.ChatDigestResult {
                delay(5_000L)
                return DeterministicChatIntelligenceEngine().summarize(request, allowTier1Download)
            }

            override suspend fun suggestReplies(
                recentMessages: List<ChatDigestMessage>,
                selfDisplayName: String?,
                maxSuggestions: Int,
            ): app.linkpoint.core.chat.SmartReplyResult = DeterministicChatIntelligenceEngine().suggestReplies(recentMessages, selfDisplayName, maxSuggestions)

            override fun clearCache() {}

            override fun trimMemory(aggressive: Boolean) {}

            override fun close() {}
        }
        val controller = ChatIntelligenceController(
            engine = slowEngine,
            scope = this,
            digestEnabledProvider = { true },
            smartReplyEnabledProvider = { true },
            unreadThresholdProvider = { 5 },
        )

        // Start an in-flight digest -> state enters Loading.
        assertTrue(
            controller.captureAndSummarizeUnread(
                threadKey = "im_peer1",
                threadTitle = "Maya",
                messages = sampleUnreadMessages(6),
                unreadCount = 6,
            ),
        )
        assertTrue(controller.digestStates.value["im_peer1"] is ChatDigestUiState.Loading)

        // Cancelling thread jobs with clearState = false must not leave Loading stuck.
        controller.cancelThreadJobs("im_peer1", clearState = false)
        assertNull(controller.digestStates.value["im_peer1"])

        // When a digest finishes to Ready, cancelThreadJobs(clearState = false) preserves Ready.
        assertTrue(
            controller.captureAndSummarizeUnread(
                threadKey = "im_peer1",
                threadTitle = "Maya",
                messages = sampleUnreadMessages(6),
                unreadCount = 6,
            ),
        )
        advanceUntilIdle()
        assertTrue(controller.digestStates.value["im_peer1"] is ChatDigestUiState.Ready)

        controller.cancelThreadJobs("im_peer1", clearState = false)
        assertTrue(controller.digestStates.value["im_peer1"] is ChatDigestUiState.Ready)

        // Calling with clearState = true clears Ready as well.
        controller.cancelThreadJobs("im_peer1", clearState = true)
        assertNull(controller.digestStates.value["im_peer1"])
    }

    @Test
    fun `governance denies model downloads and reports UNAVAILABLE on CONSTRAINED regardless of disk or Wi-Fi`() {
        var tier = DeviceTier.CONSTRAINED
        val governance = ChatAiModelGovernance(
            wifiOnlyProvider = { false },
            isMeteredNetworkProvider = { false },
            freeDiskBytesProvider = { Long.MAX_VALUE },
            minFreeDiskBytesProvider = { 0L },
            nativeMlKitAllowedProvider = { DeviceTierDefaults.forTier(tier).chatAiNativeMlKitEnabled },
        )
        governance.updateCachedCapability(ChatAiCapabilityStatus.AVAILABLE)

        assertFalse(governance.isNativeMlKitAllowed())
        assertEquals(ChatAiCapabilityStatus.UNAVAILABLE, governance.cachedCapability())
        assertFalse(governance.canDownloadModel())
        assertFalse(governance.canDownloadModel(allowMeteredOverride = true))

        tier = DeviceTier.STANDARD
        assertTrue(governance.isNativeMlKitAllowed())
        assertEquals(ChatAiCapabilityStatus.AVAILABLE, governance.cachedCapability())
        assertTrue(governance.canDownloadModel())
    }

    @Test
    fun `MlKitChatIntelligenceEngine never invokes native backends when disallowed and keeps pure-Kotlin results`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var checkCalls = 0
        var downloadCalls = 0
        var summarizeCalls = 0
        var smartReplyCalls = 0

        val countingSummarizer = object : GenAiSummarizerBackend {
            override suspend fun checkFeatureStatus(): ChatAiCapabilityStatus {
                checkCalls += 1
                return ChatAiCapabilityStatus.AVAILABLE
            }

            override suspend fun downloadFeatureIfSupported(): Boolean {
                downloadCalls += 1
                return true
            }

            override suspend fun summarizeConversation(transcript: String): String {
                summarizeCalls += 1
                return "- Should never be called"
            }
        }
        val countingSmartReply = object : MlKitSmartReplyBackend {
            override suspend fun suggestReplies(messages: List<ChatDigestMessage>): List<String> {
                smartReplyCalls += 1
                return listOf("Should never be called")
            }
        }

        val constrainedGovernance = ChatAiModelGovernance(
            wifiOnlyProvider = { false },
            isMeteredNetworkProvider = { false },
            freeDiskBytesProvider = { Long.MAX_VALUE },
            minFreeDiskBytesProvider = { 0L },
            nativeMlKitAllowedProvider = { DeviceTierDefaults.CONSTRAINED.chatAiNativeMlKitEnabled },
        )
        val governanceGatedEngine = MlKitChatIntelligenceEngine(
            summarizerBackend = countingSummarizer,
            smartReplyBackend = countingSmartReply,
            governance = constrainedGovernance,
            computeDispatcher = dispatcher,
        )

        assertEquals(ChatAiCapabilityStatus.UNAVAILABLE, governanceGatedEngine.checkSummarizerCapability())
        val digest = governanceGatedEngine.summarize(
            request = ChatDigestRequest(
                threadKey = "group_constrained",
                threadTitle = "Crew",
                messages = sampleUnreadMessages(6),
                selfDisplayName = "Kalea Resident",
            ),
            allowTier1Download = true,
        )
        assertEquals(ChatDigestTier.EXTRACTIVE_FALLBACK, digest.tier)
        assertTrue(digest.bullets.isNotEmpty())
        assertEquals(listOf("secondlife://Moonbay/128/128/25"), digest.slurls)

        val replies = governanceGatedEngine.suggestReplies(
            recentMessages = listOf(
                ChatDigestMessage(
                    id = 1L,
                    senderName = "Maya",
                    text = "TP to secondlife://BlueMoon/64/64/24!",
                    timestampMs = 1_000L,
                ),
            ),
            selfDisplayName = "Kalea Resident",
        )
        assertFalse(replies.usedMlKit)
        assertFalse(replies.timedOut)
        assertEquals(3, replies.suggestions.size)
        assertEquals(SmartReplySuggestion.Contextual(SmartReplyKey.ON_MY_WAY_EXCL), replies.suggestions.first())

        // Also verify direct nativeMlKitAllowedProvider = { false } without governance.
        val providerGatedEngine = MlKitChatIntelligenceEngine(
            summarizerBackend = countingSummarizer,
            smartReplyBackend = countingSmartReply,
            governance = null,
            computeDispatcher = dispatcher,
            nativeMlKitAllowedProvider = { false },
        )
        assertEquals(ChatAiCapabilityStatus.UNAVAILABLE, providerGatedEngine.checkSummarizerCapability())
        assertEquals(
            ChatDigestTier.EXTRACTIVE_FALLBACK,
            providerGatedEngine.summarize(
                ChatDigestRequest(
                    threadKey = "im_constrained",
                    threadTitle = "Maya",
                    messages = sampleUnreadMessages(6),
                ),
                allowTier1Download = true,
            ).tier,
        )
        assertFalse(providerGatedEngine.suggestReplies(sampleUnreadMessages(2)).usedMlKit)

        assertEquals(0, checkCalls)
        assertEquals(0, downloadCalls)
        assertEquals(0, summarizeCalls)
        assertEquals(0, smartReplyCalls)
    }

    @Test
    fun `trimMemory closes both native ML Kit backends on NORMAL and AGGRESSIVE while preserving digest state`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var summarizerCloses = 0
        var smartReplyCloses = 0

        val summarizer = object : GenAiSummarizerBackend {
            override suspend fun checkFeatureStatus(): ChatAiCapabilityStatus = ChatAiCapabilityStatus.UNAVAILABLE

            override suspend fun downloadFeatureIfSupported(): Boolean = false

            override suspend fun summarizeConversation(transcript: String): String? = null

            override fun close() {
                summarizerCloses += 1
            }
        }
        val smartReply = object : MlKitSmartReplyBackend {
            override suspend fun suggestReplies(messages: List<ChatDigestMessage>): List<String> = listOf("Sounds good!")

            override fun close() {
                smartReplyCloses += 1
            }
        }
        val engine = MlKitChatIntelligenceEngine(
            summarizerBackend = summarizer,
            smartReplyBackend = smartReply,
            computeDispatcher = dispatcher,
        )
        val controller = ChatIntelligenceController(
            engine = engine,
            scope = this,
            digestEnabledProvider = { true },
            smartReplyEnabledProvider = { true },
            unreadThresholdProvider = { 5 },
        )

        assertTrue(
            controller.captureAndSummarizeUnread(
                threadKey = "group_trim",
                threadTitle = "Crew",
                messages = sampleUnreadMessages(6),
                unreadCount = 6,
            ),
        )
        controller.requestSmartReplies(
            threadKey = "group_trim",
            recentMessages = sampleUnreadMessages(2),
        )
        advanceUntilIdle()
        assertTrue(controller.digestStates.value["group_trim"] is ChatDigestUiState.Ready)
        assertFalse(controller.smartReplies.value["group_trim"].isNullOrEmpty())

        // MODERATE trim preserves both backends and state.
        controller.trimMemory(MemoryTrimTier.MODERATE)
        assertEquals(0, summarizerCloses)
        assertEquals(0, smartReplyCloses)
        assertTrue(controller.digestStates.value["group_trim"] is ChatDigestUiState.Ready)
        assertFalse(controller.smartReplies.value["group_trim"].isNullOrEmpty())

        // NORMAL trim closes both native ML Kit backends while preserving in-memory digest and smart-reply state.
        controller.trimMemory(MemoryTrimTier.NORMAL)
        assertEquals(1, summarizerCloses)
        assertEquals(1, smartReplyCloses)
        assertTrue(controller.digestStates.value["group_trim"] is ChatDigestUiState.Ready)
        assertFalse(controller.smartReplies.value["group_trim"].isNullOrEmpty())

        // AGGRESSIVE trim closes both native ML Kit backends and clears cached smart replies.
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(2, summarizerCloses)
        assertEquals(2, smartReplyCloses)
        assertTrue(controller.digestStates.value["group_trim"] is ChatDigestUiState.Ready)
        assertTrue(controller.smartReplies.value.isEmpty())
    }

    @Test
    fun `controller evicts tracked threads beyond tier-supplied maxTrackedThreads and closes backends on downgrade`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var nativeAllowed = true
        var summarizerCloses = 0
        var smartReplyCloses = 0
        var smartReplyCalls = 0

        val summarizer = object : GenAiSummarizerBackend {
            override suspend fun checkFeatureStatus(): ChatAiCapabilityStatus = ChatAiCapabilityStatus.AVAILABLE

            override suspend fun downloadFeatureIfSupported(): Boolean = false

            override suspend fun summarizeConversation(transcript: String): String = "- Summary bullet"

            override fun close() {
                summarizerCloses += 1
            }
        }
        val smartReply = object : MlKitSmartReplyBackend {
            override suspend fun suggestReplies(messages: List<ChatDigestMessage>): List<String> {
                smartReplyCalls += 1
                return listOf("Got it!")
            }

            override fun close() {
                smartReplyCloses += 1
            }
        }
        val governance = ChatAiModelGovernance(
            nativeMlKitAllowedProvider = { nativeAllowed },
        )
        val engine = MlKitChatIntelligenceEngine(
            summarizerBackend = summarizer,
            smartReplyBackend = smartReply,
            governance = governance,
            computeDispatcher = dispatcher,
            nativeMlKitAllowedProvider = { nativeAllowed },
        )
        val controller = ChatIntelligenceController(
            engine = engine,
            scope = this,
            digestEnabledProvider = { true },
            smartReplyEnabledProvider = { true },
            unreadThresholdProvider = { 5 },
            governance = governance,
            maxTrackedThreads = DeviceTierDefaults.CONSTRAINED_CHAT_AI_MAX_TRACKED_THREADS,
        )

        val totalThreads = DeviceTierDefaults.CONSTRAINED_CHAT_AI_MAX_TRACKED_THREADS + 4
        for (i in 1..totalThreads) {
            val threadKey = "im_thread_$i"
            assertTrue(
                controller.captureAndSummarizeUnread(
                    threadKey = threadKey,
                    threadTitle = "Peer $i",
                    messages = sampleUnreadMessages(6),
                    unreadCount = 6,
                ),
            )
            controller.requestSmartReplies(
                threadKey = threadKey,
                recentMessages = sampleUnreadMessages(2),
            )
        }
        advanceUntilIdle()

        assertEquals(DeviceTierDefaults.CONSTRAINED_CHAT_AI_MAX_TRACKED_THREADS, controller.digestStates.value.size)
        assertEquals(DeviceTierDefaults.CONSTRAINED_CHAT_AI_MAX_TRACKED_THREADS, controller.smartReplies.value.size)
        assertNull(controller.digestStates.value["im_thread_1"])
        assertNotNull(controller.digestStates.value["im_thread_$totalThreads"])
        assertNull(controller.smartReplies.value["im_thread_1"])
        assertNotNull(controller.smartReplies.value["im_thread_$totalThreads"])

        // Tightening the cap dynamically evicts oldest tracked threads immediately.
        controller.updateMaxTrackedThreads(3)
        assertEquals(3, controller.currentMaxTrackedThreads)
        assertEquals(3, controller.digestStates.value.size)
        assertEquals(3, controller.smartReplies.value.size)

        // Runtime downgrade closes both open native backends and prevents further native calls.
        val callsBeforeDowngrade = smartReplyCalls
        nativeAllowed = false
        controller.onNativeMlKitDisabled()
        assertEquals(1, summarizerCloses)
        assertEquals(1, smartReplyCloses)
        assertEquals(ChatAiCapabilityStatus.UNAVAILABLE, controller.capabilityStatus.value)
        assertEquals(ChatAiCapabilityStatus.UNAVAILABLE, governance.cachedCapability())

        controller.requestSmartReplies(
            threadKey = "im_after_downgrade",
            recentMessages = sampleUnreadMessages(2),
        )
        advanceUntilIdle()
        assertEquals(callsBeforeDowngrade, smartReplyCalls)
        assertFalse(controller.smartReplies.value["im_after_downgrade"].isNullOrEmpty())
    }

    @Test
    fun `AndroidGenAiSummarizerBackend maps supported locales and returns null for unsupported locales`() {
        assertEquals(
            SummarizerOptions.Language.ENGLISH,
            AndroidGenAiSummarizerBackend.resolveSummarizerLanguage("en"),
        )
        assertEquals(
            SummarizerOptions.Language.ENGLISH,
            AndroidGenAiSummarizerBackend.resolveSummarizerLanguage("en-US,de-DE"),
        )
        assertEquals(
            SummarizerOptions.Language.JAPANESE,
            AndroidGenAiSummarizerBackend.resolveSummarizerLanguage("ja-JP"),
        )
        assertEquals(
            SummarizerOptions.Language.KOREAN,
            AndroidGenAiSummarizerBackend.resolveSummarizerLanguage("ko_KR"),
        )
        for (unsupported in listOf("ar", "de", "es", "fr", "it", "pt-BR", "ru", "zh-CN", "", "und")) {
            assertNull(
                "Expected $unsupported to return null so Tier 2 localized highlights run",
                AndroidGenAiSummarizerBackend.resolveSummarizerLanguage(unsupported),
            )
        }
    }

    @Test
    fun `AndroidGenAiSummarizerBackend recreates client on locale switch and falls back to Tier 2 on unsupported locale`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var activeLocale = "en-US"
        val createdLanguages = mutableListOf<Int>()
        var closedCount = 0

        fun fakeSummarizer(summaryText: String): GenAiSummarizerClient = object : GenAiSummarizerClient {
            override suspend fun checkFeatureStatus(): Int = FeatureStatus.AVAILABLE

            override suspend fun downloadFeature() = Unit

            override suspend fun summarize(transcript: String): String = summaryText

            override fun close() {
                closedCount += 1
            }
        }

        val backend = AndroidGenAiSummarizerBackend(
            activeLocaleTagProvider = { activeLocale },
            clientFactory = { language ->
                createdLanguages += language
                when (language) {
                    SummarizerOptions.Language.JAPANESE -> fakeSummarizer("- 日本語の要約")
                    else -> fakeSummarizer("- English summary")
                }
            },
        )
        val engine = MlKitChatIntelligenceEngine(
            summarizerBackend = backend,
            smartReplyBackend = object : MlKitSmartReplyBackend {
                override suspend fun suggestReplies(messages: List<ChatDigestMessage>): List<String> = emptyList()
            },
            computeDispatcher = dispatcher,
        )

        val request = ChatDigestRequest(
            threadKey = "group_locale",
            threadTitle = "Crew",
            messages = sampleUnreadMessages(6),
            selfDisplayName = "Kalea Resident",
        )

        // English -> Tier 1 ENGLISH client created once and reused.
        val enResult = engine.summarize(request)
        assertEquals(ChatDigestTier.AICORE_GENAI, enResult.tier)
        assertEquals(listOf(ChatDigestBullet.RawText("English summary")), enResult.bullets)
        assertEquals(listOf(SummarizerOptions.Language.ENGLISH), createdLanguages)
        assertEquals(0, closedCount)

        // Switch to Japanese -> closes English client and creates JAPANESE client.
        activeLocale = "ja-JP"
        val jaResult = engine.summarize(request)
        assertEquals(ChatDigestTier.AICORE_GENAI, jaResult.tier)
        assertEquals(listOf(ChatDigestBullet.RawText("日本語の要約")), jaResult.bullets)
        assertEquals(
            listOf(SummarizerOptions.Language.ENGLISH, SummarizerOptions.Language.JAPANESE),
            createdLanguages,
        )
        assertEquals(1, closedCount)

        // Switch to German (unsupported by ML Kit GenAI Summarization) -> closes Japanese client,
        // reports UNAVAILABLE, and falls back to localized Tier 2 extractive highlights.
        activeLocale = "de-DE"
        assertEquals(ChatAiCapabilityStatus.UNAVAILABLE, backend.checkFeatureStatus())
        assertEquals(2, closedCount)
        val deResult = engine.summarize(request)
        assertEquals(ChatDigestTier.EXTRACTIVE_FALLBACK, deResult.tier)
        assertTrue(deResult.bullets.none { it is ChatDigestBullet.RawText })
        assertEquals(2, createdLanguages.size)
    }

    @Test
    fun `MlKitChatIntelligenceEngine bypasses Tier 1 AICORE_GENAI when hideNames or hideLocation is true`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var summarizeCalls = 0
        var checkCalls = 0
        val tier1Backend = object : GenAiSummarizerBackend {
            override suspend fun checkFeatureStatus(): ChatAiCapabilityStatus {
                checkCalls += 1
                return ChatAiCapabilityStatus.AVAILABLE
            }

            override suspend fun downloadFeatureIfSupported(): Boolean = true

            override suspend fun summarizeConversation(transcript: String): String {
                summarizeCalls += 1
                return "- Maya shared secondlife://Moonbay/128/128/25"
            }
        }
        val smartReplyBackend = object : MlKitSmartReplyBackend {
            override suspend fun suggestReplies(messages: List<ChatDigestMessage>): List<String> = emptyList()
        }

        var policy = NotificationPrivacyPolicy(hideNames = true, hideLocation = false)
        val engine = MlKitChatIntelligenceEngine(
            summarizerBackend = tier1Backend,
            smartReplyBackend = smartReplyBackend,
            computeDispatcher = dispatcher,
            displayPrivacyPolicyProvider = { policy },
        )
        val request = ChatDigestRequest(
            threadKey = "group_privacy",
            threadTitle = "Crew",
            messages = sampleUnreadMessages(6),
            selfDisplayName = "Kalea Resident",
        )

        val hideNamesResult = engine.summarize(request, allowTier1Download = true)
        assertEquals(ChatDigestTier.EXTRACTIVE_FALLBACK, hideNamesResult.tier)
        assertTrue(hideNamesResult.bullets.isNotEmpty())
        assertTrue(hideNamesResult.bullets.none { it is ChatDigestBullet.RawText })
        assertEquals(0, summarizeCalls)
        assertEquals(0, checkCalls)

        policy = NotificationPrivacyPolicy(hideNames = false, hideLocation = true)
        val hideLocationResult = engine.summarize(request, allowTier1Download = true)
        assertEquals(ChatDigestTier.EXTRACTIVE_FALLBACK, hideLocationResult.tier)
        assertTrue(hideLocationResult.bullets.none { it is ChatDigestBullet.RawText })
        assertEquals(0, summarizeCalls)
        assertEquals(0, checkCalls)

        policy = NotificationPrivacyPolicy.UNRESTRICTED
        val unrestrictedResult = engine.summarize(request, allowTier1Download = true)
        assertEquals(ChatDigestTier.AICORE_GENAI, unrestrictedResult.tier)
        assertEquals(1, summarizeCalls)
    }

    @Test
    fun `controller redacts sender names and SLURLs on capture and retained threads while preserving per-avatar RLVa exceptions`() = runTest {
        val allowedAvatarId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val hiddenAvatarId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val policyFlow = MutableStateFlow(NotificationPrivacyPolicy(hideNames = true, hideLocation = true))
        val capturedRequests = mutableListOf<ChatDigestRequest>()
        val recordingEngine = object : app.linkpoint.core.chat.ChatIntelligenceEngine {
            override suspend fun checkSummarizerCapability(): ChatAiCapabilityStatus = ChatAiCapabilityStatus.AVAILABLE

            override suspend fun summarize(
                request: ChatDigestRequest,
                allowTier1Download: Boolean,
            ): app.linkpoint.core.chat.ChatDigestResult {
                capturedRequests += request
                return DeterministicChatIntelligenceEngine().summarize(request, allowTier1Download)
            }

            override suspend fun suggestReplies(
                recentMessages: List<ChatDigestMessage>,
                selfDisplayName: String?,
                maxSuggestions: Int,
            ): app.linkpoint.core.chat.SmartReplyResult = DeterministicChatIntelligenceEngine().suggestReplies(recentMessages, selfDisplayName, maxSuggestions)
        }

        val controllerScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val controller = ChatIntelligenceController(
                engine = recordingEngine,
                scope = controllerScope,
                digestEnabledProvider = { true },
                smartReplyEnabledProvider = { true },
                unreadThresholdProvider = { 5 },
                selfDisplayNameProvider = { "Kalea Resident" },
                displayPrivacyPolicy = policyFlow,
                canShowNameFor = { id -> id == allowedAvatarId },
            )

            val messages = listOf(
                ChatDigestMessage(1L, "Maya Secret", "Join us at secondlife://Moonbay/128/128/25", 1_000L, senderId = hiddenAvatarId),
                ChatDigestMessage(2L, "Liam Allowed", "Kalea are you coming soon?", 2_000L, senderId = allowedAvatarId),
                ChatDigestMessage(3L, "Unknown Sender", "Check hop://grid.example/HiddenRegion/64/64/22", 3_000L, senderId = null),
                ChatDigestMessage(4L, "Maya Secret", "Any updates on the party?", 4_000L, senderId = hiddenAvatarId),
                ChatDigestMessage(5L, "Liam Allowed", "See you at sl://SecretSim/10/20/30", 5_000L, senderId = allowedAvatarId),
            )

            assertTrue(
                controller.captureAndSummarizeUnread(
                    threadKey = "group_rlva",
                    threadTitle = "Maya Secret",
                    messages = messages,
                    unreadCount = 5,
                ),
            )
            advanceUntilIdle()

            val ready = controller.digestStates.value["group_rlva"] as? ChatDigestUiState.Ready
            assertNotNull(ready)
            assertEquals(policyFlow.value, ready!!.privacyPolicy)
            assertEquals(ChatDigestTier.EXTRACTIVE_FALLBACK, ready.digest.tier)
            assertTrue(ready.digest.slurls.isEmpty())
            assertTrue(ready.digest.bullets.none { it is ChatDigestBullet.RawText })
            assertTrue(ready.digest.bullets.none { it is ChatDigestBullet.TeleportWithRegion })
            assertTrue(ready.digest.bullets.none { bullet -> bullet.toString().contains("Maya Secret") })
            assertTrue(ready.digest.bullets.none { bullet -> bullet.toString().contains("Unknown Sender") })
            assertTrue(ready.digest.bullets.none { bullet -> bullet.toString().contains("Moonbay") })
            assertTrue(ready.digest.bullets.none { bullet -> bullet.toString().contains("SecretSim") })
            // Allowed avatar UUID exception preserved at capture time.
            assertTrue(ready.digest.mentions.any { it.senderName == "Liam Allowed" })
            // Thread title redacted before reaching engine.
            assertEquals("", capturedRequests.last().threadTitle)
            assertTrue(capturedRequests.last().messages.none { it.text.contains("secondlife://") || it.text.contains("hop://") || it.text.contains("sl://") })
            assertTrue(capturedRequests.last().messages.any { it.text.contains(PrivacyShieldPolicy.DEFAULT_HIDDEN_LOCATION) })

            // Verify summarizeRetainedThread applies the same redaction and avoids RawText.
            controller.summarizeRetainedThread(
                threadKey = "local",
                threadTitle = "Local Chat",
                messages = messages,
            )
            advanceUntilIdle()

            val retainedReady = controller.digestStates.value["local"] as? ChatDigestUiState.Ready
            assertNotNull(retainedReady)
            assertTrue(retainedReady!!.digest.slurls.isEmpty())
            assertTrue(retainedReady.digest.bullets.none { it is ChatDigestBullet.RawText })
            assertTrue(retainedReady.digest.bullets.none { it.toString().contains("Maya Secret") })
            assertTrue(retainedReady.digest.bullets.none { it.toString().contains("Moonbay") })
        } finally {
            controllerScope.cancel()
        }
    }

    @Test
    fun `transitioning displayPrivacyPolicy from unrestricted to restricted re-redacts structured caches and evicts RawText caches`() = runTest {
        val policyFlow = MutableStateFlow(NotificationPrivacyPolicy.UNRESTRICTED)
        var returnRawText = false
        val engine = object : app.linkpoint.core.chat.ChatIntelligenceEngine {
            override suspend fun checkSummarizerCapability(): ChatAiCapabilityStatus = ChatAiCapabilityStatus.AVAILABLE

            override suspend fun summarize(
                request: ChatDigestRequest,
                allowTier1Download: Boolean,
            ): app.linkpoint.core.chat.ChatDigestResult {
                val base = DeterministicChatIntelligenceEngine().summarize(request, allowTier1Download)
                return if (returnRawText) {
                    base.copy(
                        bullets = listOf(ChatDigestBullet.RawText("Maya invited Kalea to secondlife://Moonbay/128/128/25")),
                        tier = ChatDigestTier.AICORE_GENAI,
                    )
                } else {
                    base
                }
            }

            override suspend fun suggestReplies(
                recentMessages: List<ChatDigestMessage>,
                selfDisplayName: String?,
                maxSuggestions: Int,
            ): app.linkpoint.core.chat.SmartReplyResult = DeterministicChatIntelligenceEngine().suggestReplies(recentMessages, selfDisplayName, maxSuggestions)
        }

        val controllerScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val controller = ChatIntelligenceController(
                engine = engine,
                scope = controllerScope,
                digestEnabledProvider = { true },
                smartReplyEnabledProvider = { true },
                unreadThresholdProvider = { 5 },
                selfDisplayNameProvider = { "Kalea Resident" },
                displayPrivacyPolicy = policyFlow,
            )

            // Thread 1: structured extractive digest cached while unrestricted.
            assertTrue(
                controller.captureAndSummarizeUnread(
                    threadKey = "group_structured",
                    threadTitle = "Crew",
                    messages = sampleUnreadMessages(6),
                    unreadCount = 6,
                ),
            )
            advanceUntilIdle()

            // Thread 2: Tier 1 RawText digest cached while unrestricted.
            returnRawText = true
            assertTrue(
                controller.captureAndSummarizeUnread(
                    threadKey = "group_rawtext",
                    threadTitle = "Crew",
                    messages = sampleUnreadMessages(6),
                    unreadCount = 6,
                ),
            )
            advanceUntilIdle()

            val initialStructured = controller.digestStates.value["group_structured"] as ChatDigestUiState.Ready
            assertEquals(NotificationPrivacyPolicy.UNRESTRICTED, initialStructured.privacyPolicy)
            assertTrue(initialStructured.digest.slurls.isNotEmpty())
            assertTrue(initialStructured.digest.bullets.any { it is ChatDigestBullet.TeleportWithRegion })
            assertNotNull(controller.digestStates.value["group_rawtext"])

            // Toggle privacy restriction on -> cached digests immediately update/evict.
            policyFlow.value = NotificationPrivacyPolicy(hideNames = true, hideLocation = true)
            advanceUntilIdle()

            // RawText-only cached digest is evicted completely.
            assertNull(controller.digestStates.value["group_rawtext"])

            // Structured cached digest is re-redacted in place without losing the card.
            val redactedStructured = controller.digestStates.value["group_structured"] as? ChatDigestUiState.Ready
            assertNotNull(redactedStructured)
            assertEquals(NotificationPrivacyPolicy(hideNames = true, hideLocation = true), redactedStructured!!.privacyPolicy)
            assertTrue(redactedStructured.digest.slurls.isEmpty())
            assertTrue(redactedStructured.digest.bullets.isNotEmpty())
            assertTrue(redactedStructured.digest.bullets.none { it is ChatDigestBullet.TeleportWithRegion })
            assertTrue(redactedStructured.digest.bullets.none { it is ChatDigestBullet.RawText })
            assertTrue(redactedStructured.digest.bullets.none { it.toString().contains("Maya") || it.toString().contains("Liam") })
            assertTrue(redactedStructured.digest.bullets.none { it.toString().contains("Moonbay") })
            assertTrue(redactedStructured.digest.mentions.all { it.senderName == null })
        } finally {
            controllerScope.cancel()
        }
    }
}
