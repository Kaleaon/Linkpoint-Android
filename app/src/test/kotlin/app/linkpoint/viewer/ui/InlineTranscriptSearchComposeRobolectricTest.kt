package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.InlineTranscriptSearchBar
import app.linkpoint.viewer.ui.components.shouldStackInlineTranscriptSearchControls
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InlineTranscriptSearchComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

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
    fun localChatInlineSearchWorksWithDiskLogsDisabledAndEnablesHandoffWhenEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Elena Vance", text = "Anyone around Cordova right now?", timestampMs = 1000L),
                ChatEntry(id = 2L, kind = ChatKind.LOCAL, fromId = selfId, fromName = "You", text = "Checking FPS now.", timestampMs = 2000L, outgoing = true),
                ChatEntry(id = 3L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Marcus Thorne", text = "Meet at secondlife://Sandbox Cordova/128/128/25", timestampMs = 3000L),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            Column(Modifier.fillMaxSize()) {
                SubViewBarHost(
                    host = host,
                    screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                    bookMaxWidthDp = 600.dp,
                )
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    ChatScreen(host)
                }
            }
        }

        val searchBtn = composeRule.onNodeWithTag("local_chat_search_button")
        val _ = searchBtn.assertIsDisplayed()
        val _ = searchBtn.assertWidthIsAtLeast(48.dp)
        val _ = searchBtn.assertHeightIsAtLeast(48.dp)
        val _ = searchBtn.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("local_chat_search_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("local_chat_search_prev").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("local_chat_search_next").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("local_chat_search_close").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

        // Disk logs disabled -> "Search older logs" must not appear.
        assertEquals(0, composeRule.onAllNodesWithTag("local_chat_search_older_logs").fetchSemanticsNodes().size)

        // Typing a query matches live in-memory messages without disk logging.
        composeRule.onNodeWithTag("local_chat_search_input").performTextInput("Cordova")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_chat_search_counter").assertTextContains("2 / 2")

        val _ = composeRule.onNodeWithTag("local_chat_search_prev").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_chat_search_counter").assertTextContains("1 / 2")

        val _ = composeRule.onNodeWithTag("local_chat_search_next").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_chat_search_counter").assertTextContains("2 / 2")

        // Enabling disk logs exposes "Search older logs" and hands off to ChatLogHistorySheet
        // pre-populated with the active query.
        host.setChatLogsEnabled(true)
        composeRule.waitForIdle()
        val olderLogsBtn = composeRule.onNodeWithTag("local_chat_search_older_logs")
        val _ = olderLogsBtn.assertIsDisplayed()
        val _ = olderLogsBtn.assertHeightIsAtLeast(48.dp)
        composeRule.mainClock.autoAdvance = false
        val _ = olderLogsBtn.performClick()
        repeat(6) {
            composeRule.mainClock.advanceTimeBy(100L)
            composeRule.mainClock.advanceTimeByFrame()
        }
        val _ = composeRule.onNodeWithTag("chat_log_history_sheet").assertExists()
        val _ = composeRule.onNodeWithTag("chat_logs_search_input").assertTextContains("Cordova")
    }

    @Test
    fun messagesInboxFilterNarrowsThreadsAndShowsResetWhenEmpty() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val aliceId = UUID.randomUUID()
        val bobId = UUID.randomUUID()
        val confId = UUID.randomUUID()
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 10L,
                    kind = ChatKind.IM,
                    fromId = aliceId,
                    fromName = "Alice Builder",
                    text = "See you at Cordova",
                    timestampMs = 4000L,
                    sessionId = Messages.imSessionId(selfId, aliceId),
                ),
                ChatEntry(
                    id = 11L,
                    kind = ChatKind.IM,
                    fromId = bobId,
                    fromName = "Bob Explorer",
                    text = "Heading to Blake Sea",
                    timestampMs = 4100L,
                    sessionId = Messages.imSessionId(selfId, bobId),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_conferenceSessions",
            mapOf(
                confId to ConferenceSession(
                    sessionId = confId,
                    title = "Skybox Crew",
                    participantIds = setOf(selfId, aliceId),
                    startedAtMs = 5000L,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_conferenceChat",
            mapOf(
                confId to listOf(
                    ConferenceChatEntry(
                        id = 20L,
                        sessionId = confId,
                        fromId = aliceId,
                        fromName = "Alice Builder",
                        text = "Platform is rezzed",
                        timestampMs = 5100L,
                    ),
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        composeRule.setContent {
            ChatScreen(host)
        }

        val _ = composeRule.onNodeWithTag("im_inbox_search_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_thread_row_$aliceId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_thread_row_$bobId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_thread_row_$confId").assertIsDisplayed()

        // Filter by preview keyword "Blake" -> only Bob remains.
        composeRule.onNodeWithTag("im_inbox_search_input").performTextInput("Blake")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_thread_row_$bobId").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("im_thread_row_$aliceId").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("conference_thread_row_$confId").fetchSemanticsNodes().size)

        // Filter to non-matching query -> empty state + reset button restores threads.
        val _ = composeRule.onNodeWithTag("im_inbox_search_clear").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_inbox_search_input").performTextInput("NoSuchThreadXYZ")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_inbox_empty_filter_state").assertIsDisplayed()
        val resetBtn = composeRule.onNodeWithTag("im_inbox_filter_reset_button")
        val _ = resetBtn.assertHeightIsAtLeast(48.dp)
        val _ = resetBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_thread_row_$aliceId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_thread_row_$confId").assertIsDisplayed()
    }

    @Test
    fun imConferenceAndGroupThreadsExposeSearchTriggerAndInlineBar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val confId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 30L,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "Elena Vance",
                    text = "Teleport to Cordova",
                    timestampMs = 5500L,
                    sessionId = Messages.imSessionId(selfId, peerId),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_conferenceSessions",
            mapOf(
                confId to ConferenceSession(
                    sessionId = confId,
                    title = "Build Review",
                    participantIds = setOf(selfId, peerId),
                    startedAtMs = 6000L,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_conferenceChat",
            mapOf(
                confId to listOf(
                    ConferenceChatEntry(
                        id = 31L,
                        sessionId = confId,
                        fromId = peerId,
                        fromName = "Elena Vance",
                        text = "Cordova staging pad ready",
                        timestampMs = 6100L,
                    ),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Builders Collective", acceptNotices = true)),
        )
        setSessionFlow(
            host.session,
            "_activeGroupSessions",
            setOf(groupId),
        )
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 32L,
                        groupId = groupId,
                        fromId = peerId,
                        fromName = "Elena Vance",
                        text = "Anyone around Cordova right now?",
                        timestampMs = 7000L,
                    ),
                    GroupChatEntry(
                        id = 33L,
                        groupId = groupId,
                        fromId = peerId,
                        fromName = "Marcus Thorne",
                        text = "Meet at secondlife://Sandbox Cordova/128/128/25",
                        timestampMs = 7100L,
                    ),
                ),
            ),
        )

        // 1. Open 1:1 IM thread and verify search bar.
        host.imTarget.value = peerId to "Elena Vance"
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        composeRule.setContent {
            ChatScreen(host)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_search_button").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_search_input").performTextInput("Cordova")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_search_counter").assertTextContains("1 / 1")
        val _ = composeRule.onNodeWithTag("im_search_close").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("im_search_bar").fetchSemanticsNodes().size)

        // 2. Open Conference thread and verify search bar.
        host.conferenceTarget.value = confId to "Build Review"
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("conference_search_button").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("conference_search_input").performTextInput("Cordova")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("conference_search_counter").assertTextContains("1 / 1")

        // 3. Open Group Chat thread and verify search bar + match cycling.
        host.groupTarget.value = groupId to "Builders Collective"
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_search_button").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("group_search_input").performTextInput("Cordova")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_search_counter").assertTextContains("2 / 2")
        val _ = composeRule.onNodeWithTag("group_search_prev").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_search_counter").assertTextContains("1 / 2")
    }

    @Test
    fun searchFieldsRetainPersistentAccessibleLabelsWhenNonEmpty() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val aliceId = UUID.randomUUID()
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 40L,
                    kind = ChatKind.LOCAL,
                    fromId = aliceId,
                    fromName = "Alice Builder",
                    text = "Meet at Cordova",
                    timestampMs = 8000L,
                ),
                ChatEntry(
                    id = 41L,
                    kind = ChatKind.IM,
                    fromId = aliceId,
                    fromName = "Alice Builder",
                    text = "Heading to Blake Sea",
                    timestampMs = 8100L,
                    sessionId = Messages.imSessionId(selfId, aliceId),
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            Column(Modifier.fillMaxSize()) {
                SubViewBarHost(
                    host = host,
                    screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                    bookMaxWidthDp = 600.dp,
                )
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    ChatScreen(host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("local_chat_search_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_chat_search_input").performTextInput("Cordova")
        composeRule.waitForIdle()

        val inlineInputNode = composeRule.onNodeWithTag("local_chat_search_input").fetchSemanticsNode()
        val inlineDescriptions = inlineInputNode.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue(
            "Inline transcript search input must retain persistent ContentDescription when non-empty, got: $inlineDescriptions",
            inlineDescriptions.contains(app.getString(R.string.chat_inline_search_placeholder)),
        )

        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_inbox_search_input").performTextInput("Blake")
        composeRule.waitForIdle()

        val inboxInputNode = composeRule.onNodeWithTag("im_inbox_search_input").fetchSemanticsNode()
        val inboxDescriptions = inboxInputNode.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue(
            "IM inbox filter input must retain persistent ContentDescription when non-empty, got: $inboxDescriptions",
            inboxDescriptions.contains(app.getString(R.string.chat_im_inbox_filter_placeholder)),
        )
    }

    @Test
    fun transcriptSearchHeaderButtonExposesExpandedStateAndTogglesDescription() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            Column(Modifier.fillMaxSize()) {
                SubViewBarHost(
                    host = host,
                    screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                    bookMaxWidthDp = 600.dp,
                )
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    ChatScreen(host)
                }
            }
        }

        val collapsedNode = composeRule.onNodeWithTag("local_chat_search_button").fetchSemanticsNode()
        assertEquals(
            app.getString(UiComponentsR.string.a11y_state_collapsed),
            collapsedNode.config.getOrNull(SemanticsProperties.StateDescription),
        )
        val collapsedDescriptions = collapsedNode.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue(
            "Closed search header button must announce open action, got: $collapsedDescriptions",
            collapsedDescriptions.contains(app.getString(FeatureSocialR.string.chat_inline_search_open_cd)),
        )

        val _ = composeRule.onNodeWithTag("local_chat_search_button").performClick()
        composeRule.waitForIdle()

        val expandedNode = composeRule.onNodeWithTag("local_chat_search_button").fetchSemanticsNode()
        assertEquals(
            app.getString(UiComponentsR.string.a11y_state_expanded),
            expandedNode.config.getOrNull(SemanticsProperties.StateDescription),
        )
        val expandedDescriptions = expandedNode.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue(
            "Open search header button must announce close action, got: $expandedDescriptions",
            expandedDescriptions.contains(app.getString(FeatureSocialR.string.chat_inline_search_close_cd)),
        )

        val _ = composeRule.onNodeWithTag("local_chat_search_button").performClick()
        composeRule.waitForIdle()

        val reopenedCollapsedNode = composeRule.onNodeWithTag("local_chat_search_button").fetchSemanticsNode()
        assertEquals(
            app.getString(UiComponentsR.string.a11y_state_collapsed),
            reopenedCollapsedNode.config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun inlineTranscriptSearchBarReflowsAtNarrowWidthWithUsableInputAnd48dpControls() {
        var query by mutableStateOf("Cordova")
        val worldInput = WorldInputController()

        composeRule.setContent {
            MaterialTheme {
                InlineTranscriptSearchBar(
                    visible = true,
                    query = query,
                    onQueryChange = { query = it },
                    activeMatchIndex = 11,
                    totalMatches = 120,
                    onPrevious = {},
                    onNext = {},
                    onClose = {},
                    worldInput = worldInput,
                    testTagPrefix = "local_chat",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("local_chat_search_input")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(150.dp)
        val _ = composeRule.onNodeWithTag("local_chat_search_clear")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("local_chat_search_prev")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("local_chat_search_next")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("local_chat_search_close")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("local_chat_search_counter")
            .assertIsDisplayed()
            .assertTextContains("12 / 120")

        val inputBounds = composeRule.onNodeWithTag("local_chat_search_input").getUnclippedBoundsInRoot()
        val counterBounds = composeRule.onNodeWithTag("local_chat_search_counter").getUnclippedBoundsInRoot()
        val prevBounds = composeRule.onNodeWithTag("local_chat_search_prev").getUnclippedBoundsInRoot()

        assertTrue(
            "Expected counter (${counterBounds.top}) to stack below search input (${inputBounds.bottom}) at w320dp",
            counterBounds.top >= inputBounds.bottom,
        )
        assertTrue(
            "Expected counter (${counterBounds.right}) not to overlap previous button (${prevBounds.left}) at w320dp",
            counterBounds.right <= prevBounds.left + 1.dp,
        )
    }

    @Test
    fun inlineTranscriptSearchBarReflowsAt200PercentFontScaleWithoutCounterOverlap() {
        assertTrue(shouldStackInlineTranscriptSearchControls(maxWidth = 379.dp, fontScale = 1.0f))
        assertFalse(shouldStackInlineTranscriptSearchControls(maxWidth = 380.dp, fontScale = 1.0f))
        assertFalse(shouldStackInlineTranscriptSearchControls(maxWidth = 411.dp, fontScale = 1.29f))
        assertTrue(shouldStackInlineTranscriptSearchControls(maxWidth = 411.dp, fontScale = 1.3f))

        var query by mutableStateOf("Cordova")
        val worldInput = WorldInputController()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                MaterialTheme {
                    InlineTranscriptSearchBar(
                        visible = true,
                        query = query,
                        onQueryChange = { query = it },
                        activeMatchIndex = 11,
                        totalMatches = 120,
                        onPrevious = {},
                        onNext = {},
                        onClose = {},
                        worldInput = worldInput,
                        testTagPrefix = "local_chat",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("local_chat_search_counter")
            .assertIsDisplayed()
            .assertTextContains("12 / 120")
        val _ = composeRule.onNodeWithTag("local_chat_search_prev")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("local_chat_search_next")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("local_chat_search_close")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val inputBounds = composeRule.onNodeWithTag("local_chat_search_input").getUnclippedBoundsInRoot()
        val counterBounds = composeRule.onNodeWithTag("local_chat_search_counter").getUnclippedBoundsInRoot()
        val prevBounds = composeRule.onNodeWithTag("local_chat_search_prev").getUnclippedBoundsInRoot()

        assertTrue(
            "Expected counter (${counterBounds.top}) to stack below search input (${inputBounds.bottom}) at 200% font scale",
            counterBounds.top >= inputBounds.bottom,
        )
        assertTrue(
            "Expected counter (${counterBounds.right}) not to overlap previous button (${prevBounds.left}) at 200% font scale",
            counterBounds.right <= prevBounds.left + 1.dp,
        )
    }

    @Test
    fun inlineTranscriptSearchRendersSunkenRetroInputWellInWin95AndFlatBorderInNonWin95() {
        var activePack by mutableStateOf(LayoutPacks.WIN95)
        var query by mutableStateOf("")
        val worldInput = WorldInputController()
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("retro_os"), layout = activePack) {
                    InlineTranscriptSearchBar(
                        visible = true,
                        query = query,
                        onQueryChange = { query = it },
                        activeMatchIndex = 0,
                        totalMatches = 0,
                        onPrevious = {},
                        onNext = {},
                        onClose = {},
                        worldInput = worldInput,
                        testTagPrefix = "local_chat",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("local_chat_search_input_well").assertIsDisplayed()
        composeRule.onNodeWithTag("local_chat_search_input").performTextInput("Cordova")
        composeRule.waitForIdle()
        assertEquals("Cordova", query)

        // retroInputWell applies padding(horizontal = 6.dp, vertical = 4.dp) before testTag, so expand
        // by (6, 4) px at Density(1f) to capture the outer sunkenWellBevel frame around the input well.
        val wellBitmap = captureNodeBitmap(
            rootView = rootView,
            tag = "local_chat_search_input_well",
            expandHorizontalPx = 6,
            expandVerticalPx = 4,
        )
        val midX = wellBitmap.width / 2
        val topLum = ColorContrast.relativeLuminance(Color(wellBitmap.getPixel(midX, 0)))
        val bottomLum = ColorContrast.relativeLuminance(Color(wellBitmap.getPixel(midX, wellBitmap.height - 1)))
        assertTrue(
            "WIN95 inline search input well must render sunken 3D bevel (bottom=$bottomLum > top=$topLum)",
            bottomLum > topLum,
        )

        composeRule.runOnIdle { activePack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_chat_search_input_well").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("local_chat_search_input").assertIsDisplayed()
    }

    @Test
    fun lcarsChatComposerAndInlineTranscriptSearchUseAsymmetricLookInputShapeAndPipBoyKeepsRectangleShape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val worldInput = WorldInputController()
        val lcarsPalette = Palettes.byKey("lcars_tng")
        val pipBoyPalette = Palettes.byKey("pipboy_green")
        var activePack by mutableStateOf(LayoutPacks.LCARS)
        var activePalette by mutableStateOf(lcarsPalette)
        var capturedInputShape: Shape? = null
        var capturedBarContainerColor = Color.Unspecified
        var capturedScreenPaddingPx = 0
        var capturedEndPaddingPx = 0
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = activePalette, layout = activePack) {
                    capturedInputShape = LocalLinkpointLook.current.inputShape
                    capturedBarContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    capturedScreenPaddingPx = LocalLinkpointDensity.current.screenPadding.value.roundToInt()
                    capturedEndPaddingPx = LocalLinkpointLook.current.lcars.pillInputEndClearance.value.roundToInt()
                    Column(modifier = Modifier.fillMaxWidth()) {
                        InlineTranscriptSearchBar(
                            visible = true,
                            query = "",
                            onQueryChange = {},
                            activeMatchIndex = 0,
                            totalMatches = 0,
                            onPrevious = {},
                            onNext = {},
                            onClose = {},
                            worldInput = worldInput,
                            testTagPrefix = "local_chat",
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Composer(
                            host = host,
                            text = "",
                            onText = {},
                            hint = "Message local chat",
                            onSend = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "LCARS look.inputShape must resolve to LcarsChromeTokens.Default.inputShape",
            LcarsChromeTokens.Default.inputShape,
            capturedInputShape,
        )

        val lcarsBarArgb = capturedBarContainerColor.toArgbInt()
        val searchBitmap = captureNodeBitmap(
            rootView = rootView,
            tag = "local_chat_search_input",
            expandLeftPx = capturedScreenPaddingPx,
            expandRightPx = capturedEndPaddingPx,
        )
        assertTrue("Search input bitmap should be wide enough to inspect corners", searchBitmap.width >= 48)
        val searchStartCornerPixel = searchBitmap.getPixel(8, 2)
        val searchEndCornerPixel = searchBitmap.getPixel(searchBitmap.width - 1 - 8, 2)
        assertTrue(
            "LCARS InlineTranscriptSearchBar start corner (8, 2) must be inside the 6dp corner (not bar background)",
            searchStartCornerPixel != lcarsBarArgb,
        )
        assertEquals(
            "LCARS InlineTranscriptSearchBar end corner (w-9, 2) must be clipped outside the 999dp pill cap",
            lcarsBarArgb,
            searchEndCornerPixel,
        )

        val lcarsComposerBitmap = captureNodeBitmap(rootView = rootView, tag = "chat_composer_input")
        assertTrue("ChatComposer bitmap should be wide enough to inspect corners", lcarsComposerBitmap.width >= 48)
        val composerHasStartTopEdge = (0..2).any { y -> lcarsComposerBitmap.getPixel(8, y) != lcarsBarArgb }
        val composerEndTopEdgeClipped = (0..2).all { y ->
            lcarsComposerBitmap.getPixel(lcarsComposerBitmap.width - 1 - 8, y) == lcarsBarArgb
        }
        assertTrue(
            "LCARS ChatComposer start top edge at x=8 must render inside the 6dp corner",
            composerHasStartTopEdge,
        )
        assertTrue(
            "LCARS ChatComposer end top edge at x=w-9 must be clipped outside the 999dp pill cap",
            composerEndTopEdgeClipped,
        )

        composeRule.runOnIdle {
            activePack = LayoutPacks.PIP_BOY
            activePalette = pipBoyPalette
        }
        composeRule.waitForIdle()

        val pipBoyComposerBitmap = captureNodeBitmap(rootView = rootView, tag = "chat_composer_input")
        assertTrue("Pip-Boy ChatComposer bitmap should be wide enough to inspect corners", pipBoyComposerBitmap.width >= 48)
        val pipBoyStartCornerPixel = pipBoyComposerBitmap.getPixel(1, 1)
        val pipBoyEndCornerPixel = pipBoyComposerBitmap.getPixel(pipBoyComposerBitmap.width - 2, 1)
        assertEquals(
            "Pip-Boy ChatComposer must keep symmetric sharp RectangleShape corners",
            pipBoyStartCornerPixel,
            pipBoyEndCornerPixel,
        )
    }

    @Test
    fun inlineTranscriptSearchInputPassesLayoutInvariantsWithZeroOverlapOrTouchTargetViolations() {
        val worldInput = WorldInputController()
        var query by mutableStateOf("")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                InlineTranscriptSearchBar(
                    visible = true,
                    query = query,
                    onQueryChange = { query = it },
                    activeMatchIndex = 0,
                    totalMatches = 0,
                    onPrevious = {},
                    onNext = {},
                    onClose = {},
                    worldInput = worldInput,
                    testTagPrefix = "local_chat",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("local_chat_search_input")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "inline_transcript_search",
            surfaceDisplayName = "InlineTranscriptSearchBar",
            configName = "inline_transcript_search",
            viewportWidthDp = 412f,
            viewportHeightDp = 915f,
        ).filter { v ->
            v.rule == LayoutInvariantRule.SIBLING_OVERLAP ||
                v.rule == LayoutInvariantRule.MIN_TOUCH_TARGET
        }
        assertTrue(
            "Expected zero sibling overlap or touch-target violations in InlineTranscriptSearchBar, got:\n" +
                violations.joinToString("\n") { it.detail },
            violations.isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tabletInlineTranscriptSearchCentersControlsWithin760dpAndPress520dpWhileSurfaceStaysFullWidth() {
        val defaultPack = LayoutPacks.ALL.first { it.look.measure == null }
        val pressPack = LayoutPacks.byKey("press")
        var activePack by mutableStateOf(defaultPack)
        val worldInput = WorldInputController()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                InlineTranscriptSearchBar(
                    visible = true,
                    query = "Cordova",
                    onQueryChange = {},
                    activeMatchIndex = 0,
                    totalMatches = 2,
                    onPrevious = {},
                    onNext = {},
                    onClose = {},
                    worldInput = worldInput,
                    testTagPrefix = "local_chat",
                    showSearchOlderLogs = true,
                    onSearchOlderLogs = {},
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected tablet viewport width (~1024 dp), got ${rootBounds.width.value} dp",
            rootBounds.width.value >= 900f,
        )

        fun assertInlineSearchAlignedToMeasure(measureDp: Float, label: String) {
            val barBounds = composeRule.onNodeWithTag("local_chat_search_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected $label local_chat_search_bar (${barBounds.width.value} dp) to stay full width (~${rootBounds.width.value} dp)",
                barBounds.width.value >= rootBounds.width.value - 2f,
            )

            val inputBounds = composeRule.onNodeWithTag("local_chat_search_input", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val closeBounds = composeRule.onNodeWithTag("local_chat_search_close", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val olderLogsBounds = composeRule.onNodeWithTag("local_chat_search_older_logs", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertWithinCenteredColumn(inputBounds, rootBounds, "$label search input", measureDp)
            assertWithinCenteredColumn(closeBounds, rootBounds, "$label search close", measureDp)
            assertWithinCenteredColumn(olderLogsBounds, rootBounds, "$label older logs button", measureDp)

            val controlsSpanWidth = closeBounds.right.value - inputBounds.left.value
            assertTrue(
                "Expected $label controls span ($controlsSpanWidth dp) <= $measureDp dp",
                controlsSpanWidth > 0f && controlsSpanWidth <= measureDp + 1f,
            )
            val rootCenterX = (rootBounds.left.value + rootBounds.right.value) / 2f
            val controlsCenterX = (inputBounds.left.value + closeBounds.right.value) / 2f
            assertTrue(
                "Expected $label controls center ($controlsCenterX dp) near root center ($rootCenterX dp)",
                abs(controlsCenterX - rootCenterX) <= 12f,
            )
        }

        assertInlineSearchAlignedToMeasure(measureDp = 760f, label = "default 760dp")

        composeRule.runOnIdle { activePack = pressPack }
        composeRule.waitForIdle()

        assertInlineSearchAlignedToMeasure(measureDp = 520f, label = "Press 520dp")
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tabletGroupSearchControlsCenterWithin760dpAndPress520dpReadingColumns() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Builders Collective", acceptNotices = true)),
        )
        host.chatNavigationState.clearActiveGroup()
        host.chatNavigationState.setGroupSearchQuery("")

        val defaultPack = LayoutPacks.ALL.first { it.look.measure == null }
        val pressPack = LayoutPacks.byKey("press")
        var activePack by mutableStateOf(defaultPack)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                GroupsChat(
                    host = host,
                    groupTarget = null,
                    isConnected = true,
                )
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected tablet viewport width (~1024 dp), got ${rootBounds.width.value} dp",
            rootBounds.width.value >= 900f,
        )

        fun assertGroupSearchAlignedToMeasure(measureDp: Float, label: String) {
            val searchInputBounds = composeRule.onNodeWithTag("group_chat_search_input", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val listBounds = composeRule.onNodeWithTag("group_conversations_list", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertHorizontallyCenteredWithinMeasure(
                bounds = searchInputBounds,
                rootBounds = rootBounds,
                label = "$label group_chat_search_input",
                maxMeasureDp = measureDp,
            )
            assertHorizontallyCenteredWithinMeasure(
                bounds = listBounds,
                rootBounds = rootBounds,
                label = "$label group_conversations_list",
                maxMeasureDp = measureDp,
            )
            assertWithinCenteredColumn(searchInputBounds, rootBounds, "$label group_chat_search_input", measureDp)
        }

        assertGroupSearchAlignedToMeasure(measureDp = 760f, label = "default 760dp")

        composeRule.runOnIdle { activePack = pressPack }
        composeRule.waitForIdle()

        assertGroupSearchAlignedToMeasure(measureDp = 520f, label = "Press 520dp")
    }

    private fun assertHorizontallyCenteredWithinMeasure(
        bounds: DpRect,
        rootBounds: DpRect,
        label: String,
        maxMeasureDp: Float,
    ) {
        val width = bounds.width.value
        assertTrue(
            "Expected $label width ($width dp) to be > 0 and <= $maxMeasureDp dp",
            width > 0f && width <= maxMeasureDp + 1f,
        )
        val rootCenterX = (rootBounds.left.value + rootBounds.right.value) / 2f
        val nodeCenterX = (bounds.left.value + bounds.right.value) / 2f
        assertTrue(
            "Expected $label center ($nodeCenterX dp) to be centered on root ($rootCenterX dp)",
            abs(nodeCenterX - rootCenterX) <= 4f,
        )
    }

    private fun assertWithinCenteredColumn(
        bounds: DpRect,
        rootBounds: DpRect,
        label: String,
        measureDp: Float,
    ) {
        val rootCenterX = (rootBounds.left.value + rootBounds.right.value) / 2f
        val columnLeft = rootCenterX - measureDp / 2f
        val columnRight = rootCenterX + measureDp / 2f
        assertTrue(
            "Expected $label left (${bounds.left.value} dp) >= column left ($columnLeft dp)",
            bounds.left.value >= columnLeft - 2f,
        )
        assertTrue(
            "Expected $label right (${bounds.right.value} dp) <= column right ($columnRight dp)",
            bounds.right.value <= columnRight + 2f,
        )
    }

    @Test
    fun lcarsInlineTranscriptSearchAppliesPillEndClearanceWhenEmptyAtLargeFontScale() {
        val worldInput = WorldInputController()
        val lcarsPalette = Palettes.byKey("lcars_tng")
        var query by mutableStateOf("")
        var fontScale by mutableStateOf(2.0f)
        var capturedClearanceDp = 0.dp
        var capturedBarContainerColor = Color.Unspecified
        var capturedScreenPaddingPx = 0
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                LinkpointTheme(palette = lcarsPalette, layout = LayoutPacks.LCARS) {
                    capturedClearanceDp = LocalLinkpointLook.current.lcars.pillInputEndClearance
                    capturedBarContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    capturedScreenPaddingPx = LocalLinkpointDensity.current.screenPadding.value.roundToInt()
                    InlineTranscriptSearchBar(
                        visible = true,
                        query = query,
                        onQueryChange = { query = it },
                        activeMatchIndex = 0,
                        totalMatches = 0,
                        onPrevious = {},
                        onNext = {},
                        onClose = {},
                        worldInput = worldInput,
                        testTagPrefix = "local_chat",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "LCARS pillInputEndClearance ($capturedClearanceDp) must be >= 12.dp to clear 10.73dp 2.0x chord",
            capturedClearanceDp >= 12.dp,
        )
        val emptyBoundsAt2x = composeRule.onNodeWithTag("local_chat_search_input").fetchSemanticsNode().boundsInRoot
        val clearancePx = capturedClearanceDp.value.roundToInt()
        val lcarsBarArgb = capturedBarContainerColor.toArgbInt()
        val emptySearchBitmap = captureNodeBitmap(
            rootView = rootView,
            tag = "local_chat_search_input",
            expandLeftPx = capturedScreenPaddingPx,
            expandRightPx = clearancePx,
        )
        assertEquals(
            "LCARS empty InlineTranscriptSearchBar at 2.0x font scale must keep its 999dp pill cap",
            lcarsBarArgb,
            emptySearchBitmap.getPixel(emptySearchBitmap.width - 1 - 8, 2),
        )

        // When a query is entered, the 48dp clear button appears inside the row and trailing padding returns to 2.dp.
        composeRule.runOnIdle { query = "warp" }
        composeRule.waitForIdle()
        val clearBounds = composeRule.onNodeWithTag("local_chat_search_clear").fetchSemanticsNode().boundsInRoot
        val expectedRowRight = emptyBoundsAt2x.right + clearancePx
        val clearEndInset = expectedRowRight - clearBounds.right
        assertTrue(
            "LCARS non-empty search row must restore 2.dp end padding next to clear button (actual=$clearEndInset)",
            abs(clearEndInset - 2f) <= 2f,
        )

        // Also verify at 1.0x font scale with empty query.
        composeRule.runOnIdle {
            query = ""
            fontScale = 1.0f
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_chat_search_clear").assertDoesNotExist()
    }

    private fun Color.toArgbInt(): Int = android.graphics.Color.argb(
        (alpha * 255f).roundToInt(),
        (red * 255f).roundToInt(),
        (green * 255f).roundToInt(),
        (blue * 255f).roundToInt(),
    )

    private fun captureNodeBitmap(
        rootView: View,
        tag: String,
        expandHorizontalPx: Int = 0,
        expandVerticalPx: Int = 0,
        expandLeftPx: Int = expandHorizontalPx,
        expandRightPx: Int = expandHorizontalPx,
    ): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = (bounds.left.roundToInt() - expandLeftPx).coerceIn(0, fullBitmap.width - 1)
        val top = (bounds.top.roundToInt() - expandVerticalPx).coerceIn(0, fullBitmap.height - 1)
        val right = (bounds.right.roundToInt() + expandRightPx).coerceIn(left + 1, fullBitmap.width)
        val bottom = (bounds.bottom.roundToInt() + expandVerticalPx).coerceIn(top + 1, fullBitmap.height)
        return Bitmap.createBitmap(fullBitmap, left, top, right - left, bottom - top)
    }
}
