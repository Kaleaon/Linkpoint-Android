package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.OutboundChatTarget
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.feature.social.TestFeatureSocialApp
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ChatDraftStore
import app.linkpoint.viewer.QuickReplySendResult
import app.linkpoint.viewer.QuickReplyToastCandidate
import app.linkpoint.viewer.QuickReplyToastContext
import app.linkpoint.viewer.QuickReplyToastController
import app.linkpoint.viewer.QuickReplyToastKind
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.QuickReplyToastHost
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Behavioral Robolectric Compose tests verifying that per-key [ChatDraftStore.draftFlow]
 * subscriptions and scoped composer subtrees isolate typing recompositions across LocalChat,
 * Messages (Direct IM), ConferenceConversationView, GroupsChat, and QuickReplyToastHost.
 */
@RunWith(RobolectricTestRunner::class)
class ChatDraftScopingRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        ChatDraftRecompositionHooks.reset()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Test
    fun localChatTypingDoesNotRecomposeTranscriptSearchOrDisabledTranslationPreview() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val host = app.host
        host.chatDrafts.clearAll()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    fromId = null,
                    fromName = "Alice Resident",
                    text = "Welcome to the sandbox",
                    kind = ChatKind.LOCAL,
                    timestampMs = 1_000L,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        var transcriptCompositions = 0
        var searchMatchEvaluations = 0
        var outgoingTranslationEffects = 0
        ChatDraftRecompositionHooks.onTranscriptListComposed = { transcriptCompositions++ }
        ChatDraftRecompositionHooks.onTranscriptSearchMatchesEvaluated = { searchMatchEvaluations++ }
        ChatDraftRecompositionHooks.onOutgoingTranslationEffectLaunched = { outgoingTranslationEffects++ }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatScreen(host)
            }
        }
        composeRule.waitForIdle()

        val baselineTranscript = transcriptCompositions
        val baselineSearch = searchMatchEvaluations
        assertTrue("TranscriptList should compose initially", baselineTranscript >= 1)
        assertTrue("Search matcher should evaluate initially", baselineSearch >= 1)
        assertEquals("Disabled translation preview must not launch effect", 0, outgoingTranslationEffects)
        assertFalse(host.chatDrafts.hasActiveAggregateDraftsCollectorsForTesting())

        val input = composeRule.onNodeWithTag("chat_composer_input")
        for (i in 1..20) {
            input.performTextInput("a")
            composeRule.waitForIdle()
        }

        assertEquals("a".repeat(20), host.chatDrafts.draftFor(ChatDraftKey.Local))
        assertEquals(
            "LocalChat typing must not recompose TranscriptList",
            baselineTranscript,
            transcriptCompositions,
        )
        assertEquals(
            "LocalChat typing must not re-evaluate rememberTranscriptSearchMatchesForMessages",
            baselineSearch,
            searchMatchEvaluations,
        )
        assertEquals(
            "Disabled outgoing translation preview must not restart LaunchedEffect on keystrokes",
            0,
            outgoingTranslationEffects,
        )
    }

    @Test
    fun imChatTypingDoesNotRecomposeTranscriptSearchOrDisabledTranslationPreview() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val host = app.host
        host.chatDrafts.clearAll()
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 10L,
                    fromId = peerId,
                    fromName = "Alice Resident",
                    text = "Hey there!",
                    kind = ChatKind.IM,
                    sessionId = Messages.imSessionId(selfId, peerId),
                    timestampMs = 1_000L,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        host.chatNavigationState.openImPeer(peerId, "Alice Resident")

        var transcriptCompositions = 0
        var searchMatchEvaluations = 0
        var outgoingTranslationEffects = 0
        ChatDraftRecompositionHooks.onTranscriptListComposed = { transcriptCompositions++ }
        ChatDraftRecompositionHooks.onTranscriptSearchMatchesEvaluated = { searchMatchEvaluations++ }
        ChatDraftRecompositionHooks.onOutgoingTranslationEffectLaunched = { outgoingTranslationEffects++ }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatScreen(host)
            }
        }
        composeRule.waitForIdle()

        val baselineTranscript = transcriptCompositions
        val baselineSearch = searchMatchEvaluations
        assertTrue("IM TranscriptList should compose initially", baselineTranscript >= 1)
        assertTrue("IM search matcher should evaluate initially", baselineSearch >= 1)
        assertEquals(0, outgoingTranslationEffects)
        assertFalse(host.chatDrafts.hasActiveAggregateDraftsCollectorsForTesting())

        val input = composeRule.onNodeWithTag("chat_composer_input")
        for (i in 1..20) {
            input.performTextInput("b")
            composeRule.waitForIdle()
        }

        assertEquals("b".repeat(20), host.chatDrafts.draftFor(ChatDraftKey.Im(peerId)))
        assertEquals(
            "IM typing must not recompose TranscriptList",
            baselineTranscript,
            transcriptCompositions,
        )
        assertEquals(
            "IM typing must not re-evaluate rememberTranscriptSearchMatchesForMessages",
            baselineSearch,
            searchMatchEvaluations,
        )
        assertEquals(0, outgoingTranslationEffects)
    }

    @Test
    fun conferenceChatTypingDoesNotRecomposeConferencePane() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val host = app.host
        host.chatDrafts.clearAll()
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val confId = UUID.randomUUID()
        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        val conference = ConferenceSession(
            sessionId = confId,
            title = "Builders Sync",
            participantIds = setOf(selfId, peerId),
            participantNames = mapOf(peerId to "Alice Resident"),
        )
        val entries = listOf(
            ConferenceChatEntry(
                id = 20L,
                sessionId = confId,
                fromId = peerId,
                fromName = "Alice Resident",
                text = "Ready to review",
                timestampMs = 1_000L,
            ),
        )

        var conferencePaneCompositions = 0
        ChatDraftRecompositionHooks.onConferencePaneComposed = { conferencePaneCompositions++ }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ConferenceConversationView(
                    host = host,
                    conference = conference,
                    entries = entries,
                    mutedIds = emptySet(),
                    knownNames = mapOf(peerId to "Alice Resident"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }
        composeRule.waitForIdle()

        val baselinePane = conferencePaneCompositions
        assertTrue("ConferenceConversationView should compose initially", baselinePane >= 1)
        assertFalse(host.chatDrafts.hasActiveAggregateDraftsCollectorsForTesting())

        val input = composeRule.onNodeWithTag("chat_composer_input")
        for (i in 1..20) {
            input.performTextInput("c")
            composeRule.waitForIdle()
        }

        assertEquals("c".repeat(20), host.chatDrafts.draftFor(ChatDraftKey.Conference(confId)))
        assertEquals(
            "Conference typing must not recompose ConferenceConversationView pane or transcript",
            baselinePane,
            conferencePaneCompositions,
        )
    }

    @Test
    fun groupChatTypingDoesNotRecomposeTranscriptSearchOrDisabledTranslationPreview() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val host = app.host
        host.chatDrafts.clearAll()
        val selfId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val senderId = UUID.randomUUID()
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Builders United", acceptNotices = true)),
        )
        setSessionFlow(host.session, "_activeGroupSessions", setOf(groupId))
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 30L,
                        groupId = groupId,
                        fromId = senderId,
                        fromName = "Alice Resident",
                        text = "Build night at 8",
                        timestampMs = 1_000L,
                    ),
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
        host.chatNavigationState.openGroup(groupId, "Builders United")

        var transcriptCompositions = 0
        var searchMatchEvaluations = 0
        var outgoingTranslationEffects = 0
        ChatDraftRecompositionHooks.onTranscriptListComposed = { transcriptCompositions++ }
        ChatDraftRecompositionHooks.onTranscriptSearchMatchesEvaluated = { searchMatchEvaluations++ }
        ChatDraftRecompositionHooks.onOutgoingTranslationEffectLaunched = { outgoingTranslationEffects++ }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatScreen(host)
            }
        }
        composeRule.waitForIdle()

        val baselineTranscript = transcriptCompositions
        val baselineSearch = searchMatchEvaluations
        assertTrue("Group TranscriptList should compose initially", baselineTranscript >= 1)
        assertTrue("Group search matcher should evaluate initially", baselineSearch >= 1)
        assertEquals(0, outgoingTranslationEffects)
        assertFalse(host.chatDrafts.hasActiveAggregateDraftsCollectorsForTesting())

        val input = composeRule.onNodeWithTag("chat_composer_input")
        for (i in 1..20) {
            input.performTextInput("g")
            composeRule.waitForIdle()
        }

        assertEquals("g".repeat(20), host.chatDrafts.draftFor(ChatDraftKey.Group(groupId)))
        assertEquals(
            "Group typing must not recompose TranscriptList",
            baselineTranscript,
            transcriptCompositions,
        )
        assertEquals(
            "Group typing must not re-evaluate rememberTranscriptSearchMatchesForMessages",
            baselineSearch,
            searchMatchEvaluations,
        )
        assertEquals(0, outgoingTranslationEffects)
    }

    @Test
    fun imComposerPreservesDraftOnDisconnectedAndFullQueueThenSettlesOnlyAcceptedSend() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 11L,
                    fromId = peerId,
                    fromName = "Alice Resident",
                    text = "Hey there!",
                    kind = ChatKind.IM,
                    sessionId = Messages.imSessionId(selfId, peerId),
                    timestampMs = 1_000L,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        host.chatNavigationState.openImPeer(peerId, "Alice Resident")
        assertComposerSendSettlement(app, host, selfId, ChatDraftKey.Im(peerId)) { target ->
            assertEquals(peerId, (target as OutboundChatTarget.PrivateIm).peerId)
        }
    }

    @Test
    fun groupComposerPreservesDraftOnDisconnectedAndFullQueueThenSettlesOnlyAcceptedSend() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Builders United", acceptNotices = true)),
        )
        setSessionFlow(host.session, "_activeGroupSessions", setOf(groupId))
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 31L,
                        groupId = groupId,
                        fromId = UUID.randomUUID(),
                        fromName = "Alice Resident",
                        text = "Build night at 8",
                        timestampMs = 1_000L,
                    ),
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
        host.chatNavigationState.openGroup(groupId, "Builders United")
        assertComposerSendSettlement(app, host, selfId, ChatDraftKey.Group(groupId)) { target ->
            assertEquals(groupId, (target as OutboundChatTarget.GroupChat).groupId)
        }
    }

    private fun assertComposerSendSettlement(
        app: TestFeatureSocialApp,
        host: ViewerHost,
        selfId: UUID,
        key: ChatDraftKey,
        assertTarget: (OutboundChatTarget) -> Unit,
    ) {
        host.prefs.gridKey = "agni"
        host.chatDrafts.clearAll()
        host.chatSentHistory.clearAll()
        host.outboundChatQueue.clear()
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatScreen(host)
            }
        }
        composeRule.waitForIdle()

        val draft = "Keep this unsent"
        val input = composeRule.onNodeWithTag("chat_composer_input")
        val send = composeRule.onNodeWithTag("chat_composer_send")
        input.performTextInput(draft)
        composeRule.waitForIdle()
        assertFalse(host.canQueueOutboundChat())
        send.performClick()
        composeRule.waitForIdle()
        assertEquals(draft, host.chatDrafts.draftFor(key))
        assertTrue(host.chatSentHistory.historyFor(key).isEmpty())
        assertTrue(host.outboundChatQueue.pendingMessages.value.isEmpty())
        composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)).assertExists()

        composeRule.runOnUiThread {
            setSessionSelfId(host.session, selfId)
            setSessionFlow(host.session, "_state", ConnectionState.RECONNECTING)
        }
        composeRule.waitForIdle()
        assertTrue(host.canQueueOutboundChat())
        assertEquals(selfId, host.activeChatSessionAccountId())
        // Fill the real bounded queue with unrelated messages, avoiding the selected transcript.
        repeat(host.outboundChatQueue.maxItems) { index ->
            assertNotNull(host.outboundChatQueue.enqueue(OutboundChatTarget.LocalChat(), "Filler $index"))
        }
        composeRule.runOnUiThread { host.chatDrafts.setDraft(key, draft) }
        composeRule.waitForIdle()
        send.performClick()
        composeRule.waitForIdle()
        assertEquals(draft, host.chatDrafts.draftFor(key))
        assertTrue(host.chatSentHistory.historyFor(key).isEmpty())
        assertEquals(host.outboundChatQueue.maxItems, host.outboundChatQueue.pendingMessages.value.size)
        composeRule.onNodeWithText(app.getString(FeatureSocialR.string.chat_queue_full_error)).assertExists()

        host.outboundChatQueue.clear()
        composeRule.waitForIdle()
        send.performClick()
        composeRule.waitForIdle()
        assertEquals("", host.chatDrafts.draftFor(key))
        assertEquals(listOf(draft), host.chatSentHistory.historyFor(key))
        val queued = host.outboundChatQueue.pendingMessages.value.single()
        assertEquals(draft, queued.text)
        assertEquals(selfId, queued.accountId)
        assertTarget(queued.target)
        host.outboundChatQueue.clear()
    }

    @Test
    fun quickReplyToastHostDoesNotRecomposeWhenEmptyAndSyncsOnlyMatchingVisibleToast() {
        val draftStore = ChatDraftStore()
        val controller = QuickReplyToastController(draftStore = draftStore)
        val peerA = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val peerB = UUID.fromString("22222222-2222-2222-2222-222222222222")

        var hostCompositions = 0
        ChatDraftRecompositionHooks.onQuickReplyToastHostComposed = { hostCompositions++ }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickReplyToastHost(
                    controller = controller,
                    draftStore = draftStore,
                    onSend = { _, _ -> QuickReplySendResult.Sent },
                    onOpen = {},
                )
            }
        }
        composeRule.waitForIdle()

        val baselineWhenEmpty = hostCompositions
        assertEquals(1, baselineWhenEmpty)
        assertEquals(0, draftStore.activeKeyFlowCountForTesting())
        assertFalse(draftStore.hasActiveAggregateDraftsCollectorsForTesting())

        // 20 consecutive keystrokes across unrelated keys must not recompose QuickReplyToastHost while empty.
        for (i in 1..20) {
            draftStore.setDraft(ChatDraftKey.Local, "local-$i")
            draftStore.setDraft(ChatDraftKey.Im(peerB), "peerB-$i")
        }
        composeRule.waitForIdle()
        assertEquals(
            "QuickReplyToastHost must not recompose when items is empty",
            baselineWhenEmpty,
            hostCompositions,
        )

        // Show a toast for peerA: only peerA's key flow should be subscribed.
        val nowMs = System.currentTimeMillis() + 60_000L
        val offered = controller.offer(
            candidate = QuickReplyToastCandidate(
                kind = QuickReplyToastKind.PRIVATE_IM,
                conversationKey = "im:$peerA",
                senderId = peerA.toString(),
                messageTimestampMs = nowMs,
            ),
            title = "Ada Resident",
            text = "Are you coming?",
            context = QuickReplyToastContext(
                nowMs = nowMs,
                appInForeground = true,
                doNotDisturb = false,
            ),
            replyTargetId = peerA,
        )
        val coalesceKey = requireNotNull(offered.item).coalesceKey
        composeRule.waitForIdle()
        assertEquals(1, draftStore.activeKeyFlowCountForTesting())

        val baselineWithToast = hostCompositions
        // Typing in Local chat or peerB must not recompose QuickReplyToastHost even while peerA toast is visible.
        draftStore.setDraft(ChatDraftKey.Local, "typing elsewhere")
        draftStore.setDraft(ChatDraftKey.Im(peerB), "typing to Bob")
        composeRule.waitForIdle()
        assertEquals(baselineWithToast, hostCompositions)

        // Typing in peerA's thread syncs into the visible toast and pauses expiry.
        draftStore.setDraft(ChatDraftKey.Im(peerA), "On my way!")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_reply_field_im:$peerA")
            .assertIsDisplayed()
            .assertTextContains("On my way!")
        assertTrue(controller.items.value.single().expiryPaused)
        assertEquals(null, controller.nextExpiryMs())

        // Dismissing the toast prunes the key flow.
        assertTrue(controller.dismiss(coalesceKey))
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(0, draftStore.activeKeyFlowCountForTesting())
        }
    }
}
