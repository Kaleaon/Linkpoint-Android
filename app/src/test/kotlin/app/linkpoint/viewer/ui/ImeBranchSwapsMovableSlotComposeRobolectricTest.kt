package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.DisconnectNotice
import app.linkpoint.viewer.QuickRoutineStartResult
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose regression tests for the refactored IME / compact-scroll
 * movable-slot call sites:
 * - [BlockedListScreen] AddBlockDialog text input focus retention across Sound <-> Resident mode swaps
 * - [TranscriptList] scroll position and movable header retention across compact scroll toggles
 * - [PostDisconnectChatSheet] transcript continuity across unified chrome scroll and compact height toggles
 * - [CommandPaletteSheetContent] search focus and slot stability across empty <-> non-empty result swaps
 */
@RunWith(RobolectricTestRunner::class)
class ImeBranchSwapsMovableSlotComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: Any, fieldName: String, value: T) {
        val owner: Any = runCatching {
            val _ = session.javaClass.getDeclaredField(fieldName)
            session
        }.getOrElse {
            session.javaClass.declaredFields
                .filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session)
                    runCatching { val _ = delegate.javaClass.getDeclaredField(fieldName) }
                        .map { delegate }
                        .getOrNull()
                }
        }
        val field = owner.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun blockedListAddDialog_retainsFocusAndTextAcrossSoundAndResidentModeSwaps() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                BlockedListScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("blocked_add_button").performClick()
        composeRule.waitForIdle()

        // Focus name input in Resident mode, then switch to Sound mode and back.
        val _ = composeRule.onNodeWithTag("block_name_input").performClick()
        composeRule.onNodeWithTag("block_name_input").performTextInput("Acoustic")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_name_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("block_name_input").assertTextContains("Acoustic")

        val _ = composeRule.onNodeWithTag("block_type_sound").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_name_input").assertTextContains("Acoustic")

        // Focus UUID input in Sound mode, then switch to Resident mode and back to Sound mode.
        val _ = composeRule.onNodeWithTag("block_uuid_input").performClick()
        composeRule.onNodeWithTag("block_uuid_input").performTextInput("11111111-1111")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_uuid_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("block_uuid_input").assertTextContains("11111111-1111")

        val _ = composeRule.onNodeWithTag("block_type_agent").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_uuid_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("block_uuid_input").assertTextContains("11111111-1111")

        val _ = composeRule.onNodeWithTag("block_type_sound").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_uuid_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("block_uuid_input").assertTextContains("11111111-1111")
    }

    @Test
    fun chatTranscriptList_preservesListStateAndHeaderSlotAcrossCompactScrollToggle() {
        val senderId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val messages = (1..30).map { idx ->
            ChatEntry(
                id = idx.toLong(),
                kind = ChatKind.LOCAL,
                fromId = senderId,
                fromName = "Resident $idx",
                text = "Transcript message line #$idx",
                timestampMs = 1_000L * idx,
                outgoing = idx % 2 == 0,
            ).toTranscriptMessage()
        }
        val listState = LazyListState()
        var isCompactUnified by mutableStateOf(false)
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            scope = rememberCoroutineScope()
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides isCompactUnified) {
                    if (isCompactUnified) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            TranscriptList(
                                messages = messages,
                                emptyMessage = "Empty",
                                clipboardLabel = "Chat",
                                rowTestTagPrefix = "transcript_msg_",
                                listState = listState,
                                initialAtBottom = false,
                                headerContent = {
                                    Text(
                                        text = "Pinned Header",
                                        modifier = Modifier.testTag("transcript_movable_header"),
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    } else {
                        Box(modifier = Modifier.fillMaxWidth().height(320.dp)) {
                            TranscriptList(
                                messages = messages,
                                emptyMessage = "Empty",
                                clipboardLabel = "Chat",
                                rowTestTagPrefix = "transcript_msg_",
                                listState = listState,
                                initialAtBottom = false,
                                headerContent = {
                                    Text(
                                        text = "Pinned Header",
                                        modifier = Modifier.testTag("transcript_movable_header"),
                                    )
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            scope.launch { listState.scrollToItem(12) }
        }
        composeRule.waitForIdle()
        val indexBeforeSwap = listState.firstVisibleItemIndex
        assertTrue(
            "Expected transcript list to scroll down before compact swap (was $indexBeforeSwap)",
            indexBeforeSwap >= 10,
        )

        // LazyColumn -> non-lazy compact Column
        composeRule.runOnUiThread { isCompactUnified = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("transcript_movable_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_transcript_list").assertIsDisplayed()

        // Non-lazy compact Column -> LazyColumn (hoisted listState must preserve scroll offset)
        composeRule.runOnUiThread { isCompactUnified = false }
        composeRule.waitForIdle()
        val indexAfterSwap = listState.firstVisibleItemIndex
        assertTrue(
            "Expected hoisted LazyListState to preserve scroll index >= 10 after swap (was $indexAfterSwap)",
            indexAfterSwap >= 10,
        )
    }

    @Test
    fun postDisconnectChatSheet_preservesTranscriptAcrossCompactScrollAndHeightToggles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val senderId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val liveMessages = (1..12).map { idx ->
            ChatEntry(
                id = idx.toLong(),
                kind = ChatKind.LOCAL,
                fromId = senderId,
                fromName = "Maya Lin",
                text = "Retained local message $idx",
                timestampMs = 1_000L * idx,
                isHistorical = false,
            )
        }
        setSessionFlow(app.host.session, "_chat", liveMessages)

        var isUnifiedChromeScroll by mutableStateOf(false)
        var sheetHeightDp by mutableStateOf(760.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides isUnifiedChromeScroll) {
                    Box(modifier = Modifier.size(width = 411.dp, height = sheetHeightDp)) {
                        PostDisconnectChatSheet(
                            host = app.host,
                            notice = DisconnectNotice(
                                regionName = "Ahern",
                                reason = "Connection timed out",
                            ),
                            reconnectLabel = "Reconnect",
                            canReconnect = true,
                            onDismiss = {},
                            onReconnect = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("post_disconnect_chat_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_transcript_list").assertIsDisplayed()

        // Standard split -> compact height (useUnifiedCompactList = true)
        composeRule.runOnUiThread { sheetHeightDp = 340.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_transcript_list").assertIsDisplayed()

        // Compact height -> unified chrome scroll (isUnifiedChromeScroll = true)
        composeRule.runOnUiThread { isUnifiedChromeScroll = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_transcript_list").assertIsDisplayed()

        // Unified chrome scroll -> standard height
        composeRule.runOnUiThread {
            isUnifiedChromeScroll = false
            sheetHeightDp = 760.dp
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("post_disconnect_chat_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_transcript_list").assertIsDisplayed()
    }

    @Test
    fun commandPaletteSheet_preservesSearchFocusAcrossEmptyAndNonEmptyMatches() {
        var unifiedScroll by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides unifiedScroll) {
                    Box(modifier = Modifier.size(width = 411.dp, height = 640.dp)) {
                        CommandPaletteSheetContent(
                            routines = emptyList(),
                            toolPermissions = emptyMap(),
                            killSwitchEngaged = false,
                            pendingApprovals = emptyList(),
                            recentIds = emptyList(),
                            canUndo = false,
                            dictationController = null,
                            onExecuteTool = { _, _ -> McpExecutionResult(isError = true, text = "unused") },
                            onStartRoutine = { QuickRoutineStartResult.Started },
                            onDispatchShortcut = {},
                            onRecordRecent = {},
                            onResolveApproval = { _, _ -> },
                            onUndo = {},
                            onDismissSheet = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("command_palette_results_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("command_palette_search_input").performClick()
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("qqqqvvvxxx")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("command_palette_empty_state").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("command_palette_search_input").assertIsFocused()

        // Toggle unified scroll while empty results are displayed
        composeRule.runOnUiThread { unifiedScroll = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("command_palette_empty_state").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("command_palette_search_input").assertIsFocused()

        // Clear query back to non-empty matches while keeping search focus intact
        composeRule.onNodeWithTag("command_palette_search_input").performTextClearance()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("command_palette_results_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("command_palette_search_input").assertIsFocused()
    }
}
